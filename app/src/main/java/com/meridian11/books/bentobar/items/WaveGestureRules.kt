package com.meridian11.books.bentobar.items

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Single-frame hand analysis output on an upright, unmirrored camera frame. */
data class HandSample(
    val present: Boolean,
    val wrist: Pair<Float, Float>? = null,
    val palmCenter: Pair<Float, Float>? = null,
    val middleTip: Pair<Float, Float>? = null,
    val middleMcp: Pair<Float, Float>? = null,
    val indexMcp: Pair<Float, Float>? = null,
    val indexTip: Pair<Float, Float>? = null,
    val indexExtended: Boolean = false,
    val middleExtended: Boolean = false,
    val ringExtended: Boolean = false,
    val pinkyExtended: Boolean = false,
    val extendedFingers: Int = 0,
    val handHeight: Float = 0f,
    val upright: Boolean = false,
    val landmarks: List<Pair<Float, Float>> = emptyList(),
    val aspectRatio: Float = 16f / 9f,
) {
    val isOpenWavePose: Boolean
        get() = present &&
            upright &&
            extendedFingers >= WaveLockDetector.MIN_EXTENDED_FINGERS &&
            handHeight >= WaveLockDetector.MIN_HAND_HEIGHT &&
            wrist != null &&
            palmCenter != null &&
            middleTip != null
}

/** Multi-hand single-frame analysis output (up to 2 hands). */
data class HandFrameSample(
    val hands: List<HandSample> = emptyList(),
)

/** Immutable snapshot of wave-bye, X-stop, and V-screenshot gesture recognition state. */
data class WaveGestureSnapshot(
    val enabled: Boolean = true,
    val handVisible: Boolean = false,
    val openHand: Boolean = false,
    val reversals: Int = 0,
    val requiredReversals: Int = WaveLockDetector.REQUIRED_REVERSALS,
    val triggered: Boolean = false,
    val cooldownRemainingMs: Long = 0L,
    val landmarks: List<Pair<Float, Float>> = emptyList(),
    val allHandLandmarks: List<List<Pair<Float, Float>>> = emptyList(),
    val handError: String? = null,
    val xEnabled: Boolean = true,
    val xDetected: Boolean = false,
    val xHoldProgress: Float = 0f,
    val xTriggered: Boolean = false,
    val vEnabled: Boolean = true,
    val vDetected: Boolean = false,
    val vHoldProgress: Float = 0f,
    val vTriggered: Boolean = false,
)

object WaveGestureRules {
    /** 21-point MediaPipe hand skeleton edges for debug preview overlay. */
    val HAND_CONNECTIONS: List<Pair<Int, Int>> = listOf(
        0 to 1, 1 to 2, 2 to 3, 3 to 4,
        0 to 5, 5 to 6, 6 to 7, 7 to 8,
        0 to 9, 9 to 10, 10 to 11, 11 to 12,
        0 to 13, 13 to 14, 14 to 15, 15 to 16,
        0 to 17, 17 to 18, 18 to 19, 19 to 20,
        5 to 9, 9 to 13, 13 to 17,
    )

    val FINGERTIP_INDICES: Set<Int> = setOf(4, 8, 12, 16, 20)

    private val NON_THUMB_FINGERS = listOf(
        Triple(8, 6, 5),   // Index: TIP, PIP, MCP
        Triple(12, 10, 9), // Middle
        Triple(16, 14, 13), // Ring
        Triple(20, 18, 17), // Pinky
    )

    private val PALM_ANCHORS = intArrayOf(0, 5, 9, 13, 17)

