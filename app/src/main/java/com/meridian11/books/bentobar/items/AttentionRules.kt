package com.meridian11.books.bentobar.items

import androidx.annotation.StringRes
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.util.Fmt
import com.meridian11.books.bentobar.util.Sym
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Six directional attention states for the status bar and menu. */
enum class AttentionDirection(
    @StringRes val labelRes: Int,
    private val defaultLabel: String,
) {
    FOCUSED(R.string.attention_dir_focused, "Focused"),
    LEFT(R.string.attention_dir_left, "Left"),
    RIGHT(R.string.attention_dir_right, "Right"),
    DOWN(R.string.attention_dir_down, "Down"),
    UP(R.string.attention_dir_up, "Up"),
    AWAY(R.string.attention_dir_away, "Away");

    val label: String
        get() = Env.strOr(labelRes, defaultLabel)
}

/** Operational lifecycle of the attention monitor. */
enum class AttentionRunState {
    OFF,
    STARTING,
    RUNNING,
    PAUSED_HIDDEN,
    PAUSED_BUSY,
    NO_PERMISSION,
    NO_CAMERA,
    REFUSED,
    FAILED,
}

/** Debounce & alert escalation presets. */
enum class AttentionSensitivity(
    val key: String,
    @StringRes val labelRes: Int,
    private val defaultLabel: String,
    val leaveMs: Long,
    val alertMs: Long,
    val returnMs: Long,
) {
    FAST("fast", R.string.attention_opt_fast, "Fast", 500L, 10_000L, 300L),
    BALANCED("balanced", R.string.attention_opt_balanced, "Balanced", 1_500L, 15_000L, 500L),
    RELAXED("relaxed", R.string.attention_opt_relaxed, "Relaxed", 3_000L, 30_000L, 500L);

    val label: String
        get() = Env.strOr(labelRes, defaultLabel)

    companion object {
        fun of(key: String): AttentionSensitivity = entries.firstOrNull { it.key == key } ?: BALANCED
    }
}

/** User-centric head pose (degrees) and eye gaze (-1..1). Left < 0, Right > 0; Down < 0, Up > 0. */
data class AttentionPose(
    val headYawDeg: Float,
    val headPitchDeg: Float,
    val eyeYaw: Float,
    val eyePitch: Float,
)

/** Seated posture baseline subtracted before directional classification. */
data class AttentionCalibration(
    val headYawDeg: Float = 0f,
    val headPitchDeg: Float = 0f,
    val eyeYaw: Float = 0f,
    val eyePitch: Float = 0f,
    val custom: Boolean = false,
) {
    fun encode(): String = "$headYawDeg,$headPitchDeg,$eyeYaw,$eyePitch,${if (custom) 1 else 0}"

    companion object {
        fun decode(text: String): AttentionCalibration? {
            val parts = text.trim().split(',')
            if (parts.size < 4) return null
            val hy = parts[0].toFloatOrNull() ?: return null
            val hp = parts[1].toFloatOrNull() ?: return null
            val ey = parts[2].toFloatOrNull() ?: return null
            val ep = parts[3].toFloatOrNull() ?: return null
            if (!hy.isFinite() || !hp.isFinite() || !ey.isFinite() || !ep.isFinite()) return null
            val custom = parts.getOrNull(4) != "0"
            return AttentionCalibration(hy, hp, ey, ep, custom)
        }
    }
}

/** Normalized bounding box [0..1] on the upright unmirrored frame. */
data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** Single-frame analysis output from the face analyzer. */
data class FaceSample(
    val present: Boolean,
    val pose: AttentionPose? = null,
    val boxLeft: Float = 0f,
    val boxTop: Float = 0f,
    val boxRight: Float = 0f,
    val boxBottom: Float = 0f,
    val noseTip: Pair<Float, Float>? = null,
    val leftIris: Pair<Float, Float>? = null,
    val rightIris: Pair<Float, Float>? = null,
) {
    val box: NormalizedBox?
        get() = if (present && boxRight > boxLeft && boxBottom > boxTop) NormalizedBox(boxLeft, boxTop, boxRight, boxBottom) else null
}

/** In-memory session duration statistics. */
data class AttentionStats(
    val totalMs: Long = 0L,
    val focusedMs: Long = 0L,
    val byDirection: Map<AttentionDirection, Long> = emptyMap(),
) {
    val focusPercent: Int
        get() = if (totalMs <= 0L) 0 else ((focusedMs * 100.0) / totalMs).roundToInt().coerceIn(0, 100)
}

