package com.meridian11.books.bentobar.items

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class WaveGestureRulesTest {
    private fun openHandSample(
        palmX: Float,
        tipOffsetX: Float = 0f,
        handHeight: Float = 0.28f,
        extendedFingers: Int = 4,
        upright: Boolean = true,
    ) = HandSample(
        present = true,
        wrist = palmX to 0.72f,
        palmCenter = palmX to 0.60f,
        middleTip = (palmX + tipOffsetX) to (if (upright) 0.44f else 0.78f),
        extendedFingers = extendedFingers,
        handHeight = handHeight,
        upright = upright,
        aspectRatio = 16f / 9f,
    )

    private fun buildSyntheticLandmarks(tiltDeg: Float = 0f, closedFist: Boolean = false): List<Pair<Float, Float>> {
        val rad = Math.toRadians(tiltDeg.toDouble()).toFloat()
        val ar = 16f / 9f
        val wx = 0.50f
        val wy = 0.75f

        fun place(dxNorm: Float, dyUpNorm: Float): Pair<Float, Float> {
            val rx = dxNorm * cos(rad) + dyUpNorm * sin(rad)
            val ry = -dxNorm * sin(rad) + dyUpNorm * cos(rad)
            return (wx + rx / ar) to (wy - ry)
        }

        val pts = MutableList(21) { wx to wy }
        // Thumb (0..4)
        pts[0] = wx to wy
        pts[1] = place(-0.04f, 0.04f)
        pts[2] = place(-0.07f, 0.09f)
        pts[3] = place(-0.09f, 0.13f)
        pts[4] = place(-0.11f, 0.16f)

        val xOffsets = listOf(-0.06f, -0.02f, 0.02f, 0.06f)
        val baseIndices = listOf(5, 9, 13, 17)
        for (i in 0..3) {
            val b = baseIndices[i]
            val ox = xOffsets[i]
            pts[b] = place(ox, 0.12f)       // MCP
            pts[b + 1] = place(ox, 0.18f)   // PIP
            if (closedFist) {
                pts[b + 2] = place(ox, 0.14f)
                pts[b + 3] = place(ox, 0.10f)
            } else {
                pts[b + 2] = place(ox * 1.15f, 0.23f)
                pts[b + 3] = place(ox * 1.25f, 0.28f)
            }
        }
        return pts
    }

    @Test fun horizontalOpenHandWaveTriggersScreenLockOnSecondReversal() {
        val detector = WaveLockDetector()
        val xs = listOf(0.45f, 0.55f, 0.62f, 0.50f, 0.42f, 0.54f, 0.61f)
        var t = 1_000L
        var triggeredCount = 0
        for (x in xs) {
            val snap = detector.step(openHandSample(palmX = x), t, enabled = true)
            if (snap.triggered) triggeredCount++
            t += 150L
        }
        assertEquals(1, triggeredCount)
    }

    @Test fun wristPivotFingerWaveTriggersEvenWhenPalmCenterBarelyMoves() {
        val detector = WaveLockDetector()
        val offsets = listOf(-0.08f, 0.08f, -0.08f, 0.08f)
        var t = 5_000L
        var triggered = false
        for (off in offsets) {
            val snap = detector.step(openHandSample(palmX = 0.50f, tipOffsetX = off), t, enabled = true)
            if (snap.triggered) triggered = true
            t += 160L
        }
        assertTrue(triggered)
    }

    @Test fun stationaryRaisedHandOrSmallJitterNeverTriggers() {
        val detector = WaveLockDetector()
        var t = 10_000L
        repeat(20) { idx ->
            val jitter = if (idx % 2 == 0) 0.500f else 0.508f
            val snap = detector.step(openHandSample(palmX = jitter), t, enabled = true)
            assertFalse(snap.triggered)
            t += 150L
        }
    }

    @Test fun closedFistDownwardHandAndSmallDistantHandNeverTrigger() {
        val detector = WaveLockDetector()
        val xs = listOf(0.40f, 0.62f, 0.38f, 0.64f)
        var t = 20_000L
        for (x in xs) {
            assertFalse(detector.step(openHandSample(palmX = x, extendedFingers = 1), t, enabled = true).triggered)
            t += 150L
        }
        for (x in xs) {
            assertFalse(detector.step(openHandSample(palmX = x, upright = false), t, enabled = true).triggered)
            t += 150L
        }
        for (x in xs) {
            assertFalse(detector.step(openHandSample(palmX = x, handHeight = 0.08f), t, enabled = true).triggered)
            t += 150L
        }
    }

    @Test fun briefDroppedFrameMidWavePreservesGestureWhileCooldownBlocksRepeat() {
        val detector = WaveLockDetector()
        // Swing left -> right -> brief empty frame (motion blur) -> left -> should still lock
        assertFalse(detector.step(openHandSample(0.42f), 1_000L, enabled = true).triggered)
        assertFalse(detector.step(openHandSample(0.60f), 1_150L, enabled = true).triggered)
        assertFalse(detector.step(HandSample(present = false), 1_300L, enabled = true).triggered)
        assertFalse(detector.step(openHandSample(0.41f), 1_450L, enabled = true).triggered)
        val lockSnap = detector.step(openHandSample(0.62f), 1_650L, enabled = true)
        assertTrue(lockSnap.triggered)
        assertTrue(lockSnap.cooldownRemainingMs > 5_000L)

        // Immediately waving again within 6s cooldown does NOT re-trigger
        val xs = listOf(0.42f, 0.62f, 0.40f, 0.64f)
        var t = 2_000L
        for (x in xs) {
            val snap = detector.step(openHandSample(x), t, enabled = true)
            assertFalse(snap.triggered)
            assertTrue(snap.cooldownRemainingMs > 0L)
            t += 150L
        }
    }

    @Test fun tiltedOpenLandmarksAreRecognizedAsOpenHandAndClosedFistRejected() {
        val openTilted = WaveGestureRules.fromLandmarks(buildSyntheticLandmarks(tiltDeg = 28f, closedFist = false), 16f / 9f)
        assertTrue(openTilted.present)
        assertEquals(4, openTilted.extendedFingers)
        assertTrue(openTilted.upright)
        assertTrue(openTilted.isOpenWavePose)

        val closed = WaveGestureRules.fromLandmarks(buildSyntheticLandmarks(tiltDeg = 0f, closedFist = true), 16f / 9f)
        assertTrue(closed.present)
        assertEquals(0, closed.extendedFingers)
        assertFalse(closed.isOpenWavePose)
    }

    private fun indexCrossHand(
        wristX: Float,
        mcp: Pair<Float, Float>,
        tip: Pair<Float, Float>,
        extended: Boolean = true,
    ) = HandSample(
        present = true,
        wrist = wristX to 0.74f,
        palmCenter = ((wristX + mcp.first) * 0.5f) to 0.64f,
        middleTip = (wristX + (tip.first - mcp.first) * 0.4f) to 0.54f,
        indexMcp = mcp,
        indexTip = tip,
        indexExtended = extended,
        extendedFingers = if (extended) 1 else 0,
        handHeight = 0.22f,
        upright = true,
        aspectRatio = 16f / 9f,
    )

    @Test fun crossedIndexFingersDetectXAndTriggerAfterHoldDuration() {
        val handA = indexCrossHand(
            wristX = 0.40f,
            mcp = 0.44f to 0.58f,
            tip = 0.56f to 0.42f,
        )
        val handB = indexCrossHand(
            wristX = 0.60f,
            mcp = 0.56f to 0.58f,
            tip = 0.44f to 0.42f,
        )
        val frame = HandFrameSample(listOf(handA, handB))
        assertTrue(WaveGestureRules.isCrossedX(frame.hands))

        val detector = XStopGestureDetector()
        val s1 = detector.step(frame, 1_000L, enabled = true)
        assertTrue(s1.detected)
        assertFalse(s1.triggered)
        assertEquals(0f, s1.holdProgress, 0.01f)

        val s2 = detector.step(frame, 1_350L, enabled = true)
        assertTrue(s2.detected)
        assertFalse(s2.triggered)
        assertTrue(s2.holdProgress in 0.45f..0.65f)

        val s3 = detector.step(frame, 1_650L, enabled = true)
        assertTrue(s3.triggered)
        assertEquals(1f, s3.holdProgress, 0.01f)
        assertEquals(XStopGestureDetector.COOLDOWN_MS, s3.cooldownRemainingMs)
    }

    @Test fun crossedOpenHandsDetectXGesture() {
        val leftLeanRight = HandSample(
            present = true,
            wrist = 0.38f to 0.74f,
            palmCenter = 0.46f to 0.60f,
            middleTip = 0.58f to 0.44f,
            extendedFingers = 4,
            handHeight = 0.36f,
            upright = true,
            aspectRatio = 16f / 9f,
        )
        val rightLeanLeft = HandSample(
            present = true,
            wrist = 0.62f to 0.74f,
            palmCenter = 0.54f to 0.60f,
            middleTip = 0.42f to 0.44f,
            extendedFingers = 4,
            handHeight = 0.36f,
            upright = true,
            aspectRatio = 16f / 9f,
        )
        assertTrue(WaveGestureRules.isCrossedX(listOf(leftLeanRight, rightLeanLeft)))
    }

    @Test fun parallelHandsFarHandsAndDuplicateSingleHandNeverDetectX() {
        // Two parallel upright hands (V / double wave) must NOT count as X.
        val parallelA = openHandSample(palmX = 0.35f, tipOffsetX = 0f, handHeight = 0.28f)
        val parallelB = openHandSample(palmX = 0.65f, tipOffsetX = 0f, handHeight = 0.28f)
        assertFalse(WaveGestureRules.isCrossedX(listOf(parallelA, parallelB)))

        // Duplicate detections with essentially the same wrist must NOT trigger X on one hand.
        val dupA = indexCrossHand(0.45f, 0.46f to 0.58f, 0.56f to 0.42f)
        val dupB = indexCrossHand(0.46f, 0.56f to 0.58f, 0.46f to 0.42f)
        assertFalse(WaveGestureRules.isCrossedX(listOf(dupA, dupB)))

        // Crossed angles far apart without touching segments must NOT trigger X.
        val farA = indexCrossHand(0.22f, 0.24f to 0.58f, 0.32f to 0.42f)
        val farB = indexCrossHand(0.78f, 0.76f to 0.58f, 0.68f to 0.42f)
        assertFalse(WaveGestureRules.isCrossedX(listOf(farA, farB)))
    }

    @Test fun xDetectorSurvivesBriefOcclusionAndEnforcesCooldown() {
        val handA = indexCrossHand(0.40f, 0.44f to 0.58f, 0.56f to 0.42f)
        val handB = indexCrossHand(0.60f, 0.56f to 0.58f, 0.44f to 0.42f)
        val xFrame = HandFrameSample(listOf(handA, handB))
        val detector = XStopGestureDetector()

        assertFalse(detector.step(xFrame, 1_000L, enabled = true).triggered)
        assertFalse(detector.step(xFrame, 1_300L, enabled = true).triggered)
        // Brief occlusion < 280ms keeps hold progress alive
        val gap = detector.step(HandFrameSample(), 1_450L, enabled = true)
        assertFalse(gap.triggered)
        assertTrue(gap.holdProgress > 0f)

        assertTrue(detector.step(xFrame, 1_650L, enabled = true).triggered)

        // Cooldown prevents re-triggering for 4s
        val duringCooldown = detector.step(xFrame, 2_500L, enabled = true)
        assertFalse(duringCooldown.triggered)
        assertTrue(duringCooldown.cooldownRemainingMs > 2_000L)
    }

    @Test fun pickWaveHandSelectsOpenHandFromMultiHandFrame() {
        val closed = openHandSample(palmX = 0.35f, extendedFingers = 0, handHeight = 0.30f)
        val open = openHandSample(palmX = 0.65f, extendedFingers = 4, handHeight = 0.25f)
        val picked = WaveGestureRules.pickWaveHand(listOf(closed, open))
        assertTrue(picked.isOpenWavePose)
        assertEquals(0.65f, picked.palmCenter!!.first, 0.001f)
    }

    private fun buildVictoryLandmarks(parallelTwoFingers: Boolean = false): List<Pair<Float, Float>> {
        val ar = 16f / 9f
        val wx = 0.50f
        val wy = 0.78f
        fun pt(dxNorm: Float, dyUpNorm: Float): Pair<Float, Float> = (wx + dxNorm / ar) to (wy - dyUpNorm)

        val pts = MutableList(21) { wx to wy }
        pts[0] = wx to wy
        pts[1] = pt(-0.04f, 0.04f)
        pts[2] = pt(-0.06f, 0.08f)
        pts[3] = pt(-0.05f, 0.11f)
        pts[4] = pt(-0.03f, 0.12f)

        // Index (5..8) and Middle (9..12)
        if (parallelTwoFingers) {
            pts[5] = pt(-0.025f, 0.14f)
            pts[6] = pt(-0.025f, 0.21f)
            pts[7] = pt(-0.025f, 0.27f)
            pts[8] = pt(-0.025f, 0.33f)
            pts[9] = pt(0.015f, 0.14f)
            pts[10] = pt(0.015f, 0.21f)
            pts[11] = pt(0.015f, 0.27f)
            pts[12] = pt(0.015f, 0.34f)
        } else {
            pts[5] = pt(-0.025f, 0.14f)
            pts[6] = pt(-0.045f, 0.21f)
            pts[7] = pt(-0.065f, 0.27f)
            pts[8] = pt(-0.085f, 0.33f)
            pts[9] = pt(0.015f, 0.14f)
            pts[10] = pt(0.040f, 0.21f)
            pts[11] = pt(0.065f, 0.27f)
            pts[12] = pt(0.090f, 0.34f)
        }

        // Ring (13..16) and Pinky (17..20) curled into palm
        pts[13] = pt(0.045f, 0.13f)
        pts[14] = pt(0.045f, 0.16f)
        pts[15] = pt(0.040f, 0.12f)
        pts[16] = pt(0.035f, 0.09f)

        pts[17] = pt(0.075f, 0.11f)
        pts[18] = pt(0.075f, 0.14f)
        pts[19] = pt(0.070f, 0.10f)
        pts[20] = pt(0.065f, 0.07f)
        return pts
    }

    @Test fun victoryVLandsmarksTriggerScreenshotAfterHoldAndEnforceCooldown() {
        val vSample = WaveGestureRules.fromLandmarks(buildVictoryLandmarks(), 16f / 9f)
        assertTrue(vSample.present)
        assertTrue(vSample.indexExtended)
        assertTrue(vSample.middleExtended)
        assertFalse(vSample.ringExtended)
        assertFalse(vSample.pinkyExtended)
        assertTrue(WaveGestureRules.isVictoryV(vSample))
        assertFalse(vSample.isOpenWavePose)

        val detector = VScreenshotGestureDetector()
        val vFrame = HandFrameSample(listOf(vSample))
        val s1 = detector.step(vFrame, 1_000L, enabled = true)
        assertTrue(s1.detected)
        assertFalse(s1.triggered)

        val s2 = detector.step(vFrame, 1_300L, enabled = true)
        assertTrue(s2.detected)
        assertFalse(s2.triggered)
        assertEquals(0.5f, s2.holdProgress, 0.02f)

        val s3 = detector.step(vFrame, 1_600L, enabled = true)
        assertTrue(s3.triggered)
        assertEquals(VScreenshotGestureDetector.COOLDOWN_MS, s3.cooldownRemainingMs)

        // Cooldown prevents repeat screenshot within 4s
        val cooldownStep = detector.step(vFrame, 2_200L, enabled = true)
        assertFalse(cooldownStep.triggered)
        assertTrue(cooldownStep.cooldownRemainingMs > 3_000L)
    }

    @Test fun parallelFingersSingleIndexOpenPalmAndFistAreRejectedAsV() {
        val parallel = WaveGestureRules.fromLandmarks(buildVictoryLandmarks(parallelTwoFingers = true), 16f / 9f)
        assertFalse(WaveGestureRules.isVictoryV(parallel))

        val singleIndex = indexCrossHand(0.50f, 0.50f to 0.58f, 0.56f to 0.42f)
        assertFalse(WaveGestureRules.isVictoryV(singleIndex))

        val openPalm = WaveGestureRules.fromLandmarks(buildSyntheticLandmarks(tiltDeg = 0f, closedFist = false), 16f / 9f)
        assertFalse(WaveGestureRules.isVictoryV(openPalm))

        val fist = WaveGestureRules.fromLandmarks(buildSyntheticLandmarks(tiltDeg = 0f, closedFist = true), 16f / 9f)
        assertFalse(WaveGestureRules.isVictoryV(fist))
    }

    @Test fun xGestureSuppressesVictoryVDetection() {
        val vHand = WaveGestureRules.fromLandmarks(buildVictoryLandmarks(), 16f / 9f)
        val crossA = indexCrossHand(0.40f, 0.44f to 0.58f, 0.56f to 0.42f)
        val crossB = indexCrossHand(0.60f, 0.56f to 0.58f, 0.44f to 0.42f)
        assertTrue(WaveGestureRules.isVictoryV(vHand))
        assertFalse(WaveGestureRules.hasVictoryV(listOf(crossA, crossB, vHand)))
    }
}