    /**
     * Converts 21 normalized `(x, y)` hand landmarks into a [HandSample], checking radial finger
     * extension and upright palm orientation in aspect-corrected coordinates.
     */
    fun fromLandmarks(points: List<Pair<Float, Float>>, aspectRatio: Float): HandSample {
        if (points.size < 21) return HandSample(present = false)
        val ar = aspectRatio.coerceAtLeast(0.25f)
        val wrist = points[0]
        val middleTip = points[12]

        fun dist(a: Pair<Float, Float>, b: Pair<Float, Float>): Float =
            hypot((a.first - b.first) * ar, a.second - b.second)

        var extended = 0
        var indexExtended = false
        var middleExtended = false
        var ringExtended = false
        var pinkyExtended = false
        for ((tipIdx, pipIdx, mcpIdx) in NON_THUMB_FINGERS) {
            val dTip = dist(points[tipIdx], wrist)
            val dPip = dist(points[pipIdx], wrist)
            val dMcp = dist(points[mcpIdx], wrist)
            if (dTip > dPip * 1.12f && dTip > dMcp * 1.28f) {
                extended++
                when (tipIdx) {
                    8 -> indexExtended = true
                    12 -> middleExtended = true
                    16 -> ringExtended = true
                    20 -> pinkyExtended = true
                }
            }
        }

        var sumX = 0f
        var sumY = 0f
        for (idx in PALM_ANCHORS) {
            sumX += points[idx].first
            sumY += points[idx].second
        }
        val palmCenter = (sumX / PALM_ANCHORS.size) to (sumY / PALM_ANCHORS.size)
        val handHeight = dist(middleTip, wrist)
        val upright = handHeight > 0.01f && middleTip.second < wrist.second - handHeight * 0.35f

        return HandSample(
            present = true,
            wrist = wrist,
            palmCenter = palmCenter,
            middleTip = middleTip,
            middleMcp = points[9],
            indexMcp = points[5],
            indexTip = points[8],
            indexExtended = indexExtended,
            middleExtended = middleExtended,
            ringExtended = ringExtended,
            pinkyExtended = pinkyExtended,
            extendedFingers = extended,
            handHeight = handHeight,
            upright = upright,
            landmarks = points,
            aspectRatio = ar,
        )
    }

    /** Detects a single-hand "V" (Victory / Peace) pose in upright, aspect-corrected coordinates. */
    fun isVictoryV(hand: HandSample): Boolean {
        if (!hand.present || !hand.upright || hand.handHeight < 0.14f) return false
        if (!hand.indexExtended || !hand.middleExtended || hand.ringExtended || hand.pinkyExtended) {
            return false
        }
        val wrist = hand.wrist ?: return false
        val iMcp = hand.indexMcp ?: return false
        val iTip = hand.indexTip ?: return false
        val mMcp = hand.middleMcp ?: return false
        val mTip = hand.middleTip ?: return false
        val ar = hand.aspectRatio.coerceAtLeast(0.25f)
        fun dist(a: Pair<Float, Float>, b: Pair<Float, Float>): Float =
            hypot((a.first - b.first) * ar, a.second - b.second)

        if (hand.landmarks.size >= 21) {
            if (dist(hand.landmarks[16], wrist) >= hand.handHeight * 0.78f ||
                dist(hand.landmarks[20], wrist) >= hand.handHeight * 0.76f
            ) {
                return false
            }
        }

        val ix = (iTip.first - iMcp.first) * ar
        val iy = iTip.second - iMcp.second
        val mx = (mTip.first - mMcp.first) * ar
        val my = mTip.second - mMcp.second
        val lenI = hypot(ix, iy)
        val lenM = hypot(mx, my)
        if (lenI < 0.06f || lenM < 0.06f) return false

        val dot = (ix * mx + iy * my) / (lenI * lenM)
        if (dot !in 0.20f..0.97f) return false

        val tipSpread = dist(iTip, mTip)
        val mcpSpread = dist(iMcp, mMcp)
        val avgLen = (lenI + lenM) * 0.5f
        return tipSpread >= mcpSpread * 1.35f &&
            tipSpread >= 0.035f &&
            tipSpread >= avgLen * 0.28f
    }

    /** Returns true when a Victory V pose is shown and the hands are not forming an X stop gesture. */
    fun hasVictoryV(hands: List<HandSample>): Boolean =
        !isCrossedX(hands) && hands.any { isVictoryV(it) }

    /** Picks the most prominent open hand (falling back to the largest present hand) for wave tracking. */
    fun pickWaveHand(hands: List<HandSample>): HandSample {
        val presentHands = hands.filter { it.present }
        return presentHands.firstOrNull { it.isOpenWavePose }
            ?: presentHands.maxByOrNull { it.handHeight }
            ?: HandSample(present = false)
    }

    /**
     * Detects a two-hand "X" stop gesture on an upright camera frame.
     * Supports both crossed index fingers (×) and crossed open hands/wrists.
     */
    fun isCrossedX(hands: List<HandSample>): Boolean {
        val present = hands.filter { it.present }
        if (present.size < 2) return false
        for (i in 0 until present.size - 1) {
            for (j in i + 1 until present.size) {
                if (isPairCrossedX(present[i], present[j])) return true
            }
        }
        return false
    }

