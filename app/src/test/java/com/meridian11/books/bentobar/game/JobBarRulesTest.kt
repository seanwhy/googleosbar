package com.meridian11.books.bentobar.game

import com.meridian11.books.bentobar.game.JobBarRules.Form
import com.meridian11.books.bentobar.game.JobBarRules.Needs
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the game's job bar shows in its room (docs/design/2.5/game.md, "Job bar"): the job buttons with their names and
 * keycaps, then with their names, each beside the end button's words; then stacked, the name and the count under the
 * disc, beside the end button's words and else beside its symbol alone (the names go after the end button's words); and
 * only where even that doesn't fit, the counts alone, beside its words or its symbol. Chosen from what each part needs at
 * the text size in use, never from the window's width, so nothing is cut at any width or size. The needs here are
 * about the standard text size's: a name or "None here" 60 dp, a keycap 27 more, "None here" small 57, a name stacked
 * 38, the longer end words 195.
 */
class JobBarRulesTest {
    private val needs = Needs(names = 132f, keycap = 27f, stacked = 70f, counts = 70f, words = 253f)

    /** The room a window of [width] dp leaves the bar: its padding off. */
    private fun form(width: Float, n: Needs = needs) = JobBarRules.form(width - 2 * JobBarRules.PAD, n)

    /** The window width from which five job buttons of [button] dp fit beside an end button [end] dp wide. */
    private fun from(button: Float, end: Float = needs.words) = 2 * JobBarRules.PAD + JobBarRules.GAP + end + 4 * JobBarRules.GAP + 5 * button

    /** The end button with its symbol alone: its padding at either side and the symbol. */
    private val bare = 2 * JobBarRules.BARE_SIDE + JobBarRules.END_SYMBOL

    @Test fun eachFormFromWhereItFits() {
        // A job button's share: what the end button and the gaps leave, by five, and at most the design's 186 dp.
        assertEquals(186f, JobBarRules.share(2000f, 253f), 0f)
        assertEquals((1000f - 10f - 253f - 40f) / 5f, JobBarRules.share(1000f, 253f), 1e-4f)
        assertEquals(12f + 18f + 12f, bare, 0f)
        // Names and keycaps from where five buttons of 159 dp fit beside the words; names from 132; stacked from 70.
        assertEquals(Form(JobForm.KEYCAPS, words = true), form(from(159f)))
        assertEquals(Form(JobForm.NAMES, words = true), form(from(159f) - 1f))
        assertEquals(Form(JobForm.NAMES, words = true), form(from(132f)))
        assertEquals(Form(JobForm.STACKED, words = true), form(from(132f) - 1f))
        assertEquals(Form(JobForm.STACKED, words = true), form(from(70f)))
        // Below that the end button's words go before the names do: its symbol, its words in what it says.
        assertEquals(Form(JobForm.STACKED, words = false), form(from(70f) - 1f))
        assertEquals(Form(JobForm.STACKED, words = false), form(640f))
        assertEquals(Form(JobForm.STACKED, words = false), form(from(70f, bare)))
        // The counts alone only where not even the stacked names fit beside the symbol.
        assertEquals(Form(JobForm.COUNTS, words = false), form(from(70f, bare) - 1f))
        assertEquals(Form(JobForm.COUNTS, words = false), form(300f))
    }

    /**
     * A name stacked wider than any count (a longer word, a larger text): where it doesn't fit beside the end button's
     * symbol, the counts alone take the room, beside the end button's words where those fit.
     */
    @Test fun countsWhereNoNameFits() {
        val wide = Needs(names = 190f, keycap = 27f, stacked = 120f, counts = 70f, words = 253f)
        assertEquals(Form(JobForm.STACKED, words = true), form(from(120f), wide))
        assertEquals(Form(JobForm.STACKED, words = false), form(from(120f, bare), wide))
        assertEquals(Form(JobForm.COUNTS, words = true), form(from(120f, bare) - 1f, wide))
        assertEquals(Form(JobForm.COUNTS, words = true), form(from(70f), wide))
        assertEquals(Form(JobForm.COUNTS, words = false), form(from(70f) - 1f, wide))
    }

    /** A button never grows past the design's 186 dp: a form that needs more never shows, however wide the window. */
    @Test fun neverWiderThanTheDesign() {
        val big = Needs(names = 170f, keycap = 27f, stacked = 120f, counts = 120f, words = 450f)
        assertEquals(Form(JobForm.NAMES, words = true), form(4000f, big))
        val bigger = Needs(names = 192f, keycap = 27f, stacked = 126f, counts = 126f, words = 448f)
        assertEquals(Form(JobForm.STACKED, words = true), form(4000f, bigger))
        assertEquals(Form(JobForm.STACKED, words = true), form(1180f, bigger))
        assertEquals(Form(JobForm.STACKED, words = false), form(1150f, bigger))
        val widest = Needs(names = 200f, keycap = 27f, stacked = 190f, counts = 126f, words = 448f)
        assertEquals(Form(JobForm.COUNTS, words = true), form(4000f, widest))
    }

    /** What each form needs, from the widest text it shows; the parts around the text are the design's. */
    @Test fun needsFromTheWidestTexts() {
        val n = JobBarRules.needs(name = 60f, key = 7f, label = 38f, small = 57f, end = 195f)
        // A named button: 10 in, the 40 dp disc, 10, the text, 12 out (and 1 for rounding); its keycap 10 and 5 a side.
        assertEquals(10f + 40f + 10f + 60f + 12f + 1f, n.names, 1e-4f)
        assertEquals(10f + 5f + 7f + 5f, n.keycap, 1e-4f)
        // Counted: 6 a side around the disc or the count, whichever is wider.
        assertEquals(6f + 57f + 6f + 1f, n.counts, 1e-4f)
        assertEquals(6f + 40f + 6f + 1f, JobBarRules.needs(name = 60f, key = 7f, label = 20f, small = 20f, end = 195f).counts, 1e-4f)
        // Stacked: the same, around the disc, the name or the count, whichever is widest.
        assertEquals(6f + 57f + 6f + 1f, n.stacked, 1e-4f)
        assertEquals(6f + 66f + 6f + 1f, JobBarRules.needs(name = 60f, key = 7f, label = 66f, small = 57f, end = 195f).stacked, 1e-4f)
        assertEquals(6f + 40f + 6f + 1f, JobBarRules.needs(name = 60f, key = 7f, label = 30f, small = 20f, end = 195f).stacked, 1e-4f)
        // The end button: 16 a side, its 18 dp symbol and 8 before the words.
        assertEquals(16f + 18f + 8f + 195f + 16f + 1f, n.words, 1e-4f)
    }
}
