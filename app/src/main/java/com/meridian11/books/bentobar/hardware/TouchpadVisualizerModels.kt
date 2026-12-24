package com.meridian11.books.bentobar.hardware

import androidx.compose.runtime.Immutable
import com.meridian11.books.bentobar.data.TouchpadVisualizerChoices
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs
import kotlin.math.hypot

@Immutable
data class TouchpadGeometry(
    val minX: Int = 0,
    val maxX: Int = 1615,
    val minY: Int = 0,
    val maxY: Int = 1012,
    val resX: Float = 12f,
    val resY: Float = 12f,
    val maxSlots: Int = 5,
    val palmEdgeMm: Float = 3f,
    val remotePalmEdgeMm: Float = 0f,
    val remoteActive: Boolean = false,
    val passthrough: Boolean = false,
    val enabled: Boolean = true,
    val navSuppressed: Boolean = false,
    val name: String = "",
) {
    private val spanX: Float get() = (maxX - minX).coerceAtLeast(1).toFloat()
    private val spanY: Float get() = (maxY - minY).coerceAtLeast(1).toFloat()

    fun aspectRatio(): Float {
        val mmW = if (resX > 0f) spanX / resX else spanX
        val mmH = if (resY > 0f) spanY / resY else spanY
        return (mmW / mmH.coerceAtLeast(1f)).coerceIn(1.1f, 2.4f)
    }

    fun normalizeX(rawX: Int): Float = ((rawX - minX).toFloat() / spanX).coerceIn(0f, 1f)

    fun normalizeY(rawY: Int): Float = ((rawY - minY).toFloat() / spanY).coerceIn(0f, 1f)

    fun palmEdgeFracX(): Float {
        val effMm = if (remoteActive && remotePalmEdgeMm > palmEdgeMm) remotePalmEdgeMm else palmEdgeMm
        val px = effMm * resX.coerceAtLeast(1f)
        return (px / spanX).coerceIn(0f, 0.4f)
    }

    fun remoteEdgeFracX(): Float {
        if (!remoteActive || remotePalmEdgeMm <= 0f) return 0f
        return ((remotePalmEdgeMm * resX.coerceAtLeast(1f)) / spanX).coerceIn(0f, 0.4f)
    }

    fun remoteEdgeFracY(): Float {
        if (!remoteActive || remotePalmEdgeMm <= 0f) return 0f
        return ((remotePalmEdgeMm * resY.coerceAtLeast(1f)) / spanY).coerceIn(0f, 0.4f)
    }
}

@Immutable
data class TouchContact(
    val slot: Int,
    val trackingId: Int,
    val x: Int,
    val y: Int,
    val nx: Float,
    val ny: Float,
    val major: Int,
    val minor: Int,
    val pressure: Int,
    val isPalm: Boolean,
)

@Immutable
data class TrailPoint(
    val nx: Float,
    val ny: Float,
    val tMs: Long,
)

@Immutable
data class FingerTrail(
    val slot: Int,
    val trackingId: Int,
    val isPalm: Boolean,
    val active: Boolean,
    val liftedAtMs: Long,
    val points: List<TrailPoint>,
)

sealed class TouchTraceEvent {
    data class Hello(val geometry: TouchpadGeometry) : TouchTraceEvent()

    data class Frame(
        val tsMs: Long,
        val engineState: String,
        val buttonPressed: Boolean,
        val moveMm: Float,
        val pinchMm: Float,
        val contacts: List<TouchContact>,
    ) : TouchTraceEvent()

    data class Action(
        val tsMs: Long,
        val kind: String,
        val action: String,
    ) : TouchTraceEvent()

    data class Suppress(
        val tsMs: Long,
        val reason: String,
    ) : TouchTraceEvent()
}

@Immutable
data class VisualizerSnapshot(
    val geometry: TouchpadGeometry = TouchpadGeometry(),
    val contacts: List<TouchContact> = emptyList(),
    val trails: List<FingerTrail> = emptyList(),
    val engineState: String = "IDLE",
    val buttonPressed: Boolean = false,
    val moveMm: Float = 0f,
    val pinchMm: Float = 0f,
    val actionKind: String = "",
    val actionName: String = "",
    val actionAlpha: Float = 0f,
    val suppressReason: String = "",
    val suppressAlpha: Float = 0f,
    val windowVisible: Boolean = false,
    val cardAlpha: Float = 0f,
    val idleStandby: Boolean = false,
    val needsTick: Boolean = false,
    val frameNowMs: Long = 0L,
)

object TouchpadTraceParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseLine(raw: String, geometry: TouchpadGeometry): TouchTraceEvent? {
        val line = raw.trim()
        if (!line.startsWith('{')) return null
        val obj = runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return null
        val type = obj["t"]?.jsonPrimitive?.content ?: return null

        return when (type) {
            "hello" -> {
                val minX = obj["min_x"]?.jsonPrimitive?.intOrNull ?: geometry.minX
                val maxX = obj["max_x"]?.jsonPrimitive?.intOrNull ?: geometry.maxX
                val minY = obj["min_y"]?.jsonPrimitive?.intOrNull ?: geometry.minY
                val maxY = obj["max_y"]?.jsonPrimitive?.intOrNull ?: geometry.maxY
                val resX = obj["res_x"]?.jsonPrimitive?.floatOrNull ?: geometry.resX
                val resY = obj["res_y"]?.jsonPrimitive?.floatOrNull ?: geometry.resY
                val maxSlots = obj["max_slots"]?.jsonPrimitive?.intOrNull ?: geometry.maxSlots
                val palmEdgeMm = obj["palm_edge_mm"]?.jsonPrimitive?.floatOrNull ?: geometry.palmEdgeMm
                val remoteEdgeMm = obj["remote_palm_edge_mm"]?.jsonPrimitive?.floatOrNull ?: geometry.remotePalmEdgeMm
                val remoteActive = (obj["remote_active"]?.jsonPrimitive?.intOrNull ?: 0) != 0
                val passthrough = (obj["passthrough"]?.jsonPrimitive?.intOrNull ?: 0) != 0
                val enabled = (obj["enabled"]?.jsonPrimitive?.intOrNull ?: 1) != 0
                val navSuppressed = (obj["nav_suppressed"]?.jsonPrimitive?.intOrNull ?: 0) != 0
                val name = obj["name"]?.jsonPrimitive?.content.orEmpty()
                val safeMaxX = if (maxX > minX) maxX else 1615
                val safeMaxY = if (maxY > minY) maxY else 1012
                TouchTraceEvent.Hello(
                    TouchpadGeometry(
                        minX = if (maxX > minX) minX else 0,
                        maxX = safeMaxX,
                        minY = if (maxY > minY) minY else 0,
                        maxY = safeMaxY,
                        resX = if (resX > 0f) resX else 12f,
                        resY = if (resY > 0f) resY else 12f,
                        maxSlots = maxSlots.coerceIn(1, 10),
                        palmEdgeMm = palmEdgeMm.coerceAtLeast(0f),
                        remotePalmEdgeMm = remoteEdgeMm.coerceAtLeast(0f),
                        remoteActive = remoteActive,
                        passthrough = passthrough,
                        enabled = enabled,
                        navSuppressed = navSuppressed,
                        name = name,
                    ),
                )
            }
            "f" -> {
                val ts = obj["ms"]?.jsonPrimitive?.longOrNull ?: 0L
                val st = obj["st"]?.jsonPrimitive?.content.orEmpty().ifEmpty { "IDLE" }
                val btn = (obj["b"]?.jsonPrimitive?.intOrNull ?: 0) != 0
                val mv = (obj["mv"]?.jsonPrimitive?.floatOrNull ?: 0f).coerceAtLeast(0f)
                val dr = (obj["dr"]?.jsonPrimitive?.floatOrNull ?: 0f).coerceAtLeast(0f)
                val arr = obj["f"] as? JsonArray ?: JsonArray(emptyList())
                val contacts = ArrayList<TouchContact>(arr.size)
                for (elem in arr) {
                    val tuple = elem as? JsonArray ?: continue
                    if (tuple.size < 8) continue
                    val slot = tuple[0].jsonPrimitive.intOrNull ?: continue
                    val tid = tuple[1].jsonPrimitive.intOrNull ?: continue
                    val x = tuple[2].jsonPrimitive.intOrNull ?: continue
                    val y = tuple[3].jsonPrimitive.intOrNull ?: continue
                    val major = tuple[4].jsonPrimitive.intOrNull ?: 0
                    val minor = tuple[5].jsonPrimitive.intOrNull ?: 0
                    val pressure = tuple[6].jsonPrimitive.intOrNull ?: 0
                    val isPalm = (tuple[7].jsonPrimitive.intOrNull ?: 0) != 0
                    contacts.add(
                        TouchContact(
                            slot = slot.coerceIn(0, 9),
                            trackingId = tid,
                            x = x,
                            y = y,
                            nx = geometry.normalizeX(x),
                            ny = geometry.normalizeY(y),
                            major = major.coerceAtLeast(0),
                            minor = minor.coerceAtLeast(0),
                            pressure = pressure.coerceAtLeast(0),
                            isPalm = isPalm,
                        ),
                    )
                }
                TouchTraceEvent.Frame(
                    tsMs = ts,
                    engineState = st,
                    buttonPressed = btn,
                    moveMm = mv,
                    pinchMm = dr,
                    contacts = contacts,
                )
            }
            "act" -> {
                val ts = obj["ms"]?.jsonPrimitive?.longOrNull ?: 0L
                val kind = obj["k"]?.jsonPrimitive?.content.orEmpty()
                val action = obj["a"]?.jsonPrimitive?.content.orEmpty()
                if (kind.isEmpty() && action.isEmpty()) return null
                TouchTraceEvent.Action(tsMs = ts, kind = kind, action = action)
            }
            "sup" -> {
                val ts = obj["ms"]?.jsonPrimitive?.longOrNull ?: 0L
                val reason = obj["r"]?.jsonPrimitive?.content.orEmpty()
                if (reason.isEmpty()) return null
                TouchTraceEvent.Suppress(tsMs = ts, reason = reason)
            }
            else -> null
        }
    }
}

