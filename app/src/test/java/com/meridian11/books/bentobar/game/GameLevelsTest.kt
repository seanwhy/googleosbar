package com.meridian11.books.bentobar.game

import com.meridian11.books.bentobar.game.GameRules.STEPS_PER_SECOND
import com.meridian11.books.bentobar.game.GameRules.assign
import com.meridian11.books.bentobar.game.GameRules.endRound
import com.meridian11.books.bentobar.game.GameRules.newRound
import com.meridian11.books.bentobar.game.GameRules.status
import com.meridian11.books.bentobar.game.GameRules.step
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The eight levels played through (docs/design/2.5/game.md, "The eight levels"). Each has a scripted player that gives
 * jobs the way a person would, by where the elves are, before every step: the design's own player, move for move, with
 * its quirks kept (an id of 0 counts as nothing yet, as it did there, so level 2 gets a second builder). What it gave
 * and when, and how the round ended (its last step, who is home and out, the jobs left, every cell and every elf), are
 * the design prototype's own results, so the rules here play those levels cell for cell as the prototype does.
 */
class GameLevelsTest {
    /** A job given at a step, to an elf. */
    private data class Given(val step: Int, val id: Int, val job: Job)

    private data class Idle(val outcome: Outcome, val step: Int, val out: Int, val cells: Int)

    private data class Expected(
        val level: Int, val outcome: Outcome, val early: Boolean, val step: Int, val home: Int, val out: Int,
        val left: Map<Job, Int>, val cells: Int, val version: Int, val boxes: Int,
        val given: List<Given>, val elves: List<String>, val idle: Idle,
    )

