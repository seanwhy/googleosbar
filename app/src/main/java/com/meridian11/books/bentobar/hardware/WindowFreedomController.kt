package com.meridian11.books.bentobar.hardware

import android.os.Build
import com.meridian11.books.bentobar.items.Background
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executor

/**
 * Coordinates native Root desktop window freedom settings, live foreground task unlocking,
 * and persistent per-app `am compat` overrides.
 */
object WindowFreedomController {
    private val _snapshot = MutableStateFlow(WindowFreedomRules.WindowFreedomSnapshot())
    val snapshot: StateFlow<WindowFreedomRules.WindowFreedomSnapshot> = _snapshot.asStateFlow()

    @Volatile private var runner: ShellRunner = SuShellRunner
    @Volatile private var customRunnerSet = false

    private val inlineExecutor = Executor { it.run() }

    private fun executor(): Executor =
        if (customRunnerSet) inlineExecutor else runCatching { Background.executor("window-freedom") }.getOrElse { inlineExecutor }

    private fun isRobolectric(): Boolean =
        runCatching { Build.FINGERPRINT.equals("robolectric", ignoreCase = true) }.getOrDefault(false)

    private fun nowMs(): Long = System.currentTimeMillis()

    fun refreshIfStale(maxAgeMs: Long = 4_000L) {
        if (isRobolectric() && !customRunnerSet) return
        val cur = _snapshot.value
        if (cur.busy) return
        if (cur.checked && nowMs() - cur.lastUpdatedMs < maxAgeMs) return
        refresh()
    }

    fun refresh() {
        if (isRobolectric() && !customRunnerSet) return
        val cur = _snapshot.value
        if (cur.busy) return
        _snapshot.value = cur.copy(busy = true, statusMessage = "")
        executor().execute {
            runProbeLocked()
        }
    }

    private fun runProbeLocked(keepStatus: Boolean = false) {
        val prev = _snapshot.value
        val result = runner.run(WindowFreedomRules.PROBE_SCRIPT, timeoutMs = 6_000L)
        if (result.exitCode == 0 && result.stdout.contains("su_ok=1")) {
            val parsed = WindowFreedomRules.parseProbeOutput(result.stdout, nowMs())
            _snapshot.value = parsed.copy(
                busy = false,
                statusMessage = if (keepStatus) prev.statusMessage else "",
                statusOk = if (keepStatus) prev.statusOk else true,
            )
        } else {
            val err = result.stderr.trim().ifEmpty {
                if (result.exitCode == -124) "timeout" else "exit_${result.exitCode}"
            }
            _snapshot.value = prev.copy(
                checked = true,
                busy = false,
                suGranted = false,
                statusMessage = err,
                statusOk = false,
                lastUpdatedMs = nowMs(),
            )
        }
    }

    fun setGlobalFlag(key: String, on: Boolean) {
        val cur = _snapshot.value
        val cmd = WindowFreedomRules.buildSetGlobalCmd(key, on, cur.global, cur.overrides) ?: return
        _snapshot.value = cur.copy(global = cur.global.withFlag(key, on), statusMessage = "")
        if (isRobolectric() && !customRunnerSet) return
        executor().execute {
            val res = runner.run(cmd, timeoutMs = 8_000L)
            val ok = res.exitCode == 0
            _snapshot.value = _snapshot.value.copy(
                statusOk = ok,
                statusMessage = if (ok) "saved" else res.stderr.trim().ifEmpty { "exit_${res.exitCode}" },
            )
            runProbeLocked(keepStatus = true)
        }
    }

    fun enableAllGlobal(enable: Boolean) {
        val cur = _snapshot.value
        val cmd = WindowFreedomRules.buildApplyAllGlobalCmd(enable, cur.overrides)
        _snapshot.value = cur.copy(
            global = WindowFreedomRules.GlobalWindowConfig(
                forceResizable = enable,
                nonResizableMultiWindow = enable,
                freeformSupport = enable,
                forceDesktopExternal = enable,
                ignoreOrientation = enable,
            ),
            statusMessage = "",
        )
        if (isRobolectric() && !customRunnerSet) return
        executor().execute {
            val res = runner.run(cmd, timeoutMs = 8_000L)
            val ok = res.exitCode == 0
            _snapshot.value = _snapshot.value.copy(
                statusOk = ok,
                statusMessage = if (ok) "saved" else res.stderr.trim().ifEmpty { "exit_${res.exitCode}" },
            )
            runProbeLocked(keepStatus = true)
        }
    }

