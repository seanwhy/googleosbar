package com.meridian11.books.bentobar.game

import com.meridian11.books.bentobar.game.GameRules.BOX_H
import com.meridian11.books.bentobar.game.GameRules.BOX_W
import com.meridian11.books.bentobar.game.GameRules.BUILD_BOXES
import com.meridian11.books.bentobar.game.GameRules.BUILD_EVERY
import com.meridian11.books.bentobar.game.GameRules.CLIMB_EVERY
import com.meridian11.books.bentobar.game.GameRules.DAZE_STEPS
import com.meridian11.books.bentobar.game.GameRules.DIG_EVERY
import com.meridian11.books.bentobar.game.GameRules.ELF_H
import com.meridian11.books.bentobar.game.GameRules.H
import com.meridian11.books.bentobar.game.GameRules.HOME_STEPS
import com.meridian11.books.bentobar.game.GameRules.RELEASE_FIRST
import com.meridian11.books.bentobar.game.GameRules.SHRUG_STEPS
import com.meridian11.books.bentobar.game.GameRules.W
import com.meridian11.books.bentobar.game.GameRules.assign
import com.meridian11.books.bentobar.game.GameRules.endRound
import com.meridian11.books.bentobar.game.GameRules.newRound
import com.meridian11.books.bentobar.game.GameRules.pick
import com.meridian11.books.bentobar.game.GameRules.refuses
import com.meridian11.books.bentobar.game.GameRules.status
import com.meridian11.books.bentobar.game.GameRules.step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The game's rules (docs/design/2.5/game.md, "The rules"), one test per rule, on small levels drawn for the test the way
 * the real ones are drawn: 45 rows of 80 characters, each 2 x 2 cells. A few cells are then set one by one where a rule
 * turns on a single cell (a rise of 1, 2 or 3). Positions are cells: x from the left, y the row of an elf's feet.
 */
class GameRulesTest {
    /** A level's map from shapes, as the design's tool draws them. */
    private class Grid {
        val rows = Array(45) { CharArray(80) { '.' } }
        fun rect(c0: Int, r0: Int, c1: Int, r1: Int, ch: Char) {
            for (r in r0..r1) for (c in c0..c1) rows[r][c] = ch
        }
        fun put(c: Int, r: Int, ch: Char) { rows[r][c] = ch }
    }

    private val plenty = Job.entries.associateWith { 5 }

    private fun level(elves: Int = 1, need: Int = 1, every: Int = 45, jobs: Map<Job, Int> = plenty, draw: Grid.() -> Unit) =
        Level(0, 0, 0, elves, need, every, jobs, Grid().apply(draw).rows.map { String(it) })

    /** An ice floor with its top at row 80, the chimney over x 10 (feet at 75), the sleigh far out of reach. */
    private fun Grid.flat() {
        rect(0, 40, 79, 44, '=')
        put(5, 37, 'C')
        put(75, 2, 'S')
    }

    private fun Round.run(steps: Int) = repeat(steps) { step(this) }

    /** Steps until [what] holds, at most [most] steps; the steps it took. */
    private fun Round.until(most: Int = 5000, what: () -> Boolean): Int {
        var n = 0
        while (!what()) {
            assertTrue("not within $most steps", n < most)
            step(this)
            n++
        }
        return n
    }

    private fun Round.fill(x0: Int, y0: Int, x1: Int, y1: Int, v: Int) {
        for (y in y0..y1) for (x in x0..x1) cells[y * W + x] = v.toByte()
    }

    /** Thomas, once he has landed and walks. */
    private fun Round.walking(): Elf {
        until { elves.isNotEmpty() && elves[0].act == Act.WALK }
        return elves[0]
    }

    /** Thomas, the step he has walked onto [x]: his next move is [GameRules.WALK_EVERY] steps away. */
    private fun Round.walkTo(x: Int): Elf {
        val e = walking()
        until { e.x == x }
        return e
    }

    private fun Round.saw(kind: Event.Kind, id: Int = 0) = events.any { it.kind == kind && it.id == id }

    // One step