    private fun isPairCrossedX(hA: HandSample, hB: HandSample): Boolean {
        val wA = hA.wrist ?: return false
        val wB = hB.wrist ?: return false
        val ar = ((hA.aspectRatio + hB.aspectRatio) * 0.5f).coerceAtLeast(0.25f)
        fun dist(p: Pair<Float, Float>, q: Pair<Float, Float>): Float =
            hypot((p.first - q.first) * ar, p.second - q.second)

        // 1. Crossed index fingers (×)
        val aMcp = hA.indexMcp
        val aTip = hA.indexTip
        val bMcp = hB.indexMcp
        val bTip = hB.indexTip
        if (hA.indexExtended && hB.indexExtended &&
            aMcp != null && aTip != null && bMcp != null && bTip != null
        ) {
            val ax = (aTip.first - aMcp.first) * ar
            val ay = aTip.second - aMcp.second
            val bx = (bTip.first - bMcp.first) * ar
            val by = bTip.second - bMcp.second
            val lenA = hypot(ax, ay)
            val lenB = hypot(bx, by)
            val avgLen = (lenA + lenB) * 0.5f
            if (lenA >= 0.075f && lenB >= 0.075f && dist(wA, wB) >= 0.04f) {
                val dot = (ax * bx + ay * by) / (lenA * lenB)
                if (abs(dot) <= 0.79f) {
                    val baseA = (aMcp.first - 0.25f * (aTip.first - aMcp.first)) to
                        (aMcp.second - 0.25f * (aTip.second - aMcp.second))
                    val baseB = (bMcp.first - 0.25f * (bTip.first - bMcp.first)) to
                        (bMcp.second - 0.25f * (bTip.second - bMcp.second))
                    if (segmentDistance(baseA, aTip, baseB, bTip, ar) <= 0.04f * avgLen) {
                        return true
                    }
                }
            }
        }

        // 2. Crossed open hands / forearms (wrist -> middle tip)
        val mA = hA.middleTip ?: return false
        val mB = hB.middleTip ?: return false
        if (hA.handHeight >= 0.13f && hB.handHeight >= 0.13f &&
            hA.extendedFingers >= 2 && hB.extendedFingers >= 2 &&
            dist(wA, wB) >= 0.05f && dist(mA, mB) >= 0.05f
        ) {
            val leanProduct = (mA.first - wA.first) * (mB.first - wB.first)
            if (leanProduct < -0.001f) {
                val ax = (mA.first - wA.first) * ar
                val ay = mA.second - wA.second
                val bx = (mB.first - wB.first) * ar
                val by = mB.second - wB.second
                val lenA = hypot(ax, ay)
                val lenB = hypot(bx, by)
                if (lenA > 0.01f && lenB > 0.01f) {
                    val dot = (ax * bx + ay * by) / (lenA * lenB)
                    val avgHeight = (hA.handHeight + hB.handHeight) * 0.5f
                    if (abs(dot) <= 0.75f && segmentDistance(wA, mA, wB, mB, ar) <= 0.05f * avgHeight) {
                        return true
                    }
                }
            }
        }
        return false
    }

