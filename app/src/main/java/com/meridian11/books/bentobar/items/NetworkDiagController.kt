package com.meridian11.books.bentobar.items

import android.content.pm.PackageManager
import android.os.Build
import com.meridian11.books.bentobar.hardware.HardwareParser
import com.meridian11.books.bentobar.hardware.ShellRunner
import com.meridian11.books.bentobar.hardware.SuShellRunner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executor

/**
 * Coordinates Root-backed network telemetry, on-demand 3-hop latency probes,
 * real-time per-UID traffic rates, listening-port inspection, and quick ops.
 *
 * When Root is unavailable or denied, every operation degrades cleanly so the
 * standard non-root Network item keeps working untouched.
 */
object NetworkDiagController {
    @Serializable
    private data class SavedPrefs(
        val customProbeHost: String = "",
        val customDotHost: String = "",
    )

    private const val PREFS_FILE = "network_diag.json"
    private const val PM_CACHE_TTL_MS = 60_000L
    private const val BAR_RSSI_INTERVAL_MS = 3_000L
    private const val BAR_RTT_INTERVAL_MS = 5_000L

    private val json = Json { ignoreUnknownKeys = true }
    private val _snapshot = MutableStateFlow(NetworkRules.NetworkDiagSnapshot())
    val snapshot: StateFlow<NetworkRules.NetworkDiagSnapshot> = _snapshot.asStateFlow()
    private val _staged = MutableStateFlow<NetworkRules.NetworkDiagSnapshot?>(null)
    val staged: StateFlow<NetworkRules.NetworkDiagSnapshot?> = _staged.asStateFlow()

    @Volatile private var runner: ShellRunner = SuShellRunner
    @Volatile private var customRunnerSet = false
    @Volatile private var prefsLoaded = false
    @Volatile private var prefsFile: File? = null

    @Volatile private var prevIfaces: List<NetworkRules.IfaceCounters> = emptyList()
    @Volatile private var prevIfacesAtMs: Long = 0L
    @Volatile private var prevUids: Map<Int, NetworkRules.UidCounters> = emptyMap()
    @Volatile private var prevUidsAtMs: Long = 0L
    @Volatile private var uidToPkgCache: Map<Int, String> = emptyMap()
    @Volatile private var uidCacheAtMs: Long = 0L
    @Volatile private var lastBarPollAtMs: Long = 0L
    @Volatile private var barPollBusy = false

    private val inlineExecutor = Executor { it.run() }

    private fun executor(): Executor =
        if (customRunnerSet) inlineExecutor else runCatching { Background.executor("network-diag") }.getOrElse { inlineExecutor }

    private fun isRobolectric(): Boolean =
        runCatching { Build.FINGERPRINT.equals("robolectric", ignoreCase = true) }.getOrDefault(false)

    private fun nowMs(): Long = System.currentTimeMillis()

    private fun notifyTicker() {
        if (!customRunnerSet) {
            runCatching { Ticker.refresh("network") }
            runCatching { Ticker.refresh("connection") }
        }
    }

    private fun ensurePrefsLoaded() {
        if (prefsLoaded) return
        synchronized(this) {
            if (prefsLoaded) return
            prefsLoaded = true
            if (customRunnerSet || isRobolectric()) return
            val dir = runCatching { Env.app.noBackupFilesDir }.getOrNull() ?: return
            val file = File(dir, PREFS_FILE)
            prefsFile = file
            val saved = runCatching {
                if (file.isFile) json.decodeFromString(SavedPrefs.serializer(), file.readText(Charsets.UTF_8)) else SavedPrefs()
            }.getOrDefault(SavedPrefs())
            val probe = saved.customProbeHost.takeIf { NetworkRules.isValidHost(it) }.orEmpty()
            val dot = saved.customDotHost.takeIf { NetworkRules.isValidPrivateDnsHost(it) }.orEmpty()
            if (probe.isNotEmpty() || dot.isNotEmpty()) {
                _snapshot.value = _snapshot.value.copy(customProbeHost = probe, customDotHost = dot)
            }
        }
    }

