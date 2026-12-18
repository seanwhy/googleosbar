package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.Elf.Pose
import com.meridian11.books.bentobar.bar.Visit.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * A click on Thomas (2.5.1, docs/design/2.5/thomas.md, "2.5.1: a click on Thomas"): while he walks or stands on the
 * ground, each click turns him round, makes him jump or gets his shovel out, in turn; at any other moment it does
 * nothing. The board's numbers, in its px (1.5 per dp) times density / 1.5, on the board's 1280 px screen.
 */
class PokeRulesTest {
    private val width = 1280f
    private val climbH = 528f
    private val ground = climbH - 52f
    private val frame = 1f / 30f

    /** Every float it gives is [value]: 0.99 leaves every act clock at its latest, no shovel by chance, a hat. */
    private class Fixed(private val value: Float) : Random() {
        override fun nextBits(bitCount: Int) = 0
        override fun nextFloat() = value
    }

    private fun side(density: Float) = min(width * 0.17f, 300f * density)

    /** No act of his own for minutes: only the clicks. */
    private fun visit(density: Float = 1.5f, tricks: Tricks = Tricks(), random: Random = Fixed(0.99f)) =
        Visit(width, climbH, side(density), density, random).apply {
            this.tricks = tricks
            ground(ground)
        }

    /** A drift with every column [deep] px deep, which records what was taken from it. */
    private class Flat(var deep: Float) : Drift {
        val taken = ArrayList<Triple<Float, Float, Float>>()
        override fun depth(x: Float) = deep
        override fun take(from: Float, to: Float, keep: Float): Float {
            taken += Triple(min(from, to), max(from, to), keep)
            return deep * (1f - keep) * abs(to - from) / SnowField.COLUMN
        }
    }

    private fun Visit.run(seconds: Float, each: (Visit) -> Unit = {}) =
        repeat((seconds / frame).roundToInt()) { step(frame); each(this) }

    private fun Visit.runUntil(most: Float = 300f, each: (Visit) -> Unit = {}, until: (Visit) -> Boolean): Float {
        var t = 0f
        while (!until(this)) {
            assertTrue("not within $most s", t < most)
            step(frame)
            each(this)
            t += frame
        }
        return t
    }

    /** Clicks once he takes a click again; what he did. */
    private fun Visit.pokeWhenItTakes(): Poke {
        runUntil(30f) { it.pokeable }
        return assertNotNullPoke(poke())
    }

    private fun assertNotNullPoke(p: Poke?): Poke {
        assertNotNull("the click did nothing", p)
        return p!!
    }

    // ---- the rotation

    @Test fun eachClickDoesTheNextOfTurnJumpShovel() {
        val v = visit().apply { drift = Flat(0f) }
        v.runUntil { it.elf.x > 300f }
        val did = List(7) { v.pokeWhenItTakes() }
        assertEquals(
            listOf(Poke.TURN, Poke.JUMP, Poke.SHOVEL, Poke.TURN, Poke.JUMP, Poke.SHOVEL, Poke.TURN),
            did,
        )
    }

    @Test fun theShovelIsPassedOverWhileItsTrickIsOff() {
        val v = visit(tricks = Tricks(shovel = false))
        v.runUntil { it.elf.x > 300f }
        assertEquals(listOf(Poke.TURN, Poke.JUMP, Poke.TURN, Poke.JUMP), List(4) { v.pokeWhenItTakes() })
        // Switched on again after a jump: the shovel is next.
        v.tricks = Tricks(shovel = true)
        assertEquals(Poke.SHOVEL, v.pokeWhenItTakes())
        assertEquals(Act.SHOVEL, v.act)
    }

    @Test fun theRotationIsTheVisitsAndANewVisitStartsWithATurn() {
        val v = visit()
        v.runUntil { it.elf.x > 300f }
        assertEquals(Poke.TURN, v.pokeWhenItTakes())
        assertEquals(Poke.JUMP, v.pokeWhenItTakes())
        // A click that does nothing keeps the rotation.
        assertNull("mid-jump", v.poke())
        assertEquals(Poke.SHOVEL, v.pokeWhenItTakes())
        val next = visit()
        next.runUntil { it.elf.x > 300f }
        assertEquals(Poke.TURN, next.pokeWhenItTakes())
    }

    // ---- TURN

