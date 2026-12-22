package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Physical screen direction relative to Googlebook's camera. */
enum class ScreenDirection(val key: String) {
    UP("up"),
    LEFT("left"),
    RIGHT("right"),
    OTHER("other"),
    NONE("none");

    val label: String
        get() = when (this) {
            UP -> Env.strOr(R.string.keyboard_dir_up, "Up")
            LEFT -> Env.strOr(R.string.keyboard_dir_left, "Left")
            RIGHT -> Env.strOr(R.string.keyboard_dir_right, "Right")
            OTHER -> Env.strOr(R.string.keyboard_dir_other, "Unfocused")
            NONE -> Env.strOr(R.string.keyboard_dir_none, "Pointer only")
        }

    companion object {
        fun fromKey(raw: String?): ScreenDirection = when (raw?.trim()?.lowercase()) {
            "up" -> UP
            "left" -> LEFT
            "right" -> RIGHT
            "other" -> OTHER
            "none", "off" -> NONE
            else -> UP
        }

        fun fromAttention(dir: AttentionDirection): ScreenDirection? = when (dir) {
            AttentionDirection.UP -> UP
            AttentionDirection.LEFT -> LEFT
            AttentionDirection.RIGHT -> RIGHT
            AttentionDirection.FOCUSED, AttentionDirection.DOWN, AttentionDirection.AWAY -> null
        }
    }
}

@Serializable
data class SmartDeviceTopology(
    val deviceId: String,
    val directionKey: String = ScreenDirection.UP.key,
    val hostedOnDeviceId: String = "",
    val activityPort: Int = 19878,
    val enabled: Boolean = true,
) {
    val direction: ScreenDirection
        get() = ScreenDirection.fromKey(directionKey)

    val sanitizedHostId: String
        get() = hostedOnDeviceId.trim().takeIf { it.isNotEmpty() && it != deviceId } ?: ""

    val sanitizedPort: Int
        get() = if (activityPort in 1..65535) activityPort else 19878
}

object SmartTopologyCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }

    fun decode(raw: String?): List<SmartDeviceTopology> {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return emptyList()
        return runCatching {
            json.decodeFromString<List<SmartDeviceTopology>>(clean)
        }.getOrDefault(emptyList())
            .filter { it.deviceId.isNotBlank() }
            .distinctBy { it.deviceId }
            .map { cfg ->
                cfg.copy(
                    deviceId = cfg.deviceId.trim(),
                    directionKey = ScreenDirection.fromKey(cfg.directionKey).key,
                    hostedOnDeviceId = cfg.sanitizedHostId,
                    activityPort = cfg.sanitizedPort,
                )
            }
    }

    fun encode(items: List<SmartDeviceTopology>): String =
        json.encodeToString(items.distinctBy { it.deviceId })

    fun mergeWithDevices(
        existing: List<SmartDeviceTopology>,
        devices: List<RemoteDeviceSummary>,
    ): List<SmartDeviceTopology> {
        val byId = existing.associateBy { it.deviceId }
        val knownIds = devices.map { it.id }.toSet()
        val out = ArrayList<SmartDeviceTopology>(devices.size + existing.size)
        for (dev in devices) {
            if (!dev.isKeyboardCapable || dev.id.isBlank()) continue
            val saved = byId[dev.id]
            out.add(
                saved?.copy(
                    hostedOnDeviceId = saved.sanitizedHostId.takeIf { it in knownIds }.orEmpty(),
                    activityPort = saved.sanitizedPort,
                ) ?: SmartDeviceTopology(deviceId = dev.id),
            )
        }
        for (saved in existing) {
            if (saved.deviceId !in knownIds && saved.deviceId.isNotBlank()) {
                out.add(saved)
            }
        }
        return out
    }

    /**
     * Walks the host chain for [deviceId] while guarding against cycles (`A -> B -> A`).
     */
    fun resolveHostChain(deviceId: String, byId: Map<String, SmartDeviceTopology>): List<String> {
        val chain = ArrayList<String>()
        val visited = hashSetOf(deviceId)
        var cur = byId[deviceId]?.sanitizedHostId.orEmpty()
        while (cur.isNotEmpty() && cur in byId && visited.add(cur)) {
            chain.add(cur)
            cur = byId[cur]?.sanitizedHostId.orEmpty()
        }
        return chain
    }

    /**
     * Checks whether assigning [candidateHostId] as the host of [childId] would introduce a cycle.
     */
    fun wouldCycle(childId: String, candidateHostId: String, byId: Map<String, SmartDeviceTopology>): Boolean {
        val cleanHost = candidateHostId.trim()
        if (cleanHost.isEmpty()) return false
        if (cleanHost == childId) return true
        val visited = hashSetOf(childId)
        var cur = cleanHost
        while (cur.isNotEmpty() && visited.add(cur)) {
            cur = byId[cur]?.sanitizedHostId.orEmpty()
        }
        return cur.isNotEmpty()
    }
}

