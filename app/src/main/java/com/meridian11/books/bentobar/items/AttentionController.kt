package com.meridian11.books.bentobar.items

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.meridian11.books.bentobar.data.Kept
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.util.Now
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates the on-device attention monitoring pipeline:
 * - Manual Start/Pause (`userEnabled`, OFF by default)
 * - `camera` Foreground Service while actively running
 * - Auto-pause & camera release when bar is hidden or screen is locked/off, auto-resume on return
 * - Auto-yield to `MirrorItem` or other camera apps (`PAUSED_BUSY`), auto-resume when camera frees
 * - Off-thread MediaPipe FaceLandmarker execution with monotonic session generation guard
 */
object AttentionController {
    internal interface FgsControl {
        fun start(statusText: String, onReady: () -> Unit): Boolean
        fun update(statusText: String)
        fun stop()
    }

    private object AndroidFgsControl : FgsControl {
        override fun start(statusText: String, onReady: () -> Unit): Boolean {
            val fired = AtomicBoolean(false)
            val fireOnce = {
                if (fired.compareAndSet(false, true)) {
                    AttentionCameraService.onForegroundReady = null
                    postMain(onReady)
                }
            }
            AttentionCameraService.onForegroundReady = fireOnce
            val started = AttentionCameraService.start(Env.app, statusText)
            if (started) {
                main.postDelayed({ fireOnce() }, 250L)
            } else {
                AttentionCameraService.onForegroundReady = null
            }
            return started
        }
        override fun update(statusText: String) = AttentionCameraService.update(Env.app, statusText)
        override fun stop() {
            AttentionCameraService.onForegroundReady = null
            AttentionCameraService.stop(Env.app)
        }
    }