    @Test fun theFirstElfDropsAtStepTwentyThenOneEveryNSteps() {
        val r = newRound(level(elves = 3, every = 10) { flat() })
        assertEquals(Spot(10, 75), r.chimney)
        assertEquals(Spot(150, 5), r.sleigh)
        r.run(RELEASE_FIRST)
        assertEquals(0, r.elves.size)
        r.run(1)
        assertEquals(1, r.released)
        val thomas = r.elves[0]
        assertEquals(0, thomas.id)
        assertEquals(1, thomas.dir)
        assertEquals(Act.FALL, thomas.act)
        assertEquals(10, thomas.x)
        assertEquals(76, thomas.y) // it came at the chimney's mouth and fell a cell in the same step
        assertTrue(r.saw(Event.Kind.DROP))
        r.run(9)
        assertEquals(1, r.elves.size)
        r.run(1)
        assertEquals(2, r.elves.size)
        r.run(10)
        assertEquals(3, r.elves.size)
        r.run(100)
        assertEquals(3, r.elves.size)
        assertEquals(3, r.released)
    }

    @Test fun theRoundIsOverWhenEveryElfIsGone() {
        // Home: won with home >= need.
        val r = newRound(level { flat(); put(75, 2, '.'); put(30, 39, 'S') })
        r.until { r.elves.isNotEmpty() && r.elves[0].act == Act.GONE }
        assertEquals(Outcome.WON, r.outcome)
        assertFalse(r.early)
        val at = r.step
        r.run(10)
        assertEquals(at, r.step) // an ended round takes no more steps
        // Too few home: not enough.
        val two = newRound(level(elves = 1, need = 2) { flat(); put(75, 2, '.'); put(30, 39, 'S') })
        two.until { two.outcome != Outcome.RUNNING }
        assertEquals(Outcome.LOST, two.outcome)
        assertEquals(1, two.home)
    }

    // Walk

    @Test fun walksOneCellEveryThreeSteps() {
        val r = newRound(level { flat() })
        val t = r.walking()
        assertTrue(r.saw(Event.Kind.LAND)) // down 4 cells from the chimney
        assertEquals(79, t.y)
        val x = t.x
        r.run(30)
        assertEquals(x + 10, t.x)
        assertEquals(79, t.y)
        assertEquals(1, t.dir)
        assertEquals(Act.WALK, t.act)
    }

    @Test fun walksUpARiseOfOneOrTwo() {
        val r = newRound(level { flat() })
        r.fill(20, 79, W - 1, 79, Cell.SNOW) // a rise of 1 at x 20
        r.fill(30, 77, W - 1, 78, Cell.SNOW) // and of 2 more at x 30
        val t = r.walkTo(20)
        assertEquals(78, t.y)
        r.until { t.x == 30 }
        assertEquals(76, t.y)
        assertEquals(Act.WALK, t.act)
    }

    @Test fun aRiseOfThreeIsAWall() {
        val r = newRound(level { flat() })
        r.fill(30, 77, W - 1, 79, Cell.SNOW)
        val t = r.walking()
        r.until { t.dir == -1 }
        assertEquals(29, t.x)
        assertEquals(79, t.y)
        assertEquals(Act.WALK, t.act)
        // A climber climbs it instead.
        val c = newRound(level { flat() })
        c.fill(30, 77, W - 1, 79, Cell.SNOW)
        val e = c.walking()
        assertTrue(assign(c, e.id, Job.CLIMB))
        c.until { e.act == Act.CLIMB }
        assertEquals(29, e.x)
        assertEquals(1, e.dir)
    }

    @Test fun walksDownADropOfUpToThree() {
        val r = newRound(level { flat() })
        r.fill(20, 80, W - 1, 82, Cell.AIR) // the ground 3 lower from x 20
        val t = r.walkTo(20)
        assertEquals(82, t.y)
        assertEquals(Act.WALK, t.act)
    }

    @Test fun aDropOfFourIsAFall() {
        val r = newRound(level { flat() })
        r.fill(20, 80, W - 1, 83, Cell.AIR) // the ground 4 lower from x 20
        val t = r.walkTo(20)
        assertEquals(79, t.y)
        assertEquals(Act.FALL, t.act)
        r.events.clear()
        r.until { t.act != Act.FALL }
        assertEquals(Act.WALK, t.act)
        assertEquals(83, t.y)
        assertTrue(r.saw(Event.Kind.LAND))
    }

    // Fall