/** Immutable snapshot shared with the status bar and popup menu. */
data class AttentionSnapshot(
    val runState: AttentionRunState = AttentionRunState.OFF,
    val userEnabled: Boolean = false,
    val direction: AttentionDirection = AttentionDirection.FOCUSED,
    val rawDirection: AttentionDirection = AttentionDirection.FOCUSED,
    val alerting: Boolean = false,
    val directionSinceMs: Long = 0L,
    val awaySinceMs: Long = 0L,
    val lastPose: AttentionPose? = null,
    val effectiveYawDeg: Float = 0f,
    val effectivePitchDeg: Float = 0f,
    val gazeScoreX: Float = 0f,
    val gazeScoreY: Float = 0f,
    val calibration: AttentionCalibration = AttentionCalibration(),
    val stats: AttentionStats = AttentionStats(),
    val fps: Float = 0f,
    val faceBox: NormalizedBox? = null,
    val noseTip: Pair<Float, Float>? = null,
    val leftIris: Pair<Float, Float>? = null,
    val rightIris: Pair<Float, Float>? = null,
    val sensitivity: AttentionSensitivity = AttentionSensitivity.BALANCED,
    val errorDetail: String? = null,
    val wave: WaveGestureSnapshot = WaveGestureSnapshot(),
)

/** Pure rules for pose extraction, gaze classification, temporal debouncing, and bar presentation. */
object AttentionRules {
    internal const val EYE_YAW_UNIT = 0.72f
    internal const val HEAD_YAW_UNIT = 22f
    internal const val EYE_UP_UNIT = 0.22f
    internal const val HEAD_UP_UNIT = 16f
    internal const val EYE_DOWN_UNIT = 0.34f
    internal const val HEAD_DOWN_UNIT = 24f
    internal const val UP_EXIT_DEFAULT = -0.25f
    internal const val UP_EXIT_MAX = 0.20f
    private const val RETURN_FACTOR = 0.80f

    /**
     * Vertical score below which an active [AttentionDirection.UP] state transitions back to
     * [AttentionDirection.FOCUSED]. Leaves a level-camera neutral dead-zone around `scoreY = 0`
     * so looking straight at a top-bezel webcam neither pulls `UP` prematurely back to `FOCUSED`
     * nor pulls `FOCUSED` to `UP`.
     */
    fun upExitThreshold(cal: AttentionCalibration): Float {
        if (!cal.custom) return UP_EXIT_DEFAULT
        val calDownBias = ((-cal.eyePitch / EYE_DOWN_UNIT) + (-cal.headPitchDeg / HEAD_DOWN_UNIT))
            .coerceIn(0f, 0.45f)
        return (UP_EXIT_DEFAULT + calDownBias).coerceAtMost(UP_EXIT_MAX)
    }

    /** True when [scoreY] lies inside the neutral level-camera buffer band between DOWN-focus and UP. */
    fun isInVerticalDeadZone(scoreY: Float, cal: AttentionCalibration): Boolean =
        scoreY > upExitThreshold(cal) && scoreY < 1.0f

