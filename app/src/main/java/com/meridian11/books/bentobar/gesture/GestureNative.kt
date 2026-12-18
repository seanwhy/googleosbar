package com.meridian11.books.bentobar.gesture

/** JNI bridge into `libgb_gesture.so` (C11 MT-B engine, evdev discovery, and trigger daemon). */
object GestureNative {
    interface Callback {
        fun onGesture(gestureType: Int, activeFingers: Int, dxMm: Float, dyMm: Float, timestampUs: Long)
        fun onStatusChanged(running: Boolean, devicePath: String, deviceName: String, error: String)
    }

    @Volatile
    var loaded: Boolean = false
        private set

    init {
        loaded = try {
            System.loadLibrary("gb_gesture")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    @JvmStatic external fun nativeVersion(): String
    @JvmStatic external fun nativeProbeDevices(): String
    @JvmStatic external fun nativeCreateEngine(): Long
    @JvmStatic external fun nativeDestroyEngine(handle: Long)
    @JvmStatic external fun nativeConfigureEngine(
        handle: Long,
        enabled: Boolean,
        minSwipeMm: Float,
        edgeMarginMm: Float,
        axisLockRatio: Float,
        armStableMs: Int,
        dropGraceMs: Int,
        naturalDir: Boolean,
        verticalEnabled: Boolean,
        cooldownReleaseAll: Boolean,
        backend: Int,
    )

    @JvmStatic external fun nativeFeedEvent(handle: Long, tsUs: Long, type: Int, code: Int, value: Int): IntArray

    @JvmStatic external fun nativeStartDaemon(
        devicePath: String,
        enabled: Boolean,
        minSwipeMm: Float,
        edgeMarginMm: Float,
        axisLockRatio: Float,
        armStableMs: Int,
        dropGraceMs: Int,
        naturalDir: Boolean,
        verticalEnabled: Boolean,
        cooldownReleaseAll: Boolean,
        backend: Int,
        callback: Callback,
    ): Long

    @JvmStatic external fun nativeUpdateDaemonConfig(
        handle: Long,
        enabled: Boolean,
        minSwipeMm: Float,
        edgeMarginMm: Float,
        axisLockRatio: Float,
        armStableMs: Int,
        dropGraceMs: Int,
        naturalDir: Boolean,
        verticalEnabled: Boolean,
        cooldownReleaseAll: Boolean,
        backend: Int,
    )

    @JvmStatic external fun nativeSetPaused(handle: Long, paused: Boolean)
    @JvmStatic external fun nativeTriggerTest(handle: Long, gestureType: Int): Boolean
    @JvmStatic external fun nativeGetStatus(handle: Long): String
    @JvmStatic external fun nativeStopDaemon(handle: Long)
}