    @Test fun fallsOneCellAStepAndADropOfThirtyDazes() {
        // The chimney's mouth at 21, the ground's top at 52: 30 cells down.
        val r = newRound(level { rect(0, 26, 79, 44, '='); put(5, 10, 'C'); put(75, 2, 'S') })
        r.run(RELEASE_FIRST + 1)
        val t = r.elves[0]
        for (k in 1..29) {
            assertEquals(21 + k, t.y)
            assertEquals(k, t.fall)
            r.run(1)
        }
        assertEquals(Act.DAZED, t.act)
        assertEquals(51, t.y)
        assertEquals(Fate.OUT, t.fate)
        assertEquals(1, r.out)
        assertTrue(r.saw(Event.Kind.DAZE))
        r.run(DAZE_STEPS - 1)
        assertEquals(Act.DAZED, t.act)
        assertEquals(Outcome.RUNNING, r.outcome)
        r.run(1)
        assertEquals(Act.GONE, t.act)
        assertEquals(Outcome.LOST, r.outcome)
    }

    @Test fun aDropOfTwentyNineWalksOn() {
        val r = newRound(level { rect(0, 26, 79, 44, '='); put(5, 10, 'C'); put(75, 2, 'S') })
        r.fill(10, 51, 10, 51, Cell.SNOW)
        val t = r.walking()
        assertEquals(10, t.x)
        assertEquals(50, t.y)
        assertEquals(Fate.NONE, t.fate)
        assertEquals(0, r.out)
    }

    @Test fun aGlidersSnowflakeOpensAfterEightCells() {
        // The chimney's mouth at 5 and the ground at 80: a fall of 74.
        val r = newRound(level { rect(0, 40, 79, 44, '='); put(5, 2, 'C'); put(75, 2, 'S') })
        r.run(RELEASE_FIRST + 1)
        val t = r.elves[0]
        assertTrue(assign(r, t.id, Job.GLIDE)) // in the air: a glider any time
        assertTrue(t.glider)
        r.until { t.fall == 8 }
        val y = t.y
        r.run(2)
        assertEquals(y, t.y)
        r.run(1)
        assertEquals(y + 1, t.y)
        r.run(3)
        assertEquals(y + 2, t.y)
        r.events.clear()
        r.until { t.act != Act.FALL }
        assertEquals(Act.WALK, t.act) // no snow pile, however far
        assertEquals(79, t.y)
        assertEquals(0, r.out)
        assertTrue(r.saw(Event.Kind.LAND))
    }

    // Climb

    @Test fun climbsOneCellEveryFourStepsAndOverTheTop() {
        val r = newRound(level { flat(); rect(15, 30, 16, 39, '#') }) // a wall x 30 to 33, its top at row 60
        val t = r.walking()
        assertTrue(assign(r, t.id, Job.CLIMB))
        assertTrue(t.climber)
        r.until { t.act == Act.CLIMB }
        assertEquals(29, t.x)
        assertEquals(79, t.y)
        r.run(CLIMB_EVERY - 1)
        assertEquals(79, t.y)
        r.run(1)
        assertEquals(78, t.y)
        r.run(CLIMB_EVERY)
        assertEquals(77, t.y)
        r.until { t.act != Act.CLIMB }
        assertEquals(Act.WALK, t.act)
        assertEquals(30, t.x)
        assertEquals(59, t.y) // on top of the wall
        assertTrue(t.climber) // for the rest of the round
    }

    @Test fun anOverhangMakesAClimberLetGo() {
        val r = newRound(level { flat(); rect(15, 30, 16, 39, '#') })
        r.fill(29, 65, 29, 65, Cell.SNOW) // over the climber's column
        val t = r.walking()
        assign(r, t.id, Job.CLIMB)
        r.until { t.act == Act.CLIMB }
        r.until { t.act != Act.CLIMB }
        assertEquals(Act.FALL, t.act)
        assertEquals(65 + ELF_H, t.y) // its head under the overhang
        assertEquals(-1, t.dir)
        r.until { t.act != Act.FALL }
        assertEquals(Act.WALK, t.act)
        assertEquals(79, t.y)
        assertEquals(-1, t.dir)
    }

    // The window's edges

    @Test fun theSidesAreWallsForWalkersAndClimbers() {
        val r = newRound(level { flat() })
        val t = r.walking()
        assign(r, t.id, Job.CLIMB)
        r.until { t.dir == -1 }
        assertEquals(W - 1, t.x)
        assertEquals(Act.WALK, t.act) // never climbs a side
        r.until { t.dir == 1 }
        assertEquals(0, t.x)
        assertEquals(Act.WALK, t.act)
    }

    @Test fun theTopEdgeIsACeilingForAClimber() {
        val r = newRound(level { flat(); rect(15, 0, 16, 39, '#') }) // a wall up to the top edge
        val t = r.walking()
        assign(r, t.id, Job.CLIMB)
        r.until { t.act == Act.CLIMB }
        r.until { t.act != Act.CLIMB }
        assertEquals(Act.FALL, t.act)
        assertEquals(ELF_H - 1, t.y) // its head at row 0
        assertEquals(-1, t.dir)
        r.until { t.act != Act.FALL }
        assertEquals(Act.DAZED, t.act) // 74 cells down
    }

