package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.Elf.Pose
import com.meridian11.books.bentobar.bar.Visit.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Thomas's acts and how they share his visit (docs/design/2.5/acts.md, "Sharing the stage" and each act): one at a time,
 * only while he walks or stands on the ground (the reindeer also while he waves from a side), on clocks of his own time;
 * Santa ends every visit, and any act kindly. The board's numbers, in its px (1.5 per dp) times density / 1.5, on the
 * board's 1280 px screen.
 */
class VisitRulesTest {
    private val width = 1280f
    private val climbH = 528f
    /** Above the board's 52 px taskbar. */
    private val ground = climbH - 52f
    private val frame = 1f / 30f

    /**
     * Every float it gives is [value]: the act clocks at their earliest (0) or latest (just under 1), a shovel always
     * (under 0.4) or never, a scarf (under 0.55) or a hat.
     */
    private class Fixed(private val value: Float) : Random() {
        override fun nextBits(bitCount: Int) = 0
        override fun nextFloat() = value
    }

    private fun side(w: Float, density: Float) = min(w * 0.17f, 300f * density)

    /** Nothing due for minutes, no shovel, a hat: unless a test says otherwise. */
    private fun visit(random: Random = Fixed(0.99f), density: Float = 1.5f, tricks: Tricks = Tricks(), w: Float = width) =
        Visit(w, climbH, side(w, density), density, random).apply {
            this.tricks = tricks
            ground(ground)
        }

    /** A drift as deep as it may be, the whole width: the shovel finds a stretch wherever he walks. */
    private fun deepDrift(w: Float = width, density: Float = 1.5f) =
        SnowField(w, climbH, side(w, density), density, Random(3)).apply {
            ground(ground)
            fill()
        }

    private fun Visit.run(seconds: Float, each: (Visit) -> Unit = {}) =
        repeat((seconds / frame).roundToInt()) { step(frame); each(this) }

    /** Steps until [until] holds, at most [most] seconds; the seconds it took. */
    private fun Visit.runUntil(most: Float = 900f, each: (Visit) -> Unit = {}, until: (Visit) -> Boolean): Float {
        var t = 0f
        while (!until(this)) {
            assertTrue("not within $most s", t < most)
            step(frame)
            each(this)
            t += frame
        }
        return t
    }

    @Test fun oneActAtATime() {
        // The reindeer due at 240 s, the first snowman at 180, a shovel whenever a walk starts over deep snow.
        val v = visit(Fixed(0f)).apply { drift = deepDrift() }
        val seen = mutableListOf<Act>()
        var last: Act? = null
        v.run(1500f) {
            val now = it.act
            if (now != last) {
                // An act ends before another starts: never one straight into the next.
                if (last != null) assertNull("$last went straight into $now", now)
                if (now != null) seen += now
                last = now
            }
        }
        assertTrue("$seen", Act.DEER in seen && Act.SNOWMAN in seen && Act.SHOVEL in seen)

        // Asked for while another runs, an act waits for that one to end.
        val w = visit()
        w.runUntil { it.elf.x > 300f }
        w.stage(Act.SNOWMAN)
        w.step(frame)
        assertEquals(Act.SNOWMAN, w.act)
        w.stage(Act.DEER)
        w.runUntil(60f, each = { assertNull(it.deer) }) { it.act != Act.SNOWMAN }
        assertNull(w.act)
        w.step(frame)
        assertEquals(Act.DEER, w.act)
    }

