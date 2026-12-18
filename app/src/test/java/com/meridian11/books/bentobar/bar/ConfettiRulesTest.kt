package com.meridian11.books.bentobar.bar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Confetti at midnight (docs/design/2.4/holiday.md, "The pure rules"): at 00:00:00 on 1 January by the device's
 * clock, once, and only if the layer shows then (nothing is saved up for later); 220 bits, three seconds of rain, gone
 * after eight.
 */
class ConfettiRulesTest {
    private fun at(text: String) = LocalDateTime.parse(text)
    private val frame = 1f / 30f

    @Test fun firesAtLocalMidnightOnce() {
        val before = at("2026-12-31T23:59:59.500")
        val after = at("2027-01-01T00:00:00.200")
        assertTrue(ConfettiRules.fires(before, after, layerShows = true))
        // The next step is past it.
        assertFalse(ConfettiRules.fires(after, at("2027-01-01T00:00:00.500"), layerShows = true))
        // Exactly at midnight counts; a step that ends just before it does not.
        assertTrue(ConfettiRules.fires(before, at("2027-01-01T00:00:00"), layerShows = true))
        assertFalse(ConfettiRules.fires(at("2026-12-31T23:59:59"), before, layerShows = true))
    }

    @Test fun notWhenHidden() {
        assertFalse(ConfettiRules.fires(at("2026-12-31T23:59:59.500"), at("2027-01-01T00:00:00.200"), layerShows = false))
    }

    @Test fun notOnAnotherMidnight() {
        assertFalse(ConfettiRules.fires(at("2026-12-30T23:59:59.500"), at("2026-12-31T00:00:00.200"), layerShows = true))
        assertFalse(ConfettiRules.fires(at("2027-06-30T23:59:59.500"), at("2027-07-01T00:00:00.200"), layerShows = true))
        assertFalse(ConfettiRules.fires(at("2027-01-01T23:59:59.500"), at("2027-01-02T00:00:00.200"), layerShows = true))
    }

    @Test fun nothingIsSavedUpForTheMorning() {
        // The screen was off at midnight: the first check after it is hours late, and fires nothing.
        assertFalse(ConfettiRules.fires(at("2026-12-31T23:50:00"), at("2027-01-01T07:30:00"), layerShows = true))
        // A check a few seconds late (a tick that came late) still counts.
        assertTrue(ConfettiRules.fires(at("2026-12-31T23:59:58"), at("2027-01-01T00:00:03"), layerShows = true))
    }

    @Test fun aClockSetBackDoesNotFire() {
        assertFalse(ConfettiRules.fires(at("2027-01-01T00:00:05"), at("2026-12-31T23:59:59"), layerShows = true))
    }

    @Test fun burstsFromTheItemDownward() {
        val k = Confetti(600f, 0f, 2560f, 1500f, Random(7))
        assertEquals(220, k.bits.size)
        assertTrue(k.bits.all { it.x == 600f && it.y == 0f })
        k.step(0.2f)
        assertTrue(k.bits.filter { it.y > 0f }.size > 200)
        assertTrue(k.bits.all { it.alpha in 0f..1f })
    }

    @Test fun rainsForThreeSeconds() {
        // A short window, where bits fall out quickly and the rain has room under its cap.
        val k = Confetti(600f, 0f, 2560f, 300f, Random(7))
        val seen = HashSet<Bit>(k.bits)
        var lastNew = 0f
        var t = 0f
        repeat((6f / frame).roundToInt()) {
            k.step(frame)
            t += frame
            for (b in k.bits) if (seen.add(b)) lastNew = t
        }
        assertEquals(3f, lastNew, 0.05f)
        assertTrue(seen.size > 220 + 300)
    }

    @Test fun neverMoreThan450Bits() {
        for (height in listOf(1500f, 300f)) {
            val k = Confetti(600f, 0f, 2560f, height, Random(7))
            var most = 0
            repeat((8f / frame).roundToInt()) {
                k.step(frame)
                most = maxOf(most, k.bits.size)
            }
            assertTrue("$most", most <= 450)
            assertEquals(450, most)
        }
    }

    @Test fun doneAfterEightSeconds() {
        val k = Confetti(600f, 0f, 2560f, 1500f, Random(7))
        assertFalse(k.done)
        repeat((7.9f / frame).roundToInt()) { k.step(frame) }
        assertFalse(k.done)
        repeat((0.2f / frame).roundToInt()) { k.step(frame) }
        assertTrue(k.done)
        assertTrue(k.bits.isEmpty())
    }
}