enum class LocalPointerKind {
    CLICK,
    SCROLL,
    HOVER,
    FOCUS;

    val label: String
        get() = when (this) {
            CLICK -> Env.strOr(R.string.keyboard_ptr_click, "Click")
            SCROLL -> Env.strOr(R.string.keyboard_ptr_scroll, "Touch scroll")
            HOVER -> Env.strOr(R.string.keyboard_ptr_hover, "Pointer move")
            FOCUS -> Env.strOr(R.string.keyboard_ptr_focus, "Window switch")
        }
}

data class LocalActivitySnapshot(
    val lastPointerMs: Long = 0L,
    val lastStrongPointerMs: Long = 0L,
    val lastClickOrScrollMs: Long = 0L,
    val lastConfirmedHoverMs: Long = 0L,
    val lastKind: LocalPointerKind? = null,
    val lastKeystrokeMs: Long = 0L,
    val lastLocalKeystrokeMs: Long = 0L,
)

data class RemoteActivitySample(
    val deviceId: String,
    val reachable: Boolean = false,
    val sampledAtMs: Long = 0L,
    val cursorMoveAgeMs: Long = NO_ACTIVITY_MS,
    val trackpadAgeMs: Long = NO_ACTIVITY_MS,
    val clickAgeMs: Long = NO_ACTIVITY_MS,
    val scrollAgeMs: Long = NO_ACTIVITY_MS,
    val cursorDeltaPx: Int = 0,
    val trackpadGesture: Boolean = false,
    val rttMs: Int = 0,
    val permissionMode: String = "",
    val error: String = "",
) {
    fun effectiveAgeMs(rawAgeMs: Long, nowMs: Long): Long {
        if (!reachable || rawAgeMs < 0L || rawAgeMs >= NO_ACTIVITY_MS) return NO_ACTIVITY_MS
        val elapsedSinceSample = max(0L, nowMs - sampledAtMs)
        return rawAgeMs + elapsedSinceSample
    }

    fun cursorOrClickAgeMs(nowMs: Long): Long =
        min(effectiveAgeMs(cursorMoveAgeMs, nowMs), effectiveAgeMs(clickAgeMs, nowMs))

    fun trackpadEffectiveAgeMs(nowMs: Long): Long {
        val tp = effectiveAgeMs(trackpadAgeMs, nowMs)
        if (tp < NO_ACTIVITY_MS) return tp
        return if (trackpadGesture && reachable) 120L + max(0L, nowMs - sampledAtMs) else NO_ACTIVITY_MS
    }

    fun bestPointerAgeMs(nowMs: Long): Long = min(
        cursorOrClickAgeMs(nowMs),
        min(trackpadEffectiveAgeMs(nowMs), effectiveAgeMs(scrollAgeMs, nowMs)),
    )

    companion object {
        const val NO_ACTIVITY_MS = 600_000L

        fun formatErrorLabel(rawError: String?, port: Int): String {
            val clean = rawError?.trim().orEmpty()
            if (clean.isEmpty()) {
                return Env.strOr(R.string.keyboard_telemetry_offline, "Telemetry offline :$port", port)
            }
            val lower = clean.lowercase(Locale.ROOT)
            if (lower == "connecting" || lower.contains("waking")) {
                return Env.strOr(R.string.keyboard_telemetry_connecting, "Connecting telemetry :$port", port)
            }
            val reason = when {
                lower.contains("timed out") || lower.contains("timeout") ->
                    Env.strOr(R.string.keyboard_telemetry_reason_timeout, "Timed out")
                lower.contains("refused") ->
                    Env.strOr(R.string.keyboard_telemetry_reason_refused, "Connection refused")
                lower.startsWith("http 404") || lower.startsWith("http 405") || lower.startsWith("http 501") ->
                    Env.strOr(R.string.keyboard_telemetry_reason_no_endpoint, "No telemetry API")
                lower.startsWith("http ") -> clean.take(12)
                lower.contains("unsupported") ->
                    Env.strOr(R.string.keyboard_telemetry_reason_unsupported, "Unsupported")
                lower.contains("ok=false") ->
                    Env.strOr(R.string.keyboard_telemetry_reason_not_ready, "Not ready")
                lower.contains("unreachable") || lower.contains("no route") ->
                    Env.strOr(R.string.keyboard_telemetry_reason_unreachable, "Unreachable")
                lower.contains("reset") || lower.contains("broken pipe") ->
                    Env.strOr(R.string.keyboard_telemetry_reason_reset, "Connection reset")
                lower == "direct_no_response" || lower == "no direct response" ->
                    Env.strOr(R.string.keyboard_telemetry_reason_no_direct_response, "No direct response")
                else -> clean.take(12)
            }
            return Env.strOr(R.string.keyboard_telemetry_offline_reason, "Offline :$port ($reason)", port, reason)
        }
    }
}

data class SmartCandidateDevice(
    val deviceId: String,
    val displayTitle: String,
    val online: Boolean,
    val topology: SmartDeviceTopology,
    val activity: RemoteActivitySample,
)

