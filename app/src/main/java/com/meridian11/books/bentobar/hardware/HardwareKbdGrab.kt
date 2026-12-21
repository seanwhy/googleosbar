package com.meridian11.books.bentobar.hardware

import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages an exclusive `EVIOCGRAB` physical keyboard session via `gb_kbd_grab` so
 * system-intercepted combos (Meta, Alt+Tab, global shortcuts) reach the remote machine
 * directly with zero local bleed-through.
 */
object HardwareKbdGrab {
    private val _active = MutableStateFlow(false)
    val activeState: StateFlow<Boolean> = _active.asStateFlow()

    private val sessionSeq = AtomicLong(0L)
    @Volatile private var process: Process? = null
    @Volatile private var writer: OutputStreamWriter? = null

    private val allowedPaths = setOf(
        HardwareCommands.KBD_GRAB_PRIMARY,
        HardwareCommands.KBD_GRAB_FALLBACK,
    )

    @Synchronized
    fun start(
        cliPath: String,
        onKeyEvent: (KeyEvent) -> Unit,
        onEmergencyExit: () -> Unit,
        topRowAsFn: () -> Boolean = { true },
        onUserActivity: () -> Unit = {},
    ): Boolean {
        stop()
        if (cliPath !in allowedPaths) return false

        val mySeq = sessionSeq.incrementAndGet()
        val proc = try {
            ProcessBuilder("su", "-c", cliPath)
                .redirectErrorStream(false)
                .start()
        } catch (_: Throwable) {
            return false
        }

        process = proc
        writer = runCatching { OutputStreamWriter(proc.outputStream, Charsets.UTF_8) }.getOrNull()

        Thread({
            val held = HashSet<Int>()
            var downTime = 0L
            var emergencyExit = false
            try {
                proc.inputStream.bufferedReader().use { reader ->
                    while (sessionSeq.get() == mySeq) {
                        val line = reader.readLine() ?: break
                        when {
                            line.startsWith("READY ") -> {
                                _active.value = true
                            }
                            line.startsWith("EXIT ") -> {
                                emergencyExit = true
                                break
                            }
                            line.startsWith("K ") -> {
                                val parts = line.split(' ')
                                if (parts.size < 3) continue
                                val linuxCode = parts[1].toIntOrNull() ?: continue
                                val value = parts[2].toIntOrNull() ?: continue
                                if (value == 1 || value == 2) {
                                    runCatching { onUserActivity() }
                                }
                                val androidCode = LinuxKeyMap.toAndroidKeyCode(linuxCode, topRowAsFn = topRowAsFn())
                                if (androidCode == KeyEvent.KEYCODE_UNKNOWN) continue

                                val action: Int
                                val repeat: Int
                                val now = SystemClock.uptimeMillis()
                                when (value) {
                                    1 -> {
                                        held.add(linuxCode)
                                        action = KeyEvent.ACTION_DOWN
                                        repeat = 0
                                        downTime = now
                                    }
                                    2 -> {
                                        held.add(linuxCode)
                                        action = KeyEvent.ACTION_DOWN
                                        repeat = 1
                                    }
                                    0 -> {
                                        held.remove(linuxCode)
                                        action = KeyEvent.ACTION_UP
                                        repeat = 0
                                    }
                                    else -> continue
                                }

                                val meta = LinuxKeyMap.modifierMaskForHeld(held)
                                val ev = KeyEvent(
                                    if (downTime > 0L) downTime else now,
                                    now,
                                    action,
                                    androidCode,
                                    repeat,
                                    meta,
                                )
                                runCatching { onKeyEvent(ev) }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // Stream closed or terminated.
            } finally {
                if (sessionSeq.get() == mySeq) {
                    _active.value = false
                    cleanupProcess(proc)
                    if (emergencyExit) {
                        runCatching { onEmergencyExit() }
                    }
                }
            }
        }, "BentoBar-kbd-grab").apply {
            isDaemon = true
            start()
        }
        return true
    }

    @Synchronized
    fun stop() {
        sessionSeq.incrementAndGet()
        _active.value = false
        val w = writer
        writer = null
        if (w != null) {
            runCatching {
                w.write("QUIT\n")
                w.flush()
                w.close()
            }
        }
        val p = process
        process = null
        if (p != null) {
            cleanupProcess(p)
        }
    }

    private fun cleanupProcess(p: Process) {
        runCatching { p.outputStream.close() }
        runCatching { p.destroy() }
    }
}

/** Throttles screen idle-timer pokes while physical keys are forwarded via EVIOCGRAB. */
internal class ActivityPokeThrottle(private val minIntervalMs: Long = 5_000L) {
    private var lastPokeMs: Long = Long.MIN_VALUE

    @Synchronized
    fun shouldPoke(nowMs: Long): Boolean {
        if (lastPokeMs == Long.MIN_VALUE || nowMs - lastPokeMs >= minIntervalMs) {
            lastPokeMs = nowMs
            return true
        }
        return false
    }

    @Synchronized
    fun reset() {
        lastPokeMs = Long.MIN_VALUE
    }
}
