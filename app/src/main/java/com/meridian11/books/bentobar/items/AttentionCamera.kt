package com.meridian11.books.bentobar.items

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Surface
import com.meridian11.books.bentobar.util.Now
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** Events emitted by [AttentionCameraSource]. */
enum class AttentionCameraEvent { OPENING, STREAMING, NO_CAMERA, REFUSED, BUSY, FAILED }

/**
 * Tracks whether BentoBar's Attention item holds a camera so [InUseItem] never counts BentoBar's
 * own attention camera as another app's call. Matches [MirrorOpen] with a 1s release grace window.
 */
object AttentionOpen {
    @Volatile var now = false
        private set
    private var holder = 0

    @Synchronized internal fun take(): Int {
        holder++
        now = true
        return holder
    }

    @Synchronized internal fun leave(token: Int) {
        if (token == holder) now = false
    }
}

/** Abstraction over the Camera2 YUV frame source so tests can fake camera hardware. */
internal interface AttentionCameraSource {
    val lastError: String? get() = null
    fun open(onState: (AttentionCameraEvent) -> Unit, onFrame: (Bitmap, Long) -> Unit)
    fun close()
}

/**
 * Camera2 YUV_420_888 capture source for on-device attention inference.
 * Produces upright, unmirrored ARGB_8888 bitmaps at ~3-4 FPS and closes every [Image] immediately.
 */