    @Test fun actsNeverDuringClimbSlideSitNap() {
        val v = visit(Fixed(0f)).apply { drift = deepDrift() }
        var last: Act? = null
        var started = 0
        v.run(1500f) {
            val act = it.act
            if (act != null && last == null) {
                started++
                val e = it.elf
                if (act == Act.DEER && e.doing == Pose.WAVE) {
                    // The reindeer's wall variant: he waves from up a side.
                    assertTrue(e.lift > 0f)
                } else {
                    assertTrue("$act during ${e.doing}", e.doing == Pose.WALK || e.doing == Pose.STAND)
                    assertEquals(0f, e.lift)
                    assertTrue(e.x >= 13f && e.x <= width - 13f)
                }
            }
            last = act
        }
        assertTrue("$started", started >= 4)

        // Asked for while he naps, it waits for him to be up again.
        val n = visit()
        n.run(3f)
        n.elf.napNow()
        n.stage(Act.SNOWMAN)
        val napped = n.runUntil(20f) { it.act != null }
        assertEquals(6f, napped, 0.1f)
        assertEquals(Pose.STAND, n.elf.doing)

        // Asked for while he climbs: a snowman waits until he is down and walking again...
        val c = visit()
        c.runUntil { it.elf.pose == Pose.CLIMB }
        c.stage(Act.SNOWMAN)
        c.runUntil(60f) { it.act != null }
        assertEquals(Pose.WALK, c.elf.doing)
        assertEquals(0f, c.elf.lift)
        // ...where the reindeer comes as soon as he waves from up there.
        val r = visit()
        r.runUntil { it.elf.pose == Pose.CLIMB }
        r.stage(Act.DEER)
        r.runUntil(60f) { it.act != null }
        assertEquals(Act.DEER, r.act)
        assertEquals(Pose.WAVE, r.elf.doing)
    }

    @Test fun deerComesFromFarSideAndThomasClimbsNearer() {
        for (density in listOf(1.5f, 2f)) {
            val k = density / 1.5f
            // The reindeer due at 240 s of his time; at 2 px per dp he waves from a side then (the wall variant), so there
            // it is due at 261.6 s, as he walks to the left side.
            val draw = if (density == 1.5f) 0f else 0.12f
            val v = visit(Fixed(draw), density, Tricks(shovel = false, snowman = false))
            v.runUntil(600f) { it.act == Act.DEER }
            val e = v.elf
            assertTrue(e.t >= 240f + draw * 180f)
            // It came as he walked toward the nearer side, within a quarter of the width of it (300 dp at most).
            val wall = if (e.x < width / 2) -1 else 1
            assertEquals(Pose.WALK, e.doing)
            assertEquals(wall, e.facing)
            assertTrue((if (wall < 0) e.x else width - e.x) <= min(0.25f * width, 450f * k))
            // From 50 px outside the far side, behind him, heading his way (it took its first step with that frame).
            val deer = v.deer!!
            assertEquals(wall, deer.facing)
            assertEquals(max(140f * k, width / 6f), deer.pace, 0.01f)
            assertEquals(if (wall < 0) width + 50f * k else -50f * k, deer.x - wall * deer.pace * frame, 0.01f)

            // The "!" for 0.7 s, surprised, facing it.
            val heard = e.t
            v.step(frame)
            assertEquals(Pose.SURPRISED, e.pose)
            assertEquals(-wall, e.facing)
            assertTrue(e.bubble >= 0f)
            v.runUntil(2f) { it.elf.pose != Pose.SURPRISED }
            assertEquals(0.7f, e.t - heard, 2.5f * frame)
            assertTrue(e.bubble < 0f)

            // The reindeer's wait is timed from when it gets to its stop, which may be before he is up.
            var came = -1f
            val watch = { it: Visit ->
                val d = it.deer
                if (came < 0f && d != null && d.mode == Reindeer.Mode.WAIT) {
                    came = it.elf.t
                    assertEquals(if (wall < 0) 30f * k else width - 30f * k, d.x, 0.01f)
                }
            }

            // Then he runs to his side at 92 px a second, twice his walk...
            assertEquals(Pose.RUN, e.pose)
            assertEquals(wall, e.facing)
            val x = e.x
            v.step(frame)
            watch(v)
            assertEquals(92f * k * frame, abs(e.x - x), 0.01f)
            val wallX = if (wall < 0) 13f * k else width - 13f * k
            v.runUntil(20f, each = watch) { it.elf.pose != Pose.RUN }
            assertEquals(wallX, e.x, 0.01f)
            // ...and climbs it at 70, until his feet are at 0.45 of the side's height from its top, out of its reach.
            assertEquals(Pose.CLIMB, e.pose)
            val lift = e.lift
            v.step(frame)
            watch(v)
            assertEquals(70f * k * frame, e.lift - lift, 0.01f)
            v.runUntil(20f, each = watch) { it.elf.pose == Pose.CLING }
            assertEquals(min(0.45f * climbH, ground - 80f * k), e.y, 0.01f)
            assertTrue(e.lift >= 80f * k)

            // It stops with its nose 6 px from his side's edge (on 1280 px it gets there while he still climbs), waits
            // 4.4 s below him and turns back.
            var clung = false
            v.runUntil(30f, each = {
                watch(it)
                if (it.deer!!.mode == Reindeer.Mode.WAIT && it.elf.pose == Pose.CLING) clung = true
            }) { it.deer!!.mode == Reindeer.Mode.LEAVE }
            assertTrue(clung)
            assertEquals(4.4f, e.t - came, 2f * frame)
            assertEquals(-wall, v.deer!!.facing)
            assertEquals(Pose.CLING, e.pose)

            // He holds on until it is 0.35 of the width from his side, then slides down, and the act is over.
            v.runUntil(20f) { it.elf.pose != Pose.CLING }
            // (It moves after he looks, and his slide shows the frame after he lets go: up to three of its steps past.)
            val step = v.deer!!.pace * frame
            assertEquals(0.35f * width + 1.5f * step, abs(v.deer!!.x - wallX), 1.5f * step + 0.01f)
            assertEquals(Pose.SLIDE, e.pose)
            v.runUntil(10f) { it.act == null }
            assertEquals(0f, e.lift)
            assertEquals(ground, e.y, 0f)
            assertEquals(wallX, e.x, 0.01f)
        }
    }