    /**
     * Computes user-centric eye gaze `(eyeYaw, eyePitch)` in `-1..1` directly from the two eye
     * corner pairs and iris centers on an unmirrored frame of [aspectRatio] (`width / height`).
     */
    fun extractIrisGaze(
        eyeACorner1: Pair<Float, Float>,
        eyeACorner2: Pair<Float, Float>,
        eyeAIris: Pair<Float, Float>,
        eyeBCorner1: Pair<Float, Float>,
        eyeBCorner2: Pair<Float, Float>,
        eyeBIris: Pair<Float, Float>,
        aspectRatio: Float,
    ): Pair<Float, Float>? {
        val ar = aspectRatio.coerceAtLeast(0.25f)
        fun singleEye(c1: Pair<Float, Float>, c2: Pair<Float, Float>, ir: Pair<Float, Float>): Pair<Float, Float>? {
            val a = (c1.first * ar) to c1.second
            val b = (c2.first * ar) to c2.second
            val p = (ir.first * ar) to ir.second
            val cLeft = if (a.first <= b.first) a else b
            val cRight = if (a.first <= b.first) b else a
            val dx = cRight.first - cLeft.first
            val dy = cRight.second - cLeft.second
            val eyeW = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (eyeW < 1e-4f) return null
            val ux = dx / eyeW
            val uy = dy / eyeW
            // Upward unit vector perpendicular to eye-corner axis in image coordinates (+Y is down).
            val vx = uy
            val vy = -ux
            val mx = (cLeft.first + cRight.first) * 0.5f
            val my = (cLeft.second + cRight.second) * 0.5f
            val rx = p.first - mx
            val ry = p.second - my
            val projH = (rx * ux + ry * uy) / (eyeW * 0.5f)
            val projV = (rx * vx + ry * vy) / (eyeW * 0.25f)
            val yaw = (-projH * 2.6f).coerceIn(-1f, 1f)
            val pitch = (projV * 2.2f).coerceIn(-1f, 1f)
            return yaw to pitch
        }

        val gA = singleEye(eyeACorner1, eyeACorner2, eyeAIris)
        val gB = singleEye(eyeBCorner1, eyeBCorner2, eyeBIris)
        return when {
            gA != null && gB != null -> ((gA.first + gB.first) * 0.5f) to ((gA.second + gB.second) * 0.5f)
            gA != null -> gA
            else -> gB
        }
    }

    /**
     * Extracts user-centric head yaw/pitch and eye gaze from MediaPipe's column-major 4x4 facial
     * transformation matrix, direct 478-point iris geometry (when available), and ARKit-compatible
     * blendshapes. Ignores eyeBlink* so squinting or wearing glasses never triggers false alerts.
     */
    fun extractPose(
        matrix: FloatArray,
        blendshapes: Map<String, Float>,
        irisGaze: Pair<Float, Float>? = null,
    ): AttentionPose {
        val fx = if (matrix.size >= 11) matrix[8] else 0f
        val fy = if (matrix.size >= 11) matrix[9] else 0f
        val fz = if (matrix.size >= 11) matrix[10] else 1f

        val headYawDeg = -Math.toDegrees(atan2(fx.toDouble(), max(fz.toDouble(), 1e-4))).toFloat()
        val headPitchDeg = Math.toDegrees(atan2(fy.toDouble(), hypot(fx.toDouble(), fz.toDouble()).coerceAtLeast(1e-4))).toFloat()

        val eyeLeft = ((blendshapes["eyeLookOutLeft"] ?: 0f) + (blendshapes["eyeLookInRight"] ?: 0f)) * 0.5f
        val eyeRight = ((blendshapes["eyeLookInLeft"] ?: 0f) + (blendshapes["eyeLookOutRight"] ?: 0f)) * 0.5f
        val eyeUp = ((blendshapes["eyeLookUpLeft"] ?: 0f) + (blendshapes["eyeLookUpRight"] ?: 0f)) * 0.5f
        val eyeDown = ((blendshapes["eyeLookDownLeft"] ?: 0f) + (blendshapes["eyeLookDownRight"] ?: 0f)) * 0.5f

        val blendYaw = (eyeRight - eyeLeft).coerceIn(-1f, 1f)
        val blendPitch = (eyeUp - eyeDown).coerceIn(-1f, 1f)
        val eyeYaw = if (irisGaze != null) {
            (irisGaze.first * 0.75f + blendYaw * 0.25f).coerceIn(-1f, 1f)
        } else blendYaw
        val eyePitch = if (irisGaze != null) {
            (irisGaze.second * 0.55f + blendPitch * 0.45f).coerceIn(-1f, 1f)
        } else blendPitch
        return AttentionPose(headYawDeg, headPitchDeg, eyeYaw, eyePitch)
    }

