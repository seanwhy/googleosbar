package com.meridian11.books.bentobar.items

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.DragEvent
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.itemsIndexed
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.ui.PopupSpec
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Section
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.ui.BentoGroup
import com.meridian11.books.bentobar.ui.BentoSplitPane
import com.meridian11.books.bentobar.ui.ChipRow
import com.meridian11.books.bentobar.ui.CompactFooterBar
import com.meridian11.books.bentobar.ui.FooterAction
import com.meridian11.books.bentobar.ui.InfoRow
import com.meridian11.books.bentobar.ui.InlineBanner
import com.meridian11.books.bentobar.ui.MenuEntry
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuScaffold
import com.meridian11.books.bentobar.ui.Meter
import com.meridian11.books.bentobar.ui.PopupTone
import com.meridian11.books.bentobar.ui.ScrollListPane
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.ui.SwitchRow
import com.meridian11.books.bentobar.ui.TextRow
import com.meridian11.books.bentobar.ui.rememberTick
import com.meridian11.books.bentobar.util.Sym
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object CloudClipboardItem : ItemType(
    "cloud_clipboard",
    R.string.item_cloud_clipboard_title,
    "brand:cloud_clipboard",
    R.string.item_cloud_clipboard_desc,
) {
    override val group = ItemGroup.TOOLS
    override val menuWidthDp = 680
    override val popupSpec = PopupSpec.workspace(680)
    override val iconOnly = true
    override val canBeActive = true
    override val discreet = true
    override val trigger = Trigger(R.string.trigger_cloud_clipboard, R.string.trigger_cloud_clipboard_short)

    data class LocalClipboardSnapshot(
        val text: String? = null,
        val files: List<CloudClipboardFiles.ClipboardFileSource> = emptyList(),
    ) {
        val hasFiles: Boolean get() = files.isNotEmpty()
        val hasText: Boolean get() = !text.isNullOrBlank()
        val isEmpty: Boolean get() = !hasFiles && !hasText
    }

    data class UploadProgressState(
        val fileIndex: Int,
        val fileCount: Int,
        val fileName: String,
        val fileSent: Long,
        val fileSize: Long,
        val sentOverall: Long = fileSent,
        val totalBytes: Long = fileSize,
        val reading: Boolean = false,
        val canceling: Boolean = false,
    ) {
        val fraction: Float
            get() {
                val tot = if (totalBytes > 0L) totalBytes else fileSize
                val snt = if (totalBytes > 0L) sentOverall else fileSent
                return if (tot <= 0L) 0f else (snt.toDouble() / tot.toDouble()).toFloat().coerceIn(0f, 1f)
            }
        val percent: Int
            get() {
                val tot = if (totalBytes > 0L) totalBytes else fileSize
                val snt = if (totalBytes > 0L) sentOverall else fileSent
                if (tot <= 0L || snt <= 0L) return 0
                if (snt >= tot) return 100
                return minOf(99, (snt * 100L / tot).toInt())
            }
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    internal val identityState = MutableStateFlow(NetTransferIdentity())
    internal val entriesState = MutableStateFlow<List<CloudClipboardEntry>>(emptyList())
    internal val localClipState = MutableStateFlow("")
    internal val localClipFilesState = MutableStateFlow<List<CloudClipboardFiles.ClipboardFileSource>>(emptyList())
    internal val syncingState = MutableStateFlow(false)
    internal val uploadProgressState = MutableStateFlow<UploadProgressState?>(null)
    internal val statusMessageState = MutableStateFlow<String?>(null)
    internal val errorMessageState = MutableStateFlow<String?>(null)

    @Volatile private var currentUploadCancel: AtomicBoolean? = null
    @Volatile private var initialized = false
    @Volatile private var lastAutoSyncMs = 0L

    private var clipListenerRegistered = false
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { readLocalClipboardSnapshot() }

    private fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            runCatching {
                identityState.value = CloudClipboardStore.loadIdentity()
                entriesState.value = CloudClipboardStore.loadHistory()
            }
        }
    }

    override fun onLive() {
        ensureInitialized()
        if (!clipListenerRegistered) {
            clipListenerRegistered = runCatching {
                Env.app.getSystemService(ClipboardManager::class.java)?.addPrimaryClipChangedListener(clipListener)
            }.isSuccess
        }
        readLocalClipboardSnapshot()
    }

    override fun onIdle() {
        if (clipListenerRegistered) {
            runCatching {
                Env.app.getSystemService(ClipboardManager::class.java)?.removePrimaryClipChangedListener(clipListener)
            }
            clipListenerRegistered = false
        }
    }

    override fun sample(now: Long) {
        ensureInitialized()
        val id = identityState.value
        if ((id.isRegistered || id.sessionCookie.isNotBlank()) && now - lastAutoSyncMs >= 60_000L) {
            lastAutoSyncMs = now
            refreshFromCloud(quiet = true)
        }
    }

    fun cancelCurrentUpload() {
        currentUploadCancel?.set(true)
        uploadProgressState.value?.let { cur ->
            if (!cur.canceling) {
                uploadProgressState.value = cur.copy(canceling = true)
            }
        }
    }

    internal fun formatFilesPreview(files: List<CloudClipboardFiles.ClipboardFileSource>): String {
        if (files.isEmpty()) return ""
        if (files.size == 1) {
            val f = files.first()
            return if (f.size > 0L) {
                val formattedSize = CloudClipboardFiles.formatBytes(f.size)
                Env.strOr(
                    R.string.clipboard_file_preview_single_size,
                    "[File] ${f.displayName} ($formattedSize)",
                    f.displayName,
                    formattedSize,
                )
            } else {
                Env.strOr(
                    R.string.clipboard_file_preview_single,
                    "[File] ${f.displayName}",
                    f.displayName,
                )
            }
        }
        val names = files.take(3).joinToString(", ") { it.displayName }
        return if (files.size > 3) {
            Env.strOr(
                R.string.clipboard_files_preview_multi_more,
                "[${files.size} files] $names, etc.",
                files.size,
                names,
            )
        } else {
            Env.strOr(
                R.string.clipboard_files_preview_multi,
                "[${files.size} files] $names",
                files.size,
                names,
            )
        }
    }

    internal fun readLocalClipboardSnapshot(): LocalClipboardSnapshot {
        val cm = runCatching { Env.app.getSystemService(ClipboardManager::class.java) }.getOrNull()
            ?: return LocalClipboardSnapshot()
        val clip: ClipData = runCatching { cm.primaryClip }.getOrNull()
            ?: return LocalClipboardSnapshot()
        return parseClipDataSnapshot(clip, updateState = true)
    }

    internal fun parseClipDataSnapshot(clip: ClipData?, updateState: Boolean = false): LocalClipboardSnapshot {
        if (clip == null || clip.itemCount <= 0) return LocalClipboardSnapshot()

        val uriFiles = ArrayList<CloudClipboardFiles.ClipboardFileSource>()
        val seenUris = LinkedHashSet<String>()
        val textParts = ArrayList<String>()

        fun collectUri(u: Uri?) {
            if (u == null) return
            val key = u.toString()
            if (key.isBlank() || !seenUris.add(key)) return
            resolveUriToFileSource(u)?.let { uriFiles.add(it) }
        }

        for (i in 0 until clip.itemCount) {
            val item = runCatching { clip.getItemAt(i) }.getOrNull() ?: continue
            collectUri(item.uri)
            val intent = item.intent
            if (intent != null) {
                collectUri(intent.data)
                val nestedClip = runCatching { intent.clipData }.getOrNull()
                if (nestedClip != null) {
                    for (j in 0 until nestedClip.itemCount) {
                        val nestedItem = runCatching { nestedClip.getItemAt(j) }.getOrNull() ?: continue
                        collectUri(nestedItem.uri)
                    }
                }
                @Suppress("DEPRECATION")
                val streamExtra = runCatching { intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) }.getOrNull()
                collectUri(streamExtra)
                @Suppress("DEPRECATION")
                val streamList = runCatching { intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) }.getOrNull()
                streamList?.forEach { collectUri(it) }
            }

            val rawText = item.text?.toString()?.trim()
            if (!rawText.isNullOrEmpty() && !rawText.startsWith("""{"version":""")) {
                textParts.add(rawText)
            } else if (item.uri == null && intent?.data == null) {
                val html = runCatching { item.htmlText?.toString()?.trim() }.getOrNull()
                if (!html.isNullOrEmpty() && !html.startsWith("""{"version":""")) {
                    textParts.add(html)
                }
            }
        }

        val combinedText = textParts.joinToString("\n").trim().takeIf { it.isNotEmpty() }
        val resolvedFiles = if (uriFiles.isNotEmpty()) {
            uriFiles
        } else {
            extractFileSourcesFromText(combinedText)
        }

        if (updateState) {
            if (resolvedFiles.isNotEmpty()) {
                localClipFilesState.value = resolvedFiles
            } else {
                localClipFilesState.value = emptyList()
            }
            if (!combinedText.isNullOrEmpty()) {
                localClipState.value = combinedText
            }
        }
        return LocalClipboardSnapshot(text = combinedText, files = resolvedFiles)
    }

    internal fun readLocalClipboard(): String? = readLocalClipboardSnapshot().text

    internal fun extractFileSourcesFromText(rawText: String?): List<CloudClipboardFiles.ClipboardFileSource> {
        if (rawText.isNullOrBlank()) return emptyList()
        val rawLines = rawText.lines()
            .map { it.trim().trim('\u0000') }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        if (rawLines.isEmpty() || rawLines.size > 32) return emptyList()

        // Support x-special/gnome-copied-files / KDE / Linux desktop file managers ("copy\nfile:///..." or "cut\nfile:///...")
        val lines = if (rawLines.size > 1 && (rawLines[0].equals("copy", ignoreCase = true) || rawLines[0].equals("cut", ignoreCase = true))) {
            rawLines.drop(1)
        } else {
            rawLines
        }
        if (lines.isEmpty()) return emptyList()

        val results = ArrayList<CloudClipboardFiles.ClipboardFileSource>()
        for (line in lines) {
            val token = line.trim('"', '\'').trim()
            if (token.isEmpty()) return emptyList()
            when {
                token.startsWith("content://", ignoreCase = true) -> {
                    val src = runCatching { resolveUriToFileSource(Uri.parse(token)) }.getOrNull() ?: return emptyList()
                    results.add(src)
                }
                token.startsWith("file://", ignoreCase = true) -> {
                    val path = CloudClipboardFiles.cleanPath(token)
                    if (path.isEmpty()) return emptyList()
                    results.add(fileToSource(File(path)))
                }
                looksLikeLocalFilePath(token) -> {
                    val cleaned = CloudClipboardFiles.cleanPath(token)
                    val expanded = if (cleaned.startsWith("~/")) {
                        "/storage/emulated/10/" + cleaned.removePrefix("~/")
                    } else {
                        cleaned
                    }
                    results.add(fileToSource(File(expanded)))
                }
                else -> return emptyList()
            }
        }
        return results
    }

    private fun looksLikeLocalFilePath(token: String): Boolean {
        if (token.contains('\n') || token.contains('\r')) return false
        val knownPrefix = token.startsWith("/storage/") ||
            token.startsWith("/sdcard/") ||
            token.startsWith("/mnt/") ||
            token.startsWith("/home/") ||
            token.startsWith("/tmp/") ||
            token.startsWith("/data/") ||
            token.startsWith("~/")
        if (knownPrefix) return true
        if (token.startsWith("/") && token.length > 2 && !token.startsWith("//")) {
            return runCatching { File(token).exists() }.getOrDefault(false)
        }
        return false
    }

    fun hasAllFilesAccess(context: android.content.Context? = runCatching { Env.app }.getOrNull()): Boolean {
        if (context == null) return false
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        }.getOrDefault(false)
    }

    fun hasMediaOrStoragePermission(context: android.content.Context? = runCatching { Env.app }.getOrNull()): Boolean {
        if (context == null) return false
        if (hasAllFilesAccess(context)) return true
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                context.checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED ||
                    context.checkSelfPermission(android.Manifest.permission.READ_MEDIA_VIDEO) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED ||
                    context.checkSelfPermission(android.Manifest.permission.READ_MEDIA_AUDIO) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            } else {
                context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        }.getOrDefault(false)
    }

    fun requestFileAccessPermission() {
        val ctx = runCatching { Env.app }.getOrNull() ?: return
        com.meridian11.books.bentobar.ui.MainActivity.requestFilePermissions(ctx)
    }

    internal fun fileToSource(file: File): CloudClipboardFiles.ClipboardFileSource {
        val resolved = CloudClipboardFiles.resolveExistingLocalFile(file)
        val name = resolved.name.ifBlank { file.name.ifBlank { resolved.path } }
        val absPath = runCatching { resolved.canonicalPath }.getOrElse { resolved.absolutePath }
        if (resolved.isDirectory) {
            return CloudClipboardFiles.ClipboardFileSource(
                displayName = name,
                size = 0L,
                isDirectory = true,
                exists = true,
                localPath = absPath,
            )
        }
        if (!resolved.exists() || !resolved.isFile) {
            return CloudClipboardFiles.ClipboardFileSource(
                displayName = name,
                size = 0L,
                isDirectory = false,
                exists = false,
                localPath = absPath,
            )
        }
        val readable = resolved.canRead()
        val length = runCatching { resolved.length() }.getOrDefault(0L)
        return CloudClipboardFiles.ClipboardFileSource(
            displayName = name,
            size = length,
            isDirectory = false,
            exists = true,
            unreadable = !readable,
            localPath = absPath,
            streamProvider = if (readable) { { resolved.inputStream() } } else null,
        )
    }

    private fun extractDocumentId(uri: Uri): String? {
        val fromContract = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        if (!fromContract.isNullOrBlank()) return fromContract
        val segments = runCatching { uri.pathSegments }.getOrNull().orEmpty()
        val docIdx = segments.indexOf("document")
        if (docIdx >= 0 && docIdx + 1 < segments.size) {
            return Uri.decode(segments[docIdx + 1])
        }
        val treeIdx = segments.indexOf("tree")
        if (treeIdx >= 0 && treeIdx + 1 < segments.size) {
            return Uri.decode(segments[treeIdx + 1])
        }
        return null
    }

    private fun queryMediaStoreFileById(numericId: Long): Pair<String?, String?> {
        val resolver = runCatching { Env.app.contentResolver }.getOrNull() ?: return null to null
        val mediaUri = runCatching {
            android.provider.MediaStore.Files.getContentUri("external", numericId)
        }.getOrNull() ?: return null to null
        var dataPath: String? = null
        var name: String? = null
        var relPath: String? = null
        runCatching {
            resolver.query(
                mediaUri,
                arrayOf(
                    "_data",
                    OpenableColumns.DISPLAY_NAME,
                    android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val dataIdx = cursor.getColumnIndex("_data")
                    if (dataIdx >= 0 && !cursor.isNull(dataIdx)) {
                        dataPath = cursor.getString(dataIdx)
                    }
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx)
                    }
                    val relIdx = cursor.getColumnIndex(android.provider.MediaStore.MediaColumns.RELATIVE_PATH)
                    if (relIdx >= 0 && !cursor.isNull(relIdx)) {
                        relPath = cursor.getString(relIdx)
                    }
                }
            }
        }
        if (dataPath.isNullOrBlank() && !relPath.isNullOrBlank() && !name.isNullOrBlank()) {
            val cleanRel = relPath!!.trimStart('/').let { if (it.endsWith('/')) it else "$it/" }
            val resolved = CloudClipboardFiles.resolveExistingLocalFile(File("/storage/emulated/10/$cleanRel$name"))
            dataPath = resolved.path
        }
        return dataPath to name
    }

    private fun resolveDocumentUriToLocalFile(uri: Uri, hintDisplayName: String? = null): File? {
        return runCatching {
            val resolver = runCatching { Env.app.contentResolver }.getOrNull()
            // 1. Try querying `_data` directly from the URI (works for MediaStore & many providers)
            if (resolver != null) {
                var directDataPath: String? = null
                runCatching {
                    resolver.query(uri, arrayOf("_data"), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex("_data")
                            if (idx >= 0 && !cursor.isNull(idx)) {
                                directDataPath = cursor.getString(idx)
                            }
                        }
                    }
                }
                val direct = directDataPath
                if (!direct.isNullOrBlank() && direct.startsWith("/")) {
                    val candidate = CloudClipboardFiles.resolveExistingLocalFile(File(direct))
                    if (candidate.exists()) return@runCatching candidate
                }
            }

            // 2. Check MediaStore numeric IDs for DownloadsProvider (`msf:123`, `123`) and MediaDocumentsProvider (`image:123`, etc.)
            var effectiveName = hintDisplayName
            val docId = extractDocumentId(uri)
            val authority = uri.authority.orEmpty().lowercase()
            if (!docId.isNullOrBlank() &&
                (authority == "com.android.providers.downloads.documents" ||
                    authority == "com.android.providers.media.documents")
            ) {
                val numericId = docId.substringAfter(':', docId).toLongOrNull()
                if (numericId != null) {
                    val (mediaPath, mediaName) = queryMediaStoreFileById(numericId)
                    if (!mediaPath.isNullOrBlank() && mediaPath.startsWith("/")) {
                        val candidate = CloudClipboardFiles.resolveExistingLocalFile(File(mediaPath))
                        if (candidate.exists()) return@runCatching candidate
                    }
                    if (effectiveName.isNullOrBlank() && !mediaName.isNullOrBlank()) {
                        effectiveName = mediaName
                    }
                }
            }

            // 3. Pure string-based Document/FileProvider URI resolution (works without PackageManager queries)
            CloudClipboardFiles.resolveDocumentUriStringToLocalFile(uri.toString(), effectiveName)
        }.getOrNull()
    }

    private fun resolveUriToFileSource(uri: Uri): CloudClipboardFiles.ClipboardFileSource? {
        val scheme = uri.scheme?.lowercase() ?: return null
        val rawUriStr = uri.toString()
        if (scheme == "file") {
            val cleaned = CloudClipboardFiles.cleanPath(rawUriStr).ifEmpty { uri.path ?: return null }
            return fileToSource(File(cleaned)).copy(sourceUri = rawUriStr)
        }
        if (scheme != "content") return null

        val resolver = runCatching { Env.app.contentResolver }.getOrNull() ?: return null
        var displayName: String? = null
        var size = -1L
        var mimeType: String? = runCatching { resolver.getType(uri) }.getOrNull()

        // Query OpenableColumns first (without DocumentsContract.COLUMN_MIME_TYPE, which throws IllegalArgumentException on strict FileProviders).
        runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }

        if (mimeType == null) {
            runCatching {
                resolver.query(
                    uri,
                    arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        if (mimeIdx >= 0 && !cursor.isNull(mimeIdx)) {
                            mimeType = cursor.getString(mimeIdx)
                        }
                    }
                }
            }
        }

        val localFallback = resolveDocumentUriToLocalFile(uri, displayName)
        val authority = uri.authority.orEmpty().lowercase()
        val hasDeterministicLocalPath = localFallback != null && (
            localFallback.exists() ||
                authority == "com.android.externalstorage.documents" ||
                rawUriStr.contains("raw:", ignoreCase = true) ||
                rawUriStr.contains("raw%3A", ignoreCase = true) ||
                rawUriStr.contains("/storage/emulated/", ignoreCase = true)
            )
        val localCanonicalPath = if (hasDeterministicLocalPath && localFallback != null) {
            runCatching { localFallback.canonicalPath }.getOrElse { localFallback.absolutePath }
        } else {
            rawUriStr
        }

        val fallbackName = displayName?.takeIf { it.isNotBlank() }
            ?: localFallback?.name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment
                ?.substringAfterLast('/')
                ?.substringAfterLast(':')
                ?.takeIf { it.isNotBlank() }
            ?: "clipboard.bin"
        val finalName = displayName?.takeIf { it.isNotBlank() } ?: fallbackName

        if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR ||
            localFallback?.isDirectory == true ||
            (rawUriStr.contains("/tree/") && !rawUriStr.contains("/document/"))
        ) {
            return CloudClipboardFiles.ClipboardFileSource(
                displayName = finalName,
                size = 0L,
                isDirectory = true,
                exists = true,
                localPath = localCanonicalPath,
                sourceUri = rawUriStr,
            )
        }

        // If localFallback exists and is directly readable, prefer its exact metadata and fast FileInputStream.
        if (localFallback != null && localFallback.exists() && localFallback.isFile && localFallback.canRead()) {
            val localLen = runCatching { localFallback.length() }.getOrDefault(0L)
            val resolvedLen = if (localLen > 0L) localLen else size.coerceAtLeast(0L)
            if (resolvedLen > 0L) {
                return CloudClipboardFiles.ClipboardFileSource(
                    displayName = finalName,
                    size = resolvedLen,
                    isDirectory = false,
                    exists = true,
                    unreadable = false,
                    localPath = localCanonicalPath,
                    sourceUri = rawUriStr,
                    streamProvider = {
                        if (localFallback.exists() && localFallback.canRead()) {
                            localFallback.inputStream()
                        } else {
                            resolver.openInputStream(uri) ?: throw FileUnreadableException(
                                Env.strOr(R.string.clipboard_err_file_cannot_open, "Cannot read file: $finalName", finalName)
                            )
                        }
                    },
                )
            }
        }

        if (size <= 0L) {
            val pfdLen = runCatching {
                resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            }.getOrDefault(-1L)
            if (pfdLen > 0L) size = pfdLen
        }

        if (size <= 0L) {
            val afdLen = runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
            if (afdLen > 0L) size = afdLen
        }

        if (size <= 0L && localFallback != null && localFallback.exists() && localFallback.isFile) {
            val localLen = runCatching { localFallback.length() }.getOrDefault(-1L)
            if (localLen > 0L) size = localLen
        }

        // When localFallback is not directly readable via File, spool the content:// stream now while the
        // clipboard URI grant is active so pushFile can read the file twice (SHA-256 + HTTP body).
        if (size <= CloudClipboardProtocol.MAX_FILE_BYTES) {
            val spooled = spoolContentUriToSource(
                uri = uri,
                displayName = finalName,
                dedupKey = localCanonicalPath,
                sourceUri = rawUriStr,
                localFallback = localFallback,
            )
            if (!spooled.unreadable && spooled.exists && spooled.size > 0L && spooled.streamProvider != null) {
                return spooled
            }
            if (size <= 0L) {
                return spooled
            }
        }

        val canOpenNow = (localFallback != null && localFallback.exists() && localFallback.canRead()) ||
            runCatching { resolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false) ||
            runCatching { resolver.openInputStream(uri)?.use { true } ?: false }.getOrDefault(false)

        return CloudClipboardFiles.ClipboardFileSource(
            displayName = finalName,
            size = size,
            isDirectory = false,
            exists = true,
            unreadable = !canOpenNow,
            localPath = localCanonicalPath,
            sourceUri = rawUriStr,
            streamProvider = if (canOpenNow) {
                {
                    if (localFallback != null && localFallback.exists() && localFallback.canRead()) {
                        localFallback.inputStream()
                    } else {
                        resolver.openInputStream(uri) ?: throw FileUnreadableException(
                            Env.strOr(R.string.clipboard_err_file_cannot_open, "Cannot read file: $finalName", finalName)
                        )
                    }
                }
            } else null,
        )
    }

    private fun spoolContentUriToSource(
        uri: Uri,
        displayName: String,
        dedupKey: String,
        sourceUri: String = uri.toString(),
        localFallback: File? = null,
    ): CloudClipboardFiles.ClipboardFileSource {
        val resolver = runCatching { Env.app.contentResolver }.getOrNull()
            ?: return CloudClipboardFiles.ClipboardFileSource(
                displayName = displayName,
                size = 0L,
                unreadable = true,
                localPath = dedupKey,
                sourceUri = sourceUri,
            )
        return try {
            val dir = File(Env.app.cacheDir, "cloud_clip_spool").apply { mkdirs() }
            // Clean up stale spool files older than 10 minutes
            val now = System.currentTimeMillis()
            dir.listFiles()?.forEach { f ->
                if (now - f.lastModified() > 10 * 60_000L) {
                    runCatching { f.delete() }
                }
            }
            val cleanName = CloudClipboardProtocol.normalizeFileName(displayName)
            val keyHash = Integer.toHexString(sourceUri.hashCode())
            val tempFile = File(dir, "spool_${keyHash}_$cleanName")
            val fallbackOpener: () -> java.io.InputStream = {
                when {
                    tempFile.exists() && tempFile.canRead() -> tempFile.inputStream()
                    localFallback != null && localFallback.exists() && localFallback.canRead() -> localFallback.inputStream()
                    else -> resolver.openInputStream(uri) ?: throw FileUnreadableException(
                        Env.strOr(R.string.clipboard_err_file_cannot_open, "Cannot read file: $displayName", displayName)
                    )
                }
            }
            if (tempFile.exists() && tempFile.length() > 0L && now - tempFile.lastModified() < 5_000L) {
                val cachedLen = tempFile.length()
                return CloudClipboardFiles.ClipboardFileSource(
                    displayName = displayName,
                    size = cachedLen,
                    exists = true,
                    localPath = dedupKey,
                    sourceUri = sourceUri,
                    streamProvider = fallbackOpener,
                )
            }

            val input = resolver.openInputStream(uri)
                ?: return CloudClipboardFiles.ClipboardFileSource(
                    displayName = displayName,
                    size = 0L,
                    exists = false,
                    localPath = dedupKey,
                    sourceUri = sourceUri,
                )
            input.use { stream ->
                var total = 0L
                val buffer = ByteArray(64 * 1024)
                FileOutputStream(tempFile).use { out ->
                    while (true) {
                        val n = stream.read(buffer)
                        if (n <= 0) break
                        total += n
                        if (total > CloudClipboardProtocol.MAX_FILE_BYTES) {
                            break
                        }
                        out.write(buffer, 0, n)
                    }
                }
                if (total <= 0L || total > CloudClipboardProtocol.MAX_FILE_BYTES) {
                    runCatching { tempFile.delete() }
                    return CloudClipboardFiles.ClipboardFileSource(
                        displayName = displayName,
                        size = total,
                        exists = true,
                        localPath = dedupKey,
                        sourceUri = sourceUri,
                    )
                }
                CloudClipboardFiles.ClipboardFileSource(
                    displayName = displayName,
                    size = total,
                    exists = true,
                    localPath = dedupKey,
                    sourceUri = sourceUri,
                    streamProvider = fallbackOpener,
                )
            }
        } catch (_: FileNotFoundException) {
            CloudClipboardFiles.ClipboardFileSource(
                displayName = displayName,
                size = 0L,
                exists = false,
                localPath = dedupKey,
                sourceUri = sourceUri,
            )
        } catch (_: SecurityException) {
            CloudClipboardFiles.ClipboardFileSource(
                displayName = displayName,
                size = 0L,
                unreadable = true,
                localPath = dedupKey,
                sourceUri = sourceUri,
            )
        } catch (_: IOException) {
            CloudClipboardFiles.ClipboardFileSource(
                displayName = displayName,
                size = 0L,
                unreadable = true,
                localPath = dedupKey,
                sourceUri = sourceUri,
            )
        }
    }

    private fun refreshFileSource(src: CloudClipboardFiles.ClipboardFileSource): CloudClipboardFiles.ClipboardFileSource {
        if (!src.unreadable && src.exists && src.size > 0L && src.streamProvider != null) {
            return src
        }
        val uriCandidate = src.sourceUri?.trim().orEmpty()
        if (uriCandidate.startsWith("content://", ignoreCase = true) || uriCandidate.startsWith("file://", ignoreCase = true)) {
            val resolvedFromUri = runCatching { resolveUriToFileSource(Uri.parse(uriCandidate)) }.getOrNull()
            if (resolvedFromUri != null && !resolvedFromUri.unreadable && resolvedFromUri.exists && resolvedFromUri.size > 0L) {
                return resolvedFromUri
            }
        }
        val path = src.localPath?.trim().orEmpty()
        if (path.isNotEmpty()) {
            val resolvedFromPath = if (path.startsWith("content://", ignoreCase = true) || path.startsWith("file://", ignoreCase = true)) {
                runCatching { resolveUriToFileSource(Uri.parse(path)) }.getOrNull()
            } else {
                fileToSource(File(path)).copy(sourceUri = src.sourceUri)
            }
            if (resolvedFromPath != null) return resolvedFromPath
        }
        return src
    }

    fun shortcutOf(item: ItemConfig): CloudClipboardShortcut =
        CloudClipboardShortcut.parse(item.opt("shortcut", CloudClipboardShortcut.DEFAULT.serialize()))

    fun isShortcutEnabled(item: ItemConfig): Boolean =
        item.optBool("shortcutEnabled", true)

    fun activeConfig(): ItemConfig? {
        val cfg = runCatching { Store.config.value }.getOrNull() ?: return null
        return cfg.items.firstOrNull { it.type == type && it.section != Section.OFF }
            ?: cfg.items.firstOrNull { it.type == type }
    }

    /**
     * Checks if [event] matches the configured Cloud Clipboard shortcut.
     * Returns true if matched and triggers selection capture + cloud upload.
     */
    fun matchesShortcut(event: KeyEvent): Boolean {
        val item = activeConfig() ?: return false
        if (!isShortcutEnabled(item)) return false
        val shortcut = shortcutOf(item)
        return shortcut.matches(event)
    }

    fun pushCapturedClip(snapshot: LocalClipboardSnapshot, fromShortcut: Boolean = false) {
        if (snapshot.hasFiles) {
            pushCapturedFiles(snapshot.files, fromShortcut = fromShortcut)
        } else {
            pushCapturedText(snapshot.text, fromShortcut = fromShortcut)
        }
    }

    fun pushCapturedInput(
        rawText: String?,
        stagedFiles: List<CloudClipboardFiles.ClipboardFileSource> = emptyList(),
        fromShortcut: Boolean = false,
    ) {
        if (stagedFiles.isNotEmpty()) {
            pushCapturedFiles(stagedFiles, fromShortcut = fromShortcut)
            return
        }
        val textFiles = extractFileSourcesFromText(rawText)
        if (textFiles.isNotEmpty()) {
            pushCapturedFiles(textFiles, fromShortcut = fromShortcut)
            return
        }
        pushCapturedText(rawText, fromShortcut = fromShortcut)
    }

    fun pushCapturedFiles(
        sources: List<CloudClipboardFiles.ClipboardFileSource>,
        fromShortcut: Boolean = false,
    ) {
        ensureInitialized()
        if (syncingState.value) {
            val msg = Env.strOr(
                R.string.clipboard_status_already_uploading,
                "A file upload is already in progress. Wait or cancel the current upload.",
            )
            statusMessageState.value = msg
            if (fromShortcut) toastOnMain(msg)
            Ticker.refresh(type)
            return
        }

        val id = identityState.value
        if (!id.isRegistered) {
            val msg = Env.strOr(
                R.string.clipboard_err_not_registered,
                "Device is not registered yet. Configure Cloud clipboard in settings.",
            )
            errorMessageState.value = msg
            if (fromShortcut) toastOnMain(msg)
            Ticker.refresh(type)
            return
        }

        val refreshedSources = sources.map { refreshFileSource(it) }
        val plan = CloudClipboardFiles.planSources(refreshedSources)
        val skips = plan.skipSummary()
        val hadPermissionOrMissingFailure = refreshedSources.any { it.unreadable || !it.exists }
        if (plan.accepted.isEmpty()) {
            if (!hasAllFilesAccess() && (hadPermissionOrMissingFailure || sources.isNotEmpty())) {
                val permMsg = Env.strOr(
                    R.string.clipboard_err_need_all_files_opened,
                    "File read permission is missing. Opened \"All files access\" settings—turn it on to upload files.",
                )
                errorMessageState.value = permMsg
                statusMessageState.value = null
                toastOnMain(
                    Env.strOr(
                        R.string.clipboard_toast_enable_all_files_copied,
                        "Turn on \"All files access\" for BentoBar to read and upload copied files",
                    )
                )
                requestFileAccessPermission()
                Ticker.refresh(type)
                return
            }
            val msg = if (skips.isNotBlank()) {
                Env.strOr(R.string.clipboard_err_no_uploadable_files_skips, "No uploadable files. $skips", skips)
            } else {
                Env.strOr(R.string.clipboard_err_no_uploadable_files, "No uploadable files.")
            }
            errorMessageState.value = msg
            statusMessageState.value = null
            if (fromShortcut) toastOnMain(msg)
            Ticker.refresh(type)
            return
        }

        val totalBytes = plan.accepted.sumOf { it.size.coerceAtLeast(0L) }
        val cancelFlag = AtomicBoolean(false)
        currentUploadCancel = cancelFlag
        syncingState.value = true
        errorMessageState.value = null
        val first = plan.accepted.first()
        uploadProgressState.value = UploadProgressState(
            fileIndex = 0,
            fileCount = plan.accepted.size,
            fileName = first.name,
            fileSent = 0L,
            fileSize = first.size,
            sentOverall = 0L,
            totalBytes = totalBytes,
            reading = true,
            canceling = false,
        )
        statusMessageState.value = Env.strOr(
            R.string.clipboard_status_uploading_first,
            "Uploading file (1/${plan.accepted.size}): ${first.name}…",
            plan.accepted.size,
            first.name,
        )
        if (fromShortcut) {
            toastOnMain(
                Env.strOr(
                    R.string.clipboard_toast_uploading_start,
                    "Uploading file to VPS panel: ${first.name}",
                    first.name,
                )
            )
        }
        Ticker.refresh(type)

        executor.execute {
            var done = 0
            var completedBytes = 0L
            var canceled = false
            var error: String? = null
            var needPermPrompt = false
            try {
                for ((index, fileItem) in plan.accepted.withIndex()) {
                    if (cancelFlag.get()) {
                        canceled = true
                        break
                    }
                    uploadProgressState.value = UploadProgressState(
                        fileIndex = index,
                        fileCount = plan.accepted.size,
                        fileName = fileItem.name,
                        fileSent = 0L,
                        fileSize = fileItem.size,
                        sentOverall = completedBytes,
                        totalBytes = totalBytes,
                        reading = true,
                        canceling = cancelFlag.get(),
                    )
                    statusMessageState.value = Env.strOr(
                        R.string.clipboard_status_uploading_n,
                        "Uploading (${index + 1}/${plan.accepted.size}): ${fileItem.name}",
                        index + 1,
                        plan.accepted.size,
                        fileItem.name,
                    )
                    Ticker.refresh(type)

                    var lastTickMs = 0L
                    val created = CloudClipboardClient.pushFile(
                        identity = id,
                        fileName = fileItem.name,
                        size = fileItem.size,
                        streamProvider = fileItem.streamProvider,
                        onProgress = { sent ->
                            val nowMs = System.currentTimeMillis()
                            if (sent >= fileItem.size || nowMs - lastTickMs >= 100L) {
                                lastTickMs = nowMs
                                uploadProgressState.value = UploadProgressState(
                                    fileIndex = index,
                                    fileCount = plan.accepted.size,
                                    fileName = fileItem.name,
                                    fileSent = sent,
                                    fileSize = fileItem.size,
                                    sentOverall = completedBytes + sent.coerceIn(0L, fileItem.size),
                                    totalBytes = totalBytes,
                                    reading = false,
                                    canceling = cancelFlag.get(),
                                )
                            }
                        },
                        isCancelled = { cancelFlag.get() },
                    )
                    done++
                    completedBytes += fileItem.size
                    val updated = CloudClipboardStore.mergeEntries(listOf(created), entriesState.value)
                    entriesState.value = updated
                    CloudClipboardStore.saveHistory(updated)
                }
            } catch (_: InterruptedIOException) {
                canceled = true
            } catch (e: Exception) {
                if (cancelFlag.get()) {
                    canceled = true
                } else {
                    val msg = e.message ?: Env.strOr(R.string.clipboard_err_upload_failed, "File upload failed.")
                    if (!hasAllFilesAccess() && (
                            e is SecurityException ||
                                e.cause is SecurityException ||
                                e is FileReadFailedException ||
                                e is FileUnreadableException ||
                                e.cause is FileUnreadableException ||
                                e is FileNotFoundException ||
                                e.cause is FileNotFoundException
                        )
                    ) {
                        needPermPrompt = true
                        error = Env.strOr(
                            R.string.clipboard_err_need_all_files_retry,
                            "File read permission is missing. Turn on \"All files access\" in the system settings that open, then try again.",
                        )
                    } else {
                        error = msg
                    }
                }
            } finally {
                currentUploadCancel = null
                uploadProgressState.value = null
                syncingState.value = false
                runCatching {
                    val nowMs = System.currentTimeMillis()
                    File(Env.app.cacheDir, "cloud_clip_spool").listFiles()?.forEach { f ->
                        if (nowMs - f.lastModified() > 10 * 60_000L) f.delete()
                    }
                }
                if (needPermPrompt) {
                    mainHandler.post {
                        toastOnMain(
                            Env.strOr(
                                R.string.clipboard_toast_enable_all_files,
                                "Turn on \"All files access\" for BentoBar to read and upload files",
                            )
                        )
                        requestFileAccessPermission()
                    }
                }
                val finalMessage = CloudClipboardFiles.uploadResultMessage(
                    done = done,
                    total = plan.accepted.size,
                    canceled = canceled,
                    error = error,
                    skips = skips,
                )
                if (error != null && !canceled) {
                    errorMessageState.value = finalMessage
                    statusMessageState.value = null
                } else {
                    statusMessageState.value = finalMessage
                    errorMessageState.value = null
                }
                if (fromShortcut && finalMessage.isNotBlank()) {
                    toastOnMain(finalMessage)
                }
                Ticker.refresh(type)
            }
        }
    }

    fun pushCapturedText(rawText: String?, fromShortcut: Boolean = false) {
        ensureInitialized()
        val cleaned = rawText?.trim().orEmpty()
        if (cleaned.isEmpty()) {
            val msg = Env.strOr(
                R.string.clipboard_err_no_text_or_clip,
                "No selected text or clipboard content detected",
            )
            errorMessageState.value = msg
            if (fromShortcut) toastOnMain(msg)
            Ticker.refresh(type)
            return
        }

        val textFiles = extractFileSourcesFromText(cleaned)
        if (textFiles.isNotEmpty()) {
            pushCapturedFiles(textFiles, fromShortcut = fromShortcut)
            return
        }

        runCatching { Env.copy(cleaned) }
        localClipState.value = cleaned

        val id = identityState.value
        if (!id.isRegistered) {
            val msg = Env.strOr(
                R.string.clipboard_err_not_registered,
                "Device is not registered yet. Configure Cloud clipboard in settings.",
            )
            errorMessageState.value = msg
            if (fromShortcut) toastOnMain(msg)
            Ticker.refresh(type)
            return
        }

        syncingState.value = true
        errorMessageState.value = null
        statusMessageState.value = Env.strOr(R.string.clipboard_status_sending, "Sending to cloud clipboard…")
        Ticker.refresh(type)

        executor.execute {
            try {
                val created = CloudClipboardClient.pushText(id, cleaned, id.displayName.ifBlank { null })
                val updated = CloudClipboardStore.mergeEntries(listOf(created), entriesState.value)
                entriesState.value = updated
                CloudClipboardStore.saveHistory(updated)
                val preview = created.preview(28)
                statusMessageState.value = Env.strOr(
                    R.string.clipboard_status_sent_to_server,
                    "Sent to cloud server: $preview",
                    preview,
                )
                errorMessageState.value = null
                if (fromShortcut) {
                    toastOnMain(
                        Env.strOr(
                            R.string.clipboard_toast_sent_to_cloud,
                            "Sent to cloud clipboard: $preview",
                            preview,
                        )
                    )
                }
            } catch (e: Exception) {
                val err = e.message ?: Env.strOr(R.string.clipboard_err_send_failed, "Send failed")
                errorMessageState.value = err
                statusMessageState.value = null
                if (fromShortcut) {
                    toastOnMain(err)
                }
            } finally {
                syncingState.value = false
                Ticker.refresh(type)
            }
        }
    }

    fun refreshFromCloud(quiet: Boolean = false) {
        ensureInitialized()
        val id = identityState.value
        if (!id.isRegistered && id.sessionCookie.isBlank()) {
            if (!quiet) {
                errorMessageState.value = Env.strOr(
                    R.string.clipboard_err_configure_first,
                    "Please register this device or configure the panel connection in settings first",
                )
            }
            return
        }
        if (syncingState.value) return
        syncingState.value = true
        if (!quiet) {
            errorMessageState.value = null
            statusMessageState.value = Env.strOr(R.string.clipboard_status_syncing_cloud, "Syncing cloud clipboard…")
        }
        Ticker.refresh(type)

        executor.execute {
            try {
                val remoteItems = CloudClipboardClient.fetchItems(id)
                val localOnly = entriesState.value.filter { it.id.isBlank() || it.id.startsWith("local-") }
                val merged = CloudClipboardStore.mergeEntries(remoteItems, localOnly)
                entriesState.value = merged
                CloudClipboardStore.saveHistory(merged)
                errorMessageState.value = null
                if (!quiet) {
                    statusMessageState.value = when {
                        remoteItems.isEmpty() -> Env.strOr(R.string.clipboard_status_cloud_empty, "No items in cloud clipboard")
                        remoteItems.size == 1 -> Env.strOr(R.string.clipboard_status_synced_one, "Synced 1 cloud item")
                        else -> Env.strOr(
                            R.string.clipboard_status_synced_count,
                            "Synced ${remoteItems.size} cloud items",
                            remoteItems.size,
                        )
                    }
                }
            } catch (e: Exception) {
                if (!quiet) {
                    errorMessageState.value = e.message ?: Env.strOr(
                        R.string.clipboard_err_pull_failed,
                        "Failed to pull cloud clipboard",
                    )
                    statusMessageState.value = null
                }
            } finally {
                syncingState.value = false
                Ticker.refresh(type)
            }
        }
    }

    fun deleteCloudEntry(entry: CloudClipboardEntry) {
        ensureInitialized()
        val updatedLocal = entriesState.value.filterNot {
            (entry.id.isNotBlank() && it.id == entry.id) || (!entry.isFile && it.text == entry.text)
        }
        entriesState.value = updatedLocal
        CloudClipboardStore.saveHistory(updatedLocal)
        Ticker.refresh(type)

        val id = identityState.value
        if (entry.id.isBlank() || entry.id.startsWith("local-") || (!id.isRegistered && id.sessionCookie.isBlank())) {
            return
        }
        executor.execute {
            runCatching {
                CloudClipboardClient.deleteItem(id, entry.id)
            }
        }
    }

    fun enrollDevice(
        vpsUrl: String,
        displayName: String,
        registrationCode: String,
        sessionCookie: String,
        onDone: (Result<NetTransferIdentity>) -> Unit = {},
    ) {
        ensureInitialized()
        syncingState.value = true
        errorMessageState.value = null
        statusMessageState.value = Env.strOr(R.string.clipboard_status_enrolling, "Registering device with panel…")
        Ticker.refresh(type)

        executor.execute {
            val result = runCatching {
                val enrolled = CloudClipboardClient.enroll(vpsUrl, displayName, registrationCode, sessionCookie)
                CloudClipboardStore.saveIdentity(enrolled)
                identityState.value = enrolled
                RemoteKeyboardReceiver.onIdentityUpdated()
                LiveClipboardSync.onIdentityUpdated()
                enrolled
            }
            syncingState.value = false
            result.onSuccess {
                statusMessageState.value = Env.strOr(
                    R.string.clipboard_status_enrolled,
                    "Device registered (${it.displayName})",
                    it.displayName,
                )
                errorMessageState.value = null
            }.onFailure { e ->
                errorMessageState.value = e.message ?: Env.strOr(R.string.clipboard_err_enroll_failed, "Registration failed")
                statusMessageState.value = null
            }
            Ticker.refresh(type)
            mainHandler.post { onDone(result) }
        }
    }

    private fun toastOnMain(message: String) {
        mainHandler.post {
            runCatching {
                Toast.makeText(Env.app, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    internal fun receiveEntry(entry: CloudClipboardEntry, paste: Boolean, host: MenuHost) {
        val contentToCopy = if (entry.isFile) {
            val baseUrl = identityState.value.vpsUrl.trimEnd('/')
            when {
                entry.url.startsWith("http://") || entry.url.startsWith("https://") -> entry.url
                entry.url.startsWith("/") -> "$baseUrl${entry.url}"
                entry.fileId.isNotBlank() -> "$baseUrl/api/clipboard/files/${entry.fileId}"
                else -> entry.text.ifBlank { entry.fileName }
            }
        } else {
            entry.text
        }
        if (contentToCopy.isBlank()) return
        Env.copy(contentToCopy)
        localClipState.value = contentToCopy
        val preview = entry.preview(24)
        statusMessageState.value = Env.strOr(
            R.string.clipboard_status_copied_entry,
            "Copied to local clipboard: $preview",
            preview,
        )
        errorMessageState.value = null
        Ticker.refresh(type)

        if (paste) {
            host.afterClose {
                runCatching {
                    com.meridian11.books.bentobar.bar.BarService.pasteIntoFocus(contentToCopy)
                }
            }
        } else {
            toastOnMain(Env.strOr(R.string.clipboard_toast_copied, "Copied to local clipboard"))
            host.close()
        }
    }

    override fun state(item: ItemConfig): ItemState {
        ensureInitialized()
        val id = identityState.value
        val entries = entriesState.value
        val syncing = syncingState.value
        val error = errorMessageState.value
        val shortcut = shortcutOf(item)
        val shortcutText = if (isShortcutEnabled(item)) {
            shortcut.format()
        } else {
            Env.strOr(R.string.clipboard_shortcut_disabled, "Disabled")
        }

        val iconSym = "brand:cloud_clipboard"

        val statusSummary = when {
            syncing -> Env.strOr(R.string.clipboard_state_syncing, "Syncing…")
            error != null -> error
            id.isRegistered -> {
                val deviceName = id.displayName.ifBlank { id.deviceId }
                if (entries.size == 1) {
                    Env.strOr(R.string.clipboard_state_connected_one, "Connected ($deviceName) · 1 item", deviceName)
                } else {
                    Env.strOr(
                        R.string.clipboard_state_connected,
                        "Connected ($deviceName) · ${entries.size} items",
                        deviceName,
                        entries.size,
                    )
                }
            }
            else -> Env.strOr(R.string.clipboard_state_unregistered, "Device not registered")
        }

        val livePull = LiveClipboardSync.pullProgressState.value
        val pillText = when (livePull?.stage) {
            LiveClipProtocol.STAGE_DOWNLOADING -> "${livePull.percent}%"
            LiveClipProtocol.STAGE_DONE -> "100%"
            else -> null
        }

        return ItemState(
            icon = iconSym,
            filled = id.isRegistered || entries.isNotEmpty(),
            text = pillText,
            active = id.isRegistered || entries.isNotEmpty() || pillText != null,
            tone = if (error != null || livePull?.stage == LiveClipProtocol.STAGE_ERROR) Tone.WARN else Tone.NORMAL,
            desc = Env.strOr(R.string.clipboard_state_desc, "Cloud clipboard: $statusSummary", statusSummary),
            tooltip = Env.strOr(
                R.string.clipboard_state_tooltip,
                "Cloud clipboard · $statusSummary · Shortcut $shortcutText",
                statusSummary,
                shortcutText,
            ),
            textLimit = if (pillText != null) 4 else 0,
            widthKey = null,
        )
    }

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { item, host ->
        ensureInitialized()
        val id by identityState.collectAsState()
        val localClip by localClipState.collectAsState()
        val localClipFiles by localClipFilesState.collectAsState()
        val syncing by syncingState.collectAsState()
        val uploadProgress by uploadProgressState.collectAsState()
        val statusMsg by statusMessageState.collectAsState()
        val errorMsg by errorMessageState.collectAsState()

        val pasteOnClick = item.optBool("pasteOnClick", false)
        val shortcut = remember(item) { shortcutOf(item) }
        val shortcutEnabled = remember(item) { isShortcutEnabled(item) }

        var quickText by remember { mutableStateOf("") }
        var stagedFiles by remember { mutableStateOf<List<CloudClipboardFiles.ClipboardFileSource>>(emptyList()) }
        var userEditedInput by remember { mutableStateOf(false) }
        val inputFocus = remember { FocusRequester() }
        var inputFocused by remember { mutableStateOf(false) }

        fun stageFilesIntoInput(files: List<CloudClipboardFiles.ClipboardFileSource>) {
            stagedFiles = files
            quickText = formatFilesPreview(files)
        }

        LaunchedEffect(Unit) {
            runCatching { inputFocus.requestFocus() }
            if (id.isRegistered || id.sessionCookie.isNotBlank()) {
                refreshFromCloud(quiet = true)
            }
            for (waitMs in longArrayOf(0L, 80L, 200L, 420L)) {
                if (waitMs > 0L) delay(waitMs)
                val snap = readLocalClipboardSnapshot()
                if (snap.hasFiles && !userEditedInput && stagedFiles.isEmpty() && quickText.isEmpty()) {
                    stageFilesIntoInput(snap.files)
                    break
                }
            }
        }

        val hostView = LocalView.current
        DisposableEffect(hostView) {
            val focusListener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                if (hasFocus) {
                    val snap = readLocalClipboardSnapshot()
                    if (snap.hasFiles && !userEditedInput && stagedFiles.isEmpty() && quickText.isEmpty()) {
                        stageFilesIntoInput(snap.files)
                    }
                }
            }
            val dragListener = View.OnDragListener { _, event ->
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> true
                    DragEvent.ACTION_DROP -> {
                        val dropSnap = parseClipDataSnapshot(event.clipData, updateState = true)
                        if (dropSnap.hasFiles) {
                            stageFilesIntoInput(dropSnap.files)
                            true
                        } else if (dropSnap.hasText) {
                            stagedFiles = emptyList()
                            quickText = dropSnap.text.orEmpty()
                            true
                        } else {
                            false
                        }
                    }
                    else -> true
                }
            }
            runCatching { hostView.viewTreeObserver?.addOnWindowFocusChangeListener(focusListener) }
            runCatching { hostView.setOnDragListener(dragListener) }
            onDispose {
                runCatching { hostView.viewTreeObserver?.removeOnWindowFocusChangeListener(focusListener) }
                runCatching { hostView.setOnDragListener(null) }
            }
        }

        val baseClipboardManager = LocalClipboardManager.current
        val fileAwareClipboardManager = remember(baseClipboardManager) {
            object : androidx.compose.ui.platform.ClipboardManager {
                override fun setText(annotatedString: AnnotatedString) {
                    baseClipboardManager.setText(annotatedString)
                }

                override fun getText(): AnnotatedString? {
                    val snap = readLocalClipboardSnapshot()
                    if (snap.hasFiles) {
                        stageFilesIntoInput(snap.files)
                        return AnnotatedString(formatFilesPreview(snap.files))
                    }
                    if (snap.hasText) {
                        stagedFiles = emptyList()
                        return AnnotatedString(snap.text.orEmpty())
                    }
                    return baseClipboardManager.getText()
                }

                override fun hasText(): Boolean {
                    if (baseClipboardManager.hasText()) return true
                    if (localClipFilesState.value.isNotEmpty()) return true
                    val snap = readLocalClipboardSnapshot()
                    return !snap.isEmpty
                }
            }
        }

        fun pasteClipboardIntoInput(): Boolean {
            val snap = readLocalClipboardSnapshot()
            if (snap.hasFiles) {
                stageFilesIntoInput(snap.files)
                return true
            }
            if (snap.hasText) {
                stagedFiles = emptyList()
                quickText = snap.text.orEmpty()
                return true
            }
            return false
        }

        fun submitInput() {
            if (syncing) return
            if (stagedFiles.isNotEmpty()) {
                val toSend = stagedFiles
                stagedFiles = emptyList()
                quickText = ""
                pushCapturedFiles(toSend, fromShortcut = false)
                return
            }
            val target = quickText.trim()
            if (target.isNotEmpty()) {
                quickText = ""
                pushCapturedInput(target, emptyList(), fromShortcut = false)
                return
            }
            val snap = readLocalClipboardSnapshot()
            if (snap.hasFiles) {
                pushCapturedFiles(snap.files, fromShortcut = false)
            } else if (localClipFiles.isNotEmpty()) {
                pushCapturedFiles(localClipFiles, fromShortcut = false)
            }
        }

        val subtitle = when {
            uploadProgress != null -> stringResource(
                R.string.clipboard_menu_sub_uploading,
                uploadProgress!!.fileName,
                uploadProgress!!.percent,
            )
            syncing -> stringResource(R.string.clipboard_menu_sub_syncing)
            id.isRegistered -> {
                val name = id.displayName.ifBlank { id.deviceId }
                if (shortcutEnabled) {
                    stringResource(R.string.clipboard_menu_sub_connected_shortcut, name, shortcut.format())
                } else {
                    stringResource(R.string.clipboard_menu_sub_connected, name)
                }
            }
            else -> stringResource(R.string.clipboard_menu_sub_unregistered)
        }

        val hasFileAccess = hasAllFilesAccess()
        val liveEnabled by LiveClipboardSync.enabledState.collectAsState()
        val livePaused by LiveClipboardSync.pausedState.collectAsState()
        val livePeers by LiveClipboardSync.peerCountState.collectAsState()
        val livePending by LiveClipboardSync.pendingRemoteFileState.collectAsState()
        val livePull by LiveClipboardSync.pullProgressState.collectAsState()
        val liveReceived by LiveClipboardSync.lastReceivedFilesState.collectAsState()

        MenuScaffold(
            icon = "brand:cloud_clipboard",
            title = stringResource(R.string.item_cloud_clipboard_title),
            subtitle = subtitle,
            subtitleColor = if (errorMsg != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            trailing = {
                SmallIconButton(
                    sym = Sym.REFRESH,
                    label = stringResource(R.string.clipboard_refresh_cd),
                    enabled = !syncing,
                ) {
                    refreshFromCloud(quiet = false)
                }
            },
            banner = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (livePull != null && livePull!!.stage == LiveClipProtocol.STAGE_DONE) {
                        val p = livePull!!
                        val dirLabel = liveReceived?.displayDir ?: "Download/NetTransferClip"
                        InlineBanner(
                            title = if (p.fileName.isNotBlank()) p.fileName else stringResource(R.string.clipboard_live_pulling),
                            subtitle = stringResource(R.string.clipboard_live_saved_dir_hint, dirLabel),
                            tone = PopupTone.ACTIVE,
                            icon = Sym.CHECK_CIRCLE,
                            action = {
                                TextButton(onClick = {
                                    host.close()
                                    LiveClipboardSync.openDownloadFolder()
                                }) {
                                    Text(stringResource(R.string.clipboard_live_open_folder), maxLines = 1)
                                }
                            },
                        )
                    } else if (livePull != null) {
                        val p = livePull!!
                        InlineBanner(
                            title = if (p.fileName.isNotBlank()) p.fileName else stringResource(R.string.clipboard_live_pulling),
                            subtitle = if (p.stage == LiveClipProtocol.STAGE_ERROR) p.error else "${p.percent}% · ${p.speedBps / (1024 * 1024)} MB/s",
                            tone = if (p.stage == LiveClipProtocol.STAGE_ERROR) PopupTone.WARN else PopupTone.ACTIVE,
                            icon = Sym.DOWNLOADING,
                            action = {
                                TextButton(onClick = { LiveClipboardSync.cancelActivePull() }) {
                                    Text(stringResource(R.string.clipboard_live_cancel), maxLines = 1)
                                }
                            },
                        )
                    } else if (liveEnabled) {
                        InlineBanner(
                            title = if (livePaused) stringResource(R.string.clipboard_live_paused_title) else stringResource(R.string.clipboard_live_title),
                            subtitle = when {
                                livePaused -> stringResource(R.string.clipboard_live_paused_desc)
                                livePending != null -> stringResource(R.string.clipboard_live_pending_files, livePending!!.files.size)
                                else -> stringResource(R.string.clipboard_live_status_peers, livePeers)
                            },
                            tone = if (livePaused) PopupTone.WARN else PopupTone.ACTIVE,
                            icon = Sym.SYNC,
                            action = {
                                TextButton(onClick = { LiveClipboardSync.setPaused(!livePaused) }) {
                                    Text(
                                        stringResource(if (livePaused) R.string.clipboard_live_resume else R.string.clipboard_live_pause),
                                        maxLines = 1,
                                    )
                                }
                            },
                        )
                    }
                    if (livePull == null && liveReceived != null) {
                        val rec = liveReceived!!
                        val firstLabel = rec.files.firstOrNull()?.name.orEmpty()
                        InlineBanner(
                            title = if (rec.files.size == 1) firstLabel else stringResource(R.string.clipboard_live_notif_title_multi, rec.files.size),
                            subtitle = stringResource(R.string.clipboard_live_saved_dir_hint, rec.displayDir),
                            tone = PopupTone.ACTIVE,
                            icon = Sym.CHECK_CIRCLE,
                            action = {
                                Row {
                                    TextButton(onClick = {
                                        host.close()
                                        LiveClipboardSync.openDownloadFolder()
                                    }) {
                                        Text(stringResource(R.string.clipboard_live_open_folder), maxLines = 1)
                                    }
                                    TextButton(onClick = { LiveClipboardSync.dismissLastReceivedFiles() }) {
                                        Text(stringResource(R.string.clipboard_live_cancel), maxLines = 1)
                                    }
                                }
                            },
                        )
                    }
                    if (!hasFileAccess) {
                        InlineBanner(
                            title = stringResource(R.string.clipboard_menu_perm_label),
                            subtitle = stringResource(R.string.clipboard_menu_perm_sub),
                            tone = PopupTone.WARN,
                            icon = Sym.LOCK_OPEN,
                            action = {
                                FilledTonalButton(
                                    onClick = {
                                        host.close()
                                        requestFileAccessPermission()
                                    },
                                ) {
                                    Text(stringResource(R.string.clipboard_opt_file_access_enable), maxLines = 1)
                                }
                            },
                        )
                    }
                }
            },
            footer = {
                CompactFooterBar {
                    FooterAction(Sym.REFRESH, stringResource(R.string.clipboard_menu_refresh_from_server), enabled = !syncing) {
                        refreshFromCloud(quiet = false)
                    }
                    FooterAction(Sym.OPEN_IN_NEW, stringResource(R.string.clipboard_menu_open_web)) {
                        host.close()
                        val targetUrl = id.vpsUrl.ifBlank { CloudClipboardProtocol.DEFAULT_VPS_URL }
                        Env.launch(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
                    }
                    FooterAction(Sym.SETTINGS, stringResource(R.string.context_item_settings)) {
                        host.openItemSettings(item.id)
                    }
                }
            },
        ) {
            BentoSplitPane(
                leftWeight = 0.95f,
                rightWeight = 1.1f,
                left = {
                    BentoGroup(title = stringResource(R.string.clipboard_menu_section_quick_send)) {
                        val canSubmitInput = !syncing && (stagedFiles.isNotEmpty() || quickText.isNotBlank() || localClipFiles.isNotEmpty())
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CompositionLocalProvider(LocalClipboardManager provides fileAwareClipboardManager) {
                                OutlinedTextField(
                                    value = quickText,
                                    onValueChange = { next ->
                                        userEditedInput = true
                                        val expectedPreview = if (stagedFiles.isNotEmpty()) formatFilesPreview(stagedFiles) else ""
                                        if (stagedFiles.isNotEmpty() && next != expectedPreview) {
                                            // Check if the new text came from a context-menu Paste that appended or replaced the preview
                                            val snap = localClipFilesState.value
                                            val snapPreview = if (snap.isNotEmpty()) formatFilesPreview(snap) else ""
                                            if (snap.isNotEmpty() && snapPreview.isNotEmpty() && next.contains(snapPreview)) {
                                                stagedFiles = snap
                                                quickText = snapPreview
                                                return@OutlinedTextField
                                            }
                                            stagedFiles = emptyList()
                                        }
                                        quickText = next
                                    },
                                    label = {
                                        Text(
                                            if (stagedFiles.isNotEmpty()) {
                                                pluralStringResource(
                                                    R.plurals.clipboard_menu_files_staged_label,
                                                    stagedFiles.size,
                                                    stagedFiles.size,
                                                )
                                            } else {
                                                stringResource(R.string.clipboard_menu_input_label)
                                            },
                                        )
                                    },
                                    placeholder = {
                                        Text(
                                            if (id.isRegistered) {
                                                stringResource(R.string.clipboard_menu_input_hint)
                                            } else {
                                                stringResource(R.string.clipboard_menu_input_hint_unregistered)
                                            },
                                        )
                                    },
                                    trailingIcon = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (quickText.isNotEmpty() || stagedFiles.isNotEmpty()) {
                                                SmallIconButton(
                                                    sym = Sym.CLOSE,
                                                    label = stringResource(R.string.clipboard_menu_clear_input),
                                                ) {
                                                    userEditedInput = true
                                                    stagedFiles = emptyList()
                                                    quickText = ""
                                                }
                                            }
                                            SmallIconButton(
                                                sym = Sym.CONTENT_PASTE,
                                                label = stringResource(R.string.clipboard_menu_paste_input),
                                            ) {
                                                pasteClipboardIntoInput()
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(
                                        onSend = { submitInput() },
                                        onDone = { submitInput() },
                                        onGo = { submitInput() },
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .focusRequester(inputFocus)
                                        .onFocusChanged { inputFocused = it.isFocused }
                                        .onPreviewKeyEvent { e ->
                                            val isPasteKey = ((e.isCtrlPressed || e.isMetaPressed) && !e.isAltPressed && e.key == Key.V) ||
                                                (e.isShiftPressed && !e.isCtrlPressed && !e.isAltPressed && e.key == Key.Insert) ||
                                                e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_PASTE
                                            if (isPasteKey) {
                                                if (e.type == KeyEventType.KeyDown) {
                                                    val snap = readLocalClipboardSnapshot()
                                                    if (snap.hasFiles) {
                                                        stageFilesIntoInput(snap.files)
                                                        return@onPreviewKeyEvent true
                                                    }
                                                    if (stagedFiles.isNotEmpty()) {
                                                        stagedFiles = emptyList()
                                                        quickText = ""
                                                    }
                                                }
                                                return@onPreviewKeyEvent false
                                            }
                                            if (inputFocused && (e.key == Key.Enter || e.key == Key.NumPadEnter)) {
                                                if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 && canSubmitInput) {
                                                    submitInput()
                                                }
                                                true
                                            } else {
                                                false
                                            }
                                        },
                                )
                            }
                            FilledTonalButton(
                                onClick = { submitInput() },
                                enabled = canSubmitInput,
                            ) {
                                Text(stringResource(R.string.clipboard_menu_send), maxLines = 1)
                            }
                        }

                        uploadProgress?.let { progress ->
                            val detailText = if (progress.reading) {
                                stringResource(
                                    R.string.clipboard_upload_reading_detail,
                                    progress.fileIndex + 1,
                                    progress.fileCount,
                                    CloudClipboardFiles.formatBytes(progress.fileSize),
                                )
                            } else {
                                stringResource(
                                    R.string.clipboard_upload_progress_detail,
                                    progress.fileIndex + 1,
                                    progress.fileCount,
                                    CloudClipboardFiles.formatBytes(progress.fileSent),
                                    CloudClipboardFiles.formatBytes(progress.fileSize),
                                    progress.percent,
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = progress.fileName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = detailText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    TextButton(
                                        onClick = { cancelCurrentUpload() },
                                        enabled = !progress.canceling,
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (progress.canceling) R.string.clipboard_upload_canceling
                                                else R.string.clipboard_upload_cancel,
                                            ),
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Meter(progress.fraction)
                            }
                        }

                        val clipPreview = when {
                            localClipFiles.isNotEmpty() -> formatFilesPreview(localClipFiles)
                            localClip.isNotBlank() -> cloudClipPreview(localClip, 36)
                            else -> null
                        }
                        MenuEntry(
                            icon = Sym.SEND,
                            label = stringResource(
                                if (localClipFiles.isNotEmpty()) R.string.clipboard_menu_send_local_files
                                else R.string.clipboard_menu_send_local_clip,
                            ),
                            sub = clipPreview ?: stringResource(R.string.clipboard_menu_send_local_sub),
                            enabled = !syncing,
                        ) {
                            val latestSnap = readLocalClipboardSnapshot()
                            if (!latestSnap.isEmpty) {
                                pushCapturedClip(latestSnap, fromShortcut = false)
                            } else if (localClipFiles.isNotEmpty()) {
                                pushCapturedFiles(localClipFiles, fromShortcut = false)
                            } else {
                                pushCapturedText(localClip, fromShortcut = false)
                            }
                        }

                        if (errorMsg != null) {
                            MenuNote(errorMsg!!)
                        } else if (statusMsg != null) {
                            MenuNote(statusMsg!!)
                        }
                    }
                },
                right = {
                    ClipboardHistoryPane(
                        id = id,
                        shortcut = shortcut,
                        pasteOnClick = pasteOnClick,
                        host = host,
                    )
                },
            )
        }
    }

    @Composable
    private fun ClipboardHistoryPane(
        id: NetTransferIdentity,
        shortcut: CloudClipboardShortcut,
        pasteOnClick: Boolean,
        host: MenuHost,
    ) {
        val entries by entriesState.collectAsState()
        BentoGroup(
            title = stringResource(R.string.clipboard_menu_section_cloud_items, entries.size),
            trailing = if (entries.isNotEmpty()) {
                {
                    val latest = entries.first()
                    FooterAction(
                        icon = Sym.ARROW_DOWNWARD,
                        label = stringResource(
                            if (pasteOnClick) R.string.clipboard_menu_receive_paste_latest
                            else R.string.clipboard_menu_receive_latest,
                        ),
                    ) {
                        receiveEntry(latest, pasteOnClick, host)
                    }
                }
            } else null,
        ) {
            ScrollListPane(
                isEmpty = entries.isEmpty(),
                emptyText = if (id.isRegistered) {
                    stringResource(R.string.clipboard_menu_empty_registered, shortcut.format())
                } else {
                    stringResource(R.string.clipboard_menu_empty_unregistered)
                },
            ) {
                itemsIndexed(items = entries, key = { idx, it -> "${it.id}:$idx" }) { _, entry ->
                    val metaParts = mutableListOf<String>()
                    if (entry.deviceName.isNotBlank()) metaParts += entry.deviceName
                    if (entry.createdAt.isNotBlank()) {
                        metaParts += entry.createdAt.replace('T', ' ').take(19)
                    }
                    val subLine = metaParts.joinToString(" · ").takeIf { it.isNotEmpty() }
                    MenuEntry(
                        icon = if (entry.isFile) Sym.LINK else Sym.CONTENT_COPY,
                        label = entry.preview(42),
                        sub = subLine,
                        trailing = {
                            SmallIconButton(Sym.DELETE, stringResource(R.string.clipboard_menu_delete_entry)) {
                                deleteCloudEntry(entry)
                            }
                        },
                    ) {
                        receiveEntry(entry, pasteOnClick, host)
                    }
                }
            }
        }
    }

    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { item, set ->
        rememberTick()
        ensureInitialized()
        val id by identityState.collectAsState()
        val syncing by syncingState.collectAsState()
        val statusMsg by statusMessageState.collectAsState()
        val errorMsg by errorMessageState.collectAsState()
        val hasFileAccess = hasAllFilesAccess()

        val shortcutEnabled = isShortcutEnabled(item)
        val currentShortcut = shortcutOf(item)
        var recordingShortcut by remember { mutableStateOf(false) }
        val captureFocus = remember { FocusRequester() }

        LaunchedEffect(recordingShortcut) {
            if (recordingShortcut) {
                runCatching { captureFocus.requestFocus() }
            }
        }

        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(stringResource(R.string.clipboard_opt_file_access_heading), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (hasFileAccess) MaterialTheme.colorScheme.surfaceContainerLow
                        else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (hasFileAccess) R.string.clipboard_opt_file_access_granted
                            else R.string.clipboard_opt_file_access_missing
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (hasFileAccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = stringResource(
                            if (hasFileAccess) R.string.clipboard_opt_file_access_granted_help
                            else R.string.clipboard_opt_file_access_missing_help
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (hasFileAccess) {
                    OutlinedButton(onClick = { requestFileAccessPermission() }) {
                        Text(stringResource(R.string.clipboard_opt_file_access_manage))
                    }
                } else {
                    FilledTonalButton(onClick = { requestFileAccessPermission() }) {
                        Text(stringResource(R.string.clipboard_opt_file_access_enable))
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(stringResource(R.string.clipboard_opt_shortcut_heading), style = MaterialTheme.typography.labelLarge)
            SwitchRow(
                label = stringResource(R.string.clipboard_opt_shortcut_enable),
                checked = shortcutEnabled,
                help = stringResource(R.string.clipboard_opt_shortcut_help),
            ) { enabled ->
                set(item.with("shortcutEnabled", if (enabled) null else "false"))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(
                        width = if (recordingShortcut) 2.dp else 1.dp,
                        color = if (recordingShortcut) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .focusRequester(captureFocus)
                    .onFocusChanged { if (!it.isFocused) recordingShortcut = false }
                    .focusable()
                    .onPreviewKeyEvent { keyEvent ->
                        if (!recordingShortcut) return@onPreviewKeyEvent false
                        val native = keyEvent.nativeKeyEvent
                        if (native.action == KeyEvent.ACTION_DOWN) {
                            if (native.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                                recordingShortcut = false
                                return@onPreviewKeyEvent true
                            }
                            val captured = CloudClipboardShortcut.fromKeyEvent(native)
                            if (captured != null) {
                                set(item.with("shortcut", captured.serialize()))
                                recordingShortcut = false
                                return@onPreviewKeyEvent true
                            }
                        }
                        false
                    }
                    .clickable { recordingShortcut = !recordingShortcut }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (recordingShortcut) {
                            stringResource(R.string.clipboard_opt_shortcut_recording)
                        } else {
                            stringResource(R.string.clipboard_opt_shortcut_current, currentShortcut.format())
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (recordingShortcut) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.clipboard_opt_shortcut_record_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { recordingShortcut = !recordingShortcut }) {
                    Text(
                        stringResource(
                            if (recordingShortcut) R.string.clipboard_opt_shortcut_cancel_record
                            else R.string.clipboard_opt_shortcut_record
                        )
                    )
                }
            }

            val presetLabels = CloudClipboardShortcut.PRESETS.map { it.format() }
            val selectedPresetIndex = CloudClipboardShortcut.PRESETS.indexOfFirst { it == currentShortcut }.takeIf { it >= 0 }
            ChipRow(
                labels = presetLabels,
                selected = selectedPresetIndex,
            ) { idx ->
                val chosen = CloudClipboardShortcut.PRESETS[idx]
                set(item.with("shortcut", chosen.serialize().takeIf { it != CloudClipboardShortcut.DEFAULT.serialize() }))
            }
        }

        SwitchRow(
            label = stringResource(R.string.clipboard_opt_paste_on_click),
            checked = item.optBool("pasteOnClick", false),
            help = stringResource(R.string.clipboard_opt_paste_on_click_help),
        ) { paste ->
            set(item.with("pasteOnClick", if (paste) "true" else null))
        }

        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(stringResource(R.string.clipboard_opt_connection_heading), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            InfoRow(
                label = stringResource(R.string.clipboard_opt_connection_status),
                value = if (id.isRegistered) {
                    stringResource(R.string.clipboard_opt_registered_value, id.displayName, id.deviceId.take(10))
                } else {
                    stringResource(R.string.clipboard_state_unregistered)
                },
                valueColor = if (id.isRegistered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val receiveEnabled by RemoteKeyboardReceiver.receiveEnabledState.collectAsState()
            val receiveStatus by RemoteKeyboardReceiver.statusState.collectAsState()
            SwitchRow(
                label = stringResource(R.string.clipboard_opt_receive_enable),
                checked = receiveEnabled,
                help = stringResource(R.string.clipboard_opt_receive_help),
            ) { enabled ->
                RemoteKeyboardReceiver.setReceiveEnabled(enabled)
            }
            InfoRow(
                label = stringResource(R.string.clipboard_opt_receive_status),
                value = RemoteKeyboardReceiver.statusLabel(receiveStatus),
                valueColor = when (receiveStatus) {
                    ReceiveStatus.RECEIVING -> MaterialTheme.colorScheme.primary
                    ReceiveStatus.ERROR -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )

            var vpsUrlInput by remember(id.vpsUrl) { mutableStateOf(id.vpsUrl.ifBlank { CloudClipboardProtocol.DEFAULT_VPS_URL }) }
            var displayNameInput by remember(id.displayName) { mutableStateOf(id.displayName) }
            var sessionCookieInput by remember(id.sessionCookie) { mutableStateOf(id.sessionCookie) }
            var enrollCodeInput by remember { mutableStateOf("") }

            TextRow(
                label = stringResource(R.string.clipboard_opt_vps_url),
                value = vpsUrlInput,
                placeholder = CloudClipboardProtocol.DEFAULT_VPS_URL,
                help = stringResource(R.string.clipboard_opt_vps_url_help),
            ) { next ->
                vpsUrlInput = next
                val updated = id.copy(vpsUrl = next.trim().trimEnd('/'))
                identityState.value = updated
                CloudClipboardStore.saveIdentity(updated)
            }

            TextRow(
                label = stringResource(R.string.clipboard_opt_device_name),
                value = displayNameInput,
                placeholder = "Googlebook",
                help = stringResource(R.string.clipboard_opt_device_name_help),
            ) { next ->
                displayNameInput = next
                val updated = id.copy(displayName = next.trim())
                identityState.value = updated
                CloudClipboardStore.saveIdentity(updated)
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = enrollCodeInput,
                    onValueChange = { enrollCodeInput = it },
                    label = { Text(stringResource(R.string.clipboard_opt_enroll_code)) },
                    placeholder = { Text(stringResource(R.string.clipboard_opt_enroll_code_hint)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    enabled = !syncing && enrollCodeInput.isNotBlank(),
                    onClick = {
                        enrollDevice(
                            vpsUrl = vpsUrlInput,
                            displayName = displayNameInput,
                            registrationCode = enrollCodeInput,
                            sessionCookie = sessionCookieInput,
                        ) { res ->
                            if (res.isSuccess) enrollCodeInput = ""
                        }
                    },
                ) {
                    Text(
                        stringResource(
                            if (id.isRegistered) R.string.clipboard_opt_re_enroll else R.string.clipboard_opt_enroll
                        )
                    )
                }
            }

            TextRow(
                label = stringResource(R.string.clipboard_opt_session_cookie),
                value = sessionCookieInput,
                placeholder = "nettransfer_session=...",
                help = stringResource(R.string.clipboard_opt_session_cookie_help),
            ) { next ->
                sessionCookieInput = next
                val updated = id.copy(sessionCookie = next.trim())
                identityState.value = updated
                CloudClipboardStore.saveIdentity(updated)
            }

            if (errorMsg != null) {
                Text(
                    text = errorMsg!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            } else if (statusMsg != null) {
                Text(
                    text = statusMsg!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    enabled = !syncing,
                    onClick = { refreshFromCloud(quiet = false) },
                ) {
                    Text(stringResource(R.string.clipboard_opt_sync_now))
                }
                OutlinedButton(
                    onClick = {
                        val raw = readLocalClipboard() ?: localClipState.value
                        if (raw.isBlank()) {
                            errorMessageState.value = Env.strOr(
                                R.string.clipboard_err_copy_agent_json_first,
                                "Copy agent.json contents to the local clipboard first",
                            )
                        } else {
                            runCatching {
                                val imported = CloudClipboardStore.importIdentityJson(raw)
                                identityState.value = imported
                                RemoteKeyboardReceiver.onIdentityUpdated()
                                LiveClipboardSync.onIdentityUpdated()
                                statusMessageState.value = Env.strOr(
                                    R.string.clipboard_status_imported_identity,
                                    "Imported device credentials: ${imported.displayName} (${imported.deviceId})",
                                    imported.displayName,
                                    imported.deviceId,
                                )
                                errorMessageState.value = null
                                Ticker.refresh(type)
                            }.onFailure { e ->
                                val detail = e.message.orEmpty()
                                errorMessageState.value = Env.strOr(
                                    R.string.clipboard_err_import_agent_json_failed,
                                    "Failed to import agent.json: $detail",
                                    detail,
                                )
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.clipboard_opt_import_agent_json))
                }
                if (id.isRegistered) {
                    TextButton(
                        onClick = {
                            val cleared = NetTransferIdentity(
                                vpsUrl = id.vpsUrl,
                                displayName = id.displayName,
                            )
                            identityState.value = cleared
                            CloudClipboardStore.saveIdentity(cleared, clearExternalOnUnregister = true)
                            RemoteKeyboardReceiver.onIdentityUpdated()
                            LiveClipboardSync.onIdentityUpdated()
                            statusMessageState.value = Env.strOr(
                                R.string.clipboard_status_cleared_identity,
                                "Cleared local device credentials",
                            )
                            Ticker.refresh(type)
                        },
                    ) {
                        Text(stringResource(R.string.clipboard_opt_clear_identity), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    override fun debug(args: List<String>): String? {
        ensureInitialized()
        return when (args.firstOrNull()) {
            null -> "registered=${identityState.value.isRegistered} items=${entriesState.value.size} syncing=${syncingState.value}"
            "stage" -> {
                val sample = listOf(
                    CloudClipboardEntry(
                        id = "clip-1",
                        kind = "text",
                        text = "ssh root@vps.why.band",
                        deviceName = "Workstation",
                        createdAt = "2026-11-09T10:30:00Z",
                    ),
                    CloudClipboardEntry(
                        id = "clip-2",
                        kind = "text",
                        text = "https://vps.why.band",
                        deviceName = "Googlebook",
                        createdAt = "2026-11-09T10:25:00Z",
                    ),
                )
                entriesState.value = sample
                Ticker.refresh(type)
                "staged 2 cloud clips"
            }
            "clear" -> {
                entriesState.value = emptyList()
                CloudClipboardStore.saveHistory(emptyList())
                Ticker.refresh(type)
                "cleared cloud clips"
            }
            "sync" -> {
                refreshFromCloud(quiet = false)
                "syncing cloud clipboard"
            }
            else -> null
        }
    }
}