    @Test fun deerWaitsBelowWhileHeWaves() {
        val v = visit()
        // Up the right side, waving from 42% of its height.
        v.runUntil { it.elf.pose == Pose.WAVE }
        val x = v.elf.x
        val y = v.elf.y
        v.stage(Act.DEER)
        v.step(frame)
        assertEquals(Act.DEER, v.act)
        // It comes from the far side, the left, toward his.
        val deer = v.deer!!
        assertEquals(1, deer.facing)
        assertTrue(deer.x < 0f)

        // He clings where he is, no run and no climb, while it waits below.
        var waited = false
        v.runUntil(30f, each = {
            assertEquals(x, it.elf.x, 0f)
            assertEquals(y, it.elf.y, 0.01f)
            assertEquals(Pose.CLING, it.elf.pose)
            val d = it.deer!!
            if (d.mode == Reindeer.Mode.WAIT) {
                waited = true
                assertEquals(width - 30f, d.x, 0.01f)
            }
        }) { it.act == null }
        assertTrue(waited)
        assertEquals(Reindeer.Mode.LEAVE, v.deer!!.mode)

        // Then he goes on waving from up there, and slides down as usual.
        v.step(frame)
        assertEquals(Pose.WAVE, v.elf.pose)
        assertEquals(y, v.elf.y, 0.01f)
        val waved = v.runUntil(5f) { it.elf.pose != Pose.WAVE }
        assertTrue("$waved", waved < 2.4f)
        assertEquals(Pose.SLIDE, v.elf.pose)
    }

    @Test fun actClocksUseHisOwnTime() {
        // The reindeer due at 240 s of his time, the first snowman at 180.
        val v = visit(Fixed(0f), tricks = Tricks(shovel = false))
        // No steps, no time: however long the effects are paused, nothing comes.
        assertEquals(0f, v.elf.t)
        assertNull(v.act)
        v.run(170f) { assertNull(it.act) }
        // Frames that come again after a pause of an hour count as half a second.
        val t = v.elf.t
        v.step(3600f)
        assertEquals(t + 0.5f, v.elf.t, 0.01f)
        assertNull(v.act)
        v.runUntil(20f, each = { assertNull(it.act) }) { it.elf.t >= 179.9f }
        // Only once his time is there.
        v.runUntil(120f) { it.act != null }
        assertTrue(v.elf.t >= 180f)
    }

    @Test fun firstSnowmanBetween180And360s() {
        for ((value, due) in listOf(0f to 180f, 0.999f to 180f + 0.999f * 180f)) {
            val v = visit(Fixed(value), tricks = Tricks(deer = false, shovel = false))
            assertEquals(due, v.snowmanDue, 0.01f)
            v.runUntil(600f) { it.act == Act.SNOWMAN }
            // At the first moment on the ground once it is due.
            assertTrue(v.elf.t >= due)
            assertTrue(v.elf.t < due + 40f)
            // The next 480 to 720 s after this one started.
            assertEquals(v.elf.t + 480f + value * 240f, v.snowmanDue, 0.01f)
        }
        // Seeded, the first is due anywhere from 180 to 360 s.
        val dues = (1..40).map { visit(Random(it)).snowmanDue }
        assertTrue(dues.all { it in 180f..360f })
        assertTrue(dues.max() - dues.min() > 90f)

        // Only while none stands: in falling snow it stands, and no other comes however long he stays.
        val v = visit(Fixed(0f), tricks = Tricks(deer = false, shovel = false)).apply { snowFalling = true }
        v.runUntil(600f) { it.act == Act.SNOWMAN }
        v.runUntil(60f) { it.act == null }
        val built = v.snowman!!
        assertTrue(built.standing)
        v.run(900f) { assertNull(it.act) }
        assertTrue(built.standing)
        // The snow stops: it melts in twenty minutes, and then he builds another.
        v.snowFalling = false
        v.runUntil(1300f) { it.act == Act.SNOWMAN }
        assertTrue(built.gone)
        assertNotSame(built, v.snowman)
    }

