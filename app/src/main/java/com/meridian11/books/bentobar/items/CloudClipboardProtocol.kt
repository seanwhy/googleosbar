package com.meridian11.books.bentobar.items

import android.os.Build
import android.view.KeyEvent
import com.meridian11.books.bentobar.R
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal fun cloudClipPreview(snippet: String, maxChars: Int): String {
    val line = TextRules.oneLine(snippet, maxChars + 1)
    return if (TextRules.fits(line, maxChars)) line else TextRules.first(line, maxChars - 1).trimEnd() + "…"
}

@Serializable
data class NetTransferIdentity(
    val vpsUrl: String = CloudClipboardProtocol.DEFAULT_VPS_URL,
    val displayName: String = "",
    val deviceId: String = "",
    val publicKey: String = "",
    val privateKey: String = "",
    val revoked: Boolean = false,
    val sessionCookie: String = "",
) {
    val isRegistered: Boolean
        get() = !revoked &&
            vpsUrl.isNotBlank() &&
            deviceId.isNotBlank() &&
            privateKey.isNotBlank()
}

@Serializable
data class CloudClipboardEntry(
    val id: String = "",
    val kind: String = "text",
    val text: String = "",
    val fileName: String = "",
    val size: Long = 0L,
    val url: String = "",
    val fileId: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val createdAt: String = "",
) {
    val isFile: Boolean
        get() = kind.equals("file", ignoreCase = true) ||
            fileName.isNotBlank() ||
            fileId.isNotBlank() ||
            url.isNotBlank()

    fun preview(maxChars: Int = 44): String {
        val raw = if (isFile) {
            val name = fileName.ifBlank {
                url.substringAfterLast('/').ifBlank { Env.strOr(R.string.clipboard_file_fallback, "File") }
            }
            if (size > 0L) {
                val formattedSize = CloudClipboardFiles.formatBytes(size)
                Env.strOr(
                    R.string.clipboard_file_preview_single_size,
                    "[File] $name ($formattedSize)",
                    name,
                    formattedSize,
                )
            } else {
                Env.strOr(R.string.clipboard_file_preview_single, "[File] $name", name)
            }
        } else {
            text
        }
        return cloudClipPreview(raw, maxChars).ifEmpty { raw.trim().take(maxChars) }
    }
}

@Serializable
data class TailnetSummaryNode(
    val id: String = "",
    val name: String = "",
    val displayName: String = "",
    val ip: String = "",
    val magicDns: String = "",
    val os: String = "",
    val online: Boolean = false,
    val rttMs: Double? = null,
    val mode: String = "",
    val relay: String = "",
    val cpu: Double? = null,
    val ram: Double? = null,
    val serviceAlert: Boolean = false,
    val sshUrl: String = "",
)

@Serializable
data class TailnetSummaryResponse(
    val generatedAt: String = "",
    val tailnetName: String = "",
    val dashboardUrl: String = "",
    val totalNodes: Int = 0,
    val onlineNodes: Int = 0,
    val directRatio: Double = 0.0,
    val primaryDerp: String = "",
    val primaryDerpMs: Double? = null,
    val alertCount: Int = 0,
    val topAlert: String = "",
    val nodes: List<TailnetSummaryNode> = emptyList(),
)

@Serializable
internal data class CloudClipboardListResponse(
    val items: List<CloudClipboardEntry> = emptyList(),
)

@Serializable
internal data class CloudClipboardPushBody(
    val apiVersion: Int = CloudClipboardProtocol.AGENT_API_VERSION,
    val text: String,
    val hostname: String? = null,
)

@Serializable
internal data class CloudClipboardEnrollBody(
    val apiVersion: Int = CloudClipboardProtocol.AGENT_API_VERSION,
    val code: String,
    val publicKey: String,
    val hostname: String,
    val platform: String = "android",
    val os: String = "Android",
    val osVersion: String = "",
    val arch: String = "arm64",
    val agentVersion: String = CloudClipboardProtocol.AGENT_VERSION,
)

@Serializable
data class CloudClipboardEnrollReply(
    val deviceId: String = "",
    val createdAt: String = "",
)

@Serializable
internal data class CloudClipboardErrorReply(
    val error: String? = null,
    val message: String? = null,
)

@Serializable
data class AgentHeartbeatNetInfo(
    val name: String,
    val addresses: List<String> = emptyList(),
)

@Serializable
data class AgentHeartbeatInventory(
    val networks: List<AgentHeartbeatNetInfo> = emptyList(),
)

@Serializable
data class AgentHeartbeatBody(
    val apiVersion: Int = CloudClipboardProtocol.AGENT_API_VERSION,
    val liveClipEnabled: Boolean? = null,
    val inventory: AgentHeartbeatInventory? = null,
)

@Serializable
data class AgentHeartbeatReply(
    val serverTime: String = "",
)

@Serializable
data class RemoteKeyboardPollResponse(
    val events: List<RemoteKeyboardEvent>? = null,
    val lastSeq: Long = 0L,
    val sourceDeviceId: String? = null,
    val sourceDeviceName: String? = null,
)

@Serializable
internal data class RemoteKeyboardReceivePrefs(
    val enabled: Boolean = true,
)

class AgentHttpException(
    val statusCode: Int,
    message: String,
) : IllegalStateException(message)

internal class FileSizeChangedException(message: String) : IOException(message)

internal class FileReadFailedException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

internal class FileUnreadableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Pure RFC 8032 Ed25519 implementation so 64-byte NetTransfer keys (`seed32 || pub32`)
 * work identically on Android and JVM unit tests with zero external dependencies.
 */
object Ed25519 {
    private val P: BigInteger = BigInteger.TWO.pow(255).subtract(BigInteger.valueOf(19))
    private val L: BigInteger = BigInteger.TWO.pow(252).add(BigInteger("27742317777372353535851937790883648493"))
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P))
        .mod(P)
    private val TWO_D: BigInteger = D.shiftLeft(1).mod(P)

    private val BX = BigInteger("15112221349535400772501151409588531511454012693041857206046113283949847762202")
    private val BY = BigInteger("46316835694926478169428394003475163141307993866256225615783033603165251855960")

    private data class ExtPoint(
        val x: BigInteger,
        val y: BigInteger,
        val z: BigInteger,
        val t: BigInteger,
    )

    private val ZERO_POINT = ExtPoint(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
    private val BASE_POINT = ExtPoint(BX, BY, BigInteger.ONE, BX.multiply(BY).mod(P))

    private fun sha512(vararg chunks: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-512")
        for (chunk in chunks) md.update(chunk)
        return md.digest()
    }

    private fun fromLittleEndian(bytes: ByteArray): BigInteger {
        val rev = ByteArray(bytes.size + 1)
        for (i in bytes.indices) {
            rev[bytes.size - i] = bytes[i]
        }
        return BigInteger(rev)
    }

    private fun toLittleEndian32(n: BigInteger): ByteArray {
        val out = ByteArray(32)
        var cur = n
        for (i in 0 until 32) {
            out[i] = (cur.toInt() and 0xFF).toByte()
            cur = cur.shiftRight(8)
        }
        return out
    }

    private fun pointAdd(p1: ExtPoint, p2: ExtPoint): ExtPoint {
        val a = p1.y.subtract(p1.x).mod(P).multiply(p2.y.subtract(p2.x).mod(P)).mod(P)
        val b = p1.y.add(p1.x).mod(P).multiply(p2.y.add(p2.x).mod(P)).mod(P)
        val c = p1.t.multiply(TWO_D).mod(P).multiply(p2.t).mod(P)
        val d = p1.z.shiftLeft(1).mod(P).multiply(p2.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return ExtPoint(
            x = e.multiply(f).mod(P),
            y = g.multiply(h).mod(P),
            z = f.multiply(g).mod(P),
            t = e.multiply(h).mod(P),
        )
    }

    private fun scalarMult(point: ExtPoint, scalar: BigInteger): ExtPoint {
        var res = ZERO_POINT
        var addend = point
        var k = scalar
        while (k.signum() > 0) {
            if (k.testBit(0)) {
                res = pointAdd(res, addend)
            }
            addend = pointAdd(addend, addend)
            k = k.shiftRight(1)
        }
        return res
    }

    private fun encodePoint(point: ExtPoint): ByteArray {
        val zInv = point.z.modInverse(P)
        val x = point.x.multiply(zInv).mod(P)
        val y = point.y.multiply(zInv).mod(P)
        val out = toLittleEndian32(y)
        if (x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        }
        return out
    }

    fun publicKeyFromSeed(seed32: ByteArray): ByteArray {
        require(seed32.size == 32) { "Ed25519 seed must be 32 bytes." }
        val h = sha512(seed32)
        val sBytes = h.copyOfRange(0, 32)
        sBytes[0] = (sBytes[0].toInt() and 248).toByte()
        sBytes[31] = ((sBytes[31].toInt() and 127) or 64).toByte()
        val a = fromLittleEndian(sBytes)
        return encodePoint(scalarMult(BASE_POINT, a))
    }

    /** Generates `(publicKey32, privateKey64)` where `privateKey64 = seed32 || publicKey32`. */
    fun generateKeyPair(random: SecureRandom = SecureRandom()): Pair<ByteArray, ByteArray> {
        val seed = ByteArray(32)
        random.nextBytes(seed)
        val pub = publicKeyFromSeed(seed)
        val priv = ByteArray(64)
        System.arraycopy(seed, 0, priv, 0, 32)
        System.arraycopy(pub, 0, priv, 32, 32)
        return pub to priv
    }

    fun sign(privateKeyOrSeed: ByteArray, message: ByteArray): ByteArray {
        require(privateKeyOrSeed.size == 32 || privateKeyOrSeed.size == 64) {
            "Ed25519 private key must be 32 or 64 bytes."
        }
        val seed = privateKeyOrSeed.copyOfRange(0, 32)
        val pub = if (privateKeyOrSeed.size == 64) {
            privateKeyOrSeed.copyOfRange(32, 64)
        } else {
            publicKeyFromSeed(seed)
        }
        val h = sha512(seed)
        val sBytes = h.copyOfRange(0, 32)
        sBytes[0] = (sBytes[0].toInt() and 248).toByte()
        sBytes[31] = ((sBytes[31].toInt() and 127) or 64).toByte()
        val a = fromLittleEndian(sBytes)
        val prefix = h.copyOfRange(32, 64)

        val r = fromLittleEndian(sha512(prefix, message)).mod(L)
        val rEncoded = encodePoint(scalarMult(BASE_POINT, r))
        val k = fromLittleEndian(sha512(rEncoded, pub, message)).mod(L)
        val s = r.add(k.multiply(a)).mod(L)
        val sEncoded = toLittleEndian32(s)

        val sig = ByteArray(64)
        System.arraycopy(rEncoded, 0, sig, 0, 32)
        System.arraycopy(sEncoded, 0, sig, 32, 32)
        return sig
    }
}

/**
 * Splits the very first write on a TCP socket into 1 byte + 80 ms pause + remaining bytes,
 * matching `PanelHandshakeStream` so TLS ClientHello SNI is split across two TCP segments.
 */
class PanelHandshakeOutputStream(
    out: OutputStream,
    private val splitDelayMs: Long = 80L,
) : FilterOutputStream(out) {
    private var firstWrite = true

    override fun write(b: Int) {
        firstWrite = false
        out.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (firstWrite && len > 1) {
            firstWrite = false
            out.write(b, off, 1)
            out.flush()
            if (splitDelayMs > 0L) {
                try {
                    Thread.sleep(splitDelayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            out.write(b, off + 1, len - 1)
            return
        }
        firstWrite = false
        out.write(b, off, len)
    }
}

class PanelHandshakeSocket(
    private val delegate: Socket,
    private val splitDelayMs: Long = 80L,
) : Socket() {
    private var wrappedOut: OutputStream? = null

    override fun getInputStream(): InputStream = delegate.getInputStream()

    override fun getOutputStream(): OutputStream {
        var current = wrappedOut
        if (current == null) {
            current = PanelHandshakeOutputStream(delegate.getOutputStream(), splitDelayMs)
            wrappedOut = current
        }
        return current
    }

    override fun close() = delegate.close()
    override fun isClosed(): Boolean = delegate.isClosed
    override fun isConnected(): Boolean = delegate.isConnected
    override fun getInetAddress() = delegate.inetAddress
    override fun getLocalAddress() = delegate.localAddress
    override fun getPort(): Int = delegate.port
    override fun getLocalPort(): Int = delegate.localPort
    override fun getRemoteSocketAddress() = delegate.remoteSocketAddress
    override fun getLocalSocketAddress() = delegate.localSocketAddress
    override fun setSoTimeout(timeout: Int) { delegate.soTimeout = timeout }
    override fun getSoTimeout(): Int = delegate.soTimeout
    override fun setTcpNoDelay(on: Boolean) { delegate.tcpNoDelay = on }
    override fun getTcpNoDelay(): Boolean = delegate.tcpNoDelay
}

object CloudClipboardProtocol {
    const val AGENT_API_VERSION = 1
    const val AGENT_VERSION = "0.1.1"
    const val DEFAULT_VPS_URL = "https://vps.why.band"
    const val MAX_TEXT_BYTES = 256 * 1024
    const val MAX_FILE_BYTES = 100L * 1024L * 1024L
    const val MAX_FILE_NAME_RUNES = 120
    const val SIGNATURE_VERSION = "v1"
    private const val STREAM_BUFFER_SIZE = 81_920

    internal val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val random = SecureRandom()

    fun validateVpsUrl(vpsUrl: String?): String {
        val trimmed = vpsUrl?.trim().orEmpty()
        require(trimmed.isNotEmpty()) {
            Env.strOr(R.string.clipboard_err_url_empty, "Please enter a panel URL.")
        }
        val uri = try {
            URI(trimmed)
        } catch (e: Exception) {
            throw IllegalArgumentException(
                Env.strOr(R.string.clipboard_err_url_scheme, "Panel URL must be a full http:// or https:// URL."),
                e,
            )
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        require(scheme == "http" || scheme == "https") {
            Env.strOr(R.string.clipboard_err_url_scheme, "Panel URL must be a full http:// or https:// URL.")
        }
        require(!uri.host.isNullOrBlank()) {
            Env.strOr(R.string.clipboard_err_url_host, "Panel URL is missing a valid host name.")
        }
        return trimmed.trimEnd('/')
    }

    fun normalizeDisplayName(displayName: String?): String {
        val trimmed = displayName?.trim().orEmpty()
        if (trimmed.isNotEmpty()) return trimmed
        val model = runCatching { Build.MODEL?.trim().orEmpty() }.getOrDefault("")
        return model.ifEmpty { "Googlebook" }
    }

    fun createBody(text: String, hostname: String? = null): ByteArray {
        val cleanText = text.trim()
        require(cleanText.isNotEmpty()) {
            Env.strOr(R.string.clipboard_err_text_empty, "Clipboard text is empty.")
        }
        val bytes = cleanText.toByteArray(StandardCharsets.UTF_8)
        val maxKib = MAX_TEXT_BYTES / 1024
        require(bytes.size <= MAX_TEXT_BYTES) {
            Env.strOr(R.string.clipboard_err_text_too_large, "Clipboard text exceeds $maxKib KiB.", maxKib)
        }
        val cleanHost = hostname?.trim()?.takeIf { it.isNotEmpty() }
        val payload = CloudClipboardPushBody(
            apiVersion = AGENT_API_VERSION,
            text = cleanText,
            hostname = cleanHost,
        )
        return json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)
    }

    fun createNonce(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun sha256Base64(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return Base64.getEncoder().encodeToString(digest)
    }

    fun hashStream(
        streamProvider: () -> InputStream,
        size: Long,
        isCancelled: () -> Boolean = { false },
    ): String {
        require(size > 0L) {
            Env.strOr(R.string.clipboard_err_file_empty, "File is empty.")
        }
        require(size <= MAX_FILE_BYTES) {
            Env.strOr(R.string.clipboard_err_file_too_large, "File exceeds 100 MB.")
        }
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        var total = 0L
        streamProvider().use { input ->
            while (true) {
                if (isCancelled()) {
                    throw InterruptedIOException(Env.strOr(R.string.clipboard_err_canceled, "Canceled."))
                }
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > size) {
                    throw FileSizeChangedException(
                        Env.strOr(R.string.clipboard_err_file_size_changed, "File size changed while reading.")
                    )
                }
                md.update(buffer, 0, read)
            }
        }
        if (total != size) {
            throw FileSizeChangedException(
                Env.strOr(R.string.clipboard_err_file_size_changed, "File size changed while reading.")
            )
        }
        return Base64.getEncoder().encodeToString(md.digest())
    }

    fun hashFile(
        file: File,
        size: Long = file.length(),
        isCancelled: () -> Boolean = { false },
    ): String = hashStream(
        streamProvider = { file.inputStream() },
        size = size,
        isCancelled = isCancelled,
    )

    fun fileSignatureScope(fileName: String, size: Long): String =
        "file:$fileName:$size"

    fun signDigest(
        identity: NetTransferIdentity,
        method: String,
        digestBase64: String,
        unixSeconds: Long,
        nonce: String,
        scope: String? = null,
    ): String {
        require(!identity.revoked) {
            Env.strOr(R.string.clipboard_err_device_revoked_identity, "This NetTransfer device identity was revoked.")
        }
        require(identity.deviceId.isNotBlank() && identity.privateKey.isNotBlank()) {
            "NetTransfer identity is missing deviceId or privateKey."
        }
        require(digestBase64.isNotBlank()) { "Body digest is required." }
        require(nonce.isNotBlank()) { "Nonce is required." }

        val keyBytes = try {
            Base64.getDecoder().decode(identity.privateKey.trim())
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("NetTransfer privateKey is not valid base64.", e)
        }
        require(keyBytes.size == 32 || keyBytes.size == 64) {
            "NetTransfer privateKey must be a 32-byte seed or 64-byte Ed25519 private key."
        }

        val upperMethod = method.trim().uppercase(Locale.ROOT)
        val cleanDigest = digestBase64.trim()
        val message = if (scope.isNullOrBlank()) {
            "$SIGNATURE_VERSION:${identity.deviceId.trim()}:$unixSeconds:$nonce:$upperMethod:$cleanDigest"
        } else {
            "$SIGNATURE_VERSION:${identity.deviceId.trim()}:$unixSeconds:$nonce:$upperMethod:$cleanDigest:${scope.trim()}"
        }
        val sigBytes = Ed25519.sign(keyBytes, message.toByteArray(StandardCharsets.UTF_8))
        return Base64.getEncoder().encodeToString(sigBytes)
    }

    fun signMessage(
        identity: NetTransferIdentity,
        method: String,
        bodyBytes: ByteArray,
        unixSeconds: Long,
        nonce: String,
        scope: String? = null,
    ): Pair<String, String> {
        val digest = sha256Base64(bodyBytes)
        val signature = signDigest(identity, method, digest, unixSeconds, nonce, scope)
        return digest to signature
    }

    fun buildAgentHeaders(
        identity: NetTransferIdentity,
        method: String,
        bodyBytes: ByteArray,
        unixSeconds: Long = System.currentTimeMillis() / 1000L,
        nonce: String = createNonce(),
        scope: String? = null,
    ): Map<String, String> {
        val (digest, signature) = signMessage(identity, method, bodyBytes, unixSeconds, nonce, scope)
        return buildSignedHeaders(identity, digest, signature, unixSeconds, nonce)
    }

    fun buildFileHeaders(
        identity: NetTransferIdentity,
        fileName: String,
        size: Long,
        digestBase64: String,
        unixSeconds: Long = System.currentTimeMillis() / 1000L,
        nonce: String = createNonce(),
    ): Map<String, String> {
        val cleanName = normalizeFileNameOrNull(fileName)
            ?: throw IllegalArgumentException("File name is invalid.")
        require(size in 1..MAX_FILE_BYTES) {
            "File size must be between 1 and $MAX_FILE_BYTES bytes."
        }
        val scope = fileSignatureScope(cleanName, size)
        val signature = signDigest(identity, "POST", digestBase64, unixSeconds, nonce, scope)
        val headers = LinkedHashMap<String, String>()
        headers["Content-Type"] = "application/octet-stream"
        headers.putAll(buildSignedHeaders(identity, digestBase64.trim(), signature, unixSeconds, nonce))
        headers["X-NetTransfer-File-Name"] = Base64.getEncoder().encodeToString(cleanName.toByteArray(StandardCharsets.UTF_8))
        headers["X-NetTransfer-File-Size"] = size.toString()
        return headers
    }

    private fun buildSignedHeaders(
        identity: NetTransferIdentity,
        digest: String,
        signature: String,
        unixSeconds: Long,
        nonce: String,
    ): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["X-NetTransfer-Device"] = identity.deviceId.trim()
        headers["X-NetTransfer-Agent-API"] = AGENT_API_VERSION.toString()
        headers["X-NetTransfer-Timestamp"] = unixSeconds.toString()
        headers["X-NetTransfer-Nonce"] = nonce
        headers["X-NetTransfer-Body-Digest"] = digest
        headers["X-NetTransfer-Signature"] = signature
        headers["User-Agent"] = "NetTransfer-Agent/$AGENT_API_VERSION"
        val cookie = normalizeSessionCookie(identity.sessionCookie)
        if (cookie.isNotEmpty()) {
            headers["Cookie"] = cookie
        }
        return headers
    }

    fun normalizeSessionCookie(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.contains('=')) trimmed else "nettransfer_session=$trimmed"
    }

    /**
     * Exact port of `robbon` `CloudClipboardProtocol.NormalizeFileName` / `VPSPanel` `NormalizeClipboardFileName`.
     * Returns `null` when the filename is blank, contains unpaired UTF-16 surrogates, or reduces to empty / `.` / `..`.
     */
    fun normalizeFileNameOrNull(name: String?): String? {
        if (name.isNullOrBlank()) return null
        var raw = name.trim().replace('\\', '/')
        val slash = raw.lastIndexOf('/')
        if (slash >= 0) {
            raw = raw.substring(slash + 1)
        }
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (Character.isHighSurrogate(ch)) {
                if (i + 1 >= raw.length || !Character.isLowSurrogate(raw[i + 1])) {
                    return null
                }
                sb.append(ch).append(raw[i + 1])
                i += 2
                continue
            }
            if (Character.isLowSurrogate(ch)) {
                return null
            }
            if (ch.code < 32 || ch.code == 127) {
                i++
                continue
            }
            when (ch) {
                '\\', '/', ':', '*', '?', '"', '<', '>', '|' -> {}
                else -> sb.append(ch)
            }
            i++
        }
        var cleaned = sb.toString().trim().trimEnd('.').trim()
        cleaned = takeRunes(cleaned, MAX_FILE_NAME_RUNES).trimEnd('.').trim()
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
            return null
        }
        return cleaned
    }

    fun normalizeFileName(name: String?): String =
        normalizeFileNameOrNull(name) ?: "clipboard.bin"

    private fun takeRunes(value: String, maxRunes: Int): String {
        if (value.isEmpty() || maxRunes <= 0) return ""
        var runes = 0
        var idx = 0
        while (idx < value.length && runes < maxRunes) {
            val cp = value.codePointAt(idx)
            idx += Character.charCount(cp)
            runes++
        }
        return if (idx >= value.length) value else value.substring(0, idx)
    }

    fun validateExternalWebUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        return uri.toASCIIString()
    }

    fun readErrorDetail(body: String, statusCode: Int, reasonPhrase: String = ""): String {
        val trimmed = body.trim()
        if (trimmed.isNotEmpty()) {
            runCatching {
                val parsed = json.decodeFromString<CloudClipboardErrorReply>(trimmed)
                val msg = parsed.error?.takeIf { it.isNotBlank() } ?: parsed.message?.takeIf { it.isNotBlank() }
                if (msg != null) return msg
            }
            return if (trimmed.length <= 200) trimmed else trimmed.take(200) + "..."
        }
        return if (reasonPhrase.isNotBlank()) "$statusCode $reasonPhrase" else "HTTP $statusCode"
    }
}

