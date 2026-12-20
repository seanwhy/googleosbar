package com.meridian11.books.bentobar.items

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Immutable
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.Kept
import com.meridian11.books.bentobar.hardware.SuShellRunner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

@Immutable
data class LinuxVmSnapshot(
    val checked: Boolean = false,
    val loading: Boolean = false,
    val actingUnit: String? = null,
    val vmReachable: Boolean = false,
    val bridgeOutdated: Boolean = false,
    val bootWatching: Boolean = false,
    val vm: VmHostStats = VmHostStats(),
    val allowlist: List<String> = LinuxVmRules.DEFAULT_ALLOWLIST,
    val services: List<VmServiceInfo> = emptyList(),
    val selectedLogUnit: String? = null,
    val logsLoading: Boolean = false,
    val logs: List<String> = emptyList(),
    val logsError: String? = null,
    val statusMessage: String = "",
    val statusOk: Boolean = true,
    val updatedAtMs: Long = 0L,
)

/**
 * Coordinates polling, allowlisted systemd actions, journal log inspection,
 * and unlock-triggered silent VM launch / keep-alive for [LinuxVmItem].
 */
object LinuxVmController {
    private const val KEPT_FOLDER = "linuxvm"
    private const val KEPT_KEEP_ALIVE = "keep_alive"
    private const val NORMAL_POLL_MS = 15_000L
    private const val FAST_POLL_MS = 2_000L
    private const val MIN_GAP_MS = 1_500L
    private const val SELF_RESTART_DELAY_MS = 2_500L