    @Test fun shovelNotInFirstMinuteNorMoreThanEvery240s() {
        // A shovel whenever a walk starts over deep snow, which the snow keeps deep.
        val field = deepDrift()
        val v = visit(Fixed(0f), tricks = Tricks(deer = false, snowman = false)).apply { drift = field }
        val starts = mutableListOf<Float>()
        val ends = mutableListOf<Float>()
        var last: Act? = null
        v.run(900f) {
            field.fill()
            if (it.act == Act.SHOVEL && last != Act.SHOVEL) starts += it.elf.t
            if (it.act != Act.SHOVEL && last == Act.SHOVEL) ends += it.elf.t
            last = it.act
        }
        assertTrue("$starts", starts.size >= 2)
        assertTrue(starts[0] >= 60f)
        for (i in 1 until starts.size) assertTrue("${starts[i]} after ${ends[i - 1]}", starts[i] >= ends[i - 1] + 240f)

        // With a chance of 0.4 as a walk starts: a draw of 0.39 takes it, one of 0.4 never does.
        val taken = visit(Fixed(0.39f), tricks = Tricks(deer = false, snowman = false)).apply { drift = deepDrift() }
        taken.runUntil(300f) { it.act == Act.SHOVEL }
        val never = visit(Fixed(0.4f), tricks = Tricks(deer = false, snowman = false)).apply { drift = deepDrift() }
        never.run(600f) { assertNull(it.act) }
        // Nor with the option off, or with no drift at all.
        val off = visit(Fixed(0f), tricks = Tricks(deer = false, shovel = false, snowman = false))
        off.drift = deepDrift()
        off.run(600f) { assertNull(it.act) }
        val bare = visit(Fixed(0f), tricks = Tricks(deer = false, snowman = false))
        bare.run(600f) { assertNull(it.act) }
    }

    @Test fun shovelLowersTheDriftTo15Percent() {
        val field = deepDrift()
        val v = visit().apply { drift = field }
        // Walking on the left half: the nearer side is the left.
        v.runUntil { it.elf.x > 300f }
        v.stage(Act.SHOVEL)
        v.runUntil(10f) { it.act == Act.SHOVEL }
        v.runUntil(30f) { it.phase == Phase.SCOOP }
        val before = field.drift.copyOf()
        val x0 = v.elf.x
        val way = v.elf.facing
        assertEquals(-1, way)
        assertEquals(1f, v.elf.shovel.show)
        v.runUntil(1f) { it.elf.shovel.load > 0f }
        // Each column from 20 to 16 + 26 px ahead of where the scoop began keeps 15% of its snow; the rest is as it was.
        val a = min(x0 + way * 20f, x0 + way * 42f)
        val b = max(x0 + way * 20f, x0 + way * 42f)
        var lowered = 0
        for (i in before.indices) {
            val m = i * SnowField.COLUMN + SnowField.COLUMN / 2
            if (m >= a && m < b) {
                lowered++
                assertEquals("column $i", 0.15f * before[i], field.drift[i], 1e-4f)
            } else {
                assertEquals("column $i", before[i], field.drift[i], 0f)
            }
        }
        assertTrue(lowered >= 5)
        // What it took flies back over his shoulder, and falls apart in puffs.
        v.runUntil(1f) { it.clumps.isNotEmpty() }
        assertEquals(0f, v.elf.shovel.load)
        v.runUntil(1f) { it.clumps.isEmpty() }
        assertTrue(v.puffs.isNotEmpty())
        // Scoop after scoop to the stretch's end; then the shovel goes, and the next is 240 s off.
        v.runUntil(60f) { it.act == null }
        assertEquals(0f, v.elf.shovel.show)
        assertEquals(v.elf.t + 240f, v.shovelDue, 0.1f)
        assertTrue(field.drift[(x0 / SnowField.COLUMN).toInt() - 8] < 0.2f * before[(x0 / SnowField.COLUMN).toInt() - 8])
    }