    /**
     * Normalized off-screen scores (`|score| >= 1.0` triggers off-screen):
     * - `scoreX < 0` LEFT, `> 0` RIGHT: head-turn-primary (`HEAD_YAW_UNIT = 22°`) with high
     *   tolerance for normal horizontal eye reading (`EYE_YAW_UNIT = 0.72`), triggering only on a
     *   clear head turn, combined head + eye trend, or pronounced eye deflection.
     * - `scoreY > 0` UP (eye-gaze-primary + head-pose-auxiliary), `< 0` DOWN.
     */
    fun compositeScores(pose: AttentionPose, cal: AttentionCalibration): Pair<Float, Float> {
        val dHeadYaw = pose.headYawDeg - cal.headYawDeg
        val dHeadPitch = pose.headPitchDeg - cal.headPitchDeg
        val dEyeYaw = pose.eyeYaw - cal.eyeYaw
        val dEyePitch = pose.eyePitch - cal.eyePitch

        val scoreX = (dEyeYaw / EYE_YAW_UNIT) + (dHeadYaw / HEAD_YAW_UNIT)
        val rawUp = (dEyePitch / EYE_UP_UNIT) + (dHeadPitch / HEAD_UP_UNIT)
        val rawDown = (-dEyePitch / EYE_DOWN_UNIT) + (-dHeadPitch / HEAD_DOWN_UNIT)
        val scoreY = when {
            rawUp > 0f && rawUp >= rawDown -> rawUp
            rawDown > 0f -> -rawDown
            else -> rawUp
        }
        return scoreX to scoreY
    }

    fun effectiveAngles(pose: AttentionPose, cal: AttentionCalibration): Pair<Float, Float> {
        val (sx, sy) = compositeScores(pose, cal)
        return (sx * 20f) to (sy * 20f)
    }

    /** Instantaneous raw directional classification with hysteresis & level-camera vertical dead-zone. */
    fun classifyRaw(
        sample: FaceSample,
        cal: AttentionCalibration,
        previousRaw: AttentionDirection,
        confirmedDirection: AttentionDirection = previousRaw,
    ): AttentionDirection {
        val pose = sample.pose
        if (!sample.present || pose == null) return AttentionDirection.AWAY
        val (scoreX, scoreY) = compositeScores(pose, cal)

        val leftLimit = if (previousRaw == AttentionDirection.LEFT) RETURN_FACTOR else 1.0f
        val rightLimit = if (previousRaw == AttentionDirection.RIGHT) RETURN_FACTOR else 1.0f
        val downLimit = if (previousRaw == AttentionDirection.DOWN) RETURN_FACTOR else 1.0f
        val upLimit = if (previousRaw == AttentionDirection.UP) RETURN_FACTOR else 1.0f

        val leftRatio = if (scoreX <= -leftLimit) (-scoreX) / leftLimit else 0f
        val rightRatio = if (scoreX >= rightLimit) scoreX / rightLimit else 0f
        val downRatio = if (scoreY <= -downLimit) (-scoreY) / downLimit else 0f
        val upRatio = if (scoreY >= upLimit) scoreY / upLimit else 0f

        val best = maxOf(leftRatio, rightRatio, downRatio, upRatio)
        if (best > 0f) {
            return when (best) {
                leftRatio -> AttentionDirection.LEFT
                rightRatio -> AttentionDirection.RIGHT
                downRatio -> AttentionDirection.DOWN
                else -> AttentionDirection.UP
            }
        }
        val offBehindScreen = confirmedDirection == AttentionDirection.UP ||
            confirmedDirection == AttentionDirection.LEFT ||
            confirmedDirection == AttentionDirection.RIGHT
        return if (offBehindScreen && scoreY > upExitThreshold(cal)) {
            confirmedDirection
        } else {
            AttentionDirection.FOCUSED
        }
    }

    /** Chooses 720p (16:9 or 4:3 up to 1280x720) for accurate iris localization without 1080p/4K overhead. */
    fun pickAnalysisSize(choices: List<Pair<Int, Int>>): Pair<Int, Int>? {
        if (choices.isEmpty()) return null
        fun area(s: Pair<Int, Int>) = s.first.toLong() * s.second
        val fits = choices.filter { (w, h) ->
            val long = max(w, h)
            val short = min(w, h)
            long <= 1280 && short <= 720 && (long * 9 == short * 16 || long * 3 == short * 4)
        }
        if (fits.isNotEmpty()) return fits.maxByOrNull(::area)
        val under720 = choices.filter { (w, h) -> max(w, h) <= 1280 && min(w, h) <= 720 }
        return under720.maxByOrNull(::area) ?: choices.minByOrNull(::area)
    }

    fun directionIcon(direction: AttentionDirection): String = when (direction) {
        AttentionDirection.FOCUSED -> Sym.VISIBILITY
        AttentionDirection.LEFT -> Sym.ARROW_BACK
        AttentionDirection.RIGHT -> Sym.ARROW_FORWARD
        AttentionDirection.DOWN -> Sym.ARROW_DOWNWARD
        AttentionDirection.UP -> Sym.ARROW_UPWARD
        AttentionDirection.AWAY -> Sym.VISIBILITY_OFF
    }