    /** What the prototype's player did and how each round ended there. */
    private val expected = listOf(
        Expected(
            level = 1, outcome = Outcome.WON, early = false, step = 826, home = 10, out = 0,
            left = mapOf(Job.DIG to 2), cells = 1312484806, version = 7, boxes = 0,
            given = listOf(Given(63, 0, Job.DIG)),
            elves = listOf(
                "0,136,79,1,gone,home,,", "1,136,79,1,gone,home,,", "2,136,79,1,gone,home,,", "3,136,79,1,gone,home,,",
                "4,136,79,1,gone,home,,", "5,136,79,1,gone,home,,", "6,136,79,1,gone,home,,", "7,136,79,1,gone,home,,",
                "8,136,79,1,gone,home,,", "9,136,79,1,gone,home,,",
            ),
            idle = Idle(Outcome.RUNNING, step = 7200, out = 0, cells = 1642092800),
        ),
        Expected(
            level = 2, outcome = Outcome.WON, early = false, step = 844, home = 10, out = 0,
            left = mapOf(Job.BUILD to 2), cells = -1688375616, version = 7, boxes = 6,
            given = listOf(Given(274, 0, Job.BUILD), Given(319, 1, Job.BUILD)),
            elves = listOf(
                "0,140,73,1,gone,home,,", "1,140,73,1,gone,home,,", "2,140,73,1,gone,home,,", "3,140,73,1,gone,home,,",
                "4,140,73,1,gone,home,,", "5,140,73,1,gone,home,,", "6,140,73,1,gone,home,,", "7,140,73,1,gone,home,,",
                "8,140,73,1,gone,home,,", "9,140,73,1,gone,home,,",
            ),
            idle = Idle(Outcome.RUNNING, step = 7200, out = 0, cells = 350170816),
        ),
        Expected(
            level = 3, outcome = Outcome.WON, early = false, step = 1005, home = 10, out = 0,
            left = mapOf(), cells = -1546816000, version = 1, boxes = 0,
            given = listOf(
                Given(85, 0, Job.GLIDE), Given(135, 1, Job.GLIDE), Given(185, 2, Job.GLIDE), Given(235, 3, Job.GLIDE),
                Given(285, 4, Job.GLIDE), Given(335, 5, Job.GLIDE), Given(385, 6, Job.GLIDE), Given(435, 7, Job.GLIDE),
                Given(485, 8, Job.GLIDE), Given(535, 9, Job.GLIDE),
            ),
            elves = listOf(
                "0,132,79,1,gone,home,,g", "1,132,79,1,gone,home,,g", "2,132,79,1,gone,home,,g", "3,132,79,1,gone,home,,g",
                "4,132,79,1,gone,home,,g", "5,132,79,1,gone,home,,g", "6,132,79,1,gone,home,,g", "7,132,79,1,gone,home,,g",
                "8,132,79,1,gone,home,,g", "9,132,79,1,gone,home,,g",
            ),
            idle = Idle(Outcome.LOST, step = 741, out = 10, cells = -1546816000),
        ),
        Expected(
            level = 4, outcome = Outcome.WON, early = false, step = 1157, home = 10, out = 0,
            left = mapOf(Job.CLIMB to 2, Job.DIG to 1), cells = 2078918656, version = 25, boxes = 0,
            given = listOf(Given(44, 0, Job.CLIMB), Given(194, 1, Job.CLIMB), Given(369, 1, Job.DIG)),
            elves = listOf(
                "0,136,79,1,gone,home,c,", "1,136,79,1,gone,home,c,", "2,136,79,1,gone,home,,", "3,136,79,1,gone,home,,",
                "4,136,79,1,gone,home,,", "5,136,79,1,gone,home,,", "6,136,79,1,gone,home,,", "7,136,79,1,gone,home,,",
                "8,136,79,1,gone,home,,", "9,136,79,1,gone,home,,",
            ),
            idle = Idle(Outcome.RUNNING, step = 7200, out = 0, cells = 792202752),
        ),
        Expected(
            level = 5, outcome = Outcome.WON, early = false, step = 809, home = 10, out = 0,
            left = mapOf(Job.STOP to 2, Job.BUILD to 1), cells = 409111552, version = 13, boxes = 12,
            given = listOf(Given(78, 1, Job.STOP), Given(164, 0, Job.BUILD), Given(236, 0, Job.BUILD), Given(377, 1, Job.STOP)),
            elves = listOf(
                "0,136,59,1,gone,home,,", "1,136,59,1,gone,home,,", "2,136,59,1,gone,home,,", "3,136,59,1,gone,home,,",
                "4,136,59,1,gone,home,,", "5,136,59,1,gone,home,,", "6,136,59,1,gone,home,,", "7,136,59,1,gone,home,,",
                "8,136,59,1,gone,home,,", "9,136,59,1,gone,home,,",
            ),
            idle = Idle(Outcome.LOST, step = 573, out = 10, cells = -1380578304),
        ),
        Expected(
            level = 6, outcome = Outcome.WON, early = true, step = 1835, home = 6, out = 0,
            left = mapOf(), cells = 1014705024, version = 1, boxes = 0,
            given = listOf(
                Given(44, 0, Job.CLIMB), Given(104, 1, Job.CLIMB), Given(164, 2, Job.CLIMB), Given(212, 0, Job.GLIDE),
                Given(224, 3, Job.CLIMB), Given(272, 1, Job.GLIDE), Given(284, 4, Job.CLIMB), Given(332, 2, Job.GLIDE),
                Given(344, 5, Job.CLIMB), Given(392, 3, Job.GLIDE), Given(452, 4, Job.GLIDE), Given(512, 5, Job.GLIDE),
            ),
            elves = listOf(
                "0,128,79,1,gone,home,c,g", "1,128,79,1,gone,home,c,g", "2,128,79,1,gone,home,c,g", "3,128,79,1,gone,home,c,g",
                "4,128,79,1,gone,home,c,g", "5,128,79,1,gone,home,c,g", "6,61,79,1,walk,-,,", "7,41,79,1,walk,-,,",
            ),
            idle = Idle(Outcome.RUNNING, step = 7200, out = 0, cells = 1014705024),
        ),
        Expected(
            level = 7, outcome = Outcome.WON, early = false, step = 1111, home = 9, out = 1,
            left = mapOf(Job.STOP to 2, Job.BUILD to 1, Job.DIG to 1), cells = 1822531340, version = 25, boxes = 12,
            given = listOf(
                Given(55, 0, Job.DIG), Given(298, 0, Job.BUILD), Given(298, 2, Job.STOP), Given(370, 0, Job.BUILD),
                Given(487, 2, Job.STOP),
            ),
            elves = listOf(
                "0,140,47,1,gone,home,,", "1,82,90,1,gone,out,,", "2,140,47,1,gone,home,,", "3,140,47,1,gone,home,,",
                "4,140,47,1,gone,home,,", "5,140,47,1,gone,home,,", "6,140,47,1,gone,home,,", "7,140,47,1,gone,home,,",
                "8,140,47,1,gone,home,,", "9,140,47,1,gone,home,,",
            ),
            idle = Idle(Outcome.RUNNING, step = 7200, out = 0, cells = 1655088640),
        ),
        Expected(
            level = 8, outcome = Outcome.WON, early = false, step = 1321, home = 12, out = 0,
            left = mapOf(Job.CLIMB to 1, Job.GLIDE to 1, Job.STOP to 2, Job.BUILD to 1, Job.DIG to 1), cells = -574960906, version = 35, boxes = 6,
            given = listOf(
                Given(44, 0, Job.DIG), Given(106, 0, Job.GLIDE), Given(208, 1, Job.STOP), Given(573, 0, Job.BUILD),
                Given(674, 1, Job.STOP), Given(726, 0, Job.CLIMB), Given(885, 0, Job.DIG),
            ),
            elves = listOf(
                "0,140,79,1,gone,home,c,g", "1,140,79,1,gone,home,,", "2,140,79,1,gone,home,,", "3,140,79,1,gone,home,,",
                "4,140,79,1,gone,home,,", "5,140,79,1,gone,home,,", "6,140,79,1,gone,home,,", "7,140,79,1,gone,home,,",
                "8,140,79,1,gone,home,,", "9,140,79,1,gone,home,,", "10,140,79,1,gone,home,,", "11,140,79,1,gone,home,,",
            ),
            idle = Idle(Outcome.RUNNING, step = 7200, out = 0, cells = 1700939136),
        ),
    )