    @Test fun santaComesDownFarSideLeavesNear() {
        val side = side(width, 1.5f)
        for (left in listOf(true, false)) {
            val v = visit()
            if (left) v.runUntil { it.elf.x >= 200f } else v.runUntil { it.elf.x >= width - 200f }
            v.goHome()
            assertTrue(v.goingHome)
            assertEquals(Act.SANTA, v.act)
            val s = v.sleigh!!
            val far = if (left) 1 else -1
            assertEquals(far, s.from)
            assertEquals(-far, s.heading)
            // From out of sight above the top, down the far side...
            assertTrue(s.body.y < 0f)
            var swooping = true
            v.runUntil(20f, each = {
                val b = it.sleigh!!.body
                if (b.y < ground - 3f - 0.5f) {
                    assertTrue(swooping)
                    assertTrue(if (far > 0) b.x >= width - 1.15f * side - 0.5f else b.x <= 1.15f * side + 0.5f)
                } else {
                    swooping = false
                }
            }) { it.sleigh!!.stopped }
            // ...and along the band, its runners 3 px over the ground, to where Thomas waits.
            assertEquals(ground - 3f, s.body.y, 0.01f)
            assertEquals(s.seatX, v.elf.x, 0.01f)
            // Then on along the band the way it was heading and up the other side, out of sight above the top.
            var lastX = s.body.x
            var lastY = s.body.y
            v.runUntil(20f, each = {
                val sl = it.sleigh
                if (sl != null && sl.mode == Sleigh.Mode.OUT) {
                    assertTrue((sl.body.x - lastX) * sl.heading >= -0.01f)
                    lastX = sl.body.x
                    lastY = sl.body.y
                }
            }) { it.sleigh == null }
            assertTrue("$lastX", if (far > 0) lastX < 1.15f * side else lastX > width - 1.15f * side)
            assertTrue(lastY < 0f)
        }
    }