    @Test fun theTopEdgeIsACeilingForABuilder() {
        // A ledge with its top at row 8; the chimney's mouth at row 1.
        val r = newRound(level { rect(0, 4, 79, 4, '#'); put(5, 0, 'C'); put(75, 44, 'S') })
        val t = r.walkTo(40)
        assertEquals(7, t.y)
        assertTrue(assign(r, t.id, Job.BUILD))
        r.run(BUILD_EVERY)
        assertEquals(Act.BUILD, t.act)
        assertEquals(43, t.x)
        assertEquals(5, t.y)
        r.events.clear()
        r.run(BUILD_EVERY)
        assertEquals(Act.WALK, t.act) // a step up would put its head above the top
        assertEquals(43, t.x)
        assertEquals(5, t.y)
        assertEquals(BUILD_BOXES - 2, t.n)
        assertTrue(r.saw(Event.Kind.BLOCKED))
    }

    @Test fun belowTheBottomIsDeepSnow() {
        val r = newRound(level { flat() })
        r.fill(30, 80, 33, H - 1, Cell.AIR) // a hole through the floor
        val t = r.walkTo(30)
        assertEquals(Act.FALL, t.act)
        r.until { t.act != Act.FALL }
        assertEquals(Act.GONE, t.act)
        assertEquals(Fate.OUT, t.fate)
        assertEquals(1, r.out)
        assertEquals(Event(Event.Kind.DEEP, 0, 30, H - 1), r.events.last())
        assertEquals(Outcome.LOST, r.outcome)
    }

    // Stop

    @Test fun aWalkerTurnsThreeCellsBeforeAStopper() {
        val r = newRound(level(elves = 2, every = 30) { flat() })
        val t = r.walkTo(50)
        assertTrue(assign(r, t.id, Job.STOP))
        assertEquals(Act.STOP, t.act)
        r.until { r.elves.size == 2 && r.elves[1].act == Act.WALK }
        val e = r.elves[1]
        var most = 0
        var turned = false
        repeat(1200) {
            r.run(1)
            most = maxOf(most, e.x)
            if (e.dir == -1) turned = true
        }
        assertEquals(50 - 1 - GameRules.STOP_REACH, most) // its next cell would be 3 from the stopper
        assertTrue(turned)
        assertEquals(50, t.x)
        assertEquals(Act.STOP, t.act)
    }

    @Test fun aStopperSixRowsAwayStopsNobody() {
        val r = newRound(level(elves = 2, every = 30) { flat() })
        r.until { r.elves.size == 2 && r.elves[1].act == Act.WALK }
        val (t, e) = r.elves
        r.fill(48, 74, 52, 74, Cell.SNOW) // a shelf, its top 6 rows above the floor's
        t.x = 50; t.y = 73; t.act = Act.STOP
        r.until { e.x == 55 }
        // Five rows apart, it would have turned.
        val near = newRound(level(elves = 2, every = 30) { flat() })
        near.until { near.elves.size == 2 && near.elves[1].act == Act.WALK }
        val (t2, e2) = near.elves
        near.fill(48, 75, 52, 75, Cell.SNOW)
        t2.x = 50; t2.y = 74; t2.act = Act.STOP
        near.run(300)
        assertTrue(e2.x <= 46)
    }

    @Test fun lettingAStopperGoGivesTheStopBack() {
        val r = newRound(level(jobs = mapOf(Job.STOP to 1)) { flat() })
        val t = r.walkTo(40)
        assertTrue(assign(r, t.id, Job.STOP))
        assertEquals(0, r.left(Job.STOP))
        r.run(100)
        assertEquals(40, t.x) // stands until let go
        r.events.clear()
        assertNull(refuses(r, t, Job.STOP)) // none left, and still it can be let go
        assertTrue(assign(r, t.id, Job.STOP))
        assertEquals(Act.WALK, t.act)
        assertEquals(1, r.left(Job.STOP))
        assertTrue(r.saw(Event.Kind.GO))
        r.run(30)
        assertEquals(50, t.x)
    }

    @Test fun aStopperFallsWhenItsGroundGoes() {
        val r = newRound(level { flat() })
        val t = r.walkTo(40)
        assign(r, t.id, Job.STOP)
        r.fill(40, 80, 40, 83, Cell.AIR)
        r.run(1)
        assertEquals(Act.FALL, t.act)
    }