/**
 * Pure JVM state machine that maintains active contacts, 450ms smart comet tails,
 * 800ms post-lift retention, 220ms fade-out, gesture badges, and suppression flashes.
 */
class TouchpadVisualizerEngine {
    companion object {
        const val TRAIL_WINDOW_MS = 450L
        const val MAX_POINTS_PER_TRAIL = 64
        const val LINGER_MS = 800L
        const val FADE_OUT_MS = 220L
        const val ACTION_BADGE_MS = 1_400L
        const val SUPPRESS_FLASH_MS = 1_200L
        private const val MIN_POINT_DIST = 0.002f
        private const val MAX_SKIP_MS = 30L

        private val MULTI_STATES = setOf(
            "MULTI_ARMING",
            "3F_DRAG_ARMED",
            "3F_DRAGGING",
            "DRAG_LOCK_GRACE",
            "GESTURE_TRACKING",
            "GESTURE_TRIGGERED",
            "SWITCHER_SCRUB",
            "TIPTAP_PENDING",
            "TIPTAP_ANCHOR_HOLD",
        )
    }

    private data class MutableTrail(
        val slot: Int,
        val trackingId: Int,
        var isPalm: Boolean,
        var active: Boolean,
        var liftedAtMs: Long,
        val points: ArrayDeque<TrailPoint>,
    )

    private var geometry = TouchpadGeometry()
    private var contacts: List<TouchContact> = emptyList()
    private val trails = LinkedHashMap<Int, MutableTrail>()
    private var engineState: String = "IDLE"
    private var buttonPressed: Boolean = false
    private var moveMm: Float = 0f
    private var pinchMm: Float = 0f

    private var lastActivityMs: Long = -100_000L
    private var multiSessionActive: Boolean = false

    private var actionKind: String = ""
    private var actionName: String = ""
    private var actionAtMs: Long = -100_000L

    private var suppressReason: String = ""
    private var suppressAtMs: Long = -100_000L

    fun currentGeometry(): TouchpadGeometry = geometry