    @Test fun santaEndsEachActKindly() {
        // The reindeer turns and leaves by its nearer edge; Thomas, still on the ground, waits for the sleigh there.
        val deer = visit()
        deer.runUntil { it.elf.x > 300f }
        deer.stage(Act.DEER)
        deer.runUntil(10f) { it.phase == Phase.RUN }
        deer.goHome()
        val d = deer.deer!!
        assertEquals(Reindeer.Mode.LEAVE, d.mode)
        assertEquals(if (d.x < width / 2) -1 else 1, d.facing)
        deer.runUntil(20f, each = { assertTrue(it.elf.pose != Pose.CLIMB && it.elf.pose != Pose.CLING) }) { it.deer == null }
        deer.runUntil(20f) { it.gone }

        // Up a side out of its reach: he slides down first.
        val up = visit()
        up.runUntil { it.elf.x > 300f }
        up.stage(Act.DEER)
        up.runUntil(30f) { it.phase == Phase.CLING }
        up.goHome()
        up.step(frame)
        assertEquals(Pose.SLIDE, up.elf.pose)
        up.runUntil(10f, each = { if (it.elf.lift > 0f) assertEquals(Pose.SLIDE, it.elf.pose) }) { it.elf.lift == 0f }
        up.step(frame)
        assertTrue(up.elf.pose == Pose.WALK || up.elf.pose == Pose.STAND)
        up.runUntil(20f) { it.gone }

        // The shovel goes back in his pocket at once.
        val shovel = visit().apply { drift = deepDrift() }
        shovel.runUntil { it.elf.x > 300f }
        shovel.stage(Act.SHOVEL)
        shovel.runUntil(30f) { it.phase == Phase.SCOOP }
        assertEquals(1f, shovel.elf.shovel.show)
        shovel.goHome()
        assertEquals(0f, shovel.elf.shovel.show)
        assertEquals(Act.SANTA, shovel.act)
        shovel.runUntil(20f, each = { assertEquals(0f, it.elf.shovel.show) }) { it.gone }

        // A snowman in the making stays as built: a first ball of 4 px or more is its base, where it lies...
        val first = visit()
        first.runUntil { it.elf.x > 300f }
        first.stage(Act.SNOWMAN)
        first.runUntil(30f) { it.phase == Phase.ROLL1 && it.snowman!!.ballR >= 6f }
        val base = first.snowman!!
        val r = base.ballR
        val x = base.ballX
        first.goHome()
        assertSame(base, first.snowman)
        assertFalse(base.ballOut)
        assertTrue(base.standing)
        assertEquals(r, base.base.r, 0.001f)
        assertEquals(x, base.x, 0.001f)
        assertEquals(0f, base.mid.r)
        // ...a second ball is left lying beside the base...
        val second = visit()
        second.runUntil { it.elf.x > 300f }
        second.stage(Act.SNOWMAN)
        second.runUntil(30f) { it.phase == Phase.ROLL2 && it.snowman!!.ballR >= 5f }
        val two = second.snowman!!
        val r2 = two.ballR
        second.goHome()
        assertTrue(two.standing)
        assertEquals(12f, two.base.r, 0.001f)
        assertEquals(0f, two.mid.r)
        assertEquals(r2, two.looseR, 0.001f)
        assertFalse(two.ballOut)
        // ...and a first ball under 4 px is no snowman at all.
        val small = visit()
        small.runUntil { it.elf.x > 300f }
        small.stage(Act.SNOWMAN)
        small.runUntil(30f) { it.phase == Phase.MAKE && it.snowman!!.ballR > 1f }
        val none = small.snowman!!
        small.goHome()
        assertNull(small.snowman)
        assertTrue(none.gone)

        // Sitting or napping, he stands up for half a second before he goes to the sleigh.
        val nap = visit()
        nap.run(3f)
        nap.elf.napNow()
        nap.run(1f)
        nap.goHome()
        val got = nap.runUntil(2f, each = { assertEquals(Pose.STAND, it.elf.pose) }) { it.elf.ready }
        assertEquals(0.5f, got, 2f * frame)
        nap.runUntil(20f) { it.gone }
    }

    @Test fun goneAfterSleighLeaves() {
        val v = visit()
        v.runUntil { it.elf.x > 300f }
        v.goHome()
        assertTrue(v.goingHome)
        assertFalse(v.gone)
        // Sent home twice is once.
        val s = v.sleigh
        v.goHome()
        assertSame(s, v.sleigh)
        var rode = false
        v.runUntil(20f, each = {
            if (it.sleigh != null) {
                assertFalse(it.gone)
                assertTrue(it.goingHome)
                assertTrue(it.moving)
                if (it.sleigh!!.mode == Sleigh.Mode.OUT) {
                    // In the sleigh: it draws him.
                    assertTrue(it.elf.riding)
                    assertTrue(it.sleigh!!.rider)
                    rode = true
                }
            }
        }) { it.gone }
        assertTrue(rode)
        // Gone with it: nothing of the visit left to draw, and steps do nothing.
        assertTrue(v.elf.gone)
        assertNull(v.sleigh)
        assertNull(v.act)
        assertFalse(v.goingHome)
        assertFalse(v.moving)
        val t = v.elf.t
        v.run(1f)
        assertEquals(t, v.elf.t)
        // Staged acts after that start nothing.
        v.stage(Act.DEER)
        v.run(1f)
        assertNull(v.act)
    }

    @Test fun groundMovesMidChase() {
        val v = visit()
        v.runUntil { it.elf.x > 300f }
        v.stage(Act.DEER)
        v.runUntil(10f) { it.phase == Phase.RUN }
        // The taskbar hides mid-run: Thomas and the reindeer go down with the one eased ground.
        val low = ground + 52f
        v.ground(low)
        v.runUntil(30f, each = {
            it.deer?.let { d -> assertEquals(it.elf.groundY, d.y, 0f) }
            if (it.elf.lift == 0f) assertEquals(it.elf.groundY, it.elf.y, 0f)
            assertTrue(it.elf.y <= it.elf.groundY)
        }) { it.elf.groundY == low }
        // He climbs on to the same height from the top.
        v.runUntil(30f) { it.phase == Phase.CLING }
        assertEquals(min(0.45f * climbH, low - 80f), v.elf.y, 0.01f)
        // The taskbar comes back while he clings: he holds on where he is, the reindeer rises with it.
        val y = v.elf.y
        v.ground(ground)
        v.run(1f) {
            assertEquals(y, it.elf.y, 0.01f)
            it.deer?.let { d -> assertEquals(it.elf.groundY, d.y, 0f) }
        }
        // The chase ends with him down on the ground as it is now.
        v.runUntil(30f) { it.act == null }
        assertEquals(0f, v.elf.lift)
        assertEquals(ground, v.elf.y, 0f)
    }

