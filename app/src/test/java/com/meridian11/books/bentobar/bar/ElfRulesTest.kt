package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.Elf.Pose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Thomas's round (docs/design/2.4/holiday.md, "The pure rules"): in from the left, up the right side, a wave, down,
 * across, up the left side, a nap a fifth of the way in, and round again; down from a side and ready for Santa when his
 * visit ends; down or up to a ground that moves. Lengths and speeds are the board's, drawn for 1.5 px per dp, times
 * density / 1.5.
 */
class ElfRulesTest {
    private val width = 2560f
    private val climbH = 1500f
    private val ground = climbH - 84f
    private val frame = 1f / 30f

    private fun elf(density: Float = 1.5f) = Elf(width, climbH, density).apply { ground(ground) }

    private fun Elf.run(seconds: Float, each: (Elf) -> Unit = {}) =
        repeat((seconds / frame).roundToInt()) { step(frame); each(this) }

    /** Steps until [until] holds, at most [most] seconds; the seconds it took. */
    private fun Elf.runUntil(most: Float = 900f, until: (Elf) -> Boolean): Float {
        var t = 0f
        while (!until(this)) {
            assertTrue("not within $most s", t < most)
            step(frame)
            t += frame
        }
        return t
    }

    @Test fun walksInThenClimbsTheRightSide() {
        for (density in listOf(1.5f, 2f)) {
            val k = density / 1.5f
            val e = elf(density)
            assertEquals(Pose.WALK, e.pose)
            assertEquals(1, e.facing)
            assertTrue(e.x < 0f) // in from the left, off screen
            assertEquals(ground, e.y, 0f)
            val walk = (width - 13f * k - e.x) / (46f * k)
            e.run(walk - 0.2f)
            assertEquals(Pose.WALK, e.pose)
            assertEquals(0f, e.lift)
            e.run(0.3f)
            assertEquals(Pose.CLIMB, e.pose)
            assertEquals(width - 13f * k, e.x, 0.01f)
            assertEquals(1, e.facing)
            assertTrue(e.lift > 0f)
            // Up at 28 px a second (times k).
            val lift = e.lift
            e.run(1f)
            assertEquals(28f * k, e.lift - lift, 0.01f)
        }
    }

    @Test fun climbsTheRightSideToFortyTwoPercentThenWavesAndSlides() {
        val e = elf()
        e.runUntil { it.pose == Pose.WAVE }
        // Feet at 42% of the side's height, counted from its top, as on the board.
        assertEquals(0.42f * climbH, e.y, 0.01f)
        assertEquals(1, e.facing) // to the wall
        val waved = e.runUntil { it.pose != Pose.WAVE }
        assertEquals(2.4f, waved, 0.05f)
        assertEquals(Pose.SLIDE, e.pose)
        val slid = e.runUntil { it.pose != Pose.SLIDE }
        assertEquals((ground - 0.42f * climbH) / 150f, slid, 0.05f)
        assertEquals(ground, e.y, 0f)
    }

    @Test fun theLeftSideTakesHimToThirtyPercent() {
        val e = elf()
        e.runUntil { it.pose == Pose.CLIMB && it.x < width / 2 }
        assertEquals(13f, e.x, 0.01f)
        assertEquals(-1, e.facing)
        e.runUntil { it.pose == Pose.WAVE }
        assertEquals(0.30f * climbH, e.y, 0.01f)
        assertEquals(-1, e.facing)
    }

    @Test fun napSpotIsAFifthIn() {
        val e = elf()
        e.runUntil { it.pose == Pose.SIT }
        assertEquals(0.2f * width, e.x, 0.01f)
        assertEquals(ground, e.y, 0f)
        assertFalse(e.napping)
        e.runUntil(5f) { it.pose == Pose.NAP }
        assertTrue(e.napping)
        val napped = e.runUntil { it.pose != Pose.NAP }
        assertEquals(6f, napped, 0.05f)
        assertEquals(0.2f * width, e.x, 0.01f)
        // Then up, and round again.
        assertEquals(Pose.STAND, e.pose)
        e.runUntil(5f) { it.pose == Pose.WALK }
        assertEquals(1, e.facing)
    }