/**
 * File validation, planning, and human-readable status messages matching `robbon`'s
 * `CloudClipboardFiles.cs` and `CloudClipboardProgressForm.cs`.
 */
object CloudClipboardFiles {
    const val MAX_COUNT = 8

    data class ClipboardFileSource(
        val displayName: String,
        val size: Long,
        val isDirectory: Boolean = false,
        val exists: Boolean = true,
        val unreadable: Boolean = false,
        val networkMissing: Boolean = false,
        val localPath: String? = null,
        val sourceUri: String? = null,
        val streamProvider: (() -> InputStream)? = null,
    )

    data class Item(
        val name: String,
        val size: Long,
        val fullPath: String = "",
        val streamProvider: () -> InputStream,
    )

    data class PlanResult(
        val accepted: List<Item>,
        val skipped: List<String>,
    ) {
        fun skipSummary(): String {
            if (skipped.isEmpty()) return ""
            val shown = skipped.take(3).reduce { a, b ->
                Env.strOr(R.string.clipboard_skip_pair, "$a; $b", a, b)
            }
            return if (skipped.size > 3) {
                Env.strOr(R.string.clipboard_skip_summary_more, "Skipped $shown (${skipped.size} total)", shown, skipped.size)
            } else {
                Env.strOr(R.string.clipboard_skip_summary, "Skipped $shown", shown)
            }
        }
    }

    fun resolveExistingLocalFile(file: File): File {
        if (file.exists() && file.canRead()) return file
        val rawPath = file.path.replace('\\', '/')
        val candidates = LinkedHashSet<String>()
        candidates.add(rawPath)
        val envRoot = runCatching { android.os.Environment.getExternalStorageDirectory()?.path?.trimEnd('/') }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
        val knownPrefixes = listOfNotNull(
            "/storage/emulated/10/",
            "/storage/emulated/0/",
            "/sdcard/",
            envRoot?.let { "$it/" },
        ).distinct()
        for (prefix in knownPrefixes) {
            if (rawPath.startsWith(prefix)) {
                val rel = rawPath.removePrefix(prefix)
                candidates.add("/storage/emulated/10/$rel")
                candidates.add("/storage/emulated/0/$rel")
                if (envRoot != null) candidates.add("$envRoot/$rel")
            }
        }
        val files = candidates.map { File(it) }
        return files.firstOrNull { it.exists() && it.canRead() }
            ?: files.firstOrNull { it.exists() }
            ?: file
    }

    fun resolveDocumentUriStringToLocalFile(
        uriString: String,
        hintDisplayName: String? = null,
    ): File? {
        val trimmed = uriString.trim()
        if (!trimmed.startsWith("content://", ignoreCase = true)) return null
        val withoutScheme = trimmed.substring("content://".length)
        val slashIdx = withoutScheme.indexOf('/')
        if (slashIdx <= 0) return null
        val authority = withoutScheme.substring(0, slashIdx).lowercase(Locale.ROOT)
        val rawPath = withoutScheme.substring(slashIdx).substringBefore('?').substringBefore('#')

        fun urlDecode(s: String): String = runCatching {
            java.net.URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(s)

        val docId: String? = when {
            rawPath.contains("/document/") -> {
                val afterDoc = rawPath.substringAfterLast("/document/").trim('/')
                afterDoc.takeIf { it.isNotEmpty() }?.let { urlDecode(it) }
            }
            rawPath.contains("/tree/") -> {
                val afterTree = rawPath.substringAfter("/tree/").substringBefore('/').trim('/')
                afterTree.takeIf { it.isNotEmpty() }?.let { urlDecode(it) }
            }
            else -> null
        }

        if (!docId.isNullOrBlank()) {
            if (docId.startsWith("raw:", ignoreCase = true)) {
                return resolveExistingLocalFile(File(docId.substring(4)))
            }
            if (docId.startsWith("/")) {
                return resolveExistingLocalFile(File(docId))
            }
            val split = docId.split(':', limit = 2)
            if (split.size == 2) {
                val type = split[0]
                val rel = split[1].trimStart('/')
                if (authority == "com.android.externalstorage.documents" ||
                    type.equals("primary", ignoreCase = true) ||
                    type.equals("home", ignoreCase = true)
                ) {
                    val candidates = when {
                        type.equals("primary", ignoreCase = true) || type == "10" || type == "0" -> listOf(
                            File("/storage/emulated/10/$rel"),
                            File("/storage/emulated/0/$rel"),
                        )
                        type.equals("home", ignoreCase = true) -> listOf(
                            File("/storage/emulated/10/Documents/$rel"),
                            File("/storage/emulated/0/Documents/$rel"),
                        )
                        else -> listOf(
                            File("/storage/$type/$rel"),
                            File("/storage/emulated/10/$rel"),
                            File("/storage/emulated/0/$rel"),
                        )
                    }
                    return candidates.firstOrNull { it.exists() && it.canRead() }
                        ?: candidates.firstOrNull { it.exists() }
                        ?: candidates.firstOrNull()
                }
            }
            if (authority == "com.android.providers.downloads.documents") {
                val name = hintDisplayName?.takeIf { it.isNotBlank() }
                if (name != null) {
                    val candidates = listOf(
                        File("/storage/emulated/10/Download/$name"),
                        File("/storage/emulated/0/Download/$name"),
                        File("/storage/emulated/10/Downloads/$name"),
                        File("/storage/emulated/0/Downloads/$name"),
                    )
                    return candidates.firstOrNull { it.exists() && it.canRead() }
                        ?: candidates.firstOrNull { it.exists() }
                        ?: candidates.firstOrNull()
                }
            }
        }

        val decodedPath = urlDecode(rawPath)
        if (decodedPath.contains("/storage/emulated/")) {
            val sub = decodedPath.substring(decodedPath.indexOf("/storage/emulated/"))
            return resolveExistingLocalFile(File(sub))
        }
        if (decodedPath.contains("/sdcard/")) {
            val sub = decodedPath.substring(decodedPath.indexOf("/sdcard/"))
            return resolveExistingLocalFile(File(sub))
        }
        val knownRootPrefixes = listOf(
            "/external_files/",
            "/external_storage_root/",
            "/storage_root/",
            "/files_root/",
            "/external/",
            "/root/",
        )
        for (prefix in knownRootPrefixes) {
            if (decodedPath.startsWith(prefix, ignoreCase = true)) {
                val rel = decodedPath.substring(prefix.length).trimStart('/')
                if (rel.isNotEmpty()) {
                    val candidates = listOf(
                        File("/storage/emulated/10/$rel"),
                        File("/storage/emulated/0/$rel"),
                        File("/$rel"),
                    )
                    return candidates.firstOrNull { it.exists() && it.canRead() }
                        ?: candidates.firstOrNull { it.exists() }
                        ?: candidates.firstOrNull()
                }
            }
        }
        return null
    }

    fun planPaths(paths: Iterable<String?>): PlanResult {
        val accepted = ArrayList<Item>()
        val skipped = ArrayList<String>()
        val seen = HashSet<String>()

        for (raw in paths) {
            if (raw.isNullOrBlank()) continue
            val path = cleanPath(raw)
            if (path.isEmpty()) continue
            val resolvedFile = resolveExistingLocalFile(File(path))
            val fullKey = runCatching { resolvedFile.canonicalPath }.getOrElse {
                runCatching { resolvedFile.absolutePath }.getOrDefault(path)
            }.lowercase(Locale.ROOT)
            if (!seen.add(fullKey)) continue

            val label = shortLabel(path)
            if (accepted.size >= MAX_COUNT) {
                skipped.add(Env.strOr(R.string.clipboard_skip_too_many, "$label: up to $MAX_COUNT files at a time", label, MAX_COUNT))
                continue
            }

            try {
                val file = resolvedFile
                if (file.isDirectory) {
                    skipped.add(Env.strOr(R.string.clipboard_skip_is_dir, "$label: is a folder", label))
                    continue
                }
                if (!file.exists() || !file.isFile) {
                    skipped.add(
                        if (isUncPath(path)) {
                            Env.strOr(R.string.clipboard_skip_not_found_network, "$label: file not found on network drive", label)
                        } else {
                            Env.strOr(R.string.clipboard_skip_not_found, "$label: file not found", label)
                        }
                    )
                    continue
                }
                if (!file.canRead()) {
                    skipped.add(Env.strOr(R.string.clipboard_skip_unreadable, "$label: cannot be read", label))
                    continue
                }
                val length = file.length()
                if (length <= 0L) {
                    skipped.add(Env.strOr(R.string.clipboard_skip_empty, "$label: file is empty", label))
                    continue
                }
                if (length > CloudClipboardProtocol.MAX_FILE_BYTES) {
                    skipped.add(Env.strOr(R.string.clipboard_skip_too_large, "$label: exceeds 100 MB", label))
                    continue
                }
                val cleanName = CloudClipboardProtocol.normalizeFileNameOrNull(file.name)
                if (cleanName == null) {
                    skipped.add(Env.strOr(R.string.clipboard_skip_invalid_name, "$label: invalid file name", label))
                    continue
                }
                val absPath = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
                accepted.add(
                    Item(
                        name = cleanName,
                        size = length,
                        fullPath = absPath,
                        streamProvider = { file.inputStream() },
                    )
                )
            } catch (_: SecurityException) {
                skipped.add(Env.strOr(R.string.clipboard_skip_unreadable, "$label: cannot be read", label))
            } catch (_: IOException) {
                skipped.add(Env.strOr(R.string.clipboard_skip_unreadable, "$label: cannot be read", label))
            } catch (_: IllegalArgumentException) {
                skipped.add(Env.strOr(R.string.clipboard_skip_invalid_name, "$label: invalid file name", label))
            }
        }
        return PlanResult(accepted, skipped)
    }

    fun planSources(sources: Iterable<ClipboardFileSource>): PlanResult {
        val accepted = ArrayList<Item>()
        val skipped = ArrayList<String>()
        val seen = HashSet<String>()

        for (src in sources) {
            val rawPath = cleanPath(src.localPath)
            val dedupKey = if (rawPath.isNotEmpty()) {
                val norm = runCatching { File(rawPath).canonicalPath }.getOrElse {
                    runCatching { File(rawPath).absolutePath }.getOrDefault(rawPath)
                }
                "path:${norm.lowercase(Locale.ROOT)}"
            } else {
                "src:${src.displayName}:${src.size}:${accepted.size + skipped.size}"
            }
            if (!seen.add(dedupKey)) continue

            val label = shortLabel(src.displayName.ifBlank { rawPath })
            if (accepted.size >= MAX_COUNT) {
                skipped.add(Env.strOr(R.string.clipboard_skip_too_many, "$label: up to $MAX_COUNT files at a time", label, MAX_COUNT))
                continue
            }
            if (src.isDirectory) {
                skipped.add(Env.strOr(R.string.clipboard_skip_is_dir, "$label: is a folder", label))
                continue
            }
            if (!src.exists) {
                skipped.add(
                    if (src.networkMissing || isUncPath(rawPath)) {
                        Env.strOr(R.string.clipboard_skip_not_found_network, "$label: file not found on network drive", label)
                    } else {
                        Env.strOr(R.string.clipboard_skip_not_found, "$label: file not found", label)
                    }
                )
                continue
            }
            if (src.unreadable) {
                skipped.add(Env.strOr(R.string.clipboard_skip_unreadable, "$label: cannot be read", label))
                continue
            }
            if (src.size <= 0L) {
                skipped.add(Env.strOr(R.string.clipboard_skip_empty, "$label: file is empty", label))
                continue
            }
            if (src.size > CloudClipboardProtocol.MAX_FILE_BYTES) {
                skipped.add(Env.strOr(R.string.clipboard_skip_too_large, "$label: exceeds 100 MB", label))
                continue
            }
            val cleanName = CloudClipboardProtocol.normalizeFileNameOrNull(src.displayName.ifBlank { rawPath })
            if (cleanName == null) {
                skipped.add(Env.strOr(R.string.clipboard_skip_invalid_name, "$label: invalid file name", label))
                continue
            }
            val opener = src.streamProvider ?: rawPath.takeIf { it.isNotEmpty() }?.let { p -> { File(p).inputStream() } }
            if (opener == null) {
                skipped.add(Env.strOr(R.string.clipboard_skip_unreadable, "$label: cannot be read", label))
                continue
            }
            accepted.add(
                Item(
                    name = cleanName,
                    size = src.size,
                    fullPath = rawPath,
                    streamProvider = opener,
                )
            )
        }
        return PlanResult(accepted, skipped)
    }

    fun cleanPath(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var path = raw.trim()
        var start = 0
        var end = path.length
        while (start < end && path[start] == '\u0000') start++
        while (end > start && path[end - 1] == '\u0000') end--
        if (start != 0 || end != path.length) {
            path = path.substring(start, end).trim()
        }
        if (path.length >= 2 &&
            ((path.startsWith("\"") && path.endsWith("\"")) || (path.startsWith("'") && path.endsWith("'")))
        ) {
            path = path.substring(1, path.length - 1).trim()
        }
        if (path.startsWith("file://", ignoreCase = true)) {
            val parsed = runCatching { URI(path).path }.getOrNull()
            if (!parsed.isNullOrBlank()) return parsed.trim()
            val stripped = when {
                path.startsWith("file://localhost/", ignoreCase = true) -> "/" + path.substring("file://localhost/".length)
                path.startsWith("file:///", ignoreCase = true) -> "/" + path.substring("file:///".length)
                else -> path.substring("file://".length)
            }
            val decoded = runCatching {
                java.net.URLDecoder.decode(stripped.replace("+", "%2B"), StandardCharsets.UTF_8.name())
            }.getOrDefault(stripped)
            if (decoded.isNotBlank()) return decoded.trim()
        }
        return path
    }

    private fun isUncPath(path: String): Boolean =
        path.startsWith("\\\\") || path.startsWith("//")

    private fun shortLabel(path: String): String {
        val normalizedName = CloudClipboardProtocol.normalizeFileNameOrNull(path)
        if (!normalizedName.isNullOrEmpty()) return normalizedName
        val normalized = path.replace('\\', '/').trimEnd('/')
        val name = normalized.substringAfterLast('/').trim()
        return name.ifEmpty { Env.strOr(R.string.clipboard_file_fallback, "File") }
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        if (b < 1024L) return "$b B"
        var current = b / 1024.0
        val units = arrayOf("KB", "MB", "GB")
        var unit = 0
        while (current >= 1024.0 && unit < units.size - 1) {
            current /= 1024.0
            unit++
        }
        val number = if (current >= 10.0) {
            String.format(Locale.ROOT, "%.0f", current)
        } else {
            String.format(Locale.ROOT, "%.1f", current)
        }
        return "$number ${units[unit]}"
    }

    fun uploadResultMessage(
        done: Int,
        total: Int,
        canceled: Boolean,
        error: String?,
        skips: String,
    ): String {
        var message = when {
            canceled -> if (done > 0) {
                Env.strOr(R.string.clipboard_upload_canceled_partial, "Canceled ($done uploaded).", done)
            } else {
                Env.strOr(R.string.clipboard_upload_canceled, "Canceled.")
            }
            !error.isNullOrBlank() -> if (done > 0) {
                Env.strOr(R.string.clipboard_upload_error_partial, "$error ($done uploaded).", error, done)
            } else {
                error
            }
            total <= 1 -> Env.strOr(R.string.clipboard_upload_done_single, "Sent to VPS panel.")
            done == 1 -> Env.strOr(R.string.clipboard_upload_done_multi_one, "Sent 1 file to VPS panel.")
            else -> Env.strOr(R.string.clipboard_upload_done_multi, "Sent $done files to VPS panel.", done)
        }
        if (!canceled && error.isNullOrBlank() && skips.isNotBlank()) {
            message = if (message.isBlank()) skips else "$message $skips"
        }
        return if (message.length <= 220) message else message.substring(0, 220)
    }
}

/**
 * Keyboard shortcut representation & matcher for Cloud Clipboard one-key copy & upload.
 * Stored in ItemConfig option `"shortcut"` as e.g. `"Ctrl+Alt+C"`.
 */
data class CloudClipboardShortcut(
    val ctrl: Boolean = true,
    val alt: Boolean = true,
    val shift: Boolean = false,
    val meta: Boolean = false,
    val keyCode: Int = KeyEvent.KEYCODE_C,
) {
    val hasModifier: Boolean get() = ctrl || alt || shift || meta

    fun format(): String {
        val parts = mutableListOf<String>()
        if (ctrl) parts += "Ctrl"
        if (alt) parts += "Alt"
        if (shift) parts += "Shift"
        if (meta) parts += "Meta"
        parts += keyCodeToName(keyCode)
        return parts.joinToString(" + ")
    }

    fun serialize(): String {
        val parts = mutableListOf<String>()
        if (ctrl) parts += "Ctrl"
        if (alt) parts += "Alt"
        if (shift) parts += "Shift"
        if (meta) parts += "Meta"
        parts += keyCodeToName(keyCode)
        return parts.joinToString("+")
    }

    fun matches(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return false
        if (!hasModifier) return false
        if (isModifierKey(event.keyCode)) return false
        return event.keyCode == keyCode &&
            event.isCtrlPressed == ctrl &&
            event.isAltPressed == alt &&
            event.isShiftPressed == shift &&
            event.isMetaPressed == meta
    }

    companion object {
        val DEFAULT = CloudClipboardShortcut(ctrl = true, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_C)

        val PRESETS: List<CloudClipboardShortcut> = listOf(
            DEFAULT,
            CloudClipboardShortcut(ctrl = true, alt = false, shift = true, meta = false, keyCode = KeyEvent.KEYCODE_C),
            CloudClipboardShortcut(ctrl = false, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_C),
            CloudClipboardShortcut(ctrl = true, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_V),
        )

        fun isModifierKey(keyCode: Int): Boolean = when (keyCode) {
            KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT,
            KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT,
            KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT,
            KeyEvent.KEYCODE_SYM, KeyEvent.KEYCODE_FUNCTION,
            KeyEvent.KEYCODE_CAPS_LOCK, KeyEvent.KEYCODE_NUM_LOCK, KeyEvent.KEYCODE_SCROLL_LOCK -> true
            else -> false
        }

        fun fromKeyEvent(event: KeyEvent): CloudClipboardShortcut? {
            if (isModifierKey(event.keyCode)) return null
            val sc = CloudClipboardShortcut(
                ctrl = event.isCtrlPressed,
                alt = event.isAltPressed,
                shift = event.isShiftPressed,
                meta = event.isMetaPressed,
                keyCode = event.keyCode,
            )
            return sc.takeIf { it.hasModifier }
        }

        fun parse(raw: String?): CloudClipboardShortcut {
            if (raw.isNullOrBlank()) return DEFAULT
            val tokens = raw.split('+', ' ')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return DEFAULT
            var ctrl = false
            var alt = false
            var shift = false
            var meta = false
            var keyCode: Int? = null
            for (token in tokens) {
                when (token.uppercase(Locale.ROOT)) {
                    "CTRL", "CONTROL" -> ctrl = true
                    "ALT", "OPTION" -> alt = true
                    "SHIFT" -> shift = true
                    "META", "WIN", "SUPER", "CMD", "COMMAND", "SEARCH" -> meta = true
                    else -> {
                        val parsedKey = nameToKeyCode(token)
                        if (parsedKey != null) keyCode = parsedKey
                    }
                }
            }
            val finalKey = keyCode ?: return DEFAULT
            val sc = CloudClipboardShortcut(ctrl = ctrl, alt = alt, shift = shift, meta = meta, keyCode = finalKey)
            return if (sc.hasModifier) sc else DEFAULT
        }

        fun parseOrNull(raw: String?): CloudClipboardShortcut? {
            if (raw.isNullOrBlank()) return null
            val tokens = raw.split('+', ' ')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return null
            var ctrl = false
            var alt = false
            var shift = false
            var meta = false
            var keyCode: Int? = null
            for (token in tokens) {
                when (token.uppercase(Locale.ROOT)) {
                    "CTRL", "CONTROL" -> ctrl = true
                    "ALT", "OPTION" -> alt = true
                    "SHIFT" -> shift = true
                    "META", "WIN", "SUPER", "CMD", "COMMAND", "SEARCH" -> meta = true
                    else -> {
                        val parsedKey = nameToKeyCode(token)
                        if (parsedKey != null) keyCode = parsedKey
                    }
                }
            }
            val finalKey = keyCode ?: return null
            val sc = CloudClipboardShortcut(ctrl = ctrl, alt = alt, shift = shift, meta = meta, keyCode = finalKey)
            return sc.takeIf { it.hasModifier }
        }

        fun keyCodeToName(keyCode: Int): String = when (keyCode) {
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z ->
                ('A'.code + (keyCode - KeyEvent.KEYCODE_A)).toChar().toString()
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ->
                ('0'.code + (keyCode - KeyEvent.KEYCODE_0)).toChar().toString()
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 ->
                "F${keyCode - KeyEvent.KEYCODE_F1 + 1}"
            KeyEvent.KEYCODE_SPACE -> "Space"
            KeyEvent.KEYCODE_INSERT -> "Insert"
            KeyEvent.KEYCODE_GRAVE -> "`"
            KeyEvent.KEYCODE_MINUS -> "-"
            KeyEvent.KEYCODE_EQUALS -> "="
            KeyEvent.KEYCODE_LEFT_BRACKET -> "["
            KeyEvent.KEYCODE_RIGHT_BRACKET -> "]"
            KeyEvent.KEYCODE_SEMICOLON -> ";"
            KeyEvent.KEYCODE_APOSTROPHE -> "'"
            KeyEvent.KEYCODE_COMMA -> ","
            KeyEvent.KEYCODE_PERIOD -> "."
            KeyEvent.KEYCODE_SLASH -> "/"
            KeyEvent.KEYCODE_BACKSLASH -> "\\"
            else -> "Key$keyCode"
        }

        fun nameToKeyCode(name: String): Int? {
            val u = name.trim().uppercase(Locale.ROOT)
            if (u.length == 1) {
                val ch = u[0]
                if (ch in 'A'..'Z') return KeyEvent.KEYCODE_A + (ch.code - 'A'.code)
                if (ch in '0'..'9') return KeyEvent.KEYCODE_0 + (ch.code - '0'.code)
            }
            if (u.startsWith("F") && u.length in 2..3) {
                val n = u.substring(1).toIntOrNull()
                if (n != null && n in 1..12) return KeyEvent.KEYCODE_F1 + (n - 1)
            }
            if (u.startsWith("KEY")) {
                val code = u.substring(3).toIntOrNull()
                if (code != null && code > 0) return code
            }
            return when (u) {
                "SPACE" -> KeyEvent.KEYCODE_SPACE
                "INSERT", "INS" -> KeyEvent.KEYCODE_INSERT
                "`", "GRAVE", "BACKQUOTE" -> KeyEvent.KEYCODE_GRAVE
                "-" -> KeyEvent.KEYCODE_MINUS
                "=" -> KeyEvent.KEYCODE_EQUALS
                "[" -> KeyEvent.KEYCODE_LEFT_BRACKET
                "]" -> KeyEvent.KEYCODE_RIGHT_BRACKET
                ";" -> KeyEvent.KEYCODE_SEMICOLON
                "'" -> KeyEvent.KEYCODE_APOSTROPHE
                "," -> KeyEvent.KEYCODE_COMMA
                "." -> KeyEvent.KEYCODE_PERIOD
                "/" -> KeyEvent.KEYCODE_SLASH
                "\\" -> KeyEvent.KEYCODE_BACKSLASH
                else -> null
            }
        }
    }
}

data class RawHttpResponse(
    val statusCode: Int,
    val reasonPhrase: String,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    val bodyText: String get() = String(body, StandardCharsets.UTF_8)
}

/**
 * HTTP/1.1 client over `PanelHandshakeSocket` + `SSLSocketFactory` so TLS connections to the
 * NetTransfer VPS panel split the initial ClientHello packet just like `PanelHandshakeStream` on PC.
 */
object CloudClipboardClient {
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val FILE_CONNECT_TIMEOUT_MS = 20_000
    private const val FILE_READ_TIMEOUT_MS = 15 * 60 * 1_000
    private const val UPLOAD_BUFFER_SIZE = 64 * 1024

