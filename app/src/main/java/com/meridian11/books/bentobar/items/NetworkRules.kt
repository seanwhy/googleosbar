package com.meridian11.books.bentobar.items

import androidx.compose.runtime.Immutable
import com.meridian11.books.bentobar.hardware.HardwareParser
import com.meridian11.books.bentobar.util.Fmt
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure models, strict shell validators, parsers, and command builders for the enhanced
 * Network panel (Wi-Fi radio telemetry, per-interface rates, 3-hop latency probes,
 * real-time per-UID speeds, listening ports, wireless ADB endpoint, Private DNS presets,
 * proxy detection, and on-demand exit IP lookup).
 *
 * Zero Android imports and zero direct networking APIs so every rule stays JVM-testable
 * and compliant with `OneWayOutTest`.
 */
object NetworkRules {
    @Immutable
    data class WifiRadio(
        val connected: Boolean = false,
        val ssid: String = "",
        val standard: String = "",
        val freqMhz: Int = 0,
        val channelWidthMhz: Int = 0,
        val rssiDbm: Int = -127,
        val txLinkMbps: Int = 0,
        val rxLinkMbps: Int = 0,
    ) {
        val bandLabel: String
            get() = bandOf(freqMhz)

        val channel: Int
            get() = freqToChannel(freqMhz)

        val generationLabel: String
            get() = generationOf(standard, freqMhz)

        val signalLevel: Int
            get() = signalLevelOf(rssiDbm)

        val hasRssi: Boolean
            get() = connected && rssiDbm in -120..-1
    }

    @Immutable
    data class IfaceCounters(
        val name: String,
        val rxBytes: Long,
        val txBytes: Long,
    )

    @Immutable
    data class IfaceOperState(
        val state: String,
        val up: Boolean,
    )

    @Immutable
    data class IfaceStats(
        val name: String,
        val operState: String = "unknown",
        val up: Boolean = false,
        val rxBytes: Long = 0L,
        val txBytes: Long = 0L,
        val rxRateBps: Double = 0.0,
        val txRateBps: Double = 0.0,
    )

    @Immutable
    data class HopResult(
        val target: String = "",
        val reachable: Boolean = false,
        val avgMs: Double? = null,
        val minMs: Double? = null,
        val maxMs: Double? = null,
        val jitterMs: Double? = null,
        val lossPct: Int = 100,
        val error: String = "",
    )

    @Immutable
    data class LatencySnapshot(
        val gateway: HopResult? = null,
        val publicDns: HopResult? = null,
        val customHost: HopResult? = null,
        val probing: Boolean = false,
        val lastUpdatedMs: Long = 0L,
    )

    @Immutable
    data class UidCounters(
        val uid: Int,
        val rxPackets: Long,
        val rxBytes: Long,
        val txPackets: Long,
        val txBytes: Long,
    )

    @Immutable
    data class AppRate(
        val uid: Int,
        val pkg: String,
        val label: String,
        val rxBps: Double,
        val txBps: Double,
        val totalBps: Double,
        val stoppable: Boolean,
    )

    @Immutable
    data class ListenEntry(
        val proto: String,
        val localAddr: String,
        val port: Int,
        val process: String,
        val tag: String,
    )

    @Immutable
    data class PortsSummary(
        val tcpEstab: Int = 0,
        val udpCount: Int = 0,
        val listenCount: Int = 0,
        val listeners: List<ListenEntry> = emptyList(),
        val wirelessAdbPort: Int? = null,
        val loopbackAdbPort: Int? = null,
    )

    @Immutable
    data class ProxyInfo(
        val enabled: Boolean = false,
        val host: String = "",
        val port: Int = 0,
    ) {
        val label: String
            get() = if (enabled && host.isNotEmpty() && port > 0) "$host:$port" else ""
    }

    enum class PrivateDnsMode(val cli: String) {
        OFF("off"),
        OPPORTUNISTIC("opportunistic"),
        HOSTNAME("hostname");

        companion object {
            fun fromCli(raw: String?): PrivateDnsMode = when (raw?.trim()?.lowercase(Locale.US)) {
                "off" -> OFF
                "hostname" -> HOSTNAME
                else -> OPPORTUNISTIC
            }
        }
    }

    @Immutable
    data class PrivateDnsConfig(
        val mode: PrivateDnsMode = PrivateDnsMode.OPPORTUNISTIC,
        val specifier: String = "",
    )

    @Immutable
    data class ExitIpInfo(
        val ip: String = "",
        val viaProxy: Boolean = false,
        val loading: Boolean = false,
        val error: String = "",
        val checkedAtMs: Long = 0L,
    )

