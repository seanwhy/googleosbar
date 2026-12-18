package com.meridian11.books.bentobar.game

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executor

/**
 * What "To the sleigh" keeps: which levels are finished, and nothing else, as `{"done":[…]}` (levels counted from 0) in
 * `game.json` in the no-backup directory. A finished level is kept at once in memory and written whole; a file that
 * can't be read, or says something else, counts as no level finished.
 */
class GameProgressTest {
    private lateinit var dir: File
    private val file get() = File(dir, "game.json")

    @Before fun dir() {
        dir = Files.createTempDirectory("game").toFile()
        GameProgress.writer = Executor { it.run() }
    }
    @After fun clean() { dir.deleteRecursively() }

    @Test fun writesAndReadsDone() {
        GameProgress.init(dir)
        assertEquals(emptySet<Int>(), GameProgress.done.value)
        assertFalse("nothing is written before a level is finished", file.exists())
        GameProgress.finished(2)
        GameProgress.finished(0)
        GameProgress.finished(2)
        assertEquals(setOf(0, 2), GameProgress.done.value)
        assertEquals("""{"done":[0,2]}""", file.readText())
        // A level there is none of is not kept.
        GameProgress.finished(Levels.all.size)
        GameProgress.finished(-1)
        assertEquals(setOf(0, 2), GameProgress.done.value)
        // Read again, as the next time the process starts.
        GameProgress.init(dir)
        assertEquals(setOf(0, 2), GameProgress.done.value)
        assertFalse("written whole and renamed: no part is left", File(dir, "game.json.part").exists())
    }

    @Test fun unknownFileReadsEmpty() {
        for (text in listOf("", "not json", "[0,1]", """{"other":[0,1]}""", """{"done":"0,1"}""", """{"done":[99,-1,"a",1.5,true]}""", """{"done":{"0":true}}""")) {
            file.writeText(text)
            GameProgress.init(dir)
            assertEquals(text, emptySet<Int>(), GameProgress.done.value)
        }
        file.delete()
        GameProgress.init(dir)
        assertEquals(emptySet<Int>(), GameProgress.done.value)
        // Each level on its own: what can be read is kept, the rest is dropped.
        file.writeText("""{"done":[1,"x",7,8,3],"future":1}""")
        GameProgress.init(dir)
        assertEquals(setOf(1, 3, 7), GameProgress.done.value)
        // The pure part says the same.
        assertEquals(setOf(1, 3, 7), GameProgress.read("""{"done":[1,"x",7,8,3]}"""))
        assertEquals("""{"done":[0,4,7]}""", GameProgress.text(setOf(7, 0, 4)))
        assertTrue(GameProgress.read(null).isEmpty())
    }
}