    fun request(
        url: String,
        method: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        splitTlsFirstByte: Boolean = true,
    ): RawHttpResponse = requestStream(
        url = url,
        method = method,
        headers = headers,
        contentLength = body?.size?.toLong(),
        bodyWriter = if (body != null && body.isNotEmpty()) { out -> out.write(body) } else null,
        splitTlsFirstByte = splitTlsFirstByte,
        connectTimeoutMs = CONNECT_TIMEOUT_MS,
        readTimeoutMs = READ_TIMEOUT_MS,
    )

    fun requestStream(
        url: String,
        method: String,
        headers: Map<String, String> = emptyMap(),
        contentLength: Long? = null,
        bodyWriter: ((OutputStream) -> Unit)? = null,
        splitTlsFirstByte: Boolean = true,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): RawHttpResponse {
        val uri = URI(url)
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: throw IllegalArgumentException("Missing URI scheme: $url")
        val isHttps = scheme == "https"
        require(isHttps || scheme == "http") { "Unsupported URI scheme: $scheme" }
        val host = uri.host ?: throw IllegalArgumentException("Missing URI host: $url")
        val port = if (uri.port > 0) uri.port else if (isHttps) 443 else 80
        val rawPath = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        val targetPath = if (uri.rawQuery.isNullOrEmpty()) rawPath else "$rawPath?${uri.rawQuery}"
        val hostHeader = if ((isHttps && port == 443) || (!isHttps && port == 80)) host else "$host:$port"

        val activeSocket = createHttpSocket(
            host = host,
            port = port,
            isHttps = isHttps,
            splitTlsFirstByte = splitTlsFirstByte,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs,
        )
        try {
            activeSocket.use { sock ->
                val out = sock.getOutputStream()
                val reqBuilder = StringBuilder()
                reqBuilder.append(method.uppercase(Locale.ROOT)).append(' ').append(targetPath).append(" HTTP/1.1\r\n")
                reqBuilder.append("Host: ").append(hostHeader).append("\r\n")
                reqBuilder.append("Connection: close\r\n")
                var hasAccept = false
                for ((k, v) in headers) {
                    if (k.equals("Host", ignoreCase = true) ||
                        k.equals("Connection", ignoreCase = true) ||
                        k.equals("Content-Length", ignoreCase = true)
                    ) continue
                    if (k.equals("Accept", ignoreCase = true)) hasAccept = true
                    reqBuilder.append(k).append(": ").append(v).append("\r\n")
                }
                if (!hasAccept) {
                    reqBuilder.append("Accept: application/json\r\n")
                }
                if (contentLength != null) {
                    reqBuilder.append("Content-Length: ").append(contentLength).append("\r\n")
                } else if (method.equals("POST", ignoreCase = true) || method.equals("PUT", ignoreCase = true)) {
                    reqBuilder.append("Content-Length: 0\r\n")
                }
                reqBuilder.append("\r\n")

                val headerBytes = reqBuilder.toString().toByteArray(StandardCharsets.UTF_8)
                out.write(headerBytes)
                if (bodyWriter != null && (contentLength == null || contentLength > 0L)) {
                    bodyWriter(out)
                }
                out.flush()

                val input = BufferedInputStream(sock.getInputStream())
                return readHttpResponse(input)
            }
        } catch (e: Exception) {
            runCatching { activeSocket.close() }
            throw e
        }
    }

