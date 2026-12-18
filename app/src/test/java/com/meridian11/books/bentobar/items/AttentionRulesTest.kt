package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.util.Sym
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class AttentionRulesTest {

    private fun yawMatrix(yawRad: Float): FloatArray {
        // Canonical rotation around +Y: +X is subject's left, +Z is forward toward camera.
        // Turning to subject's left moves +Z toward +X (fx = sin(yaw) > 0 when yaw > 0).
        val c = cos(yawRad)
        val s = sin(yawRad)
        return floatArrayOf(
            c, 0f, -s, 0f,
            0f, 1f, 0f, 0f,
            s, 0f, c, 0f,
            0f, 0f, -0.5f, 1f,
        )
    }

    private fun pitchMatrix(pitchRad: Float): FloatArray {
        // Column-major rotation around +X: tilting head up moves +Z toward +Y (col 2: [0, sin(pitch), cos(pitch)]).
        val c = cos(pitchRad)
        val s = sin(pitchRad)
        return floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, c, -s, 0f,
            0f, s, c, 0f,
            0f, 0f, -0.5f, 1f,
        )
    }

    @Test fun poseExtractionMapsHeadAndEyeDirectionsConsistently() {
        val neutral = AttentionRules.extractPose(yawMatrix(0f), emptyMap())
        assertEquals(0f, neutral.headYawDeg, 0.1f)
        assertEquals(0f, neutral.headPitchDeg, 0.1f)
        assertEquals(0f, neutral.eyeYaw, 0.01f)
        assertEquals(0f, neutral.eyePitch, 0.01f)

        // Subject turns head 25° toward their left (+X in unmirrored image -> fx > 0 -> user-centric yaw < 0).
        val headLeft = AttentionRules.extractPose(yawMatrix(Math.toRadians(25.0).toFloat()), emptyMap())
        assertEquals(-25f, headLeft.headYawDeg, 0.5f)

        // Subject turns head 25° toward their right (fx < 0 -> user-centric yaw > 0).
        val headRight = AttentionRules.extractPose(yawMatrix(Math.toRadians(-25.0).toFloat()), emptyMap())
        assertEquals(25f, headRight.headYawDeg, 0.5f)

        // Subject tilts head down 20° (fy < 0 -> user-centric pitch < 0).
        val headDown = AttentionRules.extractPose(pitchMatrix(Math.toRadians(-20.0).toFloat()), emptyMap())
        assertEquals(-20f, headDown.headPitchDeg, 0.5f)

        // Subject tilts head up 20° (fy > 0 -> user-centric pitch > 0).
        val headUp = AttentionRules.extractPose(pitchMatrix(Math.toRadians(20.0).toFloat()), emptyMap())
        assertEquals(20f, headUp.headPitchDeg, 0.5f)

        // Eyes only looking left & down.
        val gaze = AttentionRules.extractPose(
            yawMatrix(0f),
            mapOf(
                "eyeLookOutLeft" to 0.8f,
                "eyeLookInRight" to 0.8f,
                "eyeLookDownLeft" to 0.7f,
                "eyeLookDownRight" to 0.7f,
            ),
        )
        assertTrue(gaze.eyeYaw < -0.7f)
        assertTrue(gaze.eyePitch < -0.6f)
    }

    @Test fun classificationDistinguishesAllSixStatesAndIgnoresBlinking() {
        val cal = AttentionCalibration(headYawDeg = 0f, headPitchDeg = 0f, eyeYaw = 0f, eyePitch = 0f, custom = true)
        fun sample(yaw: Float = 0f, pitch: Float = 0f, eyeYaw: Float = 0f, eyePitch: Float = 0f) =
            FaceSample(present = true, pose = AttentionPose(yaw, pitch, eyeYaw, eyePitch))

        assertEquals(AttentionDirection.AWAY, AttentionRules.classifyRaw(FaceSample(present = false), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.FOCUSED, AttentionRules.classifyRaw(sample(0f, 0f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.LEFT, AttentionRules.classifyRaw(sample(yaw = -24f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.RIGHT, AttentionRules.classifyRaw(sample(yaw = 24f), cal, AttentionDirection.FOCUSED))
        // Moderate downward gaze onto the laptop screen stays FOCUSED; only genuinely deep downward gaze hits DOWN.
        assertEquals(AttentionDirection.FOCUSED, AttentionRules.classifyRaw(sample(pitch = -14f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.DOWN, AttentionRules.classifyRaw(sample(pitch = -26f), cal, AttentionDirection.FOCUSED))
        // Slight head upward tilt (+16°) onto external monitor triggers UP.
        assertEquals(AttentionDirection.UP, AttentionRules.classifyRaw(sample(pitch = 16f), cal, AttentionDirection.FOCUSED))

        // Vertical stays eye-primary (UP/DOWN); horizontal keeps normal eye-scan FOCUSED until a
        // clear head turn, head + eye trend, or pronounced extreme eye deflection occurs.
        assertEquals(AttentionDirection.UP, AttentionRules.classifyRaw(sample(eyePitch = 0.26f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.DOWN, AttentionRules.classifyRaw(sample(eyePitch = -0.38f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.FOCUSED, AttentionRules.classifyRaw(sample(eyeYaw = -0.40f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.FOCUSED, AttentionRules.classifyRaw(sample(eyeYaw = 0.40f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.FOCUSED, AttentionRules.classifyRaw(sample(yaw = -5f, eyeYaw = -0.35f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.LEFT, AttentionRules.classifyRaw(sample(yaw = -15f, eyeYaw = -0.30f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.LEFT, AttentionRules.classifyRaw(sample(eyeYaw = -0.76f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.RIGHT, AttentionRules.classifyRaw(sample(eyeYaw = 0.76f), cal, AttentionDirection.FOCUSED))

        // Combined: slight head tilt (+10°) + upward eye gaze (+0.12) triggers UP;
        // whereas head tilted (+8°) while eyes look down (-0.20) at the laptop screen stays FOCUSED.
        assertEquals(AttentionDirection.UP, AttentionRules.classifyRaw(sample(pitch = 10f, eyePitch = 0.12f), cal, AttentionDirection.FOCUSED))
        assertEquals(AttentionDirection.FOCUSED, AttentionRules.classifyRaw(sample(pitch = 8f, eyePitch = -0.20f), cal, AttentionDirection.FOCUSED))
        // Straight-at-webcam gaze (0, 0) lies inside the vertical dead-zone and holds UP;
        // looking slightly downward onto the laptop screen (pitch = -8° or eyePitch = -0.10) returns FOCUSED.
        assertEquals(AttentionDirection.UP, AttentionRules.classifyRaw(sample(pitch = 0f, eyePitch = 0f), cal, AttentionDirection.UP))
        assertEquals(AttentionDirection.FOCUSED, AttentionRules.classifyRaw(sample(pitch = -8f, eyePitch = 0f), cal, AttentionDirection.UP))
        assertEquals(AttentionDirection.FOCUSED, AttentionRules.classifyRaw(sample(pitch = 0f, eyePitch = -0.10f), cal, AttentionDirection.UP))

        // Eyes-closed blendshapes are NOT in AttentionPose and have zero effect.
        val poseWithBlink = AttentionRules.extractPose(
            yawMatrix(0f),
            mapOf("eyeBlinkLeft" to 1.0f, "eyeBlinkRight" to 1.0f),
        )
        assertEquals(AttentionDirection.FOCUSED, AttentionRules.classifyRaw(FaceSample(present = true, pose = poseWithBlink), cal, AttentionDirection.FOCUSED))
    }

    @Test fun trackerDebouncesLeavingReturningAndSwitchingAndEscalatesAlert() {
        val cal = AttentionCalibration(headYawDeg = 0f, headPitchDeg = 0f, eyeYaw = 0f, eyePitch = 0f, custom = true)
        val sens = AttentionSensitivity.BALANCED // leaveMs = 1500, alertMs = 15000, returnMs = 500
        val tracker = AttentionTracker()

        val focused = FaceSample(present = true, pose = AttentionPose(0f, 0f, 0f, 0f))
        val left = FaceSample(present = true, pose = AttentionPose(-28f, 0f, 0f, 0f))
        val down = FaceSample(present = true, pose = AttentionPose(0f, -34f, 0f, 0f))
        val away = FaceSample(present = false)

        // Start focused at t = 0
        var res = tracker.step(focused, 0L, sens, cal)
        assertEquals(AttentionDirection.FOCUSED, res.direction)
        assertFalse(res.alerting)

        // Brief glance away (< 1500ms) stays FOCUSED (realistic ~3.5 FPS samples).
        res = tracker.step(left, 300L, sens, cal)
        res = tracker.step(left, 600L, sens, cal)
        res = tracker.step(left, 1_500L, sens, cal)
        assertEquals(AttentionDirection.FOCUSED, res.direction)

        // Sustained off-screen reaches 1500ms -> transitions to LEFT.
        res = tracker.step(left, 2_200L, sens, cal)
        assertEquals(AttentionDirection.LEFT, res.direction)
        assertFalse(res.alerting)

        // Switch from LEFT to DOWN preserves awaySinceMs and switches cleanly after ~500ms.
        res = tracker.step(down, 2_500L, sens, cal)
        res = tracker.step(down, 2_800L, sens, cal)
        assertEquals(AttentionDirection.LEFT, res.direction)
        res = tracker.step(down, 3_400L, sens, cal)
        assertEquals(AttentionDirection.DOWN, res.direction)
        assertFalse(res.alerting)

        // Continuously off-screen past alertMs (15000ms from 2200ms = 17200ms) -> alerting = true.
        res = tracker.step(away, 17_300L, sens, cal)
        res = tracker.step(away, 17_900L, sens, cal)
        assertEquals(AttentionDirection.AWAY, res.direction)
        assertTrue(res.alerting)

        // Looking back for < 500ms doesn't clear away yet; >= 500ms restores FOCUSED and clears alert.
        res = tracker.step(focused, 18_200L, sens, cal)
        assertEquals(AttentionDirection.AWAY, res.direction)
        res = tracker.step(focused, 18_800L, sens, cal)
        assertEquals(AttentionDirection.FOCUSED, res.direction)
        assertFalse(res.alerting)
    }

    @Test fun sessionStatsAccumulateAndCanBeReset() {
        val cal = AttentionCalibration(headYawDeg = 0f, headPitchDeg = 0f, eyeYaw = 0f, eyePitch = 0f, custom = true)
        val sens = AttentionSensitivity.FAST // leaveMs = 500, returnMs = 300
        val tracker = AttentionTracker()
        val focused = FaceSample(present = true, pose = AttentionPose(0f, 0f, 0f, 0f))
        val right = FaceSample(present = true, pose = AttentionPose(30f, 0f, 0f, 0f))

        tracker.step(focused, 0L, sens, cal)
        tracker.step(focused, 2_000L, sens, cal)
        tracker.step(right, 2_300L, sens, cal)
        tracker.step(right, 2_600L, sens, cal)
        val afterRight = tracker.step(right, 3_200L, sens, cal)
        assertEquals(3_200L, afterRight.stats.totalMs)
        assertTrue(afterRight.stats.focusedMs >= 2_000L)
        assertEquals(AttentionDirection.RIGHT, afterRight.direction)

        tracker.resetStats()
        val cleared = tracker.snapshot(AttentionRunState.RUNNING, userEnabled = true, cal = cal, fps = 3.5f)
        assertEquals(0L, cleared.stats.totalMs)
        assertEquals(0L, cleared.stats.focusedMs)
    }

    @Test fun calibrationRoundTripsThroughText() {
        val cal = AttentionCalibration(headYawDeg = 2.5f, headPitchDeg = -8.25f, eyeYaw = -0.12f, eyePitch = 0.08f, custom = true)
        val decoded = AttentionCalibration.decode(cal.encode())
        assertNotNull(decoded)
        assertEquals(cal.headYawDeg, decoded!!.headYawDeg, 0.001f)
        assertEquals(cal.headPitchDeg, decoded.headPitchDeg, 0.001f)
        assertEquals(cal.eyeYaw, decoded.eyeYaw, 0.001f)
        assertEquals(cal.eyePitch, decoded.eyePitch, 0.001f)
        assertTrue(decoded.custom)
        assertNull(AttentionCalibration.decode("corrupt"))
    }

    @Test fun irisGazeExtractsEyeDirectionAndFusesIntoPose() {
        val a1 = 0.40f to 0.50f
        val a2 = 0.44f to 0.50f
        val b1 = 0.56f to 0.50f
        val b2 = 0.60f to 0.50f
        val ar = 16f / 9f

        // Centered iris -> near zero
        val center = AttentionRules.extractIrisGaze(a1, a2, 0.42f to 0.50f, b1, b2, 0.58f to 0.50f, ar)
        assertNotNull(center)
        assertEquals(0f, center!!.first, 0.01f)
        assertEquals(0f, center.second, 0.01f)

        // Subject looks LEFT -> in unmirrored frame iris shifts toward +X (right of socket center)
        val lookLeft = AttentionRules.extractIrisGaze(a1, a2, 0.432f to 0.50f, b1, b2, 0.592f to 0.50f, ar)!!
        assertTrue("looking left gives negative irisYaw: ${lookLeft.first}", lookLeft.first < -0.5f)

        // Subject looks UP -> iris shifts toward -Y (smaller y)
        val lookUp = AttentionRules.extractIrisGaze(a1, a2, 0.42f to 0.485f, b1, b2, 0.58f to 0.485f, ar)!!
        assertTrue("looking up gives positive irisPitch: ${lookUp.second}", lookUp.second > 0.5f)

        // Fusion into extractPose overrides flat blendshapes
        val fused = AttentionRules.extractPose(yawMatrix(0f), emptyMap(), irisGaze = lookLeft)
        assertTrue(fused.eyeYaw < -0.4f)
    }

    @Test fun analysisSizePrefers720pAndCapsAbove() {
        val sizes = listOf(3840 to 2160, 1920 to 1080, 1280 to 720, 640 to 480, 320 to 240, 160 to 120)
        assertEquals(1280 to 720, AttentionRules.pickAnalysisSize(sizes))
        assertEquals(960 to 720, AttentionRules.pickAnalysisSize(listOf(1920 to 1080, 960 to 720, 640 to 360)))
        assertNull(AttentionRules.pickAnalysisSize(emptyList()))
    }

    @Test fun barStateReflectsRunStatesDirectionsTonesAndDuration() {
        val off = AttentionRules.barState(AttentionSnapshot(runState = AttentionRunState.OFF), nowMs = 1_000L, showDuration = false)
        assertEquals(Sym.VISIBILITY_OFF, off.icon)
        assertFalse(off.filled)
        assertNull(off.text)
        assertFalse(off.active)
        assertEquals(Tone.NORMAL, off.tone)
        assertEquals("Attention monitor off", off.desc)
        assertEquals("Attention monitor off (click to turn on)", off.tooltip)

        val focused = AttentionRules.barState(
            AttentionSnapshot(
                runState = AttentionRunState.RUNNING,
                userEnabled = true,
                direction = AttentionDirection.FOCUSED,
                directionSinceMs = 0L,
            ),
            nowMs = 65_000L,
            showDuration = true,
        )
        assertEquals(Sym.VISIBILITY, focused.icon)
        assertTrue(focused.filled)
        assertEquals("Focused 1m", focused.text)
        assertEquals("Attention: Focused", focused.desc)
        assertEquals("Attention: Focused", focused.tooltip)
        assertFalse(focused.active)
        assertEquals(Tone.NORMAL, focused.tone)

        val warnLeft = AttentionRules.barState(
            AttentionSnapshot(
                runState = AttentionRunState.RUNNING,
                userEnabled = true,
                direction = AttentionDirection.LEFT,
                alerting = false,
                directionSinceMs = 1_000L,
            ),
            nowMs = 5_000L,
            showDuration = false,
        )
        assertEquals(Sym.ARROW_BACK, warnLeft.icon)
        assertEquals("Left", warnLeft.text)
        assertTrue(warnLeft.active)
        assertEquals(Tone.WARN, warnLeft.tone)

        val alertAway = AttentionRules.barState(
            AttentionSnapshot(
                runState = AttentionRunState.RUNNING,
                userEnabled = true,
                direction = AttentionDirection.AWAY,
                alerting = true,
                directionSinceMs = 0L,
                stats = AttentionStats(totalMs = 10_000L, focusedMs = 8_000L),
            ),
            nowMs = 20_000L,
            showDuration = true,
        )
        assertEquals("Away 20s", alertAway.text)
        assertEquals("Attention: Away (focus rate 80%)", alertAway.tooltip)
        assertEquals(Tone.ALERT, alertAway.tone)
        assertTrue(alertAway.active)

        val failedWithDetail = AttentionRules.barState(
            AttentionSnapshot(runState = AttentionRunState.FAILED, errorDetail = "timeout"),
            nowMs = 1_000L,
            showDuration = false,
        )
        assertEquals("Error", failedWithDetail.text)
        assertEquals("Attention monitor error: timeout", failedWithDetail.tooltip)
    }

    @Test fun englishDefaultsAndLocaleFilesHaveZeroHanAndExactParity() {
        val hanRegex = Regex("\\p{IsHan}")
        for (dir in AttentionDirection.entries) {
            assertFalse("${dir.name} default label contains Han: ${dir.label}", hanRegex.containsMatchIn(dir.label))
        }
        assertEquals(listOf("Fast", "Balanced", "Relaxed"), AttentionSensitivity.entries.map { it.label })
        for (runState in AttentionRunState.entries) {
            val st = AttentionRules.barState(AttentionSnapshot(runState = runState), nowMs = 5_000L, showDuration = true)
            listOfNotNull(st.text, st.desc, st.tooltip).forEach { s ->
                assertFalse("$runState contains Han: $s", hanRegex.containsMatchIn(s))
            }
        }

        val enPath = "src/main/res/values/strings_attention.xml"
        val zhPath = "src/main/res/values-zh-rCN/strings_attention.xml"
        val enNames = StringFiles.names(enPath)
        val zhNames = StringFiles.names(zhPath)
        assertEquals("EN and ZH-CN strings_attention.xml keys must match in order", enNames, zhNames)
        enNames.forEach { name ->
            assertTrue(
                "Invalid prefix for $name",
                name.startsWith("attention_") || name.startsWith("item_attention_") || name.startsWith("trigger_attention"),
            )
        }

        val enTexts = StringFiles.file(enPath)
        val zhTexts = StringFiles.file(zhPath)
        assertEquals(enNames.toSet(), enTexts.keys)
        assertEquals(zhNames.toSet(), zhTexts.keys)

        val placeholderRegex = Regex("""%(?:\d+\$)?[+\-# 0,(]*(?:\d+)?(?:\.\d+)?[a-zA-Z%]""")
        for (key in enNames) {
            val enVal = enTexts.getValue(key)
            val zhVal = zhTexts.getValue(key)
            assertFalse("$key in values/strings_attention.xml must not contain Han: $enVal", hanRegex.containsMatchIn(enVal))
            assertFalse("$key in values/strings_attention.xml must use Unicode ellipsis: $enVal", "..." in enVal)
            assertFalse("$key in values-zh-rCN/strings_attention.xml must use Unicode ellipsis: $zhVal", "..." in zhVal)
            val enPlaceholders = placeholderRegex.findAll(enVal).map { it.value }.sorted().toList()
            val zhPlaceholders = placeholderRegex.findAll(zhVal).map { it.value }.sorted().toList()
            assertEquals("Placeholders mismatch for $key", enPlaceholders, zhPlaceholders)
        }
    }

    @Test fun attentionOpenCoordinatesWithInUseRules() {
        val first = AttentionOpen.take()
        assertTrue(AttentionOpen.now)
        val second = AttentionOpen.take()
        AttentionOpen.leave(first)
        assertTrue(AttentionOpen.now)
        assertFalse(InUseRules.step(InUse(), camerasBusy = 1, ownCamera = AttentionOpen.now, recordings = 0, muted = false, now = 10L).camera)
        assertTrue(InUseRules.step(InUse(), camerasBusy = 2, ownCamera = AttentionOpen.now, recordings = 0, muted = false, now = 10L).camera)
        AttentionOpen.leave(second)
        assertFalse(AttentionOpen.now)
    }

    @Test fun levelCameraDeadZoneHoldsFocusOrUpAndRequiresDownwardGazeToReturn() {
        val defaultCal = AttentionCalibration()
        val levelGaze = FaceSample(present = true, pose = AttentionPose(0f, 0f, 0f, 0f))
        val upGaze = FaceSample(present = true, pose = AttentionPose(0f, 18f, 0f, 0.20f))
        val laptopScreenGaze = FaceSample(present = true, pose = AttentionPose(0f, -10f, 0f, -0.10f))

        // 1. Uncalibrated: level gaze holds FOCUSED when FOCUSED, and holds UP when confirmed UP
        assertEquals(
            AttentionDirection.FOCUSED,
            AttentionRules.classifyRaw(levelGaze, defaultCal, AttentionDirection.FOCUSED, AttentionDirection.FOCUSED),
        )
        assertEquals(
            AttentionDirection.UP,
            AttentionRules.classifyRaw(upGaze, defaultCal, AttentionDirection.FOCUSED, AttentionDirection.FOCUSED),
        )
        assertEquals(
            AttentionDirection.UP,
            AttentionRules.classifyRaw(levelGaze, defaultCal, AttentionDirection.UP, AttentionDirection.UP),
        )
        assertEquals(
            AttentionDirection.FOCUSED,
            AttentionRules.classifyRaw(laptopScreenGaze, defaultCal, AttentionDirection.UP, AttentionDirection.UP),
        )

        // 2. Calibrated downward on the laptop screen center: straight-at-webcam gaze (0, 0) still stays in dead-zone
        val downCal = AttentionCalibration(headPitchDeg = -10f, eyePitch = -0.12f, custom = true)
        assertEquals(
            AttentionDirection.UP,
            AttentionRules.classifyRaw(levelGaze, downCal, AttentionDirection.UP, AttentionDirection.UP),
        )
        val calReturnSample = FaceSample(present = true, pose = AttentionPose(0f, -10f, 0f, -0.12f))
        assertEquals(
            AttentionDirection.FOCUSED,
            AttentionRules.classifyRaw(calReturnSample, downCal, AttentionDirection.UP, AttentionDirection.UP),
        )

        // 3. Tracker temporal checks: brief unconfirmed UP glance does not latch in dead-zone; confirmed UP does
        val sens = AttentionSensitivity.BALANCED // leaveMs=1500, returnMs=500
        val tracker = AttentionTracker()
        assertEquals(AttentionDirection.FOCUSED, tracker.step(levelGaze, 0L, sens, defaultCal).direction)
        // Brief glance up for 400ms then back to level webcam gaze -> never enters UP
        assertEquals(AttentionDirection.FOCUSED, tracker.step(upGaze, 400L, sens, defaultCal).direction)
        assertEquals(AttentionDirection.FOCUSED, tracker.step(levelGaze, 1_000L, sens, defaultCal).direction)
        assertEquals(AttentionDirection.FOCUSED, tracker.step(levelGaze, 2_500L, sens, defaultCal).direction)

        // Sustained UP past leaveMs (1500ms) -> confirmed UP; returning to level gaze holds UP for 3s+
        tracker.step(upGaze, 3_000L, sens, defaultCal)
        tracker.step(upGaze, 4_000L, sens, defaultCal)
        val confirmedUp = tracker.step(upGaze, 4_700L, sens, defaultCal)
        assertEquals(AttentionDirection.UP, confirmedUp.direction)

        tracker.step(levelGaze, 5_500L, sens, defaultCal)
        val stillUpInDeadZone = tracker.step(levelGaze, 8_000L, sens, defaultCal)
        assertEquals(AttentionDirection.UP, stillUpInDeadZone.direction)

        // Dropping gaze slightly down onto the laptop screen returns cleanly to FOCUSED after returnMs (500ms)
        tracker.step(laptopScreenGaze, 8_200L, sens, defaultCal)
        val backFocused = tracker.step(laptopScreenGaze, 8_800L, sens, defaultCal)
        assertEquals(AttentionDirection.FOCUSED, backFocused.direction)

        // 4. LEFT/RIGHT behind-screen dead-zone: level gaze holds LEFT/RIGHT instead of dropping to FOCUSED
        assertEquals(
            AttentionDirection.LEFT,
            AttentionRules.classifyRaw(levelGaze, defaultCal, AttentionDirection.LEFT, AttentionDirection.LEFT),
        )
        assertEquals(
            AttentionDirection.RIGHT,
            AttentionRules.classifyRaw(levelGaze, defaultCal, AttentionDirection.RIGHT, AttentionDirection.RIGHT),
        )
        assertEquals(
            AttentionDirection.FOCUSED,
            AttentionRules.classifyRaw(laptopScreenGaze, defaultCal, AttentionDirection.LEFT, AttentionDirection.LEFT),
        )
        assertEquals(
            AttentionDirection.FOCUSED,
            AttentionRules.classifyRaw(laptopScreenGaze, defaultCal, AttentionDirection.RIGHT, AttentionDirection.RIGHT),
        )
    }
}
