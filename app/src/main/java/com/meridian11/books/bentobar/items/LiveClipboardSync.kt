package com.meridian11.books.bentobar.items

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.view.KeyEvent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.BarService
import com.meridian11.books.bentobar.hardware.HardwareController
import com.meridian11.books.bentobar.util.Sym
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InterruptedIOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure, JVM-testable rules for cross-machine live clipboard sync.
 * Intentionally avoids any networking or forbidden accessibility action literals.
 */
object LiveClipboardRules {
    const val ECHO_WINDOW_MS = 3_000L
    const val SEEN_REV_LIMIT = 128
    const val CACHE_MAX_BYTES = 2L * 1024L * 1024L * 1024L
    const val CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    const val HUD_DELAY_MS = 250L
    const val HUD_INSTANT_SIZE_BYTES = 2L * 1024L * 1024L

    data class FileHashRef(
        val name: String,
        val size: Long,
        val path: String,
    )

    fun normalizeLineEndings(s: String): String = s.replace("\r\n", "\n").replace("\r", "\n")

    fun canonicalHash(
        kind: String,
        text: String = "",
        html: String = "",
        imageBytes: ByteArray? = null,
        files: List<FileHashRef> = emptyList(),
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(kind.toByteArray(StandardCharsets.UTF_8))
        md.update(0)
        when (kind) {
            LiveClipProtocol.KIND_TEXT -> md.update(normalizeLineEndings(text).toByteArray(StandardCharsets.UTF_8))
            LiveClipProtocol.KIND_HTML -> {
                md.update(normalizeLineEndings(html).toByteArray(StandardCharsets.UTF_8))
                md.update(0)
                md.update(normalizeLineEndings(text).toByteArray(StandardCharsets.UTF_8))
            }
            LiveClipProtocol.KIND_IMAGE -> if (imageBytes != null) md.update(imageBytes)
            LiveClipProtocol.KIND_FILES -> {
                for (f in files) {
                    md.update(f.name.toByteArray(StandardCharsets.UTF_8))
                    md.update(0)
                    md.update(f.size.toString().toByteArray(StandardCharsets.UTF_8))
                    md.update(0)
                    md.update(f.path.toByteArray(StandardCharsets.UTF_8))
                    md.update(1)
                }
            }
            else -> md.update(normalizeLineEndings(text).toByteArray(StandardCharsets.UTF_8))
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun isPlainCtrlV(
        action: Int,
        keyCode: Int,
        repeatCount: Int,
        ctrl: Boolean,
        alt: Boolean,
        shift: Boolean,
        meta: Boolean,
    ): Boolean = action == KeyEvent.ACTION_DOWN &&
        repeatCount == 0 &&
        keyCode == KeyEvent.KEYCODE_V &&
        ctrl && !alt && !shift && !meta

    fun isPlainMetaV(
        action: Int,
        keyCode: Int,
        repeatCount: Int,
        ctrl: Boolean,
        alt: Boolean,
        shift: Boolean,
        meta: Boolean,
    ): Boolean = action == KeyEvent.ACTION_DOWN &&
        repeatCount == 0 &&
        keyCode == KeyEvent.KEYCODE_V &&
        meta && !ctrl && !alt && !shift

    fun isDarwinTarget(vararg osHints: String?): Boolean =
        osHints.any { raw ->
            val h = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            h.contains("darwin") || h.contains("mac")
        }

    fun isRemotePasteShortcut(
        targetIsDarwin: Boolean,
        action: Int,
        keyCode: Int,
        repeatCount: Int,
        ctrl: Boolean,
        alt: Boolean,
        shift: Boolean,
        meta: Boolean,
    ): Boolean = isPlainCtrlV(action, keyCode, repeatCount, ctrl, alt, shift, meta) ||
        (targetIsDarwin && isPlainMetaV(action, keyCode, repeatCount, ctrl, alt, shift, meta))

    fun isTransientSentinelFile(name: String, size: Long): Boolean =
        size == 0L && name.trim().lowercase(Locale.ROOT).startsWith(".rustdesk_")

    fun isDocumentsUiPackage(pkg: String?): Boolean {
        val norm = pkg?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return norm == "com.google.android.documentsui" || norm == "com.android.documentsui"
    }

    fun isMediaStoreUriString(uriString: String?): Boolean =
        uriString?.startsWith("content://media/") == true

    fun isPlainCtrlC(
        action: Int,
        keyCode: Int,
        repeatCount: Int,
        ctrl: Boolean,
        alt: Boolean,
        shift: Boolean,
        meta: Boolean,
    ): Boolean = action == KeyEvent.ACTION_DOWN &&
        repeatCount == 0 &&
        keyCode == KeyEvent.KEYCODE_C &&
        ctrl && !alt && !shift && !meta

    fun sanitizeRevId(revId: String): String {
        val sb = StringBuilder(revId.length)
        for (ch in revId) {
            if (ch.isLetterOrDigit() || ch == '-' || ch == '_') sb.append(ch)
            else sb.append('_')
        }
        val clean = sb.toString().trim('_', '-')
        return (if (clean.isEmpty()) "rev" else clean).take(64)
    }

    fun uniqueFileInDir(dir: File, fileName: String): File {
        val safe = CloudClipboardProtocol.normalizeFileNameOrNull(fileName) ?: "clipboard.bin"
        val first = File(dir, safe)
        if (!first.exists()) return first
        val dot = safe.lastIndexOf('.')
        val stem = if (dot > 0) safe.substring(0, dot) else safe
        val ext = if (dot > 0) safe.substring(dot) else ""
        for (n in 2 until 1000) {
            val alt = File(dir, "$stem ($n)$ext")
            if (!alt.exists()) return alt
        }
        return File(dir, "${System.currentTimeMillis()}_$safe")
    }

    fun pruneCacheDir(
        baseDir: File,
        maxBytes: Long = CACHE_MAX_BYTES,
        maxAgeMs: Long = CACHE_MAX_AGE_MS,
        protectedRev: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        protectedNames: Set<String> = emptySet(),
    ) {
        val entries = baseDir.listFiles() ?: return
        val safeProt = protectedRev?.let { sanitizeRevId(it) }
        data class EntryMeta(val file: File, val modMs: Long, val size: Long)

        fun entrySize(f: File): Long {
            if (!f.isDirectory) return f.length()
            var total = 0L
            f.walkTopDown().filter { it.isFile }.forEach { total += it.length() }
            return total
        }

        val metas = entries.map { EntryMeta(it, it.lastModified(), entrySize(it)) }
            .sortedBy { it.modMs }
        var total = metas.sumOf { it.size }
        val cutoff = nowMs - maxAgeMs

        fun isProtected(name: String): Boolean =
            (safeProt != null && name == safeProt) || name in protectedNames

        fun removeEntry(f: File) {
            runCatching {
                if (f.isDirectory) f.deleteRecursively() else f.delete()
            }
        }

        for (m in metas) {
            if (isProtected(m.file.name)) continue
            if (m.modMs < cutoff) {
                removeEntry(m.file)
                total -= m.size
            }
        }
        for (m in metas) {
            if (total <= maxBytes) break
            if (isProtected(m.file.name) || !m.file.exists()) continue
            removeEntry(m.file)
            total -= m.size
        }
    }

    class EchoGuard {
        private var lastAppliedHash = ""
        private var lastAppliedAtMs = 0L
        private var lastKnownKind = ""
        private var lastKnownHash = ""
        private var lastKnownPlainHash = ""
        private val seenOrder = ArrayDeque<String>()
        private val seenSet = HashSet<String>()

        @Synchronized
        fun markApplied(hash: String, nowMs: Long = System.currentTimeMillis()) {
            lastAppliedHash = hash
            lastAppliedAtMs = nowMs
        }

        @Synchronized
        fun markObserved(kind: String, hash: String, plainText: String = "") {
            val normKind = kind.trim().lowercase(Locale.ROOT)
            val plainHash = when (normKind) {
                LiveClipProtocol.KIND_TEXT -> hash
                LiveClipProtocol.KIND_HTML -> if (plainText.isNotEmpty()) {
                    canonicalHash(LiveClipProtocol.KIND_TEXT, text = plainText)
                } else ""
                else -> ""
            }
            lastKnownKind = normKind
            lastKnownHash = hash
            lastKnownPlainHash = plainHash
        }

        @Synchronized
        fun markAppliedSnapshot(
            kind: String,
            hash: String,
            plainText: String = "",
            nowMs: Long = System.currentTimeMillis(),
        ) {
            markApplied(hash, nowMs)
            markObserved(kind, hash, plainText)
        }

        @Synchronized
        fun isEcho(hash: String, nowMs: Long = System.currentTimeMillis()): Boolean {
            if (hash.isEmpty() || hash != lastAppliedHash) return false
            return (nowMs - lastAppliedAtMs) < ECHO_WINDOW_MS
        }

        @Synchronized
        fun shouldSuppressLocal(kind: String, hash: String, nowMs: Long = System.currentTimeMillis()): Boolean {
            if (hash.isEmpty()) return false
            val normKind = kind.trim().lowercase(Locale.ROOT)
            if (isEcho(hash, nowMs)) return true
            if (lastKnownHash.isNotEmpty() && hash == lastKnownHash) return true
            if (normKind == LiveClipProtocol.KIND_TEXT &&
                lastKnownKind == LiveClipProtocol.KIND_HTML &&
                lastKnownPlainHash.isNotEmpty() &&
                hash == lastKnownPlainHash
            ) {
                return true
            }
            return false
        }

        @Synchronized
        fun isCurrentContent(hash: String): Boolean =
            hash.isNotEmpty() && hash == lastKnownHash

        @Synchronized
        fun markRevSeen(revId: String): Boolean {
            val clean = revId.trim()
            if (clean.isEmpty()) return false
            if (!seenSet.add(clean)) return true
            seenOrder.addLast(clean)
            while (seenOrder.size > SEEN_REV_LIMIT) {
                val old = seenOrder.removeFirst()
                seenSet.remove(old)
            }
            return false
        }
    }
}

/**
 * Coordinates Googlebook's live cross-machine clipboard sync (Phase 1 eager
 * text/HTML/image sync + Phase 2 metadata-only files with Ctrl+V on-demand pull).
 */
object LiveClipboardSync {
    private const val PREFS_NAME = "live_clipboard"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PAUSED = "paused"
    private const val PEER_REFRESH_MS = 30_000L
    private const val SHARED_DOWNLOAD_DIR = "/storage/emulated/10/Download/NetTransferClip"
    private const val NOTIF_ID_RECEIVED_FILES = 40
    private const val DONE_BANNER_MS = 5_000L

    data class ReceivedFilesNotice(
        val files: List<File>,
        val displayDir: String,
        val receivedAtMs: Long,
    )

    private data class RegisteredLocalFile(
        val index: Int,
        val source: CloudClipboardFiles.ClipboardFileSource,
        val mime: String,
        val requiresPull: Boolean,
    )

    val enabledState = MutableStateFlow(true)
    val pausedState = MutableStateFlow(false)
    val peerCountState = MutableStateFlow(0)
    val bgReadModeState = MutableStateFlow("checking")
    val lastSummaryState = MutableStateFlow<String?>(null)
    val lastErrorState = MutableStateFlow<String?>(null)
    val pendingRemoteFileState = MutableStateFlow<LiveClipEvent?>(null)
    val pullProgressState = MutableStateFlow<LiveClipPullProgress?>(null)
    val lastReceivedFilesState = MutableStateFlow<ReceivedFilesNotice?>(null)

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val ioPool = Executors.newCachedThreadPool { r ->
        Thread(r, "BentoBar-liveclip").apply { isDaemon = true }
    }
    private val echo = LiveClipboardRules.EchoGuard()
    private val generation = AtomicLong(0L)
    private val localPullCancel = AtomicBoolean(false)
    private val peers = ConcurrentHashMap<String, LiveClipPeer>()
    private val registeredLocalFiles = ConcurrentHashMap<String, List<RegisteredLocalFile>>()
    private val materializedTargetsForRev = ConcurrentHashMap<String, MutableSet<String>>()

    @Volatile private var serviceRunning = false
    @Volatile private var prefsLoaded = false
    @Volatile private var clipListenerRegistered = false
    @Volatile private var lastAnnouncedLocalFileEvent: LiveClipEvent? = null
    @Volatile private var lastRemoteTargetPull: Triple<String, Int, String>? = null // (host, port, jobId)
    @Volatile private var appopsAttempted = false
    @Volatile private var protectedFileNames: Set<String> = emptySet()
    @Volatile private var syntheticPasteUntilMs = 0L

    fun dismissLastReceivedFiles() {
        lastReceivedFilesState.value = null
    }

    fun buildOpenDownloadFolderIntent(): Intent {
        val uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Download/NetTransferClip",
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun openDownloadFolder() {
        val primary = buildOpenDownloadFolderIntent()
        val launched = runCatching {
            Env.app.startActivity(primary)
            true
        }.getOrDefault(false)
        if (!launched) {
            runCatching {
                val fallback = Intent("android.intent.action.VIEW_DOWNLOADS").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                Env.app.startActivity(fallback)
            }
        }
    }

    private fun postSavedFilesNotification(savedFiles: List<File>, displayDir: String) {
        if (savedFiles.isEmpty()) return
        runCatching {
            Notify.channels(Env.app)
            if (!Notify.allowed(Env.app)) return
            val title = if (savedFiles.size == 1) {
                Env.strOr(R.string.clipboard_live_notif_title, "Received ${savedFiles[0].name}", savedFiles[0].name)
            } else {
                Env.strOr(R.string.clipboard_live_notif_title_multi, "Received ${savedFiles.size} files", savedFiles.size)
            }
            val body = Env.strOr(
                R.string.clipboard_live_notif_body,
                "Saved to $displayDir · Tap to open folder",
                displayDir,
            )
            val pi = PendingIntent.getActivity(
                Env.app,
                NOTIF_ID_RECEIVED_FILES,
                buildOpenDownloadFolderIntent(),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = Notification.Builder(Env.app, Notify.LIVE)
                .setSmallIcon(Glyphs.icon(Sym.DOWNLOADING))
                .setContentTitle(title)
                .setContentText(body)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            Env.app.getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID_RECEIVED_FILES, notif)
        }
    }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!isSyncActive()) return@OnPrimaryClipChangedListener
        ioPool.execute {
            runCatching { readAndAnnounceCurrentClip() }
        }
    }

    private fun ensurePrefsLoaded() {
        if (prefsLoaded) return
        synchronized(this) {
            if (prefsLoaded) return
            prefsLoaded = true
            runCatching {
                val sp = Env.app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                enabledState.value = sp.getBoolean(KEY_ENABLED, true)
                pausedState.value = sp.getBoolean(KEY_PAUSED, false)
            }
        }
    }

    private fun isSyncActive(): Boolean = enabledState.value && !pausedState.value

    fun setEnabled(enabled: Boolean) {
        ensurePrefsLoaded()
        enabledState.value = enabled
        runCatching {
            Env.app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, enabled).apply()
        }
        if (!enabled) pendingRemoteFileState.value = null
        reconcileWorkers()
    }

