package com.meridian11.books.bentobar.game

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.util.concurrent.Executor

/**
 * Which levels of "To the sleigh" are finished: the one thing the game keeps (docs/design/2.5/game.md, "The window").
 * On this device only, as `{"done":[0,1,2]}` (the levels counted from 0) in `game.json` in Android's no-backup
 * directory, beside `holiday.json`: in no backup, no device transfer and no layout. Nothing of a round is kept, and
 * nothing is sent or logged.
 *
 * Kept like `HolidayChoices`: read once, changed in memory at once, and the whole file written on a background thread
 * ([writer]), beside itself and renamed, so it is never half written. [read] and [text] are the file's form, pure.
 */
object GameProgress {
    private const val FILE = "game.json"
    private const val DONE = "done"
    private val json = Json { ignoreUnknownKeys = true }

    private val current = MutableStateFlow<Set<Int>>(emptySet())
    /** The levels finished, counted from 0. */
    val done: StateFlow<Set<Int>> get() = current

    /** Where the file is written: the app's background thread (the window sets it); a test runs it at once. */
    @Volatile var writer: Executor = Executor { it.run() }

    private var file: File? = null
    /** A write is on its way: the next change needs none of its own, since that write takes what is current when it runs. */
    private var writing = false

    /** The levels a file's [text] says are finished: anything it can't read, or a level there is none of, is not one. */
    fun read(text: String?): Set<Int> {
        val o = try {
            text?.let { json.parseToJsonElement(it) } as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return emptySet()
        val list = o[DONE] as? JsonArray ?: return emptySet()
        return list.mapNotNull { v -> (v as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it in Levels.all.indices } }.toSet()
    }

    /** What the file says for [done]: `{"done":[0,2]}`, in order. */
    fun text(done: Set<Int>): String = buildJsonObject { put(DONE, JsonArray(done.sorted().map { JsonPrimitive(it) })) }.toString()

    /** Reads `game.json` in [noBackupDir] (`Context.getNoBackupFilesDir()`) again, whatever is in memory. */
    @Synchronized
    fun init(noBackupDir: File) {
        val f = File(noBackupDir, FILE)
        file = f
        writing = false
        current.value = read(try { f.takeIf { it.isFile }?.readText(Charsets.UTF_8) } catch (e: Exception) { null })
    }

    /** Reads the file once in the process: a window opened again keeps what is in memory, and a write on its way. */
    @Synchronized
    fun open(noBackupDir: File) {
        if (file == null) init(noBackupDir)
    }

    /** Level [index] (from 0) was won: it gets its tick, kept at once in memory and then in the file. */
    fun finished(index: Int) {
        if (index !in Levels.all.indices) return
        synchronized(this) {
            val before = current.value
            if (index in before) return
            current.value = before + index
            if (!writing) {
                writing = true
                writer.execute { synchronized(this) { writing = false; save() } }
            }
        }
    }

    /** The whole file, written beside itself and renamed; if that fails, the file is left as it was for the next win. */
    private fun save() {
        val target = file ?: return
        val part = File(target.parentFile, target.name + ".part")
        val saved = try {
            target.parentFile?.mkdirs()
            part.writeText(text(current.value), Charsets.UTF_8)
            part.renameTo(target)
        } catch (e: Exception) {
            false
        }
        if (!saved) runCatching { part.delete() }
    }
}