    fun onEvent(event: TouchTraceEvent, nowMs: Long) {
        when (event) {
            is TouchTraceEvent.Hello -> {
                geometry = event.geometry
            }
            is TouchTraceEvent.Frame -> applyFrame(event, nowMs)
            is TouchTraceEvent.Action -> {
                actionKind = event.kind
                actionName = event.action
                actionAtMs = nowMs
                lastActivityMs = nowMs
                multiSessionActive = true
            }
            is TouchTraceEvent.Suppress -> {
                suppressReason = event.reason
                suppressAtMs = nowMs
                lastActivityMs = nowMs
            }
        }
    }

    private fun applyFrame(frame: TouchTraceEvent.Frame, nowMs: Long) {
        val hadActiveInput = contacts.isNotEmpty() || buttonPressed
        contacts = frame.contacts
        engineState = frame.engineState
        buttonPressed = frame.buttonPressed
        moveMm = frame.moveMm
        pinchMm = frame.pinchMm

        val activeIds = HashSet<Int>(frame.contacts.size * 2)
        for (c in frame.contacts) {
            activeIds.add(c.trackingId)
            val existing = trails[c.trackingId]
            if (existing == null) {
                val dq = ArrayDeque<TrailPoint>(MAX_POINTS_PER_TRAIL)
                dq.addLast(TrailPoint(c.nx, c.ny, nowMs))
                trails[c.trackingId] = MutableTrail(
                    slot = c.slot,
                    trackingId = c.trackingId,
                    isPalm = c.isPalm,
                    active = true,
                    liftedAtMs = 0L,
                    points = dq,
                )
            } else {
                existing.isPalm = c.isPalm
                existing.active = true
                existing.liftedAtMs = 0L
                val last = existing.points.lastOrNull()
                if (last == null ||
                    hypot(abs(c.nx - last.nx), abs(c.ny - last.ny)) >= MIN_POINT_DIST ||
                    (nowMs - last.tMs) >= MAX_SKIP_MS
                ) {
                    existing.points.addLast(TrailPoint(c.nx, c.ny, nowMs))
                }
                pruneTrail(existing, nowMs)
            }
        }

        val iter = trails.iterator()
        while (iter.hasNext()) {
            val tr = iter.next().value
            if (tr.trackingId !in activeIds) {
                if (tr.active) {
                    tr.active = false
                    tr.liftedAtMs = nowMs
                }
                val expiredAfter = tr.liftedAtMs + LINGER_MS + FADE_OUT_MS
                if (nowMs >= expiredAfter) {
                    iter.remove()
                }
            }
        }

        val isMulti = frame.contacts.size >= 2 || frame.engineState in MULTI_STATES
        if (isMulti) {
            multiSessionActive = true
        }
        if (frame.contacts.isNotEmpty() || frame.buttonPressed || hadActiveInput) {
            lastActivityMs = nowMs
        }
    }

    private fun pruneTrail(tr: MutableTrail, nowMs: Long) {
        val cutoff = nowMs - TRAIL_WINDOW_MS
        while (tr.points.size > 1 && tr.points.first().tMs < cutoff) {
            tr.points.removeFirst()
        }
        while (tr.points.size > MAX_POINTS_PER_TRAIL) {
            tr.points.removeFirst()
        }
    }

    fun clear() {
        contacts = emptyList()
        trails.clear()
        engineState = "IDLE"
        buttonPressed = false
        moveMm = 0f
        pinchMm = 0f
        lastActivityMs = -100_000L
        multiSessionActive = false
        actionKind = ""
        actionName = ""
        actionAtMs = -100_000L
        suppressReason = ""
        suppressAtMs = -100_000L
    }

