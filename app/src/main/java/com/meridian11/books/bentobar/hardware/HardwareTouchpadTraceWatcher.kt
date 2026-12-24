package com.meridian11.books.bentobar.hardware

import android.os.Build
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Watches `gb_touchpad_ctl trace` on demand while the floating touchpad visualizer is enabled.
 * Stops cleanly and consumes zero CPU when the visualizer is disabled, screen is off, or locked.
 */
object HardwareTouchpadTraceWatcher {
    private val seq = AtomicLong(0L)
    @Volatile private var process: Process? = null
    @Volatile private var worker: Thread? = null
    private val backoffLock = Object()

    private val allowedPaths = listOf(
        HardwareCommands.TP_PRIMARY,
        HardwareCommands.TP_FALLBACK,
    )

    private fun isRobolectric(): Boolean =
        runCatching { Build.FINGERPRINT.equals("robolectric", ignoreCase = true) }.getOrDefault(false)

    private fun findCliPath(): String? =
        allowedPaths.firstOrNull { path -> runCatching { File(path).exists() }.getOrDefault(false) }

    @Synchronized
    fun start(onLine: (String) -> Unit) {
        if (isRobolectric()) return
        stop()
        val mySeq = seq.incrementAndGet()
        val t = Thread({
            var backoffMs = 2_000L
            while (seq.get() == mySeq) {
                val cli = findCliPath()
                if (cli == null) {
                    waitBackoff(mySeq, 10_000L)
                    continue
                }
                var sawReady = false
                val proc = try {
                    ProcessBuilder("su", "-c", "$cli trace")
                        .redirectErrorStream(false)
                        .start()
                } catch (_: Throwable) {
                    null
                }
                if (proc == null) {
                    waitBackoff(mySeq, backoffMs)
                    backoffMs = (backoffMs * 2L).coerceAtMost(15_000L)
                    continue
                }
                process = proc
                try {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        while (seq.get() == mySeq) {
                            val line = reader.readLine() ?: break
                            if (line.startsWith("OK TOUCH")) {
                                sawReady = true
                                backoffMs = 2_000L
                                continue
                            }
                            if (line.startsWith("ERR ")) {
                                break
                            }
                            if (line.isNotEmpty()) {
                                runCatching { onLine(line) }
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // Stream closed or terminated.
                } finally {
                    if (process === proc) process = null
                    cleanup(proc)
                }
                if (seq.get() != mySeq) break
                val waitMs = if (sawReady) 1_500L else backoffMs
                if (!sawReady) backoffMs = (backoffMs * 2L).coerceAtMost(15_000L)
                waitBackoff(mySeq, waitMs)
            }
        }, "BentoBar-touchpad-trace").apply {
            isDaemon = true
            start()
        }
        worker = t
    }

    @Synchronized
    fun stop() {
        seq.incrementAndGet()
        val p = process
        process = null
        if (p != null) cleanup(p)
        synchronized(backoffLock) { backoffLock.notifyAll() }
        worker?.interrupt()
        worker = null
    }

    fun nudgeReconnect() {
        synchronized(backoffLock) { backoffLock.notifyAll() }
    }

    private fun waitBackoff(mySeq: Long, ms: Long) {
        if (seq.get() != mySeq) return
        synchronized(backoffLock) {
            runCatching { backoffLock.wait(ms) }
        }
    }

    private fun cleanup(p: Process) {
        runCatching { p.outputStream.close() }
        runCatching { p.inputStream.close() }
        runCatching { p.errorStream.close() }
        runCatching { p.destroy() }
    }
}
