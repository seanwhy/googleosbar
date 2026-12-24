package com.meridian11.books.bentobar.items

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.BarService
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

object RemoteKeyboardTextRules {
    enum class ExecutionOutcome { SET_TEXT, PASTED, CLIPBOARD_ONLY, OPENED_URL, FAILED }

    fun spliceAtSelection(
        existing: String,
        insertion: String,
        selectionStart: Int,
        selectionEnd: Int,
    ): Pair<String, Int> {
        if (selectionStart < 0 || selectionEnd < 0) {
            val combined = existing + insertion
            return combined to combined.length
        }
        val start = minOf(selectionStart, selectionEnd).coerceIn(0, existing.length)
        val end = maxOf(selectionStart, selectionEnd).coerceIn(start, existing.length)
        val combined = buildString(existing.length - (end - start) + insertion.length) {
            append(existing, 0, start)
            append(insertion)
            append(existing, end, existing.length)
        }
        return combined to (start + insertion.length)
    }

    fun nextBackoffMs(consecutiveFailures: Int): Long = when {
        consecutiveFailures <= 1 -> 1_000L
        consecutiveFailures == 2 -> 2_000L
        consecutiveFailures == 3 -> 5_000L
        else -> 15_000L
    }

    fun formatFeedback(
        action: String,
        gesture: String,
        sourceName: String,
        outcome: ExecutionOutcome,
    ): String {
        val cleanSource = sourceName.trim()
        return when {
            action == "gesture" && gesture == "open-url" -> when (outcome) {
                ExecutionOutcome.OPENED_URL -> if (cleanSource.isNotEmpty()) {
                    Env.strOr(R.string.keyboard_recv_opened_url_from, "Opened link (from $cleanSource)", cleanSource)
                } else {
                    Env.strOr(R.string.keyboard_recv_opened_url, "Opened link")
                }
                ExecutionOutcome.CLIPBOARD_ONLY ->
                    Env.strOr(R.string.keyboard_recv_open_url_copied, "Could not open link; copied to clipboard")
                else ->
                    Env.strOr(R.string.keyboard_recv_open_url_invalid, "Invalid link; cannot open")
            }
            outcome == ExecutionOutcome.SET_TEXT -> if (cleanSource.isNotEmpty()) {
                Env.strOr(R.string.keyboard_recv_typed_from, "Entered text from $cleanSource", cleanSource)
            } else {
                Env.strOr(R.string.keyboard_recv_typed, "Entered remote text")
            }
            outcome == ExecutionOutcome.PASTED -> if (cleanSource.isNotEmpty()) {
                Env.strOr(R.string.keyboard_recv_pasted_from, "Pasted from $cleanSource", cleanSource)
            } else {
                Env.strOr(R.string.keyboard_recv_pasted, "Pasted remote text")
            }
            action == "gesture" && gesture == "clipboard" -> if (cleanSource.isNotEmpty()) {
                Env.strOr(R.string.keyboard_recv_copied_from, "Copied from $cleanSource to clipboard", cleanSource)
            } else {
                Env.strOr(R.string.keyboard_recv_copied, "Copied to clipboard")
            }
            outcome == ExecutionOutcome.CLIPBOARD_ONLY ->
                Env.strOr(R.string.keyboard_recv_clipboard_paste_hint, "Copied to clipboard; press Ctrl+V to paste")
            else -> ""
        }
    }
}

enum class ReceiveStatus { DISABLED, UNREGISTERED, SERVICE_OFF, PAUSED_LOCKED, RECEIVING, ERROR }

interface ReceiveTransport {
    fun heartbeat(identity: NetTransferIdentity): AgentHeartbeatReply
    fun pollKeyboard(
        identity: NetTransferIdentity,
        afterSeq: Long,
        waitSec: Int,
        gestures: List<String>,
        textSupported: Boolean,
    ): RemoteKeyboardPollResponse
}