    /**
     * Sent home, he gets ready for Santa's sleigh (2.5): down from a side first, and then he waits where he is. Where he
     * goes and when he is gone is the visit's ([Visit]): a bare Elf never leaves by himself.
     */
    @Test fun goHomeComesDownAndWaits() {
        // On the ground: ready at once, and he stays where he is.
        val walking = elf()
        walking.run(3f)
        val x = walking.x
        walking.goHome()
        walking.step(frame)
        assertTrue(walking.ready)
        assertEquals(Pose.STAND, walking.pose)
        walking.run(30f)
        assertEquals(x, walking.x, 0f)
        assertFalse(walking.gone)

        // Up the right side: down at 150 px a second first, facing his side.
        val k = 1f
        val up = elf()
        up.runUntil { it.pose == Pose.CLIMB }
        up.run(3f)
        assertTrue(up.lift > 0f)
        up.goHome()
        up.step(frame)
        assertEquals(Pose.SLIDE, up.pose)
        assertEquals(1, up.facing)
        assertFalse(up.ready)
        val down = up.runUntil(30f) { it.ready }
        assertEquals(up.lift, 0f)
        assertEquals(84f * k / (150f * k), down, 2f * frame)
        up.run(10f)
        assertEquals(Pose.STAND, up.pose)
        assertEquals(width - 13f, up.x, 0.01f)
        assertFalse(up.gone)
        assertFalse(up.napping)

        // Sent home twice is once.
        up.goHome()
        assertTrue(up.ready)
    }

    @Test fun goHomeFromANapStandsUpForHalfASecond() {
        val e = elf()
        e.runUntil { it.pose == Pose.NAP }
        e.goHome()
        val stood = e.runUntil(5f) { it.ready }
        assertEquals(0.5f, stood, 2f * frame)
        assertEquals(Pose.STAND, e.pose)
        assertFalse(e.napping)
        assertEquals(0.2f * width, e.x, 0.01f)
    }

    /** The shovel's scoop (acts.md, "Pose keyframes"): his front arm, the handle and his lean, eased between them. */
    @Test fun shovelKeyframes() {
        val s = elf().shovel
        val keys = listOf(
            floatArrayOf(0f, 1.0f, 0.9f, 0.1f),
            floatArrayOf(0.35f, 1.1f, 0.95f, 0.12f),
            floatArrayOf(0.55f, 1.6f, 1.35f, 0.06f),
            floatArrayOf(0.8f, 2.9f, 3.55f, 0f),
            floatArrayOf(1f, 1.0f, 0.9f, 0.1f),
        )
        for (key in keys) {
            s.pose(key[0])
            assertEquals(key[0], s.at, 0f)
            assertEquals(key[1], s.front, 1e-5f)
            assertEquals(key[2], s.handle, 1e-5f)
            assertEquals(key[3], s.lean, 1e-5f)
            // The hand at the front arm's end; the blade's tip 19 px on along the handle, the grip 8 back.
            assertEquals(3.2f + 9f * sin(key[1]), s.handX, 1e-4f)
            assertEquals(-19.5f + 9f * cos(key[1]), s.handY, 1e-4f)
            assertEquals(s.handX + 19f * sin(key[2]), s.bladeX, 1e-4f)
            assertEquals(s.handY + 19f * cos(key[2]), s.bladeY, 1e-4f)
            assertEquals(s.handX - 8f * sin(key[2]), s.gripX, 1e-4f)
            assertEquals(s.handY - 8f * cos(key[2]), s.gripY, 1e-4f)
        }
        // Half way from one key to the next is half way between them: the ease is symmetric.
        s.pose(0.175f)
        assertEquals(1.05f, s.front, 1e-5f)
        s.pose(0.675f)
        assertEquals(2.25f, s.front, 1e-5f)
        // While he pushes, the blade's tip skims the ground some 20 to 26 px ahead of his feet.
        s.pose(0f)
        assertTrue(s.bladeX in 20f..27f)
        assertTrue(abs(s.bladeY) < 4f)
    }

