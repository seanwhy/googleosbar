package com.meridian11.books.bentobar.hardware

import android.os.Handler
import android.os.Looper
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.Ticker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/**
 * Coordinates privileged probing, configuration updates, script installation,
 * scheduler lifecycle, and background manual backup runs for [RootBackupItem].
 */
object RootBackupController {
    private const val STALE_MS = 15_000L
    private const val POLL_INTERVAL_MS = 3_000L
    private const val MAX_RUN_POLLS = 60

    private val defaultExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "BentoBar-RootBackup").apply { isDaemon = true }
    }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val _snapshot = MutableStateFlow(RootBackupRules.RootBackupSnapshot())
    val snapshot: StateFlow<RootBackupRules.RootBackupSnapshot> = _snapshot.asStateFlow()

    @Volatile private var inFlight = false
    @Volatile private var runPollCount = 0

    internal var runner: ShellRunner = SuShellRunner
    internal var executor: (Runnable) -> Unit = { r -> defaultExecutor.execute(r) }
    internal var clockMs: () -> Long = { System.currentTimeMillis() }
    internal var delayedRunner: (Long, Runnable) -> Unit = { delayMs, r ->
        runCatching { mainHandler.postDelayed(r, delayMs) }
    }

    fun refreshIfStale() {
        val snap = _snapshot.value
        if (!snap.checked || clockMs() - snap.lastUpdatedMs >= STALE_MS) {
            refresh(force = false)
        }
    }

    fun refresh(force: Boolean = true) {
        if (inFlight && !force) return
        inFlight = true
        _snapshot.value = _snapshot.value.copy(busy = true)
        executor(Runnable {
            try {
                val parsed = probeInternal()
                val cur = _snapshot.value
                _snapshot.value = parsed.copy(
                    statusMessage = cur.statusMessage,
                    statusOk = cur.statusOk,
                )
                schedulePollIfRunning(parsed.runningNow)
            } finally {
                inFlight = false
                runCatching { Ticker.refresh(RootBackupRules.TYPE) }
            }
        })
    }

    private fun probeInternal(): RootBackupRules.RootBackupSnapshot {
        val res = runCatching { runner.run(RootBackupRules.PROBE_SCRIPT, 8_000L) }.getOrNull()
        val now = clockMs()
        if (res == null || res.exitCode != 0 || !res.stdout.contains("su_ok=1")) {
            return RootBackupRules.RootBackupSnapshot(
                checked = true,
                suGranted = false,
                lastUpdatedMs = now,
            )
        }
        return RootBackupRules.parseProbeOutput(res.stdout, nowMs = now)
    }

    private fun schedulePollIfRunning(runningNow: Boolean) {
        if (runningNow && runPollCount < MAX_RUN_POLLS) {
            runPollCount++
            delayedRunner(POLL_INTERVAL_MS, Runnable { refresh(force = true) })
        } else {
            runPollCount = 0
        }
    }

    fun installAndEnable() {
        runAction(
            script = RootBackupRules.buildInstallScriptsCommand(),
            timeoutMs = 15_000L,
            okMsg = Env.strOr(R.string.rootbackup_status_scripts_installed, "Backup scripts installed"),
            errMsg = Env.strOr(R.string.rootbackup_status_action_failed, "Action failed"),
        )
    }

    fun saveConfig(config: RootBackupRules.BackupConfig) {
        val script = RootBackupRules.buildSaveConfigCommand(config)
        if (script == null) {
            _snapshot.value = _snapshot.value.copy(
                statusMessage = Env.strOr(R.string.rootbackup_status_invalid_target, "Invalid remote name or subpath"),
                statusOk = false,
            )
            return
        }
        runAction(
            script = script,
            timeoutMs = 8_000L,
            okMsg = Env.strOr(R.string.rootbackup_status_config_saved, "Configuration saved"),
            errMsg = Env.strOr(R.string.rootbackup_status_action_failed, "Action failed"),
        )
    }

    fun saveExtraPaths(paths: List<String>) {
        val script = RootBackupRules.buildSaveExtraPathsCommand(paths)
        if (script == null) {
            _snapshot.value = _snapshot.value.copy(
                statusMessage = Env.strOr(R.string.rootbackup_status_invalid_path, "Invalid backup path"),
                statusOk = false,
            )
            return
        }
        runAction(
            script = script,
            timeoutMs = 8_000L,
            okMsg = Env.strOr(R.string.rootbackup_status_config_saved, "Configuration saved"),
            errMsg = Env.strOr(R.string.rootbackup_status_action_failed, "Action failed"),
        )
    }

    fun runBackupNow(onDispatched: ((Boolean) -> Unit)? = null) {
        launchBackupJob(checkOnly = false, onDispatched = onDispatched)
    }

    fun runCheckNow(onDispatched: ((Boolean) -> Unit)? = null) {
        launchBackupJob(checkOnly = true, onDispatched = onDispatched)
    }

    private fun launchBackupJob(checkOnly: Boolean, onDispatched: ((Boolean) -> Unit)?) {
        if (_snapshot.value.busy || _snapshot.value.runningNow) {
            onDispatched?.invoke(false)
            return
        }
        _snapshot.value = _snapshot.value.copy(busy = true)
        executor(Runnable {
            val res = runCatching {
                runner.run(RootBackupRules.buildRunNowCommand(checkOnly), 8_000L)
            }.getOrNull()
            val ok = res != null && res.exitCode == 0 && res.stdout.contains("STARTED")
            val parsed = probeInternal()
            val msg = when {
                !ok -> Env.strOr(R.string.rootbackup_status_runner_missing, "Backup scripts are not installed")
                checkOnly -> Env.strOr(R.string.rootbackup_status_check_started, "Repository check started")
                else -> Env.strOr(R.string.rootbackup_status_run_started, "Backup started in background")
            }
            _snapshot.value = parsed.copy(
                runningNow = parsed.runningNow || ok,
                statusMessage = msg,
                statusOk = ok,
            )
            runPollCount = 0
            if (ok) {
                schedulePollIfRunning(true)
            }
            runCatching { Ticker.refresh(RootBackupRules.TYPE) }
            onDispatched?.invoke(ok)
        })
    }

    fun toggleScheduler(enable: Boolean) {
        val script = if (enable) {
            RootBackupRules.buildStartSchedulerCommand()
        } else {
            RootBackupRules.buildStopSchedulerCommand()
        }
        val okMsg = if (enable) {
            Env.strOr(R.string.rootbackup_status_scheduler_started, "Scheduler started")
        } else {
            Env.strOr(R.string.rootbackup_status_scheduler_stopped, "Scheduler stopped")
        }
        runAction(
            script = script,
            timeoutMs = 10_000L,
            okMsg = okMsg,
            errMsg = Env.strOr(R.string.rootbackup_status_action_failed, "Action failed"),
        )
    }

    private fun runAction(
        script: String,
        timeoutMs: Long,
        okMsg: String,
        errMsg: String,
    ) {
        _snapshot.value = _snapshot.value.copy(busy = true)
        executor(Runnable {
            val res = runCatching { runner.run(script, timeoutMs) }.getOrNull()
            val ok = res != null && res.exitCode == 0
            val parsed = probeInternal()
            val detail = if (!ok) {
                val err = res?.stderr?.trim()?.takeIf { it.isNotEmpty() }
                if (err != null) "$errMsg: $err" else errMsg
            } else {
                okMsg
            }
            _snapshot.value = parsed.copy(
                statusMessage = RootBackupRules.sanitizeLogLine(detail),
                statusOk = ok,
            )
            runCatching { Ticker.refresh(RootBackupRules.TYPE) }
        })
    }

    internal fun setSnapshotForTesting(snap: RootBackupRules.RootBackupSnapshot) {
        _snapshot.value = snap
    }

    internal fun resetForTesting() {
        inFlight = false
        runPollCount = 0
        _snapshot.value = RootBackupRules.RootBackupSnapshot()
        runner = SuShellRunner
        executor = { r -> defaultExecutor.execute(r) }
        clockMs = { System.currentTimeMillis() }
        delayedRunner = { delayMs, r -> runCatching { mainHandler.postDelayed(r, delayMs) } }
    }
}