    /**
     * Turned round, he faces the other way at once, stands for 0.25 s, and walks on that way to the target of his round's
     * next walk that lies that way; he never turns back by himself on the way, and the legs after that walk follow as
     * ever.
     */
    @Test fun aTurnWalksTheOtherWayFromTheRoundsNextWalkThatWay() {
        for (density in listOf(1.5f, 3f)) {
            val k = density / 1.5f
            val edge = Elf.EDGE * k
            // Walking in toward the right side, turned at 300: he walks to the left side's foot and climbs it.
            turnsAndWalks(density, setUp = { it.runUntil { v -> v.elf.x > 300f * k } }, way = -1, target = edge, then = Pose.CLIMB)
            // Back from the right side toward the middle (0.55 of the width), turned: to the right side's foot, and up it.
            turnsAndWalks(density, setUp = { v ->
                v.runUntil { it.elf.lift > 0f }
                v.runUntil { it.elf.lift == 0f && it.elf.doing == Pose.WALK && it.elf.facing < 0 && it.elf.x < width - 100f * k }
            }, way = 1, target = width - edge, then = Pose.CLIMB)
            // Standing at 0.55 of the width, facing left: to the right side's foot.
            turnsAndWalks(density, setUp = { v -> v.runUntil { it.elf.doing == Pose.STAND } }, way = 1, target = width - edge, then = Pose.CLIMB)
            // Out from the left side's foot toward the nap spot (0.2 of the width), turned: back to the left side, and up it.
            turnsAndWalks(density, setUp = { v ->
                v.runUntil { it.elf.lift > 0f }
                v.runUntil { it.elf.doing == Pose.WALK && it.elf.facing < 0 }
                v.runUntil { it.elf.lift > 0f }
                v.runUntil { it.elf.lift == 0f && it.elf.doing == Pose.WALK && it.elf.facing > 0 && it.elf.x > 60f * k }
            }, way = -1, target = edge, then = Pose.CLIMB)
            // Toward the left side, turned before he gets there: to the right side's foot, missing the climb and the nap.
            turnsAndWalks(density, setUp = { v ->
                v.runUntil { it.elf.doing == Pose.STAND }
                v.runUntil { it.elf.doing == Pose.WALK && it.elf.x < width * 0.4f }
            }, way = 1, target = width - edge, then = Pose.CLIMB)
        }
    }

    private fun turnsAndWalks(density: Float, setUp: (Visit) -> Unit, way: Int, target: Float, then: Pose) {
        val v = visit(density)
        setUp(v)
        assertTrue("${v.whyNot}", v.pokeable)
        assertEquals("he faces the other way first", -way, v.elf.facing)
        val x = v.elf.x
        assertEquals(Poke.TURN, v.poke())
        assertEquals("at once", way, v.elf.facing)
        // A quarter of a second's stand, where he is.
        v.run(0.2f) {
            assertEquals(Pose.STAND, it.elf.pose)
            assertEquals(x, it.elf.x, 0f)
            assertEquals(way, it.elf.facing)
        }
        v.run(0.1f)
        assertEquals(Pose.WALK, v.elf.pose)
        assertTrue("walking the way he faces", (v.elf.x - x) * way > 0f)
        // On that way, without turning back, to the target; then the leg after it.
        v.runUntil(60f, each = {
            if (it.elf.pose == Pose.WALK) assertEquals("never back by himself", way, it.elf.facing)
        }) { it.elf.doing != Pose.WALK }
        assertEquals(target, v.elf.x, 0.01f)
        assertEquals(then, v.elf.doing)
        if (then == Pose.CLIMB) {
            v.step(frame)
            assertEquals("up the side he walked to", way, v.elf.facing)
        }
    }