enum class SmartTargetKind { LOCAL, REMOTE }

data class SmartRouteTarget(
    val kind: SmartTargetKind,
    val deviceId: String = "",
) {
    companion object {
        val LOCAL = SmartRouteTarget(SmartTargetKind.LOCAL, "")
        fun remote(deviceId: String) = SmartRouteTarget(SmartTargetKind.REMOTE, deviceId)
    }
}

enum class DecisionReason {
    DISABLED,
    MANUAL_OVERRIDE,
    LOCAL_POINTER,
    REMOTE_NESTED_CO_MOVE,
    REMOTE_TRACKPAD,
    REMOTE_POINTER,
    TYPING_HOLD,
    GAZE_REMOTE,
    GAZE_LOCAL,
    GAZE_DOWN_HOLD,
    AWAY_RELEASE,
    HOLD_CURRENT;

    val label: String
        get() = when (this) {
            DISABLED -> Env.strOr(R.string.keyboard_reason_disabled, "Disabled")
            MANUAL_OVERRIDE -> Env.strOr(R.string.keyboard_reason_manual_override, "Manual override lock")
            LOCAL_POINTER -> Env.strOr(R.string.keyboard_reason_local_pointer, "Local touch/click priority")
            REMOTE_NESTED_CO_MOVE -> Env.strOr(R.string.keyboard_reason_remote_nested_co_move, "Host & nested remote co-moving")
            REMOTE_TRACKPAD -> Env.strOr(R.string.keyboard_reason_remote_trackpad, "Host trackpad active")
            REMOTE_POINTER -> Env.strOr(R.string.keyboard_reason_remote_pointer, "Remote cursor active")
            TYPING_HOLD -> Env.strOr(R.string.keyboard_reason_typing_hold, "Typing anti-switch hold")
            GAZE_REMOTE -> Env.strOr(R.string.keyboard_reason_gaze_remote, "Gaze auto-switch")
            GAZE_LOCAL -> Env.strOr(R.string.keyboard_reason_gaze_local, "Gaze back on local")
            GAZE_DOWN_HOLD -> Env.strOr(R.string.keyboard_reason_gaze_down_hold, "Looking down at keyboard")
            AWAY_RELEASE -> Env.strOr(R.string.keyboard_reason_away_release, "Away timeout release")
            HOLD_CURRENT -> Env.strOr(R.string.keyboard_reason_hold_current, "Holding current target")
        }
}

data class SmartRoutingInput(
    val nowMs: Long,
    val enabled: Boolean,
    val currentTarget: SmartRouteTarget,
    val attentionRunState: AttentionRunState,
    val attentionDirection: AttentionDirection,
    val local: LocalActivitySnapshot,
    val devices: List<SmartCandidateDevice>,
    val nestedReturnOnTrackpadOnly: Boolean = true,
    val useCamera: Boolean = true,
)

data class SmartRoutingDecision(
    val target: SmartRouteTarget,
    val reason: DecisionReason,
    val detail: String = "",
    val shouldSwitch: Boolean = false,
    val manualCooldownRemainingMs: Long = 0L,
)

/** Confirms sustained local pointer hover so a single stray hover cannot pull routing off remote. */
class LocalHoverBurstTracker(
    private val confirmMs: Long = SmartKeyboardArbiter.LOCAL_HOVER_CONFIRM_MS,
    private val gapMs: Long = SmartKeyboardArbiter.LOCAL_HOVER_GAP_MS,
    private val minEvents: Int = SmartKeyboardArbiter.LOCAL_HOVER_MIN_EVENTS,
) {
    private var burstStartMs: Long = 0L
    private var lastHoverMs: Long = 0L
    private var count: Int = 0

    fun onHover(nowMs: Long): Boolean {
        if (lastHoverMs <= 0L || nowMs - lastHoverMs > gapMs) {
            burstStartMs = nowMs
            lastHoverMs = nowMs
            count = 1
            return false
        }
        lastHoverMs = nowMs
        count += 1
        return count >= minEvents && (nowMs - burstStartMs) >= confirmMs
    }

    fun reset() {
        burstStartMs = 0L
        lastHoverMs = 0L
        count = 0
    }
}

/**
 * Pure, deterministic arbitration engine combining attention direction, local Googlebook
 * pointer activity, and remote cursor/trackpad activity across host -> nested remote topologies.
 */
class SmartKeyboardArbiter {
    companion object {
        const val POINTER_ACTIVE_WINDOW_MS = 1_100L
        const val CO_MOVE_WINDOW_MS = 900L
        const val PARENT_ONLY_GRACE_MS = 260L
        const val TRACKPAD_OVERRIDE_LEAD_MS = 250L
        const val POINTER_STICKY_MS = 2_400L
        const val TYPING_HOLD_MS = 1_100L
        const val LOCAL_HOVER_CONFIRM_MS = 250L
        const val LOCAL_HOVER_GAP_MS = 450L
        const val LOCAL_HOVER_MIN_EVENTS = 2
        const val GAZE_SWITCH_DWELL_MS = 550L
        const val AWAY_RELEASE_MS = 5_000L
        const val MANUAL_OVERRIDE_COOLDOWN_MS = 8_000L
        const val MANUAL_BREAK_GRACE_MS = 250L
        const val TRACKPAD_FRESHNESS_BONUS_MS = 150L
        const val TIE_BREAKER_MS = 150L
    }