    /** Formats the item's status bar appearance from [snapshot]. */
    fun barState(snapshot: AttentionSnapshot, nowMs: Long, showDuration: Boolean): ItemState {
        return when (snapshot.runState) {
            AttentionRunState.OFF -> ItemState(
                icon = Sym.VISIBILITY_OFF,
                filled = false,
                text = null,
                desc = Env.strOr(R.string.attention_bar_off_desc, "Attention monitor off"),
                tooltip = Env.strOr(R.string.attention_bar_off_tooltip, "Attention monitor off (click to turn on)"),
                active = false,
                tone = Tone.NORMAL,
                widthKey = "attn",
            )
            AttentionRunState.STARTING -> {
                val desc = Env.strOr(R.string.attention_bar_starting_desc, "Attention monitor starting")
                ItemState(
                    icon = Sym.VISIBILITY,
                    filled = false,
                    text = Env.strOr(R.string.attention_bar_starting, "Starting"),
                    desc = desc,
                    tooltip = desc,
                    active = false,
                    tone = Tone.NORMAL,
                    widthKey = "attn",
                )
            }
            AttentionRunState.PAUSED_HIDDEN -> {
                val desc = Env.strOr(R.string.attention_bar_paused_desc, "Attention monitor paused")
                ItemState(
                    icon = Sym.VISIBILITY_OFF,
                    filled = false,
                    text = Env.strOr(R.string.attention_bar_paused, "Paused"),
                    desc = desc,
                    tooltip = desc,
                    active = false,
                    tone = Tone.NORMAL,
                    widthKey = "attn",
                )
            }
            AttentionRunState.PAUSED_BUSY -> ItemState(
                icon = Sym.VIDEOCAM_OFF,
                filled = false,
                text = Env.strOr(R.string.attention_bar_busy, "Busy"),
                desc = Env.strOr(R.string.attention_bar_busy_desc, "Camera in use by another app"),
                tooltip = Env.strOr(R.string.attention_bar_busy_tooltip, "Camera busy; resumes automatically when free"),
                active = false,
                tone = Tone.NORMAL,
                widthKey = "attn",
            )
            AttentionRunState.NO_PERMISSION -> ItemState(
                icon = Sym.VISIBILITY_OFF,
                filled = false,
                text = Env.strOr(R.string.attention_bar_no_permission, "No access"),
                desc = Env.strOr(R.string.attention_bar_no_permission_desc, "Camera permission needed"),
                tooltip = Env.strOr(R.string.attention_bar_no_permission_tooltip, "Click to grant camera permission"),
                active = false,
                tone = Tone.WARN,
                widthKey = "attn",
            )
            AttentionRunState.NO_CAMERA -> {
                val desc = Env.strOr(R.string.attention_bar_no_camera_desc, "No usable camera detected")
                ItemState(
                    icon = Sym.VIDEOCAM_OFF,
                    filled = false,
                    text = Env.strOr(R.string.attention_bar_no_camera, "No camera"),
                    desc = desc,
                    tooltip = desc,
                    active = false,
                    tone = Tone.WARN,
                    widthKey = "attn",
                )
            }
            AttentionRunState.REFUSED -> ItemState(
                icon = Sym.VIDEOCAM_OFF,
                filled = false,
                text = Env.strOr(R.string.attention_bar_refused, "Refused"),
                desc = Env.strOr(R.string.attention_bar_refused_desc, "System refused camera access"),
                tooltip = Env.strOr(R.string.attention_bar_refused_tooltip, "System temporarily refused to open camera"),
                active = false,
                tone = Tone.WARN,
                widthKey = "attn",
            )
            AttentionRunState.FAILED -> {
                val detail = snapshot.errorDetail?.takeIf { it.isNotBlank() }
                val tooltip = if (detail != null) {
                    Env.strOr(R.string.attention_bar_failed_tooltip_detail, "Attention monitor error: $detail", detail)
                } else {
                    Env.strOr(R.string.attention_bar_failed_tooltip, "Attention monitor error; click for details")
                }
                ItemState(
                    icon = Sym.ERROR,
                    filled = false,
                    text = Env.strOr(R.string.attention_bar_failed, "Error"),
                    desc = Env.strOr(R.string.attention_bar_failed_desc, "Attention monitor error"),
                    tooltip = tooltip,
                    active = false,
                    tone = Tone.WARN,
                    widthKey = "attn",
                )
            }
            AttentionRunState.RUNNING -> {
                val dir = snapshot.direction
                val label = dir.label
                val elapsed = (nowMs - snapshot.directionSinceMs).coerceAtLeast(0L)
                val text = if (showDuration) "$label ${Fmt.duration(elapsed)}" else label
                val tone = when {
                    dir == AttentionDirection.FOCUSED -> Tone.NORMAL
                    snapshot.alerting -> Tone.ALERT
                    else -> Tone.WARN
                }
                val desc = Env.strOr(R.string.attention_bar_running_desc, "Attention: $label", label)
                val tooltip = if (snapshot.stats.totalMs > 0L) {
                    val pct = snapshot.stats.focusPercent
                    Env.strOr(
                        R.string.attention_bar_running_tooltip_stats,
                        "Attention: $label (focus rate $pct%)",
                        label,
                        pct,
                    )
                } else {
                    desc
                }
                ItemState(
                    icon = directionIcon(dir),
                    filled = true,
                    text = text,
                    desc = desc,
                    tooltip = tooltip,
                    active = dir != AttentionDirection.FOCUSED,
                    tone = tone,
                    widthKey = if (showDuration) "attn-dur" else "attn",
                )
            }
        }
    }
}