    /**
     * At a side's foot, facing away from it, no walk of his round goes toward it: turned to it, he climbs it again. (Down
     * from the right side he faces it as he lands; a first click turns him away, a jump keeps him standing there, and the
     * next click turns him back to it.)
     */
    @Test fun aTurnToTheSideHeStandsAtClimbsIt() {
        val v = visit(tricks = Tricks(shovel = false))
        v.runUntil { it.elf.lift > 0f }
        v.runUntil { it.elf.lift == 0f }
        assertEquals(width - Elf.EDGE, v.elf.x, 0f)
        assertEquals(Poke.TURN, v.poke())
        assertEquals(-1, v.elf.facing)
        assertEquals(Poke.JUMP, v.poke())
        v.runUntil(1f) { !it.elf.jumping }
        assertEquals("still where he landed", width - Elf.EDGE, v.elf.x, 0f)
        assertEquals(Pose.STAND, v.elf.pose)
        assertEquals(Poke.TURN, v.poke())
        assertEquals(1, v.elf.facing)
        v.run(0.3f)
        assertEquals("up the right side again", Pose.CLIMB, v.elf.pose)
        assertEquals(width - Elf.EDGE, v.elf.x, 0f)
        assertTrue(v.elf.lift > 0f)
    }

    // ---- JUMP

    /**
     * A jump where he stands: up 22 px and down again over 0.55 s, smoothly, in his hop's pose, his feet carrying it; his
     * walk waits meanwhile and goes on exactly as before. A twin who didn't jump, run 0.55 s less, is where he is.
     */
    @Test fun aJumpIs22PxOver055sAndTheRoundGoesOnAsItWas() {
        for (density in listOf(1.5f, 3f)) {
            val k = density / 1.5f
            val v = visit(density)
            val twin = visit(density)
            for (it in listOf(v, twin)) {
                it.runUntil { e -> e.elf.x > 300f * k }
                assertEquals(Poke.TURN, it.poke())
                it.run(1f)
            }
            assertEquals(v.elf.x, twin.elf.x, 0f)
            val x = v.elf.x
            val facing = v.elf.facing
            assertEquals(Poke.JUMP, v.poke())
            var most = 0f
            var frames = 0
            while (v.elf.jumping) {
                v.step(frame)
                frames++
                if (!v.elf.jumping) break
                assertEquals(Pose.HOP, v.elf.pose)
                assertEquals("where he stands", x, v.elf.x, 0f)
                assertEquals(facing, v.elf.facing)
                assertEquals("his feet carry it", ground - v.elf.hop, v.elf.y, 1e-3f)
                assertFalse("not mid-jump", v.pokeable)
                assertNull(v.poke())
                most = max(most, v.elf.hop)
            }
            assertEquals("0.55 s", 0.55f, frames * frame, frame)
            assertEquals("22 px up", 22f * k, most, 0.3f * k)
            assertEquals(0f, v.elf.hop)
            assertEquals(ground, v.elf.y, 0f)
            // Then on, as the twin who didn't jump: 0.55 s behind it.
            twin.step(frames * frame - 0.55f)
            repeat(90) {
                v.step(frame)
                twin.step(frame)
                assertEquals(twin.elf.x, v.elf.x, 0.05f * k)
                assertEquals(twin.elf.pose, v.elf.pose)
            }
        }
    }

    /** Standing out his 1.2 s at 0.55 of the width, a jump doesn't count against the stand: it waits, and goes on. */
    @Test fun aJumpMidStandKeepsTheRestOfTheStand() {
        // The first click of a visit turns him: on his way in, toward the left side. The next round's stand in the middle.
        val w = visit()
        w.runUntil { it.elf.x > 300f }
        assertEquals(Poke.TURN, w.poke())
        w.runUntil(300f) { it.elf.doing == Pose.STAND && it.elf.x > width * 0.5f }
        w.run(0.5f)
        assertEquals(Poke.JUMP, w.poke())
        w.run(0.55f)
        assertEquals(Pose.STAND, w.elf.pose)
        // About 0.7 s of the stand were left: he walks on after them, not before.
        w.run(0.6f)
        assertEquals(Pose.STAND, w.elf.pose)
        w.run(0.2f)
        assertEquals(Pose.WALK, w.elf.pose)
    }

    /** No act starts mid-jump: one asked for waits until he is down again. */
    @Test fun noActStartsMidJump() {
        val v = visit()
        v.runUntil { it.elf.x > 300f }
        v.pokeWhenItTakes()
        v.run(1f)
        assertEquals(Poke.JUMP, v.poke())
        v.stage(Act.SNOWMAN)
        v.runUntil(1f, each = { if (it.elf.jumping) assertNull(it.act) }) { !it.elf.jumping }
        v.runUntil(1f) { it.act != null }
        assertEquals(Act.SNOWMAN, v.act)
        assertEquals(0f, v.elf.hop)
    }

    // ---- SHOVEL