    @Immutable
    data class NetworkDiagSnapshot(
        val suChecked: Boolean = false,
        val suGranted: Boolean = false,
        val busy: Boolean = false,
        val wifiRadio: WifiRadio = WifiRadio(),
        val ifaces: List<IfaceStats> = emptyList(),
        val ipv4Fallback: String = "",
        val gatewayFallback: String = "",
        val adbWirelessEndpoint: String = "",
        val adbLoopbackPort: Int? = null,
        val privateDns: PrivateDnsConfig = PrivateDnsConfig(),
        val proxy: ProxyInfo = ProxyInfo(),
        val latency: LatencySnapshot = LatencySnapshot(),
        val topApps: List<AppRate> = emptyList(),
        val topAppsReady: Boolean = false,
        val ports: PortsSummary = PortsSummary(),
        val exitIp: ExitIpInfo = ExitIpInfo(),
        val customProbeHost: String = "",
        val customDotHost: String = "",
        val actionBusy: Boolean = false,
        val actionStatus: String = "",
        val actionOk: Boolean = true,
        val lastUpdatedMs: Long = 0L,
    )

    val DOT_PRESETS = listOf("dns.google", "one.one.one.one", "dns.quad9.net")
    const val DEFAULT_PUBLIC_DNS_TARGET = "1.1.1.1"
    const val MIN_DIFF_MS = 400L
    const val MAX_DIFF_MS = 30_000L

    private val IPV4_RE = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val IPV6_RE = Regex("""^[0-9a-fA-F:]{2,45}$""")
    private val HOST_LABEL_RE = Regex("""^[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$""")
    private val SAFE_IFACE_RE = Regex("""^[a-zA-Z0-9_.-]{1,24}$""")
    private val SAFE_IP_OUT_RE = Regex("""^[0-9a-fA-F.:]{3,45}$""")

    private val IGNORED_IFACE_PREFIXES = listOf(
        "lo", "dummy", "ifb", "tunl", "gre", "erspan", "ip_vti", "ip6_", "sit", "p2p", "wifi-aware",
    )

    private val SYSTEM_UID_LABELS = mapOf(
        0 to "root",
        1000 to "android",
        1010 to "wifi",
        1020 to "mdns",
        1051 to "netd",
        1052 to "dnsmasq",
        1073 to "netstack",
        2000 to "shell",
        9999 to "nobody",
    )

    // --- Validators ---

    fun isValidIpv4(raw: String): Boolean {
        val m = IPV4_RE.matchEntire(raw.trim()) ?: return false
        return (1..4).all { idx ->
            val part = m.groupValues[idx].toIntOrNull() ?: return false
            part in 0..255
        }
    }

    fun isValidIpv6(raw: String): Boolean {
        val s = raw.trim()
        if (':' !in s || !IPV6_RE.matches(s)) return false
        if (s.contains(":::")) return false
        if (s.indexOf("::") != s.lastIndexOf("::")) return false
        val parts = s.split(':').filter { it.isNotEmpty() }
        return parts.size in 1..8 && parts.all { it.length in 1..4 }
    }

