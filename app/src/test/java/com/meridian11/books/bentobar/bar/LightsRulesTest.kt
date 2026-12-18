package com.meridian11.books.bentobar.bar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * String lights (docs/design/2.4/holiday.md, "The pure rules"): a bulb every 32 dp on a wire that sags 9 dp over a
 * span of 160 dp, each twinkling slowly in its own time and never flashing.
 */
class LightsRulesTest {
    private val density = 1.5f
    private val width = 2560f
    private val frame = 1f / 30f

    private fun strand(colors: List<Int> = LightsStrand.CLASSIC) = LightsStrand(width, density, colors, Random(7))

    @Test fun bulbEvery32dp() {
        val s = strand()
        val bulbs = s.bulbs
        assertEquals(12f * density, bulbs.first().x, 0.001f)
        for (i in 1 until bulbs.size) assertEquals(32f * density, bulbs[i].x - bulbs[i - 1].x, 0.001f)
        assertTrue(bulbs.last().x < width)
        assertTrue(bulbs.last().x + 32f * density >= width)
        // Each hangs from the wire.
        for (b in bulbs) assertEquals(s.wireY(b.x), b.y, 0.001f)
    }

    @Test fun colorsTakeTurns() {
        val s = strand()
        for ((i, b) in s.bulbs.withIndex()) assertEquals(LightsStrand.CLASSIC[i % 4], b.color)
        assertTrue(strand(LightsStrand.WARM).bulbs.all { it.color == LightsStrand.WARM[0] })
        assertEquals(4, LightsStrand.MINT.size)
    }

    @Test fun theWireSags9dpOverEachSpan() {
        val s = strand()
        val top = s.wireY(0f)
        assertEquals(top, s.wireY(160f * density), 0.001f)
        assertEquals(top + 9f * density, s.wireY(80f * density), 0.001f)
        assertEquals(top + 9f * density, s.wireY(240f * density), 0.001f)
        for (x in 0 until width.toInt() step 7) assertTrue(s.wireY(x.toFloat()) in top..top + 9f * density + 0.001f)
    }

    @Test fun twinkleNeverFlashes() {
        val s = strand()
        val last = s.bulbs.map { it.alpha }.toFloatArray()
        val low = FloatArray(last.size) { 1f }
        val high = FloatArray(last.size)
        repeat((60f / frame).toInt()) {
            s.step(frame)
            for ((i, b) in s.bulbs.withIndex()) {
                assertTrue("${b.alpha}", b.alpha in 0.45f..1f)
                assertTrue(b.glow in 0f..1f)
                // Slowly: at most 0.55 × 0.45 / 2 × 1.4 rad a second.
                assertTrue(abs(b.alpha - last[i]) <= 0.2f * frame)
                last[i] = b.alpha
                low[i] = minOf(low[i], b.alpha)
                high[i] = maxOf(high[i], b.alpha)
            }
        }
        // Every bulb does twinkle, each in its own time.
        for (i in last.indices) assertTrue(high[i] - low[i] > 0.1f)
        assertTrue(s.bulbs.map { it.alpha }.distinct().size > s.bulbs.size / 2)
    }
}
