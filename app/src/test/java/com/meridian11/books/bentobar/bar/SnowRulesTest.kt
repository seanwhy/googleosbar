package com.meridian11.books.bentobar.bar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Snow down the sides and snow in the bar (docs/design/2.4/holiday.md, "The pure rules"): where flakes fall, how
 * many, the drift they build on the ground and how it goes again. Seeded, so every run is the same.
 */
class SnowRulesTest {
    // A Googlebook-sized screen at 1.5 px per dp, the board's: the layer's frame starts under the status bar.
    private val density = 1.5f
    private val width = 2560f
    private val height = 1500f
    private val side = min(width * 0.17f, 300f * density)
    /** Above a 56 dp taskbar. */
    private val ground = height - 56f * density
    private val frame = 1f / 30f

    private fun field(amount: SnowField.Amount = SnowField.Amount.STEADY) =
        SnowField(width, height, side, density, Random(7)).apply { amount(amount); ground(ground) }

    private fun SnowField.run(seconds: Float, each: (SnowField) -> Unit = {}) =
        repeat((seconds / frame).roundToInt()) { step(frame); each(this) }

    @Test fun flakesSpawnOnlyInTheSides() {
        val f = field()
        f.run(10f)
        assertTrue(f.flakes.isNotEmpty())
        for (flake in f.flakes) assertTrue("x=${flake.x}", flake.x < side || flake.x > width - side)
        // Both sides have theirs.
        assertTrue(f.flakes.any { it.x < side })
        assertTrue(f.flakes.any { it.x > width - side })
    }

    @Test fun flakesFadeBeforeASideWindowsInnerEdge() {
        val f = field(SnowField.Amount.HEAVY)
        f.run(20f) { s ->
            for (flake in s.flakes) {
                val fromEdge = min(flake.x, width - flake.x)
                // Within 36 px of the inner edge (the board's, at 1.5 px per dp) a flake is fading out.
                if (fromEdge > side - 36f * density / 1.5f) assertTrue(flake.alpha < 1f)
                assertTrue(flake.alpha in 0f..1f)
            }
        }
    }

    @Test fun rateAndCapFollowTheAmount() {
        // A second of snow, none landed yet: about the rate.
        val steady = field().apply { run(1f) }
        assertTrue("${steady.flakes.size}", steady.flakes.size in 28..32)
        val light = field(SnowField.Amount.LIGHT).apply { run(1f) }
        assertTrue("${light.flakes.size}", light.flakes.size in 10..12)

        // Never more in flight than the amount's cap.
        var most = 0
        field(SnowField.Amount.HEAVY).run(60f) { most = maxOf(most, it.flakes.size) }
        assertTrue("$most", most <= 300)
        assertEquals(300, most)
        most = 0
        field(SnowField.Amount.LIGHT).run(60f) { most = maxOf(most, it.flakes.size) }
        assertTrue("$most", most <= 50)
    }

    @Test fun driftNeverPassesItsCap() {
        val f = field(SnowField.Amount.HEAVY)
        f.run(120f) { s -> for (h in s.drift) assertTrue("$h", h <= 12f * density + 1e-3f) }
        assertTrue(f.hasDrift)
        // It piles up at the sides, where the snow falls.
        assertTrue(f.drift.first() > 4f * density)
        assertTrue(f.drift.last() > 4f * density)
    }

    @Test fun driftMeltsWhenSnowStops() {
        val f = field(SnowField.Amount.HEAVY)
        f.run(60f)
        assertTrue(f.hasDrift)
        f.falling = false
        // Slowly, as the board has it: a full drift (12 dp) melts in twenty minutes, so ten minutes on some is left.
        f.run(600f)
        assertTrue(f.hasDrift)
        f.run(601f)
        assertFalse(f.hasDrift)
    }

    @Test fun driftGoesQuicklyWhenSettleIsOff() {
        // Settle switched off: 0.9 px a second at 1.5 px per dp, whether it still snows or not.
        val quick = 12f * density / (0.9f * density / 1.5f) + 1f
        for (stillFalling in listOf(true, false)) {
            val f = field(SnowField.Amount.HEAVY)
            f.run(60f)
            assertTrue(f.hasDrift)
            f.settle = false
            f.falling = stillFalling
            // Not at once: halfway, some is left; then gone.
            f.run(quick / 2)
            assertTrue(f.hasDrift)
            f.run(quick / 2)
            assertFalse(f.hasDrift)
            // Snow that still falls settles no more.
            if (stillFalling) assertTrue(f.flakes.isNotEmpty())
            f.run(30f)
            assertFalse(f.hasDrift)
        }
    }

    @Test fun groundMovesDropsTheDrift() {
        val f = field(SnowField.Amount.HEAVY)
        f.run(60f)
        assertTrue(f.hasDrift)
        // The same ground again changes nothing.
        f.ground(ground)
        assertTrue(f.hasDrift)
        assertTrue(f.puffs.isEmpty())

        // The taskbar hid: the drift falls away in puffs, and none hangs where the taskbar was.
        f.ground(height)
        assertEquals(height, f.groundY)
        for (h in f.drift) assertEquals(0f, h)
        assertFalse(f.hasDrift)
        assertTrue(f.puffs.isNotEmpty())
        val puffsFrom = f.puffs.minOf { it.y }
        assertTrue(puffsFrom < ground)
        f.run(0.2f)
        assertTrue(f.puffs.all { it.alpha in 0f..1f })
        // The puffs go within a second, and the drift settles anew on the new edge.
        f.run(1f)
        assertTrue(f.puffs.isEmpty())
        f.run(30f)
        assertTrue(f.hasDrift)
    }