    /** Where the player acts, in the levels whose way to win depends on it (the prototype's `AT`). */
    private val at = mapOf(2 to 92, 5 to 54, 7 to 74, 8 to 88)

    /** What a player remembers (the prototype's `S`). */
    private class Script(val at: Int) {
        var dug: Int? = null
        var built: Int? = null
        var climber: Int? = null
        var b1: Int? = null
        var b2: Int? = null
        var stop: Int? = null
        var stopped = false
        var go = false
        var glider: Int? = null
        var cut = false
        var homeSeen: Int? = null
        var lastHome: Int? = null
        val given = ArrayList<Given>()
    }

    /** The truth of a number there: nothing and 0 are false. */
    private val Int?.yes: Boolean get() = this != null && this != 0

    private fun give(r: Round, s: Script, e: Elf, job: Job): Boolean {
        val taken = assign(r, e.id, job)
        if (taken) s.given += Given(r.step, e.id, job)
        return taken
    }

    /** One player per level, called before every step. */
    private val players: List<(Round, Script) -> Unit> = listOf(
        // 1: one digger on the ledge
        { r, s ->
            if (!s.dug.yes) {
                val e = r.elves.find { it.act == Act.WALK && it.y == 51 && it.x > 30 && it.x < 90 }
                if (e != null && give(r, s, e, Job.DIG)) s.dug = e.id
            }
        },
        // 2: a builder some way before the ice step (x 104)
        { r, s ->
            if (!s.built.yes) {
                val e = r.elves.find { it.act == Act.WALK && it.y == 79 && it.dir > 0 && it.x >= s.at && it.x <= s.at }
                if (e != null && give(r, s, e, Job.BUILD)) s.built = e.id
            }
        },
        // 3: a glider for every elf on the cliff
        { r, s -> for (e in r.elves) if (e.act == Act.WALK && e.y == 23 && !e.glider && e.x > 30) give(r, s, e, Job.GLIDE) },
        // 4: one climber; dig when it walks on top of the wall
        { r, s ->
            if (!s.climber.yes) {
                val e = r.elves.find { it.act == Act.WALK && it.y == 79 && it.x < 70 }
                if (e != null && give(r, s, e, Job.CLIMB)) s.climber = e.id
            }
            val c = r.elves.find { it.id == s.climber }
            if (c != null && !s.cut && c.act == Act.WALK && c.y < 70 && c.x >= 80 && c.x <= 83) {
                if (give(r, s, c, Job.DIG)) s.cut = true
            }
        },
        // 5: Thomas builds twice from the edge; elf 2 stops behind him; let it go when the bridge is done
        { r, s ->
            val t = r.elves.getOrNull(0)
            val two = r.elves.getOrNull(1)
            if (t != null && !s.b1.yes && t.act == Act.WALK && t.y == 59 && t.x >= s.at) {
                if (give(r, s, t, Job.BUILD)) s.b1 = r.step
            }
            if (two != null && !s.stopped && two.act == Act.WALK && two.y == 59 && t != null && t.x - two.x >= 8) {
                if (give(r, s, two, Job.STOP)) s.stopped = true
            }
            if (s.b1.yes && !s.b2.yes && t!!.act == Act.SHRUG) {
                if (give(r, s, t, Job.BUILD)) s.b2 = r.step
            }
            if (s.b2.yes && !s.go && t!!.act == Act.WALK && t.x >= 100 && t.y == 59) {
                if (give(r, s, two!!, Job.STOP)) s.go = true
            }
        },
        // 6: climb and glide for everyone
        { r, s ->
            for (e in r.elves) {
                if (e.act == Act.WALK && e.y == 79 && !e.climber) give(r, s, e, Job.CLIMB)
                if (e.act == Act.CLIMB && !e.glider) give(r, s, e, Job.GLIDE)
            }
        },
        // 7: dig on the hill; the digger builds twice at the edge; the next elf down stops; let it go when across
        { r, s ->
            if (!s.dug.yes) {
                val e = r.elves.find { it.act == Act.WALK && it.y == 23 && it.x > 20 && it.x < 60 }
                if (e != null && give(r, s, e, Job.DIG)) s.dug = e.id
            }
            val b = r.elves.find { it.id == s.dug }
            if (b != null && !s.b1.yes && b.act == Act.WALK && b.y == 47 && b.dir > 0 && b.x >= s.at) {
                if (give(r, s, b, Job.BUILD)) s.b1 = 1
            }
            if (s.b1.yes && !s.stop.yes) {
                val e = r.elves.find { it !== b && it.act == Act.WALK && it.y == 47 && it.x < b!!.x - 8 }
                if (e != null && give(r, s, e, Job.STOP)) s.stop = e.id
            }
            if (s.b1.yes && !s.b2.yes && b!!.act == Act.SHRUG) {
                if (give(r, s, b, Job.BUILD)) s.b2 = 1
            }
            if (s.b2.yes && s.stop != null && !s.go && b!!.act == Act.WALK && b.x >= 112) {
                if (give(r, s, r.elves.first { it.id == s.stop }, Job.STOP)) s.go = true
            }
        },
        // 8: dig the shelf; the first elf on the ledge glides ahead; the next stops; the glider builds up to the ledge;
        // let go; climb and dig the last wall
        { r, s ->
            if (!s.dug.yes) {
                val e = r.elves.find { it.act == Act.WALK && it.y == 21 && it.x > 10 && it.x < 40 }
                if (e != null && give(r, s, e, Job.DIG)) s.dug = e.id
            }
            val ledge = r.elves.filter { it.act == Act.WALK && it.y == 43 }
            if (s.glider == null && ledge.isNotEmpty()) {
                val e = ledge[0]
                if (give(r, s, e, Job.GLIDE)) s.glider = e.id
            }
            if (s.glider != null && s.stop == null) {
                val e = ledge.find { it.id != s.glider && it.x >= 52 }
                if (e != null && give(r, s, e, Job.STOP)) s.stop = e.id
            }
            val g = r.elves.find { it.id == s.glider }
            if (g != null && !s.built.yes && g.act == Act.WALK && g.y == 79 && g.dir < 0 && g.x <= s.at) {
                if (give(r, s, g, Job.BUILD)) s.built = r.step
            }
            if (s.built.yes && !s.go && r.step - s.built!! > 100) {
                if (give(r, s, r.elves.first { it.id == s.stop }, Job.STOP)) s.go = true
            }
            if (s.go && s.climber == null) {
                val e = r.elves.find { it.act == Act.WALK && it.y == 79 && it.dir > 0 && it.x > 90 && it.x < 110 }
                if (e != null && give(r, s, e, Job.CLIMB)) s.climber = e.id
            }
            val c = r.elves.find { it.id == s.climber }
            if (c != null && !s.cut && c.act == Act.WALK && c.y < 70 && c.x >= 116 && c.x <= 119) {
                if (give(r, s, c, Job.DIG)) s.cut = true
            }
        },
    )