    private var manualOverrideAtMs: Long = 0L
    private var manualOverrideTarget: SmartRouteTarget? = null
    private var lastPointerWinner: SmartRouteTarget? = null
    private var lastPointerWinAtMs: Long = 0L
    private var pendingGazeTarget: SmartRouteTarget? = null
    private var pendingGazeSinceMs: Long = 0L
    private var awaySinceMs: Long = 0L
    private val parentOnlySinceMs = HashMap<String, Long>()
    private val lastRemoteByDirection = HashMap<ScreenDirection, String>()

    fun recordManualOverride(target: SmartRouteTarget, nowMs: Long) {
        manualOverrideAtMs = nowMs
        manualOverrideTarget = target
        pendingGazeTarget = null
        pendingGazeSinceMs = 0L
        awaySinceMs = 0L
        parentOnlySinceMs.clear()
        if (target.kind == SmartTargetKind.REMOTE && target.deviceId.isNotBlank()) {
            lastPointerWinner = target
        }
    }

    fun clearManualOverride() {
        manualOverrideAtMs = 0L
        manualOverrideTarget = null
    }

    fun reset() {
        clearManualOverride()
        lastPointerWinner = null
        lastPointerWinAtMs = 0L
        pendingGazeTarget = null
        pendingGazeSinceMs = 0L
        awaySinceMs = 0L
        parentOnlySinceMs.clear()
        lastRemoteByDirection.clear()
    }

    private data class RemoteBid(
        val device: SmartCandidateDevice,
        val reason: DecisionReason,
        val effectiveAgeMs: Long,
        val detail: String,
    )

    private fun rememberDirectionFor(
        dev: SmartCandidateDevice,
        byId: Map<String, SmartCandidateDevice>,
        topoById: Map<String, SmartDeviceTopology>,
    ) {
        val dir = dev.topology.direction
        if (dir != ScreenDirection.NONE && dir != ScreenDirection.OTHER) {
            lastRemoteByDirection[dir] = dev.deviceId
        }
        for (hostId in SmartTopologyCodec.resolveHostChain(dev.deviceId, topoById)) {
            val hostDir = byId[hostId]?.topology?.direction ?: continue
            if (hostDir != ScreenDirection.NONE && hostDir != ScreenDirection.OTHER) {
                lastRemoteByDirection[hostDir] = dev.deviceId
            }
        }
    }

