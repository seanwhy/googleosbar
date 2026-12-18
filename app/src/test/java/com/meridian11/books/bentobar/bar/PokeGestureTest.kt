package com.meridian11.books.bentobar.bar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A press on Thomas's own window (2.5.1): a click is down and up within the touch slop and before the long-press time, a
 * mouse's click and a finger's tap alike; anything else comes to nothing. The slop here is 12 px, the long press 400 ms.
 */
class PokeGestureTest {
    private fun gesture() = PokeGesture(slop = 12f, longPressMs = 400)

    @Test fun downAndUpInPlaceIsAClick() {
        val g = gesture()
        g.down(100f, 200f, at = 1_000, primary = true)
        assertTrue(g.up(100f, 200f, at = 1_080))
    }

    @Test fun aLittleMoveWithinTheSlopIsStillAClick() {
        val g = gesture()
        g.down(100f, 200f, at = 0, primary = true)
        g.move(108f, 195f, at = 40)
        assertTrue(g.up(111f, 211f, at = 90))
    }

    @Test fun aDragIsNone() {
        val g = gesture()
        g.down(100f, 200f, at = 0, primary = true)
        g.move(113f, 200f, at = 40)
        // Back where it started: a drag that came back is still no click.
        g.move(100f, 200f, at = 80)
        assertFalse(g.up(100f, 200f, at = 120))
        // Let go past the slop with no move in between.
        g.down(100f, 200f, at = 1_000, primary = true)
        assertFalse(g.up(100f, 213f, at = 1_050))
    }

    @Test fun aHoldIsNone() {
        val g = gesture()
        g.down(100f, 200f, at = 0, primary = true)
        assertFalse("let go at the long-press time", g.up(100f, 200f, at = 400))
        g.down(100f, 200f, at = 1_000, primary = true)
        g.move(101f, 200f, at = 1_450)
        assertFalse("held still past it", g.up(101f, 200f, at = 1_460))
        g.down(100f, 200f, at = 2_000, primary = true)
        assertTrue("just before it", g.up(100f, 200f, at = 2_399))
    }

    @Test fun theMousesOtherButtonsAreNone() {
        val g = gesture()
        g.down(100f, 200f, at = 0, primary = false)
        assertFalse(g.up(100f, 200f, at = 50))
    }

    @Test fun aSecondFingerOrACancelIsNone() {
        val g = gesture()
        g.down(100f, 200f, at = 0, primary = true)
        g.cancel()
        assertFalse(g.up(100f, 200f, at = 50))
        assertFalse(g.armed)
    }

    @Test fun anUpWithNoDownIsNone() {
        val g = gesture()
        assertFalse(g.up(100f, 200f, at = 50))
        // And one click is one: a second up after it is nothing.
        g.down(100f, 200f, at = 100, primary = true)
        assertTrue(g.up(100f, 200f, at = 150))
        assertFalse(g.up(100f, 200f, at = 160))
    }
}