    private data class Played(val round: Round, val script: Script)

    /** A level played for at most 240 s, as the design's player plays it; [idle] gives no job at all. */
    private fun play(level: Int, acting: Int? = null, idle: Boolean = false): Played {
        val r = newRound(Levels.all[level - 1])
        val s = Script(acting ?: at[level] ?: 0)
        while (r.outcome == Outcome.RUNNING && r.step < STEPS_PER_SECOND * 240) {
            if (!idle) players[level - 1](r, s)
            step(r)
            r.events.clear()
            val st = status(r)
            // What a person would do: Let them all go home, once enough are home, none is still to drop and nobody
            // came home for 30 s.
            if (!idle && r.home >= r.need && st.waiting == 0 && r.step - (s.lastHome ?: 0) > STEPS_PER_SECOND * 30) endRound(r)
            if (r.home != s.homeSeen) {
                s.homeSeen = r.home
                s.lastHome = r.step
            }
        }
        return Played(r, s)
    }

    private fun digest(cells: ByteArray): Int {
        var h = 0
        for (v in cells) h = h * 31 + v
        return h
    }

    private fun line(e: Elf): String {
        val fate = when (e.fate) {
            Fate.NONE -> "-"
            Fate.HOME -> "home"
            Fate.OUT -> "out"
        }
        return listOf(e.id, e.x, e.y, e.dir, e.act.name.lowercase(), fate, if (e.climber) "c" else "", if (e.glider) "g" else "")
            .joinToString(",")
    }