/** Stateful temporal debouncer, EMA smoother, and in-memory session stats accumulator. */
class AttentionTracker {
    private companion object {
        const val SMOOTH_ALPHA = 0.6f
        const val MAX_DT_MS = 5_000L
        const val SWITCH_DEBOUNCE_MS = 500L
    }

    private var confirmed: AttentionDirection = AttentionDirection.FOCUSED
    private var raw: AttentionDirection = AttentionDirection.FOCUSED
    private var smoothedPose: AttentionPose? = null
    private var lastFaceBox: NormalizedBox? = null
    private var lastNoseTip: Pair<Float, Float>? = null
    private var lastLeftIris: Pair<Float, Float>? = null
    private var lastRightIris: Pair<Float, Float>? = null

    private var directionSinceMs: Long = 0L
    private var awaySinceMs: Long = 0L
    private var lastStepMs: Long? = null

    private var offCandidateStartMs: Long? = null
    private var returnCandidateStartMs: Long? = null
    private var switchCandidateDir: AttentionDirection? = null
    private var switchCandidateStartMs: Long? = null

    private var totalMs: Long = 0L
    private val byDirection = HashMap<AttentionDirection, Long>()

    fun pauseTiming() {
        lastStepMs = null
        offCandidateStartMs = null
        returnCandidateStartMs = null
        switchCandidateDir = null
        switchCandidateStartMs = null
    }

    fun resetStats() {
        totalMs = 0L
        byDirection.clear()
    }

