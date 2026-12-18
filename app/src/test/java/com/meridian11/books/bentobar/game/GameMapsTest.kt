package com.meridian11.books.bentobar.game

import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.game.GameRules.DAZE_FALL
import com.meridian11.books.bentobar.game.GameRules.H
import com.meridian11.books.bentobar.game.GameRules.newRound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The eight levels as data (docs/design/2.5/game.md, "The eight levels"): their maps, numbers and texts. */
class GameMapsTest {
    @Test fun every45x80OneChimneyOneSleigh() {
        assertEquals(8, Levels.all.size)
        for (lv in Levels.all) {
            val name = "level ${lv.number}"
            assertEquals(name, 45, lv.map.size)
            lv.map.forEach { assertEquals(name, 80, it.length) }
            val chars = lv.map.joinToString("")
            assertTrue(name, chars.all { it in ".#=CS" })
            assertEquals(name, 1, chars.count { it == 'C' })
            assertEquals(name, 1, chars.count { it == 'S' })
        }
    }

    @Test fun chimneyDropUnderDazeFall() {
        for (lv in Levels.all) {
            val r = newRound(lv)
            val name = "level ${lv.number}"
            val c = r.chimney
            assertEquals(Cell.AIR, r.cell(c.x, c.y))
            val ground = (c.y + 1 until H).first { r.cell(c.x, it) != Cell.AIR }
            val drop = ground - 1 - c.y
            assertTrue("$name drops $drop cells", drop < DAZE_FALL)
            // The sleigh stands on the ground under its marker.
            assertTrue(name, r.cell(r.sleigh.x, r.sleigh.y + 1) != Cell.AIR)
            assertEquals(name, Cell.AIR, r.cell(r.sleigh.x, r.sleigh.y))
        }
    }

    @Test fun levelsAsInTheSpec() {
        data class Row(val elves: Int, val need: Int, val every: Int, val jobs: Map<Job, Int>)
        val table = listOf(
            Row(10, 6, 45, mapOf(Job.DIG to 3)),
            Row(10, 6, 45, mapOf(Job.BUILD to 4)),
            Row(10, 6, 50, mapOf(Job.GLIDE to 10)),
            Row(10, 7, 45, mapOf(Job.CLIMB to 4, Job.DIG to 2)),
            Row(10, 7, 40, mapOf(Job.STOP to 2, Job.BUILD to 3)),
            Row(8, 5, 60, mapOf(Job.CLIMB to 6, Job.GLIDE to 6)),
            Row(10, 7, 45, mapOf(Job.STOP to 2, Job.BUILD to 3, Job.DIG to 2)),
            Row(12, 9, 40, mapOf(Job.CLIMB to 2, Job.GLIDE to 2, Job.STOP to 2, Job.BUILD to 2, Job.DIG to 3)),
        )
        assertEquals(table, Levels.all.map { Row(it.elves, it.need, it.every, it.jobs.filterValues { n -> n > 0 }) })
        assertEquals((1..8).toList(), Levels.all.map { it.number })
        val names = listOf(R.string.game_level_1, R.string.game_level_2, R.string.game_level_3, R.string.game_level_4,
            R.string.game_level_5, R.string.game_level_6, R.string.game_level_7, R.string.game_level_8)
        val tips = listOf(R.string.game_tip_1, R.string.game_tip_2, R.string.game_tip_3, R.string.game_tip_4,
            R.string.game_tip_5, R.string.game_tip_6, R.string.game_tip_7, R.string.game_tip_8)
        assertEquals(names, Levels.all.map { it.nameRes })
        assertEquals(tips, Levels.all.map { it.tipRes })
        // A round starts with the level's jobs, and none of a job the level doesn't give.
        for (lv in Levels.all) {
            val r = newRound(lv)
            Job.entries.forEach { assertEquals("level ${lv.number} $it", lv.jobs[it] ?: 0, r.left(it)) }
        }
    }
}