    fun applyAppOverride(
        pkg: String,
        preset: WindowFreedomRules.AppWindowPreset,
        taskId: Int? = null,
    ) {
        val clean = pkg.trim()
        if (!WindowFreedomRules.isValidPackage(clean)) {
            _snapshot.value = _snapshot.value.copy(statusMessage = "invalid_pkg", statusOk = false)
            return
        }
        val cur = _snapshot.value
        val nextOverrides = cur.overrides.filterNot { it.pkg == clean } +
            WindowFreedomRules.AppWindowOverride(pkg = clean, preset = preset)
        val liveTaskId = taskId ?: cur.foreground?.takeIf { it.pkg == clean }?.taskId
        val cmd = WindowFreedomRules.buildUnlockAppCmd(clean, preset, liveTaskId, cur.global, nextOverrides) ?: return
        _snapshot.value = cur.copy(overrides = nextOverrides, statusMessage = "")
        if (isRobolectric() && !customRunnerSet) return
        executor().execute {
            val res = runner.run(cmd, timeoutMs = 10_000L)
            val ok = res.exitCode == 0
            _snapshot.value = _snapshot.value.copy(
                statusOk = ok,
                statusMessage = if (ok) "unlocked" else res.stderr.trim().ifEmpty { "exit_${res.exitCode}" },
            )
            runProbeLocked(keepStatus = true)
        }
    }

    fun resetAppOverride(pkg: String) {
        val clean = pkg.trim()
        if (!WindowFreedomRules.isValidPackage(clean)) return
        val cur = _snapshot.value
        val nextOverrides = cur.overrides.filterNot { it.pkg == clean }
        val cmd = WindowFreedomRules.buildResetAppCmd(clean, cur.global, nextOverrides) ?: return
        _snapshot.value = cur.copy(overrides = nextOverrides, statusMessage = "")
        if (isRobolectric() && !customRunnerSet) return
        executor().execute {
            val res = runner.run(cmd, timeoutMs = 8_000L)
            val ok = res.exitCode == 0
            _snapshot.value = _snapshot.value.copy(
                statusOk = ok,
                statusMessage = if (ok) "reset" else res.stderr.trim().ifEmpty { "exit_${res.exitCode}" },
            )
            runProbeLocked(keepStatus = true)
        }
    }

    fun unlockForegroundNow(
        preset: WindowFreedomRules.AppWindowPreset = WindowFreedomRules.AppWindowPreset.UNLOCK_ALL,
        onResult: ((Boolean, String) -> Unit)? = null,
    ) {
        if (isRobolectric() && !customRunnerSet) {
            onResult?.invoke(false, "no_su")
            return
        }
        executor().execute {
            val probe = runner.run(WindowFreedomRules.PROBE_SCRIPT, timeoutMs = 6_000L)
            if (probe.exitCode != 0 || !probe.stdout.contains("su_ok=1")) {
                _snapshot.value = _snapshot.value.copy(checked = true, suGranted = false, statusMessage = "no_su", statusOk = false)
                deliver(onResult, false, "no_su")
                return@execute
            }
            val parsed = WindowFreedomRules.parseProbeOutput(probe.stdout, nowMs())
            val fg = parsed.foreground
            if (fg == null) {
                _snapshot.value = parsed.copy(statusMessage = "no_app", statusOk = false)
                deliver(onResult, false, "no_app")
                return@execute
            }
            val nextOverrides = parsed.overrides.filterNot { it.pkg == fg.pkg } +
                WindowFreedomRules.AppWindowOverride(pkg = fg.pkg, preset = preset)
            val cmd = WindowFreedomRules.buildUnlockAppCmd(fg.pkg, preset, fg.taskId, parsed.global, nextOverrides)
            if (cmd == null) {
                deliver(onResult, false, "invalid_pkg")
                return@execute
            }
            val res = runner.run(cmd, timeoutMs = 10_000L)
            val ok = res.exitCode == 0
            _snapshot.value = parsed.copy(
                overrides = nextOverrides,
                bootScriptInstalled = ok || parsed.bootScriptInstalled,
                statusOk = ok,
                statusMessage = if (ok) "unlocked" else res.stderr.trim().ifEmpty { "exit_${res.exitCode}" },
            )
            deliver(onResult, ok, if (ok) fg.pkg else "exit_${res.exitCode}")
        }
    }

    private fun deliver(callback: ((Boolean, String) -> Unit)?, ok: Boolean, detail: String) {
        if (callback == null) return
        if (customRunnerSet) {
            callback(ok, detail)
        } else {
            Background.onMain { callback(ok, detail) }
        }
    }

    internal fun setStateForTest(snapshot: WindowFreedomRules.WindowFreedomSnapshot) {
        _snapshot.value = snapshot
    }

    internal fun setRunnerForTest(testRunner: ShellRunner?) {
        if (testRunner == null) {
            runner = SuShellRunner
            customRunnerSet = false
        } else {
            runner = testRunner
            customRunnerSet = true
        }
    }

    internal fun resetForTest() {
        runner = SuShellRunner
        customRunnerSet = false
        _snapshot.value = WindowFreedomRules.WindowFreedomSnapshot()
    }
}