    /** The "!" over his head when a reindeer comes: it pops in to 1.25 at 0.16 s and settles at 1 by 0.3 s. */
    @Test fun bubblePopsIn() {
        val v = Visit(1280f, 528f, 217.6f, 1.5f, kotlin.random.Random(1)).apply { ground(476f) }
        repeat(300) { v.step(frame) }
        v.stage(Act.DEER)
        val e = v.elf
        var most = 0f
        var at = -1f
        while (e.pose != Pose.RUN) {
            v.step(frame)
            if (e.bubble >= 0f) {
                if (e.bubbleScale > most) {
                    most = e.bubbleScale
                    at = e.bubble
                }
                if (e.bubble >= 0.3f) assertEquals(1f, e.bubbleScale, 1e-5f)
                // The startle: up to 3.5 px over 0.3 s, then still.
                assertTrue(e.startle in 0f..3.5f)
                if (e.bubble >= 0.3f) assertEquals(0f, e.startle, 1e-4f)
            }
        }
        assertEquals(1.25f, most, 0.06f)
        assertEquals(0.16f, at, frame)
        assertEquals(-1f, e.bubble)
        assertEquals(0f, e.bubbleScale, 0f)
    }

    @Test fun groundMovesHeDropsToIt() {
        val e = elf()
        e.run(2f)
        assertEquals(0f, e.lift)
        assertEquals(ground, e.y, 0f)
        // The taskbar hid: down to the screen's bottom at 260 px a second, sliding meanwhile.
        e.ground(ground + 100f)
        e.step(frame)
        assertEquals(Pose.SLIDE, e.pose)
        assertTrue(e.y > ground && e.y < ground + 100f)
        val down = e.runUntil(5f) { it.y == ground + 100f }
        assertTrue(down <= 100f / 260f + 0.05f)
        e.step(frame)
        assertEquals(Pose.WALK, e.pose)
        // It came back: up again at 180.
        e.ground(ground)
        e.step(frame)
        assertEquals(Pose.SLIDE, e.pose)
        val up = e.runUntil(5f) { it.y == ground }
        assertTrue(up <= 100f / 180f + 0.05f)
        assertTrue(up > 100f / 260f)
    }

    @Test fun onTheWallHeHoldsOnThenSlidesToTheNewGround() {
        val e = elf()
        e.runUntil { it.pose == Pose.WAVE }
        val y = e.y
        e.ground(ground + 100f)
        e.run(1f)
        assertEquals(Pose.WAVE, e.pose)
        assertEquals(y, e.y, 0.01f)
        e.runUntil { it.pose == Pose.WALK }
        assertEquals(ground + 100f, e.y, 0f)
        assertEquals(0f, e.lift)
    }

    @Test fun neverAboveTheClimbHeight() {
        // A tall screen at two densities, and one so short that the left climb's 30% would put his hat above the top.
        for ((density, h) in listOf(1.5f to climbH, 2f to climbH, 1.5f to 120f)) {
            val k = density / 1.5f
            val e = Elf(width, h, density).apply { ground(h - 20f) }
            // The left side's 30% is the highest his feet go, and his hat (47 px at k = 1) stays below the sides' top.
            val highest = maxOf(0.3f * h, 47f * k)
            var top = Float.MAX_VALUE
            e.run(900f) {
                assertTrue("y=${it.y}", it.y >= highest - 0.01f)
                assertTrue("y=${it.y}", it.y - 47f * k >= -0.01f)
                assertTrue(it.lift >= 0f)
                top = minOf(top, it.y)
            }
            assertEquals(highest, top, 0.01f)
        }
    }

    @Test fun aLongGapDoesNotSkipHisRound() {
        val e = elf()
        e.run(1f)
        val x = e.x
        e.step(120f)
        assertTrue(e.x - x <= 46f * 0.5f + 0.01f)
    }

    /** Debug builds stage him asleep: at the nap spot now, the whole nap ahead, then up and round again. */
    @Test fun napNowNapsAtTheNapSpot() {
        val e = elf()
        e.run(3f)
        e.napNow()
        assertTrue(e.napping)
        assertEquals(0.2f * width, e.x, 0.01f)
        assertEquals(ground, e.y, 0f)
        // Six seconds, to a frame or two: the pose changes on the frame after the nap's time is up.
        val napped = e.runUntil { it.pose != Pose.NAP }
        assertEquals(6f, napped, 0.1f)
        assertEquals(Pose.STAND, e.pose)
        // Sent home, he is not put back to sleep.
        e.goHome()
        e.napNow()
        assertFalse(e.napping)
    }
}
