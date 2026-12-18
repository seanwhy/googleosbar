package com.meridian11.books.bentobar.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.Executor

/**
 * Holiday cheer's choices: which effects are on and how they look. One state for the device, not an item's options: the
 * effects are the screen's, and a layout copied to another device, pasted or restored from a backup must turn nothing
 * on there. So it is kept like [MeetingChoices]: one small file in Android's no-backup directory, beside the layout and
 * no part of it, read once, changed in memory at once and written on a background thread. What runs (when the snow
 * stops, where Thomas is) is not kept at all: that is `HolidayRun`'s, in memory.
 *
 * Every effect starts off but the confetti, which waits for a midnight that comes once a year; Thomas's tricks start on,
 * and act only while he visits. A file an older version wrote reads with the newer choices at their defaults.
 */
object HolidayChoices {
    /** How much snow falls down the sides. [id] is what the file stores. */
    enum class Amount(val id: String) { LIGHT("light"), STEADY("steady"), HEAVY("heavy") }

    /** How long snow down the sides falls once switched on; [ms] null: until it is switched off. */
    enum class SnowFor(val id: String) {
        QUARTER("15m"), HOUR("1h"), ALWAYS("always");

        val ms: Long? get() = when (this) { QUARTER -> 15 * 60_000L; HOUR -> 60 * 60_000L; ALWAYS -> null }
    }

    /** How long Thomas visits once switched on; [ms] null: until he is sent home. */
    enum class ElfFor(val id: String) {
        TEN("10m"), ALWAYS("always");

        val ms: Long? get() = when (this) { TEN -> 10 * 60_000L; ALWAYS -> null }
    }

    /** The string lights' colors: red, green, gold and blue; warm white; the icon's greens. */
    enum class Lights(val id: String) { CLASSIC("classic"), WARM("warm"), MINT("mint") }

    @Immutable
    data class State(
        /** Flakes drifting through the item's own strip, behind its items. */
        val barSnow: Boolean = false,
        /** Snow falling at the screen's left and right edges. */
        val sides: Boolean = false,
        val amount: Amount = Amount.STEADY,
        /** The snow down the sides settles in a drift on the taskbar's top edge. */
        val settle: Boolean = true,
        val snowFor: SnowFor = SnowFor.QUARTER,
        /** Thomas the elf visits. */
        val elf: Boolean = false,
        val elfFor: ElfFor = ElfFor.TEN,
        /** Now and then a reindeer drops by and chases Thomas up a side. Acts only while he visits. */
        val deer: Boolean = true,
        /** Now and then Thomas shovels a stretch of the drift away. */
        val shovel: Boolean = true,
        /** Now and then Thomas builds a snowman on the taskbar. */
        val snowman: Boolean = true,
        /** A strand of lights under the status bar. */
        val lights: Boolean = false,
        val lightColors: Lights = Lights.CLASSIC,
        /** Confetti from the item at midnight on New Year's Eve. */
        val confetti: Boolean = true,
        /**
         * Holiday cheer's own Allow was pressed and Android has not been found giving "Display over other apps" since: when
         * it is, the main effects come on if none is (`HolidayRules.afterAllow`).
         */
        val asked: Boolean = false,
    )

    private const val FILE = "holiday.json"
    private val json = Json { ignoreUnknownKeys = true }
    private var file: File? = null
    private val current = MutableStateFlow(State())
    val state: StateFlow<State> get() = current

    /** Told after a change, on the caller's thread, with what was chosen before and what is now (`HolidayRun` follows it). */
    @Volatile var onChange: (before: State, after: State) -> Unit = { _, _ -> }

    /**
     * Where the file is written: the app's background thread ([com.meridian11.books.bentobar.items.Env] sets it), so that a
     * change made on the main thread doesn't wait for the disk. The choices themselves change at once, in memory.
     */
    @Volatile var writer: Executor = Executor { it.run() }
    /** A write is on its way: the next change needs none of its own, since that write takes what is current when it runs. */
    private var writing = false

    /**
     * [noBackupDir]: `Context.getNoBackupFilesDir()`. Reads what was saved, each choice on its own: one that is missing,
     * of the wrong kind or unknown to this version is the default, and a file that can't be read at all counts as none.
     */
    @Synchronized
    fun init(noBackupDir: File) {
        file = File(noBackupDir, FILE)
        writing = false
        val saved = try {
            file?.takeIf { it.isFile }?.let { json.parseToJsonElement(it.readText(Charsets.UTF_8)) as? JsonObject }
        } catch (e: Exception) {
            null
        }
        current.value = if (saved == null) State() else read(saved)
    }

    private fun read(o: JsonObject): State {
        val d = State()
        fun bool(key: String, default: Boolean) = (o[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: default
        fun id(key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return State(
            barSnow = bool("barSnow", d.barSnow),
            sides = bool("sides", d.sides),
            amount = Amount.entries.firstOrNull { it.id == id("amount") } ?: d.amount,
            settle = bool("settle", d.settle),
            snowFor = SnowFor.entries.firstOrNull { it.id == id("snowFor") } ?: d.snowFor,
            elf = bool("elf", d.elf),
            elfFor = ElfFor.entries.firstOrNull { it.id == id("elfFor") } ?: d.elfFor,
            deer = bool("deer", d.deer),
            shovel = bool("shovel", d.shovel),
            snowman = bool("snowman", d.snowman),
            lights = bool("lights", d.lights),
            lightColors = Lights.entries.firstOrNull { it.id == id("lightColors") } ?: d.lightColors,
            confetti = bool("confetti", d.confetti),
            asked = bool("asked", d.asked),
        )
    }

    /**
     * Changes the choices at once, keeps them (written on [writer], the latest choices whenever it runs), and says so
     * ([onChange]); nothing happens when nothing changed.
     */
    fun update(change: (State) -> State) {
        val before: State
        val after: State
        synchronized(this) {
            before = current.value
            after = change(before)
            if (after == before) return
            current.value = after
            if (!writing) {
                writing = true
                writer.execute { synchronized(this) { writing = false; save() } }
            }
        }
        onChange(before, after)
    }

    /**
     * The whole file, written beside itself and renamed, so it is never half written. If that fails (a full disk) the file
     * is left as it was, and the next change writes the whole file, this one's with it.
     */
    private fun save() {
        val target = file ?: return
        val part = File(target.parentFile, target.name + ".part")
        val saved = try {
            val s = current.value
            val text = buildJsonObject {
                put("barSnow", s.barSnow)
                put("sides", s.sides)
                put("amount", s.amount.id)
                put("settle", s.settle)
                put("snowFor", s.snowFor.id)
                put("elf", s.elf)
                put("elfFor", s.elfFor.id)
                put("deer", s.deer)
                put("shovel", s.shovel)
                put("snowman", s.snowman)
                put("lights", s.lights)
                put("lightColors", s.lightColors.id)
                put("confetti", s.confetti)
                put("asked", s.asked)
            }.toString()
            target.parentFile?.mkdirs()
            part.writeText(text, Charsets.UTF_8)
            part.renameTo(target)
        } catch (e: Exception) {
            false
        }
        if (!saved) runCatching { part.delete() }
    }
}
