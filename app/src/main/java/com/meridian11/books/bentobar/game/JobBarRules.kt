package com.meridian11.books.bentobar.game

import kotlin.math.max
import kotlin.math.min

/**
 * How the job buttons show: with their names and keycaps, with their names (beside the disc), stacked (the name and
 * the count under the disc, smaller), or with their counts alone.
 */
internal enum class JobForm { KEYCAPS, NAMES, STACKED, COUNTS }

/**
 * What the game's job bar shows in its room (docs/design/2.5/game.md, "Job bar"), pure: the five job buttons, each
 * [BUTTON] dp at most, and the end button. The first form whose job buttons fit their share of what the end button
 * leaves: names and keycaps, names, then stacked, each beside the end button's words; then stacked beside its symbol
 * alone (its words in what it says), since the names matter more than the end button's words; and only where not even
 * that fits, the counts alone (the name in what the button says), beside the end button's words or at last its symbol.
 * Chosen from what each part needs at the text size in use ([needs], from the widest text it can show), never from the
 * window's width, so nothing is cut at any width or text size, and the bar doesn't change its form as a count goes down
 * or the end button asks again.
 *
 * The numbers are the design's, in dp, and `GameScreen.kt` lays the bar out with them.
 */
internal object JobBarRules {
    /** The bar's padding at either end, and the gap between its buttons. */
    const val PAD = 16f
    const val GAP = 10f
    /** A job button at its widest. */
    const val BUTTON = 186f
    /** A job button's disc. */
    const val DISC = 40f
    /** A named job button: in from its start, in from its end, and between the disc, the words and the keycap. */
    const val NAMED_START = 10f
    const val NAMED_END = 12f
    const val NAMED_GAP = 10f
    /** A keycap's padding at either side. */
    const val KEYCAP_PAD = 5f
    /** A counted or stacked job button's padding at either side. */
    const val COUNTED_SIDE = 6f
    /** The end button with its words: its padding at either side, its symbol, and the gap before the words. */
    const val END_SIDE = 16f
    const val END_SYMBOL = 18f
    const val END_GAP = 8f
    /** The end button with its symbol alone: its padding at either side, and its width. */
    const val BARE_SIDE = 12f
    const val BARE = BARE_SIDE + END_SYMBOL + BARE_SIDE
    /** What a measured text is given more, for the rounding of each part to whole pixels. */
    private const val SLACK = 1f

    /**
     * The widths a form needs, in dp: a job button with its names ([names]), its keycap more ([keycap]), a job button
     * stacked ([stacked]), one with its count alone ([counts]), and the end button with its words ([words]).
     */
    data class Needs(val names: Float, val keycap: Float, val stacked: Float, val counts: Float, val words: Float)

    /** The job buttons' form, and whether the end button shows its words. */
    data class Form(val jobs: JobForm, val words: Boolean)

    /**
     * What each form needs from the widest of its texts, in dp: [name] a job's name or count as a named button shows it,
     * [key] a keycap's text, [label] a job's name as a stacked button shows it, [small] a count as a counted or stacked
     * button shows it, [end] the end button's words.
     */
    fun needs(name: Float, key: Float, label: Float, small: Float, end: Float) = Needs(
        names = NAMED_START + DISC + NAMED_GAP + name + NAMED_END + SLACK,
        keycap = NAMED_GAP + KEYCAP_PAD + key + KEYCAP_PAD,
        stacked = COUNTED_SIDE + max(DISC, max(label, small)) + COUNTED_SIDE + SLACK,
        counts = COUNTED_SIDE + max(DISC, small) + COUNTED_SIDE + SLACK,
        words = END_SIDE + END_SYMBOL + END_GAP + end + END_SIDE + SLACK,
    )

    /** A job button's width in a bar of [room] dp (its padding off) beside an end button [end] dp wide. */
    fun share(room: Float, end: Float): Float = min(BUTTON, (room - GAP - end - 4 * GAP) / 5)

    /** The bar's form in [room] dp, its padding off. */
    fun form(room: Float, needs: Needs): Form {
        val share = share(room, needs.words)
        return when {
            share >= needs.names + needs.keycap -> Form(JobForm.KEYCAPS, words = true)
            share >= needs.names -> Form(JobForm.NAMES, words = true)
            share >= needs.stacked -> Form(JobForm.STACKED, words = true)
            share(room, BARE) >= needs.stacked -> Form(JobForm.STACKED, words = false)
            share >= needs.counts -> Form(JobForm.COUNTS, words = true)
            else -> Form(JobForm.COUNTS, words = false)
        }
    }
}