    fun evaluate(input: SmartRoutingInput): SmartRoutingDecision {
        val now = input.nowMs
        if (!input.enabled) {
            return SmartRoutingDecision(
                target = input.currentTarget,
                reason = DecisionReason.DISABLED,
                detail = Env.strOr(R.string.keyboard_smart_detail_disabled, "Smart routing is off"),
                shouldSwitch = false,
            )
        }
        val activeRemotes = input.devices.filter { it.online && it.topology.enabled }
        val byId = activeRemotes.associateBy { it.deviceId }
        val topoById = activeRemotes.associate { it.deviceId to it.topology }

        // Remember the most recent active target for each screen direction (including its host chain)
        if (input.currentTarget.kind == SmartTargetKind.REMOTE) {
            byId[input.currentTarget.deviceId]?.let { curDev ->
                rememberDirectionFor(curDev, byId, topoById)
            }
        }

        // Compute best remote pointer candidate + host/child nested resolution
        val remoteBid = selectRemoteBid(
            now = now,
            currentTarget = input.currentTarget,
            activeRemotes = activeRemotes,
            byId = byId,
            topoById = topoById,
            nestedReturnOnTrackpadOnly = input.nestedReturnOnTrackpadOnly,
        )

        // Determine if local typing guard is active (blocks accidental trackpad hover/gaze jitter)
        val typingAge = if (input.local.lastKeystrokeMs > 0L) max(0L, now - input.local.lastKeystrokeMs) else Long.MAX_VALUE
        val typingActive = typingAge < TYPING_HOLD_MS

        // Determine local pointer activity age (while remote, require confirmed sustained hover or click/scroll)
        val localEventMs = when {
            input.currentTarget.kind == SmartTargetKind.REMOTE && typingActive ->
                input.local.lastClickOrScrollMs
            input.currentTarget.kind == SmartTargetKind.REMOTE ->
                max(input.local.lastClickOrScrollMs, input.local.lastConfirmedHoverMs)
            else ->
                input.local.lastStrongPointerMs
        }
        val localAgeMs = if (localEventMs > 0L) max(0L, now - localEventMs) else RemoteActivitySample.NO_ACTIVITY_MS
        val localActive = localAgeMs <= POINTER_ACTIVE_WINDOW_MS

        // 1. Manual override lock (8s), cleared early if user moves pointer on a DIFFERENT machine
        if (manualOverrideAtMs > 0L && now - manualOverrideAtMs < MANUAL_OVERRIDE_COOLDOWN_MS) {
            val lockedTarget = manualOverrideTarget ?: input.currentTarget
            val breakCutoff = manualOverrideAtMs + MANUAL_BREAK_GRACE_MS
            var brokenByTarget: SmartRouteTarget? = null

            if (localActive && localEventMs > breakCutoff && lockedTarget != SmartRouteTarget.LOCAL) {
                brokenByTarget = SmartRouteTarget.LOCAL
            } else if (remoteBid != null) {
                val bidTarget = SmartRouteTarget.remote(remoteBid.device.deviceId)
                val remoteEventMs = remoteBid.device.activity.sampledAtMs - remoteBid.device.activity.bestPointerAgeMs(remoteBid.device.activity.sampledAtMs)
                if (bidTarget != lockedTarget && remoteEventMs > breakCutoff) {
                    brokenByTarget = bidTarget
                }
            }

            if (brokenByTarget != null) {
                clearManualOverride()
            } else {
                val remaining = max(0L, MANUAL_OVERRIDE_COOLDOWN_MS - (now - manualOverrideAtMs))
                val secs = (remaining + 999L) / 1000L
                return SmartRoutingDecision(
                    target = input.currentTarget,
                    reason = DecisionReason.MANUAL_OVERRIDE,
                    detail = Env.strOr(R.string.keyboard_smart_detail_manual_lock, "Manual lock (${secs}s)", secs),
                    shouldSwitch = false,
                    manualCooldownRemainingMs = remaining,
                )
            }
        } else if (manualOverrideAtMs > 0L) {
            clearManualOverride()
        }

        // 2. Pointer / Trackpad arbitration between Local and Remote
        if (localActive || remoteBid != null) {
            val chosenIsLocal = when {
                localActive && remoteBid == null -> true
                !localActive && remoteBid != null -> false
                else -> {
                    val rAge = remoteBid!!.effectiveAgeMs
                    when (input.currentTarget.kind) {
                        SmartTargetKind.LOCAL -> localAgeMs <= rAge + TIE_BREAKER_MS
                        SmartTargetKind.REMOTE -> localAgeMs + TIE_BREAKER_MS < rAge
                    }
                }
            }

            if (chosenIsLocal) {
                val target = SmartRouteTarget.LOCAL
                lastPointerWinner = target
                lastPointerWinAtMs = now
                pendingGazeTarget = null
                awaySinceMs = 0L
                val kindLabel = input.local.lastKind?.label ?: Env.strOr(R.string.keyboard_ptr_local, "Local pointer")
                return SmartRoutingDecision(
                    target = target,
                    reason = DecisionReason.LOCAL_POINTER,
                    detail = Env.strOr(
                        R.string.keyboard_smart_detail_local_active,
                        "$kindLabel active; controlling local device",
                        kindLabel,
                    ),
                    shouldSwitch = input.currentTarget != target,
                )
            } else if (remoteBid != null) {
                val target = SmartRouteTarget.remote(remoteBid.device.deviceId)
                lastPointerWinner = target
                lastPointerWinAtMs = now
                pendingGazeTarget = null
                awaySinceMs = 0L
                rememberDirectionFor(remoteBid.device, byId, topoById)
                return SmartRoutingDecision(
                    target = target,
                    reason = remoteBid.reason,
                    detail = remoteBid.detail,
                    shouldSwitch = input.currentTarget != target,
                )
            }
        }

        if (!input.useCamera) {
            pendingGazeTarget = null
            awaySinceMs = 0L
        }

        // 3. Typing protection (gaze changes must wait until typing pauses for ~1.1s)
        if (typingActive) {
            pendingGazeTarget = null
            return SmartRoutingDecision(
                target = input.currentTarget,
                reason = DecisionReason.TYPING_HOLD,
                detail = Env.strOr(R.string.keyboard_smart_detail_typing_hold, "Typing active; ignoring gaze jitter"),
                shouldSwitch = false,
            )
        }

        // 4. Pointer sticky window: let the recent pointer choice settle before gaze pulls back
        if (lastPointerWinAtMs > 0L &&
            now - lastPointerWinAtMs < POINTER_STICKY_MS &&
            lastPointerWinner == input.currentTarget
        ) {
            return SmartRoutingDecision(
                target = input.currentTarget,
                reason = DecisionReason.HOLD_CURRENT,
                detail = Env.strOr(
                    R.string.keyboard_smart_detail_pointer_sticky,
                    "Pointer recently active; holding current target",
                ),
                shouldSwitch = false,
            )
        }

        if (!input.useCamera) {
            return SmartRoutingDecision(
                target = input.currentTarget,
                reason = DecisionReason.HOLD_CURRENT,
                detail = Env.strOr(
                    R.string.keyboard_smart_detail_cursor_only_wait,
                    "Cursor-only mode · Waiting for mouse/trackpad signal",
                ),
                shouldSwitch = false,
            )
        }

        // 5. Gaze-based fallback / pre-switch when pointers are idle
        if (input.attentionRunState == AttentionRunState.RUNNING) {
            when (input.attentionDirection) {
                AttentionDirection.DOWN -> {
                    pendingGazeTarget = null
                    awaySinceMs = 0L
                    return SmartRoutingDecision(
                        target = input.currentTarget,
                        reason = DecisionReason.GAZE_DOWN_HOLD,
                        detail = Env.strOr(
                            R.string.keyboard_smart_detail_gaze_down,
                            "Looking down at keyboard; holding current mapping",
                        ),
                        shouldSwitch = false,
                    )
                }

                AttentionDirection.AWAY -> {
                    pendingGazeTarget = null
                    if (awaySinceMs == 0L) awaySinceMs = now
                    val awayElapsed = now - awaySinceMs
                    val limitSec = AWAY_RELEASE_MS / 1000L
                    if (awayElapsed >= AWAY_RELEASE_MS && input.currentTarget.kind == SmartTargetKind.REMOTE) {
                        return SmartRoutingDecision(
                            target = SmartRouteTarget.LOCAL,
                            reason = DecisionReason.AWAY_RELEASE,
                            detail = Env.strOr(
                                R.string.keyboard_smart_detail_away_release,
                                "Away over ${limitSec}s; returning to local",
                                limitSec,
                            ),
                            shouldSwitch = true,
                        )
                    }
                    val elapsedSec = awayElapsed / 1000L
                    return SmartRoutingDecision(
                        target = input.currentTarget,
                        reason = DecisionReason.HOLD_CURRENT,
                        detail = if (input.currentTarget.kind == SmartTargetKind.REMOTE) {
                            Env.strOr(
                                R.string.keyboard_smart_detail_away_brief,
                                "Briefly away (${elapsedSec}s/${limitSec}s)",
                                elapsedSec,
                                limitSec,
                            )
                        } else {
                            Env.strOr(R.string.keyboard_smart_detail_away_now, "Currently away")
                        },
                        shouldSwitch = false,
                    )
                }

                AttentionDirection.FOCUSED -> {
                    awaySinceMs = 0L
                    if (input.currentTarget == SmartRouteTarget.LOCAL) {
                        pendingGazeTarget = null
                        return SmartRoutingDecision(
                            target = SmartRouteTarget.LOCAL,
                            reason = DecisionReason.GAZE_LOCAL,
                            detail = Env.strOr(R.string.keyboard_smart_detail_gaze_local_now, "Looking at local screen"),
                            shouldSwitch = false,
                        )
                    }
                    return evaluateGazeDwell(
                        now = now,
                        desired = SmartRouteTarget.LOCAL,
                        current = input.currentTarget,
                        reason = DecisionReason.GAZE_LOCAL,
                        detail = Env.strOr(R.string.keyboard_smart_detail_gaze_local_back, "Gaze returned to local screen"),
                    )
                }

                AttentionDirection.UP, AttentionDirection.LEFT, AttentionDirection.RIGHT -> {
                    awaySinceMs = 0L
                    val screenDir = ScreenDirection.fromAttention(input.attentionDirection)!!
                    val chosenRemote = pickGazeRemote(screenDir, input.currentTarget, activeRemotes, byId, topoById)
                    if (chosenRemote == null) {
                        pendingGazeTarget = null
                        val dirLabel = screenDir.label
                        return SmartRoutingDecision(
                            target = input.currentTarget,
                            reason = DecisionReason.HOLD_CURRENT,
                            detail = Env.strOr(
                                R.string.keyboard_smart_detail_no_device_in_dir,
                                "No online configured device for $dirLabel",
                                dirLabel,
                            ),
                            shouldSwitch = false,
                        )
                    }
                    val target = SmartRouteTarget.remote(chosenRemote.deviceId)
                    val gazeDetail = Env.strOr(
                        R.string.keyboard_smart_detail_gaze_target,
                        "${screenDir.label} gaze → ${chosenRemote.displayTitle}",
                        screenDir.label,
                        chosenRemote.displayTitle,
                    )
                    if (input.currentTarget == target) {
                        pendingGazeTarget = null
                        return SmartRoutingDecision(
                            target = target,
                            reason = DecisionReason.GAZE_REMOTE,
                            detail = gazeDetail,
                            shouldSwitch = false,
                        )
                    }
                    return evaluateGazeDwell(
                        now = now,
                        desired = target,
                        current = input.currentTarget,
                        reason = DecisionReason.GAZE_REMOTE,
                        detail = gazeDetail,
                        dwellMs = GAZE_SWITCH_DWELL_MS,
                    )
                }
            }
        }

        return SmartRoutingDecision(
            target = input.currentTarget,
            reason = DecisionReason.HOLD_CURRENT,
            detail = Env.strOr(R.string.keyboard_smart_detail_waiting, "Waiting for pointer or gaze signal"),
            shouldSwitch = false,
        )
    }