    fun isValidPrivateDnsHost(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty() || s.length > 253 || '.' !in s) return false
        if (isValidIpv4(s) || ':' in s) return false
        val labels = s.split('.')
        return labels.size >= 2 && labels.all { HOST_LABEL_RE.matches(it) }
    }

    fun isValidHost(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty() || s.length > 253) return false
        if (isValidIpv4(s) || isValidIpv6(s)) return true
        val labels = s.split('.')
        return labels.all { HOST_LABEL_RE.matches(it) }
    }

    fun isValidPort(port: Int): Boolean = port in 1..65535

    fun isSafeIfaceName(name: String): Boolean = SAFE_IFACE_RE.matches(name.trim())

    fun isStoppablePackage(pkg: String): Boolean = HardwareParser.isKillablePackage(pkg)

    fun isPublicIpv4(raw: String): Boolean {
        val s = raw.trim()
        if (!isValidIpv4(s)) return false
        val o = s.split('.').map { it.toInt() }
        return when {
            o[0] == 10 -> false
            o[0] == 127 -> false
            o[0] == 0 -> false
            o[0] == 169 && o[1] == 254 -> false
            o[0] == 172 && o[1] in 16..31 -> false
            o[0] == 192 && o[1] == 168 -> false
            o[0] == 100 && o[1] in 64..127 -> false
            o[0] >= 224 -> false
            else -> true
        }
    }

    // --- Radio helpers ---

    fun bandOf(freqMhz: Int): String = when (freqMhz) {
        in 2400..2500 -> "2.4 GHz"
        in 5000..5924 -> "5 GHz"
        in 5925..7125 -> "6 GHz"
        else -> ""
    }

    fun freqToChannel(freqMhz: Int): Int = when {
        freqMhz == 2484 -> 14
        freqMhz in 2412..2472 -> (freqMhz - 2407) / 5
        freqMhz in 5000..5924 -> (freqMhz - 5000) / 5
        freqMhz in 5925..7125 -> (freqMhz - 5950) / 5
        else -> 0
    }

    fun generationOf(standardRaw: String, freqMhz: Int): String {
        val s = standardRaw.trim().lowercase(Locale.US)
        return when {
            "11be" in s || s == "7" -> "Wi-Fi 7"
            "11ax" in s || s == "6" -> if (freqMhz >= 5925) "Wi-Fi 6E" else "Wi-Fi 6"
            "11ac" in s || s == "5" -> "Wi-Fi 5"
            "11n" in s || s == "4" -> "Wi-Fi 4"
            "11g" in s || "11a" in s -> "Wi-Fi 3"
            "11b" in s -> "Wi-Fi 1"
            else -> ""
        }
    }

    fun signalLevelOf(rssiDbm: Int): Int = when {
        rssiDbm < -120 || rssiDbm > -1 -> 0
        rssiDbm >= -55 -> 4
        rssiDbm >= -65 -> 3
        rssiDbm >= -75 -> 2
        rssiDbm >= -85 -> 1
        else -> 0
    }

    fun parseWifiRadio(cmdWifiStatus: String, connectInfo: String, dumpsysBw: String = ""): WifiRadio {
        val statusLine = cmdWifiStatus.lineSequence()
            .firstOrNull { it.trimStart().startsWith("WifiInfo:") }
            .orEmpty()

        fun matchInt(pattern: Regex, src: String): Int? =
            pattern.find(src)?.groupValues?.getOrNull(1)?.toIntOrNull()

        fun matchStr(pattern: Regex, src: String): String? =
            pattern.find(src)?.groupValues?.getOrNull(1)?.trim()

        var ssid = matchStr(Regex("""SSID:\s*"([^"]*)""""), statusLine).orEmpty()
        if (ssid.isEmpty()) {
            val rawUnquoted = matchStr(Regex("""SSID:\s*([^,]+)"""), statusLine).orEmpty()
            if (rawUnquoted.isNotEmpty() && !rawUnquoted.contains("unknown ssid", ignoreCase = true)) {
                ssid = rawUnquoted
            }
        }
        var standard = matchStr(Regex("""Wi-Fi standard:\s*([A-Za-z0-9._-]+)"""), statusLine).orEmpty()
        var rssi = matchInt(Regex("""RSSI:\s*(-?\d+)"""), statusLine) ?: -127
        var txMbps = matchInt(Regex("""Tx Link speed:\s*(-?\d+)\s*Mbps"""), statusLine)
            ?: matchInt(Regex("""Link speed:\s*(-?\d+)\s*Mbps"""), statusLine)
            ?: 0
        var rxMbps = matchInt(Regex("""Rx Link speed:\s*(-?\d+)\s*Mbps"""), statusLine) ?: 0
        var freq = matchInt(Regex("""Frequency:\s*(-?\d+)\s*MHz"""), statusLine) ?: 0
        var chWidth = 0

        // Supplement or fallback from driver connect_info (e.g. /sys/class/net/wlan0/connect_info)
        for (raw in connectInfo.lineSequence()) {
            val line = raw.trim()
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val k = line.substring(0, colon).trim().lowercase(Locale.US)
            val v = line.substring(colon + 1).trim()
            when (k) {
                "ssid" -> if (ssid.isEmpty() && v.isNotEmpty()) ssid = v
                "dot11mode" -> if (standard.isEmpty() && v.isNotEmpty()) standard = v
                "freq" -> if (freq <= 0) v.toIntOrNull()?.let { if (it > 0) freq = it }
                "ch_width" -> {
                    Regex("""(\d+)\s*MHz""", RegexOption.IGNORE_CASE).find(v)?.groupValues?.getOrNull(1)
                        ?.toIntOrNull()?.let { chWidth = it }
                }
                "signal" -> if (rssi !in -120..-1) {
                    Regex("""(-?\d+)""").find(v)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { rssi = it }
                }
                "tx_bit_rate" -> if (txMbps <= 0) {
                    v.toIntOrNull()?.let { if (it > 0) txMbps = if (it > 10_000) it / 10 else it }
                }
                "rx_bit_rate" -> if (rxMbps <= 0) {
                    v.toIntOrNull()?.let { if (it > 0) rxMbps = if (it > 10_000) it / 10 else it }
                }
            }
        }

        if (chWidth <= 0 && dumpsysBw.isNotBlank()) {
            val bwCode = Regex("""\bbw=(\d+)\b""").find(dumpsysBw)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: Regex("""mChannelWidth(\d+)""").find(dumpsysBw)?.groupValues?.getOrNull(1)?.toIntOrNull()
            chWidth = when (bwCode) {
                0 -> 20
                1 -> 40
                2 -> 80
                3, 4 -> 160
                5 -> 320
                else -> 0
            }
        }

        if (rssi !in -120..-1) rssi = -127
        if (freq < 0) freq = 0
        if (txMbps < 0) txMbps = 0
        if (rxMbps < 0) rxMbps = 0

        val isDisconnected = cmdWifiStatus.contains("Wifi is not connected", ignoreCase = true) ||
            statusLine.contains("DISCONNECTED", ignoreCase = true)
        val connected = !isDisconnected && (freq > 0 || (ssid.isNotEmpty() && rssi in -120..-1))

        return WifiRadio(
            connected = connected,
            ssid = if (connected) ssid else "",
            standard = if (connected) standard else "",
            freqMhz = if (connected) freq else 0,
            channelWidthMhz = if (connected) chWidth else 0,
            rssiDbm = if (connected) rssi else -127,
            txLinkMbps = if (connected) txMbps else 0,
            rxLinkMbps = if (connected) rxMbps else 0,
        )
    }

    // --- /proc/net/dev & interface states ---

    fun parseProcNetDev(text: String): List<IfaceCounters> {
        val out = ArrayList<IfaceCounters>()
        for (raw in text.lineSequence()) {
            val colon = raw.indexOf(':')
            if (colon <= 0) continue
            val name = raw.substring(0, colon).trim()
            if (!isSafeIfaceName(name)) continue
            if (IGNORED_IFACE_PREFIXES.any { name == it || name.startsWith(it) }) continue
            val cols = raw.substring(colon + 1).trim().split(Regex("\\s+"))
            if (cols.size < 9) continue
            val rxBytes = cols[0].toLongOrNull()?.coerceAtLeast(0L) ?: continue
            val txBytes = cols[8].toLongOrNull()?.coerceAtLeast(0L) ?: continue
            out.add(IfaceCounters(name = name, rxBytes = rxBytes, txBytes = txBytes))
        }
        return out
    }

    fun parseOperStates(text: String): Map<String, IfaceOperState> {
        val out = LinkedHashMap<String, IfaceOperState>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || '=' !in line) continue
            val tokens = line.split(Regex("\\s+"))
            val kv = tokens[0]
            val eq = kv.indexOf('=')
            if (eq <= 0) continue
            val name = kv.substring(0, eq).trim()
            if (!isSafeIfaceName(name)) continue
            val state = kv.substring(eq + 1).trim().lowercase(Locale.US).ifEmpty { "unknown" }
            var flagsVal = 0
            for (t in tokens.drop(1)) {
                if (t.startsWith("flags=")) {
                    val hex = t.removePrefix("flags=").removePrefix("0x").removePrefix("0X")
                    flagsVal = hex.toIntOrNull(16) ?: 0
                }
            }
            val up = state == "up" || (state == "unknown" && (flagsVal and 0x1) != 0)
            out[name] = IfaceOperState(state = if (up && state == "unknown") "up" else state, up = up)
        }
        return out
    }

    private fun ifacePriority(name: String): Int = when {
        name == "wlan0" || name.startsWith("wlan") -> 0
        name == "eth0" || name.startsWith("eth") -> 1
        name.startsWith("tailscale") -> 2
        name.startsWith("tun") || name.startsWith("wg") -> 3
        name.startsWith("rmnet") || name.startsWith("usb") || name.startsWith("rndis") -> 4
        name.startsWith("avf_tap") -> 5
        else -> 6
    }

    fun diffIfaceRates(
        prev: List<IfaceCounters>,
        curr: List<IfaceCounters>,
        dtMs: Long,
        operStates: Map<String, IfaceOperState>,
    ): List<IfaceStats> {
        val prevMap = prev.associateBy { it.name }
        val validDt = dtMs in MIN_DIFF_MS..MAX_DIFF_MS
        val dtSec = if (validDt) dtMs / 1000.0 else 0.0
        val out = curr.mapNotNull { c ->
            val op = operStates[c.name]
            val up = op?.up == true
            val interesting = c.name.startsWith("wlan") || c.name.startsWith("eth") ||
                c.name.startsWith("tailscale") || c.name.startsWith("tun") ||
                c.name.startsWith("wg") || c.name.startsWith("avf_tap") ||
                up || c.rxBytes > 0L || c.txBytes > 0L
            if (!interesting) return@mapNotNull null
            val p = prevMap[c.name]
            val rxRate = if (validDt && p != null) (c.rxBytes - p.rxBytes).coerceAtLeast(0L) / dtSec else 0.0
            val txRate = if (validDt && p != null) (c.txBytes - p.txBytes).coerceAtLeast(0L) / dtSec else 0.0
            IfaceStats(
                name = c.name,
                operState = op?.state ?: if (up) "up" else "unknown",
                up = up,
                rxBytes = c.rxBytes,
                txBytes = c.txBytes,
                rxRateBps = rxRate,
                txRateBps = txRate,
            )
        }
        return out.sortedWith(compareBy<IfaceStats>({ ifacePriority(it.name) }, { !it.up }, { it.name }))
    }

    // --- BPF per-UID real-time rates ---

    private val BPF_LINE_RE = Regex("""^(\d+):\s*\{(\d+),(\d+),(\d+),(\d+),?\}""")

    fun parseBpfUidStats(text: String): Map<Int, UidCounters> {
        val out = LinkedHashMap<Int, UidCounters>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            val m = BPF_LINE_RE.matchEntire(line) ?: continue
            val uid = m.groupValues[1].toIntOrNull() ?: continue
            val rxPkts = m.groupValues[2].toLongOrNull() ?: continue
            val rxBytes = m.groupValues[3].toLongOrNull() ?: continue
            val txPkts = m.groupValues[4].toLongOrNull() ?: continue
            val txBytes = m.groupValues[5].toLongOrNull() ?: continue
            out[uid] = UidCounters(uid = uid, rxPackets = rxPkts, rxBytes = rxBytes, txPackets = txPkts, txBytes = txBytes)
        }
        return out
    }

    fun parsePmPackagesUid(text: String): Map<Int, String> {
        val out = HashMap<Int, String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (!line.startsWith("package:")) continue
            val splitIdx = line.indexOf(" uid:")
            if (splitIdx <= 8) continue
            val pkg = line.substring(8, splitIdx).trim()
            if (pkg.isEmpty()) continue
            val uidsPart = line.substring(splitIdx + 5).trim()
            for (u in uidsPart.split(',')) {
                val uid = u.trim().toIntOrNull() ?: continue
                // Keep first non-overlay package or prefer non-rro name for cleaner display
                val existing = out[uid]
                if (existing == null || (existing.contains(".overlay") && !pkg.contains(".overlay"))) {
                    out[uid] = pkg
                }
            }
        }
        return out
    }

    fun diffUidRates(
        prev: Map<Int, UidCounters>,
        curr: Map<Int, UidCounters>,
        dtMs: Long,
        uidToPkg: Map<Int, String>,
        labelResolver: (String) -> String = { it.substringAfterLast('.') },
        limit: Int = 5,
    ): List<AppRate> {
        if (prev.isEmpty() || dtMs !in MIN_DIFF_MS..MAX_DIFF_MS) return emptyList()
        val dtSec = dtMs / 1000.0
        val merged = LinkedHashMap<String, AppRate>()
        for ((uid, now) in curr) {
            val old = prev[uid] ?: continue
            val rxBps = (now.rxBytes - old.rxBytes).coerceAtLeast(0L) / dtSec
            val txBps = (now.txBytes - old.txBytes).coerceAtLeast(0L) / dtSec
            val totalBps = rxBps + txBps
            if (totalBps < 64.0) continue
            val appUid = uid % 100_000
            val pkg = uidToPkg[uid] ?: uidToPkg[appUid].orEmpty()
            val label = when {
                pkg.isNotEmpty() -> labelResolver(pkg).ifBlank { pkg.substringAfterLast('.') }
                appUid in SYSTEM_UID_LABELS -> SYSTEM_UID_LABELS.getValue(appUid)
                else -> "uid $uid"
            }
            val groupKey = if (pkg.isNotEmpty()) pkg else "uid:$appUid"
            val existing = merged[groupKey]
            if (existing == null) {
                merged[groupKey] = AppRate(
                    uid = uid,
                    pkg = pkg,
                    label = label,
                    rxBps = rxBps,
                    txBps = txBps,
                    totalBps = totalBps,
                    stoppable = pkg.isNotEmpty() && isStoppablePackage(pkg),
                )
            } else {
                merged[groupKey] = existing.copy(
                    rxBps = existing.rxBps + rxBps,
                    txBps = existing.txBps + txBps,
                    totalBps = existing.totalBps + totalBps,
                )
            }
        }
        return merged.values.sortedByDescending { it.totalBps }.take(limit)
    }

    // --- ss -tunap parsing ---

    private val SS_PROC_RE = Regex("""users:\(\("([^"]+)"(?:,pid=\d+)?(?:,fd=\d+)?\)""")

    fun classifyListenerTag(process: String, port: Int): String {
        val p = process.lowercase(Locale.US)
        return when {
            p == "adbd" -> "ADB"
            port == 22 || port == 2222 || "sshd" in p -> "SSH"
            "terminal" in p || "avf" in p || "crosvm" in p -> "VM"
            port in setOf(7890, 7891, 7892, 1080, 10808, 10809, 8080) ||
                "clash" in p || "proxy" in p || "sing-box" in p || "mihomo" in p || "xray" in p || "socks" in p -> "Proxy"
            port == 53 || "dnsmasq" in p || "mdns" in p -> "DNS"
            else -> ""
        }
    }

    private fun splitAddrPort(endpoint: String): Pair<String, Int>? {
        val s = endpoint.trim()
        val idx = s.lastIndexOf(':')
        if (idx <= 0 || idx >= s.lastIndex) return null
        val port = s.substring(idx + 1).toIntOrNull() ?: return null
        if (!isValidPort(port)) return null
        val addr = s.substring(0, idx).removePrefix("[").removeSuffix("]").substringBefore('%')
        return addr to port
    }

    private fun isWildcardAddr(addr: String): Boolean =
        addr == "*" || addr == "0.0.0.0" || addr == "::" || addr.isEmpty()

    private fun isLoopbackAddr(addr: String): Boolean =
        addr == "127.0.0.1" || addr == "::1" || addr.startsWith("127.")

    fun parseSsOutput(countsLine: String, listenText: String, adbTcpProp: String = ""): PortsSummary {
        var tcpEstab = 0
        var udpCount = 0
        var listenCount = 0
        for (part in countsLine.trim().split(Regex("\\s+"))) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val k = part.substring(0, eq)
            val v = part.substring(eq + 1).toIntOrNull()?.coerceAtLeast(0) ?: 0
            when (k) {
                "tcp_estab" -> tcpEstab = v
                "udp" -> udpCount = v
                "listen" -> listenCount = v
            }
        }

        val dedup = LinkedHashMap<String, ListenEntry>()
        var wirelessAdbPort: Int? = null
        var loopbackAdbPort: Int? = null

        for (raw in listenText.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("State") || line.startsWith("Netid")) continue
            val cols = line.split(Regex("\\s+"))
            if (cols.size < 4) continue
            val proto: String
            val localField: String
            if (cols[0].equals("tcp", ignoreCase = true) || cols[0].equals("udp", ignoreCase = true)) {
                proto = cols[0].lowercase(Locale.US)
                if (cols.size < 5) continue
                localField = cols[4]
            } else if (cols[0].equals("LISTEN", ignoreCase = true) || cols[0].equals("UNCONN", ignoreCase = true)) {
                proto = if (cols[0].equals("LISTEN", ignoreCase = true)) "tcp" else "udp"
                localField = cols[3]
            } else {
                continue
            }
            val (addr, port) = splitAddrPort(localField) ?: continue
            val proc = SS_PROC_RE.find(line)?.groupValues?.getOrNull(1).orEmpty()
            val tag = classifyListenerTag(proc, port)

            if (proc.equals("adbd", ignoreCase = true) && proto == "tcp") {
                if (isLoopbackAddr(addr)) {
                    if (loopbackAdbPort == null) loopbackAdbPort = port
                } else {
                    wirelessAdbPort = port
                }
            }

            val key = "$proto:$port:$proc"
            val existing = dedup[key]
            if (existing == null || (isLoopbackAddr(existing.localAddr) && !isLoopbackAddr(addr))) {
                dedup[key] = ListenEntry(proto = proto, localAddr = addr.ifEmpty { "*" }, port = port, process = proc, tag = tag)
            }
        }

        val propPort = adbTcpProp.trim().toIntOrNull()?.takeIf { isValidPort(it) }
        if (wirelessAdbPort == null && propPort != null && propPort != loopbackAdbPort) {
            wirelessAdbPort = propPort
        } else if (loopbackAdbPort == null && propPort != null) {
            loopbackAdbPort = propPort
        }

        val sorted = dedup.values.sortedWith(
            compareBy<ListenEntry>({ if (it.tag.isNotEmpty()) 0 else 1 }, { it.tag }, { it.port }, { it.proto })
        )
        return PortsSummary(
            tcpEstab = tcpEstab,
            udpCount = udpCount,
            listenCount = if (listenCount > 0) listenCount else sorted.size,
            listeners = sorted,
            wirelessAdbPort = wirelessAdbPort,
            loopbackAdbPort = loopbackAdbPort,
        )
    }

    // --- Ping output parsing ---

    private val LOSS_RE = Regex("""(\d+(?:\.\d+)?)%\s*packet loss""", RegexOption.IGNORE_CASE)
    private val RTT_SUMMARY_RE = Regex(
        """(?:rtt|round-trip)\s+min/avg/max/(?:mdev|stddev)\s*=\s*([0-9.]+)/([0-9.]+)/([0-9.]+)/([0-9.]+)\s*ms""",
        RegexOption.IGNORE_CASE,
    )
    private val SINGLE_TIME_RE = Regex("""time[=<]\s*([0-9.]+)\s*ms""", RegexOption.IGNORE_CASE)

    fun parsePingOutput(target: String, exitCode: Int, stdout: String): HopResult {
        if (target.isBlank()) return HopResult(target = "", reachable = false, lossPct = 100, error = "empty")
        val loss = LOSS_RE.find(stdout)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.roundToInt()?.coerceIn(0, 100)
        val summary = RTT_SUMMARY_RE.find(stdout)
        if (summary != null) {
            val minMs = summary.groupValues[1].toDoubleOrNull()
            val avgMs = summary.groupValues[2].toDoubleOrNull()
            val maxMs = summary.groupValues[3].toDoubleOrNull()
            val mdev = summary.groupValues[4].toDoubleOrNull()
            return HopResult(
                target = target,
                reachable = (loss ?: if (exitCode == 0) 0 else 100) < 100 && avgMs != null,
                avgMs = avgMs,
                minMs = minMs,
                maxMs = maxMs,
                jitterMs = mdev,
                lossPct = loss ?: 0,
            )
        }
        val times = SINGLE_TIME_RE.findAll(stdout).mapNotNull { it.groupValues[1].toDoubleOrNull() }.toList()
        if (times.isNotEmpty()) {
            val avg = times.average()
            val jitter = if (times.size > 1) {
                times.zipWithNext { a, b -> abs(a - b) }.average()
            } else 0.0
            return HopResult(
                target = target,
                reachable = true,
                avgMs = avg,
                minMs = times.minOrNull(),
                maxMs = times.maxOrNull(),
                jitterMs = jitter,
                lossPct = loss ?: 0,
            )
        }
        return HopResult(
            target = target,
            reachable = false,
            lossPct = loss ?: 100,
            error = if (exitCode == -124) "timeout" else "unreachable",
        )
    }

    // --- Proxy / Private DNS / Exit IP ---

    private val CONN_PROXY_RE = Regex("""HttpProxy:\s*\[([^\]]+)]\s*(\d+)""")

    fun parseProxy(dumpsysConn: String, globalHttpProxy: String): ProxyInfo {
        val g = globalHttpProxy.trim()
        if (g.isNotEmpty() && !g.equals("null", ignoreCase = true) && g != ":0") {
            val idx = g.lastIndexOf(':')
            if (idx > 0 && idx < g.lastIndex) {
                val host = g.substring(0, idx).removePrefix("[").removeSuffix("]").trim()
                val port = g.substring(idx + 1).trim().toIntOrNull() ?: 0
                if (isValidHost(host) && isValidPort(port)) {
                    return ProxyInfo(enabled = true, host = host, port = port)
                }
            }
        }
        val m = CONN_PROXY_RE.find(dumpsysConn)
        if (m != null) {
            val host = m.groupValues[1].trim()
            val port = m.groupValues[2].toIntOrNull() ?: 0
            if (isValidHost(host) && isValidPort(port)) {
                return ProxyInfo(enabled = true, host = host, port = port)
            }
        }
        return ProxyInfo(enabled = false)
    }

    fun parsePrivateDns(modeRaw: String, specRaw: String): PrivateDnsConfig {
        val mode = PrivateDnsMode.fromCli(modeRaw)
        val spec = specRaw.trim().let { if (it.equals("null", ignoreCase = true)) "" else it }
        return PrivateDnsConfig(mode = mode, specifier = spec)
    }

    fun parseExitIpOutput(stdout: String): ExitIpInfo {
        var ip = ""
        var viaProxy = false
        for (raw in stdout.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("exit_ip=") -> {
                    val candidate = line.removePrefix("exit_ip=").trim()
                    if (SAFE_IP_OUT_RE.matches(candidate) && (isValidIpv4(candidate) || isValidIpv6(candidate))) {
                        ip = candidate
                    }
                }
                line.startsWith("via_proxy=") -> viaProxy = line.removePrefix("via_proxy=").trim() == "1"
            }
        }
        return if (ip.isNotEmpty()) {
            ExitIpInfo(ip = ip, viaProxy = viaProxy, error = "")
        } else {
            ExitIpInfo(error = "failed")
        }
    }

    fun resolvePublicHopTarget(dnsServers: List<String>, gateway: String?): String {
        val gwPlain = gateway?.let(LinkRules::plain).orEmpty()
        val publicDns = dnsServers.map(LinkRules::plain).firstOrNull { isPublicIpv4(it) && it != gwPlain }
        return publicDns ?: DEFAULT_PUBLIC_DNS_TARGET
    }

    fun formatBarText(
        mode: String,
        downBps: Double,
        upBps: Double,
        rttMs: Double?,
        rssiDbm: Int?,
        connected: Boolean,
    ): String {
        val down = "↓" + Fmt.rate(downBps)
        val up = "↑" + Fmt.rate(upBps)
        return when (mode) {
            "down" -> down
            "up" -> up
            "total" -> Fmt.rate(downBps + upBps) + "/s"
            "rtt" -> if (rttMs != null && rttMs >= 0.0) "${rttMs.roundToInt()}ms" else "--ms"
            "rssi" -> if (connected && rssiDbm in -120..-1) "${rssiDbm}dBm" else "--"
            else -> "$down $up"
        }
    }

    // --- Shell command builders (strictly validated) ---

    val FAST_PROBE_SCRIPT: String = """
        echo "===META==="
        echo "su_ok=1"
        echo "adb_tcp_port=${'$'}(getprop service.adb.tcp.port 2>/dev/null)"
        echo "pdns_mode=${'$'}(settings get global private_dns_mode 2>/dev/null)"
        echo "pdns_spec=${'$'}(settings get global private_dns_specifier 2>/dev/null)"
        echo "http_proxy=${'$'}(settings get global http_proxy 2>/dev/null)"
        echo "gw_v4=${'$'}(ip -4 route show table all 2>/dev/null | awk '/^default via / {print ${'$'}3; exit}')"
        echo "ip_v4=${'$'}(ip -4 addr show wlan0 2>/dev/null | awk '/inet / {sub(/\/.*/, "", ${'$'}2); print ${'$'}2; exit}')"
        echo "===WIFI_STATUS==="
        cmd wifi status 2>/dev/null | head -n 12
        echo "===WIFI_INFO==="
        [ -r /sys/class/net/wlan0/connect_info ] && grep -E "^(ssid|dot11mode|freq|ch_width|signal|tx_bit_rate|rx_bit_rate):" /sys/class/net/wlan0/connect_info 2>/dev/null
        echo "===WIFI_BW==="
        if [ ! -r /sys/class/net/wlan0/connect_info ]; then
            dumpsys wifi 2>/dev/null | grep -m 1 -oE "bw=[0-9]+|mChannelWidth[0-9]+"
        fi
        echo "===NET_DEV==="
        cat /proc/net/dev 2>/dev/null
        echo "===OPERSTATES==="
        for d in /sys/class/net/*; do
            n=${'$'}(basename "${'$'}d")
            echo "${'$'}n=${'$'}(cat "${'$'}d/operstate" 2>/dev/null) flags=${'$'}(cat "${'$'}d/flags" 2>/dev/null)"
        done
        echo "===BPF_UID==="
        [ -r /sys/fs/bpf/netd_shared/map_netd_app_uid_stats_map ] && head -n 160 /sys/fs/bpf/netd_shared/map_netd_app_uid_stats_map 2>/dev/null
        echo "===SS_COUNTS==="
        ss -tunap 2>/dev/null | awk 'NR>1 { if (${'$'}1=="tcp" && ${'$'}2=="ESTAB") te++; else if (${'$'}1=="udp") u++; if (${'$'}2=="LISTEN" || ${'$'}1=="LISTEN") l++ } END { printf "tcp_estab=%d udp=%d listen=%d\n", te+0, u+0, l+0 }'
        echo "===SS_LISTEN==="
        ss -tlnp 2>/dev/null | awk 'NR<=49 || /adbd/'
        echo "===CONN_PROXY==="
        dumpsys connectivity 2>/dev/null | grep -m 1 -oE "HttpProxy: \[[^]]+\] [0-9]+"
        exit 0
    """.trimIndent()

    val PM_UID_SCRIPT: String = "pm list packages -U 2>/dev/null"

    val WIFI_RSSI_ONLY_SCRIPT: String = """
        echo "su_ok=1"
        cmd wifi status 2>/dev/null | head -n 12
    """.trimIndent()

    fun buildLatencyBatchScript(gateway: String?, publicTarget: String?, customHost: String?): String {
        val sb = StringBuilder()
        fun appendPing(section: String, host: String?, count: Int) {
            val clean = host?.trim().orEmpty()
            if (clean.isEmpty() || !isValidHost(clean)) return
            val bin = if (':' in clean) "ping6" else "ping"
            sb.append("echo \"===").append(section).append("===\"\n")
            sb.append("echo \"target=").append(clean).append("\"\n")
            sb.append("timeout 4 ").append(bin).append(" -c ").append(count.coerceIn(1, 5))
                .append(" -W 1 -i 0.2 ").append(clean).append(" 2>&1\n")
            sb.append("echo \"rc=$?\"\n")
        }
        appendPing("HOP_GW", gateway, 3)
        appendPing("HOP_PUB", publicTarget, 3)
        appendPing("HOP_CUSTOM", customHost, 3)
        return sb.toString().trimEnd()
    }

    fun buildSinglePingCmd(host: String): String? {
        val clean = host.trim()
        if (!isValidHost(clean)) return null
        val bin = if (':' in clean) "ping6" else "ping"
        return "timeout 3 $bin -c 1 -W 1 $clean 2>&1"
    }

    fun buildReconnectWifiCmd(): String =
        "cmd wifi set-wifi-enabled disabled; sleep 1; cmd wifi set-wifi-enabled enabled"

    fun buildSetPrivateDnsCmd(mode: PrivateDnsMode, specifier: String? = null): String? = when (mode) {
        PrivateDnsMode.OFF -> "settings put global private_dns_mode off"
        PrivateDnsMode.OPPORTUNISTIC -> "settings put global private_dns_mode opportunistic"
        PrivateDnsMode.HOSTNAME -> {
            val host = specifier?.trim().orEmpty()
            if (!isValidPrivateDnsHost(host)) null
            else "settings put global private_dns_specifier $host; settings put global private_dns_mode hostname"
        }
    }

    fun buildExitIpCmd(proxy: ProxyInfo?): String {
        val hasValidProxy = proxy != null && proxy.enabled && isValidHost(proxy.host) && isValidPort(proxy.port)
        return if (hasValidProxy) {
            val proxyHost = if (':' in proxy.host) "[${proxy.host}]" else proxy.host
            val px = "http://$proxyHost:${proxy.port}"
            """
            IP=$(timeout 5 curl -fsS -m 4 -x $px https://api.ipify.org 2>/dev/null || true)
            if [ -n "${'$'}IP" ]; then
                echo "via_proxy=1"
                echo "exit_ip=${'$'}IP"
            else
                IP=$(timeout 5 curl -fsS -m 4 https://api.ipify.org 2>/dev/null || timeout 5 curl -fsS -m 4 https://icanhazip.com 2>/dev/null || true)
                echo "via_proxy=0"
                echo "exit_ip=${'$'}IP"
            fi
            """.trimIndent()
        } else {
            """
            IP=$(timeout 5 curl -fsS -m 4 https://api.ipify.org 2>/dev/null || timeout 5 curl -fsS -m 4 https://icanhazip.com 2>/dev/null || true)
            echo "via_proxy=0"
            echo "exit_ip=${'$'}IP"
            """.trimIndent()
        }
    }

    fun buildForceStopCmd(pkg: String): String? {
        val clean = pkg.trim()
        if (!isStoppablePackage(clean)) return null
        return "am force-stop $clean"
    }

    fun formatBytesCompact(bps: Double): String = Fmt.rate(bps)

    fun formatLatency(ms: Double?): String = when {
        ms == null -> "--"
        ms < 10.0 -> String.format(Locale.US, "%.1f ms", ms)
        else -> String.format(Locale.US, "%.0f ms", ms)
    }

    fun formatAdbEndpoint(ip: String, port: Int?): String {
        if (port == null || !isValidPort(port)) return ""
        val cleanIp = ip.trim()
        if (!isValidIpv4(cleanIp) && !isValidIpv6(cleanIp)) return ""
        return if (':' in cleanIp) "[$cleanIp]:$port" else "$cleanIp:$port"
    }
}