    // Build

    @Test fun aBuilderLaysSixBoxesStepsUpAfterEachThenShrugs() {
        val r = newRound(level { flat() })
        val t = r.walkTo(40)
        assertTrue(assign(r, t.id, Job.BUILD))
        assertEquals(BUILD_BOXES, t.n)
        r.events.clear()
        r.run(BUILD_EVERY - 1)
        assertEquals(Cell.AIR, r.cell(41, 79))
        r.run(1)
        for (x in 41..44) for (y in 78..79) assertEquals(Cell.GIFT, r.cell(x, y))
        assertEquals(Cell.AIR, r.cell(40, 79))
        assertEquals(Cell.AIR, r.cell(45, 79))
        assertEquals(Cell.AIR, r.cell(41, 77))
        assertEquals(Event(Event.Kind.BOX, 0, 42, 79), r.events.single { it.kind == Event.Kind.BOX })
        assertEquals(Box(41, 78, BOX_W, BOX_H, Cell.GIFT), r.boxes.single())
        assertEquals(43, t.x) // 3 on and 2 up
        assertEquals(77, t.y)
        assertEquals(BUILD_BOXES - 1, t.n)
        r.run(BUILD_EVERY * (BUILD_BOXES - 1))
        assertEquals(Act.SHRUG, t.act)
        assertEquals(0, t.n)
        assertEquals(40 + 3 * BUILD_BOXES, t.x)
        assertEquals(79 - 2 * BUILD_BOXES, t.y)
        assertEquals(listOf(0, 1, 2, 0, 1, 2).map { Cell.GIFT + it }, r.boxes.map { it.wrap })
        r.run(SHRUG_STEPS - 1)
        assertEquals(Act.SHRUG, t.act)
        r.run(1)
        assertEquals(Act.WALK, t.act)
    }

    @Test fun aBuilderWithNoRoomToStepUpWalksOn() {
        val r = newRound(level { flat() })
        r.fill(43, 72, 43, 72, Cell.SNOW) // in the way of its head at the next spot
        val t = r.walkTo(40)
        assign(r, t.id, Job.BUILD)
        r.events.clear()
        r.run(BUILD_EVERY)
        assertEquals(Cell.GIFT, r.cell(41, 79))
        assertEquals(Act.WALK, t.act)
        assertEquals(40, t.x)
        assertEquals(BUILD_BOXES - 1, t.n)
        assertTrue(r.saw(Event.Kind.BLOCKED))
    }

    @Test fun aBoxFillsOnlyAir() {
        val r = newRound(level { flat() })
        r.fill(43, 79, 43, 79, Cell.ICE)
        val t = r.walkTo(40)
        assign(r, t.id, Job.BUILD)
        r.run(BUILD_EVERY)
        assertEquals(Cell.ICE, r.cell(43, 79))
        assertEquals(Cell.GIFT, r.cell(44, 79))
    }

    @Test fun anElfInABoxRisesOntoIt() {
        val r = newRound(level { flat() })
        val t = r.walkTo(20)
        r.fill(20, 78, 20, 79, Cell.GIFT)
        r.run(1)
        assertEquals(77, t.y)
        assertEquals(Act.WALK, t.act)
    }

    // Dig

    @Test fun aDiggerClearsSevenCellsARowEverySixSteps() {
        val r = newRound(level { rect(0, 40, 79, 44, '#'); put(5, 37, 'C'); put(75, 2, 'S') })
        r.fill(53, 81, 53, 81, Cell.GIFT + 1)
        r.fill(47, 81, 47, 81, Cell.ICE)
        val t = r.walkTo(50)
        assertTrue(assign(r, t.id, Job.DIG))
        r.events.clear()
        val version = r.version
        r.run(DIG_EVERY - 1)
        assertEquals(Cell.SNOW, r.cell(50, 80))
        r.run(1)
        for (x in 47..53) assertEquals(Cell.AIR, r.cell(x, 80))
        assertEquals(Cell.SNOW, r.cell(46, 80))
        assertEquals(Cell.SNOW, r.cell(54, 80))
        assertEquals(80, t.y)
        assertEquals(version + 1, r.version)
        assertEquals(Event(Event.Kind.DIG, 0, 50, 80), r.events.single { it.kind == Event.Kind.DIG })
        r.run(DIG_EVERY)
        assertEquals(81, t.y)
        assertEquals(Cell.AIR, r.cell(53, 81)) // a gift digs like snow
        assertEquals(Cell.ICE, r.cell(47, 81)) // ice stays
        assertEquals(Act.DIG, t.act)
    }

