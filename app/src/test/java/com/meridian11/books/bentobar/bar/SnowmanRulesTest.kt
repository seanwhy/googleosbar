package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.Elf.Pose
import com.meridian11.books.bentobar.bar.Visit.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Thomas's snowman (docs/design/2.5/acts.md, "4 · Builds a snowman"): where he builds it, how long it takes, the snow
 * its first ball takes up, and how it melts once it stands. The board's px times density / 1.5.
 */
class SnowmanRulesTest {
    private val climbH = 528f
    private val ground = climbH - 52f
    private val frame = 1f / 30f

    /** Every float it gives is [value]: 0.99 puts the act clocks late and draws a hat. */
    private class Fixed(private val value: Float) : Random() {
        override fun nextBits(bitCount: Int) = 0
        override fun nextFloat() = value
    }

    private fun side(w: Float, density: Float) = min(w * 0.17f, 300f * density)

    private fun visit(w: Float = 1280f, density: Float = 1.5f) =
        Visit(w, climbH, side(w, density), density, Fixed(0.99f)).apply { ground(ground) }

    private fun Visit.runUntil(most: Float = 900f, each: (Visit) -> Unit = {}, until: (Visit) -> Boolean): Float {
        var t = 0f
        while (!until(this)) {
            assertTrue("not within $most s", t < most)
            step(frame)
            each(this)
            t += frame
        }
        return t
    }

    /** A snowman Thomas built, as it stands at the end of his act. */
    private fun built(density: Float = 1.5f) = Snowman(140.8f, 1, density, hat = true).apply {
        ground(ground)
        finish()
    }

    @Test fun buildTakesAbout19s() {
        for (density in listOf(1.5f, 2f)) {
            val k = density / 1.5f
            val v = visit(density = density)
            v.runUntil { it.elf.x > 400f * k }
            v.stage(Act.SNOWMAN)
            v.step(frame)
            assertEquals(Act.SNOWMAN, v.act)
            val sm = v.snowman!!
            val start = abs(v.elf.x - (sm.x + sm.toward * 141f * k))
            // From the first ball to the wave at it: 0.6 make, 130 px rolled at 34, the walk back, 0.6, 80 px rolled,
            // 1.2 lift, 0.8 pack, 0.7 place, five parts of 0.4 and a hat of 0.6, 36 px back at 30, 1.8 admiring.
            // Roll 1 leaves him 20 px out from the spot; the second ball starts 21.5 + 80 out, and he stands 11 beyond it.
            val back = 21.5f + 80f + 11f - 20f
            val work = 0.6f + 130f / 34f + back / 46f + 0.6f + 80f / 34f + 1.2f + 0.8f + 0.7f + 5 * 0.4f + 0.6f +
                36f / 30f + 1.8f
            var stood = false
            val took = v.runUntil(60f, each = {
                // He faces it while he works, and only the first ball's walk faces away.
                if (it.elf.pose != Pose.WALK && it.phase != null) assertEquals(-sm.toward, it.elf.facing)
                if (it.act == Act.SNOWMAN) assertFalse(sm.standing)
                stood = stood || it.elf.pose == Pose.CHEER
            }) { it.act == null }
            assertTrue(stood)
            // Each of its twenty or so steps ends on a whole frame.
            val walk = start / (46f * k)
            assertTrue("$took", took >= walk + work - 0.05f && took <= walk + work + 0.7f)
            assertTrue(sm.standing)
            // Whole (it started melting with the last slice: no snow falls).
            assertEquals(12f, sm.base.r, 1e-3f)
            assertEquals(8.5f, sm.mid.r, 1e-3f)
            assertEquals(6f, sm.head.r, 1e-3f)
            for (p in Snowman.Part.entries) if (p != Snowman.Part.SCARF) assertTrue("$p", sm.has(p))
            assertFalse(sm.has(Snowman.Part.SCARF))
        }
        // Started walking from where his round has him, it is about 19 s.
        val v = visit()
        v.runUntil { it.elf.x > 330f }
        v.stage(Act.SNOWMAN)
        v.step(frame)
        val took = v.runUntil(60f) { it.act == null }
        assertTrue("$took", took in 18f..20f)
    }

