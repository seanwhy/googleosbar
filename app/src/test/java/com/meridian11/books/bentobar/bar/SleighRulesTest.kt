package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.Sleigh.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Santa's sleigh (docs/design/2.5/acts.md, "2 · Santa takes him home"): down the side farther from Thomas, along the
 * band to where he waits, and up the other side; the team always on screen at the stop, and nothing of it above the
 * band in the middle of the screen. The board's px times density / 1.5.
 */
class SleighRulesTest {
    private val frame = 1f / 30f

    private fun side(w: Float, density: Float) = min(w * 0.17f, 300f * density)

    private fun Sleigh.toStop(ground: Float) {
        var t = 0f
        while (!stopped) {
            advance(frame, ground)
            t += frame
            assertTrue("not stopped", t < 30f)
        }
    }

    private fun Sleigh.toGone(ground: Float) {
        var t = 0f
        while (!gone) {
            advance(frame, ground)
            t += frame
            assertTrue("not gone", t < 30f)
        }
    }

    /** The team at the stop and that its whole length is on the screen; the seat where Thomas hops in. */
    private fun checkStop(w: Float, density: Float, x: Float) {
        val k = density / 1.5f
        val ground = 476f * k
        val s = Sleigh(w, side(w, density), density, x, ground)
        val far = if (x < w / 2) 1 else -1
        assertEquals(far, s.from)
        assertEquals(-far, s.heading)
        val d = s.heading
        // Heading right its middle stops within [34, W - 128], heading left within [128, W - 34].
        val lo = if (d > 0) 34f * k else 128f * k
        val hi = if (d > 0) w - 128f * k else w - 34f * k
        assertTrue("${s.stopX} at $x", s.stopX >= lo - 0.01f && s.stopX <= hi + 0.01f)
        // It meets him where he stands, if the team fits there; else he walks to the seat.
        val want = x - d * 9f * k
        assertEquals(max(lo, min(hi, want)), s.stopX, 0.01f)
        assertEquals(s.stopX + d * 9f * k, s.seatX, 0.01f)
        if (want in lo..hi) assertEquals(x, s.seatX, 0.01f)

        s.toStop(ground)
        assertEquals(Mode.STOPPED, s.mode)
        // On the band, runners 3 px over the ground, the near reindeer 54 px ahead and the lead 100.
        assertEquals(s.stopX, s.body.x, 0.01f)
        assertEquals(ground - 3f * k, s.body.y, 0.01f)
        assertEquals(s.stopX + d * 54f * k, s.near.x, 0.01f)
        assertEquals(s.stopX + d * 100f * k, s.lead.x, 0.01f)
        for (p in listOf(s.body, s.near, s.lead)) {
            assertEquals(0f, p.tilt, 1e-4f)
            assertTrue(!p.air)
        }
        // From the sleigh's back, 30 px behind its middle, to the lead's nose, 124 ahead: all of it on the screen.
        val back = s.stopX - d * 30f * k
        val front = s.stopX + d * 124f * k
        assertTrue("$back..$front on $w", min(back, front) >= 0f && max(back, front) <= w)
    }

    @Test fun stopClampsTeamOnScreen() {
        for (density in listOf(1.5f, 2f)) {
            val k = density / 1.5f
            val w = 1280f
            for (x in listOf(0f, 13f * k, 60f, 200f, 500f, 639f, 640f, 900f, 1200f, w - 13f * k, w)) checkStop(w, density, x)
        }
    }

    @Test fun narrowScreenStopsOnScreen() {
        val w = 600f
        var x = 0f
        while (x <= w) {
            checkStop(w, 1.5f, x)
            x += 25f
        }
        // And it leaves the way it was heading, up the other side, and is gone above the top.
        for (at in listOf(13f, 150f, 300f, 450f, 587f)) {
            val s = Sleigh(w, side(w, 1.5f), 1.5f, at, 476f)
            s.toStop(476f)
            s.leave()
            var last = s.body.x
            var lastY = s.body.y
            while (!s.gone) {
                s.advance(frame, 476f)
                if (s.gone) break
                assertTrue((s.body.x - last) * s.heading >= -0.01f)
                last = s.body.x
                lastY = s.body.y
            }
            assertTrue(lastY < 0f)
        }
    }

    /**
     * A phone-shaped screen, 400 dp at 2.625 px a dp with tall sides: wherever Thomas waits, the team stops wholly on it,
     * comes down to the ground there and leaves the way it was heading, up the other side and out of sight above the top.
     */
    @Test fun phoneShapedStopsOnScreen() {
        val density = 2.625f
        val k = density / 1.5f
        val w = 400f * density
        val ground = 2100f - 52f * k
        var x = 0f
        while (x <= w) {
            checkStop(w, density, x)
            x += 25f
        }
        for (at in listOf(13f * k, 0.25f * w, 0.5f * w, 0.75f * w, w - 13f * k)) {
            val s = Sleigh(w, side(w, density), density, at, ground)
            s.toStop(ground)
            assertEquals(ground - 3f * k, s.body.y, 0.01f)
            val back = s.stopX - s.heading * 30f * k
            val front = s.stopX + s.heading * 124f * k
            assertTrue("$back..$front on $w", min(back, front) >= 0f && max(back, front) <= w)
            s.leave()
            var last = s.body.x
            var lastY = s.body.y
            while (!s.gone) {
                s.advance(frame, ground)
                if (s.gone) break
                assertTrue((s.body.x - last) * s.heading >= -0.01f)
                last = s.body.x
                lastY = s.body.y
            }
            assertTrue(lastY < 0f)
        }
    }