    private val defaultExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "BentoBar-LinuxVm").apply { isDaemon = true }
    }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val _state = MutableStateFlow(LinuxVmSnapshot())
    val state: StateFlow<LinuxVmSnapshot> = _state.asStateFlow()

    private val _keepAliveEnabled = MutableStateFlow(true)
    val keepAliveEnabled: StateFlow<Boolean> = _keepAliveEnabled.asStateFlow()

    @Volatile private var live = false
    @Volatile private var lastPollMs = 0L
    @Volatile private var inFlightRefresh = false

    internal var fetchServicesImpl: () -> VmFetchResult = { VmServicesBridge.fetchServices() }
    internal var postActionImpl: (String, String) -> VmServiceActionReply = { unit, action ->
        VmServicesBridge.postServiceAction(unit, action)
    }
    internal var fetchLogsImpl: (String, Int) -> VmServiceLogsReply = { unit, lines ->
        VmServicesBridge.fetchLogs(unit, lines)
    }
    internal var postAllowlistImpl: (String, String) -> VmAllowlistReply = { op, unit ->
        VmServicesBridge.postAllowlist(op, unit)
    }
    internal var wakeVmImpl: (TerminalWakeReason) -> Boolean = { reason ->
        AiUsageTerminal.maybeWake(reason)
    }
    internal var launchSilentImpl: () -> Boolean = ::defaultLaunchSilent
    internal var launchInteractiveImpl: () -> Boolean = { AiUsageTerminal.launchInteractive() }
    internal var clockNowMs: () -> Long = { System.currentTimeMillis() }
    internal var executor: (Runnable) -> Unit = { r -> defaultExecutor.execute(r) }
    internal var delayedRunner: (Long, Runnable) -> Unit = { delayMs, r ->
        runCatching { mainHandler.postDelayed(r, delayMs) }
    }

    fun init(context: Context) {
        runCatching {
            val kept = Kept.own(KEPT_FOLDER)
            when (kept.read(KEPT_KEEP_ALIVE)?.text?.trim()) {
                "0" -> _keepAliveEnabled.value = false
                "1" -> _keepAliveEnabled.value = true
            }
        }
    }

    fun setKeepAliveEnabled(enabled: Boolean) {
        if (_keepAliveEnabled.value == enabled) return
        _keepAliveEnabled.value = enabled
        runCatching {
            Background.executor("linuxvm-pref").execute {
                runCatching {
                    Kept.own(KEPT_FOLDER).write(KEPT_KEEP_ALIVE, if (enabled) "1" else "0", clockNowMs())
                }
            }
        }
    }

    fun onLive() {
        live = true
        refresh(force = false)
    }

    fun onIdle() {
        live = false
    }

    fun tick(nowMs: Long = clockNowMs()) {
        if (!live) return
        val interval = if (_state.value.bootWatching || AiUsageTerminal.isBootWatching()) FAST_POLL_MS else NORMAL_POLL_MS
        if (nowMs - lastPollMs >= interval) {
            refresh(force = false)
        }
    }

    fun refresh(force: Boolean = true) {
        val now = clockNowMs()
        if (inFlightRefresh && !force) return
        if (!force && lastPollMs != 0L && now - lastPollMs < MIN_GAP_MS) return
        lastPollMs = now
        inFlightRefresh = true
        _state.value = _state.value.copy(loading = true)
        executor(Runnable {
            try {
                val res = runCatching { fetchServicesImpl() }.getOrElse { VmFetchResult(reachable = false) }
                applyFetchResult(res)
            } finally {
                inFlightRefresh = false
                runCatching { Ticker.refresh(LinuxVmRules.TYPE) }
            }
        })
    }

    fun ensureVmReady(reason: TerminalWakeReason) {
        lastPollMs = clockNowMs()
        inFlightRefresh = true
        _state.value = _state.value.copy(loading = true)
        executor(Runnable {
            try {
                val res = runCatching { fetchServicesImpl() }.getOrElse { VmFetchResult(reachable = false) }
                applyFetchResult(res)
                if (!res.reachable && _keepAliveEnabled.value) {
                    val woke = runCatching { wakeVmImpl(reason) }.getOrDefault(false)
                    if (woke) {
                        _state.value = _state.value.copy(bootWatching = true)
                    }
                }
            } finally {
                inFlightRefresh = false
                runCatching { Ticker.refresh(LinuxVmRules.TYPE) }
            }
        })
    }

    private fun applyFetchResult(res: VmFetchResult) {
        val cur = _state.value
        val now = clockNowMs()
        if (!res.reachable) {
            _state.value = cur.copy(
                checked = true,
                loading = false,
                vmReachable = false,
                bridgeOutdated = false,
                bootWatching = AiUsageTerminal.isBootWatching(),
                updatedAtMs = now,
            )
            return
        }
        if (res.bridgeOutdated || res.response == null) {
            AiUsageTerminal.onDaemonReachable(hasValidSnapshot = true)
            _state.value = cur.copy(
                checked = true,
                loading = false,
                vmReachable = true,
                bridgeOutdated = true,
                bootWatching = false,
                updatedAtMs = now,
            )
            return
        }
        val body = res.response
        AiUsageTerminal.onDaemonReachable(hasValidSnapshot = true)
        _state.value = cur.copy(
            checked = true,
            loading = false,
            vmReachable = true,
            bridgeOutdated = false,
            bootWatching = false,
            vm = body.vm,
            allowlist = body.allowlist.ifEmpty { LinuxVmRules.DEFAULT_ALLOWLIST },
            services = body.services,
            updatedAtMs = now,
        )
    }

    fun performServiceAction(unit: String, action: String) {
        val norm = LinuxVmRules.normalizeUnitName(unit) ?: return
        val act = action.trim().lowercase()
        if (!LinuxVmRules.isAllowedAction(act)) return
        if (LinuxVmRules.isStopProtected(norm) && (act == "stop" || act == "disable")) return
        if (_state.value.actingUnit != null) return

        _state.value = _state.value.copy(
            actingUnit = norm,
            statusMessage = Env.strOr(R.string.linuxvm_status_acting, "$norm: $act…", norm, act),
            statusOk = true,
        )
        executor(Runnable {
            val reply = runCatching { postActionImpl(norm, act) }.getOrElse { err ->
                VmServiceActionReply(ok = false, unit = norm, action = act, message = err.message ?: err.javaClass.simpleName)
            }
            val cur = _state.value
            val snap = reply.snapshot
            val nextAllowlist = snap?.allowlist ?: cur.allowlist
            val nextServices = snap?.services ?: cur.services
            val nextVm = snap?.vm ?: cur.vm
            val fallback = if (reply.ok) {
                Env.strOr(R.string.linuxvm_status_ok, "$norm $act succeeded", norm, act)
            } else {
                Env.strOr(R.string.linuxvm_status_failed, "$norm $act failed", norm, act)
            }
            _state.value = cur.copy(
                checked = true,
                actingUnit = null,
                vmReachable = if (snap != null) true else cur.vmReachable,
                vm = nextVm,
                allowlist = nextAllowlist,
                services = nextServices,
                statusMessage = reply.message.ifBlank { fallback },
                statusOk = reply.ok,
                updatedAtMs = clockNowMs(),
            )
            runCatching { Ticker.refresh(LinuxVmRules.TYPE) }

            if (reply.ok && reply.restartingSelf) {
                delayedRunner(SELF_RESTART_DELAY_MS, Runnable { refresh(force = true) })
            } else if (snap == null) {
                refresh(force = true)
            }
        })
    }

    fun openLogs(unit: String, lines: Int = 30) {
        val norm = LinuxVmRules.normalizeUnitName(unit) ?: return
        _state.value = _state.value.copy(
            selectedLogUnit = norm,
            logsLoading = true,
            logs = emptyList(),
            logsError = null,
        )
        executor(Runnable {
            val reply = runCatching { fetchLogsImpl(norm, lines.coerceIn(1, 100)) }.getOrElse { err ->
                VmServiceLogsReply(ok = false, unit = norm, message = err.message ?: err.javaClass.simpleName)
            }
            if (_state.value.selectedLogUnit != norm) return@Runnable
            _state.value = _state.value.copy(
                logsLoading = false,
                logs = if (reply.ok) reply.lines else emptyList(),
                logsError = if (reply.ok) null else reply.message.ifBlank {
                    Env.strOr(R.string.linuxvm_logs_error, "Failed to load logs")
                },
            )
        })
    }

    fun closeLogs() {
        _state.value = _state.value.copy(
            selectedLogUnit = null,
            logsLoading = false,
            logs = emptyList(),
            logsError = null,
        )
    }

    fun addAllowlist(rawUnit: String) {
        val norm = LinuxVmRules.normalizeUnitName(rawUnit)
        if (norm == null) {
            _state.value = _state.value.copy(
                statusMessage = Env.strOr(R.string.linuxvm_allowlist_invalid, "Invalid systemd service name"),
                statusOk = false,
            )
            return
        }
        updateAllowlistInternal("add", norm)
    }

    fun removeAllowlist(unit: String) {
        val norm = LinuxVmRules.normalizeUnitName(unit) ?: return
        if (_state.value.selectedLogUnit == norm) {
            closeLogs()
        }
        updateAllowlistInternal("remove", norm)
    }

    fun resetAllowlist() {
        updateAllowlistInternal("reset", "")
    }

    private fun updateAllowlistInternal(op: String, unit: String) {
        if (_state.value.actingUnit != null) return
        _state.value = _state.value.copy(actingUnit = "__allowlist__")
        executor(Runnable {
            val reply = runCatching { postAllowlistImpl(op, unit) }.getOrElse { err ->
                VmAllowlistReply(ok = false, message = err.message ?: err.javaClass.simpleName)
            }
            val cur = _state.value
            val snap = reply.snapshot
            _state.value = cur.copy(
                actingUnit = null,
                vm = snap?.vm ?: cur.vm,
                allowlist = snap?.allowlist ?: reply.allowlist.ifEmpty { cur.allowlist },
                services = snap?.services ?: cur.services,
                statusMessage = reply.message.ifBlank {
                    if (reply.ok) Env.strOr(R.string.linuxvm_allowlist_updated, "Allowlist updated")
                    else Env.strOr(R.string.linuxvm_allowlist_failed, "Allowlist update failed")
                },
                statusOk = reply.ok,
                updatedAtMs = clockNowMs(),
            )
            runCatching { Ticker.refresh(LinuxVmRules.TYPE) }
        })
    }

    fun wakeSilently() {
        executor(Runnable {
            val ok = runCatching { launchSilentImpl() }.getOrDefault(false)
            _state.value = _state.value.copy(
                bootWatching = ok || AiUsageTerminal.isBootWatching(),
                statusMessage = if (ok) {
                    Env.strOr(R.string.linuxvm_status_waking, "Starting Linux VM silently...")
                } else {
                    Env.strOr(R.string.linuxvm_status_wake_failed, "Could not start Linux Terminal")
                },
                statusOk = ok,
            )
            runCatching { Ticker.refresh(LinuxVmRules.TYPE) }
            if (ok) {
                delayedRunner(FAST_POLL_MS, Runnable { refresh(force = true) })
            }
        })
    }

    fun openTerminal(): Boolean = runCatching { launchInteractiveImpl() }.getOrDefault(false)

    private fun defaultLaunchSilent(): Boolean {
        if (AiUsageTerminal.launchExplicit()) return true
        val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
        if (isRobolectric) return false
        val res = runCatching { SuShellRunner.run(LinuxVmRules.PRIVILEGED_WAKE_TERMINAL_CMD, 5_000L) }.getOrNull()
        return res?.exitCode == 0
    }

    internal fun setSnapshotForTesting(snap: LinuxVmSnapshot) {
        _state.value = snap
    }

    internal fun setKeepAliveForTesting(enabled: Boolean) {
        _keepAliveEnabled.value = enabled
    }

    internal fun resetForTesting() {
        live = false
        lastPollMs = 0L
        inFlightRefresh = false
        _state.value = LinuxVmSnapshot()
        _keepAliveEnabled.value = true
        fetchServicesImpl = { VmServicesBridge.fetchServices() }
        postActionImpl = { unit, action -> VmServicesBridge.postServiceAction(unit, action) }
        fetchLogsImpl = { unit, lines -> VmServicesBridge.fetchLogs(unit, lines) }
        postAllowlistImpl = { op, unit -> VmServicesBridge.postAllowlist(op, unit) }
        wakeVmImpl = { reason -> AiUsageTerminal.maybeWake(reason) }
        launchSilentImpl = ::defaultLaunchSilent
        launchInteractiveImpl = { AiUsageTerminal.launchInteractive() }
        clockNowMs = { System.currentTimeMillis() }
        executor = { r -> defaultExecutor.execute(r) }
        delayedRunner = { delayMs, r -> runCatching { mainHandler.postDelayed(r, delayMs) } }
    }
}