    /** Euclidean distance between 2D segments (a1->a2) and (b1->b2) after X scaling by [aspectRatio]. */
    fun segmentDistance(
        a1: Pair<Float, Float>,
        a2: Pair<Float, Float>,
        b1: Pair<Float, Float>,
        b2: Pair<Float, Float>,
        aspectRatio: Float,
    ): Float {
        val ar = aspectRatio.coerceAtLeast(0.25f)
        val p1x = a1.first * ar
        val p1y = a1.second
        val q1x = a2.first * ar
        val q1y = a2.second
        val p2x = b1.first * ar
        val p2y = b1.second
        val q2x = b2.first * ar
        val q2y = b2.second

        // Fast intersection check (segments that cross have zero distance).
        fun cross(ox: Float, oy: Float, ax: Float, ay: Float, bx: Float, by: Float): Float =
            (ax - ox) * (by - oy) - (ay - oy) * (bx - ox)

        fun onBox(px: Float, py: Float, qx: Float, qy: Float, rx: Float, ry: Float): Boolean =
            rx in min(px, qx) - 1e-6f..max(px, qx) + 1e-6f &&
                ry in min(py, qy) - 1e-6f..max(py, qy) + 1e-6f

        val d1 = cross(p2x, p2y, q2x, q2y, p1x, p1y)
        val d2 = cross(p2x, p2y, q2x, q2y, q1x, q1y)
        val d3 = cross(p1x, p1y, q1x, q1y, p2x, p2y)
        val d4 = cross(p1x, p1y, q1x, q1y, q2x, q2y)
        if (((d1 > 0f && d2 < 0f) || (d1 < 0f && d2 > 0f)) &&
            ((d3 > 0f && d4 < 0f) || (d3 < 0f && d4 > 0f))
        ) {
            return 0f
        }
        if ((abs(d1) <= 1e-6f && onBox(p2x, p2y, q2x, q2y, p1x, p1y)) ||
            (abs(d2) <= 1e-6f && onBox(p2x, p2y, q2x, q2y, q1x, q1y)) ||
            (abs(d3) <= 1e-6f && onBox(p1x, p1y, q1x, q1y, p2x, p2y)) ||
            (abs(d4) <= 1e-6f && onBox(p1x, p1y, q1x, q1y, q2x, q2y))
        ) {
            return 0f
        }

        fun pointToSeg(px: Float, py: Float, sx: Float, sy: Float, ex: Float, ey: Float): Float {
            val dx = ex - sx
            val dy = ey - sy
            val lenSq = dx * dx + dy * dy
            if (lenSq <= 1e-12f) return hypot(px - sx, py - sy)
            val t = (((px - sx) * dx + (py - sy) * dy) / lenSq).coerceIn(0f, 1f)
            return hypot(px - (sx + t * dx), py - (sy + t * dy))
        }

        return min(
            min(
                pointToSeg(p1x, p1y, p2x, p2y, q2x, q2y),
                pointToSeg(q1x, q1y, p2x, p2y, q2x, q2y),
            ),
            min(
                pointToSeg(p2x, p2y, p1x, p1y, q1x, q1y),
                pointToSeg(q2x, q2y, p1x, p1y, q1x, q1y),
            ),
        )
    }

    /** Normalized horizontal wave signal combining whole-hand lateral sweep & wrist-pivot sway. */
    fun waveSignal(sample: HandSample): Float {
        val wrist = sample.wrist ?: return 0f
        val palm = sample.palmCenter ?: return 0f
        val tip = sample.middleTip ?: return 0f
        val ar = sample.aspectRatio.coerceAtLeast(0.25f)
        val scale = sample.handHeight.coerceAtLeast(WaveLockDetector.MIN_HAND_HEIGHT)
        val palmX = palm.first * ar
        val tipOffsetX = (tip.first - wrist.first) * ar
        return (palmX + 0.8f * tipOffsetX) / scale
    }
}

/**
 * Pure stateful temporal detector for a raised open-hand wave-bye gesture.
 * Rejects stationary open hands, closed fists, distant/tiny hands, and downward hands,
 * and enforces a cooldown period after triggering a lock action.
 */
class WaveLockDetector {
    companion object {
        const val MIN_HAND_HEIGHT = 0.14f
        const val MIN_EXTENDED_FINGERS = 3
        const val SWING_THRESHOLD = 0.28f
        const val WINDOW_MS = 2_200L
        const val MAX_GAP_MS = 650L
        const val REQUIRED_REVERSALS = 2
        const val COOLDOWN_MS = 6_000L
    }

    private var lastTriggeredAtMs = 0L
    private var lastOpenHandMs = 0L
    private var direction = 0 // 0 = unknown, +1 = moving right, -1 = moving left
    private var minInitSignal = 0f
    private var maxInitSignal = 0f
    private var extremeSignal = 0f
    private var initialized = false
    private val reversalTimes = ArrayDeque<Long>()

    private fun clearMotionState() {
        lastOpenHandMs = 0L
        direction = 0
        minInitSignal = 0f
        maxInitSignal = 0f
        extremeSignal = 0f
        initialized = false
        reversalTimes.clear()
    }

    fun reset() {
        clearMotionState()
        lastTriggeredAtMs = 0L
    }