interface ReceiveHost {
    fun isUnlockedAndInteractive(): Boolean
    fun insertTextAtFocus(text: String): Boolean
    fun pasteClipboardIntoFocus(): Boolean
    fun writeClipboard(text: String): Boolean
    fun openUrl(url: String): Boolean
    fun showFeedback(message: String)
    fun runOnMain(block: () -> Unit)
}

object RemoteKeyboardReceiver {
    private const val HEARTBEAT_INTERVAL_MS = 30_000L
    private const val POLL_WAIT_SEC = 25
    private val SUPPORTED_GESTURES = listOf("clipboard", "open-url", "paste")

    val receiveEnabledState = MutableStateFlow(true)
    val statusState = MutableStateFlow(ReceiveStatus.SERVICE_OFF)
    val lastEventSummaryState = MutableStateFlow<String?>(null)
    val lastErrorState = MutableStateFlow<String?>(null)

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val workerGeneration = AtomicLong(0L)

    @Volatile private var serviceConnected = false
    @Volatile private var workerThread: Thread? = null
    @Volatile private var lastHandledSeq = 0L

    private val defaultTransport = object : ReceiveTransport {
        override fun heartbeat(identity: NetTransferIdentity): AgentHeartbeatReply =
            CloudClipboardClient.heartbeat(
                identity,
                liveClipEnabled = LiveClipboardSync.enabledState.value,
                tailscaleIp = LiveClipClient.fetchBridgeTailscaleIp(),
            )

        override fun pollKeyboard(
            identity: NetTransferIdentity,
            afterSeq: Long,
            waitSec: Int,
            gestures: List<String>,
            textSupported: Boolean,
        ): RemoteKeyboardPollResponse =
            CloudClipboardClient.pollKeyboard(identity, afterSeq, waitSec, gestures, textSupported)
    }

    private val defaultHost = object : ReceiveHost {
        override fun isUnlockedAndInteractive(): Boolean = BarService.isUnlockedAndInteractive()

        override fun insertTextAtFocus(text: String): Boolean = BarService.insertTextAtFocus(text)

        override fun pasteClipboardIntoFocus(): Boolean = BarService.pasteClipboardIntoFocus()

        override fun writeClipboard(text: String): Boolean = runCatching {
            val cm = Env.app.getSystemService(ClipboardManager::class.java) ?: return false
            cm.setPrimaryClip(ClipData.newPlainText("NetTransfer", text))
            true
        }.getOrDefault(false)

        override fun openUrl(url: String): Boolean = BarService.launchActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
        )

        override fun showFeedback(message: String) {
            if (message.isBlank()) return
            runCatching {
                Toast.makeText(Env.app, message, Toast.LENGTH_SHORT).show()
            }
        }

