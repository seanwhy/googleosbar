package com.meridian11.books.bentobar.data

import com.meridian11.books.bentobar.data.HolidayChoices.Amount
import com.meridian11.books.bentobar.data.HolidayChoices.ElfFor
import com.meridian11.books.bentobar.data.HolidayChoices.Lights
import com.meridian11.books.bentobar.data.HolidayChoices.SnowFor
import com.meridian11.books.bentobar.data.HolidayChoices.State
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.Executor

/**
 * Holiday cheer's choices: the device's, in their own file in the no-backup directory and never in the layout, so a
 * pasted or restored layout turns nothing on.
 */
class HolidayChoicesTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "bentobar-holiday-${System.nanoTime()}")
    private val file get() = File(dir, "holiday.json")
    private val told = ArrayList<Pair<State, State>>()

    @Before fun fresh() {
        dir.mkdirs()
        HolidayChoices.onChange = { before, after -> told += before to after }
        HolidayChoices.init(dir)
    }

    @After fun gone() {
        HolidayChoices.onChange = { _, _ -> }
        HolidayChoices.writer = Executor { it.run() }
        dir.deleteRecursively()
        // Leave the defaults for whoever runs next.
        HolidayChoices.init(File(dir, "empty"))
    }

    @Test fun freshDeviceHasEverythingOff() {
        val s = HolidayChoices.state.value
        assertFalse(s.barSnow)
        assertFalse(s.sides)
        assertFalse(s.elf)
        assertFalse(s.lights)
        assertTrue("confetti waits for midnight, on", s.confetti)
        assertEquals(Amount.STEADY, s.amount)
        assertTrue(s.settle)
        assertEquals(SnowFor.QUARTER, s.snowFor)
        assertEquals(ElfFor.TEN, s.elfFor)
        assertEquals(Lights.CLASSIC, s.lightColors)
        assertEquals(State(), s)
        assertFalse("nothing written until something is chosen", file.exists())
    }

    @Test fun roundTripsEveryField() {
        val chosen = State(barSnow = true, sides = true, amount = Amount.HEAVY, settle = false, snowFor = SnowFor.ALWAYS, elf = true,
            elfFor = ElfFor.ALWAYS, deer = false, shovel = false, snowman = false, lights = true, lightColors = Lights.MINT, confetti = false,
            asked = true)
        HolidayChoices.update { chosen }
        HolidayChoices.init(dir)
        assertEquals(chosen, HolidayChoices.state.value)
        for (other in listOf(State(amount = Amount.LIGHT, snowFor = SnowFor.HOUR, lightColors = Lights.WARM), State())) {
            HolidayChoices.update { other }
            HolidayChoices.init(dir)
            assertEquals(other, HolidayChoices.state.value)
        }
        // The file names each choice by its id, which is what a later version reads.
        HolidayChoices.update { chosen }
        val text = file.readText()
        for (id in listOf("\"heavy\"", "\"always\"", "\"mint\"")) assertTrue("$id in $text", id in text)
    }

    /** Thomas's three tricks are on from the start (they only act while he visits, which is off); the ask is not pressed. */
    @Test fun newSwitchesDefaultOn() {
        val s = HolidayChoices.state.value
        assertTrue(s.deer)
        assertTrue(s.shovel)
        assertTrue(s.snowman)
        assertFalse("Holiday cheer's Allow not pressed", s.asked)
        // Each is written and read on its own.
        for (one in listOf(State(deer = false), State(shovel = false), State(snowman = false), State(asked = true))) {
            HolidayChoices.update { one }
            HolidayChoices.init(dir)
            assertEquals(one, HolidayChoices.state.value)
        }
    }

    /** A file 2.4 wrote has none of 2.5's choices: they read as their defaults, and everything it has as it was. */
    @Test fun oldFileReadsWithDefaults() {
        file.writeText("""{"barSnow":true,"sides":false,"amount":"light","settle":false,"snowFor":"1h","elf":true,"elfFor":"always",""" +
            """"lights":true,"lightColors":"warm","confetti":false}""")
        HolidayChoices.init(dir)
        assertEquals(State(barSnow = true, sides = false, amount = Amount.LIGHT, settle = false, snowFor = SnowFor.HOUR, elf = true,
            elfFor = ElfFor.ALWAYS, lights = true, lightColors = Lights.WARM, confetti = false), HolidayChoices.state.value)
        val s = HolidayChoices.state.value
        assertTrue(s.deer && s.shovel && s.snowman)
        assertFalse(s.asked)
    }

    @Test fun unknownIdsReadAsDefaults() {
        file.writeText("""{"amount":"blizzard","snowFor":"2h","elfFor":5,"lightColors":"neon","sides":"yes","lights":true,"settle":null,"later":{"a":1}}""")
        HolidayChoices.init(dir)
        val s = HolidayChoices.state.value
        assertEquals(Amount.STEADY, s.amount)
        assertEquals(SnowFor.QUARTER, s.snowFor)
        assertEquals(ElfFor.TEN, s.elfFor)
        assertEquals(Lights.CLASSIC, s.lightColors)
        assertFalse("a value of the wrong kind is the default", s.sides)
        assertTrue("and the rest of the file still counts", s.lights)
        assertTrue(s.settle)
    }

    @Test fun brokenFileIsNone() {
        for (broken in listOf("{ not json", "[]", "\"snow\"", "")) {
            file.writeText(broken)
            HolidayChoices.init(dir)
            assertEquals(broken, State(), HolidayChoices.state.value)
        }
    }

    @Test fun aChangeIsThereAtOnceToldWithWhatWasBeforeAndWrittenOnTheWriter() {
        val queued = ArrayDeque<Runnable>()
        HolidayChoices.writer = Executor { queued.addLast(it) }
        HolidayChoices.update { it.copy(sides = true) }
        assertTrue("in memory at once", HolidayChoices.state.value.sides)
        assertEquals(listOf(State() to State(sides = true)), told)
        assertFalse("not written on the caller's thread", file.exists())
        HolidayChoices.update { it.copy(amount = Amount.HEAVY) }
        assertEquals("one write is on its way: it takes the latest", 1, queued.size)
        queued.removeFirst().run()
        HolidayChoices.init(dir)
        assertEquals(State(sides = true, amount = Amount.HEAVY), HolidayChoices.state.value)
    }

    @Test fun nothingChangedIsNothingToldOrWritten() {
        HolidayChoices.update { it }
        HolidayChoices.update { it.copy(confetti = true) }
        assertTrue(told.isEmpty())
        assertFalse(file.exists())
    }

    @Test fun noChoiceIsInTheLayout() {
        val prefs = MapPrefs()
        Store.open(prefs) { }
        HolidayChoices.update { it.copy(barSnow = true, lights = true, lightColors = Lights.MINT) }
        val exported = Store.export()
        for (word in listOf("barSnow", "lightColors", "mint")) {
            assertFalse(word in exported)
            assertFalse(prefs.map.values.any { it is String && word in it })
        }
    }
}