    @Test fun theLastRowCantBeDug() {
        val r = newRound(level { rect(0, 40, 79, 44, '#'); put(5, 37, 'C'); put(75, 2, 'S') }) // snow to the bottom
        val t = r.walkTo(50)
        assign(r, t.id, Job.DIG)
        r.until { t.act != Act.DIG }
        assertEquals(Act.SHRUG, t.act)
        assertEquals(H - 2, t.y)
        assertEquals(Cell.SNOW, r.cell(50, H - 1))
    }

    @Test fun iceStopsADig() {
        val r = newRound(level { rect(0, 40, 79, 40, '#'); rect(0, 41, 79, 44, '='); put(5, 37, 'C'); put(75, 2, 'S') })
        val t = r.walkTo(50)
        assign(r, t.id, Job.DIG)
        r.run(DIG_EVERY * 2)
        assertEquals(81, t.y)
        assertEquals(Act.DIG, t.act)
        r.run(DIG_EVERY)
        assertEquals(Act.SHRUG, t.act) // ice under it
        assertEquals(81, t.y)
        r.run(SHRUG_STEPS)
        assertEquals(Act.WALK, t.act)
    }

    @Test fun aDiggerFallsWhenItBreaksThrough() {
        // Two rows of snow over four of air, then ice.
        val r = newRound(level { rect(0, 40, 79, 40, '#'); rect(0, 43, 79, 44, '='); put(5, 37, 'C'); put(75, 2, 'S') })
        val t = r.walkTo(50)
        assign(r, t.id, Job.DIG)
        r.run(DIG_EVERY * 2)
        assertEquals(81, t.y)
        r.run(1)
        assertEquals(Act.FALL, t.act)
        r.until { t.act != Act.FALL }
        assertEquals(Act.WALK, t.act)
        assertEquals(85, t.y)
    }

    // The sleigh

    @Test fun theSleighTakesAnElfWithinFourOfItsMarker() {
        val r = newRound(level { flat(); put(75, 2, '.'); put(30, 39, 'S') }) // the marker at x 60, its runners at 79
        assertEquals(Spot(60, 79), r.sleigh)
        val t = r.walking()
        r.events.clear()
        r.until { t.act == Act.HOME }
        assertEquals(60 - GameRules.SLEIGH_REACH, t.x)
        assertEquals(1, r.home)
        assertEquals(Fate.HOME, t.fate)
        assertTrue(r.saw(Event.Kind.HOME))
        r.run(HOME_STEPS - 1)
        assertEquals(Act.HOME, t.act)
        r.run(1)
        assertEquals(Act.GONE, t.act)
    }

    @Test fun theSleighTakesAnElfUpToFiveAboveItsRunners() {
        // The chimney right over the sleigh: a falling elf goes home on its way down, before any snow pile.
        val r = newRound(level { flat(); put(75, 2, '.'); put(30, 20, 'C'); put(30, 39, 'S'); put(5, 37, '.') })
        r.run(RELEASE_FIRST + 1)
        val t = r.elves[0]
        r.until { t.y == 79 - GameRules.SLEIGH_DEPTH - 1 }
        assertEquals(Act.FALL, t.act)
        r.run(1)
        assertEquals(79 - GameRules.SLEIGH_DEPTH, t.y)
        assertEquals(Act.HOME, t.act)
        assertEquals(0, r.out)
    }

    // Giving a job