        override fun runOnMain(block: () -> Unit) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                block()
                return
            }
            val latch = CountDownLatch(1)
            mainHandler.post {
                try {
                    block()
                } finally {
                    latch.countDown()
                }
            }
            runCatching { latch.await(3, TimeUnit.SECONDS) }
        }
    }

    fun statusLabel(status: ReceiveStatus = statusState.value): String = when (status) {
        ReceiveStatus.RECEIVING -> Env.strOr(R.string.keyboard_recv_status_receiving, "Receiving online")
        ReceiveStatus.PAUSED_LOCKED -> Env.strOr(R.string.keyboard_recv_status_paused_locked, "Paused (locked / screen off)")
        ReceiveStatus.DISABLED -> Env.strOr(R.string.keyboard_recv_status_disabled, "Off")
        ReceiveStatus.UNREGISTERED -> Env.strOr(R.string.keyboard_recv_status_unregistered, "Device not registered")
        ReceiveStatus.SERVICE_OFF -> Env.strOr(R.string.keyboard_recv_status_service_off, "Accessibility service off")
        ReceiveStatus.ERROR -> lastErrorState.value?.takeIf { it.isNotBlank() }
            ?: Env.strOr(R.string.keyboard_recv_status_error_retry, "Connection error, retrying")
    }

    fun onServiceStarted() {
        serviceConnected = true
        receiveEnabledState.value = runCatching { CloudClipboardStore.loadReceiveEnabled() }.getOrDefault(true)
        reconcileLoop()
    }

    fun onServiceStopped() {
        serviceConnected = false
        stopWorker()
        statusState.value = if (receiveEnabledState.value) ReceiveStatus.SERVICE_OFF else ReceiveStatus.DISABLED
    }

    fun onScreenOrLockChanged() {
        reconcileLoop()
    }

    fun setReceiveEnabled(enabled: Boolean) {
        receiveEnabledState.value = enabled
        runCatching { CloudClipboardStore.saveReceiveEnabled(enabled) }
        reconcileLoop()
    }

    fun onIdentityUpdated() {
        stopWorker()
        reconcileLoop()
    }

    @Synchronized
    private fun reconcileLoop() {
        if (!receiveEnabledState.value) {
            stopWorker()
            statusState.value = ReceiveStatus.DISABLED
            lastErrorState.value = null
            return
        }
        if (!serviceConnected) {
            stopWorker()
            statusState.value = ReceiveStatus.SERVICE_OFF
            return
        }
        val identity = runCatching { CloudClipboardStore.loadIdentity() }.getOrDefault(NetTransferIdentity())
        if (!identity.isRegistered) {
            stopWorker()
            statusState.value = ReceiveStatus.UNREGISTERED
            lastErrorState.value = null
            return
        }
        if (!defaultHost.isUnlockedAndInteractive()) {
            stopWorker()
            statusState.value = ReceiveStatus.PAUSED_LOCKED
            return
        }
        if (workerThread?.isAlive == true) return
        startWorker(identity)
    }

    @Synchronized
    private fun startWorker(identity: NetTransferIdentity) {
        val gen = workerGeneration.incrementAndGet()
        lastErrorState.value = null
        statusState.value = ReceiveStatus.RECEIVING
        val thread = Thread({
            runLoop(gen, identity, defaultTransport, defaultHost)
        }, "RemoteKeyboardReceiver-$gen")
        thread.isDaemon = true
        workerThread = thread
        thread.start()
    }

    @Synchronized
    private fun stopWorker() {
        workerGeneration.incrementAndGet()
        workerThread?.interrupt()
        workerThread = null
    }

    private fun runLoop(
        generation: Long,
        identity: NetTransferIdentity,
        transport: ReceiveTransport,
        host: ReceiveHost,
    ) {
        var afterSeq = 0L
        var lastHeartbeatAt = 0L
        var failures = 0
        while (!Thread.currentThread().isInterrupted && workerGeneration.get() == generation) {
            if (!host.isUnlockedAndInteractive()) {
                statusState.value = ReceiveStatus.PAUSED_LOCKED
                break
            }
            val now = System.currentTimeMillis()
            if (lastHeartbeatAt == 0L || now - lastHeartbeatAt >= HEARTBEAT_INTERVAL_MS) {
                runCatching { transport.heartbeat(identity) }
                    .onSuccess { lastHeartbeatAt = System.currentTimeMillis() }
            }
            try {
                val resp = transport.pollKeyboard(
                    identity = identity,
                    afterSeq = afterSeq,
                    waitSec = POLL_WAIT_SEC,
                    gestures = SUPPORTED_GESTURES,
                    textSupported = true,
                )
                failures = 0
                lastErrorState.value = null
                statusState.value = ReceiveStatus.RECEIVING
                if (resp.lastSeq > afterSeq) {
                    afterSeq = resp.lastSeq
                }
                for (ev in resp.events.orEmpty()) {
                    if (ev.seq > 0L && ev.seq <= lastHandledSeq) continue
                    if (ev.seq > lastHandledSeq) lastHandledSeq = ev.seq
                    if (!host.isUnlockedAndInteractive()) break
                    host.runOnMain {
                        dispatchEvent(ev, resp.sourceDeviceName.orEmpty(), host)
                    }
                }
            } catch (e: InterruptedException) {
                break
            } catch (e: AgentHttpException) {
                if (e.statusCode == 403 || e.statusCode == 410) {
                    lastErrorState.value = Env.strOr(
                        R.string.keyboard_recv_err_credentials_expired,
                        "Device credentials expired (${e.statusCode})",
                        e.statusCode,
                    )
                    statusState.value = ReceiveStatus.ERROR
                    break
                }
                failures++
                lastErrorState.value = e.message ?: "HTTP ${e.statusCode}"
                statusState.value = ReceiveStatus.ERROR
                if (!sleepQuietly(RemoteKeyboardTextRules.nextBackoffMs(failures))) break
            } catch (e: Exception) {
                if (Thread.currentThread().isInterrupted || workerGeneration.get() != generation) break
                failures++
                lastErrorState.value = e.message ?: Env.strOr(R.string.keyboard_recv_err_network, "Network error")
                statusState.value = ReceiveStatus.ERROR
                if (!sleepQuietly(RemoteKeyboardTextRules.nextBackoffMs(failures))) break
            }
        }
    }

    private fun sleepQuietly(millis: Long): Boolean {
        return try {
            Thread.sleep(millis)
            true
        } catch (_: InterruptedException) {
            false
        }
    }

    internal fun dispatchEvent(
        event: RemoteKeyboardEvent,
        sourceName: String,
        host: ReceiveHost,
    ): RemoteKeyboardTextRules.ExecutionOutcome {
        if (!host.isUnlockedAndInteractive()) {
            return RemoteKeyboardTextRules.ExecutionOutcome.FAILED
        }
        val action = event.action.trim().lowercase()
        val gesture = event.gesture.trim().lowercase()
        val text = event.text
        if (action == "ping" || action == "down" || action == "up" || action == "release_all") {
            return RemoteKeyboardTextRules.ExecutionOutcome.FAILED
        }
        if (text.isBlank()) {
            return RemoteKeyboardTextRules.ExecutionOutcome.FAILED
        }

        val outcome = when {
            action == "gesture" && gesture == "clipboard" -> {
                if (host.writeClipboard(text)) RemoteKeyboardTextRules.ExecutionOutcome.CLIPBOARD_ONLY
                else RemoteKeyboardTextRules.ExecutionOutcome.FAILED
            }
            action == "gesture" && gesture == "paste" -> {
                val copied = host.writeClipboard(text)
                if (copied && host.pasteClipboardIntoFocus()) RemoteKeyboardTextRules.ExecutionOutcome.PASTED
                else if (copied) RemoteKeyboardTextRules.ExecutionOutcome.CLIPBOARD_ONLY
                else RemoteKeyboardTextRules.ExecutionOutcome.FAILED
            }
            action == "gesture" && gesture == "open-url" -> {
                val safeUrl = CloudClipboardProtocol.validateExternalWebUrl(text)
                if (safeUrl != null && host.openUrl(safeUrl)) {
                    RemoteKeyboardTextRules.ExecutionOutcome.OPENED_URL
                } else if (host.writeClipboard(text)) {
                    RemoteKeyboardTextRules.ExecutionOutcome.CLIPBOARD_ONLY
                } else {
                    RemoteKeyboardTextRules.ExecutionOutcome.FAILED
                }
            }
            action == "text" -> {
                if (host.insertTextAtFocus(text)) {
                    RemoteKeyboardTextRules.ExecutionOutcome.SET_TEXT
                } else {
                    val copied = host.writeClipboard(text)
                    if (copied && host.pasteClipboardIntoFocus()) RemoteKeyboardTextRules.ExecutionOutcome.PASTED
                    else if (copied) RemoteKeyboardTextRules.ExecutionOutcome.CLIPBOARD_ONLY
                    else RemoteKeyboardTextRules.ExecutionOutcome.FAILED
                }
            }
            else -> RemoteKeyboardTextRules.ExecutionOutcome.FAILED
        }

        val msg = RemoteKeyboardTextRules.formatFeedback(action, gesture, sourceName, outcome)
        if (msg.isNotBlank()) {
            lastEventSummaryState.value = msg
            host.showFeedback(msg)
        }
        return outcome
    }
}