    private fun evaluateGazeDwell(
        now: Long,
        desired: SmartRouteTarget,
        current: SmartRouteTarget,
        reason: DecisionReason,
        detail: String,
        dwellMs: Long = GAZE_SWITCH_DWELL_MS,
    ): SmartRoutingDecision {
        if (pendingGazeTarget != desired) {
            pendingGazeTarget = desired
            pendingGazeSinceMs = now
            return SmartRoutingDecision(
                target = current,
                reason = DecisionReason.HOLD_CURRENT,
                detail = Env.strOr(
                    R.string.keyboard_smart_detail_gaze_dwell_confirm,
                    "Detected $detail (confirming…)",
                    detail,
                ),
                shouldSwitch = false,
            )
        }
        val elapsed = now - pendingGazeSinceMs
        if (elapsed < dwellMs) {
            return SmartRoutingDecision(
                target = current,
                reason = DecisionReason.HOLD_CURRENT,
                detail = Env.strOr(
                    R.string.keyboard_smart_detail_gaze_dwell_ms,
                    "Detected $detail (${elapsed}ms)",
                    detail,
                    elapsed,
                ),
                shouldSwitch = false,
            )
        }
        pendingGazeTarget = null
        return SmartRoutingDecision(
            target = desired,
            reason = reason,
            detail = detail,
            shouldSwitch = current != desired,
        )
    }