    @Test fun spotIs11PercentFromNearerSide() {
        val w = 1280f
        for ((x, near) in listOf(300f to -1, 600f to -1, 700f to 1, 1100f to 1)) {
            assertEquals(if (near < 0) 0.11f * w else w - 0.11f * w, Snowman.spotFor(w, x), 0.01f)
        }
        // Thomas on the left half: the left side's spot, toward the middle; on the right half, the right side's.
        for (right in listOf(false, true)) {
            val v = visit()
            if (right) v.runUntil { it.elf.x > 900f } else v.runUntil { it.elf.x > 300f }
            v.stage(Act.SNOWMAN)
            v.step(frame)
            val sm = v.snowman!!
            assertEquals(if (right) w - 140.8f else 140.8f, sm.x, 0.01f)
            assertEquals(if (right) -1 else 1, sm.toward)
            // Clear of the nap spot, a fifth in from the left, and of the taskbar's middle third.
            assertTrue(abs(sm.x - 0.2f * w) > 12f + 20f)
            assertTrue(sm.x < w / 3 || sm.x > 2 * w / 3)
            v.runUntil(60f) { it.act == null }
            assertEquals(if (right) w - 140.8f else 140.8f, sm.x, 0.01f)
        }
    }

    @Test fun spotOnNarrowScreen() {
        val w = 600f
        for (right in listOf(false, true)) {
            val v = visit(w)
            if (right) v.runUntil { it.elf.x > 400f } else v.runUntil { it.elf.x > 150f }
            v.stage(Act.SNOWMAN)
            v.step(frame)
            val sm = v.snowman!!
            assertEquals(if (right) w - 66f else 66f, sm.x, 0.01f)
            // Thomas and every ball stay on the screen, clear of its edges, the whole time.
            v.runUntil(60f, each = {
                assertTrue(it.elf.x >= 13f && it.elf.x <= w - 13f)
                if (sm.ballOut) assertTrue(sm.ballX - sm.ballR >= 0f && sm.ballX + sm.ballR <= w)
            }) { it.act == null }
            assertTrue(sm.standing)
            assertTrue(sm.x - sm.base.rx >= 0f && sm.x + sm.base.rx <= w)
        }
    }

    /**
     * A phone-shaped screen, 400 dp at 2.625 px a dp with tall sides: the spot 11% in from Thomas's nearer side, and he
     * and every ball stay inside the width, clear of its edges, the whole time.
     */
    @Test fun spotOnPhoneShapedScreen() {
        val density = 2.625f
        val k = density / 1.5f
        val w = 400f * density
        val climb = 2100f
        for (right in listOf(false, true)) {
            val v = Visit(w, climb, side(w, density), density, Fixed(0.99f)).apply { ground(climb - 52f * k) }
            if (right) v.runUntil { it.elf.x > 0.67f * w } else v.runUntil { it.elf.x > 0.25f * w }
            v.stage(Act.SNOWMAN)
            v.step(frame)
            val sm = v.snowman!!
            assertEquals(if (right) w - 0.11f * w else 0.11f * w, sm.x, 0.01f)
            v.runUntil(60f, each = {
                assertTrue(it.elf.x >= 13f * k && it.elf.x <= w - 13f * k)
                if (sm.ballOut) assertTrue(sm.ballX - sm.ballR * k >= 0f && sm.ballX + sm.ballR * k <= w)
            }) { it.act == null }
            assertTrue(sm.standing)
            assertTrue(sm.x - sm.base.rx * k >= 0f && sm.x + sm.base.rx * k <= w)
        }
    }

    @Test fun meltsOver1200sOnlyWhileMelting() {
        val sm = built()
        assertTrue(sm.standing)
        assertEquals(0f, sm.melt)
        // Not while it snows and Thomas visits: however long.
        repeat(2400) { sm.step(0.5f, melting = false) }
        assertEquals(0f, sm.melt)
        // Half way in ten minutes: radii at 75%, heights at 84% of those, widths 7% more.
        repeat(1200) { sm.step(0.5f, melting = true) }
        assertEquals(0.5f, sm.melt, 1e-3f)
        assertEquals(12f * 0.75f, sm.base.r, 1e-3f)
        assertEquals(12f * 0.75f * 0.84f, sm.base.ry, 1e-3f)
        assertEquals(12f * 0.75f * 1.07f, sm.base.rx, 1e-3f)
        // Its upper balls lean toward the middle (its toward is 1: to the right).
        assertTrue(sm.mid.cx > 0f && sm.head.cx > sm.mid.cx)
        assertTrue(sm.standing)
        // Gone at twenty minutes.
        repeat(1199) { sm.step(0.5f, melting = true) }
        assertFalse(sm.gone)
        repeat(2) { sm.step(0.5f, melting = true) }
        assertTrue(sm.gone)
        assertFalse(sm.standing)
        // A step after that changes nothing.
        sm.step(0.5f, melting = true)
        assertEquals(1f, sm.melt, 0f)

        // In a visit: it stands while snow falls, and melts while none does.
        val v = visit()
        v.snowFalling = true
        v.runUntil { it.elf.x > 300f }
        v.stage(Act.SNOWMAN)
        v.runUntil(60f) { it.act == Act.SNOWMAN }
        v.runUntil(60f) { it.act == null }
        val ours = v.snowman!!
        repeat((60f / frame).roundToInt()) { v.step(frame) }
        assertEquals(0f, ours.melt)
        v.snowFalling = false
        repeat((60f / frame).roundToInt()) { v.step(frame) }
        assertEquals(60f / 1200f, ours.melt, 1e-3f)
    }