    @Test fun sweepClearsLeftToRight() {
        val f = field(SnowField.Amount.HEAVY)
        f.run(60f)
        f.falling = false
        val right = f.drift.size - 1
        assertTrue(f.drift[0] > 1f && f.drift[right] > 1f)
        f.sweep()
        f.run(0.3f)
        // The front is at width * 1.1 * 0.3 = 845 px: cleared behind it, untouched ahead.
        for (i in 0 until (800f / 4f).toInt()) assertEquals("column $i", 0f, f.drift[i])
        assertTrue(f.drift[right] > 1f)
        assertTrue(f.puffs.isNotEmpty())
        f.run(0.7f)
        for (h in f.drift) assertEquals(0f, h)
        assertFalse(f.hasDrift)
    }

    @Test fun idleOnceEverythingIsGone() {
        val f = field()
        assertFalse(f.idle) // snowing, even before the first flake
        f.run(30f)
        assertFalse(f.idle)
        f.falling = false
        assertFalse(f.idle) // flakes in flight, a drift
        f.run(5f)
        assertFalse(f.idle)
        f.run(60f)
        assertTrue(f.flakes.isEmpty())
        assertFalse(f.idle) // the drift is still melting
        f.run(1200f)
        assertTrue(f.puffs.isEmpty())
        assertFalse(f.hasDrift)
        assertTrue(f.idle)
    }

    @Test fun aLongGapCountsAsHalfASecond() {
        // Frames that stopped while the layer was hidden: the snow comes back as it was, not a minute on.
        val f = field()
        f.run(5f)
        val before = f.flakes.map { it.y }
        f.step(60f)
        val after = f.flakes.map { it.y }
        assertTrue(after.isNotEmpty())
        assertTrue(after.zip(before).all { (a, b) -> a - b < 200f })
    }

    @Test fun aSlowFrameMeltsAsMuchAsManyQuickOnes() {
        // A drift alone steps at 2 frames a second: it melts at the same pace.
        val built = field(SnowField.Amount.HEAVY).apply { run(60f) }.drift.max()
        val quick = field(SnowField.Amount.HEAVY).apply { run(60f); falling = false; settle = false; run(2f) }
        val slow = field(SnowField.Amount.HEAVY).apply { run(60f); falling = false; settle = false; repeat(4) { step(0.5f) } }
        assertTrue(quick.drift.max() < built - 1f)
        assertEquals(quick.drift.max(), slow.drift.max(), 0.05f)
    }

    /** The drift as Thomas's acts see it (2.5's `Drift`): how deep it is at a point, and a stretch of it taken up. */
    @Test fun driftDepthAndTake() {
        val f = field()
        f.fill()
        val before = f.drift.copyOf()
        // The depth at x is its column's: 4 px wide, the first from 0.
        assertEquals(before[0], f.depth(0f), 0f)
        assertEquals(before[25], f.depth(101.9f), 0f)
        assertEquals(before[26], f.depth(104f), 0f)
        // Off the screen, the nearest column's.
        assertEquals(before[0], f.depth(-30f), 0f)
        assertEquals(before[before.size - 1], f.depth(width + 30f), 0f)

        // Each column whose middle (i * 4 + 2) lies in [from, to) keeps a share; the rest is taken, and counted.
        val took = f.take(100f, 122f, 0.15f)
        var sum = 0f
        for (i in before.indices) {
            val inside = i in 25..29 // middles 102 to 118; 122 is the end, left out
            assertEquals("column $i", if (inside) 0.15f * before[i] else before[i], f.drift[i], 1e-5f)
            if (inside) sum += 0.85f * before[i]
        }
        assertEquals(sum, took, 1e-3f)
        // Either way round, and nothing past the ends.
        var again = 0f
        for (i in 25..29) again += 0.85f * f.drift[i]
        assertEquals(again, f.take(122f, 100f, 0.15f), 1e-4f)
        assertEquals(0f, f.take(-50f, -10f, 0f), 0f)
        assertEquals(0f, f.take(width + 10f, width + 50f, 0f), 0f)
    }

    @Test fun barSnowDriftsDownThroughTheStrip() {
        val d = 2f
        val w = 300f * d
        val h = 32f * d
        val snow = BarSnow(w, h, d, Random(7))
        val n = snow.flakes.size
        assertTrue(n >= 2)
        repeat(600) {
            val ys = snow.flakes.map { it.y }
            snow.step(frame)
            assertEquals(n, snow.flakes.size)
            for ((i, f) in snow.flakes.withIndex()) {
                assertTrue(f.x >= -f.r && f.x <= w + f.r)
                assertTrue(f.alpha in 0.55f..0.85f)
                assertFalse(f.star)
                val fell = f.y - ys[i]
                // About 12 dp a second, unless it just came round to the top again.
                if (fell > 0f) assertTrue("$fell", fell / frame in 10f * d - 0.01f..14f * d + 0.01f)
                else assertTrue(f.y <= 0f)
            }
        }
    }

    /** Debug builds stage a full drift: every column as tall as it may be, at once. */
    @Test fun fillMakesAFullDrift() {
        val f = field()
        assertFalse(f.hasDrift)
        f.fill()
        assertTrue(f.hasDrift)
        val most = SnowField.DRIFT_DP * density
        assertTrue(f.drift.all { it > 0.2f * most && it <= most + 0.001f })
        assertTrue(f.drift.maxOrNull()!! > 0.9f * most)
        // It snows on it and it stays; it would melt like any other once the snow stops.
        f.run(2f)
        assertTrue(f.hasDrift)
    }
}