    @Test fun tallestPointStaysInBand() {
        // The board's 528 px high screen at three widths, and a tall one at 2 px per dp.
        val screens = listOf(Triple(960f, 528f, 1.5f), Triple(1280f, 528f, 1.5f), Triple(1920f, 528f, 1.5f), Triple(2560f, 1500f, 2f))
        for ((w, h, density) in screens) {
            val k = density / 1.5f
            val ground = h - 52f * k
            val side = side(w, density)
            var highest = 0f
            for (x in listOf(20f, 0.3f * w, 0.5f * w, 0.7f * w, w - 20f)) {
                val s = Sleigh(w, side, density, x, ground)
                val look = {
                    for (p in listOf(s.body, s.near, s.lead)) {
                        if (p.x > side && p.x < w - side) highest = max(highest, ground - p.y)
                    }
                }
                // Small steps, so the tallest point between two frames is not missed.
                while (!s.stopped) {
                    s.advance(1f / 240f, ground)
                    look()
                }
                s.leave()
                while (!s.gone) {
                    s.advance(1f / 240f, ground)
                    look()
                }
            }
            // On the board's height it comes into the middle within 9 px of the ground...
            if (h == 528f) assertTrue("$w: $highest", highest <= 9f * k)
            // ...and anywhere Santa's hat, 58 px over the runners, stays under the band's top, 84 px over the ground.
            assertTrue("$w x $h: $highest", highest + 58f * k <= 84f * k)
        }
    }

    @Test fun groundMovesMidSwoop() {
        val w = 1280f
        val top = 476f
        val low = 528f
        val s = Sleigh(w, side(w, 1.5f), 1.5f, 900f, top)
        val fly = max(300f, w / 3.2f)
        while (s.body.y < 150f) s.advance(frame, top)
        assertEquals(Mode.IN, s.mode)
        // The taskbar hides mid-swoop: the path follows the eased ground at 260 px a second, with no jump.
        var g = top
        var x = s.body.x
        var y = s.body.y
        while (!s.stopped) {
            g = min(low, g + 260f * frame)
            s.advance(frame, g)
            assertTrue(hypot(s.body.x - x, s.body.y - y) <= (fly + 260f) * frame + 1f)
            x = s.body.x
            y = s.body.y
        }
        assertEquals(low, g, 0f)
        assertEquals(s.stopX, s.body.x, 0.01f)
        assertEquals(low - 3f, s.body.y, 0.01f)
        // Stopped, it stays at its stop as the ground comes back up at 180 px a second.
        while (g > top) {
            g = max(top, g - 180f * frame)
            s.advance(frame, g)
            assertEquals(s.stopX, s.body.x, 0.01f)
            assertEquals(g - 3f, s.body.y, 0.01f)
        }
        // On its way out, a ground that moves again is followed too.
        s.leave()
        val out = max(420f, w / 2.6f)
        x = s.body.x
        y = s.body.y
        var t = 0f
        while (!s.gone) {
            g = if (t > 0.5f) min(low, g + 260f * frame) else g
            s.advance(frame, g)
            if (!s.gone) assertTrue(abs(s.body.x - x) + abs(s.body.y - y) <= 2f * (out + 260f) * frame + 1f)
            x = s.body.x
            y = s.body.y
            t += frame
            assertTrue(t < 10f)
        }
    }

    @Test fun speedsInAndOut() {
        val w = 1280f
        val s = Sleigh(w, side(w, 1.5f), 1.5f, 640f, 476f)
        // In at max(300, W / 3.2) px a second, braking within 110 px of the stop, never under 14.
        val fly = max(300f, w / 3.2f)
        var x = s.body.x
        var y = s.body.y
        s.advance(frame, 476f)
        assertEquals(fly * frame, hypot(s.body.x - x, s.body.y - y), 1f)
        s.toStop(476f)
        // Out, it speeds up to max(420, W / 2.6) over 0.9 s.
        s.leave()
        assertEquals(Mode.OUT, s.mode)
        val out = max(420f, w / 2.6f)
        repeat(60) { s.advance(frame, 476f) }
        x = s.body.x
        y = s.body.y
        s.advance(frame, 476f)
        assertEquals(out * frame, hypot(s.body.x - x, s.body.y - y), 1f)
        s.toGone(476f)
    }
}