    @Test fun groundMovesWhole() {
        val sm = built()
        assertEquals(ground, sm.footY, 0f)
        val shape = listOf(sm.base.cy, sm.mid.cy, sm.head.cy)
        // The taskbar hides: down 52 px at 260 a second, every ball with it.
        sm.ground(ground + 52f)
        var t = 0f
        var last = sm.footY
        while (sm.footY < ground + 52f) {
            sm.step(frame, melting = false)
            assertTrue(sm.footY - last <= 260f * frame + 1e-3f)
            assertEquals(shape, listOf(sm.base.cy, sm.mid.cy, sm.head.cy))
            last = sm.footY
            t += frame
            assertTrue(t < 1f)
        }
        assertEquals(52f / 260f, t, 2f * frame)
        // And up again at 180.
        sm.ground(ground)
        t = 0f
        while (sm.footY > ground) {
            sm.step(frame, melting = false)
            t += frame
            assertTrue(t < 1f)
        }
        assertEquals(52f / 180f, t, 2f * frame)

        // In a visit, it stands on the one ground with Thomas.
        val v = visit()
        v.runUntil { it.elf.x > 300f }
        v.stage(Act.SNOWMAN)
        v.runUntil(60f) { it.act == Act.SNOWMAN }
        v.runUntil(60f) { it.act == null }
        val ours = v.snowman!!
        v.ground(ground + 52f)
        v.runUntil(2f, each = { assertEquals(it.elf.groundY, ours.footY, 0f) }) { it.elf.groundY == ground + 52f }
    }

    @Test fun rollingTakes40PercentOfTheDrift() {
        val w = 1280f
        val field = SnowField(w, climbH, side(w, 1.5f), 1.5f, Random(5)).apply {
            ground(ground)
            fill()
        }
        val v = visit().apply { drift = field }
        v.runUntil { it.elf.x > 300f }
        v.stage(Act.SNOWMAN)
        v.runUntil(30f) { it.phase == Phase.ROLL1 }
        val before = field.drift.copyOf()
        val sm = v.snowman!!
        val d = sm.toward
        // It rolls from 130 px out to the spot, growing from 3 to 12 px: the snow under it, from half its radius ahead to
        // half its radius behind, once.
        v.runUntil(30f) { it.phase == Phase.BACK }
        val a = sm.x - d * 6f
        val b = sm.x + d * (130f + 1.5f)
        val lo = min(a, b)
        val hi = max(a, b)
        var taken = 0
        for (i in before.indices) {
            val m = i * SnowField.COLUMN + SnowField.COLUMN / 2
            // A column at either end may or may not be under it, by a frame's roll.
            if (abs(m - lo) < 2f || abs(m - hi) < 2f) continue
            if (m > lo && m < hi) {
                taken++
                assertEquals("column $i", 0.4f * before[i], field.drift[i], 1e-4f)
            } else {
                assertEquals("column $i", before[i], field.drift[i], 0f)
            }
        }
        assertTrue("$taken", taken >= 30)
        // The second ball rolls over snow the first took already: nothing more goes.
        val after = field.drift.copyOf()
        v.runUntil(30f) { it.phase == Phase.LIFT }
        for (i in after.indices) assertEquals("column $i", after[i], field.drift[i], 0f)
        // The snowman sinks into what is left by 0.6 of it.
        assertEquals(ground - 0.6f * field.depth(sm.x), sm.footY, 1e-4f)
    }
}