    private fun readLineCrLf(input: InputStream): String? {
        val buf = ByteArrayOutputStream(128)
        var sawByte = false
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (sawByte) buf.toString(StandardCharsets.ISO_8859_1.name()).trimEnd('\r') else null
            }
            sawByte = true
            if (b == '\n'.code) {
                break
            }
            buf.write(b)
        }
        return buf.toString(StandardCharsets.ISO_8859_1.name()).trimEnd('\r')
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(out, offset, count - offset)
            if (n == -1) break
            offset += n
        }
        return if (offset == count) out else out.copyOf(offset)
    }

    private fun readChunked(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLineCrLf(input)?.trim() ?: break
            if (sizeLine.isEmpty()) continue
            val semi = sizeLine.indexOf(';')
            val hex = if (semi >= 0) sizeLine.substring(0, semi).trim() else sizeLine
            val chunkSize = hex.toIntOrNull(16) ?: break
            if (chunkSize <= 0) {
                readLineCrLf(input)
                break
            }
            val chunk = readExact(input, chunkSize)
            out.write(chunk)
            readLineCrLf(input)
        }
        return out.toByteArray()
    }

    private fun readHttpResponse(input: InputStream): RawHttpResponse {
        val statusLine = readLineCrLf(input) ?: throw IOException("Empty HTTP response from server.")
        val parts = statusLine.split(' ', limit = 3)
        val statusCode = parts.getOrNull(1)?.toIntOrNull()
            ?: throw IOException("Malformed HTTP status line: $statusLine")
        val reason = parts.getOrNull(2).orEmpty()

        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readLineCrLf(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val name = line.substring(0, colon).trim().lowercase(Locale.ROOT)
                val value = line.substring(colon + 1).trim()
                headers[name] = value
            }
        }

        val transferEncoding = headers["transfer-encoding"].orEmpty()
        val contentLength = headers["content-length"]?.toIntOrNull()
        val bodyBytes = when {
            transferEncoding.contains("chunked", ignoreCase = true) -> readChunked(input)
            contentLength != null && contentLength >= 0 -> readExact(input, contentLength)
            else -> input.readBytes()
        }
        return RawHttpResponse(statusCode, reason, headers, bodyBytes)
    }

    internal fun createHttpSocket(
        host: String,
        port: Int,
        isHttps: Boolean,
        splitTlsFirstByte: Boolean,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Socket {
        val tcpSocket = Socket()
        try {
            tcpSocket.tcpNoDelay = true
            tcpSocket.keepAlive = true
            tcpSocket.soTimeout = readTimeoutMs
            tcpSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)

            if (!isHttps) return tcpSocket

            val baseSocket = if (splitTlsFirstByte) PanelHandshakeSocket(tcpSocket, 80L) else tcpSocket
            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslSocket = sslFactory.createSocket(baseSocket, host, port, true) as SSLSocket
            runCatching {
                val params: SSLParameters = sslSocket.sslParameters
                params.serverNames = listOf(SNIHostName(host))
                sslSocket.sslParameters = params
            }
            sslSocket.soTimeout = readTimeoutMs
            sslSocket.startHandshake()
            return sslSocket
        } catch (e: Exception) {
            runCatching { tcpSocket.close() }
            throw e
        }
    }

    /**
     * Reuses a single HTTP/1.1 Keep-Alive TCP/TLS connection per target host to avoid repeating
     * TCP handshakes and the 80ms TLS split sleep on every keystroke batch.
     */
    internal class PersistentHttpConnection(
        private val connectTimeoutMs: Int,
        private val readTimeoutMs: Int,
        private val splitTlsFirstByte: Boolean,
        private val maxIdleMs: Long = 20_000L,
    ) {
        private var targetKey: String? = null
        private var socket: Socket? = null
        private var output: OutputStream? = null
        private var input: BufferedInputStream? = null
        private var lastUsedMs: Long = 0L

        @Synchronized
        fun close() {
            targetKey = null
            output = null
            input = null
            lastUsedMs = 0L
            runCatching { socket?.close() }
            socket = null
        }

        @Synchronized
        fun postJson(
            url: String,
            bodyBytes: ByteArray,
            headersFactory: () -> Map<String, String>,
        ): RawHttpResponse {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: throw IllegalArgumentException("Missing URI scheme: $url")
            val isHttps = scheme == "https"
            require(isHttps || scheme == "http") { "Unsupported URI scheme: $scheme" }
            val host = uri.host ?: throw IllegalArgumentException("Missing URI host: $url")
            val port = if (uri.port > 0) uri.port else if (isHttps) 443 else 80
            val rawPath = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
            val targetPath = if (uri.rawQuery.isNullOrEmpty()) rawPath else "$rawPath?${uri.rawQuery}"
            val hostHeader = if ((isHttps && port == 443) || (!isHttps && port == 80)) host else "$host:$port"
            val key = "$scheme://$host:$port"

            for (attempt in 0..1) {
                val now = System.currentTimeMillis()
                val staleOrChanged = targetKey != key ||
                    socket == null ||
                    socket!!.isClosed ||
                    (lastUsedMs > 0L && now - lastUsedMs > maxIdleMs)
                if (staleOrChanged) {
                    close()
                    val opened = createHttpSocket(host, port, isHttps, splitTlsFirstByte, connectTimeoutMs, readTimeoutMs)
                    targetKey = key
                    socket = opened
                    output = opened.getOutputStream()
                    input = BufferedInputStream(opened.getInputStream())
                }
                val reused = !staleOrChanged

                try {
                    val out = output!!
                    val inp = input!!
                    val reqHeaders = headersFactory()
                    val reqBuilder = StringBuilder()
                    reqBuilder.append("POST ").append(targetPath).append(" HTTP/1.1\r\n")
                    reqBuilder.append("Host: ").append(hostHeader).append("\r\n")
                    reqBuilder.append("Connection: keep-alive\r\n")
                    var hasAccept = false
                    for ((k, v) in reqHeaders) {
                        if (k.equals("Host", ignoreCase = true) ||
                            k.equals("Connection", ignoreCase = true) ||
                            k.equals("Content-Length", ignoreCase = true)
                        ) continue
                        if (k.equals("Accept", ignoreCase = true)) hasAccept = true
                        reqBuilder.append(k).append(": ").append(v).append("\r\n")
                    }
                    if (!hasAccept) {
                        reqBuilder.append("Accept: application/json\r\n")
                    }
                    reqBuilder.append("Content-Length: ").append(bodyBytes.size).append("\r\n\r\n")

                    out.write(reqBuilder.toString().toByteArray(StandardCharsets.UTF_8))
                    if (bodyBytes.isNotEmpty()) {
                        out.write(bodyBytes)
                    }
                    out.flush()

                    val resp = readHttpResponse(inp)
                    val connHeader = resp.headers["connection"].orEmpty()
                    val hasFramedBody = resp.headers.containsKey("content-length") ||
                        resp.headers["transfer-encoding"].orEmpty().contains("chunked", ignoreCase = true)
                    if (connHeader.contains("close", ignoreCase = true) || !hasFramedBody) {
                        close()
                    } else {
                        lastUsedMs = System.currentTimeMillis()
                    }
                    return resp
                } catch (e: IOException) {
                    close()
                    if (reused && attempt == 0) {
                        continue
                    }
                    throw e
                }
            }
            throw IOException("Persistent HTTP request failed unexpectedly.")
        }
    }

    fun enroll(
        vpsUrl: String,
        displayName: String,
        registrationCode: String,
        sessionCookie: String = "",
    ): NetTransferIdentity {
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(vpsUrl)
        val cleanName = CloudClipboardProtocol.normalizeDisplayName(displayName)
        val cleanCode = registrationCode.trim()
        require(cleanCode.isNotEmpty()) {
            Env.strOr(R.string.clipboard_err_enroll_code_empty, "Please enter the registration code generated by the panel.")
        }

        val (pub, priv) = Ed25519.generateKeyPair()
        val publicKeyBase64 = Base64.getEncoder().encodeToString(pub)
        val privateKeyBase64 = Base64.getEncoder().encodeToString(priv)

        val osVer = runCatching { "Android ${Build.VERSION.RELEASE ?: ""}".trim() }.getOrDefault("Android")
        val payload = CloudClipboardEnrollBody(
            apiVersion = CloudClipboardProtocol.AGENT_API_VERSION,
            code = cleanCode,
            publicKey = publicKeyBase64,
            hostname = cleanName,
            platform = "android",
            os = "Android",
            osVersion = osVer,
            arch = "arm64",
            agentVersion = CloudClipboardProtocol.AGENT_VERSION,
        )
        val bodyBytes = CloudClipboardProtocol.json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)
        val resp = request(
            url = "$cleanUrl/api/agent/v1/enroll",
            method = "POST",
            headers = mapOf(
                "Content-Type" to "application/json; charset=utf-8",
                "User-Agent" to "NetTransfer-Agent/${CloudClipboardProtocol.AGENT_API_VERSION}",
            ),
            body = bodyBytes,
        )
        if (resp.statusCode !in 200..299) {
            val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
            throw IllegalStateException(
                Env.strOr(R.string.clipboard_err_enroll_rejected, "Panel rejected registration: $detail", detail)
            )
        }
        val enrolled = runCatching {
            CloudClipboardProtocol.json.decodeFromString<CloudClipboardEnrollReply>(resp.bodyText)
        }.getOrNull()
        val deviceId = enrolled?.deviceId?.trim().orEmpty()
        if (deviceId.isEmpty()) {
            throw IllegalStateException(
                Env.strOr(R.string.clipboard_err_enroll_no_device_id, "Panel did not return a device ID.")
            )
        }
        return NetTransferIdentity(
            vpsUrl = cleanUrl,
            displayName = cleanName,
            deviceId = deviceId,
            publicKey = publicKeyBase64,
            privateKey = privateKeyBase64,
            revoked = false,
            sessionCookie = sessionCookie.trim(),
        )
    }

    fun pushText(
        identity: NetTransferIdentity,
        text: String,
        hostname: String? = identity.displayName.ifBlank { null },
    ): CloudClipboardEntry {
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val bodyBytes = CloudClipboardProtocol.createBody(text, hostname)
        val headers = LinkedHashMap<String, String>()
        headers["Content-Type"] = "application/json; charset=utf-8"
        headers.putAll(CloudClipboardProtocol.buildAgentHeaders(identity, "POST", bodyBytes))

        val resp = request(
            url = "$cleanUrl/api/agent/v1/clipboard",
            method = "POST",
            headers = headers,
            body = bodyBytes,
        )
        if (resp.statusCode !in 200..299) {
            val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
            throw IllegalStateException(
                Env.strOr(R.string.clipboard_err_push_text_failed, "Cloud clipboard send failed: $detail", detail)
            )
        }
        val parsed = runCatching {
            CloudClipboardProtocol.json.decodeFromString<CloudClipboardEntry>(resp.bodyText)
        }.getOrNull()
        return parsed?.takeIf { it.id.isNotBlank() || it.text.isNotBlank() } ?: CloudClipboardEntry(
            id = "local-${System.currentTimeMillis()}",
            kind = "text",
            text = text.trim(),
            deviceId = identity.deviceId,
            deviceName = hostname.orEmpty(),
        )
    }

    fun pushFile(
        identity: NetTransferIdentity,
        file: File,
        onProgress: ((Long) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): CloudClipboardEntry {
        require(file.exists() && file.isFile) {
            Env.strOr(R.string.clipboard_err_upload_file_missing, "File to upload not found.")
        }
        return pushFile(
            identity = identity,
            fileName = file.name,
            size = file.length(),
            streamProvider = { file.inputStream() },
            onProgress = onProgress,
            isCancelled = isCancelled,
        )
    }

    fun pushFile(
        identity: NetTransferIdentity,
        fileName: String,
        size: Long,
        streamProvider: () -> InputStream,
        onProgress: ((Long) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): CloudClipboardEntry {
        if (identity.revoked) {
            throw IllegalStateException(
                Env.strOr(R.string.clipboard_err_device_revoked, "This device was revoked by the panel.")
            )
        }
        if (isCancelled()) {
            throw InterruptedIOException(Env.strOr(R.string.clipboard_err_canceled, "Canceled."))
        }
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val cleanName = CloudClipboardProtocol.normalizeFileNameOrNull(fileName)
            ?: throw IllegalArgumentException(
                Env.strOr(R.string.clipboard_err_invalid_filename, "Invalid file name.")
            )
        require(size > 0L) {
            Env.strOr(R.string.clipboard_err_file_empty_named, "$cleanName: file is empty.", cleanName)
        }
        require(size <= CloudClipboardProtocol.MAX_FILE_BYTES) {
            Env.strOr(R.string.clipboard_err_file_too_large_named, "$cleanName: exceeds 100 MB.", cleanName)
        }

        val digest = try {
            CloudClipboardProtocol.hashStream(streamProvider, size, isCancelled)
        } catch (e: InterruptedIOException) {
            throw e
        } catch (e: SecurityException) {
            throw FileReadFailedException(
                Env.strOr(R.string.clipboard_err_file_no_permission_named, "$cleanName has no read permission.", cleanName),
                e,
            )
        } catch (e: IOException) {
            if (e is FileSizeChangedException) throw e
            throw FileReadFailedException(
                Env.strOr(R.string.clipboard_err_file_unreadable_named, "$cleanName cannot be read.", cleanName),
                e,
            )
        }
        val headers = CloudClipboardProtocol.buildFileHeaders(identity, cleanName, size, digest)
        onProgress?.invoke(0L)

        val resp = requestStream(
            url = "$cleanUrl/api/agent/v1/clipboard/file",
            method = "POST",
            headers = headers,
            contentLength = size,
            bodyWriter = { out ->
                streamProvider().use { input ->
                    val buffer = ByteArray(UPLOAD_BUFFER_SIZE)
                    var sent = 0L
                    while (sent < size) {
                        if (isCancelled()) {
                            throw InterruptedIOException(Env.strOr(R.string.clipboard_err_canceled, "Canceled."))
                        }
                        val want = minOf(buffer.size.toLong(), size - sent).toInt()
                        val n = input.read(buffer, 0, want)
                        if (n <= 0) break
                        out.write(buffer, 0, n)
                        sent += n
                        onProgress?.invoke(sent)
                    }
                    if (sent != size) {
                        throw FileSizeChangedException(
                            Env.strOr(R.string.clipboard_err_file_size_changed, "File size changed while reading.")
                        )
                    }
                }
            },
            connectTimeoutMs = FILE_CONNECT_TIMEOUT_MS,
            readTimeoutMs = FILE_READ_TIMEOUT_MS,
        )
        if (resp.statusCode !in 200..299) {
            val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
            throw IllegalStateException(
                Env.strOr(R.string.clipboard_err_file_detail, "$cleanName: $detail", cleanName, detail)
            )
        }
        val parsed = runCatching {
            CloudClipboardProtocol.json.decodeFromString<CloudClipboardEntry>(resp.bodyText)
        }.getOrNull()
        return parsed?.takeIf { it.id.isNotBlank() || it.fileName.isNotBlank() || it.url.isNotBlank() }
            ?: CloudClipboardEntry(
                id = "local-file-${System.currentTimeMillis()}",
                kind = "file",
                fileName = cleanName,
                size = size,
                deviceId = identity.deviceId,
                deviceName = identity.displayName,
            )
    }

    /**
     * Fetches clipboard items from the cloud server:
     * 1. First tries signed `GET <vpsUrl>/api/agent/v1/clipboard` (Ed25519 agent auth + optional session cookie).
     * 2. If the server returns 404 or 405 (when `/api/agent/v1/clipboard` is POST-only), falls back to
     *    `GET <vpsUrl>/api/clipboard` (with session cookie + Ed25519 headers).
     */
    fun fetchItems(identity: NetTransferIdentity): List<CloudClipboardEntry> {
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val emptyBody = ByteArray(0)

        if (identity.isRegistered) {
            val agentHeaders = CloudClipboardProtocol.buildAgentHeaders(identity, "GET", emptyBody)
            val agentResp = request(
                url = "$cleanUrl/api/agent/v1/clipboard",
                method = "GET",
                headers = agentHeaders,
                body = null,
            )
            if (agentResp.statusCode in 200..299) {
                return parseItemsPayload(agentResp.bodyText)
            }
            if (agentResp.statusCode != 404 && agentResp.statusCode != 405) {
                val detail = CloudClipboardProtocol.readErrorDetail(agentResp.bodyText, agentResp.statusCode, agentResp.reasonPhrase)
                throw IllegalStateException(
                    Env.strOr(R.string.clipboard_err_fetch_failed, "Failed to fetch cloud clipboard: $detail", detail)
                )
            }
        }

        val panelHeaders = LinkedHashMap<String, String>()
        if (identity.isRegistered) {
            panelHeaders.putAll(CloudClipboardProtocol.buildAgentHeaders(identity, "GET", emptyBody))
        } else {
            val cookie = CloudClipboardProtocol.normalizeSessionCookie(identity.sessionCookie)
            if (cookie.isNotEmpty()) panelHeaders["Cookie"] = cookie
            panelHeaders["User-Agent"] = "NetTransfer-Agent/${CloudClipboardProtocol.AGENT_API_VERSION}"
        }

        val panelResp = request(
            url = "$cleanUrl/api/clipboard",
            method = "GET",
            headers = panelHeaders,
            body = null,
        )
        if (panelResp.statusCode in 200..299) {
            return parseItemsPayload(panelResp.bodyText)
        }
        if (panelResp.statusCode == 401 || panelResp.statusCode == 403) {
            throw IllegalStateException(
                if (identity.isRegistered) {
                    Env.strOr(
                        R.string.clipboard_err_agent_get_unsupported,
                        "Server does not have the Agent GET endpoint enabled yet (please update and restart nettransfer-dashboard on your VPS, or enter a fallback Session Cookie in settings).",
                    )
                } else {
                    Env.strOr(
                        R.string.clipboard_err_fetch_needs_auth,
                        "Register this device first, or enter a panel Session Cookie in settings to fetch cloud items.",
                    )
                }
            )
        }
        val detail = CloudClipboardProtocol.readErrorDetail(panelResp.bodyText, panelResp.statusCode, panelResp.reasonPhrase)
        throw IllegalStateException(
            Env.strOr(R.string.clipboard_err_fetch_failed, "Failed to fetch cloud clipboard: $detail", detail)
        )
    }

    fun deleteItem(identity: NetTransferIdentity, itemId: String) {
        val cleanId = itemId.trim()
        require(cleanId.isNotEmpty()) {
            Env.strOr(R.string.clipboard_err_item_id_empty, "Clipboard item ID is empty.")
        }
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val emptyBody = ByteArray(0)

        if (identity.isRegistered) {
            val agentHeaders = CloudClipboardProtocol.buildAgentHeaders(identity, "DELETE", emptyBody)
            val agentResp = request(
                url = "$cleanUrl/api/agent/v1/clipboard/$cleanId",
                method = "DELETE",
                headers = agentHeaders,
                body = null,
            )
            if (agentResp.statusCode in 200..299) return
            if (agentResp.statusCode != 404 && agentResp.statusCode != 405) {
                val detail = CloudClipboardProtocol.readErrorDetail(agentResp.bodyText, agentResp.statusCode, agentResp.reasonPhrase)
                throw IllegalStateException(
                    Env.strOr(R.string.clipboard_err_delete_failed, "Failed to delete cloud clipboard entry: $detail", detail)
                )
            }
        }

        val panelHeaders = LinkedHashMap<String, String>()
        if (identity.isRegistered) {
            panelHeaders.putAll(CloudClipboardProtocol.buildAgentHeaders(identity, "DELETE", emptyBody))
        } else {
            val cookie = CloudClipboardProtocol.normalizeSessionCookie(identity.sessionCookie)
            if (cookie.isNotEmpty()) panelHeaders["Cookie"] = cookie
        }
        val panelResp = request(
            url = "$cleanUrl/api/clipboard/$cleanId",
            method = "DELETE",
            headers = panelHeaders,
            body = null,
        )
        if (panelResp.statusCode !in 200..299) {
            val detail = CloudClipboardProtocol.readErrorDetail(panelResp.bodyText, panelResp.statusCode, panelResp.reasonPhrase)
            throw IllegalStateException(
                Env.strOr(R.string.clipboard_err_delete_failed, "Failed to delete cloud clipboard entry: $detail", detail)
            )
        }
    }

    internal fun parseItemsPayload(bodyText: String): List<CloudClipboardEntry> {
        val trimmed = bodyText.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[")) {
            return runCatching {
                CloudClipboardProtocol.json.decodeFromString<List<CloudClipboardEntry>>(trimmed)
            }.getOrDefault(emptyList())
        }
        val wrapper = runCatching {
            CloudClipboardProtocol.json.decodeFromString<CloudClipboardListResponse>(trimmed)
        }.getOrNull()
        if (wrapper != null && (wrapper.items.isNotEmpty() || trimmed.contains("\"items\""))) return wrapper.items
        val single = runCatching {
            CloudClipboardProtocol.json.decodeFromString<CloudClipboardEntry>(trimmed)
        }.getOrNull()
        return if (single != null && (single.id.isNotBlank() || single.text.isNotBlank() || single.url.isNotBlank())) {
            listOf(single)
        } else {
            emptyList()
        }
    }

    internal fun parseTailnetSummary(bodyText: String): TailnetSummaryResponse {
        val trimmed = bodyText.trim()
        if (trimmed.isEmpty()) return TailnetSummaryResponse()
        return CloudClipboardProtocol.json.decodeFromString<TailnetSummaryResponse>(trimmed)
    }

    fun fetchTailnetSummary(identity: NetTransferIdentity): TailnetSummaryResponse {
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val headers = CloudClipboardProtocol.buildAgentHeaders(identity, "GET", ByteArray(0))
        val resp = request(
            url = "$cleanUrl/api/agent/v1/tailnet/summary",
            method = "GET",
            headers = headers,
            body = null,
        )
        if (resp.statusCode !in 200..299) {
            val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
            throw IllegalStateException(
                Env.strOr(R.string.clipboard_err_tailnet_fetch_failed, "Failed to fetch Tailnet status: $detail", detail)
            )
        }
        return parseTailnetSummary(resp.bodyText)
    }

    fun heartbeat(
        identity: NetTransferIdentity,
        liveClipEnabled: Boolean? = null,
        tailscaleIp: String? = null,
    ): AgentHeartbeatReply {
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val cleanTsIp = tailscaleIp?.trim().orEmpty()
        val inventory = if (cleanTsIp.isNotEmpty()) {
            AgentHeartbeatInventory(
                networks = listOf(AgentHeartbeatNetInfo(name = "tailscale0", addresses = listOf(cleanTsIp)))
            )
        } else {
            null
        }
        val bodyBytes = CloudClipboardProtocol.json
            .encodeToString(
                AgentHeartbeatBody(
                    apiVersion = CloudClipboardProtocol.AGENT_API_VERSION,
                    liveClipEnabled = liveClipEnabled,
                    inventory = inventory,
                )
            )
            .toByteArray(StandardCharsets.UTF_8)
        val headers = LinkedHashMap<String, String>()
        headers["Content-Type"] = "application/json; charset=utf-8"
        headers.putAll(CloudClipboardProtocol.buildAgentHeaders(identity, "POST", bodyBytes))
        val resp = request(
            url = "$cleanUrl/api/agent/v1/heartbeat",
            method = "POST",
            headers = headers,
            body = bodyBytes,
        )
        if (resp.statusCode !in 200..299) {
            val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
            throw AgentHttpException(
                resp.statusCode,
                Env.strOr(R.string.clipboard_err_heartbeat_failed, "Heartbeat failed: $detail", detail),
            )
        }
        return runCatching {
            CloudClipboardProtocol.json.decodeFromString<AgentHeartbeatReply>(resp.bodyText)
        }.getOrDefault(AgentHeartbeatReply())
    }

    fun pollKeyboard(
        identity: NetTransferIdentity,
        afterSeq: Long = 0L,
        waitSec: Int = 25,
        gestures: List<String> = listOf("clipboard", "open-url", "paste"),
        textSupported: Boolean = true,
    ): RemoteKeyboardPollResponse {
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val safeWait = waitSec.coerceIn(0, 55)
        val gesturesParam = gestures.joinToString(",") { it.trim() }.ifBlank { "clipboard" }
        val url = "$cleanUrl/api/agent/v1/keyboard/poll?wait=${safeWait}s&after=${afterSeq}&port=0&gestures=$gesturesParam&text=$textSupported"
        val headers = CloudClipboardProtocol.buildAgentHeaders(identity, "GET", ByteArray(0))
        val resp = requestStream(
            url = url,
            method = "GET",
            headers = headers,
            readTimeoutMs = (safeWait + 10) * 1_000,
        )
        if (resp.statusCode !in 200..299) {
            val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
            throw AgentHttpException(
                resp.statusCode,
                Env.strOr(R.string.clipboard_err_keyboard_poll_failed, "Remote input poll failed: $detail", detail),
            )
        }
        val trimmed = resp.bodyText.trim()
        if (trimmed.isEmpty()) return RemoteKeyboardPollResponse()
        return CloudClipboardProtocol.json.decodeFromString<RemoteKeyboardPollResponse>(trimmed)
    }
}

/**
 * Local persistence for the device's `agent.json` identity and cached cloud clipboard history
 * in Android's `noBackupFilesDir` (so private keys never leave the device in backups or layout exports),
 * plus automatic discovery of `/storage/emulated/10/.nettransfer/agent.json`.
 */
object CloudClipboardStore {
    private const val IDENTITY_FILE = "cloud_clipboard_agent.json"
    private const val HISTORY_FILE = "cloud_clipboard_items.json"
    private const val RECEIVE_PREFS_FILE = "remote_keyboard_receive.json"
    private const val MAX_HISTORY = 25

    private val externalIdentityPaths = listOf(
        "/storage/emulated/0/Codes/.nettransfer/agent.json",
        "/storage/emulated/10/Codes/.nettransfer/agent.json",
        "/storage/emulated/0/Documents/.nettransfer/agent.json",
        "/storage/emulated/10/.nettransfer/agent.json",
        "/storage/emulated/0/.nettransfer/agent.json",
        "/storage/emulated/0/Android/data/com.meridian11.books.bentobar/files/cloud_clipboard_agent.json",
        "/storage/emulated/10/Android/data/com.meridian11.books.bentobar/files/cloud_clipboard_agent.json",
    )

    private val externalBackupWritePaths = listOf(
        "/storage/emulated/0/Codes/.nettransfer/agent.json",
        "/storage/emulated/10/Codes/.nettransfer/agent.json",
        "/storage/emulated/0/Android/data/com.meridian11.books.bentobar/files/cloud_clipboard_agent.json",
        "/storage/emulated/10/Android/data/com.meridian11.books.bentobar/files/cloud_clipboard_agent.json",
    )

    private fun primaryIdentityFile(): File? =
        runCatching { File(Env.app.noBackupFilesDir, IDENTITY_FILE) }.getOrNull()

    private fun historyFile(): File? =
        runCatching { File(Env.app.noBackupFilesDir, HISTORY_FILE) }.getOrNull()

    private fun receivePrefsFile(): File? =
        runCatching { File(Env.app.noBackupFilesDir, RECEIVE_PREFS_FILE) }.getOrNull()

    fun loadReceiveEnabled(): Boolean {
        val file = receivePrefsFile() ?: return true
        if (!file.exists() || !file.canRead()) return true
        return runCatching {
            CloudClipboardProtocol.json.decodeFromString<RemoteKeyboardReceivePrefs>(file.readText()).enabled
        }.getOrDefault(true)
    }

    fun saveReceiveEnabled(enabled: Boolean): Boolean {
        val file = receivePrefsFile() ?: return false
        val raw = CloudClipboardProtocol.json.encodeToString(RemoteKeyboardReceivePrefs(enabled))
        return writeAtomicJson(file, raw)
    }

    private fun parseIdentityFile(file: File): NetTransferIdentity? {
        if (!file.exists() || !file.canRead()) return null
        val loaded = runCatching {
            CloudClipboardProtocol.json.decodeFromString<NetTransferIdentity>(file.readText())
        }.getOrNull() ?: return null
        if (!loaded.isRegistered && loaded.sessionCookie.isBlank() && loaded.vpsUrl.isBlank()) {
            return null
        }
        return loaded.copy(
            vpsUrl = loaded.vpsUrl.ifBlank { CloudClipboardProtocol.DEFAULT_VPS_URL }.trimEnd('/'),
            displayName = CloudClipboardProtocol.normalizeDisplayName(loaded.displayName),
        )
    }

    private fun writeAtomicJson(file: File, raw: String): Boolean {
        return runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(raw)
            if (!tmp.renameTo(file)) {
                file.writeText(raw)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun loadIdentity(): NetTransferIdentity = loadIdentityFromFiles(
        primaryFile = primaryIdentityFile(),
        externalFiles = externalIdentityPaths.map { File(it) },
    )

    internal fun loadIdentityFromFiles(
        primaryFile: File?,
        externalFiles: List<File>,
    ): NetTransferIdentity {
        val candidates = buildList {
            primaryFile?.let { add(it to true) }
            externalFiles.forEach { add(it to false) }
        }
        // Pass 1: Registered identity takes strict priority over unregistered vpsUrl placeholders.
        for ((file, isPrimary) in candidates) {
            val parsed = parseIdentityFile(file)
            if (parsed != null && parsed.isRegistered) {
                if (!isPrimary && primaryFile != null) {
                    writeAtomicJson(primaryFile, CloudClipboardProtocol.json.encodeToString(parsed))
                }
                return parsed
            }
        }
        // Pass 2: Fall back to session cookie / custom vpsUrl placeholder.
        for ((file, _) in candidates) {
            val parsed = parseIdentityFile(file)
            if (parsed != null) {
                return parsed
            }
        }
        return NetTransferIdentity(
            vpsUrl = CloudClipboardProtocol.DEFAULT_VPS_URL,
            displayName = CloudClipboardProtocol.normalizeDisplayName(null),
        )
    }

    fun saveIdentity(identity: NetTransferIdentity, clearExternalOnUnregister: Boolean = false) =
        saveIdentityToFiles(
            identity = identity,
            clearExternalOnUnregister = clearExternalOnUnregister,
            primaryFile = primaryIdentityFile(),
            externalWriteFiles = externalBackupWritePaths.mapNotNull { path ->
                val f = File(path)
                val anchor = f.parentFile?.parentFile
                if (anchor != null && anchor.exists()) f else null
            },
            externalClearFiles = externalIdentityPaths.map { File(it) },
        )

    internal fun saveIdentityToFiles(
        identity: NetTransferIdentity,
        clearExternalOnUnregister: Boolean = false,
        primaryFile: File?,
        externalWriteFiles: List<File>,
        externalClearFiles: List<File> = externalWriteFiles,
    ) {
        val normalized = identity.copy(
            vpsUrl = identity.vpsUrl.ifBlank { CloudClipboardProtocol.DEFAULT_VPS_URL }.trim().trimEnd('/'),
            displayName = CloudClipboardProtocol.normalizeDisplayName(identity.displayName),
        )
        val raw = CloudClipboardProtocol.json.encodeToString(normalized)
        primaryFile?.let { writeAtomicJson(it, raw) }
        if (normalized.isRegistered) {
            for (ext in externalWriteFiles) {
                writeAtomicJson(ext, raw)
            }
        } else if (clearExternalOnUnregister) {
            for (ext in externalClearFiles) {
                runCatching { if (ext.exists()) ext.delete() }
            }
        }
    }

    fun importIdentityJson(rawJson: String): NetTransferIdentity {
        val parsed = CloudClipboardProtocol.json.decodeFromString<NetTransferIdentity>(rawJson.trim())
        require(parsed.deviceId.isNotBlank() && parsed.privateKey.isNotBlank()) {
            Env.strOr(R.string.clipboard_err_agent_json_missing_keys, "agent.json is missing deviceId or privateKey.")
        }
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(parsed.vpsUrl.ifBlank { CloudClipboardProtocol.DEFAULT_VPS_URL })
        val normalized = parsed.copy(
            vpsUrl = cleanUrl,
            displayName = CloudClipboardProtocol.normalizeDisplayName(parsed.displayName),
        )
        saveIdentity(normalized)
        return normalized
    }

    fun loadHistory(): List<CloudClipboardEntry> {
        val file = historyFile() ?: return emptyList()
        if (!file.exists() || !file.canRead()) return emptyList()
        return runCatching {
            CloudClipboardProtocol.json.decodeFromString<CloudClipboardListResponse>(file.readText()).items
        }.getOrDefault(emptyList())
    }

    fun saveHistory(items: List<CloudClipboardEntry>) {
        val file = historyFile() ?: return
        val capped = items.take(MAX_HISTORY)
        runCatching {
            file.parentFile?.mkdirs()
            val raw = CloudClipboardProtocol.json.encodeToString(CloudClipboardListResponse(capped))
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(raw)
            tmp.renameTo(file)
        }
    }

    fun mergeEntries(remote: List<CloudClipboardEntry>, local: List<CloudClipboardEntry>): List<CloudClipboardEntry> {
        if (remote.isEmpty()) return local.take(MAX_HISTORY)
        val seenIds = HashSet<String>()
        val seenTexts = HashSet<String>()
        val merged = ArrayList<CloudClipboardEntry>(MAX_HISTORY)
        for (item in remote + local) {
            val idKey = item.id.trim()
            val textKey = if (item.isFile) "file:${item.fileId}:${item.url}:${item.fileName}" else "text:${item.text.trim()}"
            if (idKey.isNotEmpty() && !idKey.startsWith("local-")) {
                if (!seenIds.add(idKey)) continue
            }
            if (!seenTexts.add(textKey)) continue
            merged.add(item)
            if (merged.size >= MAX_HISTORY) break
        }
        return merged
    }
}

// ============================================================================
// Remote Keyboard Mapping Protocol & Key Mapper
// ============================================================================

@Serializable
data class RemoteDeviceNetwork(
    val name: String = "",
    val addresses: List<String> = emptyList(),
    val ipv4: List<String> = emptyList(),
    val ipv6: List<String> = emptyList(),
    val mac: String = "",
)

@Serializable
data class RemoteDeviceInventory(
    val hostname: String = "",
    val os: String = "",
    val arch: String = "",
    val networks: List<RemoteDeviceNetwork> = emptyList(),
)

@Serializable
data class DirectTargetEndpoint(
    val host: String,
    val port: Int = RemoteKeyboardProtocol.DEFAULT_DIRECT_PORT,
) {
    override fun toString(): String = "$host:$port"
}

@Serializable
data class RemoteDeviceSummary(
    val id: String = "",
    val displayName: String = "",
    val tailscaleName: String = "",
    val name: String = "",
    val hostname: String = "",
    val platform: String = "",
    val os: String = "",
    val osVersion: String = "",
    val arch: String = "",
    val agentVersion: String = "",
    val sourceIp: String = "",
    val tailscaleIp: String = "",
    val online: Boolean = false,
    val revoked: Boolean = false,
    val directPort: Int = RemoteKeyboardProtocol.DEFAULT_DIRECT_PORT,
    val keyboardActive: Boolean = false,
    val keyboardSupported: Boolean? = null,
    val lastSeenAt: String = "",
    val inventory: RemoteDeviceInventory = RemoteDeviceInventory(),
) {
    val displayTitle: String
        get() = tailscaleName.trim().ifBlank {
            displayName.trim().ifBlank {
                inventory.hostname.trim().ifBlank {
                    name.trim().ifBlank {
                        hostname.trim().ifBlank {
                            platformLabel
                        }
                    }
                }
            }
        }

    val isDesktopGuiTarget: Boolean
        get() = !revoked && (platformLabel == "Windows" || platformLabel == "macOS")

    val isKeyboardCapable: Boolean
        get() = isDesktopGuiTarget && keyboardSupported != false

    val isKeyboardMenuVisible: Boolean
        get() = online && isKeyboardCapable

    val platformLabel: String
        get() {
            val rawOs = os.ifBlank { inventory.os }
            return when {
                platform.equals("windows", ignoreCase = true) || rawOs.contains("windows", ignoreCase = true) -> "Windows"
                platform.equals("darwin", ignoreCase = true) || rawOs.contains("mac", ignoreCase = true) || rawOs.contains("darwin", ignoreCase = true) -> "macOS"
                platform.equals("linux", ignoreCase = true) || rawOs.contains("linux", ignoreCase = true) -> "Linux"
                platform.equals("android", ignoreCase = true) || rawOs.contains("android", ignoreCase = true) -> "Android"
                else -> rawOs.ifBlank { platform.ifBlank { "PC" } }
            }
        }

    val isMac: Boolean
        get() = platformLabel == "macOS"

    val isDesktopTarget: Boolean
        get() {
            val rawOs = os.ifBlank { inventory.os }
            return !revoked && !platform.equals("android", ignoreCase = true) && !rawOs.contains("android", ignoreCase = true)
        }

    val lanIpv4Addresses: List<String>
        get() = rankedLanIpv4Addresses(RemoteKeyboardProtocol.currentLocalLanSubnets())

    fun rankedLanIpv4Addresses(localSubnets: List<LocalInterfaceSubnet>): List<String> {
        val ranked = LinkedHashMap<String, Int>()
        for (net in inventory.networks) {
            for (raw in (net.ipv4 + net.addresses)) {
                val ip = raw.substringBefore('/').trim()
                if (!RemoteKeyboardProtocol.isUsableLanIpv4(ip)) continue
                val score = RemoteKeyboardProtocol.rankLanIpv4(ip, net.name, localSubnets)
                val prev = ranked[ip]
                if (prev == null || score < prev) {
                    ranked[ip] = score
                }
            }
        }
        return ranked.entries
            .sortedBy { it.value }
            .map { it.key }
    }

    fun tailscaleIpCandidates(): List<String> {
        val out = LinkedHashSet<String>()
        val explicit = tailscaleIp.substringBefore('/').trim()
        if (RemoteKeyboardProtocol.isTailscaleIpv4(explicit)) {
            out.add(explicit)
        }
        for (net in inventory.networks) {
            val lower = net.name.trim().lowercase(Locale.ROOT)
            if (lower.startsWith("tailscale") || lower.startsWith("utun")) {
                for (raw in (net.ipv4 + net.addresses)) {
                    val ip = raw.substringBefore('/').trim()
                    if (RemoteKeyboardProtocol.isTailscaleIpv4(ip)) {
                        out.add(ip)
                    }
                }
            }
        }
        for (net in inventory.networks) {
            for (raw in (net.ipv4 + net.addresses)) {
                val ip = raw.substringBefore('/').trim()
                if (RemoteKeyboardProtocol.isTailscaleIpv4(ip)) {
                    out.add(ip)
                }
            }
        }
        val src = sourceIp.substringBefore('/').trim()
        if (RemoteKeyboardProtocol.isTailscaleIpv4(src)) {
            out.add(src)
        }
        return out.toList()
    }

    fun candidateTailscaleEndpoints(): List<DirectTargetEndpoint> {
        val port = if (directPort in 1..65535) directPort else RemoteKeyboardProtocol.DEFAULT_DIRECT_PORT
        return tailscaleIpCandidates().map { ip -> DirectTargetEndpoint(ip, port) }
    }

    val candidateDirectEndpoints: List<DirectTargetEndpoint>
        get() = candidateDirectEndpointsFor(RemoteKeyboardProtocol.currentLocalLanSubnets())

    fun candidateDirectEndpointsFor(localSubnets: List<LocalInterfaceSubnet>): List<DirectTargetEndpoint> {
        val port = if (directPort in 1..65535) directPort else RemoteKeyboardProtocol.DEFAULT_DIRECT_PORT
        val out = ArrayList<DirectTargetEndpoint>()
        val seen = HashSet<String>()
        for (ip in rankedLanIpv4Addresses(localSubnets)) {
            if (seen.add("$ip:$port")) {
                out.add(DirectTargetEndpoint(ip, port))
            }
        }
        for (tsIp in tailscaleIpCandidates()) {
            if (seen.add("$tsIp:$port")) {
                out.add(DirectTargetEndpoint(tsIp, port))
            }
        }
        val src = sourceIp.trim()
        if (src.isNotEmpty() && !src.startsWith("127.") && seen.add("$src:$port")) {
            out.add(DirectTargetEndpoint(src, port))
        }
        return out
    }
}

data class LocalInterfaceSubnet(
    val ipv4: String,
    val prefixLength: Int,
)

@Serializable
data class RemoteDeviceListResponse(
    val devices: List<RemoteDeviceSummary> = emptyList(),
)

@Serializable
data class RemoteKeyboardEvent(
    val seq: Long = 0L,
    val action: String = "down", // "down" | "up" | "release_all" | "text" | "gesture"
    val vkCode: Int = 0,
    val scanCode: Int = 0,
    val extended: Boolean = false,
    val androidKeyCode: Int = 0,
    val keyName: String = "",
    val metaState: Int = 0,
    val text: String = "",
    val gesture: String = "",
    val sentAtMs: Long = 0L,
)

@Serializable
data class RemoteKeyboardSendRequest(
    val targetDeviceId: String,
    val sourceDeviceId: String = "",
    val sourceName: String = "",
    val directEndpoint: String = "",
    val events: List<RemoteKeyboardEvent> = emptyList(),
)

@Serializable
data class DirectKeyboardPingReply(
    val ok: Boolean = false,
    val type: String = "",
    val deviceId: String = "",
    val directPort: Int = 0,
    val error: String = "",
)

data class DirectTcpResult(
    val ok: Boolean,
    val statusCode: Int = 0,
    val detail: String = "",
)

@Serializable
data class RemoteKeyboardSendResponse(
    val accepted: Int = 0,
    val targetOnline: Boolean = false,
    val targetReceiverReady: Boolean = false,
    val targetSourceIp: String = "",
    val targetLanAddrs: List<String> = emptyList(),
    val targetDirectPort: Int = RemoteKeyboardProtocol.DEFAULT_DIRECT_PORT,
)

@Serializable
data class RemoteInputActivityReply(
    val ok: Boolean = false,
    val deviceId: String = "",
    val platform: String = "",
    val cursorMoveAgeMs: Long = 999_999L,
    val trackpadAgeMs: Long = 999_999L,
    val clickAgeMs: Long = 999_999L,
    val scrollAgeMs: Long = 999_999L,
    val cursorDeltaPx: Int = 0,
    val trackpadGesture: Boolean = false,
    val permissionMode: String = "",
    val error: String = "",
)

object RemoteKeyboardProtocol {
    const val DEFAULT_DIRECT_PORT = 19878
    const val DEFAULT_ACTIVITY_PORT = 19878
    const val COMPANION_ACTIVITY_PORT = 19880
    const val MODE_AUTO = "auto"
    const val MODE_TAILSCALE = "tailscale"
    const val MODE_RELAY = "relay"
    const val MODE_DIRECT = "direct"

    val DEFAULT_EXIT_SHORTCUT = CloudClipboardShortcut(
        ctrl = true,
        alt = true,
        shift = false,
        meta = false,
        keyCode = KeyEvent.KEYCODE_Q,
    )

    val EXIT_SHORTCUT_PRESETS: List<CloudClipboardShortcut> = listOf(
        DEFAULT_EXIT_SHORTCUT,
        CloudClipboardShortcut(ctrl = true, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_ESCAPE),
        CloudClipboardShortcut(ctrl = true, alt = false, shift = true, meta = false, keyCode = KeyEvent.KEYCODE_Q),
        CloudClipboardShortcut(ctrl = true, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_BACKSLASH),
    )

    val DEVICE_ACTIVATION_SHORTCUT_PRESETS: List<CloudClipboardShortcut> = listOf(
        CloudClipboardShortcut(ctrl = false, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_1),
        CloudClipboardShortcut(ctrl = false, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_2),
        CloudClipboardShortcut(ctrl = false, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_3),
        CloudClipboardShortcut(ctrl = true, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_1),
        CloudClipboardShortcut(ctrl = true, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_2),
        CloudClipboardShortcut(ctrl = true, alt = true, shift = false, meta = false, keyCode = KeyEvent.KEYCODE_M),
    )

    private val VIRTUAL_IFACE_PREFIXES = listOf(
        "utun", "tun", "tap", "wg", "docker", "veth", "vmnet", "vbox",
        "bridge", "awdl", "llw", "anpi", "tailscale", "clash", "mihomo", "feth",
        "rmnet", "ccmni", "ppp", "dummy",
    )

    private const val LOCAL_SUBNET_CACHE_TTL_MS = 5_000L
    @Volatile private var cachedLocalSubnetsAtMs: Long = 0L
    @Volatile private var cachedLocalSubnets: List<LocalInterfaceSubnet> = emptyList()

    fun invalidateLocalSubnetCache() {
        cachedLocalSubnetsAtMs = 0L
    }

    fun currentLocalLanSubnets(forceRefresh: Boolean = false): List<LocalInterfaceSubnet> {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedLocalSubnetsAtMs > 0L && now - cachedLocalSubnetsAtMs < LOCAL_SUBNET_CACHE_TTL_MS) {
            return cachedLocalSubnets
        }
        val detected = detectLocalLanSubnets()
        cachedLocalSubnets = detected
        cachedLocalSubnetsAtMs = now
        return detected
    }

    internal fun detectLocalLanSubnets(): List<LocalInterfaceSubnet> {
        return runCatching {
            val out = ArrayList<LocalInterfaceSubnet>()
            val seen = HashSet<String>()
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching emptyList()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                val up = runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)
                if (!up) continue
                val cleanName = iface.name.orEmpty().trim().lowercase(Locale.ROOT)
                if (cleanName.isNotEmpty() && VIRTUAL_IFACE_PREFIXES.any { cleanName.startsWith(it) }) {
                    continue
                }
                for (addr in iface.interfaceAddresses) {
                    val inet = addr.address as? Inet4Address ?: continue
                    val ip = inet.hostAddress ?: continue
                    if (!isUsableLanIpv4(ip)) continue
                    val prefix = addr.networkPrefixLength.toInt().coerceIn(8, 30)
                    if (seen.add("$ip/$prefix")) {
                        out.add(LocalInterfaceSubnet(ip, prefix))
                    }
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun ipv4ToInt(ip: String): Int? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        var acc = 0
        for (i in 0..3) {
            val v = parts[i].toIntOrNull() ?: return null
            if (v !in 0..255) return null
            acc = (acc shl 8) or v
        }
        return acc
    }

    private fun subnetAffinityBonus(candIp: String, localSubnets: List<LocalInterfaceSubnet>): Int {
        if (localSubnets.isEmpty()) return 0
        val candInt = ipv4ToInt(candIp) ?: return 0
        val candA = (candInt ushr 24) and 0xFF
        val candB = (candInt ushr 16) and 0xFF
        var best = 0
        for (local in localSubnets) {
            val localInt = ipv4ToInt(local.ipv4) ?: continue
            val prefix = local.prefixLength.coerceIn(1, 30)
            val mask = (-1) shl (32 - prefix)
            if ((candInt and mask) == (localInt and mask)) {
                return -100
            }
            val localA = (localInt ushr 24) and 0xFF
            val localB = (localInt ushr 16) and 0xFF
            val bonus = when {
                candA == localA && candB == localB -> -50
                candA == 172 && candB in 16..31 && localA == 172 && localB in 16..31 -> -20
                candA == 10 && localA == 10 -> -20
                else -> 0
            }
            if (bonus < best) {
                best = bonus
            }
        }
        return best
    }

    fun isTailscaleIpv4(ip: String): Boolean {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return false
        val octets = IntArray(4)
        for (i in 0..3) {
            val v = parts[i].toIntOrNull() ?: return false
            if (v !in 0..255) return false
            octets[i] = v
        }
        return octets[0] == 100 && octets[1] in 64..127
    }

    fun isUsableLanIpv4(ip: String): Boolean {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return false
        val octets = IntArray(4)
        for (i in 0..3) {
            val v = parts[i].toIntOrNull() ?: return false
            if (v !in 0..255) return false
            octets[i] = v
        }
        val a = octets[0]
        val b = octets[1]
        if (a == 0 || a == 127 || a >= 224) return false
        if (a == 169 && b == 254) return false // IPv4 link-local
        if (a == 198 && (b == 18 || b == 19)) return false // RFC 2544 / proxy fake-IP TUN
        return true
    }

    fun rankLanIpv4(
        ip: String,
        ifaceName: String = "",
        localSubnets: List<LocalInterfaceSubnet> = emptyList(),
    ): Int {
        val parts = ip.trim().split('.')
        val a = parts.getOrNull(0)?.toIntOrNull() ?: 255
        val b = parts.getOrNull(1)?.toIntOrNull() ?: 255
        val subnetRank = when {
            a == 192 && b == 168 -> 0
            a == 10 -> 1
            a == 172 && b in 16..31 -> 2
            a == 100 && b in 64..127 -> 4
            else -> 3
        }
        val cleanIface = ifaceName.trim().lowercase(Locale.ROOT)
        // Tailscale interfaces / 100.64.0.0/10 CGNAT addresses remain high-priority overlay links
        // instead of being penalized +10 behind VM/container virtual bridges.
        val isTailscaleOverlay = (a == 100 && b in 64..127) || cleanIface.startsWith("tailscale")
        val isVirtual = !isTailscaleOverlay &&
            cleanIface.isNotEmpty() &&
            VIRTUAL_IFACE_PREFIXES.any { cleanIface.startsWith(it) }
        val base = if (isVirtual) subnetRank + 10 else subnetRank
        return base + subnetAffinityBonus(ip, localSubnets)
    }

    fun parseDirectEndpoint(raw: String?, defaultPort: Int = DEFAULT_DIRECT_PORT): DirectTargetEndpoint? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim()
        val colon = cleaned.lastIndexOf(':')
        return if (colon > 0 && colon < cleaned.length - 1) {
            val host = cleaned.substring(0, colon).trim().removeSurrounding("[", "]")
            val port = cleaned.substring(colon + 1).trim().toIntOrNull() ?: defaultPort
            if (host.isEmpty() || port !in 1..65535) null else DirectTargetEndpoint(host, port)
        } else {
            if (cleaned.isEmpty()) null else DirectTargetEndpoint(cleaned, defaultPort)
        }
    }
}

/**
 * Maps Android `KeyEvent` codes & hardware scan codes to Windows Virtual-Key (`VK_*`) codes,
 * hardware scan codes, and extended-key flags (`KEYEVENTF_EXTENDEDKEY`) so remote Windows/macOS
 * machines receive exact physical key presses and releases, including modifier combinations.
 */
object RemoteKeyboardKeyMapper {
    data class MappedKey(
        val vkCode: Int,
        val scanCode: Int,
        val extended: Boolean,
        val keyName: String,
    )

    private val TOP_ROW_SCAN_TO_F_INDEX = mapOf(
        158 to 0, // Back -> F1
        172 to 1, // Home/Refresh -> F2
        120 to 2, // Overview/Scale -> F3
        372 to 3, // Fullscreen -> F4
        99 to 4,  // SysRq/Screenshot -> F5
        224 to 5, // BrightnessDown -> F6
        225 to 6, // BrightnessUp -> F7
        228 to 7, // KbdBacklightToggle -> F8
        248 to 8, // MicMute -> F9
        113 to 9, // VolumeMute -> F10
        114 to 10, // VolumeDown -> F11
        115 to 11, // VolumeUp -> F12
    )

    private val TOP_ROW_KEYCODE_TO_F_INDEX = mapOf(
        KeyEvent.KEYCODE_BACK to 0,
        KeyEvent.KEYCODE_HOME to 1,
        KeyEvent.KEYCODE_APP_SWITCH to 2,
        KeyEvent.KEYCODE_SYSRQ to 4,
        KeyEvent.KEYCODE_BRIGHTNESS_DOWN to 5,
        KeyEvent.KEYCODE_BRIGHTNESS_UP to 6,
        KeyEvent.KEYCODE_MUTE to 8,
        KeyEvent.KEYCODE_VOLUME_MUTE to 9,
        KeyEvent.KEYCODE_VOLUME_DOWN to 10,
        KeyEvent.KEYCODE_VOLUME_UP to 11,
    )

    fun mapAndroidKey(keyCode: Int, hardwareScanCode: Int = 0, topRowAsFn: Boolean = false): MappedKey? {
        if (topRowAsFn) {
            val fIndex = TOP_ROW_SCAN_TO_F_INDEX[hardwareScanCode] ?: TOP_ROW_KEYCODE_TO_F_INDEX[keyCode]
            if (fIndex != null) {
                val vk = 0x70 + fIndex
                // Pass 0 so winScanCodeForVk always emits standard Windows F1-F12 scan codes (0x3B..0x58).
                return MappedKey(vk, winScanCodeForVk(vk, 0), false, "F${fIndex + 1}")
            }
        }
        val mapped = when (keyCode) {
            // Letters A..Z -> 0x41..0x5A
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> {
                val offset = keyCode - KeyEvent.KEYCODE_A
                val vk = 0x41 + offset
                val name = ('A'.code + offset).toChar().toString()
                MappedKey(vk, winScanCodeForVk(vk, hardwareScanCode), false, name)
            }
            // Top-row digits 0..9 -> 0x30..0x39
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                val offset = keyCode - KeyEvent.KEYCODE_0
                val vk = 0x30 + offset
                val name = ('0'.code + offset).toChar().toString()
                MappedKey(vk, winScanCodeForVk(vk, hardwareScanCode), false, name)
            }
            // Function keys F1..F12 -> 0x70..0x7B
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> {
                val offset = keyCode - KeyEvent.KEYCODE_F1
                val vk = 0x70 + offset
                MappedKey(vk, winScanCodeForVk(vk, hardwareScanCode), false, "F${offset + 1}")
            }
            // Modifiers
            KeyEvent.KEYCODE_SHIFT_LEFT -> MappedKey(0xA0, 0x2A, false, "LShift")
            KeyEvent.KEYCODE_SHIFT_RIGHT -> MappedKey(0xA1, 0x36, false, "RShift")
            KeyEvent.KEYCODE_CTRL_LEFT -> MappedKey(0xA2, 0x1D, false, "LCtrl")
            KeyEvent.KEYCODE_CTRL_RIGHT -> MappedKey(0xA3, 0x1D, true, "RCtrl")
            KeyEvent.KEYCODE_ALT_LEFT -> MappedKey(0xA4, 0x38, false, "LAlt")
            KeyEvent.KEYCODE_ALT_RIGHT -> MappedKey(0xA5, 0x38, true, "RAlt")
            KeyEvent.KEYCODE_META_LEFT -> MappedKey(0x5B, 0x5B, true, "LWin")
            KeyEvent.KEYCODE_META_RIGHT -> MappedKey(0x5C, 0x5C, true, "RWin")
            KeyEvent.KEYCODE_CAPS_LOCK -> MappedKey(0x14, 0x3A, false, "CapsLock")
            KeyEvent.KEYCODE_NUM_LOCK -> MappedKey(0x90, 0x45, true, "NumLock")
            KeyEvent.KEYCODE_SCROLL_LOCK -> MappedKey(0x91, 0x46, false, "ScrollLock")

            // Editing & Control keys
            KeyEvent.KEYCODE_DEL -> MappedKey(0x08, 0x0E, false, "Backspace")
            KeyEvent.KEYCODE_TAB -> MappedKey(0x09, 0x0F, false, "Tab")
            KeyEvent.KEYCODE_ENTER -> MappedKey(0x0D, 0x1C, false, "Enter")
            KeyEvent.KEYCODE_NUMPAD_ENTER -> MappedKey(0x0D, 0x1C, true, "NumEnter")
            KeyEvent.KEYCODE_ESCAPE -> MappedKey(0x1B, 0x01, false, "Esc")
            KeyEvent.KEYCODE_SPACE -> MappedKey(0x20, 0x39, false, "Space")

            // Navigation cluster (Extended keys on Windows)
            KeyEvent.KEYCODE_PAGE_UP -> MappedKey(0x21, 0x49, true, "PageUp")
            KeyEvent.KEYCODE_PAGE_DOWN -> MappedKey(0x22, 0x51, true, "PageDown")
            KeyEvent.KEYCODE_MOVE_END -> MappedKey(0x23, 0x4F, true, "End")
            KeyEvent.KEYCODE_MOVE_HOME -> MappedKey(0x24, 0x47, true, "Home")
            KeyEvent.KEYCODE_DPAD_LEFT -> MappedKey(0x25, 0x4B, true, "Left")
            KeyEvent.KEYCODE_DPAD_UP -> MappedKey(0x26, 0x48, true, "Up")
            KeyEvent.KEYCODE_DPAD_RIGHT -> MappedKey(0x27, 0x4D, true, "Right")
            KeyEvent.KEYCODE_DPAD_DOWN -> MappedKey(0x28, 0x50, true, "Down")
            KeyEvent.KEYCODE_INSERT -> MappedKey(0x2D, 0x52, true, "Insert")
            KeyEvent.KEYCODE_FORWARD_DEL -> MappedKey(0x2E, 0x53, true, "Delete")
            KeyEvent.KEYCODE_SYSRQ -> MappedKey(0x2C, 0x37, true, "PrintScreen")
            KeyEvent.KEYCODE_BREAK -> MappedKey(0x13, 0x45, false, "Pause")
            KeyEvent.KEYCODE_MENU -> MappedKey(0x5D, 0x5D, true, "Apps")

            // US OEM Punctuation
            KeyEvent.KEYCODE_SEMICOLON -> MappedKey(0xBA, 0x27, false, ";")
            KeyEvent.KEYCODE_EQUALS -> MappedKey(0xBB, 0x0D, false, "=")
            KeyEvent.KEYCODE_COMMA -> MappedKey(0xBC, 0x33, false, ",")
            KeyEvent.KEYCODE_MINUS -> MappedKey(0xBD, 0x0C, false, "-")
            KeyEvent.KEYCODE_PERIOD -> MappedKey(0xBE, 0x34, false, ".")
            KeyEvent.KEYCODE_SLASH -> MappedKey(0xBF, 0x35, false, "/")
            KeyEvent.KEYCODE_GRAVE -> MappedKey(0xC0, 0x29, false, "`")
            KeyEvent.KEYCODE_LEFT_BRACKET -> MappedKey(0xDB, 0x1A, false, "[")
            KeyEvent.KEYCODE_BACKSLASH -> MappedKey(0xDC, 0x2B, false, "\\")
            KeyEvent.KEYCODE_RIGHT_BRACKET -> MappedKey(0xDD, 0x1B, false, "]")
            KeyEvent.KEYCODE_APOSTROPHE -> MappedKey(0xDE, 0x28, false, "'")

            // Numpad
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> {
                val offset = keyCode - KeyEvent.KEYCODE_NUMPAD_0
                val vk = 0x60 + offset
                MappedKey(vk, winScanCodeForVk(vk, hardwareScanCode), false, "Num$offset")
            }
            KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> MappedKey(0x6A, 0x37, false, "Num*")
            KeyEvent.KEYCODE_NUMPAD_ADD -> MappedKey(0x6B, 0x4E, false, "Num+")
            KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> MappedKey(0x6D, 0x4A, false, "Num-")
            KeyEvent.KEYCODE_NUMPAD_DOT -> MappedKey(0x6E, 0x53, false, "Num.")
            KeyEvent.KEYCODE_NUMPAD_DIVIDE -> MappedKey(0x6F, 0x35, true, "Num/")

            // Media / Volume keys
            KeyEvent.KEYCODE_VOLUME_MUTE -> MappedKey(0xAD, 0x20, true, "Mute")
            KeyEvent.KEYCODE_VOLUME_DOWN -> MappedKey(0xAE, 0x2E, true, "VolDown")
            KeyEvent.KEYCODE_VOLUME_UP -> MappedKey(0xAF, 0x30, true, "VolUp")
            KeyEvent.KEYCODE_MEDIA_NEXT -> MappedKey(0xB0, 0x19, true, "NextTrack")
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> MappedKey(0xB1, 0x10, true, "PrevTrack")
            KeyEvent.KEYCODE_MEDIA_STOP -> MappedKey(0xB2, 0x24, true, "MediaStop")
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> MappedKey(0xB3, 0x22, true, "PlayPause")
            else -> null
        }
        return mapped
    }

    private fun winScanCodeForVk(vk: Int, fallbackLinuxScanCode: Int): Int {
        if (fallbackLinuxScanCode in 1..0x7F) return fallbackLinuxScanCode
        return when (vk) {
            0x41 -> 0x1E; 0x42 -> 0x30; 0x43 -> 0x2E; 0x44 -> 0x20; 0x45 -> 0x12
            0x46 -> 0x21; 0x47 -> 0x22; 0x48 -> 0x23; 0x49 -> 0x17; 0x4A -> 0x24
            0x4B -> 0x25; 0x4C -> 0x26; 0x4D -> 0x32; 0x4E -> 0x31; 0x4F -> 0x18
            0x50 -> 0x19; 0x51 -> 0x10; 0x52 -> 0x13; 0x53 -> 0x1F; 0x54 -> 0x14
            0x55 -> 0x16; 0x56 -> 0x2F; 0x57 -> 0x11; 0x58 -> 0x2D; 0x59 -> 0x15
            0x5A -> 0x2C
            0x31 -> 0x02; 0x32 -> 0x03; 0x33 -> 0x04; 0x34 -> 0x05; 0x35 -> 0x06
            0x36 -> 0x07; 0x37 -> 0x08; 0x38 -> 0x09; 0x39 -> 0x0A; 0x30 -> 0x0B
            0x70 -> 0x3B; 0x71 -> 0x3C; 0x72 -> 0x3D; 0x73 -> 0x3E; 0x74 -> 0x3F
            0x75 -> 0x40; 0x76 -> 0x41; 0x77 -> 0x42; 0x78 -> 0x43; 0x79 -> 0x44
            0x7A -> 0x57; 0x7B -> 0x58
            else -> 0
        }
    }

    fun toProtocolEvent(
        event: KeyEvent,
        seq: Long,
        nowMs: Long = System.currentTimeMillis(),
        topRowAsFn: Boolean = false,
    ): RemoteKeyboardEvent? {
        val actionStr = when (event.action) {
            KeyEvent.ACTION_DOWN -> "down"
            KeyEvent.ACTION_UP -> "up"
            else -> return null
        }
        val mapped = mapAndroidKey(event.keyCode, event.scanCode, topRowAsFn = topRowAsFn) ?: return null
        return RemoteKeyboardEvent(
            seq = seq,
            action = actionStr,
            vkCode = mapped.vkCode,
            scanCode = mapped.scanCode,
            extended = mapped.extended,
            androidKeyCode = event.keyCode,
            keyName = mapped.keyName,
            metaState = event.metaState,
            sentAtMs = nowMs,
        )
    }

    fun createReleaseAllEvent(seq: Long, nowMs: Long = System.currentTimeMillis()): RemoteKeyboardEvent =
        RemoteKeyboardEvent(
            seq = seq,
            action = "release_all",
            keyName = "ReleaseAll",
            sentAtMs = nowMs,
        )

    fun createGestureEvent(seq: Long, gesture: String, nowMs: Long = System.currentTimeMillis()): RemoteKeyboardEvent =
        RemoteKeyboardEvent(
            seq = seq,
            action = "gesture",
            gesture = gesture,
            keyName = "Gesture:$gesture",
            sentAtMs = nowMs,
        )
}

/**
 * Network transport for Remote Keyboard Mapping:
 * - Fetches registered devices from `GET /api/agent/v1/devices` (with fallback to `GET /api/devices`)
 * - Sends keyboard batches over direct P2P / LAN UDP & HTTP (`19878`) and/or VPS relay (`POST /api/agent/v1/keyboard/send`)
 */
object RemoteKeyboardClient {
    private const val DIRECT_PROBE_TIMEOUT_MS = 450
    private const val DIRECT_TCP_CONNECT_TIMEOUT_MS = 600
    private const val DIRECT_TCP_READ_TIMEOUT_MS = 1_200
    private const val RELAY_CONNECT_TIMEOUT_MS = 4_000
    private const val RELAY_READ_TIMEOUT_MS = 6_000

    private val directTcpConnection = CloudClipboardClient.PersistentHttpConnection(
        connectTimeoutMs = DIRECT_TCP_CONNECT_TIMEOUT_MS,
        readTimeoutMs = DIRECT_TCP_READ_TIMEOUT_MS,
        splitTlsFirstByte = false,
    )
    private val relayConnection = CloudClipboardClient.PersistentHttpConnection(
        connectTimeoutMs = RELAY_CONNECT_TIMEOUT_MS,
        readTimeoutMs = RELAY_READ_TIMEOUT_MS,
        splitTlsFirstByte = true,
    )

    fun closeConnections() {
        directTcpConnection.close()
        relayConnection.close()
    }

    @Volatile
    private var udpSocket: DatagramSocket? = null

    private fun ensureUdpSocket(): DatagramSocket {
        val existing = udpSocket
        if (existing != null && !existing.isClosed) return existing
        synchronized(this) {
            val again = udpSocket
            if (again != null && !again.isClosed) return again
            val created = DatagramSocket()
            udpSocket = created
            return created
        }
    }

    fun fetchDevices(identity: NetTransferIdentity): List<RemoteDeviceSummary> {
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val emptyBody = ByteArray(0)

        if (identity.isRegistered) {
            val agentHeaders = CloudClipboardProtocol.buildAgentHeaders(identity, "GET", emptyBody)
            val resp = CloudClipboardClient.request(
                url = "$cleanUrl/api/agent/v1/devices",
                method = "GET",
                headers = agentHeaders,
                body = null,
            )
            if (resp.statusCode in 200..299) {
                return parseDevicesPayload(resp.bodyText, identity.deviceId)
            }
            if (resp.statusCode != 404 && resp.statusCode != 405) {
                val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
                throw IllegalStateException(
                    Env.strOr(R.string.clipboard_err_fetch_devices_failed, "Failed to fetch device list: $detail", detail)
                )
            }
        }

        val panelHeaders = LinkedHashMap<String, String>()
        if (identity.isRegistered) {
            panelHeaders.putAll(CloudClipboardProtocol.buildAgentHeaders(identity, "GET", emptyBody))
        } else {
            val cookie = CloudClipboardProtocol.normalizeSessionCookie(identity.sessionCookie)
            if (cookie.isNotEmpty()) panelHeaders["Cookie"] = cookie
        }
        val panelResp = CloudClipboardClient.request(
            url = "$cleanUrl/api/devices",
            method = "GET",
            headers = panelHeaders,
            body = null,
        )
        if (panelResp.statusCode in 200..299) {
            return parseDevicesPayload(panelResp.bodyText, identity.deviceId)
        }
        val detail = CloudClipboardProtocol.readErrorDetail(panelResp.bodyText, panelResp.statusCode, panelResp.reasonPhrase)
        throw IllegalStateException(
            Env.strOr(R.string.clipboard_err_fetch_devices_failed, "Failed to fetch device list: $detail", detail)
        )
    }

    internal fun parseDevicesPayload(bodyText: String, selfDeviceId: String = ""): List<RemoteDeviceSummary> {
        val trimmed = bodyText.trim()
        if (trimmed.isEmpty()) return emptyList()
        val rawList: List<RemoteDeviceSummary> = when {
            trimmed.startsWith("[") -> runCatching {
                CloudClipboardProtocol.json.decodeFromString<List<RemoteDeviceSummary>>(trimmed)
            }.getOrDefault(emptyList())
            else -> runCatching {
                CloudClipboardProtocol.json.decodeFromString<RemoteDeviceListResponse>(trimmed).devices
            }.getOrDefault(emptyList())
        }
        return rawList
            .filter { !it.revoked && it.id.isNotBlank() && it.id != selfDeviceId }
            .sortedWith(
                compareByDescending<RemoteDeviceSummary> { it.isKeyboardCapable }
                    .thenByDescending { it.online }
                    .thenByDescending { it.keyboardActive }
                    .thenBy { it.displayTitle.lowercase(Locale.ROOT) }
            )
    }

    fun probeBestDirectEndpoint(
        candidates: List<DirectTargetEndpoint>,
        executor: ExecutorService,
        expectedDeviceId: String = "",
        timeoutMs: Int = DIRECT_PROBE_TIMEOUT_MS,
        probeFn: (DirectTargetEndpoint) -> Boolean = { ep ->
            probeDirectTcpEndpoint(ep, timeoutMs = timeoutMs, expectedDeviceId = expectedDeviceId)
        },
    ): DirectTargetEndpoint? {
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) {
            return candidates[0].takeIf { probeFn(it) }
        }
        val futures: List<Future<Boolean>> = candidates.map { ep ->
            executor.submit(Callable {
                runCatching { probeFn(ep) }.getOrDefault(false)
            })
        }
        // Preserve candidate priority order while running probes in parallel so a higher-priority
        // dead IP caps total wait at ~timeoutMs instead of stalling N*timeoutMs.
        val waitBudgetMs = (timeoutMs + 150).toLong()
        for ((idx, ep) in candidates.withIndex()) {
            val ok = runCatching {
                futures[idx].get(waitBudgetMs, TimeUnit.MILLISECONDS)
            }.getOrDefault(false)
            if (ok) {
                for (j in (idx + 1) until futures.size) {
                    futures[j].cancel(true)
                }
                return ep
            }
        }
        return null
    }

    fun probeDirectTcpEndpoint(
        endpoint: DirectTargetEndpoint,
        timeoutMs: Int = DIRECT_PROBE_TIMEOUT_MS,
        expectedDeviceId: String = "",
    ): Boolean {
        return try {
            val resp = CloudClipboardClient.requestStream(
                url = "http://${endpoint.host}:${endpoint.port}/api/keyboard/ping",
                method = "GET",
                splitTlsFirstByte = false,
                connectTimeoutMs = timeoutMs,
                readTimeoutMs = timeoutMs,
            )
            if (resp.statusCode !in 200..299) return false
            val expected = expectedDeviceId.trim()
            if (expected.isEmpty()) return true
            val reply = runCatching {
                CloudClipboardProtocol.json.decodeFromString<DirectKeyboardPingReply>(resp.bodyText)
            }.getOrNull()
            val reportedId = reply?.deviceId?.trim().orEmpty()
            reportedId.isEmpty() || reportedId == expected
        } catch (_: Exception) {
            false
        }
    }

    fun sendDirectTcpWithStatus(endpoint: DirectTargetEndpoint, payloadBytes: ByteArray): DirectTcpResult {
        return try {
            val resp = directTcpConnection.postJson(
                url = "http://${endpoint.host}:${endpoint.port}/api/keyboard/direct",
                bodyBytes = payloadBytes,
                headersFactory = {
                    mapOf("Content-Type" to "application/json; charset=utf-8")
                },
            )
            if (resp.statusCode in 200..299) {
                DirectTcpResult(ok = true, statusCode = resp.statusCode)
            } else {
                val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
                DirectTcpResult(ok = false, statusCode = resp.statusCode, detail = detail)
            }
        } catch (e: Exception) {
            DirectTcpResult(
                ok = false,
                statusCode = 0,
                detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName,
            )
        }
    }

    fun sendDirectTcp(endpoint: DirectTargetEndpoint, payloadBytes: ByteArray): Boolean =
        sendDirectTcpWithStatus(endpoint, payloadBytes).ok

    fun sendDirectUdp(endpoint: DirectTargetEndpoint, payloadBytes: ByteArray): Boolean {
        if (payloadBytes.isEmpty() || payloadBytes.size > 60_000) return false
        return try {
            val sock = ensureUdpSocket()
            val addr = InetSocketAddress(endpoint.host, endpoint.port)
            val pkt = DatagramPacket(payloadBytes, payloadBytes.size, addr.address, addr.port)
            sock.send(pkt)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun sendDirectUdpWithAck(
        endpoint: DirectTargetEndpoint,
        payloadBytes: ByteArray,
        timeoutMs: Int = 250,
    ): Boolean {
        if (payloadBytes.isEmpty() || payloadBytes.size > 60_000) return false
        val sock = DatagramSocket()
        return try {
            sock.soTimeout = timeoutMs
            val addr = InetSocketAddress(endpoint.host, endpoint.port)
            val pkt = DatagramPacket(payloadBytes, payloadBytes.size, addr.address, addr.port)
            sock.send(pkt)
            val buf = ByteArray(1024)
            val replyPkt = DatagramPacket(buf, buf.size)
            sock.receive(replyPkt)
            val body = String(replyPkt.data, replyPkt.offset, replyPkt.length, StandardCharsets.UTF_8)
            val reply = runCatching {
                CloudClipboardProtocol.json.decodeFromString<DirectKeyboardPingReply>(body)
            }.getOrNull()
            reply?.ok == true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { sock.close() }
        }
    }

    fun sendRelay(
        identity: NetTransferIdentity,
        request: RemoteKeyboardSendRequest,
    ): RemoteKeyboardSendResponse {
        val cleanUrl = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val bodyBytes = CloudClipboardProtocol.json.encodeToString(request).toByteArray(StandardCharsets.UTF_8)

        if (identity.isRegistered) {
            val resp = relayConnection.postJson(
                url = "$cleanUrl/api/agent/v1/keyboard/send",
                bodyBytes = bodyBytes,
                headersFactory = {
                    val headers = LinkedHashMap<String, String>()
                    headers["Content-Type"] = "application/json; charset=utf-8"
                    headers.putAll(CloudClipboardProtocol.buildAgentHeaders(identity, "POST", bodyBytes))
                    headers
                },
            )
            if (resp.statusCode in 200..299) {
                return runCatching {
                    CloudClipboardProtocol.json.decodeFromString<RemoteKeyboardSendResponse>(resp.bodyText)
                }.getOrDefault(RemoteKeyboardSendResponse(accepted = request.events.size, targetOnline = true))
            }
            val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
            throw IllegalStateException(
                Env.strOr(R.string.clipboard_err_vps_relay_failed, "VPS relay failed: $detail", detail)
            )
        }

        val panelResp = relayConnection.postJson(
            url = "$cleanUrl/api/keyboard/send",
            bodyBytes = bodyBytes,
            headersFactory = {
                val panelHeaders = LinkedHashMap<String, String>()
                panelHeaders["Content-Type"] = "application/json; charset=utf-8"
                val cookie = CloudClipboardProtocol.normalizeSessionCookie(identity.sessionCookie)
                if (cookie.isNotEmpty()) panelHeaders["Cookie"] = cookie
                panelHeaders
            },
        )
        if (panelResp.statusCode in 200..299) {
            return runCatching {
                CloudClipboardProtocol.json.decodeFromString<RemoteKeyboardSendResponse>(panelResp.bodyText)
            }.getOrDefault(RemoteKeyboardSendResponse(accepted = request.events.size, targetOnline = true))
        }
        val detail = CloudClipboardProtocol.readErrorDetail(panelResp.bodyText, panelResp.statusCode, panelResp.reasonPhrase)
        throw IllegalStateException(
            Env.strOr(R.string.clipboard_err_vps_relay_failed, "VPS relay failed: $detail", detail)
        )
    }

    fun fetchDirectActivity(
        host: String,
        port: Int = RemoteKeyboardProtocol.DEFAULT_ACTIVITY_PORT,
        timeoutMs: Int = 300,
    ): RemoteInputActivityReply? {
        return try {
            val resp = CloudClipboardClient.requestStream(
                url = "http://$host:$port/api/input/activity",
                method = "GET",
                splitTlsFirstByte = false,
                connectTimeoutMs = timeoutMs,
                readTimeoutMs = timeoutMs,
            )
            if (resp.statusCode !in 200..299) return null
            val parsed = runCatching {
                CloudClipboardProtocol.json.decodeFromString<RemoteInputActivityReply>(resp.bodyText)
            }.getOrNull() ?: return null
            if (parsed.ok) parsed else null
        } catch (_: Exception) {
            null
        }
    }
}
// ============================================================================
// Debian VM Tailscale Keyboard Bridge Client (HTTP/1.1 Keep-Alive on port 19879)
// ============================================================================

@Serializable
data class VmKeyboardBridgeHealthResponse(
    val ok: Boolean = false,
    val port: Int = 0,
    val tailscalePeers: Int = 0,
    val poolSize: Int = 0,
    val identityReady: Boolean = false,
    val selfDeviceId: String = "",
    val selfDisplayName: String = "",
    val selfTailscaleIp: String = "",
    val vpsUrl: String = "",
)

@Serializable
data class VmKeyboardBridgeDevicesResponse(
    val ok: Boolean = false,
    val selfDeviceId: String = "",
    val selfDisplayName: String = "",
    val devices: List<RemoteDeviceSummary> = emptyList(),
    val error: String = "",
)

@Serializable
data class VmKeyboardBridgeRelayResponse(
    val ok: Boolean = false,
    val accepted: Int = 0,
    val targetOnline: Boolean = false,
    val queued: Int = 0,
    val error: String = "",
)

data class VmKeyboardBridgeDevicesResult(
    val bridgeHost: String,
    val selfDeviceId: String,
    val selfDisplayName: String,
    val devices: List<RemoteDeviceSummary>,
)

@Serializable
data class VmKeyboardBridgePingRequest(
    val host: String,
    val port: Int = RemoteKeyboardProtocol.DEFAULT_DIRECT_PORT,
    val expectedDeviceId: String = "",
)

@Serializable
data class VmKeyboardBridgePingResponse(
    val ok: Boolean = false,
    val host: String = "",
    val port: Int = RemoteKeyboardProtocol.DEFAULT_DIRECT_PORT,
    val deviceId: String = "",
    val rttMs: Double = 0.0,
    val via: String = "tailscale",
    val direct: Boolean = false,
    val relay: String = "",
    val error: String = "",
)

@Serializable
data class VmKeyboardBridgeForwardRequest(
    val host: String,
    val port: Int = RemoteKeyboardProtocol.DEFAULT_DIRECT_PORT,
    val payload: String,
)

@Serializable
data class VmKeyboardBridgeForwardResponse(
    val ok: Boolean = false,
    val accepted: Int = 0,
    val lastSeq: Int = 0,
    val rttMs: Double = 0.0,
    val error: String = "",
)

@Serializable
data class VmBridgeActivityTarget(
    val deviceId: String,
    val host: String,
    val port: Int = RemoteKeyboardProtocol.DEFAULT_ACTIVITY_PORT,
    val fallbackPort: Int = RemoteKeyboardProtocol.COMPANION_ACTIVITY_PORT,
)

@Serializable
data class VmBridgeActivityRequest(
    val targets: List<VmBridgeActivityTarget>,
    val timeoutMs: Int = 350,
)

@Serializable
data class VmBridgeActivityItem(
    val deviceId: String = "",
    val host: String = "",
    val port: Int = 0,
    val ok: Boolean = false,
    val rttMs: Int = 0,
    val cursorMoveAgeMs: Long = 999_999L,
    val trackpadAgeMs: Long = 999_999L,
    val clickAgeMs: Long = 999_999L,
    val scrollAgeMs: Long = 999_999L,
    val cursorDeltaPx: Int = 0,
    val trackpadGesture: Boolean = false,
    val permissionMode: String = "",
    val error: String = "",
)

@Serializable
data class VmBridgeActivityResponse(
    val ok: Boolean = false,
    val results: List<VmBridgeActivityItem> = emptyList(),
    val error: String = "",
)

data class VerifiedTailscaleBridge(
    val bridgeHost: String,
    val bridgePort: Int = VmKeyboardBridgeClient.BRIDGE_PORT,
    val targetEndpoint: DirectTargetEndpoint,
    val direct: Boolean = false,
    val relay: String = "",
    val rttMs: Int = 0,
)

data class TailscaleBridgeForwardResult(
    val ok: Boolean,
    val accepted: Int = 0,
    val rttMs: Int = 0,
    val detail: String = "",
)

sealed interface TailscaleBridgeProbeOutcome {
    data class Connected(val bridge: VerifiedTailscaleBridge) : TailscaleBridgeProbeOutcome
    data class BridgeUnreachable(val triedHosts: List<String>) : TailscaleBridgeProbeOutcome
    data class TargetUnreachable(
        val bridgeHost: String,
        val endpoint: DirectTargetEndpoint,
        val detail: String,
    ) : TailscaleBridgeProbeOutcome
}

object VmKeyboardBridgeClient {
    const val BRIDGE_PORT = 19879
    private const val BRIDGE_HEALTH_CONNECT_MS = 280
    private const val BRIDGE_HEALTH_READ_MS = 500
    private const val BRIDGE_CONNECT_TIMEOUT_MS = 450
    private const val BRIDGE_READ_TIMEOUT_MS = 2_800

    val DEFAULT_BRIDGE_HOSTS: List<String> = listOf(
        "127.0.0.1",
        "10.192.190.115",
        "10.192.190.62",
        "localhost",
    )

    @Volatile
    private var cachedBridgeHost: String? = null

    private val persistentBridgeConnection = CloudClipboardClient.PersistentHttpConnection(
        connectTimeoutMs = BRIDGE_CONNECT_TIMEOUT_MS,
        readTimeoutMs = BRIDGE_READ_TIMEOUT_MS,
        splitTlsFirstByte = false,
        maxIdleMs = 60_000L,
    )

    private val persistentActivityBridgeConnection = CloudClipboardClient.PersistentHttpConnection(
        connectTimeoutMs = 300,
        readTimeoutMs = 900,
        splitTlsFirstByte = false,
        maxIdleMs = 60_000L,
    )

    fun closeConnections() {
        persistentBridgeConnection.close()
        persistentActivityBridgeConnection.close()
    }

    internal fun candidateBridgeHosts(preferredHosts: List<String> = DEFAULT_BRIDGE_HOSTS): List<String> {
        val out = LinkedHashSet<String>()
        cachedBridgeHost?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        for (h in preferredHosts) {
            val clean = h.trim()
            if (clean.isNotEmpty()) out.add(clean)
        }
        return out.toList()
    }

    internal fun isBridgeHealthy(host: String, port: Int = BRIDGE_PORT): Boolean {
        return try {
            val resp = CloudClipboardClient.requestStream(
                url = "http://$host:$port/health",
                method = "GET",
                splitTlsFirstByte = false,
                connectTimeoutMs = BRIDGE_HEALTH_CONNECT_MS,
                readTimeoutMs = BRIDGE_HEALTH_READ_MS,
            )
            if (resp.statusCode !in 200..299) return false
            runCatching {
                CloudClipboardProtocol.json.decodeFromString<VmKeyboardBridgeHealthResponse>(resp.bodyText).ok
            }.getOrDefault(false)
        } catch (_: Exception) {
            false
        }
    }

    fun discoverBridgeHost(
        executor: ExecutorService,
        bridgePort: Int = BRIDGE_PORT,
        hosts: List<String> = candidateBridgeHosts(),
    ): String? {
        if (hosts.isEmpty()) return null
        val cached = cachedBridgeHost?.takeIf { it in hosts }
        if (cached != null && isBridgeHealthy(cached, bridgePort)) {
            return cached
        }
        val futures = hosts.map { host ->
            executor.submit(Callable {
                runCatching { isBridgeHealthy(host, bridgePort) }.getOrDefault(false)
            })
        }
        val waitBudgetMs = (BRIDGE_HEALTH_CONNECT_MS + BRIDGE_HEALTH_READ_MS + 100).toLong()
        for ((idx, host) in hosts.withIndex()) {
            val ok = runCatching { futures[idx].get(waitBudgetMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            if (ok) {
                for (j in (idx + 1) until futures.size) {
                    futures[j].cancel(true)
                }
                cachedBridgeHost = host
                return host
            }
        }
        cachedBridgeHost = null
        return null
    }

    fun pingTargetOverBridge(
        bridgeHost: String,
        bridgePort: Int = BRIDGE_PORT,
        target: DirectTargetEndpoint,
        expectedDeviceId: String = "",
    ): VmKeyboardBridgePingResponse {
        val reqObj = VmKeyboardBridgePingRequest(
            host = target.host,
            port = target.port,
            expectedDeviceId = expectedDeviceId,
        )
        val reqBytes = CloudClipboardProtocol.json.encodeToString(reqObj).toByteArray(StandardCharsets.UTF_8)
        val startedNs = System.nanoTime()
        return try {
            val resp = persistentBridgeConnection.postJson(
                url = "http://$bridgeHost:$bridgePort/keyboard/ping",
                bodyBytes = reqBytes,
                headersFactory = {
                    mapOf("Content-Type" to "application/json; charset=utf-8")
                },
            )
            val fallbackRtt = ((System.nanoTime() - startedNs) / 1_000_000.0).coerceAtLeast(1.0)
            if (resp.statusCode !in 200..299) {
                val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
                return VmKeyboardBridgePingResponse(
                    ok = false,
                    host = target.host,
                    port = target.port,
                    rttMs = fallbackRtt,
                    error = detail,
                )
            }
            val parsed = runCatching {
                CloudClipboardProtocol.json.decodeFromString<VmKeyboardBridgePingResponse>(resp.bodyText)
            }.getOrNull()
            if (parsed == null) {
                VmKeyboardBridgePingResponse(
                    ok = false,
                    host = target.host,
                    port = target.port,
                    rttMs = fallbackRtt,
                    error = "invalid bridge ping JSON",
                )
            } else {
                parsed.copy(rttMs = if (parsed.rttMs > 0.0) parsed.rttMs else fallbackRtt)
            }
        } catch (e: Exception) {
            VmKeyboardBridgePingResponse(
                ok = false,
                host = target.host,
                port = target.port,
                error = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName,
            )
        }
    }

    fun probeTailscaleCandidates(
        candidates: List<DirectTargetEndpoint>,
        executor: ExecutorService,
        expectedDeviceId: String = "",
        bridgePort: Int = BRIDGE_PORT,
        bridgeHosts: List<String> = candidateBridgeHosts(),
    ): TailscaleBridgeProbeOutcome {
        val discoveredHost = discoverBridgeHost(executor = executor, bridgePort = bridgePort, hosts = bridgeHosts)
            ?: return TailscaleBridgeProbeOutcome.BridgeUnreachable(bridgeHosts)

        var lastTarget = candidates.first()
        var lastError = Env.strOr(R.string.clipboard_err_target_no_response, "Target did not respond")
        for (ep in candidates) {
            lastTarget = ep
            val pingRes = pingTargetOverBridge(
                bridgeHost = discoveredHost,
                bridgePort = bridgePort,
                target = ep,
                expectedDeviceId = expectedDeviceId,
            )
            if (pingRes.ok) {
                val rtt = pingRes.rttMs.toInt().coerceAtLeast(1)
                return TailscaleBridgeProbeOutcome.Connected(
                    VerifiedTailscaleBridge(
                        bridgeHost = discoveredHost,
                        bridgePort = bridgePort,
                        targetEndpoint = ep,
                        direct = pingRes.direct,
                        relay = pingRes.relay,
                        rttMs = rtt,
                    )
                )
            }
            if (pingRes.error.isNotBlank()) {
                lastError = pingRes.error
            }
        }
        return TailscaleBridgeProbeOutcome.TargetUnreachable(
            bridgeHost = discoveredHost,
            endpoint = lastTarget,
            detail = lastError,
        )
    }

    fun sendForwardOverBridge(
        bridge: VerifiedTailscaleBridge,
        payloadJson: String,
    ): TailscaleBridgeForwardResult {
        val reqObj = VmKeyboardBridgeForwardRequest(
            host = bridge.targetEndpoint.host,
            port = bridge.targetEndpoint.port,
            payload = payloadJson,
        )
        val reqBytes = CloudClipboardProtocol.json.encodeToString(reqObj).toByteArray(StandardCharsets.UTF_8)
        val startedNs = System.nanoTime()
        return try {
            val resp = persistentBridgeConnection.postJson(
                url = "http://${bridge.bridgeHost}:${bridge.bridgePort}/keyboard/forward",
                bodyBytes = reqBytes,
                headersFactory = {
                    mapOf("Content-Type" to "application/json; charset=utf-8")
                },
            )
            val measuredRtt = ((System.nanoTime() - startedNs) / 1_000_000.0).toInt().coerceAtLeast(1)
            if (resp.statusCode !in 200..299) {
                val detail = CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
                return TailscaleBridgeForwardResult(ok = false, rttMs = measuredRtt, detail = detail)
            }
            val parsed = runCatching {
                CloudClipboardProtocol.json.decodeFromString<VmKeyboardBridgeForwardResponse>(resp.bodyText)
            }.getOrNull()
            if (parsed == null) {
                TailscaleBridgeForwardResult(ok = false, rttMs = measuredRtt, detail = "invalid bridge forward JSON")
            } else if (!parsed.ok) {
                TailscaleBridgeForwardResult(
                    ok = false,
                    rttMs = parsed.rttMs.toInt().takeIf { it > 0 } ?: measuredRtt,
                    detail = parsed.error.ifBlank { "bridge forward failed" },
                )
            } else {
                TailscaleBridgeForwardResult(
                    ok = true,
                    accepted = parsed.accepted,
                    rttMs = parsed.rttMs.toInt().takeIf { it > 0 } ?: measuredRtt,
                )
            }
        } catch (e: Exception) {
            TailscaleBridgeForwardResult(
                ok = false,
                detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName,
            )
        }
    }

    fun fetchBridgeHealth(host: String, port: Int = BRIDGE_PORT): VmKeyboardBridgeHealthResponse? {
        return try {
            val resp = CloudClipboardClient.requestStream(
                url = "http://$host:$port/health",
                method = "GET",
                splitTlsFirstByte = false,
                connectTimeoutMs = BRIDGE_HEALTH_CONNECT_MS,
                readTimeoutMs = BRIDGE_HEALTH_READ_MS,
            )
            if (resp.statusCode !in 200..299) return null
            CloudClipboardProtocol.json.decodeFromString<VmKeyboardBridgeHealthResponse>(resp.bodyText)
        } catch (_: Exception) {
            null
        }
    }

    fun fetchDevicesViaBridge(
        executor: ExecutorService? = null,
        bridgePort: Int = BRIDGE_PORT,
        bridgeHosts: List<String> = candidateBridgeHosts(),
    ): VmKeyboardBridgeDevicesResult {
        val discoveredHost = if (executor != null) {
            discoverBridgeHost(executor = executor, bridgePort = bridgePort, hosts = bridgeHosts)
        } else {
            bridgeHosts.firstOrNull { isBridgeHealthy(it, bridgePort) }?.also { cachedBridgeHost = it }
        } ?: throw IllegalStateException(
            Env.strOr(R.string.clipboard_err_vm_bridge_unreachable, "Local VM bridge unreachable")
        )

        val resp = CloudClipboardClient.requestStream(
            url = "http://$discoveredHost:$bridgePort/keyboard/devices",
            method = "GET",
            splitTlsFirstByte = false,
            connectTimeoutMs = 1_500,
            readTimeoutMs = 6_000,
        )
        val parsed = runCatching {
            CloudClipboardProtocol.json.decodeFromString<VmKeyboardBridgeDevicesResponse>(resp.bodyText)
        }.getOrNull()
        if (resp.statusCode !in 200..299 || parsed == null || !parsed.ok) {
            val detail = parsed?.error?.takeIf { it.isNotBlank() }
                ?: CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
            throw IllegalStateException(
                Env.strOr(
                    R.string.clipboard_err_vm_bridge_devices_failed,
                    "VM bridge failed to fetch devices: $detail",
                    detail,
                )
            )
        }
        val filtered = parsed.devices
            .filter { !it.revoked && it.id.isNotBlank() && it.id != parsed.selfDeviceId }
            .sortedWith(
                compareByDescending<RemoteDeviceSummary> { it.isKeyboardCapable }
                    .thenByDescending { it.online }
                    .thenByDescending { it.keyboardActive }
                    .thenBy { it.displayTitle.lowercase(Locale.ROOT) }
            )
        return VmKeyboardBridgeDevicesResult(
            bridgeHost = discoveredHost,
            selfDeviceId = parsed.selfDeviceId,
            selfDisplayName = parsed.selfDisplayName.ifBlank { "googlebook" },
            devices = filtered,
        )
    }

    fun sendRelayViaBridge(
        request: RemoteKeyboardSendRequest,
        executor: ExecutorService? = null,
        bridgePort: Int = BRIDGE_PORT,
        bridgeHosts: List<String> = candidateBridgeHosts(),
    ): RemoteKeyboardSendResponse {
        val discoveredHost = cachedBridgeHost?.takeIf { it in bridgeHosts }
            ?: if (executor != null) {
                discoverBridgeHost(executor = executor, bridgePort = bridgePort, hosts = bridgeHosts)
            } else {
                bridgeHosts.firstOrNull { isBridgeHealthy(it, bridgePort) }?.also { cachedBridgeHost = it }
            }
            ?: throw IllegalStateException(
                Env.strOr(R.string.clipboard_err_vm_bridge_unreachable, "Local VM bridge unreachable")
            )

        val bodyBytes = CloudClipboardProtocol.json.encodeToString(request).toByteArray(StandardCharsets.UTF_8)
        val resp = persistentBridgeConnection.postJson(
            url = "http://$discoveredHost:$bridgePort/keyboard/relay",
            bodyBytes = bodyBytes,
            headersFactory = {
                mapOf("Content-Type" to "application/json; charset=utf-8")
            },
        )
        val parsed = runCatching {
            CloudClipboardProtocol.json.decodeFromString<VmKeyboardBridgeRelayResponse>(resp.bodyText)
        }.getOrNull()
        if (resp.statusCode !in 200..299 || parsed == null || !parsed.ok) {
            if (resp.statusCode == 0 || resp.statusCode >= 502) {
                cachedBridgeHost = null
            }
            val detail = parsed?.error?.takeIf { it.isNotBlank() }
                ?: CloudClipboardProtocol.readErrorDetail(resp.bodyText, resp.statusCode, resp.reasonPhrase)
            throw IllegalStateException(
                Env.strOr(
                    R.string.clipboard_err_vm_bridge_relay_failed,
                    "VM bridge relay failed: $detail",
                    detail,
                )
            )
        }
        return RemoteKeyboardSendResponse(
            accepted = parsed.accepted.takeIf { it > 0 } ?: request.events.size,
            targetOnline = parsed.targetOnline,
        )
    }

    fun fetchActivityBatchViaBridge(
        targets: List<VmBridgeActivityTarget>,
        timeoutMs: Int = 350,
        executor: ExecutorService? = null,
        bridgePort: Int = BRIDGE_PORT,
        bridgeHosts: List<String> = candidateBridgeHosts(),
    ): VmBridgeActivityResponse? {
        if (targets.isEmpty()) return null
        val discoveredHost = cachedBridgeHost?.takeIf { it in bridgeHosts }
            ?: if (executor != null) {
                discoverBridgeHost(executor = executor, bridgePort = bridgePort, hosts = bridgeHosts)
            } else {
                bridgeHosts.firstOrNull { isBridgeHealthy(it, bridgePort) }?.also { cachedBridgeHost = it }
            }
            ?: return null

        val reqBytes = CloudClipboardProtocol.json
            .encodeToString(VmBridgeActivityRequest(targets = targets, timeoutMs = timeoutMs))
            .toByteArray(StandardCharsets.UTF_8)
        return try {
            val resp = persistentActivityBridgeConnection.postJson(
                url = "http://$discoveredHost:$bridgePort/keyboard/activity",
                bodyBytes = reqBytes,
                headersFactory = {
                    mapOf("Content-Type" to "application/json; charset=utf-8")
                },
            )
            if (resp.statusCode !in 200..299) {
                if (resp.statusCode == 0 || resp.statusCode >= 502) {
                    cachedBridgeHost = null
                }
                return null
            }
            CloudClipboardProtocol.json.decodeFromString<VmBridgeActivityResponse>(resp.bodyText)
        } catch (_: Exception) {
            cachedBridgeHost = null
            null
        }
    }
}

// =============================================================================
// Live Clipboard (Phase 1 & Phase 2) Protocol Models & Network Client
// Kept inside CloudClipboardProtocol.kt to satisfy OneWayOutTest.
// =============================================================================

@Serializable
data class LiveClipFileMeta(
    val index: Int = 0,
    val name: String = "",
    val size: Long = 0L,
    val mime: String = "",
    val sha256: String = "",
)

@Serializable
data class LiveClipEvent(
    val revId: String = "",
    val seq: Long = 0L,
    val sourceDeviceId: String = "",
    val sourceDeviceName: String = "",
    val kind: String = "",
    val contentHash: String = "",
    val text: String = "",
    val html: String = "",
    val imageMime: String = "",
    val imageSize: Long = 0L,
    val files: List<LiveClipFileMeta> = emptyList(),
    val blobToken: String = "",
    val directEndpoints: List<String> = emptyList(),
    val relayBlobId: String = "",
    val createdAtMs: Long = 0L,
)

@Serializable
data class LiveClipPeer(
    val deviceId: String = "",
    val displayName: String = "",
    val platform: String = "",
    val publicKey: String = "",
    val online: Boolean = false,
    val liveClipEnabled: Boolean = false,
    val directPort: Int = 0,
    val tailscaleIp: String = "",
    val lanAddrs: List<String> = emptyList(),
    val sourceIp: String = "",
)

@Serializable
data class LiveClipAnnounceRequest(
    val apiVersion: Int = CloudClipboardProtocol.AGENT_API_VERSION,
    val event: LiveClipEvent,
)

@Serializable
data class LiveClipAnnounceResponse(
    val accepted: Boolean = false,
    val seq: Long = 0L,
    val revId: String = "",
    val peersNotified: Int = 0,
)

@Serializable
data class LiveClipPollResponse(
    val events: List<LiveClipEvent> = emptyList(),
    val lastSeq: Long = 0L,
)

@Serializable
data class LiveClipPeersResponse(
    val peers: List<LiveClipPeer> = emptyList(),
)

@Serializable
data class LiveClipBlobUploadResponse(
    val blobId: String = "",
    val size: Long = 0L,
    val sha256: String = "",
    val expiresAtMs: Long = 0L,
)

@Serializable
data class LiveClipPullProgress(
    val jobId: String = "",
    val revId: String = "",
    val stage: String = "",
    val fileIndex: Int = 0,
    val fileCount: Int = 0,
    val fileName: String = "",
    val bytesDone: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBps: Long = 0L,
    val percent: Int = 0,
    val error: String = "",
    val updatedAtMs: Long = 0L,
)

@Serializable
data class LiveClipMaterializeRequest(
    val revId: String = "",
    val autoPaste: Boolean = true,
)

@Serializable
data class LiveClipMaterializeResponse(
    val ok: Boolean = false,
    val jobId: String = "",
    val progress: LiveClipPullProgress = LiveClipPullProgress(),
    val error: String = "",
)

@Serializable
data class VmBridgePullRequest(
    val reqId: String = "",
    val token: String = "",
    val index: Int = 0,
    val name: String = "",
    val size: Long = 0L,
    val mime: String = "",
)

@Serializable
data class VmBridgePullRequestResponse(
    val ok: Boolean = false,
    val request: VmBridgePullRequest? = null,
)

@Serializable
data class VmBridgeRegisteredFile(
    val index: Int,
    val path: String,
    val name: String,
    val size: Long,
    val mime: String,
    val requiresPull: Boolean,
)

@Serializable
data class VmBridgeRegisterFilesBody(
    val token: String,
    val files: List<VmBridgeRegisteredFile>,
)

@Serializable
data class VmBridgePeersBody(
    val peers: List<LiveClipPeer>,
)

object LiveClipProtocol {
    const val KIND_TEXT = "text"
    const val KIND_HTML = "html"
    const val KIND_IMAGE = "image"
    const val KIND_FILES = "files"

    const val STAGE_DOWNLOADING = "downloading"
    const val STAGE_WRITING = "writing"
    const val STAGE_PASTING = "pasting"
    const val STAGE_DONE = "done"
    const val STAGE_CANCELED = "canceled"
    const val STAGE_ERROR = "error"

    const val MAX_INLINE_BYTES = 64 * 1024
    const val MAX_TEXT_BYTES = 2 * 1024 * 1024
    const val MAX_IMAGE_BYTES = 20 * 1024 * 1024
    const val MAX_FILES = 64

    fun signatureScope(action: String, token: String = ""): String {
        val act = action.trim()
        val tok = token.trim()
        return if (tok.isNotEmpty()) "liveclip:$act:$tok" else "liveclip:$act"
    }

    fun buildScopedHeaders(
        identity: NetTransferIdentity,
        method: String,
        bodyBytes: ByteArray,
        scope: String,
        unixSeconds: Long = System.currentTimeMillis() / 1000L,
        nonce: String = generateNonce(),
    ): Map<String, String> {
        val digest = CloudClipboardProtocol.sha256Base64(bodyBytes)
        val sig = CloudClipboardProtocol.signDigest(identity, method, digest, unixSeconds, nonce, scope)
        val headers = LinkedHashMap<String, String>()
        headers["X-NetTransfer-Device"] = identity.deviceId.trim()
        headers["X-NetTransfer-Agent-API"] = CloudClipboardProtocol.AGENT_API_VERSION.toString()
        headers["X-NetTransfer-Timestamp"] = unixSeconds.toString()
        headers["X-NetTransfer-Nonce"] = nonce
        headers["X-NetTransfer-Body-Digest"] = digest
        headers["X-NetTransfer-Signature"] = sig
        headers["User-Agent"] = "NetTransfer-Agent/${CloudClipboardProtocol.AGENT_API_VERSION}"
        return headers
    }

    private fun generateNonce(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}

object LiveClipClient {
    private const val STREAM_CHUNK_BYTES = 64 * 1024

    @Volatile
    private var lastBridgeHost: String? = null
    @Volatile
    private var cachedBridgeTailscaleIp: String? = null

    private fun resolveBridgeHost(): String? {
        val candidates = VmKeyboardBridgeClient.candidateBridgeHosts().toMutableList()
        lastBridgeHost?.takeIf { it.isNotBlank() && it !in candidates }?.let { candidates.add(0, it) }
        for (h in candidates) {
            if (VmKeyboardBridgeClient.isBridgeHealthy(h, VmKeyboardBridgeClient.BRIDGE_PORT)) {
                lastBridgeHost = h
                return h
            }
        }
        return null
    }

    fun bridgeBaseUrl(): String? {
        val host = resolveBridgeHost() ?: return null
        return "http://$host:${VmKeyboardBridgeClient.BRIDGE_PORT}"
    }

    private fun isValidTailscaleIpv4(ip: String): Boolean {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return false
        val nums = parts.map { it.toIntOrNull() ?: return false }
        if (nums.any { it !in 0..255 }) return false
        return nums[0] == 100 && nums[1] in 64..127
    }

    /**
     * Queries the VM bridge /health endpoint for Googlebook's real Tailscale IPv4
     * (never returns VM-local 127.0.0.1 or 10.192.190.x addresses).
     */
    fun fetchBridgeTailscaleIp(): String? {
        cachedBridgeTailscaleIp?.takeIf { isValidTailscaleIpv4(it) }?.let { return it }
        val base = bridgeBaseUrl() ?: return null
        return runCatching {
            val resp = CloudClipboardClient.requestStream(
                url = "$base/health",
                method = "GET",
                splitTlsFirstByte = false,
                connectTimeoutMs = 400,
                readTimeoutMs = 800,
            )
            if (resp.statusCode !in 200..299) return null
            val health = CloudClipboardProtocol.json.decodeFromString<VmKeyboardBridgeHealthResponse>(resp.bodyText)
            val tsIp = health.selfTailscaleIp.trim()
            if (isValidTailscaleIpv4(tsIp)) {
                cachedBridgeTailscaleIp = tsIp
                tsIp
            } else {
                null
            }
        }.getOrNull()
    }

    fun fetchBridgeTailscaleEndpoint(): String? {
        val tsIp = fetchBridgeTailscaleIp() ?: return null
        return "http://$tsIp:${VmKeyboardBridgeClient.BRIDGE_PORT}"
    }

    fun fetchPeers(identity: NetTransferIdentity): List<LiveClipPeer> {
        val base = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val headers = LiveClipProtocol.buildScopedHeaders(identity, "GET", ByteArray(0), "")
        val resp = CloudClipboardClient.request(
            url = "$base/api/agent/v1/liveclip/peers",
            method = "GET",
            headers = headers,
        )
        if (resp.statusCode !in 200..299) {
            throw AgentHttpException(resp.statusCode, "liveclip peers HTTP ${resp.statusCode}")
        }
        return CloudClipboardProtocol.json.decodeFromString<LiveClipPeersResponse>(resp.bodyText).peers
    }

    fun announceToVps(identity: NetTransferIdentity, event: LiveClipEvent): LiveClipAnnounceResponse {
        val base = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val body = CloudClipboardProtocol.json.encodeToString(LiveClipAnnounceRequest(event = event))
            .toByteArray(StandardCharsets.UTF_8)
        val headers = LinkedHashMap<String, String>()
        headers["Content-Type"] = "application/json; charset=utf-8"
        headers.putAll(LiveClipProtocol.buildScopedHeaders(identity, "POST", body, ""))
        val resp = CloudClipboardClient.request(
            url = "$base/api/agent/v1/liveclip/announce",
            method = "POST",
            headers = headers,
            body = body,
        )
        if (resp.statusCode !in 200..299) {
            throw AgentHttpException(resp.statusCode, "liveclip announce HTTP ${resp.statusCode}")
        }
        return CloudClipboardProtocol.json.decodeFromString<LiveClipAnnounceResponse>(resp.bodyText)
    }

    fun pollVps(
        identity: NetTransferIdentity,
        afterSeq: Long,
        waitSec: Int = 25,
        enabled: Boolean = true,
        directPort: Int = 0,
    ): LiveClipPollResponse {
        val base = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val headers = LiveClipProtocol.buildScopedHeaders(identity, "GET", ByteArray(0), "")
        val en = if (enabled) "1" else "0"
        val resp = CloudClipboardClient.requestStream(
            url = "$base/api/agent/v1/liveclip/poll?after=$afterSeq&wait=${waitSec}s&enabled=$en&port=$directPort",
            method = "GET",
            headers = headers,
            connectTimeoutMs = 10_000,
            readTimeoutMs = (waitSec + 10) * 1000,
        )
        if (resp.statusCode !in 200..299) {
            throw AgentHttpException(resp.statusCode, "liveclip poll HTTP ${resp.statusCode}")
        }
        return CloudClipboardProtocol.json.decodeFromString<LiveClipPollResponse>(resp.bodyText)
    }

    fun uploadRelayBlob(identity: NetTransferIdentity, contentType: String, bytes: ByteArray): LiveClipBlobUploadResponse {
        val base = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val headers = LinkedHashMap<String, String>()
        headers["Content-Type"] = contentType
        headers.putAll(
            LiveClipProtocol.buildScopedHeaders(
                identity,
                "POST",
                bytes,
                LiveClipProtocol.signatureScope("blob-upload"),
            )
        )
        val resp = CloudClipboardClient.requestStream(
            url = "$base/api/agent/v1/liveclip/blob",
            method = "POST",
            headers = headers,
            contentLength = bytes.size.toLong(),
            bodyWriter = { out -> out.write(bytes) },
            connectTimeoutMs = 10_000,
            readTimeoutMs = 60_000,
        )
        if (resp.statusCode !in 200..299) {
            throw AgentHttpException(resp.statusCode, "liveclip relay blob upload HTTP ${resp.statusCode}")
        }
        return CloudClipboardProtocol.json.decodeFromString<LiveClipBlobUploadResponse>(resp.bodyText)
    }

    fun downloadRelayBlob(identity: NetTransferIdentity, blobId: String, maxBytes: Int): ByteArray {
        val base = CloudClipboardProtocol.validateVpsUrl(identity.vpsUrl)
        val headers = LiveClipProtocol.buildScopedHeaders(identity, "GET", ByteArray(0), "")
        return readHttpBytes(
            url = "$base/api/agent/v1/liveclip/blob/$blobId",
            headers = headers,
            maxBytes = maxBytes,
            splitTls = true,
            connectMs = 10_000,
            readMs = 60_000,
        ) ?: throw IOException("relay blob download failed: $blobId")
    }

    fun syncBridgePeers(peers: List<LiveClipPeer>): Boolean {
        val base = bridgeBaseUrl() ?: return false
        return runCatching {
            val body = CloudClipboardProtocol.json.encodeToString(VmBridgePeersBody(peers = peers))
                .toByteArray(StandardCharsets.UTF_8)
            val resp = CloudClipboardClient.requestStream(
                url = "$base/clip/peers",
                method = "POST",
                headers = mapOf("Content-Type" to "application/json; charset=utf-8"),
                contentLength = body.size.toLong(),
                bodyWriter = { it.write(body) },
                splitTlsFirstByte = false,
                connectTimeoutMs = 500,
                readTimeoutMs = 2_000,
            )
            resp.statusCode in 200..299
        }.getOrDefault(false)
    }

    fun pushDirectAnnounce(
        identity: NetTransferIdentity,
        host: String,
        port: Int,
        event: LiveClipEvent,
        viaBridge: Boolean,
    ): Boolean {
        return runCatching {
            val body = CloudClipboardProtocol.json.encodeToString(event).toByteArray(StandardCharsets.UTF_8)
            val headers = LinkedHashMap<String, String>()
            headers["Content-Type"] = "application/json; charset=utf-8"
            headers.putAll(
                LiveClipProtocol.buildScopedHeaders(
                    identity,
                    "POST",
                    body,
                    LiveClipProtocol.signatureScope("announce"),
                )
            )
            val url = if (viaBridge) {
                val base = bridgeBaseUrl() ?: return false
                "$base/clip/proxy/announce?host=$host&port=$port"
            } else {
                "http://$host:$port/api/clip/announce"
            }
            val resp = CloudClipboardClient.requestStream(
                url = url,
                method = "POST",
                headers = headers,
                contentLength = body.size.toLong(),
                bodyWriter = { it.write(body) },
                splitTlsFirstByte = false,
                connectTimeoutMs = 600,
                readTimeoutMs = 2_500,
            )
            resp.statusCode in 200..299
        }.getOrDefault(false)
    }

    fun pollBridgeInbound(afterSeq: Long, waitSec: Int = 25): LiveClipPollResponse? {
        val base = bridgeBaseUrl() ?: return null
        return runCatching {
            val resp = CloudClipboardClient.requestStream(
                url = "$base/clip/inbound/poll?after=$afterSeq&wait=$waitSec",
                method = "GET",
                splitTlsFirstByte = false,
                connectTimeoutMs = 500,
                readTimeoutMs = (waitSec + 5) * 1000,
            )
            if (resp.statusCode !in 200..299) null
            else CloudClipboardProtocol.json.decodeFromString<LiveClipPollResponse>(resp.bodyText)
        }.getOrNull()
    }

    fun stageBridgeBlob(token: String, contentType: String, bytes: ByteArray): Boolean {
        val base = bridgeBaseUrl() ?: return false
        return runCatching {
            val resp = CloudClipboardClient.requestStream(
                url = "$base/clip/stage-blob/$token",
                method = "POST",
                headers = mapOf("Content-Type" to contentType),
                contentLength = bytes.size.toLong(),
                bodyWriter = { it.write(bytes) },
                splitTlsFirstByte = false,
                connectTimeoutMs = 800,
                readTimeoutMs = 15_000,
            )
            resp.statusCode in 200..299
        }.getOrDefault(false)
    }

    fun registerBridgeFiles(token: String, files: List<VmBridgeRegisteredFile>): Boolean {
        val base = bridgeBaseUrl() ?: return false
        return runCatching {
            val body = CloudClipboardProtocol.json.encodeToString(VmBridgeRegisterFilesBody(token = token, files = files))
                .toByteArray(StandardCharsets.UTF_8)
            val resp = CloudClipboardClient.requestStream(
                url = "$base/clip/register-files",
                method = "POST",
                headers = mapOf("Content-Type" to "application/json; charset=utf-8"),
                contentLength = body.size.toLong(),
                bodyWriter = { it.write(body) },
                splitTlsFirstByte = false,
                connectTimeoutMs = 600,
                readTimeoutMs = 3_000,
            )
            resp.statusCode in 200..299
        }.getOrDefault(false)
    }

    fun pollBridgePullRequests(waitSec: Int = 25): VmBridgePullRequest? {
        val base = bridgeBaseUrl() ?: return null
        return runCatching {
            val resp = CloudClipboardClient.requestStream(
                url = "$base/clip/pull-requests?wait=$waitSec",
                method = "GET",
                splitTlsFirstByte = false,
                connectTimeoutMs = 500,
                readTimeoutMs = (waitSec + 5) * 1000,
            )
            if (resp.statusCode !in 200..299) null
            else CloudClipboardProtocol.json.decodeFromString<VmBridgePullRequestResponse>(resp.bodyText).request
        }.getOrNull()
    }

    fun fulfillBridgePullRequest(
        reqId: String,
        contentType: String,
        size: Long,
        streamProvider: () -> InputStream,
    ): Boolean {
        val base = bridgeBaseUrl() ?: return false
        return runCatching {
            val resp = CloudClipboardClient.requestStream(
                url = "$base/clip/fulfill/$reqId",
                method = "POST",
                headers = mapOf("Content-Type" to contentType.ifBlank { "application/octet-stream" }),
                contentLength = size,
                bodyWriter = { out ->
                    streamProvider().use { input ->
                        val buf = ByteArray(STREAM_CHUNK_BYTES)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                },
                splitTlsFirstByte = false,
                connectTimeoutMs = 1_000,
                readTimeoutMs = 10 * 60 * 1000,
            )
            resp.statusCode in 200..299
        }.getOrDefault(false)
    }

    fun downloadBlobBytes(
        identity: NetTransferIdentity,
        endpoint: String,
        token: String,
        idx: Int,
        maxBytes: Int,
        viaBridge: Boolean,
    ): ByteArray? {
        val uri = runCatching { URI(endpoint) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else 19878
        val tokIdx = "$token/$idx"
        val headers = LiveClipProtocol.buildScopedHeaders(
            identity,
            "GET",
            ByteArray(0),
            LiveClipProtocol.signatureScope("blob", tokIdx),
        )
        val url = if (viaBridge) {
            val base = bridgeBaseUrl() ?: return null
            "$base/clip/proxy/blob?host=$host&port=$port&token=$token&idx=$idx"
        } else {
            "http://$host:$port/api/clip/blob/$tokIdx"
        }
        return runCatching {
            readHttpBytes(url, headers, maxBytes, splitTls = false, connectMs = 1_000, readMs = 15_000)
        }.getOrNull()
    }

    fun streamDownloadFile(
        identity: NetTransferIdentity,
        endpoint: String,
        token: String,
        idx: Int,
        targetFile: File,
        viaBridge: Boolean,
        onProgress: (Long) -> Unit,
        isCancelled: () -> Boolean,
    ): Long {
        val uri = URI(endpoint)
        val host = uri.host ?: throw IOException("missing host in $endpoint")
        val port = if (uri.port > 0) uri.port else 19878
        val tokIdx = "$token/$idx"
        val headers = LiveClipProtocol.buildScopedHeaders(
            identity,
            "GET",
            ByteArray(0),
            LiveClipProtocol.signatureScope("blob", tokIdx),
        )
        val targetUrl = if (viaBridge) {
            val base = bridgeBaseUrl() ?: throw IOException("VM bridge unavailable")
            URI("$base/clip/proxy/blob?host=$host&port=$port&token=$token&idx=$idx")
        } else {
            URI("http://$host:$port/api/clip/blob/$tokIdx")
        }
        val reqHost = targetUrl.host ?: throw IOException("invalid url")
        val reqPort = if (targetUrl.port > 0) targetUrl.port else 80
        val rawPath = targetUrl.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        val reqPath = if (targetUrl.rawQuery.isNullOrEmpty()) rawPath else "$rawPath?${targetUrl.rawQuery}"

        val sock = CloudClipboardClient.createHttpSocket(
            host = reqHost,
            port = reqPort,
            isHttps = false,
            splitTlsFirstByte = false,
            connectTimeoutMs = 1_500,
            readTimeoutMs = 30_000,
        )
        val partFile = File(targetFile.parentFile, targetFile.name + ".part")
        try {
            sock.use { s ->
                val out = s.getOutputStream()
                val req = StringBuilder()
                req.append("GET ").append(reqPath).append(" HTTP/1.1\r\n")
                req.append("Host: ").append(reqHost).append(':').append(reqPort).append("\r\n")
                req.append("Connection: close\r\n")
                for ((k, v) in headers) req.append(k).append(": ").append(v).append("\r\n")
                req.append("\r\n")
                out.write(req.toString().toByteArray(StandardCharsets.UTF_8))
                out.flush()

                val input = BufferedInputStream(s.getInputStream(), STREAM_CHUNK_BYTES)
                val statusLine = readSimpleLine(input) ?: throw IOException("empty response")
                val statusCode = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
                var contentLength = -1L
                while (true) {
                    val line = readSimpleLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val k = line.substring(0, colon).trim().lowercase(Locale.ROOT)
                        val v = line.substring(colon + 1).trim()
                        if (k == "content-length") contentLength = v.toLongOrNull() ?: -1L
                    }
                }
                if (statusCode !in 200..299) {
                    throw IOException("HTTP $statusCode fetching blob $tokIdx")
                }

                targetFile.parentFile?.mkdirs()
                var total = 0L
                val buf = ByteArray(STREAM_CHUNK_BYTES)
                partFile.outputStream().use { fout ->
                    while (true) {
                        if (isCancelled()) throw InterruptedIOException("pull canceled")
                        val toRead = if (contentLength >= 0L) {
                            minOf(buf.size.toLong(), contentLength - total).toInt()
                        } else {
                            buf.size
                        }
                        if (toRead <= 0) break
                        val n = input.read(buf, 0, toRead)
                        if (n <= 0) break
                        fout.write(buf, 0, n)
                        total += n
                        onProgress(n.toLong())
                    }
                }
                if (isCancelled()) throw InterruptedIOException("pull canceled")
                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    throw IOException("failed to finalize downloaded file")
                }
                return total
            }
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            throw e
        }
    }

    fun materializeRemotePeer(
        identity: NetTransferIdentity,
        host: String,
        port: Int,
        req: LiveClipMaterializeRequest,
        viaBridge: Boolean,
    ): LiveClipMaterializeResponse? {
        return runCatching {
            val body = CloudClipboardProtocol.json.encodeToString(req).toByteArray(StandardCharsets.UTF_8)
            val headers = LinkedHashMap<String, String>()
            headers["Content-Type"] = "application/json; charset=utf-8"
            headers.putAll(
                LiveClipProtocol.buildScopedHeaders(
                    identity,
                    "POST",
                    body,
                    LiveClipProtocol.signatureScope("materialize"),
                )
            )
            val url = if (viaBridge) {
                val base = bridgeBaseUrl() ?: return null
                "$base/clip/proxy/materialize?host=$host&port=$port"
            } else {
                "http://$host:$port/api/clip/materialize"
            }
            val resp = CloudClipboardClient.requestStream(
                url = url,
                method = "POST",
                headers = headers,
                contentLength = body.size.toLong(),
                bodyWriter = { it.write(body) },
                splitTlsFirstByte = false,
                connectTimeoutMs = 1_000,
                readTimeoutMs = 4_000,
            )
            if (resp.statusCode !in 200..299) null
            else CloudClipboardProtocol.json.decodeFromString<LiveClipMaterializeResponse>(resp.bodyText)
        }.getOrNull()
    }

    fun pollRemotePullStatus(
        identity: NetTransferIdentity,
        host: String,
        port: Int,
        jobId: String,
        viaBridge: Boolean,
    ): LiveClipPullProgress? {
        return runCatching {
            val headers = LiveClipProtocol.buildScopedHeaders(
                identity,
                "GET",
                ByteArray(0),
                LiveClipProtocol.signatureScope("pull-status", jobId),
            )
            val url = if (viaBridge) {
                val base = bridgeBaseUrl() ?: return null
                "$base/clip/proxy/pull-status?host=$host&port=$port&jobId=$jobId"
            } else {
                "http://$host:$port/api/clip/pull-status/$jobId"
            }
            val resp = CloudClipboardClient.requestStream(
                url = url,
                method = "GET",
                headers = headers,
                splitTlsFirstByte = false,
                connectTimeoutMs = 800,
                readTimeoutMs = 3_000,
            )
            if (resp.statusCode !in 200..299) null
            else CloudClipboardProtocol.json.decodeFromString<LiveClipPullProgress>(resp.bodyText)
        }.getOrNull()
    }

    fun cancelRemotePull(
        identity: NetTransferIdentity,
        host: String,
        port: Int,
        jobId: String,
        viaBridge: Boolean,
    ): Boolean {
        return runCatching {
            val headers = LiveClipProtocol.buildScopedHeaders(
                identity,
                "POST",
                ByteArray(0),
                LiveClipProtocol.signatureScope("pull-cancel", jobId),
            )
            val url = if (viaBridge) {
                val base = bridgeBaseUrl() ?: return false
                "$base/clip/proxy/pull-cancel?host=$host&port=$port&jobId=$jobId"
            } else {
                "http://$host:$port/api/clip/pull-cancel/$jobId"
            }
            val resp = CloudClipboardClient.requestStream(
                url = url,
                method = "POST",
                headers = headers,
                contentLength = 0L,
                splitTlsFirstByte = false,
                connectTimeoutMs = 800,
                readTimeoutMs = 3_000,
            )
            resp.statusCode in 200..299
        }.getOrDefault(false)
    }

    private fun readSimpleLine(input: InputStream): String? {
        val out = ByteArrayOutputStream(128)
        var saw = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (saw) out.toString(StandardCharsets.ISO_8859_1.name()).trimEnd('\r') else null
            saw = true
            if (b == '\n'.code) break
            out.write(b)
        }
        return out.toString(StandardCharsets.ISO_8859_1.name()).trimEnd('\r')
    }

    private fun readHttpBytes(
        url: String,
        headers: Map<String, String>,
        maxBytes: Int,
        splitTls: Boolean,
        connectMs: Int,
        readMs: Int,
    ): ByteArray? {
        val uri = URI(url)
        val isHttps = uri.scheme?.lowercase(Locale.ROOT) == "https"
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else if (isHttps) 443 else 80
        val rawPath = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        val reqPath = if (uri.rawQuery.isNullOrEmpty()) rawPath else "$rawPath?${uri.rawQuery}"
        val sock = CloudClipboardClient.createHttpSocket(host, port, isHttps, splitTls, connectMs, readMs)
        sock.use { s ->
            val out = s.getOutputStream()
            val req = StringBuilder()
            req.append("GET ").append(reqPath).append(" HTTP/1.1\r\n")
            req.append("Host: ").append(host).append(':').append(port).append("\r\n")
            req.append("Connection: close\r\n")
            for ((k, v) in headers) req.append(k).append(": ").append(v).append("\r\n")
            req.append("\r\n")
            out.write(req.toString().toByteArray(StandardCharsets.UTF_8))
            out.flush()
            val input = BufferedInputStream(s.getInputStream(), STREAM_CHUNK_BYTES)
            val statusLine = readSimpleLine(input) ?: return null
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            while (true) {
                val line = readSimpleLine(input) ?: break
                if (line.isEmpty()) break
            }
            if (code !in 200..299) return null
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(STREAM_CHUNK_BYTES)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                if (baos.size() + n > maxBytes) throw IOException("blob exceeds $maxBytes bytes")
                baos.write(buf, 0, n)
            }
            return baos.toByteArray()
        }
    }
}
