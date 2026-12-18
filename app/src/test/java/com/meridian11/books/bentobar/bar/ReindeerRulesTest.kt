package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.Reindeer.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * The reindeer that drops by (docs/design/2.5/acts.md, "1 · Reindeer drops by"): in from outside the far edge, held
 * back behind Thomas while he is within its reach, a wait of 4.4 s at the foot of his side, and off the way it came.
 * The board's px times density / 1.5.
 */
class ReindeerRulesTest {
    private val frame = 1f / 30f
    private val ground = 476f

    @Test fun waitsFourPointFourSeconds() {
        for (density in listOf(1.5f, 2f)) {
            val k = density / 1.5f
            val w = 1280f
            // Heading left, toward Thomas up the left side and out of its reach.
            val d = Reindeer(w, density, -1, ground)
            assertEquals(w + 50f * k, d.x, 0f)
            assertEquals(ground, d.y, 0f)
            assertEquals(Mode.COME, d.mode)
            var scrapes = 0
            var t = 0f
            while (d.mode == Mode.COME) {
                d.advance(frame, 13f * k, false, ground)
                assertTrue(d.trotting || d.mode == Mode.WAIT)
                t += frame
                assertTrue(t < 20f)
            }
            // Its nose 6 px from the side's edge: its middle 24 + 6 in.
            assertEquals(30f * k, d.x, 0f)
            assertEquals(-1, d.facing)

            // Look up 0.6 s, paw 0.55 s twice, a puff of breath 1.1 s, stare 0.9 s, shake its head 0.7 s.
            var waited = 0f
            var pawed = 0f
            var breathed = 0f
            var shook = 0f
            while (d.mode == Mode.WAIT) {
                if (d.advance(frame, 13f * k, false, ground)) scrapes++
                waited += frame
                if (d.mode != Mode.WAIT) break
                assertTrue(!d.trotting)
                if (waited < 0.6f - frame) assertTrue(d.look < 1f)
                if (d.paw >= 0f) pawed += frame
                if (d.breath >= 0f) breathed += frame
                if (d.shake >= 0f) shook += frame
                assertTrue(waited < 10f)
            }
            assertEquals(4.4f, waited, 1.5f * frame)
            assertEquals(1.1f, pawed, 2f * frame)
            assertEquals(1.1f, breathed, 2f * frame)
            assertEquals(0.7f, shook, 2f * frame)
            // A front hoof scrapes once in each paw.
            assertEquals(2, scrapes)

            // Off the way it came, at the same pace, gone 50 px past that edge.
            assertEquals(Mode.LEAVE, d.mode)
            assertEquals(1, d.facing)
            val x = d.x
            d.advance(frame, 13f * k, false, ground)
            assertEquals(d.pace * frame, d.x - x, 0.01f)
            while (!d.gone) {
                d.advance(frame, 13f * k, false, ground)
                assertTrue(d.x <= w + 50f * k + d.pace * frame)
            }
            assertTrue(d.x > w + 50f * k)
        }
    }

    @Test fun speedGrowsWithWidth() {
        for ((w, density) in listOf(640f to 1.5f, 1280f to 1.5f, 2560f to 1.5f, 1280f to 2f, 2560f to 2.5f)) {
            val k = density / 1.5f
            // A canter of 140 board px a second, or across the screen in 6 s, whichever is quicker.
            val pace = max(140f * k, w / 6f)
            val d = Reindeer(w, density, 1, ground)
            assertEquals(pace, d.pace, 0.01f)
            val x = d.x
            val stride = d.stride
            d.advance(frame, 0f, false, ground)
            assertEquals(pace * frame, d.x - x, 0.01f)
            // Its legs go by the ground it covers: 0.085 rad a board px.
            assertEquals(pace / k * 0.085f * frame, d.stride - stride, 1e-4f)
        }
        // Across a wide screen in 6 s: from 50 px outside one edge to its stop 30 px inside the other in about that.
        val wide = Reindeer(2560f, 1.5f, -1, ground)
        var t = 0f
        while (wide.mode == Mode.COME) {
            wide.advance(frame, -1000f, false, ground)
            t += frame
        }
        assertEquals(6f * (2560f + 20f) / 2560f, t, 1.5f * frame)
    }

    @Test fun keepsBehindThomasWhileHeIsInReach() {
        val k = 1f
        val d = Reindeer(1280f, 1.5f, -1, ground)
        // He runs for the left side at 92 px a second, ahead of it: it keeps 90 px behind him plus its 24 px nose.
        var thomas = 200f
        repeat(300) {
            thomas = max(13f, thomas - 92f * frame)
            d.advance(frame, thomas, true, ground)
            assertTrue(d.x >= thomas + 114f * k - 0.01f)
        }
        // Up out of reach, it goes on to the foot of his side.
        while (d.mode == Mode.COME) d.advance(frame, thomas, false, ground)
        assertEquals(30f, d.x, 0f)
    }