    /** Over a deep stretch the way he faces, a click's shovel is the shovel act as it is: there, scoop after scoop. */
    @Test fun aShovelOverADeepStretchAheadIsTheAct() {
        val v = visit()
        val field = SnowField(width, climbH, side(1.5f), 1.5f, Random(3)).apply { ground(this@PokeRulesTest.ground); fill() }
        v.drift = field
        v.runUntil { it.elf.x > 400f }
        assertEquals(Poke.TURN, v.pokeWhenItTakes())
        assertEquals(Poke.JUMP, v.pokeWhenItTakes())
        assertEquals(-1, v.elf.facing)
        assertEquals(Poke.SHOVEL, v.pokeWhenItTakes())
        assertEquals(Act.SHOVEL, v.act)
        assertEquals("he walks to the stretch first", Phase.GO, v.phase)
        v.runUntil(30f) { it.phase == Phase.SCOOP }
        assertEquals("shovelling the way he faced", -1, v.elf.facing)
        val x = v.elf.x
        var steps = 0
        var at = x
        v.runUntil(60f, each = { if (it.elf.x < at - 1f) { steps++; at = it.elf.x } }) { it.act == null }
        assertTrue("scoops step along the stretch, toward the left side's drift", steps >= 2 && v.elf.x < x - 16f)
        assertEquals(v.elf.t + Visit.SHOVEL_REST, v.shovelDue, 0.1f)
    }

    /**
     * With no deep stretch ahead, a short one where he stands: the shovel out, three scoops in place, each flicking a
     * clump of the act's least size and taking what drift is there (here none at all, and here 3 px), the shovel away;
     * then his round goes on.
     */
    @Test fun aShovelWithNoStretchIsThreeScoopsInPlace() {
        for (density in listOf(1.5f, 3f)) for (deep in listOf(0f, 3f)) {
            val k = density / 1.5f
            val drift = Flat(deep * k)
            val v = visit(density).apply { this.drift = drift }
            v.runUntil { it.elf.x > 400f * k }
            assertEquals(Poke.TURN, v.pokeWhenItTakes())
            assertEquals(Poke.JUMP, v.pokeWhenItTakes())
            v.runUntil(5f) { it.pokeable && it.elf.pose == Pose.WALK }
            val x = v.elf.x
            val way = v.elf.facing
            val target = v.elf.walkTarget
            assertEquals(Poke.SHOVEL, v.poke())
            assertEquals(Act.SHOVEL, v.act)
            assertEquals("out where he stands", Phase.OUT, v.phase)
            var clumps = 0
            var was = 0
            val took = v.runUntil(10f, each = {
                assertEquals("in place", x, it.elf.x, 0f)
                assertEquals(way, it.elf.facing)
                if (it.clumps.size > was) {
                    clumps++
                    assertEquals("the least clump", Visit.SCOOP_BALL * k, it.clumps.last().r, 1e-4f)
                }
                was = it.clumps.size
            }) { it.act == null }
            assertEquals("0.5 s out, three scoops of 0.9 s, 0.4 s away", 0.5f + 3 * 0.9f + 0.4f, took, 6 * frame)
            assertEquals(3, clumps)
            assertEquals(0f, v.elf.shovel.show)
            // Each scoop took what lay 20 to 26 px ahead of his feet, keeping 15 %.
            assertEquals(3, drift.taken.size)
            for ((lo, hi, keep) in drift.taken) {
                assertEquals(min(x + way * 20f * k, x + way * 26f * k), lo, 1e-3f)
                assertEquals(max(x + way * 20f * k, x + way * 26f * k), hi, 1e-3f)
                assertEquals(0.15f, keep, 0f)
            }
            assertEquals("the act's own clock", v.elf.t + Visit.SHOVEL_REST, v.shovelDue, 0.1f)
            // Then his round goes on: the same walk.
            v.run(0.5f)
            assertEquals(Pose.WALK, v.elf.pose)
            assertEquals(target, v.elf.walkTarget, 0f)
            assertTrue((v.elf.x - x) * way > 0f)
        }
        // No drift at all (snow down the sides off): the same, three clumps of the least size.
        val bare = visit()
        bare.runUntil { it.elf.x > 400f }
        repeat(2) { bare.pokeWhenItTakes() }
        assertEquals(Poke.SHOVEL, bare.pokeWhenItTakes())
        var clumps = 0
        var was = 0
        bare.runUntil(10f, each = { if (it.clumps.size > was) clumps++; was = it.clumps.size }) { it.act == null }
        assertEquals(3, clumps)
    }