    private fun pickGazeRemote(
        dir: ScreenDirection,
        currentTarget: SmartRouteTarget,
        activeRemotes: List<SmartCandidateDevice>,
        byId: Map<String, SmartCandidateDevice>,
        topoById: Map<String, SmartDeviceTopology>,
    ): SmartCandidateDevice? {
        val exactGroup = activeRemotes.filter { it.topology.direction == dir }
        var effectiveDir = dir
        val group = when {
            exactGroup.isNotEmpty() -> exactGroup
            else -> {
                val otherGroup = activeRemotes.filter { it.topology.direction == ScreenDirection.OTHER }
                if (otherGroup.isNotEmpty()) {
                    otherGroup
                } else if (dir == ScreenDirection.LEFT || dir == ScreenDirection.RIGHT) {
                    effectiveDir = ScreenDirection.UP
                    activeRemotes.filter { it.topology.direction == ScreenDirection.UP }
                } else {
                    emptyList()
                }
            }
        }
        if (group.isEmpty()) return null
        if (currentTarget.kind == SmartTargetKind.REMOTE) {
            group.firstOrNull { it.deviceId == currentTarget.deviceId }?.let { return it }
            val hostIds = SmartTopologyCodec.resolveHostChain(currentTarget.deviceId, topoById)
            if (hostIds.any { hid -> group.any { it.deviceId == hid } }) {
                byId[currentTarget.deviceId]?.let { return it }
            }
        }
        val rememberedId = lastRemoteByDirection[effectiveDir] ?: lastRemoteByDirection[dir]
        if (rememberedId != null) {
            group.firstOrNull { it.deviceId == rememberedId }?.let { return it }
            val rememberedHosts = SmartTopologyCodec.resolveHostChain(rememberedId, topoById)
            if (rememberedHosts.any { hid -> group.any { it.deviceId == hid } }) {
                byId[rememberedId]?.let { return it }
            }
        }
        return group.firstOrNull { it.topology.sanitizedHostId.isEmpty() } ?: group.first()
    }