    @Test fun pickNearestThatCanTake() {
        val r = newRound(level(elves = 3, every = 6) { flat() })
        r.until { r.elves.size == 3 && r.elves.all { it.act == Act.WALK } }
        val (a, b, c) = r.elves
        a.x = 50; b.x = 52; c.x = 120
        // Two under the click: the nearer of those that can take the job.
        assertEquals(Pick.Elf(a.id), pick(r, 50.5f, 77f, Job.GLIDE, touch = false))
        a.glider = true
        assertEquals(Pick.Elf(b.id), pick(r, 50.5f, 77f, Job.GLIDE, touch = false))
        // None that can: the nearest says why.
        b.glider = true
        assertEquals(Pick.Refused(Refusal.ALREADY), pick(r, 50.5f, 77f, Job.GLIDE, touch = false))
        // Nobody there.
        assertEquals(Pick.None, pick(r, 90f, 77f, Job.GLIDE, touch = false))
        // A click finds an elf 1 cell around its body, 3 cells wide and 6 tall; a tap 3 cells around it.
        assertEquals(Pick.Elf(c.id), pick(r, 120.5f + 2.5f, 77f, Job.CLIMB, touch = false))
        assertEquals(Pick.None, pick(r, 120.5f + 2.6f, 77f, Job.CLIMB, touch = false))
        assertEquals(Pick.Elf(c.id), pick(r, 120.5f + 4.5f, 77f, Job.CLIMB, touch = true))
        assertEquals(Pick.None, pick(r, 120.5f + 4.6f, 77f, Job.CLIMB, touch = true))
        assertEquals(Pick.Elf(c.id), pick(r, 120.5f, 77f - 4f, Job.CLIMB, touch = false))
        assertEquals(Pick.None, pick(r, 120.5f, 77f - 4.1f, Job.CLIMB, touch = false))
        assertEquals(Pick.Elf(c.id), pick(r, 120.5f, 77f + 6f, Job.CLIMB, touch = true))
        // Home or gone: never picked, not even to say why.
        c.act = Act.HOME
        assertEquals(Pick.None, pick(r, 120.5f, 77f, Job.CLIMB, touch = false))
        c.act = Act.GONE
        assertEquals(Pick.None, pick(r, 120.5f, 77f, Job.CLIMB, touch = false))
        // Dazed: picked, and busy.
        c.act = Act.DAZED
        assertEquals(Pick.Refused(Refusal.BUSY), pick(r, 120.5f, 77f, Job.CLIMB, touch = false))
    }

    @Test fun aJobTakenCostsOne() {
        val r = newRound(level(jobs = mapOf(Job.CLIMB to 2, Job.DIG to 1)) { flat() })
        val t = r.walking()
        r.events.clear()
        assertTrue(assign(r, t.id, Job.CLIMB))
        assertEquals(1, r.left(Job.CLIMB))
        assertTrue(r.saw(Event.Kind.JOB))
        assertEquals(0, r.left(Job.GLIDE))
        assertFalse(assign(r, 7, Job.CLIMB)) // no such elf
        assertEquals(1, r.left(Job.CLIMB))
    }

    @Test fun noneLeftIsRefused() {
        val r = newRound(level(jobs = mapOf(Job.DIG to 0)) { flat(); rect(0, 40, 79, 40, '#') })
        val t = r.walking()
        assertEquals(Refusal.NONE_LEFT, refuses(r, t, Job.DIG))
        assertEquals(Pick.Refused(Refusal.NONE_LEFT), pick(r, t.x + 0.5f, t.y - 2f, Job.DIG, touch = false))
        r.events.clear()
        assertFalse(assign(r, t.id, Job.DIG))
        assertEquals(Act.WALK, t.act)
        assertTrue(r.events.isEmpty())
    }

    @Test fun aClimberOrAGliderAlreadyIsRefused() {
        val r = newRound(level { flat() })
        val t = r.walking()
        assign(r, t.id, Job.CLIMB)
        assign(r, t.id, Job.GLIDE)
        assertEquals(Refusal.ALREADY, refuses(r, t, Job.CLIMB))
        assertEquals(Refusal.ALREADY, refuses(r, t, Job.GLIDE))
        assertFalse(assign(r, t.id, Job.CLIMB))
        assertEquals(4, r.left(Job.CLIMB))
    }

    @Test fun onlyAnElfOnTheGroundStopsBuildsOrDigs() {
        val r = newRound(level { flat() })
        r.run(RELEASE_FIRST + 1)
        val t = r.elves[0]
        assertEquals(Act.FALL, t.act)
        assertEquals(Refusal.NOT_ON_GROUND, refuses(r, t, Job.STOP))
        assertEquals(Refusal.NOT_ON_GROUND, refuses(r, t, Job.BUILD))
        assertEquals(Refusal.NOT_ON_GROUND, refuses(r, t, Job.DIG))
        assertNull(refuses(r, t, Job.CLIMB))
        assertNull(refuses(r, t, Job.GLIDE))
        // Climbing is not on the ground either.
        val c = newRound(level { flat(); rect(15, 30, 16, 39, '#') })
        val e = c.walking()
        assign(c, e.id, Job.CLIMB)
        c.until { e.act == Act.CLIMB }
        assertEquals(Refusal.NOT_ON_GROUND, refuses(c, e, Job.BUILD))
        // On the ground, any of them: a builder starts 6 new boxes, a digger can be stopped.
        val g = newRound(level { flat(); rect(0, 40, 79, 40, '#') })
        val b = g.walkTo(40)
        assign(g, b.id, Job.BUILD)
        g.run(BUILD_EVERY)
        assertEquals(BUILD_BOXES - 1, b.n)
        assertTrue(assign(g, b.id, Job.BUILD))
        assertEquals(BUILD_BOXES, b.n)
        assertTrue(assign(g, b.id, Job.STOP))
        assertEquals(Act.STOP, b.act)
    }