    /** A click's shovel counts for the act's own clock: with a shovel due by chance at every walk, none comes for 240 s. */
    @Test fun aClicksShovelHoldsOffTheActsOwn() {
        val field = SnowField(width, climbH, side(1.5f), 1.5f, Random(3)).apply { ground(this@PokeRulesTest.ground); fill() }
        val v = visit(tricks = Tricks(deer = false, snowman = false), random = Fixed(0f)).apply { drift = field }
        // Past the first minute, and past the shovels that came by themselves.
        v.runUntil(600f) { it.elf.t > 70f && it.act == null && it.pokeable && it.elf.t - (it.shovelDue - Visit.SHOVEL_REST) > 1f }
        repeat(2) { v.pokeWhenItTakes() }
        assertEquals(Poke.SHOVEL, v.pokeWhenItTakes())
        v.runUntil(60f) { it.act == null }
        val ended = v.elf.t
        assertEquals(ended + Visit.SHOVEL_REST, v.shovelDue, 0.1f)
        v.runUntil(Visit.SHOVEL_REST + 120f) { it.act == Act.SHOVEL }
        assertTrue("not before 240 s: ${v.elf.t - ended}", v.elf.t - ended >= Visit.SHOVEL_REST)
    }

    // ---- nothing

    /** Each moment a click does nothing: it returns null, and changes nothing, the rotation included. */
    @Test fun aClickDoesNothingWhileNotPokeable() {
        nothing("walking in, at the edge", "at the edge") { it.step(frame) }
        nothing("climbing", "up a side") { it.runUntil { v -> v.elf.pose == Pose.CLIMB && v.elf.lift > 5f } }
        nothing("waving from a side", "up a side") { it.runUntil { v -> v.elf.pose == Pose.WAVE } }
        nothing("sliding down", "up a side") { it.runUntil { v -> v.elf.pose == Pose.SLIDE && v.elf.lift > 5f } }
        nothing("sitting", "sit") { it.runUntil { v -> v.elf.pose == Pose.SIT } }
        nothing("napping", "nap") { it.run(1f); it.elf.napNow() }
        nothing("the taskbar went", "the ground moves") { it.runUntil { v -> v.elf.x > 300f }; it.ground(climbH); it.step(frame) }
        nothing("an act", "busy (snowman)") { it.runUntil { v -> v.elf.x > 300f }; it.stage(Act.SNOWMAN); it.step(frame) }
        nothing("mid-jump", "mid-jump") { v ->
            v.runUntil { it.elf.x > 300f }
            assertEquals(Poke.TURN, v.poke())
            v.run(0.5f)
            assertEquals(Poke.JUMP, v.poke())
            v.run(0.2f)
        }
        nothing("going home", "going home") { it.runUntil { v -> v.elf.x > 300f }; it.goHome() }
        nothing("gone", "gone") { v ->
            v.runUntil { it.elf.x > 300f }
            v.goHome()
            v.runUntil(60f) { it.elf.gone }
        }
    }

    private fun nothing(what: String, why: String, setUp: (Visit) -> Unit) {
        val v = visit().apply { drift = Flat(10f) }
        setUp(v)
        assertFalse(what, v.pokeable)
        assertEquals(what, why, v.whyNot)
        val x = v.elf.x
        val facing = v.elf.facing
        val pose = v.elf.pose
        val act = v.act
        val hop = v.elf.hop
        assertNull(what, v.poke())
        assertEquals(what, x, v.elf.x, 0f)
        assertEquals(what, facing, v.elf.facing)
        assertEquals(what, pose, v.elf.pose)
        assertEquals(what, act, v.act)
        assertEquals(what, hop, v.elf.hop, 0f)
    }

    /** Santa coming: a click does nothing until the visit is over, and then nothing, ever. */
    @Test fun nothingAfterGoHome() {
        val v = visit()
        v.runUntil { it.elf.x > 300f }
        v.goHome()
        v.runUntil(60f, each = { assertNull(it.poke()) }) { it.gone }
        assertNull(v.poke())
        assertEquals("gone", v.whyNot)
    }
}
