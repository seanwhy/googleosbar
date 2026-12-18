package com.meridian11.books.bentobar.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The puffs and sparkles of the game's drawing (docs/design/2.5/game.md, "Drawing"): each lives its time and goes, the
 * rest fall on in their order, and "No animations" makes and keeps none. Moved each frame, in place.
 */
class GameEffectsTest {
    @Test fun spentBitsGoAndTheRestMoveOnInOrder() {
        val e = GameEffects()
        // A ring where a job was given (0.45 s), then the sparkles of one who got home (0.9 s).
        e.take(listOf(Event(Event.Kind.JOB, 0, 10, 20)), still = false)
        e.take(listOf(Event(Event.Kind.HOME, 1, 30, 40)), still = false)
        assertEquals(13, e.bits.size)
        assertTrue(e.bits[0].ring)
        val sparkles = e.bits.drop(1)
        val x = sparkles.map { it.x }
        val vx = sparkles.map { it.vx }
        e.move(0.5f, still = false)
        assertEquals("the ring spent, the sparkles in their order", sparkles, e.bits)
        for (i in sparkles.indices) assertEquals(x[i] + vx[i] * 0.5f, e.bits[i].x, 1e-4f)
        e.move(0.5f, still = false)
        assertTrue(e.bits.isEmpty())

        e.take(listOf(Event(Event.Kind.HOME, 1, 30, 40)), still = false)
        e.move(0.1f, still = true)
        assertTrue("no animations: none kept", e.bits.isEmpty())
        e.take(listOf(Event(Event.Kind.HOME, 1, 30, 40)), still = true)
        assertTrue("and none made", e.bits.isEmpty())
    }
}