    fun step(sample: HandSample, nowMs: Long, enabled: Boolean): WaveGestureSnapshot {
        if (!enabled) {
            clearMotionState()
            return WaveGestureSnapshot(
                enabled = false,
                handVisible = sample.present,
                landmarks = sample.landmarks,
            )
        }

        if (lastTriggeredAtMs > 0L) {
            val elapsed = nowMs - lastTriggeredAtMs
            if (elapsed in 0L until COOLDOWN_MS) {
                return WaveGestureSnapshot(
                    enabled = true,
                    handVisible = sample.present,
                    openHand = sample.isOpenWavePose,
                    reversals = 0,
                    triggered = false,
                    cooldownRemainingMs = COOLDOWN_MS - elapsed,
                    landmarks = sample.landmarks,
                )
            }
        }

        if (!sample.isOpenWavePose) {
            if (lastOpenHandMs == 0L || nowMs - lastOpenHandMs > MAX_GAP_MS) {
                clearMotionState()
            }
            return WaveGestureSnapshot(
                enabled = true,
                handVisible = sample.present,
                openHand = false,
                reversals = reversalTimes.size,
                triggered = false,
                landmarks = sample.landmarks,
            )
        }

        if (lastOpenHandMs > 0L && nowMs - lastOpenHandMs > MAX_GAP_MS) {
            clearMotionState()
        }
        lastOpenHandMs = nowMs

        while (reversalTimes.isNotEmpty() && nowMs - reversalTimes.first() > WINDOW_MS) {
            reversalTimes.removeFirst()
        }

        val signal = WaveGestureRules.waveSignal(sample)
        if (!initialized) {
            initialized = true
            minInitSignal = signal
            maxInitSignal = signal
            extremeSignal = signal
            direction = 0
        } else {
            when (direction) {
                0 -> {
                    minInitSignal = min(minInitSignal, signal)
                    maxInitSignal = max(maxInitSignal, signal)
                    if (signal - minInitSignal >= SWING_THRESHOLD) {
                        direction = 1
                        extremeSignal = signal
                    } else if (maxInitSignal - signal >= SWING_THRESHOLD) {
                        direction = -1
                        extremeSignal = signal
                    }
                }
                1 -> {
                    if (signal > extremeSignal) {
                        extremeSignal = signal
                    } else if (extremeSignal - signal >= SWING_THRESHOLD) {
                        direction = -1
                        extremeSignal = signal
                        reversalTimes.addLast(nowMs)
                    }
                }
                -1 -> {
                    if (signal < extremeSignal) {
                        extremeSignal = signal
                    } else if (signal - extremeSignal >= SWING_THRESHOLD) {
                        direction = 1
                        extremeSignal = signal
                        reversalTimes.addLast(nowMs)
                    }
                }
            }
        }

        if (reversalTimes.size >= REQUIRED_REVERSALS) {
            lastTriggeredAtMs = nowMs
            clearMotionState()
            return WaveGestureSnapshot(
                enabled = true,
                handVisible = true,
                openHand = true,
                reversals = REQUIRED_REVERSALS,
                triggered = true,
                cooldownRemainingMs = COOLDOWN_MS,
                landmarks = sample.landmarks,
            )
        }

        return WaveGestureSnapshot(
            enabled = true,
            handVisible = true,
            openHand = true,
            reversals = reversalTimes.size,
            triggered = false,
            landmarks = sample.landmarks,
        )
    }
}