    internal var cameraFactory: () -> AttentionCameraSource = { Camera2AttentionSource(Env.app) }
    internal var analyzerFactory: () -> FaceAnalyzer = { MediaPipeFaceAnalyzer(Env.app) }
    internal var fgsControl: FgsControl = AndroidFgsControl
    internal var permissionCheck: () -> Boolean = {
        Env.app.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }
    internal var unlockedCheck: () -> Boolean = {
        runCatching {
            val pm = Env.app.getSystemService(PowerManager::class.java)
            val km = Env.app.getSystemService(KeyguardManager::class.java)
            (pm?.isInteractive != false) && (km?.isKeyguardLocked != true)
        }.getOrDefault(true)
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val mlExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "BentoBar-attention-ml").apply { isDaemon = true }
    }
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "BentoBar-attention-io").apply { isDaemon = true }
    }

    private val _state = MutableStateFlow(AttentionSnapshot())
    val state: StateFlow<AttentionSnapshot> = _state.asStateFlow()

    private val _previewBitmap = MutableStateFlow<Bitmap?>(null)
    val previewBitmap: StateFlow<Bitmap?> = _previewBitmap.asStateFlow()

    private val tracker = AttentionTracker()
    private val sessionGen = AtomicLong(0L)
    private val analyzing = AtomicBoolean(false)

    @Volatile private var previewUsers = 0
    private var userEnabled = false
    private var barLive = false
    private var externalDemand = false
    private var screenLocked = false
    private var busyRetryPending = false

    @Volatile var onSnapshotUpdated: ((AttentionSnapshot) -> Unit)? = null
    private var calibrationLoaded = false
    private var calibration = AttentionCalibration()
    private var activeCamera: AttentionCameraSource? = null
    private var activeAnalyzer: FaceAnalyzer? = null
    private var runState = AttentionRunState.OFF
    private var fgsActive = false
    private var lastNotifText: String? = null
    private var lastErrorDetail: String? = null
    private var lastFrameTickMs = 0L
    private var smoothedFps = 0f

    private var screenReceiverRegistered = false
    private var availabilityRegistered = false
    private var mirrorHooksInstalled = false
    private var lastBarSummary: Triple<AttentionRunState, AttentionDirection, Boolean>? = null

    private val retryResume = Runnable {
        busyRetryPending = false
        reconcile()
    }

    private val screenReceiver by lazy {
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        screenLocked = true
                        reconcile()
                    }
                    Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON -> {
                        screenLocked = !unlockedCheck()
                        reconcile()
                    }
                }
            }
        }
    }

    private val availabilityCallback by lazy {
        object : CameraManager.AvailabilityCallback() {
            override fun onCameraAvailable(cameraId: String) {
                if (runState == AttentionRunState.PAUSED_BUSY && !MirrorOpen.now) {
                    scheduleRetry(400L)
                }
            }
        }
    }

    private fun installMirrorHooks() {
        if (mirrorHooksInstalled) return
        mirrorHooksInstalled = true
        MirrorOpen.onTake = {
            postMain {
                if (userEnabled && activeCamera != null) {
                    stopPipeline(AttentionRunState.PAUSED_BUSY)
                    publishSnapshot()
                }
            }
        }
        MirrorOpen.onLeave = {
            postMain {
                if (userEnabled && runState == AttentionRunState.PAUSED_BUSY && !MirrorOpen.now) {
                    scheduleRetry(350L)
                }
            }
        }
    }

    private fun postMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun currentSensitivity(): AttentionSensitivity {
        val key = Store.config.value.items.firstOrNull { it.type == AttentionItem.type }
            ?.let(AttentionItem.sensitivity::of) ?: AttentionItem.sensitivity.default
        return AttentionSensitivity.of(key)
    }

    private fun loadCalibrationOnce() {
        if (calibrationLoaded) return
        calibrationLoaded = true
        ioExecutor.execute {
            val loaded = runCatching {
                Kept.own(AttentionItem.type).read(CAL_KEY)?.text?.let(AttentionCalibration::decode)
            }.getOrNull()
            if (loaded != null) {
                postMain {
                    calibration = loaded
                    publishSnapshot()
                }
            }
        }
    }

    fun onBarLive() {
        postMain {
            installMirrorHooks()
            loadCalibrationOnce()
            barLive = true
            screenLocked = !unlockedCheck()
            reconcile()
        }
    }

    fun onBarIdle() {
        postMain {
            barLive = false
            reconcile()
        }
    }

    /**
     * Allows sibling features (such as SmartKeyboardRouter) to keep the attention pipeline
     * alive when [AttentionItem] itself is not placed on the strip.
     */
    fun setExternalDemand(active: Boolean) {
        postMain {
            installMirrorHooks()
            loadCalibrationOnce()
            if (externalDemand == active) return@postMain
            externalDemand = active
            if (active) {
                screenLocked = !unlockedCheck()
                setScreenReceiver(true)
            }
            reconcile()
        }
    }

    fun onTick(nowMs: Long) {
        if (!userEnabled || runState != AttentionRunState.RUNNING) return
        val sens = currentSensitivity()
        val snap = tracker.snapshot(
            runState = runState,
            userEnabled = userEnabled,
            cal = calibration,
            fps = smoothedFps,
            nowMs = nowMs,
            sensitivity = sens,
        )
        _state.value = snap
        onSnapshotUpdated?.invoke(snap)
        updateFgsText(snap)
        val summary = Triple(snap.runState, snap.direction, snap.alerting)
        if (summary != lastBarSummary) {
            lastBarSummary = summary
            Ticker.refresh(AttentionItem.type)
        }
    }

    fun setUserEnabled(enabled: Boolean) {
        postMain {
            installMirrorHooks()
            loadCalibrationOnce()
            if (userEnabled == enabled && !(enabled && runState in setOf(AttentionRunState.NO_PERMISSION, AttentionRunState.REFUSED, AttentionRunState.FAILED, AttentionRunState.NO_CAMERA))) {
                return@postMain
            }
            userEnabled = enabled
            if (enabled) {
                screenLocked = !unlockedCheck()
                setScreenReceiver(true)
            } else {
                setScreenReceiver(false)
                setAvailabilityWatch(false)
                main.removeCallbacks(retryResume)
                busyRetryPending = false
                lastErrorDetail = null
                stopPipeline(AttentionRunState.OFF)
                publishSnapshot()
                return@postMain
            }
            reconcile()
        }
    }

    fun calibrateNow() {
        postMain {
            val pose = _state.value.lastPose ?: return@postMain
            val next = AttentionCalibration(
                headYawDeg = pose.headYawDeg,
                headPitchDeg = pose.headPitchDeg,
                eyeYaw = pose.eyeYaw,
                eyePitch = pose.eyePitch,
                custom = true,
            )
            calibration = next
            ioExecutor.execute {
                runCatching { Kept.own(AttentionItem.type).write(CAL_KEY, next.encode(), System.currentTimeMillis()) }
            }
            publishSnapshot()
            Ticker.refresh(AttentionItem.type)
        }
    }

    fun resetCalibration() {
        postMain {
            calibration = AttentionCalibration()
            ioExecutor.execute {
                runCatching { Kept.own(AttentionItem.type).remove(CAL_KEY) }
            }
            publishSnapshot()
            Ticker.refresh(AttentionItem.type)
        }
    }

    fun resetStats() {
        postMain {
            tracker.resetStats()
            publishSnapshot()
            Ticker.refresh(AttentionItem.type)
        }
    }

    fun setPreviewActive(active: Boolean) {
        postMain {
            previewUsers = (previewUsers + if (active) 1 else -1).coerceAtLeast(0)
            if (previewUsers == 0) _previewBitmap.value = null
        }
    }

    fun settle(why: Settle) {
        postMain {
            when (why) {
                Settle.LEFT_LAYOUT -> {
                    barLive = false
                    if (externalDemand) {
                        reconcile()
                    } else {
                        userEnabled = false
                        setScreenReceiver(false)
                        setAvailabilityWatch(false)
                        main.removeCallbacks(retryResume)
                        busyRetryPending = false
                        stopPipeline(AttentionRunState.OFF)
                        publishSnapshot()
                    }
                }
                Settle.SERVICE_ENDING -> {
                    userEnabled = false
                    barLive = false
                    externalDemand = false
                    setScreenReceiver(false)
                    setAvailabilityWatch(false)
                    main.removeCallbacks(retryResume)
                    busyRetryPending = false
                    stopPipeline(AttentionRunState.OFF)
                    publishSnapshot()
                }
                Settle.SERVICE_STARTED -> Unit
            }
        }
    }

    internal fun resetForTest() {
        postMain {
            userEnabled = false
            barLive = false
            externalDemand = false
            screenLocked = false
            busyRetryPending = false
            previewUsers = 0
            calibrationLoaded = false
            calibration = AttentionCalibration()
            smoothedFps = 0f
            lastFrameTickMs = 0L
            lastErrorDetail = null
            lastBarSummary = null
            tracker.pauseTiming()
            tracker.resetStats()
            setScreenReceiver(false)
            setAvailabilityWatch(false)
            main.removeCallbacks(retryResume)
            stopPipeline(AttentionRunState.OFF)
            publishSnapshot()
        }
    }

    private fun reconcile() {
        if (!userEnabled) {
            stopPipeline(AttentionRunState.OFF)
            setAvailabilityWatch(false)
            publishSnapshot()
            return
        }
        val effectivelyLive = barLive || externalDemand
        if (!effectivelyLive || screenLocked) {
            stopPipeline(AttentionRunState.PAUSED_HIDDEN)
            setAvailabilityWatch(false)
            publishSnapshot()
            return
        }
        if (!permissionCheck()) {
            stopPipeline(AttentionRunState.NO_PERMISSION)
            setAvailabilityWatch(false)
            publishSnapshot()
            return
        }
        if (MirrorOpen.now) {
            stopPipeline(AttentionRunState.PAUSED_BUSY)
            publishSnapshot()
            return
        }
        if (activeCamera != null) return
        startPipeline()
    }

    private fun startPipeline() {
        setAvailabilityWatch(false)
        main.removeCallbacks(retryResume)
        busyRetryPending = false
        lastFrameTickMs = 0L
        smoothedFps = 0f
        lastErrorDetail = null

        val gen = sessionGen.incrementAndGet()
        runState = AttentionRunState.STARTING
        publishSnapshot()

        val openCamera = {
            if (gen == sessionGen.get() && activeCamera == null) {
                openCameraForSession(gen)
            }
        }
        lastNotifText = "注意力监测启动中"
        fgsActive = fgsControl.start("注意力监测启动中", openCamera)
        if (!fgsActive) openCamera()
    }

    private fun openCameraForSession(gen: Long) {
        val cam = cameraFactory()
        activeCamera = cam
        cam.open(
            onState = { event ->
                if (gen != sessionGen.get()) return@open
                when (event) {
                    AttentionCameraEvent.OPENING -> {
                        runState = AttentionRunState.STARTING
                        publishSnapshot()
                    }
                    AttentionCameraEvent.STREAMING -> {
                        runState = AttentionRunState.RUNNING
                        publishSnapshot()
                    }
                    AttentionCameraEvent.NO_CAMERA -> {
                        stopPipeline(AttentionRunState.NO_CAMERA)
                        publishSnapshot()
                    }
                    AttentionCameraEvent.REFUSED -> {
                        lastErrorDetail = cam.lastError
                        stopPipeline(AttentionRunState.REFUSED)
                        publishSnapshot()
                    }
                    AttentionCameraEvent.BUSY -> {
                        stopPipeline(AttentionRunState.PAUSED_BUSY)
                        setAvailabilityWatch(true)
                        publishSnapshot()
                    }
                    AttentionCameraEvent.FAILED -> {
                        lastErrorDetail = cam.lastError
                        stopPipeline(AttentionRunState.FAILED)
                        publishSnapshot()
                    }
                }
            },
            onFrame = { bitmap, nowMs ->
                if (gen != sessionGen.get() || !analyzing.compareAndSet(false, true)) {
                    bitmap.recycle()
                    return@open
                }
                mlExecutor.execute {
                    try {
                        if (gen != sessionGen.get()) {
                            bitmap.recycle()
                            return@execute
                        }
                        val analyzer = activeAnalyzer ?: try {
                            analyzerFactory().also { activeAnalyzer = it }
                        } catch (t: Throwable) {
                            Log.e(Env.TAG, "attention: analyzer init failed", t)
                            bitmap.recycle()
                            val root = t.cause ?: t
                            val typeTag = if (root !== t) "${t.javaClass.simpleName}/${root.javaClass.simpleName}" else t.javaClass.simpleName
                            val msg = (root.message ?: t.message)?.take(100).orEmpty()
                            val detail = "$typeTag: $msg".trimEnd(':', ' ')
                            postMain {
                                if (gen == sessionGen.get()) {
                                    lastErrorDetail = detail
                                    stopPipeline(AttentionRunState.FAILED)
                                    publishSnapshot()
                                }
                            }
                            return@execute
                        }
                        val sample = analyzer.analyze(bitmap, nowMs)
                        if (previewUsers > 0 && gen == sessionGen.get()) {
                            _previewBitmap.value = bitmap
                        } else {
                            bitmap.recycle()
                        }
                        postMain {
                            if (gen != sessionGen.get() || !userEnabled || (runState != AttentionRunState.RUNNING && runState != AttentionRunState.STARTING)) {
                                return@postMain
                            }
                            runState = AttentionRunState.RUNNING
                            if (lastFrameTickMs > 0L && nowMs > lastFrameTickMs) {
                                val instFps = 1000f / (nowMs - lastFrameTickMs).toFloat()
                                smoothedFps = if (smoothedFps == 0f) instFps else smoothedFps * 0.7f + instFps * 0.3f
                            }
                            lastFrameTickMs = nowMs
                            val sens = currentSensitivity()
                            val snap = tracker.step(sample, nowMs, sens, calibration, smoothedFps)
                            _state.value = snap
                            onSnapshotUpdated?.invoke(snap)
                            updateFgsText(snap)
                            val summary = Triple(snap.runState, snap.direction, snap.alerting)
                            if (summary != lastBarSummary) {
                                lastBarSummary = summary
                                Ticker.refresh(AttentionItem.type)
                            }
                        }
                    } catch (t: Throwable) {
                        Log.e(Env.TAG, "attention: frame pipeline failed", t)
                        bitmap.recycle()
                    } finally {
                        analyzing.set(false)
                    }
                }
            },
        )
    }

    private fun stopPipeline(nextState: AttentionRunState) {
        sessionGen.incrementAndGet()
        runState = nextState
        tracker.pauseTiming()
        activeCamera?.let { runCatching { it.close() } }
        activeCamera = null
        val toClose = activeAnalyzer
        activeAnalyzer = null
        if (toClose != null) {
            mlExecutor.execute { runCatching { toClose.close() } }
        }
        if (fgsActive) {
            fgsControl.stop()
            fgsActive = false
            lastNotifText = null
        }
        _previewBitmap.value = null
    }

    private fun publishSnapshot() {
        val snap = tracker.snapshot(
            runState = runState,
            userEnabled = userEnabled,
            cal = calibration,
            fps = if (runState == AttentionRunState.RUNNING) smoothedFps else 0f,
            nowMs = Now.elapsed(),
            sensitivity = currentSensitivity(),
            errorDetail = lastErrorDetail,
        )
        _state.value = snap
        onSnapshotUpdated?.invoke(snap)
        lastBarSummary = Triple(snap.runState, snap.direction, snap.alerting)
        Ticker.refresh(AttentionItem.type)
    }

    private fun updateFgsText(snap: AttentionSnapshot) {
        if (!fgsActive || snap.runState != AttentionRunState.RUNNING) return
        val text = "状态：${snap.direction.label}（专注率 ${snap.stats.focusPercent}%）"
        if (text != lastNotifText) {
            lastNotifText = text
            fgsControl.update(text)
        }
    }

    private fun scheduleRetry(delayMs: Long) {
        if (busyRetryPending) return
        busyRetryPending = true
        main.postDelayed(retryResume, delayMs)
    }

    private fun setScreenReceiver(register: Boolean) {
        if (register == screenReceiverRegistered) return
        runCatching {
            if (register) {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                }
                Env.app.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                Env.app.unregisterReceiver(screenReceiver)
            }
            screenReceiverRegistered = register
        }.onFailure { e ->
            Log.w(Env.TAG, "attention: screen receiver error: ${e.javaClass.simpleName}")
        }
    }

    private fun setAvailabilityWatch(register: Boolean) {
        if (register == availabilityRegistered) return
        runCatching {
            val cm = Env.app.getSystemService(CameraManager::class.java) ?: return
            if (register) cm.registerAvailabilityCallback(availabilityCallback, main)
            else cm.unregisterAvailabilityCallback(availabilityCallback)
            availabilityRegistered = register
        }
    }

    private const val CAL_KEY = "cal"
}
