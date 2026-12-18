package com.meridian11.books.bentobar.game

import com.meridian11.books.bentobar.SourceScan
import com.meridian11.books.bentobar.SourceScan.place
import com.meridian11.books.bentobar.items.StringFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The game is hidden from 2.5.1 (docs/design/2.5/game.md): its code, its texts and its window stay, but nothing in the
 * app opens it or names it to anyone. Only a debug build's hook (`./bento debug holiday game`) opens it.
 */
class GameHiddenTest {
    /** The main code outside `game/` that names the game's window: none. */
    @Test fun nothingInTheAppOpensTheGame() {
        val naming = SourceScan.sources.filter { !it.place().startsWith("game/") && "GameActivity" in SourceScan.code(it) }.map { it.place() }
        assertEquals(emptyList<String>(), naming)
        // The one way in is the debug build's receiver, which a release build doesn't have.
        val hook = File("src/debug/java/com/meridian11/books/bentobar/util/DebugReceiver.kt").readText()
        assertTrue("the debug hook opens it", "GameActivity.open(" in SourceScan.code(hook))
    }

    /**
     * No text the app shows names the game: its menu line ([holidayPlay]) is kept for when it comes back and shown
     * nowhere, and its title is only the hidden window's own.
     */
    @Test fun noTextNamesTheGame() {
        val title = StringFiles.file("src/main/res/values/strings_game.xml").getValue("game_title")
        val play = StringFiles.file(HOLIDAY).getValue(holidayPlay)
        for (folder in FOLDERS) for (file in File("src/main/res/$folder").listFiles().orEmpty().filter { it.name.startsWith("strings") }) {
            if (file.name == "strings_game.xml") continue
            for ((name, text) in StringFiles.file(file.path)) {
                if (name == holidayPlay) continue
                assertFalse("$folder/${file.name} $name names the game: $text", title in text || play in text)
            }
        }
        val code = SourceScan.sources.filter { !it.place().startsWith("game/") }.joinToString("\n") { SourceScan.code(it) }
        assertFalse("the menu line's text is shown nowhere", "R.string.$holidayPlay" in code)
    }

    /**
     * Nor by another way in: no main code outside `game/` names the game's package or shows one of its texts
     * (`R.string.game_*`), and nothing in the app, the game's own code included, calls its window's door
     * (`GameActivity.open`): the debug build's receiver is its only caller.
     */
    @Test fun nothingReachesTheGameByAnotherWay() {
        val outside = SourceScan.sources.filter { !it.place().startsWith("game/") }
        val pkg = Regex("""\bbentobar\.game\b""")
        assertEquals(emptyList<String>(), outside.filter { pkg.containsMatchIn(SourceScan.code(it)) }.map { it.place() })
        assertEquals(emptyList<String>(), outside.filter { "R.string.game_" in SourceScan.code(it) }.map { it.place() })
        val door = Regex("""GameActivity\s*\.\s*open\s*\(""")
        assertEquals(emptyList<String>(), SourceScan.sources.filter { door.containsMatchIn(SourceScan.code(it)) }.map { it.place() })
        // Inside its own class a call needs no name before it: the one bare `open(` there is its declaration.
        val own = SourceScan.code(SourceScan.sources.single { it.place() == "game/GameActivity.kt" })
        assertEquals("GameActivity.kt calls its own open(", 1, Regex("""(?<![\w.])open\s*\(""").findAll(own).count())
    }

    /**
     * About › Privacy, Holiday cheer's paragraph: no word of the game, and of the effects, only Thomas takes a click or a
     * tap, only while he walks or stands, and while he is busy a click reaches the app beneath; they read nothing on the
     * screen. "Turn around" in US English, "turn round" in the other Englishes.
     */
    @Test fun privacyNamesNoGameAndSaysWhatTakesAClick() {
        for (folder in FOLDERS) {
            val text = StringFiles.read(listOf("strings_holiday.xml"), folder).strings.getValue("holiday_privacy")
            for (word in listOf("game", "level", "Play with")) assertFalse("$folder: $word in $text", text.contains(word, ignoreCase = true))
            assertTrue(text, "Only Thomas takes a click or a tap" in text)
            assertTrue(text, "only while he walks or stands" in text)
            assertTrue(text, "while he is busy" in text && "the app beneath" in text)
            assertTrue(text, "read nothing on the screen" in text)
            assertFalse("the old line: $text", "take no click or touch" in text)
            assertTrue("$folder: $text", (if (folder == "values") "turn around" else "turn round") in text)
        }
    }

    private companion object {
        const val HOLIDAY = "src/main/res/values/strings_holiday.xml"
        const val holidayPlay = "holiday_play"
        val FOLDERS = listOf("values", "values-en-rGB", "values-en-rAU", "values-en-rNZ", "values-en-rIE", "values-en-rIN", "values-en-rZA")
    }
}