/** Shared hold/gap/cooldown state machine for sustained static hand gestures (X stop & V screenshot). */
internal class HoldGestureTracker(
    private val holdMs: Long,
    private val maxGapMs: Long,
    private val cooldownMs: Long,
) {
    data class Step(
        val detected: Boolean,
        val holdProgress: Float,
        val triggered: Boolean,
        val cooldownRemainingMs: Long,
    )

    private var holdStartMs = 0L
    private var lastDetectedMs = 0L
    private var lastTriggeredAtMs = 0L

    fun reset() {
        holdStartMs = 0L
        lastDetectedMs = 0L
        lastTriggeredAtMs = 0L
    }

    private fun clearHold() {
        holdStartMs = 0L
        lastDetectedMs = 0L
    }

    fun step(detectedNow: Boolean, nowMs: Long, enabled: Boolean): Step {
        if (!enabled) {
            clearHold()
            return Step(detected = false, holdProgress = 0f, triggered = false, cooldownRemainingMs = 0L)
        }
        if (lastTriggeredAtMs > 0L) {
            val elapsed = nowMs - lastTriggeredAtMs
            if (elapsed in 0L until cooldownMs) {
                return Step(
                    detected = false,
                    holdProgress = 0f,
                    triggered = false,
                    cooldownRemainingMs = cooldownMs - elapsed,
                )
            }
        }
        if (!detectedNow) {
            if (lastDetectedMs == 0L || nowMs - lastDetectedMs > maxGapMs) {
                clearHold()
                return Step(detected = false, holdProgress = 0f, triggered = false, cooldownRemainingMs = 0L)
            }
            val progress = ((lastDetectedMs - holdStartMs).toFloat() / holdMs).coerceIn(0f, 1f)
            return Step(detected = false, holdProgress = progress, triggered = false, cooldownRemainingMs = 0L)
        }
        if (holdStartMs == 0L || (lastDetectedMs > 0L && nowMs - lastDetectedMs > maxGapMs)) {
            holdStartMs = nowMs
        }
        lastDetectedMs = nowMs

        val heldMs = (nowMs - holdStartMs).coerceAtLeast(0L)
        if (heldMs >= holdMs) {
            lastTriggeredAtMs = nowMs
            clearHold()
            return Step(
                detected = true,
                holdProgress = 1f,
                triggered = true,
                cooldownRemainingMs = cooldownMs,
            )
        }
        return Step(
            detected = true,
            holdProgress = (heldMs.toFloat() / holdMs).coerceIn(0f, 1f),
            triggered = false,
            cooldownRemainingMs = 0L,
        )
    }
}

/** Step output from [XStopGestureDetector]. */
data class XStopResult(
    val enabled: Boolean = true,
    val handsVisible: Int = 0,
    val detected: Boolean = false,
    val holdProgress: Float = 0f,
    val triggered: Boolean = false,
    val cooldownRemainingMs: Long = 0L,
)

/**
 * Pure stateful temporal detector for holding a two-hand "X" gesture (crossed index fingers or
 * crossed open hands) to stop remote keyboard mapping, smart keyboard routing, and focus monitoring.
 */
class XStopGestureDetector {
    companion object {
        const val HOLD_MS = 650L
        const val MAX_GAP_MS = 500L
        const val COOLDOWN_MS = 4_000L
    }

    private val tracker = HoldGestureTracker(HOLD_MS, MAX_GAP_MS, COOLDOWN_MS)

    fun reset() = tracker.reset()

    fun step(frame: HandFrameSample, nowMs: Long, enabled: Boolean): XStopResult {
        val visibleCount = frame.hands.count { it.present }
        val res = tracker.step(
            detectedNow = enabled && WaveGestureRules.isCrossedX(frame.hands),
            nowMs = nowMs,
            enabled = enabled,
        )
        return XStopResult(
            enabled = enabled,
            handsVisible = visibleCount,
            detected = res.detected,
            holdProgress = res.holdProgress,
            triggered = res.triggered,
            cooldownRemainingMs = res.cooldownRemainingMs,
        )
    }
}

/** Step output from [VScreenshotGestureDetector]. */
data class VScreenshotResult(
    val enabled: Boolean = true,
    val handsVisible: Int = 0,
    val detected: Boolean = false,
    val holdProgress: Float = 0f,
    val triggered: Boolean = false,
    val cooldownRemainingMs: Long = 0L,
)

/**
 * Pure stateful temporal detector for holding a single-hand "V" (Victory) gesture to capture a
 * fullscreen screenshot and copy it to the clipboard.
 */
class VScreenshotGestureDetector {
    companion object {
        const val HOLD_MS = 600L
        const val MAX_GAP_MS = 450L
        const val COOLDOWN_MS = 4_000L
    }

    private val tracker = HoldGestureTracker(HOLD_MS, MAX_GAP_MS, COOLDOWN_MS)

    fun reset() = tracker.reset()

    fun step(frame: HandFrameSample, nowMs: Long, enabled: Boolean): VScreenshotResult {
        val visibleCount = frame.hands.count { it.present }
        val res = tracker.step(
            detectedNow = enabled && WaveGestureRules.hasVictoryV(frame.hands),
            nowMs = nowMs,
            enabled = enabled,
        )
        return VScreenshotResult(
            enabled = enabled,
            handsVisible = visibleCount,
            detected = res.detected,
            holdProgress = res.holdProgress,
            triggered = res.triggered,
            cooldownRemainingMs = res.cooldownRemainingMs,
        )
    }
}