    fun setPaused(paused: Boolean) {
        ensurePrefsLoaded()
        pausedState.value = paused
        runCatching {
            Env.app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PAUSED, paused).apply()
        }
        if (paused) pendingRemoteFileState.value = null
    }

    fun onServiceStarted() {
        ensurePrefsLoaded()
        serviceRunning = true
        ensureClipListener()
        ensureBackgroundClipboardReadAsync()
        reconcileWorkers()
    }

    fun onServiceStopped() {
        serviceRunning = false
        stopWorkers()
        removeClipListener()
        pendingRemoteFileState.value = null
    }

    fun onIdentityUpdated() {
        stopWorkers()
        reconcileWorkers()
    }

    fun onFocusSwitched(targetDeviceId: String?) {
        if (!isSyncActive()) return
        if (targetDeviceId != null) {
            ioPool.execute { runCatching { refreshPeersOnce() } }
        }
    }

    fun onLocalCtrlCObserved() {
        if (!isSyncActive()) return
        // Backup nudge in case a specific app update did not wake OnPrimaryClipChangedListener.
        mainHandler.postDelayed({
            ioPool.execute { runCatching { readAndAnnounceCurrentClip() } }
        }, 90L)
    }

    private fun ensureClipListener() {
        if (clipListenerRegistered) return
        clipListenerRegistered = runCatching {
            Env.app.getSystemService(ClipboardManager::class.java)?.addPrimaryClipChangedListener(clipListener)
            true
        }.getOrDefault(false)
    }

    private fun removeClipListener() {
        if (!clipListenerRegistered) return
        runCatching {
            Env.app.getSystemService(ClipboardManager::class.java)?.removePrimaryClipChangedListener(clipListener)
        }
        clipListenerRegistered = false
    }

    private fun ensureBackgroundClipboardReadAsync() {
        if (appopsAttempted) return
        appopsAttempted = true
        ioPool.execute {
            runCatching {
                val hw = HardwareController.snapshot.value
                if (!hw.suGranted) {
                    bgReadModeState.value = "focus_fallback"
                    return@execute
                }
                val pkg = Env.app.packageName
                val proc = Runtime.getRuntime().exec(
                    arrayOf("su", "-c", "cmd appops set $pkg READ_CLIPBOARD_IN_BACKGROUND allow")
                )
                val code = proc.waitFor()
                bgReadModeState.value = if (code == 0) "appops_granted" else "focus_fallback"
            }.onFailure {
                bgReadModeState.value = "focus_fallback"
            }
        }
    }

    @Synchronized
    private fun reconcileWorkers() {
        stopWorkers()
        if (!serviceRunning || !enabledState.value) return
        val identity = runCatching { CloudClipboardStore.loadIdentity() }.getOrDefault(NetTransferIdentity())
        if (!identity.isRegistered) return
        val gen = generation.incrementAndGet()

        ioPool.execute { peerLoop(gen, identity) }
        ioPool.execute { vpsPollLoop(gen, identity) }
        ioPool.execute { bridgeInboundLoop(gen) }
        ioPool.execute { bridgePullRequestLoop(gen) }
    }

    @Synchronized
    private fun stopWorkers() {
        generation.incrementAndGet()
    }

    private fun refreshPeersOnce(): List<LiveClipPeer> {
        val identity = runCatching { CloudClipboardStore.loadIdentity() }.getOrDefault(NetTransferIdentity())
        if (!identity.isRegistered) return emptyList()
        val list = LiveClipClient.fetchPeers(identity)
        peers.clear()
        for (p in list) {
            if (p.deviceId.isNotBlank()) peers[p.deviceId] = p
        }
        peerCountState.value = list.count { it.deviceId != identity.deviceId }
        runCatching { LiveClipClient.syncBridgePeers(list) }
        return list
    }

    private fun peerLoop(gen: Long, identity: NetTransferIdentity) {
        while (generation.get() == gen) {
            if (enabledState.value) {
                runCatching { refreshPeersOnce() }
                    .onFailure { lastErrorState.value = it.message }
            }
            sleepQuietly(PEER_REFRESH_MS)
        }
    }

    private fun vpsPollLoop(gen: Long, identity: NetTransferIdentity) {
        var afterSeq = 0L
        var backoff = 500L
        while (generation.get() == gen) {
            if (!enabledState.value) {
                sleepQuietly(1_000L)
                continue
            }
            try {
                val resp = LiveClipClient.pollVps(
                    identity = identity,
                    afterSeq = afterSeq,
                    waitSec = 25,
                    enabled = enabledState.value,
                    directPort = VmKeyboardBridgeClient.BRIDGE_PORT,
                )
                backoff = 500L
                if (resp.lastSeq != afterSeq) afterSeq = resp.lastSeq
                for (ev in resp.events) {
                    handleRemoteEvent(ev)
                }
            } catch (_: InterruptedException) {
                break
            } catch (e: Exception) {
                lastErrorState.value = e.message
                sleepQuietly(backoff)
                backoff = minOf(backoff * 2L, 15_000L)
            }
        }
    }

    private fun bridgeInboundLoop(gen: Long) {
        var afterSeq = 0L
        while (generation.get() == gen) {
            if (!enabledState.value) {
                sleepQuietly(1_000L)
                continue
            }
            val resp = LiveClipClient.pollBridgeInbound(afterSeq = afterSeq, waitSec = 25)
            if (resp == null) {
                sleepQuietly(2_000L)
                continue
            }
            if (resp.lastSeq != afterSeq) afterSeq = resp.lastSeq
            for (ev in resp.events) {
                handleRemoteEvent(ev)
            }
        }
    }

    private fun bridgePullRequestLoop(gen: Long) {
        while (generation.get() == gen) {
            val req = LiveClipClient.pollBridgePullRequests(waitSec = 25)
            if (req == null) {
                sleepQuietly(500L)
                continue
            }
            ioPool.execute { fulfillReversePull(req) }
        }
    }

    private fun fulfillReversePull(req: VmBridgePullRequest) {
        val list = registeredLocalFiles[req.token] ?: return
        val rec = list.firstOrNull { it.index == req.index } ?: return
        val opener = rec.source.streamProvider ?: return
        LiveClipClient.fulfillBridgePullRequest(
            reqId = req.reqId,
            contentType = rec.mime,
            size = rec.source.size,
            streamProvider = opener,
        )
    }

    private fun isSensitiveClip(clip: ClipData): Boolean {
        val extras = clip.description?.extras ?: return false
        return extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) ||
            extras.getBoolean("android.content.extra.IS_SENSITIVE", false)
    }

    private fun readAndAnnounceCurrentClip() {
        val cm = runCatching { Env.app.getSystemService(ClipboardManager::class.java) }.getOrNull() ?: return
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return
        onLocalClipCaptured(clip)
    }

    fun onLocalClipCaptured(clip: ClipData) {
        if (!isSyncActive()) return
        if (isSensitiveClip(clip)) return
        val identity = runCatching { CloudClipboardStore.loadIdentity() }.getOrDefault(NetTransferIdentity())
        if (!identity.isRegistered) return

        // Ignore our own writes tagged via ClipDescription label.
        val label = clip.description?.label?.toString().orEmpty()
        if (label == "NetTransferLiveClip") return

        val snap = CloudClipboardItem.parseClipDataSnapshot(clip, updateState = false)

        // 1. Check image URI before generic file fallback (so screenshots/images sync eagerly!).
        val firstUri = (0 until clip.itemCount).firstNotNullOfOrNull { runCatching { clip.getItemAt(it).uri }.getOrNull() }
        val mime = firstUri?.let { runCatching { Env.app.contentResolver.getType(it) }.getOrNull() }.orEmpty()
        if (firstUri != null && mime.startsWith("image/", ignoreCase = true)) {
            val pngBytes = readImageUriToPng(firstUri, mime)
            if (pngBytes != null && pngBytes.isNotEmpty() && pngBytes.size <= LiveClipProtocol.MAX_IMAGE_BYTES) {
                announceLocalImage(identity, pngBytes)
                return
            }
        }

        // 2. Files (metadata only — ZERO file bytes read!).
        if (snap.hasFiles) {
            val onlyDirs = snap.files.all { it.isDirectory }
            if (onlyDirs) {
                toastOnMain(Env.strOr(R.string.clipboard_live_folder_skipped, "Folders are skipped in live sync"))
                return
            }
            val validFiles = snap.files.filter { !it.isDirectory && it.exists }.take(LiveClipProtocol.MAX_FILES)
            if (validFiles.isNotEmpty()) {
                announceLocalFiles(identity, validFiles)
                return
            }
        }

        // 3. HTML rich text + plain text fallback.
        val html = (0 until clip.itemCount).firstNotNullOfOrNull {
            runCatching { clip.getItemAt(it).htmlText?.toString() }.getOrNull()?.takeIf { s -> s.isNotEmpty() }
        }.orEmpty()
        val text = snap.text.orEmpty()
        if (html.isNotEmpty() || text.isNotEmpty()) {
            announceLocalTextOrHtml(identity, text, html)
        }
    }

    private fun readImageUriToPng(uri: Uri, mime: String): ByteArray? {
        return runCatching {
            val resolver = Env.app.contentResolver
            val raw = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            if (mime.equals("image/png", ignoreCase = true) && raw.size <= LiveClipProtocol.MAX_IMAGE_BYTES) {
                return raw
            }
            val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return null
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            out.toByteArray()
        }.getOrNull()
    }

    private fun randomHex(bytesLen: Int): String {
        val b = ByteArray(bytesLen)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun bridgeAdvertiseEndpoints(identity: NetTransferIdentity): List<String> {
        val out = LinkedHashSet<String>()
        LiveClipClient.fetchBridgeTailscaleEndpoint()?.let { out.add(it) }
        val selfTs = peers[identity.deviceId]?.tailscaleIp?.trim().orEmpty()
        if (selfTs.startsWith("100.")) {
            out.add("http://$selfTs:${VmKeyboardBridgeClient.BRIDGE_PORT}")
        }
        return out.toList()
    }

    private fun announceLocalTextOrHtml(identity: NetTransferIdentity, text: String, html: String) {
        val kind = if (html.isNotEmpty()) LiveClipProtocol.KIND_HTML else LiveClipProtocol.KIND_TEXT
        val hash = LiveClipboardRules.canonicalHash(kind, text = text, html = html)
        if (echo.shouldSuppressLocal(kind, hash)) return
        pendingRemoteFileState.value = null
        echo.markObserved(kind, hash, text)
        val revId = randomHex(12)
        val inlineOk = text.toByteArray(StandardCharsets.UTF_8).size <= LiveClipProtocol.MAX_INLINE_BYTES &&
            html.toByteArray(StandardCharsets.UTF_8).size <= LiveClipProtocol.MAX_INLINE_BYTES

        var ev = LiveClipEvent(
            revId = revId,
            sourceDeviceId = identity.deviceId,
            sourceDeviceName = identity.displayName.ifBlank { "Googlebook" },
            kind = kind,
            contentHash = hash,
            text = if (inlineOk) text else "",
            html = if (inlineOk && kind == LiveClipProtocol.KIND_HTML) html else "",
            createdAtMs = System.currentTimeMillis(),
        )
        if (!inlineOk) {
            val tok = randomHex(16)
            val blobBytes = if (kind == LiveClipProtocol.KIND_HTML) {
                CloudClipboardProtocol.json.encodeToString(mapOf("text" to text, "html" to html))
                    .toByteArray(StandardCharsets.UTF_8)
            } else {
                text.toByteArray(StandardCharsets.UTF_8)
            }
            val ct = if (kind == LiveClipProtocol.KIND_HTML) "application/json" else "text/plain; charset=utf-8"
            LiveClipClient.stageBridgeBlob(tok, ct, blobBytes)
            ev = ev.copy(blobToken = tok, directEndpoints = bridgeAdvertiseEndpoints(identity))
            val directOk = pushDirectToAllPeers(identity, ev)
            if (!directOk) {
                runCatching { LiveClipClient.uploadRelayBlob(identity, ct, blobBytes) }
                    .onSuccess { ev = ev.copy(relayBlobId = it.blobId) }
            }
        } else {
            pushDirectToAllPeers(identity, ev)
        }
        echo.markRevSeen(ev.revId)
        lastAnnouncedLocalFileEvent = null
        runCatching { LiveClipClient.announceToVps(identity, ev) }
    }

    private fun announceLocalImage(identity: NetTransferIdentity, pngBytes: ByteArray) {
        val hash = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_IMAGE, imageBytes = pngBytes)
        if (echo.shouldSuppressLocal(LiveClipProtocol.KIND_IMAGE, hash)) return
        pendingRemoteFileState.value = null
        echo.markObserved(LiveClipProtocol.KIND_IMAGE, hash)
        val revId = randomHex(12)
        val tok = randomHex(16)
        LiveClipClient.stageBridgeBlob(tok, "image/png", pngBytes)
        var ev = LiveClipEvent(
            revId = revId,
            sourceDeviceId = identity.deviceId,
            sourceDeviceName = identity.displayName.ifBlank { "Googlebook" },
            kind = LiveClipProtocol.KIND_IMAGE,
            contentHash = hash,
            imageMime = "image/png",
            imageSize = pngBytes.size.toLong(),
            blobToken = tok,
            directEndpoints = bridgeAdvertiseEndpoints(identity),
            createdAtMs = System.currentTimeMillis(),
        )
        val directOk = pushDirectToAllPeers(identity, ev)
        if (!directOk) {
            runCatching { LiveClipClient.uploadRelayBlob(identity, "image/png", pngBytes) }
                .onSuccess { ev = ev.copy(relayBlobId = it.blobId) }
        }
        echo.markRevSeen(ev.revId)
        lastAnnouncedLocalFileEvent = null
        runCatching { LiveClipClient.announceToVps(identity, ev) }
    }

    private fun announceLocalFiles(identity: NetTransferIdentity, files: List<CloudClipboardFiles.ClipboardFileSource>) {
        val realFiles = files.filterNot {
            LiveClipboardRules.isTransientSentinelFile(it.displayName, it.size)
        }
        if (realFiles.isEmpty()) return
        val hashRefs = realFiles.map {
            LiveClipboardRules.FileHashRef(
                name = CloudClipboardProtocol.normalizeFileNameOrNull(it.displayName) ?: "clipboard.bin",
                size = it.size,
                path = it.localPath ?: it.sourceUri.orEmpty(),
            )
        }
        val hash = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_FILES, files = hashRefs)
        if (echo.shouldSuppressLocal(LiveClipProtocol.KIND_FILES, hash)) return

        val revId = randomHex(12)
        val tok = randomHex(16)
        val metas = ArrayList<LiveClipFileMeta>(realFiles.size)
        val bridgeFiles = ArrayList<VmBridgeRegisteredFile>(realFiles.size)
        val localRecords = ArrayList<RegisteredLocalFile>(realFiles.size)

        for ((idx, src) in realFiles.withIndex()) {
            val safeName = CloudClipboardProtocol.normalizeFileNameOrNull(src.displayName) ?: continue
            val ext = safeName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            val path = src.localPath.orEmpty()
            val isShared = path.startsWith("/storage/emulated/") || path.startsWith("/mnt/shared/")
            metas.add(LiveClipFileMeta(index = idx, name = safeName, size = src.size, mime = mime))
            bridgeFiles.add(
                VmBridgeRegisteredFile(
                    index = idx,
                    path = path,
                    name = safeName,
                    size = src.size,
                    mime = mime,
                    requiresPull = !isShared,
                )
            )
            localRecords.add(RegisteredLocalFile(idx, src, mime, !isShared))
        }
        if (metas.isEmpty()) return
        pendingRemoteFileState.value = null
        echo.markObserved(LiveClipProtocol.KIND_FILES, hash)

        registeredLocalFiles[tok] = localRecords
        while (registeredLocalFiles.size > 6) {
            val firstKey = registeredLocalFiles.keys.firstOrNull() ?: break
            registeredLocalFiles.remove(firstKey)
        }
        LiveClipClient.registerBridgeFiles(tok, bridgeFiles)

        val ev = LiveClipEvent(
            revId = revId,
            sourceDeviceId = identity.deviceId,
            sourceDeviceName = identity.displayName.ifBlank { "Googlebook" },
            kind = LiveClipProtocol.KIND_FILES,
            contentHash = hash,
            files = metas,
            blobToken = tok,
            directEndpoints = bridgeAdvertiseEndpoints(identity),
            createdAtMs = System.currentTimeMillis(),
        )
        echo.markRevSeen(ev.revId)
        lastAnnouncedLocalFileEvent = ev
        materializedTargetsForRev.remove(ev.revId)
        pushDirectToAllPeers(identity, ev)
        runCatching { LiveClipClient.announceToVps(identity, ev) }
    }

    private fun pushDirectToAllPeers(identity: NetTransferIdentity, ev: LiveClipEvent): Boolean {
        val list = peers.values.filter { it.deviceId != identity.deviceId && it.online && it.liveClipEnabled && it.directPort > 0 }
        if (list.isEmpty()) return false
        var allOk = true
        for (p in list) {
            val host = p.tailscaleIp.ifBlank { p.lanAddrs.firstOrNull().orEmpty() }.ifBlank { p.sourceIp }
            if (host.isBlank()) {
                allOk = false
                continue
            }
            val ok = LiveClipClient.pushDirectAnnounce(identity, host, p.directPort, ev, viaBridge = true) ||
                LiveClipClient.pushDirectAnnounce(identity, host, p.directPort, ev, viaBridge = false)
            if (!ok) allOk = false
        }
        return allOk
    }

    internal fun handleRemoteEvent(ev: LiveClipEvent) {
        if (!isSyncActive()) return
        val identity = runCatching { CloudClipboardStore.loadIdentity() }.getOrDefault(NetTransferIdentity())
        if (ev.sourceDeviceId.isNotBlank() && ev.sourceDeviceId == identity.deviceId) return
        if (echo.markRevSeen(ev.revId)) return

        lastSummaryState.value = "${ev.kind} · ${ev.sourceDeviceName.ifBlank { ev.sourceDeviceId }}"
        lastErrorState.value = null

        if (ev.kind == LiveClipProtocol.KIND_FILES) {
            if (ev.files.isEmpty() || ev.files.all { LiveClipboardRules.isTransientSentinelFile(it.name, it.size) }) {
                return
            }
            // Metadata only — NEVER download bytes until Ctrl+V!
            pendingRemoteFileState.value = ev
            return
        }

        // Non-file remote clipboard clears pending remote files.
        pendingRemoteFileState.value = null
        lastAnnouncedLocalFileEvent = null

        when (ev.kind) {
            LiveClipProtocol.KIND_TEXT -> {
                val text = ev.text.ifEmpty {
                    val raw = fetchSmallOrImageBlob(identity, ev, LiveClipProtocol.MAX_TEXT_BYTES) ?: return
                    String(raw, StandardCharsets.UTF_8)
                }
                val hash = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_TEXT, text = text)
                val alreadySame = echo.isCurrentContent(hash)
                echo.markAppliedSnapshot(LiveClipProtocol.KIND_TEXT, hash, text)
                if (alreadySame) return
                mainHandler.post {
                    val cm = Env.app.getSystemService(ClipboardManager::class.java) ?: return@post
                    cm.setPrimaryClip(ClipData.newPlainText("NetTransferLiveClip", text))
                }
            }
            LiveClipProtocol.KIND_HTML -> {
                val (text, html) = if (ev.html.isNotEmpty() || ev.text.isNotEmpty()) {
                    ev.text to ev.html
                } else {
                    val raw = fetchSmallOrImageBlob(identity, ev, LiveClipProtocol.MAX_TEXT_BYTES) ?: return
                    val obj = runCatching {
                        CloudClipboardProtocol.json.decodeFromString<Map<String, String>>(String(raw, StandardCharsets.UTF_8))
                    }.getOrNull() ?: return
                    (obj["text"].orEmpty()) to (obj["html"].orEmpty())
                }
                val hash = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_HTML, text = text, html = html)
                val alreadySame = echo.isCurrentContent(hash)
                echo.markAppliedSnapshot(LiveClipProtocol.KIND_HTML, hash, text)
                if (alreadySame) return
                mainHandler.post {
                    val cm = Env.app.getSystemService(ClipboardManager::class.java) ?: return@post
                    cm.setPrimaryClip(ClipData.newHtmlText("NetTransferLiveClip", text, html))
                }
            }
            LiveClipProtocol.KIND_IMAGE -> {
                val raw = fetchSmallOrImageBlob(identity, ev, LiveClipProtocol.MAX_IMAGE_BYTES) ?: return
                val gotHash = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_IMAGE, imageBytes = raw)
                if (gotHash != ev.contentHash) {
                    lastErrorState.value = "image hash mismatch"
                    return
                }
                val alreadySame = echo.isCurrentContent(gotHash)
                if (alreadySame) {
                    echo.markAppliedSnapshot(LiveClipProtocol.KIND_IMAGE, gotHash)
                    return
                }
                val dir = File(Env.app.cacheDir, "live_clip").apply { mkdirs() }
                val outFile = File(dir, "${LiveClipboardRules.sanitizeRevId(ev.revId)}.png")
                outFile.writeBytes(raw)
                val uri = FileProvider.getUriForFile(Env.app, "${Env.app.packageName}.liveclip", outFile)
                echo.markAppliedSnapshot(LiveClipProtocol.KIND_IMAGE, gotHash)
                mainHandler.post {
                    val cm = Env.app.getSystemService(ClipboardManager::class.java) ?: return@post
                    cm.setPrimaryClip(ClipData.newUri(Env.app.contentResolver, "NetTransferLiveClip", uri))
                }
            }
        }
    }

    private fun fetchSmallOrImageBlob(identity: NetTransferIdentity, ev: LiveClipEvent, maxBytes: Int): ByteArray? {
        val eps = candidateEndpointsFor(ev)
        if (ev.blobToken.isNotEmpty()) {
            for (ep in eps) {
                LiveClipClient.downloadBlobBytes(identity, ep, ev.blobToken, 0, maxBytes, viaBridge = true)?.let { return it }
                LiveClipClient.downloadBlobBytes(identity, ep, ev.blobToken, 0, maxBytes, viaBridge = false)?.let { return it }
            }
        }
        if (ev.relayBlobId.isNotEmpty()) {
            return runCatching { LiveClipClient.downloadRelayBlob(identity, ev.relayBlobId, maxBytes) }.getOrNull()
        }
        return null
    }

    private fun candidateEndpointsFor(ev: LiveClipEvent): List<String> {
        val out = LinkedHashSet<String>()
        ev.directEndpoints.forEach { if (it.isNotBlank()) out.add(it.trimEnd('/')) }
        peers[ev.sourceDeviceId]?.let { p ->
            if (p.directPort > 0) {
                if (p.tailscaleIp.isNotBlank()) out.add("http://${p.tailscaleIp}:${p.directPort}")
                p.lanAddrs.forEach { if (it.isNotBlank()) out.add("http://$it:${p.directPort}") }
                if (p.sourceIp.isNotBlank()) out.add("http://${p.sourceIp}:${p.directPort}")
            }
        }
        return out.toList()
    }

    // --- Phase 2: Local Ctrl+V intercept & on-demand streaming pull ---

    fun interceptLocalCtrlV(event: KeyEvent): Boolean {
        if (!isSyncActive()) return false
        if (SystemClock.uptimeMillis() < syntheticPasteUntilMs) return false
        val pending = pendingRemoteFileState.value ?: return false
        if (!LiveClipboardRules.isPlainCtrlV(
                event.action, event.keyCode, event.repeatCount,
                event.isCtrlPressed, event.isAltPressed, event.isShiftPressed, event.isMetaPressed,
            )
        ) {
            return false
        }
        if (pullProgressState.value?.stage == LiveClipProtocol.STAGE_DOWNLOADING) {
            return true
        }
        startLocalPull(pending)
        return true
    }

    private fun localFileDownloadBaseDir(): File {
        val ext = File(SHARED_DOWNLOAD_DIR)
        if ((ext.exists() && ext.canWrite()) || runCatching { ext.mkdirs() }.getOrDefault(false)) {
            return ext
        }
        return File(Env.app.cacheDir, "live_clip_files").apply { mkdirs() }
    }

    private fun scanFilesForMediaStoreUris(files: List<File>, mimes: List<String>): List<Uri?> {
        if (files.isEmpty()) return emptyList()
        val result = ConcurrentHashMap<String, Uri>()
        val latch = CountDownLatch(files.size)
        val paths = files.map { it.absolutePath }.toTypedArray()
        runCatching {
            MediaScannerConnection.scanFile(Env.app, paths, mimes.toTypedArray()) { path, uri ->
                if (path != null && uri != null && LiveClipboardRules.isMediaStoreUriString(uri.toString())) {
                    result[path] = uri
                }
                latch.countDown()
            }
            latch.await(3_000L, TimeUnit.MILLISECONDS)
        }
        val extFilesUri = MediaStore.Files.getContentUri("external")
        return files.map { file ->
            val scanned = result[file.absolutePath]
            if (scanned != null) return@map scanned
            runCatching {
                Env.app.contentResolver.query(
                    extFilesUri,
                    arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.DATA}=?",
                    arrayOf(file.absolutePath),
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        ContentUris.withAppendedId(extFilesUri, cursor.getLong(0))
                    } else null
                }
            }.getOrNull()
        }
    }

    private fun startLocalPull(ev: LiveClipEvent) {
        val identity = runCatching { CloudClipboardStore.loadIdentity() }.getOrDefault(NetTransferIdentity())
        if (!identity.isRegistered) return
        localPullCancel.set(false)
        val jobId = "gb-${randomHex(6)}"
        val startedMs = System.currentTimeMillis()
        val totalBytes = ev.files.sumOf { it.size }

        ioPool.execute {
            val baseDir = localFileDownloadBaseDir()
            val eps = candidateEndpointsFor(ev)
            val savedFiles = ArrayList<File>(ev.files.size)
            val savedMimes = ArrayList<String>(ev.files.size)
            var bytesDone = 0L
            var lastTickMs = 0L
            var lastBarRefreshMs = 0L
            var showHud = totalBytes >= LiveClipboardRules.HUD_INSTANT_SIZE_BYTES

            try {
                for ((idx, meta) in ev.files.withIndex()) {
                    if (localPullCancel.get()) throw InterruptedIOException("canceled")
                    val target = LiveClipboardRules.uniqueFileInDir(baseDir, meta.name)
                    var pulled = -1L
                    var lastErr: Exception? = null
                    for (ep in eps) {
                        for (viaBridge in listOf(true, false)) {
                            try {
                                pulled = LiveClipClient.streamDownloadFile(
                                    identity = identity,
                                    endpoint = ep,
                                    token = ev.blobToken,
                                    idx = meta.index,
                                    targetFile = target,
                                    viaBridge = viaBridge,
                                    onProgress = { delta ->
                                        bytesDone += delta
                                        val now = System.currentTimeMillis()
                                        if (!showHud && now - startedMs >= LiveClipboardRules.HUD_DELAY_MS) {
                                            showHud = true
                                        }
                                        if (showHud && now - lastTickMs >= 80L) {
                                            lastTickMs = now
                                            val elapsedSec = maxOf(0.01, (now - startedMs) / 1000.0)
                                            val pct = if (totalBytes > 0L) minOf(99, (bytesDone * 100L / totalBytes).toInt()) else 0
                                            pullProgressState.value = LiveClipPullProgress(
                                                jobId = jobId,
                                                revId = ev.revId,
                                                stage = LiveClipProtocol.STAGE_DOWNLOADING,
                                                fileIndex = idx,
                                                fileCount = ev.files.size,
                                                fileName = meta.name,
                                                bytesDone = bytesDone,
                                                totalBytes = totalBytes,
                                                speedBps = (bytesDone / elapsedSec).toLong(),
                                                percent = pct,
                                                updatedAtMs = now,
                                            )
                                            if (now - lastBarRefreshMs >= 250L) {
                                                lastBarRefreshMs = now
                                                Ticker.refresh(CloudClipboardItem.type)
                                            }
                                        }
                                    },
                                    isCancelled = { localPullCancel.get() },
                                )
                                break
                            } catch (e: InterruptedIOException) {
                                throw e
                            } catch (e: Exception) {
                                lastErr = e
                            }
                        }
                        if (pulled >= 0L) break
                    }
                    if (pulled < 0L) {
                        throw lastErr ?: java.io.IOException("Source device unreachable")
                    }
                    savedFiles.add(target)
                    savedMimes.add(meta.mime.ifBlank { "*/*" })
                }

                protectedFileNames = savedFiles.map { it.name }.toSet()
                ioPool.execute {
                    LiveClipboardRules.pruneCacheDir(baseDir, protectedNames = protectedFileNames)
                }
                val mediaUris = scanFilesForMediaStoreUris(savedFiles, savedMimes)
                val allMediaStore = mediaUris.size == savedFiles.size &&
                    mediaUris.all { it != null && LiveClipboardRules.isMediaStoreUriString(it.toString()) }

                val displayDir = if (baseDir.absolutePath.startsWith("/storage/emulated/")) {
                    "Download/NetTransferClip"
                } else {
                    baseDir.name
                }
                val fileProviderUris = savedFiles.map {
                    FileProvider.getUriForFile(Env.app, "${Env.app.packageName}.liveclip", it)
                }
                val hashRefs = savedFiles.map {
                    LiveClipboardRules.FileHashRef(name = it.name, size = it.length(), path = it.absolutePath)
                }
                val nowDone = System.currentTimeMillis()
                echo.markAppliedSnapshot(
                    LiveClipProtocol.KIND_FILES,
                    LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_FILES, files = hashRefs),
                )
                pendingRemoteFileState.value = null
                lastReceivedFilesState.value = ReceivedFilesNotice(savedFiles.toList(), displayDir, nowDone)
                pullProgressState.value = LiveClipPullProgress(
                    jobId = jobId,
                    revId = ev.revId,
                    stage = LiveClipProtocol.STAGE_DONE,
                    fileIndex = maxOf(0, savedFiles.size - 1),
                    fileCount = savedFiles.size,
                    fileName = savedFiles.firstOrNull()?.name.orEmpty(),
                    bytesDone = totalBytes,
                    totalBytes = totalBytes,
                    percent = 100,
                    updatedAtMs = nowDone,
                )
                Ticker.refresh(CloudClipboardItem.type)
                mainHandler.postDelayed({
                    if (pullProgressState.value?.jobId == jobId) {
                        pullProgressState.value = null
                        Ticker.refresh(CloudClipboardItem.type)
                    }
                }, DONE_BANNER_MS)

                mainHandler.post {
                    val cm = Env.app.getSystemService(ClipboardManager::class.java)
                    var pastedByA11y = false
                    var clipboardHasMediaStoreUris = false
                    if (cm != null && savedFiles.isNotEmpty()) {
                        val firstMime = ev.files.firstOrNull()?.mime?.ifBlank { "*/*" } ?: "*/*"
                        if (allMediaStore) {
                            val ok = runCatching {
                                val nonNullMedia = mediaUris.filterNotNull()
                                val mediaClip = ClipData("NetTransferLiveClip", arrayOf(firstMime), ClipData.Item(nonNullMedia[0]))
                                for (i in 1 until nonNullMedia.size) mediaClip.addItem(ClipData.Item(nonNullMedia[i]))
                                cm.setPrimaryClip(mediaClip)
                                true
                            }.getOrDefault(false)
                            clipboardHasMediaStoreUris = ok
                        }
                        if (!clipboardHasMediaStoreUris && fileProviderUris.isNotEmpty()) {
                            val clip = ClipData("NetTransferLiveClip", arrayOf(firstMime), ClipData.Item(fileProviderUris[0]))
                            for (i in 1 until fileProviderUris.size) clip.addItem(ClipData.Item(fileProviderUris[i]))
                            cm.setPrimaryClip(clip)
                        }
                        pastedByA11y = BarService.pasteClipboardIntoFocus()
                    }
                    val inDocsUi = LiveClipboardRules.isDocumentsUiPackage(BarService.activeWindowPackageName())
                    if (!pastedByA11y && HardwareController.snapshot.value.suGranted && (!inDocsUi || clipboardHasMediaStoreUris)) {
                        syntheticPasteUntilMs = SystemClock.uptimeMillis() + 800L
                        ioPool.execute {
                            sleepQuietly(80L)
                            runCatching {
                                Runtime.getRuntime().exec(arrayOf("su", "-c", "input keycombination 113 50")).waitFor()
                            }
                        }
                    }
                    postSavedFilesNotification(savedFiles, displayDir)
                    val msg = if (savedFiles.size == 1) {
                        val firstLabel = savedFiles[0].name
                        Env.strOr(
                            R.string.clipboard_live_file_saved_hint,
                            "Saved $firstLabel to $displayDir",
                            firstLabel,
                        )
                    } else {
                        Env.strOr(
                            R.string.clipboard_live_file_saved_multi_hint,
                            "Saved ${savedFiles.size} files to $displayDir",
                            savedFiles.size,
                            displayDir,
                        )
                    }
                    runCatching { Toast.makeText(Env.app, msg, Toast.LENGTH_LONG).show() }
                }
            } catch (_: InterruptedIOException) {
                savedFiles.forEach { f -> runCatching { f.delete() } }
                pullProgressState.value = null
                Ticker.refresh(CloudClipboardItem.type)
            } catch (e: Exception) {
                savedFiles.forEach { f -> runCatching { f.delete() } }
                lastErrorState.value = e.message
                pullProgressState.value = LiveClipPullProgress(
                    jobId = jobId,
                    revId = ev.revId,
                    stage = LiveClipProtocol.STAGE_ERROR,
                    error = e.message.orEmpty(),
                    updatedAtMs = System.currentTimeMillis(),
                )
                Ticker.refresh(CloudClipboardItem.type)
                mainHandler.postDelayed({
                    if (pullProgressState.value?.jobId == jobId) {
                        pullProgressState.value = null
                        Ticker.refresh(CloudClipboardItem.type)
                    }
                }, 2_500L)
            }
        }
    }

    // --- Phase 2: Remote-keyboard Ctrl+V intercept (tells Mac/9950 to materialize & paste!) ---

    fun interceptRemoteCtrlV(session: RemoteKeyboardItem.ActiveSession, event: KeyEvent): Boolean {
        if (!isSyncActive()) return false
        val targetId = session.target.id
        val peer = peers[targetId]
        val targetIsDarwin = LiveClipboardRules.isDarwinTarget(
            session.target.os,
            session.target.platform,
            peer?.platform,
        )
        if (!LiveClipboardRules.isRemotePasteShortcut(
                targetIsDarwin,
                event.action, event.keyCode, event.repeatCount,
                event.isCtrlPressed, event.isAltPressed, event.isShiftPressed, event.isMetaPressed,
            )
        ) {
            return false
        }
        val fileEv = lastAnnouncedLocalFileEvent ?: pendingRemoteFileState.value ?: return false
        val doneSet = materializedTargetsForRev[fileEv.revId]
        if (doneSet != null && targetId in doneSet) return false

        val host = session.verifiedTailscaleBridge?.targetEndpoint?.host
            ?: session.verifiedDirectEndpoint?.host
            ?: peer?.tailscaleIp?.takeIf { it.isNotBlank() }
            ?: peer?.lanAddrs?.firstOrNull()
            ?: return false
        val port = session.verifiedTailscaleBridge?.targetEndpoint?.port
            ?: session.verifiedDirectEndpoint?.port
            ?: peer?.directPort?.takeIf { it > 0 }
            ?: 19878

        val identity = runCatching { CloudClipboardStore.loadIdentity() }.getOrDefault(NetTransferIdentity())
        if (!identity.isRegistered) return false

        ioPool.execute {
            val req = LiveClipMaterializeRequest(revId = fileEv.revId, autoPaste = true)
            val mat = LiveClipClient.materializeRemotePeer(identity, host, port, req, viaBridge = true)
                ?: LiveClipClient.materializeRemotePeer(identity, host, port, req, viaBridge = false)
                ?: return@execute
            if (!mat.ok || mat.jobId.isBlank()) return@execute
            lastRemoteTargetPull = Triple(host, port, mat.jobId)
            val startedMs = System.currentTimeMillis()
            while (true) {
                val st = LiveClipClient.pollRemotePullStatus(identity, host, port, mat.jobId, viaBridge = true)
                    ?: LiveClipClient.pollRemotePullStatus(identity, host, port, mat.jobId, viaBridge = false)
                    ?: break
                if (st.stage == LiveClipProtocol.STAGE_DONE) {
                    materializedTargetsForRev.getOrPut(fileEv.revId) { ConcurrentHashMap.newKeySet() }.add(targetId)
                    pullProgressState.value = null
                    lastRemoteTargetPull = null
                    break
                }
                if (st.stage == LiveClipProtocol.STAGE_CANCELED) {
                    pullProgressState.value = null
                    lastRemoteTargetPull = null
                    break
                }
                if (st.stage == LiveClipProtocol.STAGE_ERROR) {
                    pullProgressState.value = st
                    lastRemoteTargetPull = null
                    mainHandler.postDelayed({ pullProgressState.value = null }, 2_500L)
                    break
                }
                if (System.currentTimeMillis() - startedMs >= LiveClipboardRules.HUD_DELAY_MS || st.totalBytes >= LiveClipboardRules.HUD_INSTANT_SIZE_BYTES) {
                    pullProgressState.value = st
                }
                sleepQuietly(150L)
            }
        }
        return true
    }

    fun cancelActivePull() {
        localPullCancel.set(true)
        val remote = lastRemoteTargetPull
        if (remote != null) {
            val identity = runCatching { CloudClipboardStore.loadIdentity() }.getOrDefault(NetTransferIdentity())
            ioPool.execute {
                LiveClipClient.cancelRemotePull(identity, remote.first, remote.second, remote.third, viaBridge = true)
            }
        }
    }

    private fun sleepQuietly(ms: Long): Boolean = try {
        Thread.sleep(ms)
        true
    } catch (_: InterruptedException) {
        false
    }

    private fun toastOnMain(msg: String) {
        if (msg.isBlank()) return
        mainHandler.post {
            runCatching { Toast.makeText(Env.app, msg, Toast.LENGTH_SHORT).show() }
        }
    }
}
