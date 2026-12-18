package com.meridian11.books.bentobar.items

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Physical screen direction relative to Googlebook's camera. */
enum class ScreenDirection(val key: String, val label: String) {
    UP("up", "抬头"),
    LEFT("left", "看左"),
    RIGHT("right", "看右"),
    OTHER("other", "非专注"),
    NONE("none", "仅指针");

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

enum class LocalPointerKind(val label: String) {
    CLICK("点击"),
    SCROLL("触控滚动"),
    HOVER("指针移动"),
    FOCUS("窗口切换"),
}

data class LocalActivitySnapshot(
    val lastPointerMs: Long = 0L,
    val lastStrongPointerMs: Long = 0L,
    val lastClickOrScrollMs: Long = 0L,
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
            if (clean.isEmpty()) return "未连遥测 :$port"
            val lower = clean.lowercase(Locale.ROOT)
            if (lower == "connecting" || lower.contains("waking")) return "连接遥测中 :$port"
            val reason = when {
                lower.contains("timed out") || lower.contains("timeout") -> "超时"
                lower.contains("refused") -> "拒绝连接"
                lower.startsWith("http 404") || lower.startsWith("http 405") || lower.startsWith("http 501") -> "无遥测接口"
                lower.startsWith("http ") -> clean.take(12)
                lower.contains("unsupported") -> "不支持"
                lower.contains("ok=false") -> "未就绪"
                lower.contains("unreachable") || lower.contains("no route") -> "网络不可达"
                lower.contains("reset") || lower.contains("broken pipe") -> "连接重置"
                else -> clean.take(12)
            }
            return "未连 :$port ($reason)"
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

enum class DecisionReason(val label: String) {
    DISABLED("未开启"),
    MANUAL_OVERRIDE("手动接管锁定"),
    LOCAL_POINTER("本机触控/点击优先"),
    REMOTE_NESTED_CO_MOVE("宿主机与嵌套远端同动"),
    REMOTE_TRACKPAD("宿主机触控板操作"),
    REMOTE_POINTER("远端光标活跃"),
    TYPING_HOLD("打字防误切保持"),
    GAZE_REMOTE("视线转向自动切换"),
    GAZE_LOCAL("视线回本机"),
    GAZE_DOWN_HOLD("低头看键盘保持"),
    AWAY_RELEASE("离开超时自动释放"),
    HOLD_CURRENT("保持当前状态"),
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
                detail = "智能联动未开启",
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

        // Determine local pointer activity age
        val localEventMs = if (typingActive && input.currentTarget.kind == SmartTargetKind.REMOTE) {
            input.local.lastClickOrScrollMs
        } else {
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
                return SmartRoutingDecision(
                    target = input.currentTarget,
                    reason = DecisionReason.MANUAL_OVERRIDE,
                    detail = "手动锁定中 (${((remaining + 999L) / 1000L)}s)",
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
                val kindLabel = input.local.lastKind?.label ?: "本机指针"
                return SmartRoutingDecision(
                    target = target,
                    reason = DecisionReason.LOCAL_POINTER,
                    detail = "$kindLabel 活跃，操作本机",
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
                detail = "打字连续输入中，暂不因视线抖动切换",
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
                detail = "指针刚活跃，稳定保持当前目标",
                shouldSwitch = false,
            )
        }

        if (!input.useCamera) {
            return SmartRoutingDecision(
                target = input.currentTarget,
                reason = DecisionReason.HOLD_CURRENT,
                detail = "仅光标模式 · 等待鼠标/触控板信号",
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
                        detail = "低头看键盘，保持当前映射",
                        shouldSwitch = false,
                    )
                }

                AttentionDirection.AWAY -> {
                    pendingGazeTarget = null
                    if (awaySinceMs == 0L) awaySinceMs = now
                    val awayElapsed = now - awaySinceMs
                    if (awayElapsed >= AWAY_RELEASE_MS && input.currentTarget.kind == SmartTargetKind.REMOTE) {
                        return SmartRoutingDecision(
                            target = SmartRouteTarget.LOCAL,
                            reason = DecisionReason.AWAY_RELEASE,
                            detail = "离开视野超 ${(AWAY_RELEASE_MS / 1000L)}s，自动回本机",
                            shouldSwitch = true,
                        )
                    }
                    return SmartRoutingDecision(
                        target = input.currentTarget,
                        reason = DecisionReason.HOLD_CURRENT,
                        detail = if (input.currentTarget.kind == SmartTargetKind.REMOTE) {
                            "短暂离开 (${(awayElapsed / 1000L)}s/${(AWAY_RELEASE_MS / 1000L)}s)"
                        } else {
                            "当前处于离开状态"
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
                            detail = "注视本机屏幕",
                            shouldSwitch = false,
                        )
                    }
                    return evaluateGazeDwell(
                        now = now,
                        desired = SmartRouteTarget.LOCAL,
                        current = input.currentTarget,
                        reason = DecisionReason.GAZE_LOCAL,
                        detail = "视线回到本机屏幕",
                    )
                }

                AttentionDirection.UP, AttentionDirection.LEFT, AttentionDirection.RIGHT -> {
                    awaySinceMs = 0L
                    val screenDir = ScreenDirection.fromAttention(input.attentionDirection)!!
                    val chosenRemote = pickGazeRemote(screenDir, input.currentTarget, activeRemotes, byId, topoById)
                    if (chosenRemote == null) {
                        pendingGazeTarget = null
                        return SmartRoutingDecision(
                            target = input.currentTarget,
                            reason = DecisionReason.HOLD_CURRENT,
                            detail = "${screenDir.label}方向暂无在线配置设备",
                            shouldSwitch = false,
                        )
                    }
                    val target = SmartRouteTarget.remote(chosenRemote.deviceId)
                    if (input.currentTarget == target) {
                        pendingGazeTarget = null
                        return SmartRoutingDecision(
                            target = target,
                            reason = DecisionReason.GAZE_REMOTE,
                            detail = "${screenDir.label}注视 → ${chosenRemote.displayTitle}",
                            shouldSwitch = false,
                        )
                    }
                    return evaluateGazeDwell(
                        now = now,
                        desired = target,
                        current = input.currentTarget,
                        reason = DecisionReason.GAZE_REMOTE,
                        detail = "${screenDir.label}注视 → ${chosenRemote.displayTitle}",
                        dwellMs = GAZE_SWITCH_DWELL_MS,
                    )
                }
            }
        }

        return SmartRoutingDecision(
            target = input.currentTarget,
            reason = DecisionReason.HOLD_CURRENT,
            detail = "等待指针或视线信号",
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
                detail = "识别到$detail（防抖确认中）",
                shouldSwitch = false,
            )
        }
        val elapsed = now - pendingGazeSinceMs
        if (elapsed < dwellMs) {
            return SmartRoutingDecision(
                target = current,
                reason = DecisionReason.HOLD_CURRENT,
                detail = "识别到$detail（${elapsed}ms）",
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
                DecisionReason.REMOTE_NESTED_CO_MOVE -> "宿主机与 ${dev.displayTitle} 光标同动 → 判给远端"
                DecisionReason.REMOTE_TRACKPAD -> "${dev.displayTitle} 触控板活跃"
                else -> "${dev.displayTitle} 光标/点击活跃"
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