    fun snapshot(prefs: TouchpadVisualizerChoices.State, nowMs: Long): VisualizerSnapshot {
        if (!prefs.enabled) {
            return VisualizerSnapshot(geometry = geometry, frameNowMs = nowMs)
        }

        // Remove fully faded lifted trails and prune active ones cleanly.
        val iter = trails.iterator()
        while (iter.hasNext()) {
            val tr = iter.next().value
            if (tr.active) {
                pruneTrail(tr, nowMs)
            } else if (nowMs >= tr.liftedAtMs + LINGER_MS + FADE_OUT_MS) {
                iter.remove()
            }
        }

        val actAge = nowMs - actionAtMs
        val actAlpha = computeFade(actAge, ACTION_BADGE_MS - 300L, 300L)
        val supAge = nowMs - suppressAtMs
        val supAlpha = computeFade(supAge, SUPPRESS_FLASH_MS - 250L, 250L)

        val hasActiveInput = contacts.isNotEmpty() || buttonPressed
        val idleAge = nowMs - lastActivityMs
        val autoAlpha = when {
            hasActiveInput -> 1f
            idleAge < 0L -> 0f
            idleAge < LINGER_MS -> 1f
            idleAge < LINGER_MS + FADE_OUT_MS -> 1f - ((idleAge - LINGER_MS).toFloat() / FADE_OUT_MS.toFloat())
            else -> 0f
        }

        val showNow = when (prefs.showMode) {
            TouchpadVisualizerChoices.ShowMode.ALWAYS_ON -> true
            TouchpadVisualizerChoices.ShowMode.AUTO_ALL -> autoAlpha > 0f || supAlpha > 0f
            TouchpadVisualizerChoices.ShowMode.AUTO_MULTI -> {
                if (!hasActiveInput && autoAlpha <= 0f) {
                    multiSessionActive = false
                }
                (multiSessionActive && autoAlpha > 0f) || (prefs.debugOverlay && supAlpha > 0f)
            }
        }

        val cardAlpha = when (prefs.showMode) {
            TouchpadVisualizerChoices.ShowMode.ALWAYS_ON -> 1f
            TouchpadVisualizerChoices.ShowMode.AUTO_ALL -> maxOf(autoAlpha, supAlpha)
            TouchpadVisualizerChoices.ShowMode.AUTO_MULTI -> {
                val base = if (multiSessionActive) autoAlpha else 0f
                if (prefs.debugOverlay) maxOf(base, supAlpha) else base
            }
        }.coerceIn(0f, 1f)

        val idleStandby = prefs.showMode == TouchpadVisualizerChoices.ShowMode.ALWAYS_ON &&
            !hasActiveInput && autoAlpha <= 0f && supAlpha <= 0f

        val trailSnapshots = if (showNow) {
            trails.values.map { tr ->
                FingerTrail(
                    slot = tr.slot,
                    trackingId = tr.trackingId,
                    isPalm = tr.isPalm,
                    active = tr.active,
                    liftedAtMs = tr.liftedAtMs,
                    points = tr.points.toList(),
                )
            }
        } else {
            emptyList()
        }

        val needsTick = when (prefs.showMode) {
            TouchpadVisualizerChoices.ShowMode.ALWAYS_ON -> {
                hasActiveInput || trailSnapshots.isNotEmpty() || autoAlpha > 0f || actAlpha > 0f || supAlpha > 0f
            }
            TouchpadVisualizerChoices.ShowMode.AUTO_ALL,
            TouchpadVisualizerChoices.ShowMode.AUTO_MULTI -> {
                showNow && (hasActiveInput || autoAlpha > 0f || trailSnapshots.isNotEmpty() || actAlpha > 0f || supAlpha > 0f)
            }
        }

        return VisualizerSnapshot(
            geometry = geometry,
            contacts = contacts,
            trails = trailSnapshots,
            engineState = engineState,
            buttonPressed = buttonPressed,
            moveMm = moveMm,
            pinchMm = pinchMm,
            actionKind = if (actAlpha > 0f) actionKind else "",
            actionName = if (actAlpha > 0f) actionName else "",
            actionAlpha = actAlpha,
            suppressReason = if (supAlpha > 0f) suppressReason else "",
            suppressAlpha = supAlpha,
            windowVisible = showNow,
            cardAlpha = cardAlpha,
            idleStandby = idleStandby,
            needsTick = needsTick,
            frameNowMs = nowMs,
        )
    }

    private fun computeFade(ageMs: Long, holdMs: Long, fadeMs: Long): Float = when {
        ageMs < 0L -> 0f
        ageMs < holdMs -> 1f
        ageMs < holdMs + fadeMs -> (1f - (ageMs - holdMs).toFloat() / fadeMs.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
}
