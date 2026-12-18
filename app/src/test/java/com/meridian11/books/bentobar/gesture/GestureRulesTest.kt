package com.meridian11.books.bentobar.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureRulesTest {
    @Test
    fun clampsStayWithinSafeBounds() {
        assertEquals(8f, GestureRules.clampMinSwipeMm(1f), 0.001f)
        assertEquals(40f, GestureRules.clampMinSwipeMm(99f), 0.001f)
        assertEquals(GestureConfig.DEFAULT_MIN_SWIPE_MM, GestureRules.clampMinSwipeMm(Float.NaN), 0.001f)

        assertEquals(0f, GestureRules.clampEdgeMarginMm(-5f), 0.001f)
        assertEquals(15f, GestureRules.clampEdgeMarginMm(30f), 0.001f)

        assertEquals(1.2f, GestureRules.clampAxisLockRatio(0.5f), 0.001f)
        assertEquals(2.5f, GestureRules.clampAxisLockRatio(5.0f), 0.001f)

        assertEquals(0, GestureRules.clampArmStableMs(-10))
        assertEquals(150, GestureRules.clampArmStableMs(500))

        assertEquals(0, GestureRules.clampDropGraceMs(-1))
        assertEquals(200, GestureRules.clampDropGraceMs(999))
    }

    @Test
    fun jsonRoundTripPreservesAndSanitizesConfig() {
        val original = GestureConfig(
            enabled = true,
            minSwipeMm = 22f,
            edgeMarginMm = 4f,
            axisLockRatio = 1.9f,
            armStableMs = 30,
            dropGraceMs = 45,
            naturalDirection = false,
            verticalEnabled = true,
            cooldownReleaseAll = false,
            backend = GestureBackend.WMSHELL,
            devicePath = "/dev/input/event4",
        )
        val restored = GestureRules.fromJson(GestureRules.toJson(original))
        assertEquals(original, restored)
    }

    @Test
    fun corruptJsonFallsBackToDefaults() {
        assertEquals(GestureConfig(), GestureRules.fromJson(null))
        assertEquals(GestureConfig(), GestureRules.fromJson("not-json"))
        val dirty = GestureRules.fromJson("""{"minSwipeMm":1000,"backend":"unknown","enabled":true}""")
        assertTrue(dirty.enabled)
        assertEquals(40f, dirty.minSwipeMm, 0.001f)
        assertEquals(GestureBackend.UINPUT, dirty.backend)
    }

    @Test
    fun daemonRunGateRequiresEnabledAndShizukuReady() {
        val on = GestureConfig(enabled = true)
        val off = GestureConfig(enabled = false)
        assertFalse(GestureRules.shouldRunDaemon(off, shizukuAlive = true, shizukuGranted = true))
        assertFalse(GestureRules.shouldRunDaemon(on, shizukuAlive = false, shizukuGranted = true))
        assertFalse(GestureRules.shouldRunDaemon(on, shizukuAlive = true, shizukuGranted = false))
        assertTrue(GestureRules.shouldRunDaemon(on, shizukuAlive = true, shizukuGranted = true))
    }

    @Test
    fun lockscreenAndScreenOffPauseRecognition() {
        assertTrue(GestureRules.shouldPauseForDeviceState(interactive = false, keyguardLocked = false))
        assertTrue(GestureRules.shouldPauseForDeviceState(interactive = true, keyguardLocked = true))
        assertFalse(GestureRules.shouldPauseForDeviceState(interactive = true, keyguardLocked = false))
    }

    @Test
    fun naturalDirectionMapsLeftSwipeToNextDesktop() {
        assertEquals(+1, GestureRules.desktopDeltaForGesture(GestureConfig.GESTURE_SWIPE_LEFT, naturalDirection = true))
        assertEquals(-1, GestureRules.desktopDeltaForGesture(GestureConfig.GESTURE_SWIPE_RIGHT, naturalDirection = true))
        assertEquals(-1, GestureRules.desktopDeltaForGesture(GestureConfig.GESTURE_SWIPE_LEFT, naturalDirection = false))
        assertEquals(+1, GestureRules.desktopDeltaForGesture(GestureConfig.GESTURE_SWIPE_RIGHT, naturalDirection = false))
        assertEquals(0, GestureRules.desktopDeltaForGesture(GestureConfig.GESTURE_SWIPE_UP, naturalDirection = true))
    }
}