    fun step(
        sample: FaceSample,
        nowMs: Long,
        sensitivity: AttentionSensitivity,
        cal: AttentionCalibration,
        fps: Float = 0f,
    ): AttentionSnapshot {
        val prevStep = lastStepMs
        if (prevStep == null) {
            if (directionSinceMs == 0L) directionSinceMs = nowMs
        } else {
            val dt = (nowMs - prevStep).coerceIn(0L, MAX_DT_MS)
            totalMs += dt
            byDirection[confirmed] = (byDirection[confirmed] ?: 0L) + dt
        }
        lastStepMs = nowMs

        val poseToUse = if (sample.present && sample.pose != null) {
            val prev = smoothedPose
            val next = if (prev == null) sample.pose else AttentionPose(
                headYawDeg = prev.headYawDeg + (sample.pose.headYawDeg - prev.headYawDeg) * SMOOTH_ALPHA,
                headPitchDeg = prev.headPitchDeg + (sample.pose.headPitchDeg - prev.headPitchDeg) * SMOOTH_ALPHA,
                eyeYaw = prev.eyeYaw + (sample.pose.eyeYaw - prev.eyeYaw) * SMOOTH_ALPHA,
                eyePitch = prev.eyePitch + (sample.pose.eyePitch - prev.eyePitch) * SMOOTH_ALPHA,
            )
            smoothedPose = next
            lastFaceBox = sample.box
            lastNoseTip = sample.noseTip
            lastLeftIris = sample.leftIris
            lastRightIris = sample.rightIris
            next
        } else {
            smoothedPose = null
            lastFaceBox = null
            lastNoseTip = null
            lastLeftIris = null
            lastRightIris = null
            null
        }

        val effectiveSample = if (poseToUse != null) sample.copy(pose = poseToUse) else sample
        raw = AttentionRules.classifyRaw(effectiveSample, cal, raw, confirmed)

        when {
            confirmed == AttentionDirection.FOCUSED -> {
                returnCandidateStartMs = null
                switchCandidateDir = null
                switchCandidateStartMs = null
                if (raw == AttentionDirection.FOCUSED) {
                    offCandidateStartMs = null
                } else {
                    val start = offCandidateStartMs ?: nowMs.also { offCandidateStartMs = it }
                    if (nowMs - start >= sensitivity.leaveMs) {
                        confirmed = raw
                        directionSinceMs = nowMs
                        awaySinceMs = nowMs
                        offCandidateStartMs = null
                    }
                }
            }
            raw == AttentionDirection.FOCUSED -> {
                offCandidateStartMs = null
                switchCandidateDir = null
                switchCandidateStartMs = null
                val start = returnCandidateStartMs ?: nowMs.also { returnCandidateStartMs = it }
                if (nowMs - start >= sensitivity.returnMs) {
                    confirmed = AttentionDirection.FOCUSED
                    directionSinceMs = nowMs
                    awaySinceMs = 0L
                    returnCandidateStartMs = null
                }
            }
            else -> {
                returnCandidateStartMs = null
                offCandidateStartMs = null
                if (raw == confirmed) {
                    switchCandidateDir = null
                    switchCandidateStartMs = null
                } else {
                    val switchWait = min(sensitivity.leaveMs, SWITCH_DEBOUNCE_MS)
                    if (switchCandidateDir != raw) {
                        switchCandidateDir = raw
                        switchCandidateStartMs = nowMs
                    }
                    val start = switchCandidateStartMs ?: nowMs
                    if (nowMs - start >= switchWait) {
                        confirmed = raw
                        directionSinceMs = nowMs
                        switchCandidateDir = null
                        switchCandidateStartMs = null
                    }
                }
            }
        }

        return snapshot(
            runState = AttentionRunState.RUNNING,
            userEnabled = true,
            cal = cal,
            fps = fps,
            nowMs = nowMs,
            sensitivity = sensitivity,
        )
    }

    fun snapshot(
        runState: AttentionRunState,
        userEnabled: Boolean,
        cal: AttentionCalibration,
        fps: Float,
        nowMs: Long = lastStepMs ?: 0L,
        sensitivity: AttentionSensitivity = AttentionSensitivity.BALANCED,
        errorDetail: String? = null,
    ): AttentionSnapshot {
        val alerting = runState == AttentionRunState.RUNNING &&
            confirmed != AttentionDirection.FOCUSED &&
            awaySinceMs > 0L &&
            (nowMs - awaySinceMs) >= sensitivity.alertMs
        val scores = smoothedPose?.let { AttentionRules.compositeScores(it, cal) }
        val sx = scores?.first ?: 0f
        val sy = scores?.second ?: 0f
        val focusedMs = byDirection[AttentionDirection.FOCUSED] ?: 0L
        return AttentionSnapshot(
            runState = runState,
            userEnabled = userEnabled,
            direction = confirmed,
            rawDirection = raw,
            alerting = alerting,
            directionSinceMs = directionSinceMs,
            awaySinceMs = awaySinceMs,
            lastPose = smoothedPose,
            effectiveYawDeg = sx * 20f,
            effectivePitchDeg = sy * 20f,
            gazeScoreX = sx,
            gazeScoreY = sy,
            calibration = cal,
            stats = AttentionStats(totalMs = totalMs, focusedMs = focusedMs, byDirection = HashMap(byDirection)),
            fps = fps,
            faceBox = lastFaceBox,
            noseTip = lastNoseTip,
            leftIris = lastLeftIris,
            rightIris = lastRightIris,
            sensitivity = sensitivity,
            errorDetail = errorDetail,
        )
    }
}