    /** Every float it gives is [value]: 0.99 puts the act clocks late, so only the staged chase comes. */
    private class Fixed(private val value: Float) : Random() {
        override fun nextBits(bitCount: Int) = 0
        override fun nextFloat() = value
    }

    /**
     * A narrow screen (600 px at 1.5 px a dp: 400 dp) and a phone-shaped one (400 dp at 2.625 px a dp, its sides tall):
     * the chase stays inside the width. It comes in from 50 px outside the far edge and is gone 50 px past the edge it
     * leaves by, its nose stops 6 px from the edge it heads for, and Thomas runs and climbs between the sides' feet and
     * below the top. Santa sent mid-chase turns it back to its nearer edge, inside the width too.
     */
    @Test fun narrowScreenChaseStaysInside() {
        for ((density, climbH) in listOf(1.5f to 528f, 2.625f to 2100f)) {
            val k = density / 1.5f
            val w = 400f * density
            val ground = climbH - 52f * k
            for (santa in listOf(false, true)) {
                val what = "$w px at $density${if (santa) ", Santa mid-chase" else ""}"
                val v = Visit(w, climbH, min(w * 0.17f, 300f * density), density, Fixed(0.99f)).apply {
                    tricks = Tricks(shovel = false, snowman = false)
                    ground(ground)
                }
                v.step(frame)
                v.stage(Act.DEER)
                var t = 0f
                while (v.act != Act.DEER) {
                    v.step(frame)
                    t += frame
                    assertTrue("$what: no chase", t < 60f)
                }
                val deer = v.deer!!
                // From 50 px outside the far edge, heading for Thomas's nearer side.
                val wall = if (v.elf.x < w / 2) -1 else 1
                assertEquals(what, wall, deer.facing)
                assertEquals(what, if (wall < 0) w + 50f * k else -50f * k, deer.x - wall * deer.pace * frame, 0.01f)
                var waited = false
                var sent = false
                t = 0f
                while (v.act == Act.DEER || v.deer != null) {
                    if (santa && !sent && v.elf.lift > 0f) {
                        v.goHome()
                        sent = true
                        // Turned back to its nearer edge, whichever it came from.
                        assertEquals(what, if (deer.x < w / 2) -1 else 1, deer.facing)
                    }
                    v.step(frame)
                    t += frame
                    assertTrue("$what: no end", t < 60f)
                    v.deer?.let { d ->
                        assertTrue("$what: ${d.x}", d.x >= -50f * k - d.pace * frame && d.x <= w + 50f * k + d.pace * frame)
                        if (d.mode == Mode.WAIT) {
                            waited = true
                            assertEquals(what, if (d.facing < 0) 30f * k else w - 30f * k, d.x, 0.01f)
                            assertTrue(what, d.x - 24f * k >= 0f && d.x + 24f * k <= w)
                        }
                    }
                    val e = v.elf
                    if (!e.riding && !e.gone) {
                        assertTrue("$what: Thomas at ${e.x}", e.x >= 13f * k - 0.01f && e.x <= w - 13f * k + 0.01f)
                        assertTrue("$what: Thomas at ${e.y}", e.y >= 0f)
                    }
                    if (sent && v.act == Act.SANTA) break
                }
                assertTrue(what, santa || waited)
                if (santa) {
                    assertTrue(what, sent)
                    // The reindeer gone past its edge, the sleigh comes and goes; nothing of the visit is left.
                    var gone = 0f
                    while (!v.gone) {
                        v.step(frame)
                        gone += frame
                        assertTrue("$what: not gone", gone < 30f)
                        v.deer?.let { d -> assertTrue("$what: ${d.x}", d.x >= -50f * k - d.pace * frame && d.x <= w + 50f * k + d.pace * frame) }
                    }
                } else {
                    assertNull(what, v.act)
                    assertTrue(what, deer.gone)
                }
            }
        }
    }

    @Test fun turnsBackToItsNearerEdge() {
        val d = Reindeer(1280f, 1.5f, -1, ground)
        repeat(30) { d.advance(frame, 13f, false, ground) }
        assertTrue(d.x > 640f)
        d.turnBack()
        assertEquals(Mode.LEAVE, d.mode)
        assertEquals(1, d.facing)
        assertEquals(-1f, d.paw)
        // Turned back once, it stays turned.
        d.turnBack()
        assertEquals(1, d.facing)
    }
}