    /**
     * The taskbar hides, or comes back, while he shovels: the drift he shovels falls away with the ground, so the act ends
     * there and then, the shovel back in his pocket and the next one 240 s off; he goes down (or up) with the one eased
     * ground. A move of less than half a pixel is no move.
     */
    @Test fun groundMovesMidShovel() {
        for (to in listOf(ground + 52f, ground - 52f)) {
            val v = visit().apply { drift = deepDrift() }
            v.runUntil { it.elf.x > 300f }
            v.stage(Act.SHOVEL)
            v.runUntil(30f) { it.phase == Phase.SCOOP }
            assertEquals(1f, v.elf.shovel.show)
            v.ground(ground + 0.4f)
            assertEquals("$to: the same ground", Act.SHOVEL, v.act)
            v.ground(to)
            assertNull("$to", v.act)
            assertNull(v.phase)
            assertEquals(0f, v.elf.shovel.show)
            assertEquals(v.elf.t + 240f, v.shovelDue, 0.01f)
            v.runUntil(2f, each = {
                assertEquals(0f, it.elf.shovel.show)
                assertTrue(it.act != Act.SHOVEL)
                if (it.elf.lift == 0f) assertEquals(it.elf.groundY, it.elf.y, 0f)
            }) { it.elf.groundY == to }
            assertEquals(to, v.elf.y, 0f)
        }
    }

    /**
     * The taskbar hides while he rolls the snowman's first ball, and comes back while he rolls the second: each ball
     * rolls on the one eased ground under his feet the whole time, never in mid-air, and on the new ground once it has
     * settled; the snowman stands on the ground as it is when it is done.
     */
    @Test fun groundMovesMidRoll() {
        val v = visit()
        v.runUntil { it.elf.x > 300f }
        v.stage(Act.SNOWMAN)
        v.runUntil(30f) { it.phase == Phase.ROLL1 && it.snowman!!.ballR >= 5f }
        val sm = v.snowman!!
        val low = ground + 52f
        for ((phase, to) in listOf(Phase.ROLL1 to low, Phase.ROLL2 to ground)) {
            if (phase == Phase.ROLL2) v.runUntil(30f) { it.phase == Phase.ROLL2 && sm.ballR >= 5f }
            v.ground(to)
            val onGround = { it: Visit ->
                assertTrue(sm.ballOut)
                // The ball's foot is where its middle is less its radius (1 px a board px here, at 1.5 px a dp).
                assertEquals("$phase", it.elf.groundY, sm.ballY + sm.ballR, 0.01f)
                if (it.elf.lift == 0f) assertEquals(it.elf.groundY, it.elf.y, 0f)
            }
            v.runUntil(2f, each = onGround) { it.elf.groundY == to }
            assertEquals(phase, v.phase)
            assertEquals(to, sm.ballY + sm.ballR, 0.01f)
            v.run(1f, onGround)
            assertEquals(phase, v.phase)
        }
        v.runUntil(60f) { it.act == null }
        assertTrue(sm.standing)
        assertEquals(ground, sm.footY, 0f)
    }

    @Test fun pickupTakes6To9sAt1280() {
        // From the ground, wherever he walks: 6 to 9 s from the call to the sleigh gone.
        for (at in listOf(100f, 400f, 640f, 900f, 1200f)) {
            val v = visit()
            v.runUntil { it.elf.x >= at }
            v.goHome()
            val took = v.runUntil(20f) { it.gone }
            assertTrue("at $at: $took s", took in 6f..9f)
        }
        // Up a side he slides down first: up to 1.6 s more.
        for (right in listOf(true, false)) {
            val v = visit()
            v.runUntil { it.elf.pose == Pose.WAVE && (right || it.elf.x < width / 2) }
            v.goHome()
            val took = v.runUntil(20f) { it.gone }
            assertTrue("from a side: $took s", took in 6f..10.6f)
        }
    }
}