internal class Camera2AttentionSource(
    private val context: Context,
    private val frameIntervalMs: () -> Long = { MIN_FRAME_INTERVAL_MS },
) : AttentionCameraSource {
    private class Chosen(
        val id: String,
        val width: Int,
        val height: Int,
        val sensorDegrees: Int,
        val front: Boolean,
    )

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    @Volatile private var onState: ((AttentionCameraEvent) -> Unit)? = null
    @Volatile private var onFrame: ((Bitmap, Long) -> Unit)? = null
    @Volatile override var lastError: String? = null
        private set
    private var thread: HandlerThread? = null
    @Volatile private var handler: Handler? = null
    @Volatile private var device: CameraDevice? = null
    @Volatile private var session: CameraCaptureSession? = null
    @Volatile private var reader: ImageReader? = null
    @Volatile private var held = false
    @Volatile private var pending = false
    private var token = 0
    private val left = AtomicBoolean(false)
    private var lastFrameAt = 0L
    private var argbScratch: IntArray = IntArray(0)
    private var yRowScratch: ByteArray = ByteArray(0)
    private var uRowScratch: ByteArray = ByteArray(0)
    private var vRowScratch: ByteArray = ByteArray(0)
    private var chosen: Chosen? = null

    private fun say(event: AttentionCameraEvent) {
        main.post { if (!closed) onState?.invoke(event) }
    }

    override fun open(onState: (AttentionCameraEvent) -> Unit, onFrame: (Bitmap, Long) -> Unit) {
        if (closed || this.onState != null) return
        this.onState = onState
        this.onFrame = onFrame
        val cm = context.getSystemService(CameraManager::class.java) ?: return say(AttentionCameraEvent.FAILED).also { lastError = "CameraManager unavailable" }
        val pick = try {
            choose(cm)
        } catch (e: Exception) {
            Log.w(Env.TAG, "attention: can't read cameras: ${e.javaClass.simpleName}")
            lastError = "choose: ${e.javaClass.simpleName}: ${e.message}"
            return say(if (e is SecurityException) AttentionCameraEvent.REFUSED else AttentionCameraEvent.FAILED)
        }
        if (pick == null) return say(AttentionCameraEvent.NO_CAMERA)
        chosen = pick
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            lastError = "CAMERA permission not granted"
            return say(AttentionCameraEvent.REFUSED)
        }

        val t = HandlerThread("BentoBar-attention-cam").apply { start() }
        thread = t
        val h = Handler(t.looper)
        handler = h
        token = AttentionOpen.take()
        say(AttentionCameraEvent.OPENING)
        pending = true

        try {
            val ir = ImageReader.newInstance(pick.width, pick.height, ImageFormat.YUV_420_888, 2)
            ir.setOnImageAvailableListener({ r ->
                val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    if (closed) return@setOnImageAvailableListener
                    val now = Now.elapsed()
                    if (now - lastFrameAt < frameIntervalMs()) return@setOnImageAvailableListener
                    lastFrameAt = now
                    val rot = uprightRotation(pick)
                    val bmp = yuvToBitmap(img, rot)
                    if (bmp != null) onFrame(bmp, now)
                } finally {
                    img.close()
                }
            }, h)
            reader = ir
            cm.openCamera(pick.id, deviceCallback, h)
        } catch (e: SecurityException) {
            lastError = "openCamera: SecurityException: ${e.message}"
            ended(AttentionCameraEvent.REFUSED)
        } catch (e: CameraAccessException) {
            lastError = "openCamera: CameraAccessException(${e.reason}): ${e.message}"
            ended(failure(e))
        } catch (e: Exception) {
            Log.w(Env.TAG, "attention: camera didn't open: ${e.javaClass.simpleName}")
            lastError = "openCamera: ${e.javaClass.simpleName}: ${e.message}"
            ended(AttentionCameraEvent.FAILED)
        }
    }

    private fun choose(cm: CameraManager): Chosen? {
        val all = cm.cameraIdList.associateWith { cm.getCameraCharacteristics(it) }
        val id = MirrorRules.pick(all.map { (id, c) ->
            val facing = c.get(CameraCharacteristics.LENS_FACING)
            MirrorRules.Cam(
                id,
                front = facing == CameraCharacteristics.LENS_FACING_FRONT,
                external = facing == CameraCharacteristics.LENS_FACING_EXTERNAL,
            )
        }) ?: return null
        val c = all.getValue(id)
        val sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.YUV_420_888)
            .orEmpty()
        val size = AttentionRules.pickAnalysisSize(sizes.map { it.width to it.height }) ?: (640 to 480)
        val facing = c.get(CameraCharacteristics.LENS_FACING)
        return Chosen(
            id = id,
            width = size.first,
            height = size.second,
            sensorDegrees = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0,
            front = facing == CameraCharacteristics.LENS_FACING_FRONT,
        )
    }

    private fun uprightRotation(pick: Chosen): Int {
        val dm = context.getSystemService(DisplayManager::class.java)
        val rot = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val deviceDeg = when (rot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        return if (pick.front) {
            (pick.sensorDegrees + deviceDeg) % 360
        } else {
            (pick.sensorDegrees - deviceDeg + 360) % 360
        }
    }

    private val deviceCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            held = true
            pending = false
            device = camera
            if (closed) {
                device = null
                runCatching { camera.close() }
                leave()
                return
            }
            startSession()
        }

        override fun onDisconnected(camera: CameraDevice) {
            runCatching { camera.close() }
            ended(AttentionCameraEvent.BUSY)
        }

        override fun onError(camera: CameraDevice, error: Int) {
            runCatching { camera.close() }
            lastError = "camera onError($error)"
            ended(
                when (error) {
                    ERROR_CAMERA_IN_USE, ERROR_MAX_CAMERAS_IN_USE -> AttentionCameraEvent.BUSY
                    ERROR_CAMERA_DISABLED -> AttentionCameraEvent.REFUSED
                    else -> AttentionCameraEvent.FAILED
                },
            )
        }
    }

    private fun startSession() {
        val d = device ?: return
        val r = reader ?: return
        val h = handler ?: return
        if (closed) return
        try {
            // Do not set hardware mirrorMode on an ImageReader surface; mirrorMode is for display surfaces only.
            val out = OutputConfiguration(r.surface)
            d.createCaptureSession(
                SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(out),
                    Executor { h.post(it) },
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(cs: CameraCaptureSession) {
                            if (closed) {
                                runCatching { cs.close() }
                                return
                            }
                            session = cs
                            try {
                                val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                    .apply { addTarget(r.surface) }
                                    .build()
                                cs.setRepeatingRequest(req, null, h)
                                say(AttentionCameraEvent.STREAMING)
                            } catch (e: Exception) {
                                lastError = "repeatingRequest: ${e.javaClass.simpleName}: ${e.message}"
                                ended(failure(e))
                            }
                        }

                        override fun onConfigureFailed(cs: CameraCaptureSession) {
                            lastError = "captureSession onConfigureFailed (${chosen?.width}x${chosen?.height})"
                            ended(AttentionCameraEvent.FAILED)
                        }
                    },
                ),
            )
        } catch (e: Exception) {
            lastError = "session: ${e.javaClass.simpleName}: ${e.message}"
            ended(failure(e))
        }
    }

    private fun yuvToBitmap(image: Image, rotationDeg: Int): Bitmap? {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return null
        val planes = image.planes
        if (planes.size < 3) return null

        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuf = yPlane.buffer.duplicate()
        val uBuf = uPlane.buffer.duplicate()
        val vBuf = vPlane.buffer.duplicate()
        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uvRowStride = uPlane.rowStride
        val uvPixStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixStride = vPlane.pixelStride

        val needed = w * h
        if (argbScratch.size != needed) argbScratch = IntArray(needed)
        val out = argbScratch

        val yLimit = yBuf.limit()
        val uLimit = uBuf.limit()
        val vLimit = vBuf.limit()
        if (yLimit <= 0 || uLimit <= 0 || vLimit <= 0) return null

        val ySpan = ((w - 1) * yPixStride + 1).coerceAtLeast(1)
        val uvWidth = (w + 1) / 2
        val uSpan = ((uvWidth - 1) * uvPixStride + 1).coerceAtLeast(1)
        val vSpan = ((uvWidth - 1) * vPixStride + 1).coerceAtLeast(1)
        if (yRowScratch.size < ySpan) yRowScratch = ByteArray(ySpan)
        if (uRowScratch.size < uSpan) uRowScratch = ByteArray(uSpan)
        if (vRowScratch.size < vSpan) vRowScratch = ByteArray(vSpan)
        val yRowArr = yRowScratch
        val uRowArr = uRowScratch
        val vRowArr = vRowScratch

        var idx = 0
        for (row in 0 until h) {
            val yRowOffset = (row * yRowStride).coerceIn(0, yLimit - 1)
            val yCopyLen = (yLimit - yRowOffset).coerceAtMost(ySpan)
            yBuf.position(yRowOffset)
            yBuf.get(yRowArr, 0, yCopyLen)

            val uvRow = row shr 1
            val uRowOffset = (uvRow * uvRowStride).coerceIn(0, uLimit - 1)
            val uCopyLen = (uLimit - uRowOffset).coerceAtMost(uSpan)
            uBuf.position(uRowOffset)
            uBuf.get(uRowArr, 0, uCopyLen)

            val vRowOffset = (uvRow * vRowStride).coerceIn(0, vLimit - 1)
            val vCopyLen = (vLimit - vRowOffset).coerceAtMost(vSpan)
            vBuf.position(vRowOffset)
            vBuf.get(vRowArr, 0, vCopyLen)

            val yLast = yCopyLen - 1
            val uLast = uCopyLen - 1
            val vLast = vCopyLen - 1
            for (col in 0 until w) {
                val yIdx = (col * yPixStride).coerceAtMost(yLast)
                val uvCol = col shr 1
                val uIdx = (uvCol * uvPixStride).coerceAtMost(uLast)
                val vIdx = (uvCol * vPixStride).coerceAtMost(vLast)
                val y = yRowArr[yIdx].toInt() and 0xFF
                val u = (uRowArr[uIdx].toInt() and 0xFF) - 128
                val v = (vRowArr[vIdx].toInt() and 0xFF) - 128

                val y1192 = 1192 * (y - 16).coerceAtLeast(0)
                val r = ((y1192 + 1634 * v) shr 10).coerceIn(0, 255)
                val g = ((y1192 - 833 * v - 400 * u) shr 10).coerceIn(0, 255)
                val b = ((y1192 + 2066 * u) shr 10).coerceIn(0, 255)
                out[idx++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val raw = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
        if (rotationDeg == 0) return raw
        val matrix = Matrix().apply { postRotate(rotationDeg.toFloat()) }
        val rotated = Bitmap.createBitmap(raw, 0, 0, w, h, matrix, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    private fun failure(e: Exception): AttentionCameraEvent = when (e) {
        is SecurityException -> AttentionCameraEvent.REFUSED
        is CameraAccessException -> when (e.reason) {
            CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> AttentionCameraEvent.BUSY
            CameraAccessException.CAMERA_DISABLED -> AttentionCameraEvent.REFUSED
            else -> AttentionCameraEvent.FAILED
        }
        else -> AttentionCameraEvent.FAILED
    }

    private fun ended(event: AttentionCameraEvent) {
        pending = false
        closeHandles()
        leave()
        say(event)
    }

    private fun leave() {
        if (token == 0 || !left.compareAndSet(false, true)) return
        val t = token
        if (held || pending) main.postDelayed({ AttentionOpen.leave(t) }, FREE_AGAIN_MS) else AttentionOpen.leave(t)
    }

    private fun closeHandles() {
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        runCatching { reader?.close() }
        reader = null
    }

    override fun close() {
        if (closed) return
        closed = true
        onState = null
        onFrame = null
        closeHandles()
        leave()
        thread?.quitSafely()
        thread = null
        handler = null
    }

    companion object {
        const val MIN_FRAME_INTERVAL_MS = 280L
        const val WAVE_FRAME_INTERVAL_MS = 140L
        const val FREE_AGAIN_MS = 1_000L
    }
}