    @Test fun everyLevelWonByItsScript() {
        assertEquals(expected.map { it.level }, Levels.all.map { it.number })
        for (x in expected) {
            val (r, s) = play(x.level)
            val name = "level ${x.level}"
            assertEquals(name, x.given, s.given)
            assertEquals(name, Outcome.WON, r.outcome)
            assertEquals(name, x.outcome, r.outcome)
            assertEquals(name, x.early, r.early)
            assertEquals(name, x.step, r.step)
            assertEquals(name, x.home, r.home)
            assertEquals(name, x.out, r.out)
            assertEquals(name, Job.entries.associateWith { x.left[it] ?: 0 }, Job.entries.associateWith { r.left(it) })
            assertEquals(name, x.cells, digest(r.cells))
            assertEquals(name, x.version, r.version)
            assertEquals(name, x.boxes, r.boxes.size)
            assertEquals(name, x.elves, r.elves.map(::line))
        }
    }

    @Test fun noLevelWonWithoutJobs() {
        for (x in expected) {
            val r = play(x.level, idle = true).round
            val name = "level ${x.level}"
            assertNotEquals(name, Outcome.WON, r.outcome)
            assertEquals(name, 0, r.home)
            assertEquals(name, x.idle.outcome, r.outcome)
            assertEquals(name, x.idle.step, r.step)
            assertEquals(name, x.idle.out, r.out)
            assertEquals(name, x.idle.cells, digest(r.cells))
        }
    }

    @Test fun sameMovesSameCells() {
        for (level in 1..Levels.all.size) {
            val (a, s) = play(level)
            val (b, t) = play(level)
            val name = "level $level"
            assertEquals(name, s.given, t.given)
            assertEquals(name, a.step, b.step)
            assertEquals(name, a.home, b.home)
            assertArrayEquals(name, a.cells, b.cells)
            assertEquals(name, a.boxes, b.boxes)
            assertEquals(name, a.elves.map(::line), b.elves.map(::line))
            assertEquals(name, a.elves.map { listOf(it.px, it.py, it.mv, it.rate, it.t, it.n, it.fall) },
                b.elves.map { listOf(it.px, it.py, it.mv, it.rate, it.t, it.n, it.fall) })
        }
    }

    @Test fun theKeyClickWinsAcrossItsMeasuredWindow() {
        // game.md's table: the cells in which the key click still wins, measured on the prototype.
        val windows = mapOf(2 to 84..99, 5 to 50..59, 7 to 72..81, 8 to 80..89)
        for ((level, window) in windows) {
            val around = at.getValue(level).let { it - 30..it + 30 }
            val wins = around.filter { play(level, acting = it).round.outcome == Outcome.WON }
            assertEquals("level $level", window.toList(), wins)
        }
        assertTrue(windows.keys == at.keys)
    }
}
