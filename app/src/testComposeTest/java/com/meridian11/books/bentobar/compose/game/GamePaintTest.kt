package com.meridian11.books.bentobar.compose.game

import android.graphics.Bitmap
import android.graphics.Canvas
import com.meridian11.books.bentobar.game.Act
import com.meridian11.books.bentobar.game.Fate
import com.meridian11.books.bentobar.game.GamePaint
import com.meridian11.books.bentobar.game.GameRules
import com.meridian11.books.bentobar.game.GameSession
import com.meridian11.books.bentobar.game.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.lang.management.ManagementFactory

/**
 * The level's drawing makes nothing new from one frame to the next (docs/design/2.5/game.md, "Drawing"): the sky and the
 * terrain are kept as pictures until the size, the level or a cell changes, and a frame that draws the elves, the
 * sleigh with the hats of those home, the decorative snow and the sparkles, and moves the sparkles on, allocates no
 * object. A frame runs at the display's rate for as long as a round runs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37])
class GamePaintTest {
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    /** Level 1 won as its script wins it (Dig on Thomas on the snowy ledge, at step 63), some way in: elves home and about. */
    private fun session(): GameSession {
        val s = GameSession()
        s.goLevel(0)
        s.start()
        s.run(63)
        val thomas = s.round.elves[0]
        s.tap(thomas.x + 0.5f, thomas.y + 1 - GameRules.ELF_H / 2f, touch = false, still = false)
        assertEquals(Act.DIG, s.round.elves[0].act)
        // On as frames run it, with the sparkles of those who get home.
        var n = 0
        while (s.round.elves.count { it.fate == Fate.HOME && it.act == Act.GONE } < 3 && n < 3000) { s.tick(1.0 / 30, still = false); n++ }
        assertEquals(Job.DIG, s.job)
        return s
    }

    @Test fun aFrameAllocatesNothing() {
        val s = session()
        assertTrue("hats in the sleigh", s.round.elves.count { it.fate == Fate.HOME && it.act == Act.GONE } >= 3)
        assertTrue("elves about", s.round.elves.any { it.act != Act.GONE })
        val paint = GamePaint()
        val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        // Short frames, so the sparkles are still about at the end.
        val frame = { paint.draw(canvas, s, 1280f, 720f, false); s.effects.move(1f / 4000f, false) }
        // The pictures made, and the code warmed up.
        repeat(200) { frame() }
        // In windows of 100 frames: an object a frame makes is made in every window, where the JVM's own rare work (a
        // compilation's) lands in one of them.
        val id = Thread.currentThread().id
        val windows = List(5) {
            val before = threads.getThreadAllocatedBytes(id)
            repeat(FRAMES) { frame() }
            threads.getThreadAllocatedBytes(id) - before
        }
        assertTrue("sparkles about", s.effects.bits.isNotEmpty())
        assertEquals("bytes allocated by $FRAMES frames, the least of $windows", 0L, windows.min())
    }

    private companion object {
        const val FRAMES = 100
    }
}