    private fun selectRemoteBid(
        now: Long,
        currentTarget: SmartRouteTarget,
        activeRemotes: List<SmartCandidateDevice>,
        byId: Map<String, SmartCandidateDevice>,
        topoById: Map<String, SmartDeviceTopology>,
        nestedReturnOnTrackpadOnly: Boolean,
    ): RemoteBid? {
        val suppressedParents = HashMap<String, SmartCandidateDevice>()
        val parentTrackpadOverrides = HashSet<String>()
        val activeParentOnlyKeys = HashSet<String>()

        // Resolve Host -> Nested Remote relationships first
        for (child in activeRemotes) {
            val hostChain = SmartTopologyCodec.resolveHostChain(child.deviceId, topoById)
            val parentId = hostChain.firstOrNull() ?: continue
            val parent = byId[parentId] ?: continue

            val childAge = child.activity.cursorOrClickAgeMs(now)
            val parentCursorAge = parent.activity.cursorOrClickAgeMs(now)
            val parentTrackpadAge = parent.activity.trackpadEffectiveAgeMs(now)
            val parentScrollAge = parent.activity.effectiveAgeMs(parent.activity.scrollAgeMs, now)
            val parentAnyAge = min(parentCursorAge, min(parentTrackpadAge, parentScrollAge))

            if (childAge <= CO_MOVE_WINDOW_MS && parentAnyAge <= CO_MOVE_WINDOW_MS) {
                val gestureTakeover = parent.activity.trackpadGesture &&
                    parentTrackpadAge <= 600L &&
                    parentTrackpadAge <= childAge + 50L
                val scrollTakeover = !nestedReturnOnTrackpadOnly &&
                    parentTrackpadAge <= 350L &&
                    parentTrackpadAge + TRACKPAD_OVERRIDE_LEAD_MS < childAge
                if (gestureTakeover || scrollTakeover) {
                    parentTrackpadOverrides.add(parent.deviceId)
                } else {
                    suppressedParents[parent.deviceId] = child
                }
            }
        }

        val candidates = ArrayList<RemoteBid>()
        for (dev in activeRemotes) {
            if (dev.deviceId in suppressedParents) continue

            val act = dev.activity
            val cursorClickAge = act.cursorOrClickAgeMs(now)
            val trackpadAge = act.trackpadEffectiveAgeMs(now)
            val scrollAge = act.effectiveAgeMs(act.scrollAgeMs, now)
            val bestAge = min(cursorClickAge, min(trackpadAge, scrollAge))
            if (bestAge > POINTER_ACTIVE_WINDOW_MS) continue

            // Check if this device is a parent hosting a child and we are currently on its nested child
            val childrenOfThis = activeRemotes.filter {
                SmartTopologyCodec.resolveHostChain(it.deviceId, topoById).firstOrNull() == dev.deviceId
            }
            val currentIsNestedChild = currentTarget.kind == SmartTargetKind.REMOTE &&
                childrenOfThis.any { it.deviceId == currentTarget.deviceId }
            val minChildAge = if (childrenOfThis.isNotEmpty()) {
                childrenOfThis.minOf { it.activity.cursorOrClickAgeMs(now) }
            } else {
                RemoteActivitySample.NO_ACTIVITY_MS
            }
            val freshGesture = act.trackpadGesture &&
                trackpadAge <= 600L &&
                trackpadAge <= minChildAge + 50L
            val hasFreshTrackpad = if (nestedReturnOnTrackpadOnly && currentIsNestedChild) {
                freshGesture
            } else {
                trackpadAge <= CO_MOVE_WINDOW_MS && (
                    dev.deviceId in parentTrackpadOverrides ||
                        freshGesture ||
                        (trackpadAge + TRACKPAD_OVERRIDE_LEAD_MS < minChildAge)
                    )
            }

            if (currentIsNestedChild) {
                if (nestedReturnOnTrackpadOnly) {
                    if (!freshGesture) {
                        continue
                    }
                } else if (!hasFreshTrackpad) {
                    val genuineHostCursorOnly = cursorClickAge <= 500L && cursorClickAge + 450L < minChildAge
                    if (!genuineHostCursorOnly) {
                        continue
                    }
                    // Brief anti-flicker grace before flipping from nested child back to parent on plain cursor move
                    val since = parentOnlySinceMs.getOrPut(dev.deviceId) { now }
                    activeParentOnlyKeys.add(dev.deviceId)
                    if (now - since < PARENT_ONLY_GRACE_MS) {
                        continue
                    }
                }
            }

            val isTrackpad = hasFreshTrackpad ||
                (trackpadAge <= CO_MOVE_WINDOW_MS && !currentIsNestedChild && trackpadAge <= cursorClickAge + 100L)

            // Did this device supersede a nested parent?
            val isChildWithActiveParent = suppressedParents.values.any { it.deviceId == dev.deviceId }
            val reason = when {
                isChildWithActiveParent -> DecisionReason.REMOTE_NESTED_CO_MOVE
                isTrackpad -> DecisionReason.REMOTE_TRACKPAD
                else -> DecisionReason.REMOTE_POINTER
            }
            val detail = when (reason) {
                DecisionReason.REMOTE_NESTED_CO_MOVE -> Env.strOr(
                    R.string.keyboard_smart_detail_nested_co_move,
                    "Host & ${dev.displayTitle} cursors co-moving → routing to remote",
                    dev.displayTitle,
                )
                DecisionReason.REMOTE_TRACKPAD -> Env.strOr(
                    R.string.keyboard_smart_detail_remote_trackpad,
                    "${dev.displayTitle} trackpad active",
                    dev.displayTitle,
                )
                else -> Env.strOr(
                    R.string.keyboard_smart_detail_remote_pointer,
                    "${dev.displayTitle} cursor/click active",
                    dev.displayTitle,
                )
            }
            val rankAge = if (isTrackpad) max(0L, bestAge - TRACKPAD_FRESHNESS_BONUS_MS) else bestAge
            candidates.add(RemoteBid(device = dev, reason = reason, effectiveAgeMs = rankAge, detail = detail))
        }

        // Prune stale anti-flicker entries
        parentOnlySinceMs.keys.retainAll(activeParentOnlyKeys)

        if (candidates.isEmpty()) return null
        return candidates.minWithOrNull(
            compareBy<RemoteBid> { it.effectiveAgeMs }
                .thenByDescending { it.device.deviceId == currentTarget.deviceId },
        )
    }
}
