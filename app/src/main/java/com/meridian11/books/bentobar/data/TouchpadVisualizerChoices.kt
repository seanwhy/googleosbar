package com.meridian11.books.bentobar.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.Executor

/**
 * Device-local preferences for the click-through floating touchpad visualizer overlay.
 * Kept in Android's no-backup directory beside [HolidayChoices] so pasted/restored layouts
 * never silently turn on screen overlays.
 */
object TouchpadVisualizerChoices {
    enum class ShowMode(val id: String) {
        AUTO_ALL("auto_all"),
        AUTO_MULTI("auto_multi"),
        ALWAYS_ON("always_on"),
    }

    enum class Anchor(val id: String) {
        BOTTOM_RIGHT("bottom_right"),
        BOTTOM_CENTER("bottom_center"),
        BOTTOM_LEFT("bottom_left"),
        TOP_RIGHT("top_right"),
    }

    enum class SizePreset(val id: String, val widthDp: Int) {
        SMALL("small", 196),
        MEDIUM("medium", 256),
        LARGE("large", 340),
    }

    @Immutable
    data class State(
        val enabled: Boolean = false,
        val debugOverlay: Boolean = false,
        val showMode: ShowMode = ShowMode.AUTO_ALL,
        val anchor: Anchor = Anchor.BOTTOM_RIGHT,
        val sizePreset: SizePreset = SizePreset.MEDIUM,
        val opacityPct: Int = DEFAULT_OPACITY_PCT,
    )

    const val MIN_OPACITY_PCT = 30
    const val MAX_OPACITY_PCT = 100
    const val DEFAULT_OPACITY_PCT = 78

    private const val FILE = "touchpad_visualizer.json"
    private val json = Json { ignoreUnknownKeys = true }
    private var file: File? = null
    private val current = MutableStateFlow(State())
    val state: StateFlow<State> get() = current

    @Volatile var writer: Executor = Executor { it.run() }
    private var writing = false

    @Synchronized
    fun init(noBackupDir: File) {
        file = File(noBackupDir, FILE)
        writing = false
        val saved = try {
            file?.takeIf { it.isFile }?.let { json.parseToJsonElement(it.readText(Charsets.UTF_8)) as? JsonObject }
        } catch (_: Exception) {
            null
        }
        current.value = if (saved == null) State() else read(saved)
    }

    private fun read(o: JsonObject): State {
        val d = State()
        fun bool(key: String, default: Boolean) =
            (o[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: default
        fun id(key: String) =
            (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun int(key: String, default: Int) =
            (o[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: default
        return State(
            enabled = bool("enabled", d.enabled),
            debugOverlay = bool("debugOverlay", d.debugOverlay),
            showMode = ShowMode.entries.firstOrNull { it.id == id("showMode") } ?: d.showMode,
            anchor = Anchor.entries.firstOrNull { it.id == id("anchor") } ?: d.anchor,
            sizePreset = SizePreset.entries.firstOrNull { it.id == id("sizePreset") } ?: d.sizePreset,
            opacityPct = int("opacityPct", d.opacityPct).coerceIn(MIN_OPACITY_PCT, MAX_OPACITY_PCT),
        )
    }

    fun update(change: (State) -> State) {
        synchronized(this) {
            val before = current.value
            val raw = change(before)
            val after = raw.copy(opacityPct = raw.opacityPct.coerceIn(MIN_OPACITY_PCT, MAX_OPACITY_PCT))
            if (after == before) return
            current.value = after
            if (!writing) {
                writing = true
                writer.execute { synchronized(this) { writing = false; save() } }
            }
        }
    }

    @Synchronized
    fun resetForTest() {
        file = null
        writing = false
        writer = Executor { it.run() }
        current.value = State()
    }

    private fun save() {
        val target = file ?: return
        val part = File(target.parentFile, target.name + ".part")
        val saved = try {
            val s = current.value
            val text = buildJsonObject {
                put("enabled", s.enabled)
                put("debugOverlay", s.debugOverlay)
                put("showMode", s.showMode.id)
                put("anchor", s.anchor.id)
                put("sizePreset", s.sizePreset.id)
                put("opacityPct", s.opacityPct)
            }.toString()
            target.parentFile?.mkdirs()
            part.writeText(text, Charsets.UTF_8)
            part.renameTo(target)
        } catch (_: Exception) {
            false
        }
        if (!saved) runCatching { part.delete() }
    }
}