    @Test fun iceAndTheLastRowCantBeDug() {
        val r = newRound(level { flat() })
        val t = r.walking()
        assertEquals(Refusal.ICE, refuses(r, t, Job.DIG))
        // Snow to the bottom: on the last row but one, the row under it is the last.
        val s = newRound(level { rect(0, 40, 79, 44, '#'); put(5, 37, 'C'); put(75, 2, 'S') })
        val e = s.walking()
        assertNull(refuses(s, e, Job.DIG))
        s.fill(0, 80, W - 1, H - 2, Cell.AIR)
        s.until { e.y == H - 2 && e.act == Act.WALK }
        assertEquals(Refusal.ICE, refuses(s, e, Job.DIG))
    }

    @Test fun aDiggerIsRefusedDig() {
        val r = newRound(level { rect(0, 40, 79, 44, '#'); put(5, 37, 'C'); put(75, 2, 'S') })
        val t = r.walking()
        assign(r, t.id, Job.DIG)
        assertEquals(Refusal.ALREADY, refuses(r, t, Job.DIG))
    }

    @Test fun aDazedElfOrAnEndedRoundTakesNoJob() {
        val r = newRound(level { rect(0, 26, 79, 44, '='); put(5, 10, 'C'); put(75, 2, 'S') })
        r.until { r.elves.isNotEmpty() && r.elves[0].act == Act.DAZED }
        val t = r.elves[0]
        for (job in Job.entries) assertEquals(Refusal.BUSY, refuses(r, t, job))
        val o = newRound(level { flat() })
        val e = o.walking()
        endRound(o)
        assertEquals(Refusal.OVER, refuses(o, e, Job.CLIMB))
        assertFalse(assign(o, e.id, Job.CLIMB))
    }

    // The end of a round

    @Test fun letThemAllGoHomeCountsWhoIsInTheSleigh() {
        val r = newRound(level(elves = 3, need = 1) { flat(); put(75, 2, '.'); put(30, 39, 'S') })
        r.until { r.home == 1 }
        endRound(r)
        assertEquals(Outcome.WON, r.outcome)
        assertTrue(r.early)
        val at = r.step
        r.run(5)
        assertEquals(at, r.step)
        val s = newRound(level(elves = 3, need = 2) { flat(); put(75, 2, '.'); put(30, 39, 'S') })
        s.until { s.home == 1 }
        endRound(s)
        assertEquals(Outcome.LOST, s.outcome)
        assertEquals(Outcome.LOST, status(s).outcome)
        assertNull(status(s).note(paused = true)) // the end card has the word
    }

    @Test fun theNotesComeOneAtATimeInTheirOrder() {
        val r = newRound(level(elves = 3, need = 2, every = 6) { flat() })
        assertNull(status(r).note(paused = false))
        assertEquals(Note.PAUSED, status(r).note(paused = true))
        r.until { r.elves.size == 3 && r.elves.all { it.act == Act.WALK } }
        val (a, b, c) = r.elves
        for (e in r.elves) assign(r, e.id, Job.STOP)
        // Only stoppers left: before "too few", after "paused".
        a.act = Act.DAZED
        b.act = Act.DAZED
        val st = status(r)
        assertEquals(1, st.about)
        assertEquals(1, st.stopping)
        assertEquals(0, st.waiting)
        assertTrue(st.onlyStoppers)
        assertFalse(st.canWin)
        assertEquals(Note.STOPPERS, st.note(paused = false))
        assertEquals(Note.PAUSED, st.note(paused = true))
        c.act = Act.WALK
        assertEquals(Note.CANT_WIN, status(r).note(paused = false))
        // Enough home, with some still about.
        a.act = Act.HOME
        b.act = Act.HOME
        r.home = 2
        val home = status(r)
        assertTrue(home.canWin)
        assertEquals(Note.ENOUGH, home.note(paused = false))
        c.act = Act.GONE
        assertNull(status(r).note(paused = false)) // nobody about: the round is about to end
    }
}