    private fun savePrefs(probeHost: String, dotHost: String) {
        val target = prefsFile ?: runCatching {
            val dir = Env.app.noBackupFilesDir
            File(dir, PREFS_FILE).also { prefsFile = it }
        }.getOrNull() ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val part = File(target.parentFile, "${target.name}.part")
            part.writeText(json.encodeToString(SavedPrefs.serializer(), SavedPrefs(probeHost, dotHost)), Charsets.UTF_8)
            part.renameTo(target)
        }
    }

    fun currentForDisplay(): NetworkRules.NetworkDiagSnapshot = _staged.value ?: _snapshot.value

    fun saveCustomProbeHost(raw: String): Boolean {
        ensurePrefsLoaded()
        val clean = raw.trim()
        if (clean.isNotEmpty() && !NetworkRules.isValidHost(clean)) return false
        _snapshot.value = _snapshot.value.copy(customProbeHost = clean)
        if (!customRunnerSet && !isRobolectric()) savePrefs(clean, _snapshot.value.customDotHost)
        notifyTicker()
        return true
    }

    fun saveCustomDotHost(raw: String): Boolean {
        ensurePrefsLoaded()
        val clean = raw.trim()
        if (clean.isNotEmpty() && !NetworkRules.isValidPrivateDnsHost(clean)) return false
        _snapshot.value = _snapshot.value.copy(customDotHost = clean)
        if (!customRunnerSet && !isRobolectric()) savePrefs(_snapshot.value.customProbeHost, clean)
        return true
    }

    /**
     * Lightweight poll only when the status bar explicitly chooses `rssi` or `rtt`.
     * When the bar shows speed (`both`/`down`/`up`/`total`), this is a complete no-op (zero power drain).
     */
    fun pollForBarIfNeeded(mode: String, nowWallMs: Long = nowMs()) {
        if (_staged.value != null || (isRobolectric() && !customRunnerSet)) return
        if (mode != "rssi" && mode != "rtt") return
        val interval = if (mode == "rssi") BAR_RSSI_INTERVAL_MS else BAR_RTT_INTERVAL_MS
        if (barPollBusy || nowWallMs - lastBarPollAtMs < interval) return
        lastBarPollAtMs = nowWallMs
        barPollBusy = true
        executor().execute {
            try {
                if (mode == "rssi") {
                    val res = runner.run(NetworkRules.WIFI_RSSI_ONLY_SCRIPT, timeoutMs = 4_000L)
                    if (res.exitCode == 0 && res.stdout.contains("su_ok=1")) {
                        val radio = NetworkRules.parseWifiRadio(res.stdout, "")
                        _snapshot.value = _snapshot.value.copy(
                            suChecked = true,
                            suGranted = true,
                            wifiRadio = radio,
                        )
                        notifyTicker()
                    }
                } else {
                    val link = runCatching { LinkWatch.current() }.getOrNull()
                    val target = NetworkRules.resolvePublicHopTarget(link?.dns.orEmpty(), link?.gateways?.firstOrNull())
                    val cmd = NetworkRules.buildSinglePingCmd(target) ?: return@execute
                    val res = runner.run(cmd, timeoutMs = 4_000L)
                    val hop = NetworkRules.parsePingOutput(target, res.exitCode, res.stdout)
                    val prevLat = _snapshot.value.latency
                    _snapshot.value = _snapshot.value.copy(
                        latency = prevLat.copy(publicDns = hop, lastUpdatedMs = nowMs()),
                    )
                    notifyTicker()
                }
            } finally {
                barPollBusy = false
            }
        }
    }

    fun refreshFast() {
        ensurePrefsLoaded()
        if (_staged.value != null || (isRobolectric() && !customRunnerSet)) return
        val cur = _snapshot.value
        if (cur.busy) return
        _snapshot.value = cur.copy(busy = true)
        executor().execute {
            runFastProbeLocked()
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        if (isRobolectric() && !customRunnerSet) return pkg.substringAfterLast('.')
        return runCatching {
            val pm: PackageManager = Env.app.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))
    }

    private fun maybeRefreshUidMap(now: Long) {
        if (uidToPkgCache.isNotEmpty() && now - uidCacheAtMs < PM_CACHE_TTL_MS) return
        val res = runner.run(NetworkRules.PM_UID_SCRIPT, timeoutMs = 5_000L)
        if (res.exitCode == 0 && res.stdout.isNotBlank()) {
            uidToPkgCache = NetworkRules.parsePmPackagesUid(res.stdout)
            uidCacheAtMs = now
        }
    }

    private fun runFastProbeLocked() {
        val tNow = nowMs()
        val res = runner.run(NetworkRules.FAST_PROBE_SCRIPT, timeoutMs = 6_000L)
        val prev = _snapshot.value
        if (res.exitCode != 0 || !res.stdout.contains("su_ok=1")) {
            _snapshot.value = prev.copy(
                suChecked = true,
                suGranted = false,
                busy = false,
                lastUpdatedMs = tNow,
            )
            notifyTicker()
            return
        }

        val sections = HardwareParser.splitSections(res.stdout)
        val meta = HardwareParser.parseKv(sections["META"].orEmpty())
        val wifi = NetworkRules.parseWifiRadio(
            cmdWifiStatus = sections["WIFI_STATUS"].orEmpty(),
            connectInfo = sections["WIFI_INFO"].orEmpty(),
            dumpsysBw = sections["WIFI_BW"].orEmpty(),
        )
        val operStates = NetworkRules.parseOperStates(sections["OPERSTATES"].orEmpty())
        val rawIfaces = NetworkRules.parseProcNetDev(sections["NET_DEV"].orEmpty())
        val ifaces = NetworkRules.diffIfaceRates(
            prev = prevIfaces,
            curr = rawIfaces,
            dtMs = if (prevIfacesAtMs > 0L) tNow - prevIfacesAtMs else 0L,
            operStates = operStates,
        )
        prevIfaces = rawIfaces
        prevIfacesAtMs = tNow

        val rawUids = NetworkRules.parseBpfUidStats(sections["BPF_UID"].orEmpty())
        var topApps = prev.topApps
        var topReady = prev.topAppsReady
        if (rawUids.isNotEmpty()) {
            maybeRefreshUidMap(tNow)
            if (prevUids.isNotEmpty() && tNow - prevUidsAtMs in NetworkRules.MIN_DIFF_MS..NetworkRules.MAX_DIFF_MS) {
                topApps = NetworkRules.diffUidRates(
                    prev = prevUids,
                    curr = rawUids,
                    dtMs = tNow - prevUidsAtMs,
                    uidToPkg = uidToPkgCache,
                    labelResolver = ::resolveAppLabel,
                )
                topReady = true
            }
            prevUids = rawUids
            prevUidsAtMs = tNow
        }

        val ports = NetworkRules.parseSsOutput(
            countsLine = sections["SS_COUNTS"].orEmpty(),
            listenText = sections["SS_LISTEN"].orEmpty(),
            adbTcpProp = meta["adb_tcp_port"].orEmpty(),
        )
        val ipv4 = runCatching { LinkRules.ipv4(LinkWatch.current()?.addresses.orEmpty()) }.getOrNull()
            ?: meta["ip_v4"].orEmpty()
        val gwFallback = meta["gw_v4"].orEmpty()
        val adbEndpoint = NetworkRules.formatAdbEndpoint(ipv4, ports.wirelessAdbPort)
        val privateDns = NetworkRules.parsePrivateDns(meta["pdns_mode"].orEmpty(), meta["pdns_spec"].orEmpty())
        val proxy = NetworkRules.parseProxy(sections["CONN_PROXY"].orEmpty(), meta["http_proxy"].orEmpty())

        _snapshot.value = prev.copy(
            suChecked = true,
            suGranted = true,
            busy = false,
            wifiRadio = wifi,
            ifaces = ifaces,
            ipv4Fallback = ipv4,
            gatewayFallback = gwFallback,
            adbWirelessEndpoint = adbEndpoint,
            adbLoopbackPort = ports.loopbackAdbPort,
            privateDns = privateDns,
            proxy = proxy,
            topApps = topApps,
            topAppsReady = topReady,
            ports = ports,
            lastUpdatedMs = tNow,
        )
        notifyTicker()
    }

    fun probeLatency() {
        ensurePrefsLoaded()
        if (_staged.value != null || (isRobolectric() && !customRunnerSet)) return
        val cur = _snapshot.value
        if (cur.latency.probing) return
        _snapshot.value = cur.copy(latency = cur.latency.copy(probing = true))
        executor().execute {
            val link = runCatching { LinkWatch.current() }.getOrNull()
            val gateway = LinkRules.gateway(link?.gateways.orEmpty())
                ?: _snapshot.value.gatewayFallback.takeIf { it.isNotBlank() }
            val pubTarget = NetworkRules.resolvePublicHopTarget(link?.dns.orEmpty(), gateway)
            val customHost = _snapshot.value.customProbeHost.takeIf { it.isNotBlank() }
            val script = NetworkRules.buildLatencyBatchScript(gateway, pubTarget, customHost)
            if (script.isEmpty()) {
                _snapshot.value = _snapshot.value.copy(latency = _snapshot.value.latency.copy(probing = false))
                return@execute
            }
            val res = runner.run(script, timeoutMs = 15_000L)
            val sections = HardwareParser.splitSections(res.stdout)

            fun parseHop(key: String, fallbackTarget: String?): NetworkRules.HopResult? {
                val raw = sections[key] ?: return fallbackTarget?.takeIf { it.isNotBlank() }?.let {
                    NetworkRules.HopResult(target = it, reachable = false, lossPct = 100, error = "timeout")
                }
                var target = fallbackTarget.orEmpty()
                var rc = 0
                val body = StringBuilder()
                for (line in raw.lineSequence()) {
                    when {
                        line.startsWith("target=") -> target = line.removePrefix("target=").trim()
                        line.startsWith("rc=") -> rc = line.removePrefix("rc=").trim().toIntOrNull() ?: 1
                        else -> body.append(line).append('\n')
                    }
                }
                return NetworkRules.parsePingOutput(target, rc, body.toString())
            }

            _snapshot.value = _snapshot.value.copy(
                latency = NetworkRules.LatencySnapshot(
                    gateway = parseHop("HOP_GW", gateway),
                    publicDns = parseHop("HOP_PUB", pubTarget),
                    customHost = if (customHost != null) parseHop("HOP_CUSTOM", customHost) else null,
                    probing = false,
                    lastUpdatedMs = nowMs(),
                ),
            )
            notifyTicker()
        }
    }

    fun queryExitIp() {
        if (_staged.value != null || (isRobolectric() && !customRunnerSet)) return
        val cur = _snapshot.value
        if (cur.exitIp.loading) return
        _snapshot.value = cur.copy(exitIp = cur.exitIp.copy(loading = true, error = ""))
        val proxy = cur.proxy
        executor().execute {
            val cmd = NetworkRules.buildExitIpCmd(proxy)
            val res = runner.run(cmd, timeoutMs = 12_000L)
            val parsed = NetworkRules.parseExitIpOutput(res.stdout)
            _snapshot.value = _snapshot.value.copy(
                exitIp = parsed.copy(loading = false, checkedAtMs = nowMs()),
            )
            notifyTicker()
        }
    }

    fun setPrivateDns(mode: NetworkRules.PrivateDnsMode, specifier: String? = null) {
        if (_staged.value != null) return
        val cmd = NetworkRules.buildSetPrivateDnsCmd(mode, specifier) ?: run {
            _snapshot.value = _snapshot.value.copy(actionStatus = "invalid_host", actionOk = false)
            return
        }
        if (mode == NetworkRules.PrivateDnsMode.HOSTNAME && !specifier.isNullOrBlank()) {
            saveCustomDotHost(specifier)
        }
        runOp(cmd, okMsg = "private_dns_ok", refreshAfter = true)
    }

    fun reconnectWifi() {
        if (_staged.value != null) return
        runOp(NetworkRules.buildReconnectWifiCmd(), okMsg = "wifi_reconnected", refreshAfter = true, timeoutMs = 8_000L)
    }

    fun forceStopPackage(pkg: String) {
        if (_staged.value != null) return
        val cmd = NetworkRules.buildForceStopCmd(pkg) ?: return
        runOp(cmd, okMsg = "stopped", refreshAfter = true)
    }

    private fun runOp(cmd: String, okMsg: String, refreshAfter: Boolean, timeoutMs: Long = 6_000L) {
        if (isRobolectric() && !customRunnerSet) return
        _snapshot.value = _snapshot.value.copy(actionBusy = true, actionStatus = "")
        executor().execute {
            val res = runner.run(cmd, timeoutMs = timeoutMs)
            val ok = res.exitCode == 0
            _snapshot.value = _snapshot.value.copy(
                actionBusy = false,
                actionOk = ok,
                actionStatus = if (ok) okMsg else res.stderr.trim().ifEmpty { "exit_${res.exitCode}" },
            )
            if (refreshAfter) runFastProbeLocked() else notifyTicker()
        }
    }

    // --- Staging & test hooks ---

    fun stageFullSample() {
        _staged.value = NetworkRules.NetworkDiagSnapshot(
            suChecked = true,
            suGranted = true,
            wifiRadio = NetworkRules.WifiRadio(
                connected = true,
                ssid = "Studio-5G",
                standard = "11ax",
                freqMhz = 5180,
                channelWidthMhz = 160,
                rssiDbm = -48,
                txLinkMbps = 2161,
                rxLinkMbps = 1921,
            ),
            ifaces = listOf(
                NetworkRules.IfaceStats("wlan0", "up", true, 1_200_000_000L, 450_000_000L, 2_400_000.0, 320_000.0),
                NetworkRules.IfaceStats("tun0", "up", true, 900_000_000L, 120_000_000L, 1_900_000.0, 180_000.0),
            ),
            adbWirelessEndpoint = "192.0.2.10:5555",
            privateDns = NetworkRules.PrivateDnsConfig(NetworkRules.PrivateDnsMode.OPPORTUNISTIC, ""),
            proxy = NetworkRules.ProxyInfo(enabled = true, host = "127.0.0.1", port = 8080),
            latency = NetworkRules.LatencySnapshot(
                gateway = NetworkRules.HopResult("192.0.2.1", true, 2.4, 1.8, 3.2, 0.5, 0),
                publicDns = NetworkRules.HopResult("1.1.1.1", true, 24.3, 21.0, 29.1, 3.1, 0),
                customHost = NetworkRules.HopResult("198.51.100.5", true, 11.2, 10.0, 13.0, 1.2, 0),
            ),
            topApps = listOf(
                NetworkRules.AppRate(10123, "com.example.browser", "Browser", 1_500_000.0, 120_000.0, 1_620_000.0, true),
                NetworkRules.AppRate(10124, "com.example.sync", "Sync", 240_000.0, 64_000.0, 304_000.0, true),
            ),
            topAppsReady = true,
            ports = NetworkRules.PortsSummary(
                tcpEstab = 18,
                udpCount = 12,
                listenCount = 3,
                listeners = listOf(
                    NetworkRules.ListenEntry("tcp", "*", 5555, "adbd", "ADB"),
                    NetworkRules.ListenEntry("tcp", "127.0.0.1", 8080, "proxy", "Proxy"),
                    NetworkRules.ListenEntry("tcp", "127.0.0.1", 2222, "terminal", "VM"),
                ),
                wirelessAdbPort = 5555,
            ),
            exitIp = NetworkRules.ExitIpInfo(ip = "203.0.113.42", viaProxy = true),
            customProbeHost = "198.51.100.5",
            customDotHost = "dns.google",
        )
    }

    fun clearStage() {
        _staged.value = null
    }

    internal fun setStateForTest(snapshot: NetworkRules.NetworkDiagSnapshot) {
        _snapshot.value = snapshot
    }

    internal fun setRunnerForTest(testRunner: ShellRunner?) {
        if (testRunner == null) {
            runner = SuShellRunner
            customRunnerSet = false
        } else {
            runner = testRunner
            customRunnerSet = true
            prefsLoaded = true
        }
    }

    internal fun resetForTest() {
        runner = SuShellRunner
        customRunnerSet = false
        _staged.value = null
        prefsLoaded = false
        prefsFile = null
        prevIfaces = emptyList()
        prevIfacesAtMs = 0L
        prevUids = emptyMap()
        prevUidsAtMs = 0L
        uidToPkgCache = emptyMap()
        uidCacheAtMs = 0L
        lastBarPollAtMs = 0L
        barPollBusy = false
        _snapshot.value = NetworkRules.NetworkDiagSnapshot()
    }
}
