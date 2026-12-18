package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.HolidayLayerRules.Scene
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Steps
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Wants
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Win
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.random.Random

/**
 * Which of the holiday effects' windows are up for what runs, and how many frames a second they are drawn at
 * (docs/design/2.4/holiday.md, "Windows" and "Frames"). A window is there only while something is drawn in it: Play
 * Protect looks for overlays that show nothing.
 */
class HolidayLayerRulesTest {
    private val g = HolidayGeometry.of(Box(0, 0, 2560, 1600), statusBarH = 54, navInsetBottom = 84, density = 1.5f)

    /** A scene the layer shows with the access given, and [build] on top. */
    private fun scene(build: Scene.() -> Unit = {}) = Scene().apply { access = true; shows = true; build() }

    /** Snow falling in all three snow windows, puffs off a drift, Thomas on the ground and the lights. */
    private fun Scene.everything() {
        snowing = true; snowLeft = true; snowRight = true; snowGround = true; puffs = true; drift = true
        thomas(thomasOnTheGround()); lights = true
    }

    /** Thomas's box with his feet at [x] on the ground: about 26 px either side and 66 up at 1.5 px per dp. */
    private fun thomasOnTheGround(x: Int = 1200) = Box(x - 26, g.groundY - 66, x + 26, g.groundY + 6)
    private fun thomasOnTheRightSide() = Box(2560 - 13 - 26, 700 - 66, 2560 - 13 + 26, 700 + 6)

    private fun up(s: Scene) = HolidayLayerRules.up(s, g)
    private fun fps(s: Scene) = HolidayLayerRules.fps(s)

    @Test fun noAccessNoWindows() {
        assertEquals(emptySet<Win>(), up(scene { everything(); access = false }))
        assertEquals(emptySet<Win>(), up(scene { everything(); access = false; confetti = true }))
        assertEquals(0, fps(scene { everything(); access = false }))
    }

    @Test fun barSnowNeedsNoWindow() {
        val wants = HolidayLayerRules.wants(HolidayChoices.State(barSnow = true, confetti = false), hasItem = true, inSeason = true)
        assertFalse(wants.any)
        // With nothing made, nothing is up, and no frame is drawn.
        assertEquals(emptySet<Win>(), up(scene()))
        assertEquals(0, fps(scene()))
    }

    @Test fun lightsAloneMakeOnlyTheLightsWindow() {
        assertEquals(setOf(Win.LIGHTS), up(scene { lights = true }))
        assertEquals("the lights only twinkle", 8, fps(scene { lights = true }))
        assertEquals("fading in or out they move", 30, fps(scene { lights = true; lightsFading = true }))
    }

    @Test fun everythingHiddenWhenLayerHidden() {
        assertEquals(emptySet<Win>(), up(scene { everything(); shows = false }))
        assertEquals(emptySet<Win>(), up(scene { everything(); shows = false; confetti = true }))
        assertEquals(0, fps(scene { everything(); shows = false }))
    }

    @Test fun snowInEachWindowMakesThatWindowAtThirtyFrames() {
        val snow = scene { snowing = true; snowLeft = true; snowRight = true; snowGround = true }
        assertEquals(setOf(Win.LEFT, Win.RIGHT, Win.GROUND), up(snow))
        assertEquals(30, fps(snow))
        assertEquals(setOf(Win.LEFT, Win.RIGHT, Win.GROUND, Win.LIGHTS), up(snow.apply { lights = true }))
        assertEquals(setOf(Win.LEFT), up(scene { snowing = true; snowLeft = true }))
    }

    /** Snow that falls but has reached no window yet brings none: it is stepped all the same, so the first flakes come. */
    @Test fun snowInNoWindowYetBringsNoneButItsFrames() {
        val falling = scene { snowing = true }
        assertEquals(emptySet<Win>(), up(falling))
        assertEquals(30, fps(falling))
    }

    /** Once the snow stops and the last flake has landed, only the drift is left: the band alone, at 2 frames a second. */
    @Test fun aDriftAloneKeepsOnlyTheBandAtTwoFrames() {
        val melting = scene { drift = true }
        assertEquals(setOf(Win.GROUND), up(melting))
        assertEquals(2, fps(melting))
        assertEquals("puffs off the drift fly", 30, fps(scene { drift = true; puffs = true }))
        assertEquals("a puff in the band", setOf(Win.GROUND), up(scene { puffs = true; snowGround = true }))
        assertEquals("a puff in no window brings none, and is stepped until it is gone", emptySet<Win>(), up(scene { puffs = true }))
        assertEquals(30, fps(scene { puffs = true }))
    }

    @Test fun thomasOnTheGroundNeedsOnlyTheBand() {
        val walking = scene { thomas(thomasOnTheGround()) }
        assertEquals(setOf(Win.GROUND), up(walking))
        assertEquals(30, fps(walking))
        assertEquals("asleep at the nap spot", 8, fps(walking.apply { elfNapping = true }))
        // Walking in from the left edge, where he starts (24 px off it), the tip of his toe on the screen.
        assertEquals(setOf(Win.GROUND), up(scene { thomas(thomasOnTheGround(x = -24)) }))
        assertEquals("all of him off the screen", emptySet<Win>(), up(scene { thomas(thomasOnTheGround(x = -40)) }))
        assertEquals("gone", emptySet<Win>(), up(scene { thomas(thomasOnTheGround()); thomas(null) }))
    }

    @Test fun thomasOnASideBringsThatSidesWindow() {
        assertEquals(setOf(Win.RIGHT), up(scene { thomas(thomasOnTheRightSide()) }))
        // Sliding down to the ground he is in both for a moment.
        val low = Box(2560 - 39, g.groundY - 100, 2560 + 13, g.groundY - 28)
        assertEquals(setOf(Win.RIGHT, Win.GROUND), up(scene { thomas(low) }))
    }

    @Test fun confettiIsTheOnlyWindowWhileItFlies() {
        // Every other window would lie under it, and two windows of 0.8 over one point stop the touches there.
        val midnight = scene { everything(); confetti = true }
        assertEquals(setOf(Win.CONFETTI), up(midnight))
        assertEquals(30, fps(midnight))
        assertEquals(setOf(Win.CONFETTI), up(scene { confetti = true }))
    }

    @Test fun nothingMovingNoFrames() {
        assertEquals(0, fps(scene()))
        assertEquals(30, fps(scene { everything() }))
        assertEquals("the lights and a drift twinkle at the lights' pace", 8, fps(scene { lights = true; drift = true }))
    }

    /** The layer fills one scene in again for each frame: what a frame before set is gone when it no longer holds. */
    @Test fun oneSceneIsFilledInAgainForEachFrame() {
        val s = scene { everything() }
        val windows = java.util.EnumSet.noneOf(Win::class.java)
        assertEquals(setOf(Win.LEFT, Win.RIGHT, Win.GROUND, Win.LIGHTS), HolidayLayerRules.up(s, g, windows))
        HolidayLayerRules.snow(s, null, g, screenLeft = 0)
        s.thomas(null)
        s.lights = false
        assertEquals(emptySet<Win>(), HolidayLayerRules.up(s, g, windows))
        assertTrue("the same set, emptied", windows.isEmpty())
    }

    // ---- snow down the sides, from the field itself

    private fun field() = SnowField(2560f, (1600 - 54).toFloat(), g.side.toFloat(), 1.5f, Random(7)).apply { ground((g.groundY - g.top).toFloat()) }

    private fun Scene.snowFrom(f: SnowField?) = also { HolidayLayerRules.snow(it, f, g, screenLeft = 0) }

    /**
     * Snow that has just started: the flakes come in at the top of the sides, and fall for some fifteen seconds before the
     * first reaches the band along the ground. Until then nothing is drawn in the band, so its window is not up; once the
     * snow has stopped and the last of it has gone, no window is.
     */
    @Test fun theBandWaitsForTheFirstFlakeToReachIt() {
        val f = field()
        val s = scene().snowFrom(f)
        assertEquals("switched on, nothing has fallen yet", emptySet<Win>(), up(s))
        assertEquals("it moves all the same: frames come for the first flakes", 30, fps(s))

        f.step(0.5f)
        s.snowFrom(f)
        assertEquals("the first flakes are in the sides", setOf(Win.LEFT, Win.RIGHT), up(s))

        var seconds = 0.5f
        while (Win.GROUND !in up(s.snowFrom(f)) && seconds < 120f) {
            f.step(0.5f)
            seconds += 0.5f
        }
        assertTrue("the band came when a flake reached it, after $seconds s", seconds in 10f..60f)
        assertTrue("a flake is there", f.flakes.any { it.y + f.reach(it) > g.ground.top - g.top })

        // Under the lights the sides start below them: a flake up there is the lights window's.
        assertEquals(setOf(Win.LEFT, Win.RIGHT, Win.GROUND, Win.LIGHTS), up(s.apply { lights = true }.snowFrom(f)))

        f.falling = false
        f.settle = false
        var left = 0f
        while (!f.idle && left < 600f) { f.step(0.5f); left += 0.5f }
        s.lights = false
        assertEquals("the snow stopped, the last flake fell and the drift melted", emptySet<Win>(), up(s.snowFrom(f)))
        assertEquals(0, fps(s))
    }

    /** The drift is the band's, and Thomas's box decides his windows whatever the snow does. */
    @Test fun aDriftFromTheFieldKeepsTheBand() {
        val f = field()
        f.falling = false
        f.fill()
        val s = scene().snowFrom(f)
        assertTrue(s.drift)
        assertEquals(setOf(Win.GROUND), up(s))
        assertEquals(2, fps(s))
    }

    // ---- 2.5's acts: the reindeer, the sleigh and its team, the snowman (docs/design/2.5/acts.md)

    /** Each actor's box brings the windows it is drawn in, and none it isn't: as Thomas's does. */
    @Test fun upCountsActors() {
        assertEquals("a snowman in the band", setOf(Win.GROUND), up(scene { actor(1200, g.groundY - 90, 1260, g.groundY + 4) }))
        assertEquals("the sleigh up the right side", setOf(Win.RIGHT), up(scene { actor(2480, 600, 2560, 700) }))
        assertEquals("the sleigh at the foot of the left side", setOf(Win.LEFT, Win.GROUND),
            up(scene { actor(20, g.ground.top - 30, 120, g.ground.top + 30) }))
        assertEquals("two actors, two windows", setOf(Win.LEFT, Win.GROUND),
            up(scene { actor(1200, g.groundY - 90, 1260, g.groundY); actor(10, 600, 60, 700) }))
        assertEquals("all of it off the screen: a reindeer before it trots in", emptySet<Win>(), up(scene { actor(-200, 1400, -100, 1500) }))
        assertEquals("above the sides' top: the sleigh coming in out of sight", emptySet<Win>(), up(scene { actor(10, -100, 60, g.top) }))
        assertEquals("in the middle of the screen, above the band", emptySet<Win>(), up(scene { actor(1200, 600, 1300, 700) }))
        assertEquals("nothing without the access", emptySet<Win>(), up(scene { actor(1200, g.groundY - 90, 1260, g.groundY); access = false }))
        assertEquals("nothing while hidden", emptySet<Win>(), up(scene { actor(1200, g.groundY - 90, 1260, g.groundY); shows = false }))
        // The scene is filled in again for each frame: the actors of the frame before are gone.
        val s = scene { actor(1200, g.groundY - 90, 1260, g.groundY) }
        s.noActors()
        assertEquals(0, s.actors)
        assertEquals(emptySet<Win>(), up(s))
    }

    /** Santa's sleigh swoops down the side farther from Thomas: that side's window is up while it is in it. */
    @Test fun sleighInSideKeepsSideUp() {
        val top = g.top
        val v = Visit(2560f, (1600 - top).toFloat(), g.side.toFloat(), 1.5f, Random(1)).apply { ground((g.groundY - top).toFloat()) }
        // He walks in from the left, so Santa comes down the right.
        repeat(60) { v.step(1f / 30f) }
        v.goHome()
        val s = scene()
        var inRight = 0
        var frames = 0
        while (v.sleigh?.stopped != true) {
            assertTrue("stopped within 20 s", frames++ < 600)
            v.step(1f / 30f)
            HolidayLayerRules.acts(s, v, null, g, screenLeft = 0)
            assertTrue(s.moving)
            assertEquals(30, fps(s))
            val body = v.sleigh!!.body
            val y = top + body.y
            // Well inside the side window (it comes in from past the screen's edge, where no window is).
            if (body.x > 2560 - g.side + 60 && body.x < 2560 - 60 && y > top + 70 && y < g.ground.top - 10) {
                inRight++
                assertTrue("in the right side at ${body.x}, $y: ${up(s)}", Win.RIGHT in up(s))
                assertFalse("never the left side's", Win.LEFT in up(s))
            }
        }
        assertTrue("it came down the right side ($inRight frames)", inRight > 5)
        assertTrue("stopped in the band", Win.GROUND in up(s))
        assertFalse(Win.RIGHT in up(s.apply { HolidayLayerRules.acts(this, v, null, g, screenLeft = 0) }))
    }

    /** A snowman left standing after the visit is still: it melts at the drift's two frames a second, in the band alone. */
    @Test fun standingSnowmanAloneIsTwoFps() {
        val sm = Snowman(2560f * Snowman.SPOT, 1, 1.5f, hat = true).apply {
            groundAt((g.groundY - g.top).toFloat())
            finish()
        }
        val s = scene()
        HolidayLayerRules.acts(s, null, sm, g, screenLeft = 0)
        assertFalse(s.moving)
        assertEquals(setOf(Win.GROUND), up(s))
        assertEquals(2, fps(s))
        assertEquals("with Thomas napping, his nap's pace", 8, fps(s.apply { thomas(thomasOnTheGround()); elfNapping = true }))
        assertEquals("with a drift too, still two", 2, fps(scene { drift = true }.also { HolidayLayerRules.acts(it, null, sm, g, screenLeft = 0) }))
        // Melted away: nothing is left of it, and no window.
        sm.advance(Snowman.MELT_S.toFloat() + 1f, melting = true)
        assertTrue(sm.gone)
        val after = scene()
        HolidayLayerRules.acts(after, null, sm, g, screenLeft = 0)
        assertEquals(emptySet<Win>(), up(after))
        assertEquals(0, fps(after))
    }

    /** Anything of the acts that moves (a reindeer, the sleigh, a rolling ball, the shovel, its clumps) is drawn at 30. */
    @Test fun movingActorIsThirtyFps() {
        assertEquals(30, fps(scene { actor(1200, g.groundY - 90, 1260, g.groundY); moving = true }))
        assertEquals("a reindeer still outside the edge: frames all the same, so it comes in; no window yet",
            30, fps(scene { moving = true }))
        assertEquals(emptySet<Win>(), up(scene { moving = true }))
        assertEquals("nothing moves while hidden", 0, fps(scene { moving = true; shows = false }))
        // From a visit: the reindeer staged, trotting in from the far side.
        val v = Visit(2560f, (1600 - g.top).toFloat(), g.side.toFloat(), 1.5f, Random(2)).apply { ground((g.groundY - g.top).toFloat()) }
        v.stage(Act.DEER)
        var frames = 0
        while (v.deer == null) {
            assertTrue(frames++ < 300)
            v.step(1f / 30f)
        }
        val s = scene()
        HolidayLayerRules.acts(s, v, null, g, screenLeft = 0)
        assertTrue("it comes from past the far edge", v.deer!!.x > 2560f)
        assertTrue(s.moving)
        assertEquals(30, fps(s))
    }

    @Test fun theChoicesAskForTheEffectsOnlyWithTheItemInTheSeason() {
        val all = HolidayChoices.State(barSnow = true, sides = true, elf = true, lights = true, confetti = true)
        val wants = HolidayLayerRules.wants(all, hasItem = true, inSeason = true)
        assertTrue(wants.sides && wants.elf && wants.lights && wants.confetti && wants.any)
        assertFalse("no Holiday item in the layout: confetti is on by default, and must not burst from nowhere",
            HolidayLayerRules.wants(HolidayChoices.State(), hasItem = false, inSeason = true).any)
        assertFalse(HolidayLayerRules.wants(all, hasItem = false, inSeason = true).any)
        assertFalse(HolidayLayerRules.wants(all, hasItem = true, inSeason = false).any)
        assertTrue("the defaults wait for midnight", HolidayLayerRules.wants(HolidayChoices.State(), hasItem = true, inSeason = true).confetti)
    }

    /** Snow in the bar falls through the Holiday item's own strip, and only while nothing stops every effect. */
    @Test fun snowInTheBarIsTheItemsOwnStripsOnly() {
        val on = HolidayChoices.State(barSnow = true)
        val bar = BarConfig(items = listOf(ItemConfig(id = "h", type = "holiday", area = Position.LEFT), ItemConfig(id = "c", type = "clock", area = Position.RIGHT)))
        assertTrue(HolidayLayerRules.barSnow(on, bar, Position.LEFT, inSeason = true))
        assertFalse("another area's strip", HolidayLayerRules.barSnow(on, bar, Position.RIGHT, inSeason = true))
        assertFalse("switched off", HolidayLayerRules.barSnow(HolidayChoices.State(), bar, Position.LEFT, inSeason = true))
        assertFalse("out of season", HolidayLayerRules.barSnow(on, bar, Position.LEFT, inSeason = false))
        assertFalse("presenting", HolidayLayerRules.barSnow(on, bar.copy(presenting = true), Position.LEFT, inSeason = true))
        assertFalse("No animations", HolidayLayerRules.barSnow(on, bar.copy(noAnimations = true), Position.LEFT, inSeason = true))
        assertFalse("no Holiday item", HolidayLayerRules.barSnow(on, bar.copy(items = bar.items.drop(1)), Position.RIGHT, inSeason = true))
    }

    // ---- the tick

    private fun at(t: String) = LocalDateTime.parse(t)

    /**
     * The layer's tick watches the snow's time, Thomas's visit, the season and midnight. Once a second only while effects
     * run and show, or around New Year's midnight while the confetti is on; else once a minute: nothing it watches needs
     * the second while nobody sees the effects.
     */
    @Test fun theTickIsOnceASecondOnlyWhileTheEffectsShowOrAtMidnight() {
        val snow = Wants(sides = true)
        val confetti = Wants(confetti = true)
        val day = at("2026-12-12T10:00")
        assertEquals(1_000L, HolidayLayerRules.tickMs(snow, shows = true, t = day))
        assertEquals("hidden: the bar is, or an app is full screen", 60_000L, HolidayLayerRules.tickMs(snow, shows = false, t = day))
        assertEquals("nothing wanted", 60_000L, HolidayLayerRules.tickMs(Wants(), shows = true, t = day))
        assertEquals("the confetti waits for midnight", 1_000L, HolidayLayerRules.tickMs(confetti, shows = true, t = day))
        assertEquals(60_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = day))
        // Two minutes either side of midnight, shown or not, so the tick that sees the year turn is a second late at most.
        assertEquals(60_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = at("2026-12-31T23:57:59.999")))
        assertEquals(1_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = at("2026-12-31T23:58:00")))
        assertEquals(1_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = at("2027-01-01T00:00:00")))
        assertEquals(1_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = at("2027-01-01T00:01:59.999")))
        assertEquals(60_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = at("2027-01-01T00:02:00")))
        assertEquals("confetti switched off", 60_000L, HolidayLayerRules.tickMs(Wants(lights = true), shows = false, t = at("2026-12-31T23:59:00")))
    }

    // ---- the frames' pace

    /**
     * Frames a second over [seconds] when each is asked for as the layer asks ([HolidayLayerRules.nextDue],
     * [HolidayLayerRules.askIn]) on a display refreshing [hz] times a second: Choreographer runs a callback on the first
     * refresh at or after its delay, and drawing a frame takes [workMs].
     */
    private fun paced(rate: Int, hz: Float, seconds: Int = 60, workMs: Long = 3): Double {
        val vsync = 1e9 / hz
        var frame = 0L
        var due = 0L
        var frames = 0
        val end = seconds * 1_000_000_000L
        while (true) {
            due = HolidayLayerRules.nextDue(due, frame, rate)
            val now = frame + workMs * 1_000_000
            val at = now + HolidayLayerRules.askIn(due, now, hz) * 1_000_000
            frame = (Math.ceil(at / vsync) * vsync).toLong()
            if (frame >= end) break
            frames++
        }
        return frames.toDouble() / seconds
    }

    /** 30, 8 and 2 frames a second hold on a display of 60, 90 or 120 Hz (a fixed 10 ms early made 40 at 120 Hz). */
    @Test fun theRatesHoldWhateverTheDisplaysRefresh() {
        for (hz in listOf(60f, 90f, 120f)) for (rate in listOf(30, 8, 2)) {
            val got = paced(rate, hz)
            assertTrue("$rate a second at $hz Hz: $got", abs(got - rate) <= 0.1)
        }
        // A slow frame doesn't make the next one come at once, nor two in a row.
        assertTrue(abs(paced(30, 120f, workMs = 20) - 30) <= 0.1)
    }

    @Test fun aFrameThatFellBehindStartsThePaceAgain() {
        val second = 1_000_000_000L
        val due = HolidayLayerRules.nextDue(0L, 5 * second, 30)
        assertEquals("the first: a period from the frame", 5 * second + second / 30, due)
        assertEquals("on time: a period after the one due", due + second / 30, HolidayLayerRules.nextDue(due, due + 1_000_000, 30))
        assertEquals("a second late: a period from the frame", 7 * second + second / 30, HolidayLayerRules.nextDue(due, 7 * second, 30))
        assertEquals("never a delay below none", 0L, HolidayLayerRules.askIn(due, due + second, 60f))
    }

    // ---- 2.5.1: Thomas's own window, which takes a click

    private val frame = 1f / 30f

    private fun visitOnG(density: Float = 1.5f, geo: HolidayGeometry.Windows = g) =
        Visit(2560f, (1600 - geo.top).toFloat(), geo.side.toFloat(), density, Random(1)).apply { ground((geo.groundY - geo.top).toFloat()) }

    private fun Visit.runUntil(most: Float = 300f, until: (Visit) -> Boolean) {
        var t = 0f
        while (!until(this)) {
            assertTrue("not within $most s", t < most)
            step(frame)
            t += frame
        }
    }

    private fun Scene.thomasFrom(v: Visit?, geo: HolidayGeometry.Windows = g) = also { HolidayLayerRules.thomas(it, v, geo, screenLeft = 0) }

    /**
     * [thomasFrom], and then as the layer goes on once his own window, put up, has shown a frame: it takes him back in one
     * frame with the others, and once that is on the screen it has him alone (2.5.3). Nothing of the visit moves meanwhile.
     */
    private fun Scene.stillFrom(v: Visit?, geo: HolidayGeometry.Windows = g) = also { s ->
        val f = HolidayLayerRules.Steps.Facts().apply { ownShown = true; othersShown = true }
        repeat(4) {
            HolidayLayerRules.thomas(s, v, geo, 0, f)
            if (s.steps.swap != HolidayLayerRules.Steps.Swap.NONE) s.steps.committed(s.swapped(true))
        }
    }

    private fun ownBox(s: Scene) = Box(s.ownLeft, s.ownTop, s.ownRight, s.ownBottom)

    /** Where each window that is up for [s] is on the screen: Thomas's own where the scene has it. */
    private fun boxes(s: Scene): Map<Win, Box> =
        up(s).associateWith { w -> if (w == Win.THOMAS) ownBox(s) else HolidayLayerRules.boxOf(w, g, s.lights) }

    /**
     * On the ground Thomas has a window of his own, and once it has him it is the only one that draws him: the band is not
     * up for him. Until then (2.5.3: until it has shown a frame of its own and taken him in one frame with the band) the
     * band draws him, so he never blinks out as the new window comes.
     */
    @Test fun thomasOnTheGroundIsInHisOwnWindowAlone() {
        val v = visitOnG()
        v.runUntil { it.elf.x > 1200f }
        val s = scene().thomasFrom(v)
        assertTrue(s.own)
        assertFalse(s.ownShown)
        assertTrue("the band draws him until his own window has", s.elfInOthers)
        assertEquals(setOf(Win.THOMAS, Win.GROUND), up(s))
        s.stillFrom(v)
        assertTrue(s.ownShown)
        assertFalse(s.elfInOthers)
        assertEquals(setOf(Win.THOMAS), up(s))
        assertEquals("he walks", 30, fps(s))
        // With snow in the band the band is up for the snow, and still doesn't draw him.
        assertEquals(setOf(Win.THOMAS, Win.GROUND), up(s.apply { drift = true }))
        assertFalse(s.elfInOthers)
        // Nothing while hidden or without the access.
        assertEquals(emptySet<Win>(), up(scene { shows = false }.thomasFrom(v)))
        assertEquals(emptySet<Win>(), up(scene { access = false }.thomasFrom(v)))
        // Confetti: the one untouchable window, and his own over it.
        assertEquals(setOf(Win.THOMAS, Win.CONFETTI), up(scene { confetti = true }.stillFrom(v)))
    }

    /** Up exactly while he is drawn on the ground: walking, standing, an act there, sitting, napping, jumping; never else. */
    /**
     * Up exactly while a click on him can do something (2.5.1, the review's I1): he walks or stands on the ground between
     * the sides' feet ([Visit.pokeable]), or a click's turn or jump is under way. Busy (an act, sitting, napping, the
     * ground moving, Santa on his way), at the edge or off the ground he is the band's or a side's, as in 2.5.0, and a click
     * there reaches the app beneath.
     */
    @Test fun thomasHasHisOwnWindowExactlyWhileAClickCanAct() {
        fun own(set: (Visit) -> Unit): Boolean {
            val v = visitOnG()
            set(v)
            return scene().thomasFrom(v).own
        }
        assertTrue("walking", own { v -> v.runUntil { it.elf.x > 600f } })
        assertTrue("standing", own { v -> v.runUntil { it.elf.doing == Elf.Pose.STAND } })
        assertTrue("a click's turn", own { v -> v.runUntil { it.elf.x > 600f }; v.poke(); v.step(frame); assertTrue(v.elf.tricking) })
        assertTrue("a click's jump", own { v -> v.runUntil { it.elf.x > 600f }; v.poke(); v.run(0.4f); v.poke(); v.run(0.2f); assertTrue(v.elf.jumping) })
        assertFalse("walking in, his toe on the screen", own { it.step(frame) })
        assertFalse("an act on the ground", own { v -> v.runUntil { it.elf.x > 600f }; v.stage(Act.SNOWMAN); v.runUntil { it.act != null } })
        assertFalse("a click's shovel", own { v ->
            v.runUntil { it.elf.x > 600f }; v.poke(); v.run(0.4f); v.poke(); v.run(0.7f); assertEquals(Poke.SHOVEL, v.poke())
        })
        assertFalse("the shovel three quick clicks bring, a turn's stand left over from the jump that cut it short", own { v ->
            v.runUntil { it.elf.x > 600f }; v.poke(); v.step(frame); assertEquals(Poke.JUMP, v.poke())
            v.runUntil { !it.elf.jumping }; assertEquals(Poke.SHOVEL, v.poke()); v.step(frame); assertTrue(v.elf.tricking)
        })
        assertFalse("sitting", own { v -> v.runUntil { it.elf.pose == Elf.Pose.SIT } })
        assertFalse("napping", own { v -> v.step(frame); v.elf.napNow(); v.step(frame) })
        assertFalse("the ground moving under him", own { v -> v.runUntil { it.elf.x > 600f }; v.ground(1546f); v.step(frame); assertTrue(v.elf.groundMoving) })
        assertFalse("Santa on his way", own { v -> v.runUntil { it.elf.x > 600f }; v.goHome(); v.step(frame) })
        assertFalse("climbing", own { v -> v.runUntil { it.elf.lift > 0f } })
        assertFalse("waving up a side", own { v -> v.runUntil { it.elf.pose == Elf.Pose.WAVE } })
        assertFalse("sliding down", own { v -> v.runUntil { it.elf.pose == Elf.Pose.SLIDE && it.elf.lift > 0f } })
        assertFalse("riding", own { v -> v.runUntil { it.elf.x > 600f }; v.goHome(); v.runUntil(30f) { it.elf.riding } })
        assertFalse("gone", own { v -> v.runUntil { it.elf.x > 600f }; v.goHome(); v.runUntil(30f) { it.elf.gone } })
        assertFalse("no visit", scene().thomasFrom(null).own)
        // Busy on the ground he is the band's, as in 2.5.0: the band is up for him and draws him.
        val busy = visitOnG()
        busy.runUntil { it.elf.pose == Elf.Pose.SIT }
        val s = scene().thomasFrom(busy)
        assertTrue(s.elfInOthers)
        assertEquals(setOf(Win.GROUND), up(s))
        // Up a side he is drawn as before, in the side's window.
        val v = visitOnG()
        v.runUntil { it.elf.pose == Elf.Pose.WAVE }
        val side = scene().thomasFrom(v)
        assertTrue(side.elf)
        assertEquals(setOf(Win.RIGHT), up(side))
    }

    /**
     * Where it is put up: his box grown by 4 dp, and 32 dp more ahead of him as he walks (2.5.2), held inside the screen;
     * in a jump the jump's whole height and no lead.
     */
    @Test fun thomasWindowIsHisBoxGrownAndHeldInside() {
        for (density in listOf(1.5f, 3f)) {
            val geo = HolidayGeometry.of(Box(0, 0, 2560, 1600), statusBarH = 54, navInsetBottom = 84, density = density)
            val k = density / 1.5f
            val m = kotlin.math.ceil(4f * density).toInt()
            val lead = kotlin.math.ceil(32f * density).toInt()
            val v = visitOnG(density, geo)
            v.runUntil { it.elf.x > 1000f }
            assertEquals("he walks to the right", 1, v.elf.facing)
            val s = Scene().apply { access = true; shows = true }.thomasFrom(v, geo)
            val box = HolidayGeometry.thomas(v.elf.x, v.elf.y, density, 0, geo.top)
            assertEquals(Box(box.left - m, box.top - m, box.right + m + lead, box.bottom + m), ownBox(s))
            assertEquals("his feet on the ground", geo.groundY + kotlin.math.ceil(6f * k).toInt() + m, s.ownBottom)
            // A click's jump: a window put up in it holds all of it, from his feet on the ground, and has no lead.
            v.poke()
            v.run(0.5f)
            v.poke()
            val at = HolidayGeometry.thomas(v.elf.x, v.elf.groundY, density, 0, geo.top)
            val jump = Box(at.left - m, at.top - kotlin.math.ceil(22f * k).toInt() - m, at.right + m, at.bottom + m)
            var frames = 0
            while (v.elf.jumping) {
                val mid = Scene().apply { access = true; shows = true }.thomasFrom(v, geo)
                assertEquals(jump, ownBox(mid))
                assertTrue("he is inside it", mid.elfTop >= mid.ownTop && mid.elfBottom <= mid.ownBottom)
                v.step(frame)
                frames++
            }
            assertTrue(frames >= 16)
            val after = Scene().apply { access = true; shows = true }.thomasFrom(v, geo)
            assertEquals("back down, it is his box again", box.top - m, after.ownTop)
        }
        // Just past the left side's foot, where a click first does something: held at the screen's edge, the lead whole.
        val v = visitOnG()
        v.runUntil { it.pokeable }
        val s = scene().thomasFrom(v)
        assertTrue(s.own)
        assertEquals(0, s.ownLeft)
        assertEquals(kotlin.math.ceil(v.elf.x + 36f).toInt() + 6 + 48, s.ownRight)
    }

    // ---- 2.5.2: Thomas's own window moves in steps; 2.5.3: he changes hands in one frame of every window

    /**
     * One window on a screen that shows each window's frames late (2.5.3): a frame drawn shows from the time it is given,
     * and frames show in the order they were drawn; the screen shows the latest of them. [since]: the frame it was put up
     * or moved (or put up anew) in: it has shown a frame where it stands once one drawn since is on the screen.
     */
    private class OnScreen {
        var up = false
        var since = 0
        /** The screen shows him in it. */
        var shows = false
            private set
        private var shownUpTo = -1
        /** When the latest frame drawn shows. */
        var last = 0
            private set
        /** The frames on their way: when each shows, when it was drawn, and 1 with him in it. */
        private val due = ArrayDeque<IntArray>()

        fun draw(t: Int, him: Boolean, showsAt: Int) {
            last = maxOf(last, showsAt)
            due.addLast(intArrayOf(last, t, if (him) 1 else 0))
        }

        fun tick(t: Int) {
            while (due.isNotEmpty() && due.first()[0] <= t) {
                val d = due.removeFirst()
                shows = d[2] == 1
                shownUpTo = d[1]
            }
        }

        val shown: Boolean get() = up && shownUpTo >= since
    }

    /**
     * The layer's frames as far as Thomas goes, on a screen that shows each window's frames late ([OnScreen]): each by a
     * lag of its own, 1 to 3 frames ([lagged]; else 2 for every window; [lagOf] sets one window's, his own being
     * [Win.THOMAS]), except the frames of a swap made in one frame of all that have shown a frame of their own, which show
     * together 1 to 3 frames on (or once the earlier frames of each have, as a window's frames are applied in order), when
     * its commit is heard ([commits]: or never). Each of the others (the sides, the band) is a window of its own, up as
     * [HolidayLayerRules.up] says. Each frame the visit moves on, the layer fills in the scene from what it has heard
     * ([heard]: or nothing of a window's frame on the screen), puts his window where the steps say, makes the swap they ask
     * for as the layer does ([adds]: or Android won't have it; a window he is in that has shown no frame yet leaves it for
     * a later frame), and every window that is up draws once: his own draws him or nothing ([HolidayLayerRules.Steps.draws]),
     * each of the others him while he is theirs ([Scene.elfInOthers]) and in it. What each drew, and what the screen
     * showed, frame by frame: him in his own window, in the others (in one of them at least), or both.
     */
    private inner class Frames(
        val v: Visit,
        val geo: HolidayGeometry.Windows = g,
        val commits: Boolean = true,
        val adds: Boolean = true,
        val heard: Boolean = true,
        val lagged: Boolean = true,
        seed: Int = 1,
        val lagOf: (Win) -> Int? = { null },
    ) {
        val s = Scene().apply { access = true; shows = true }
        private val facts = Steps.Facts()
        private val random = Random(seed)
        /** His window drew him in that frame; the others did; his window was moved (or put up anew) in it. */
        val own = ArrayList<Boolean>()
        val others = ArrayList<Boolean>()
        val moved = ArrayList<Boolean>()
        /** Where his window was in each frame; null: none. */
        val at = ArrayList<Box?>()
        /** In how many of his window and the others the screen showed him as each frame began; and whether his own was one. */
        val seen = ArrayList<Int>()
        val ownSeen = ArrayList<Boolean>()
        /** Each frame's step as the layer left it, for a failure's message. */
        val steps = ArrayList<String>()
        /** The windows up in each frame, his own included. */
        val ups = ArrayList<Set<Win>>()
        private val mine = OnScreen()
        private val wins = java.util.EnumMap<Win, OnScreen>(Win::class.java).apply {
            for (w in Win.entries) if (w != Win.THOMAS) put(w, OnScreen())
        }
        private var before: Set<Win> = emptySet()
        /** A window put up after his own lies over it. */
        var covered = false
        private var t = 0
        private var drew = 0
        private var handedAt = Int.MAX_VALUE
        private var pending = 0
        private var commitAt = 0

        private fun lag(w: Win) = lagOf(w) ?: if (lagged) 1 + random.nextInt(3) else 2

        private fun shown(w: Win) = heard && (if (w == Win.THOMAS) mine.shown else wins.getValue(w).shown)

        fun frame() {
            v.step(frame)
            t++
            // The screen as this frame begins, and what the layer hears of it.
            mine.tick(t)
            for (o in wins.values) o.tick(t)
            seen += (if (mine.shows) 1 else 0) + (if (wins.values.any { it.shows }) 1 else 0)
            ownSeen += mine.shows
            if (pending != 0 && t >= commitAt) {
                if (commits) s.steps.committed(pending)
                pending = 0
            }
            facts.now = t * 1000L / 30
            facts.drew = drew
            facts.handed = handedAt < t
            facts.othersShown = HolidayLayerRules.ready(s, geo, before, wins.keys.filterTo(HashSet()) { shown(it) })
            facts.ownShown = shown(Win.THOMAS)
            facts.covered = covered
            val inOthers = s.elfInOthers
            val stack = s.steps.stack
            HolidayLayerRules.thomas(s, v, geo, 0, facts)
            val up = HolidayLayerRules.up(s, geo)
            // His window up where the steps say, moved, put up anew on top, or gone; each of the others up or not.
            val place = if (s.own) ownBox(s) else null
            val last = at.lastOrNull()
            val move = place != null && last != null && (place != last || s.steps.stack != stack)
            if (place != null && !mine.up) {
                mine.up = true
                mine.since = t
            } else if (move) mine.since = t
            else if (place == null && mine.up) {
                mine.up = false
                mine.draw(t, false, t + lag(Win.THOMAS))
            }
            for ((w, o) in wins) {
                if (w in up && !o.up) {
                    o.up = true
                    o.since = t
                } else if (w !in up && o.up) {
                    o.up = false
                    o.draw(t, false, t + lag(w))
                }
            }
            // The swap asked for, as the layer makes it: the next frame of every window that has shown one of its own,
            // shown together; not yet while one he is in hasn't; where Android won't have it, the overlap.
            var together = -1
            val group = HashSet<Win>()
            if (s.steps.swap != Steps.Swap.NONE) {
                val lightsUp = Win.LIGHTS in up
                val ready = shown(Win.THOMAS) && up.all { w ->
                    w == Win.THOMAS || !s.thomasIn(HolidayLayerRules.boxOf(w, geo, lightsUp)) || shown(w)
                }
                if (!adds) s.swapped(false)
                else if (!ready) s.steps.notYet()
                else {
                    val id = s.swapped(true)
                    for (w in up) if (w != Win.THOMAS && shown(w)) group += w
                    // A window's frames are applied in order: one transaction for all waits for each one's earlier frames.
                    pending = id
                    commitAt = maxOf(t + 1 + random.nextInt(3), mine.last, group.maxOfOrNull { wins.getValue(it).last } ?: 0)
                    together = commitAt
                }
            }
            if (!inOthers && s.elfInOthers) handedAt = t
            if (inOthers && !s.elfInOthers) handedAt = Int.MAX_VALUE
            val ownDraws = s.own && s.steps.draws
            if (mine.up) {
                mine.draw(t, ownDraws, if (together >= 0) together else t + lag(Win.THOMAS))
                drew++
            }
            var othersDraw = false
            for ((w, o) in wins) if (o.up) {
                val him = s.elfInOthers && s.thomasIn(HolidayLayerRules.boxOf(w, geo, Win.LIGHTS in up))
                othersDraw = othersDraw || him
                o.draw(t, him, if (together >= 0 && w in group) together else t + lag(w))
            }
            own += ownDraws
            others += othersDraw
            moved += move
            at += place
            ups += up.toSet()
            before = up.toSet()
            steps += "${s.steps.phase} ${s.steps.hold}${if (together >= 0) " swap" else ""} ${up.joinToString(",") { it.name.lowercase() }}"
        }

        /** The steps around frame [i], from the first the screen showed him in, for a failure's message. */
        fun around(i: Int): String {
            val k = i + seen.indexOfFirst { it > 0 }.coerceAtLeast(0)
            return (maxOf(0, k - 6)..minOf(steps.size - 1, k + 2)).joinToString("; ") { "$it: ${seen[it]} ${steps[it]}" }
        }

        fun run(seconds: Float) = repeat(kotlin.math.round(seconds / frame).toInt()) { frame() }

        fun runUntil(most: Float = 300f, until: () -> Boolean) {
            var t = 0f
            while (!until()) {
                assertTrue("not within $most s", t < most)
                frame()
                t += frame
            }
        }

        fun still() = runUntil(3f) { s.steps.placed && s.steps.phase == Steps.Phase.STILL }

        /** A click on him as soon as one does something: what he did. */
        fun poke(): Poke {
            runUntil(60f) { v.pokeable }
            return v.poke()!!
        }

        /** Half a minute of his round: walks and steps, a turn, a jump, the shovel, and his window back after it. */
        fun round() {
            run(3f)
            assertEquals(Poke.TURN, poke())
            run(3f)
            assertEquals(Poke.JUMP, poke())
            run(3f)
            assertEquals(Poke.SHOVEL, poke())
            run(1f)
            assertFalse("busy, he has none of his own", s.own)
            runUntil(60f) { s.steps.placed && s.steps.phase == Steps.Phase.STILL }
            run(20f)
        }

        /** From the first frame the screen showed him in: in how many windows, frame by frame. */
        val shownIn: List<Int> get() = seen.drop(seen.indexOfFirst { it > 0 }.coerceAtLeast(0))

        val moves: Int get() = moved.count { it }
    }

    /** A step's window: his box [l] to [r] (50 high), and 50 more ahead of him while he walks that way ([lead]). */
    private fun Steps.at(l: Int, r: Int, lead: Int) {
        need(l, 0, r, 50)
        want(if (lead < 0) l - 50 else l, 0, if (lead > 0) r + 50 else r, 50)
    }

    private fun Steps.place() = Box(left, top, right, bottom)

    /** A frame for [Steps] alone: 33 ms and one frame of its window on, as [f] says otherwise. */
    private fun Steps.frame(f: Steps.Facts, way: Int = 1, wanted: Boolean = true) {
        f.now += 33
        f.drew++
        follow(wanted, way, f)
    }

    /**
     * The step itself, call by call (2.5.2, with 2.5.3's hand-overs): put up, it is up empty, the others having him, and
     * takes him in one frame with them once it and each of them have shown a frame of their own (the review's M1: their
     * first frames come in any order); once that is on the screen it has him alone.
     * It stands still while his box and its margin are inside it and the lead is ahead of him; once they would leave it,
     * the windows he is in come up for him without him, and once they have shown a frame of their own he is swapped to
     * them in one frame; once that is on the screen it is moved, once, to his box and the lead ahead; once it has shown a
     * frame there he is swapped back in one frame; once that is on the screen, still.
     */
    @Test fun aStepHandsHimOverInOneFrameMovesOnceAndHandsHimBack() {
        val st = Steps()
        val f = Steps.Facts()
        st.at(100, 200, 1)
        st.frame(f)
        assertTrue(st.placed)
        assertEquals("put up at his box and the lead", Box(100, 0, 250, 50), st.place())
        assertEquals(Steps.Phase.MOVING, st.phase)
        assertEquals("empty: the others have him", Steps.Hold.OTHERS, st.hold)
        assertFalse(st.draws)
        assertTrue("they are up for him", st.handing)
        st.frame(f)
        assertEquals("nothing until it has shown a frame of its own", Steps.Swap.NONE, st.swap)
        f.ownShown = true
        st.frame(f)
        assertEquals("nor until the others have", Steps.Swap.NONE, st.swap)
        assertEquals(Steps.Phase.MOVING, st.phase)
        f.ownShown = false
        f.othersShown = true
        st.frame(f)
        assertEquals("nor with only they", Steps.Swap.NONE, st.swap)
        f.ownShown = true
        st.frame(f)
        assertEquals(Steps.Phase.BACK, st.phase)
        assertEquals("then he is swapped to it in one frame", Steps.Swap.TO_OWN, st.swap)
        assertEquals(Steps.Hold.OTHERS, st.hold)
        val id = st.swapped(true)
        assertEquals("from that frame it has him and the others don't", Steps.Hold.OWN, st.hold)
        assertTrue(st.draws)
        assertTrue(st.shown)
        assertTrue("they stay up until it is on the screen", st.handing)
        st.frame(f)
        assertEquals(Steps.Phase.BACK, st.phase)
        st.committed(id)
        st.frame(f)
        assertEquals(Steps.Phase.STILL, st.phase)
        assertFalse(st.handing)
        assertEquals(1, st.synced)
        // He walks into the lead: it stands still.
        st.at(150, 250, 1)
        st.frame(f)
        assertEquals(Steps.Phase.STILL, st.phase)
        // A pixel more and he would leave it: the windows he is in come up for him, without him yet.
        f.othersShown = false
        st.at(151, 251, 1)
        st.frame(f)
        assertEquals(Steps.Phase.HANDING, st.phase)
        assertEquals(Steps.Hold.OWN, st.hold)
        assertTrue(st.handing)
        assertEquals(Steps.Swap.NONE, st.swap)
        st.at(152, 252, 1)
        st.frame(f)
        assertEquals("not before they have shown a frame of their own", Steps.Swap.NONE, st.swap)
        f.othersShown = true
        st.at(153, 253, 1)
        st.frame(f)
        assertEquals(Steps.Swap.TO_OTHERS, st.swap)
        val id2 = st.swapped(true)
        assertEquals(Steps.Hold.OTHERS, st.hold)
        assertFalse(st.draws)
        st.at(154, 254, 1)
        st.frame(f)
        assertEquals("not moved before that frame is on the screen", Box(100, 0, 250, 50), st.place())
        st.committed(id2)
        st.at(155, 255, 1)
        st.frame(f)
        assertEquals(Steps.Phase.MOVING, st.phase)
        assertEquals("moved once, to his box and the lead now", Box(155, 0, 305, 50), st.place())
        assertEquals(1, st.moves)
        // Moved, it has shown no frame there yet.
        f.ownShown = false
        st.at(156, 256, 1)
        st.frame(f)
        assertEquals(Steps.Swap.NONE, st.swap)
        assertFalse(st.draws)
        f.ownShown = true
        st.frame(f)
        assertEquals(Steps.Swap.TO_OWN, st.swap)
        st.committed(st.swapped(true))
        st.frame(f)
        assertEquals(Steps.Phase.STILL, st.phase)
        assertEquals(3, st.synced)
        assertEquals(0, st.fallbacks)
        assertEquals(1, st.moves)
        // He stands, and turns: no lead is asked for, and it stands still.
        st.frame(f, way = 0)
        assertEquals(Steps.Phase.STILL, st.phase)
        // He walks the other way, his lead behind him: a step, though all of him is inside.
        st.at(160, 260, -1)
        st.frame(f, way = -1)
        assertEquals(Steps.Phase.HANDING, st.phase)
        st.frame(f, way = -1)
        st.committed(st.swapped(true))
        st.frame(f, way = -1)
        assertEquals(Box(110, 0, 260, 50), st.place())
        assertEquals(-1, st.lead)
        // Gone: put up again where he is, and that is no move.
        st.gone()
        assertFalse(st.placed)
        st.at(400, 500, 0)
        st.frame(f, way = 0)
        assertEquals(Box(400, 0, 500, 50), st.place())
        assertEquals(2, st.moves)
    }

    /**
     * Where a swap in one frame can't be had it is 2.5.2's overlap, and counted (2.5.3): Android won't have a window in it,
     * its frame is never heard of on the screen, the others or his own window show no frame of their own within half a
     * second, or the layer doesn't answer. Both draw him until the one taking him has drawn him, so he is never lost, and
     * the step goes on to its end: nothing waits for ever.
     */
    @Test fun aSwapThatCantBeHadInOneFrameIsTheOverlap() {
        val st = Steps()
        val f = Steps.Facts().apply { ownShown = true; othersShown = true }
        st.at(100, 200, 1)
        st.frame(f)
        st.frame(f)
        st.committed(st.swapped(true))
        st.frame(f)
        assertEquals(Steps.Phase.STILL, st.phase)
        // Android won't have a window in it: both draw him until the others have drawn him; it is moved once it has drawn
        // a frame without him.
        st.at(151, 251, 1)
        st.frame(f)
        f.othersShown = true
        st.frame(f)
        assertEquals(Steps.Swap.TO_OTHERS, st.swap)
        assertEquals(0, st.swapped(false))
        assertEquals(Steps.Hold.BOTH, st.hold)
        assertTrue(st.draws)
        assertFalse(st.shown)
        assertEquals(1, st.fallbacks)
        st.frame(f)
        assertEquals("until the others have drawn him", Steps.Hold.BOTH, st.hold)
        f.handed = true
        st.frame(f)
        assertEquals(Steps.Hold.OTHERS, st.hold)
        assertEquals("not moved before it has drawn a frame without him", 0, st.moves)
        st.frame(f)
        assertEquals(1, st.moves)
        assertEquals(Steps.Phase.MOVING, st.phase)
        f.handed = false
        // The swap back's frame is never heard of on the screen: half a second on, both draw him; once it has drawn him, still.
        f.ownShown = false
        st.frame(f)
        f.ownShown = true
        st.frame(f)
        assertEquals(Steps.Swap.TO_OWN, st.swap)
        assertTrue(st.swapped(true) != 0)
        st.frame(f)
        assertEquals(Steps.Hold.OWN, st.hold)
        f.now += Steps.WAIT_MS
        st.frame(f)
        assertEquals(Steps.Hold.BOTH, st.hold)
        assertEquals(2, st.fallbacks)
        st.frame(f)
        assertEquals(Steps.Hold.OWN, st.hold)
        assertEquals(Steps.Phase.STILL, st.phase)
        // The others show no frame of their own: half a second on, the overlap.
        f.othersShown = false
        st.at(400, 500, 1)
        st.frame(f)
        assertEquals(Steps.Phase.HANDING, st.phase)
        st.frame(f)
        assertEquals(Steps.Hold.OWN, st.hold)
        f.now += Steps.WAIT_MS
        st.frame(f)
        assertEquals(Steps.Hold.BOTH, st.hold)
        assertEquals(3, st.fallbacks)
        f.handed = true
        st.frame(f)
        st.frame(f)
        assertEquals(2, st.moves)
        f.handed = false
        // Its own frame where it stands now is never heard of: half a second on, once it has drawn one, back by the overlap.
        f.ownShown = false
        st.frame(f)
        assertEquals(Steps.Phase.MOVING, st.phase)
        f.now += Steps.WAIT_MS
        st.frame(f)
        assertEquals(Steps.Phase.BACK, st.phase)
        assertEquals(Steps.Hold.BOTH, st.hold)
        assertEquals(4, st.fallbacks)
        st.frame(f)
        assertEquals(Steps.Phase.STILL, st.phase)
        assertEquals(Steps.Hold.OWN, st.hold)
        // A swap asked for and not answered: none was made, and the next frame takes it as refused.
        f.ownShown = true
        f.othersShown = true
        st.at(551, 651, 1)
        st.frame(f)
        st.frame(f)
        assertEquals(Steps.Swap.TO_OTHERS, st.swap)
        st.frame(f)
        assertEquals(Steps.Swap.NONE, st.swap)
        assertEquals(Steps.Hold.BOTH, st.hold)
        assertEquals(5, st.fallbacks)
        assertEquals("only the first swap back was had in one frame", 1, st.synced)
    }

    /**
     * Busy, up a side or off with Santa, he leaves his own window (2.5.3): it stays where it is, with him in it, until the
     * windows he is in are up for him and have shown a frame of their own; they take him in one frame with it letting go,
     * and once that is on the screen it goes. Back on his feet before anything changed hands, it stays. Gone (no visit),
     * it goes at once.
     */
    @Test fun heLeavesHisWindowInOneFrameAndThenItGoes() {
        val v = visitOnG()
        v.runUntil { it.elf.x > 600f }
        val s = scene().stillFrom(v)
        assertTrue(s.ownShown)
        val box = ownBox(s)
        assertEquals(Poke.TURN, v.poke())
        v.run(1f)
        assertEquals(Poke.JUMP, v.poke())
        v.run(1f)
        assertEquals(Poke.SHOVEL, v.poke())
        v.step(frame)
        assertFalse("busy", v.pokeable)
        val f = Steps.Facts().apply { ownShown = true }
        HolidayLayerRules.thomas(s, v, g, 0, f)
        assertEquals(Steps.Phase.LEAVING, s.steps.phase)
        assertTrue("it stays where it was", s.own)
        assertEquals(box, ownBox(s))
        assertTrue("with him in it", s.ownShown && s.steps.draws)
        assertFalse(s.elfInOthers)
        assertEquals("the band comes up for him, without him", setOf(Win.THOMAS, Win.GROUND), up(s))
        HolidayLayerRules.thomas(s, v, g, 0, f)
        assertEquals("not before it has shown a frame of its own", Steps.Swap.NONE, s.steps.swap)
        f.othersShown = true
        HolidayLayerRules.thomas(s, v, g, 0, f)
        assertEquals(Steps.Swap.TO_OTHERS, s.steps.swap)
        val id = s.swapped(true)
        assertTrue(s.elfInOthers)
        assertFalse(s.steps.draws)
        HolidayLayerRules.thomas(s, v, g, 0, f)
        assertTrue("up until that frame is on the screen", s.own)
        s.steps.committed(id)
        HolidayLayerRules.thomas(s, v, g, 0, f)
        assertFalse("then it goes", s.own)
        assertTrue(s.elfInOthers)
        assertEquals(setOf(Win.GROUND), up(s))
        assertEquals(0, s.steps.fallbacks)

        // Back on his feet before anything changed hands: it stays as it was.
        val st = Steps()
        val sf = Steps.Facts().apply { ownShown = true; othersShown = true }
        st.at(100, 200, 1)
        st.frame(sf)
        st.frame(sf)
        st.committed(st.swapped(true))
        st.frame(sf)
        st.frame(sf, wanted = false)
        assertEquals(Steps.Phase.LEAVING, st.phase)
        st.frame(sf)
        assertEquals(Steps.Phase.STILL, st.phase)
        assertEquals(Steps.Hold.OWN, st.hold)
        // Gone: nobody to hand over, it goes at once.
        val gone = scene().stillFrom(v.apply { runUntil(300f) { it.pokeable } })
        assertTrue(gone.own)
        HolidayLayerRules.thomas(gone, null, g, 0)
        assertFalse(gone.own)
        assertFalse(gone.steps.placed)
    }

    /**
     * A window put up after his own lies over it, and would draw what is behind him over him (2.5.3): in a step, the others
     * take him, it goes and is put up anew on top ([Steps.stack]), empty, and takes him back once it has shown a frame;
     * never two windows of his, and no move.
     */
    @Test fun aWindowOverHisPutsHisUpAgainOnTopInAStep() {
        val v = visitOnG()
        v.runUntil { it.elf.x > 600f }
        val f = Frames(v)
        f.still()
        val stack = f.s.steps.stack
        val moves = f.s.steps.moves
        val from = f.seen.size
        f.covered = true
        f.frame()
        assertEquals(Steps.Phase.HANDING, f.s.steps.phase)
        // Once put up again it lies over the band: no longer covered.
        f.runUntil(2f) { f.s.steps.stack != stack }
        f.covered = false
        f.still()
        assertEquals(stack + 1, f.s.steps.stack)
        assertEquals("no move", moves, f.s.steps.moves)
        assertEquals(listOf(1), f.seen.subList(from, f.seen.size).distinct())
        assertEquals(0, f.s.steps.fallbacks)
    }

    /**
     * Measured (2.5.2): over 10 s of a walk his window moves about once a second (at most 12 times), each time to his box
     * and the lead ahead, and stands still between; while he stands it doesn't move at all. Both densities.
     */
    @Test fun hisWindowStepsAboutOnceASecondAndNeverWhileHeStands() {
        for (density in listOf(1.5f, 3f)) {
            val geo = HolidayGeometry.of(Box(0, 0, 2560, 1600), statusBarH = 54, navInsetBottom = 84, density = density)
            val m = kotlin.math.ceil(4f * density).toInt()
            val lead = kotlin.math.ceil(32f * density).toInt()
            val v = visitOnG(density, geo)
            v.runUntil { it.pokeable }
            val f = Frames(v, geo)
            f.still()
            val from = f.moved.size
            repeat(300) {
                f.frame()
                assertEquals("he walks all along", Elf.Pose.WALK, v.elf.pose)
                assertTrue(f.s.own)
                if (f.moved.last()) {
                    val box = HolidayGeometry.thomas(v.elf.x, v.elf.y, density, 0, geo.top)
                    assertEquals("to his box and the lead ahead", box.right + m + lead, f.at.last()!!.right)
                    assertEquals(box.left - m, f.at.last()!!.left)
                }
            }
            val walked = f.moved.subList(from, f.moved.size).count { it }
            assertTrue("$walked moves in 10 s at $density", walked in 6..12)
            // Standing in his round: none.
            f.runUntil { v.elf.doing == Elf.Pose.STAND && v.elf.pose == Elf.Pose.STAND }
            f.still()
            val stood = f.moved.size
            var frames = 0
            while (v.elf.pose == Elf.Pose.STAND) {
                f.frame()
                frames++
            }
            assertTrue("he stood $frames frames", frames >= 15)
            assertEquals("no move while he stands", 0, f.moved.subList(stood, f.moved.size - 1).count { it })
        }
    }

    /**
     * A click's turn: no step while he stands facing the other way, one as he walks off that way, the lead then ahead of
     * him on the other side. A click's jump: one step to the jump's window, which holds all of it and stands still while
     * he is up, and one as he walks on.
     */
    @Test fun aTurnAndAJumpStepOnceEach() {
        val v = visitOnG()
        v.runUntil { it.elf.x > 600f }
        val f = Frames(v)
        f.still()
        val before = f.moves
        assertEquals(Poke.TURN, v.poke())
        while (v.elf.pose == Elf.Pose.STAND) f.frame()
        assertEquals("none while he turns", before, f.moves)
        f.runUntil(1f) { f.moves > before }
        f.still()
        assertEquals("one as he walks the other way", before + 1, f.moves)
        assertEquals(-1, f.s.steps.lead)
        val box = HolidayGeometry.thomas(v.elf.x, v.elf.y, 1.5f, 0, g.top)
        assertTrue("the lead ahead of him", f.at.last()!!.left < box.left - 6 - 20)
        // The jump.
        f.run(0.2f)
        f.still()
        val walked = f.moves
        assertEquals(Poke.JUMP, v.poke())
        f.frame()
        assertEquals(Steps.Phase.HANDING, f.s.steps.phase)
        f.runUntil(1f) { f.s.steps.phase == Steps.Phase.STILL && v.elf.jumping }
        assertEquals("one step into the jump's window", walked + 1, f.moves)
        val jump = f.at.last()!!
        while (v.elf.jumping) {
            f.frame()
            assertEquals("it stands still while he is up", jump, f.at.last())
            assertTrue("and holds him", f.s.elfTop >= jump.top && f.s.elfBottom <= jump.bottom)
        }
        f.runUntil(1f) { f.moves > walked + 1 }
        assertEquals("and one as he walks on", walked + 2, f.moves)
    }

    /**
     * Measured on a screen that shows each window's frames late, each by a lag of its own (2.5.3): over half a minute of
     * walks and steps, a turn, a jump, the shovel and his window coming back after it, at both densities, the screen shows
     * him in exactly one window in every frame: never twice, never in none. His window is moved only while the screen shows
     * nothing of him in it, draws nothing in the frame it is moved in, and every hand-over was one frame of both.
     */
    @Test fun onAScreenThatShowsEachWindowLateHeIsInExactlyOneWindowInEveryFrame() {
        // Each window's frames late by 1 to 3 at random, from 16 starts; and every one of the others later than his own,
        // and his own later than they: their first frames come in any order (the review's M1).
        val lags: List<Pair<String, (Win) -> Int?>> = (1..16).map { "seed $it" to { _: Win -> null } } +
            ("theirs later" to { w: Win -> if (w == Win.THOMAS) 1 else 3 }) +
            ("his later" to { w: Win -> if (w == Win.THOMAS) 3 else 1 })
        for (density in listOf(1.5f, 3f)) for ((i, lag) in lags.withIndex()) {
            val geo = HolidayGeometry.of(Box(0, 0, 2560, 1600), statusBarH = 54, navInsetBottom = 84, density = density)
            val v = visitOnG(density, geo)
            v.runUntil { it.elf.x > 600f * density / 1.5f }
            val f = Frames(v, geo, seed = i + 1, lagOf = lag.second)
            val run = "$density, ${lag.first}"
            f.round()
            assertTrue("$run: it stepped, ${f.moves}", f.moves >= 15)
            f.exactlyOnce(run)
            assertEquals(run, 0, f.s.steps.fallbacks)
            assertTrue("$run: ${f.s.steps.synced} swaps in one frame", f.s.steps.synced >= 2 * f.moves)
        }
    }

    /** On the screen he was in exactly one of his window and the others in every frame, and never moved in his own. */
    private fun Frames.exactlyOnce(run: String) {
        val shown = shownIn
        for (i in shown.indices) assertEquals("$run: in frame $i: ${around(i)}", 1, shown[i])
        for (i in moved.indices) if (moved[i]) {
            assertFalse("$run: moved in frame $i with him on the screen in it", ownSeen[i])
            assertFalse("$run: moved in frame $i drawing him", own[i])
        }
    }

    /**
     * His window and the band come up in one frame (the layer shown again with him on the ground, or a visit's first
     * frames there): each one's first frame comes when the system's does, in any order, and he is swapped to his own only
     * once both have shown one (the review's M1). Before 2.5.3's fix round the first to show had him asked for, the band
     * couldn't be in it, and it was the overlap.
     */
    @Test fun hisWindowAndTheBandComingUpTogetherHandHimOverOnceBothHaveShown() {
        for (bandLater in listOf(true, false)) {
            val v = visitOnG()
            v.runUntil { it.elf.x > 600f }
            val f = Frames(v, lagged = false, lagOf = { w -> if ((w == Win.GROUND) == bandLater) 4 else 1 })
            f.frame()
            assertEquals("both up in the first frame", setOf(Win.THOMAS, Win.GROUND), f.ups.first())
            f.still()
            f.exactlyOnce("band later: $bandLater")
            assertEquals(0, f.s.steps.fallbacks)
            assertEquals(1, f.s.steps.synced)
        }
    }

    /**
     * A click's jump near a side's foot on bare ground (the review's M1): the band comes for the step and takes him; while
     * his window is moved to the jump's he rises over the band into the side's window, which comes up for him then; he is
     * swapped back only once that one has shown a frame too, whichever of them is slower.
     */
    @Test fun aJumpIntoASidesWindowWaitsForItsFirstFrame() {
        for (sideLag in listOf(4, 1)) {
            val v = visitOnG()
            v.runUntil { it.pokeable }
            val f = Frames(v, lagged = false, lagOf = { w -> if (w == Win.LEFT) sideLag else 1 })
            f.still()
            assertEquals(Poke.TURN, v.poke())
            f.frame()
            assertEquals(Poke.JUMP, v.poke())
            val from = f.ups.size
            f.runUntil(2f) { !v.elf.jumping }
            f.still()
            assertTrue("he rose into the left side's window: ${f.steps.drop(from)}", f.ups.drop(from).any { Win.LEFT in it })
            f.exactlyOnce("side's lag $sideLag")
            assertEquals(0, f.s.steps.fallbacks)
        }
    }

    /**
     * A swap the layer can't make in the frame it is asked for (the review's M1: a window he steps into in that very frame,
     * or one whose first frame isn't on the screen yet) is asked for again in a later frame, and only half a second into
     * the hand-over is it the overlap; nothing changes hands meanwhile. Moved away from him meanwhile, it steps on first.
     */
    @Test fun aSwapTheLayerCantMakeYetIsAskedAgainAndOnlyLateTheOverlap() {
        val st = Steps()
        val f = Steps.Facts().apply { ownShown = true; othersShown = true }
        st.at(100, 200, 1)
        st.frame(f)
        st.frame(f)
        assertEquals(Steps.Swap.TO_OWN, st.swap)
        st.notYet()
        assertEquals("nothing changed hands", Steps.Hold.OTHERS, st.hold)
        assertEquals(Steps.Phase.BACK, st.phase)
        st.frame(f)
        assertEquals("asked again", Steps.Swap.TO_OWN, st.swap)
        st.notYet()
        f.othersShown = false
        st.frame(f)
        assertEquals("not while one he is in hasn't shown a frame", Steps.Swap.NONE, st.swap)
        f.othersShown = true
        st.frame(f)
        st.committed(st.swapped(true))
        st.frame(f)
        assertEquals(Steps.Phase.STILL, st.phase)
        assertEquals(0, st.fallbacks)
        // Handing him to the others: the same.
        st.at(151, 251, 1)
        st.frame(f)
        st.frame(f)
        assertEquals(Steps.Swap.TO_OTHERS, st.swap)
        st.notYet()
        assertEquals(Steps.Hold.OWN, st.hold)
        st.frame(f)
        assertEquals(Steps.Swap.TO_OTHERS, st.swap)
        st.committed(st.swapped(true))
        st.frame(f)
        assertEquals(Steps.Phase.MOVING, st.phase)
        // Back, not made yet, and he walks out of it meanwhile: it steps on, empty, and is shown there first.
        st.frame(f)
        assertEquals(Steps.Swap.TO_OWN, st.swap)
        st.notYet()
        val moves = st.moves
        st.at(260, 360, 1)
        st.frame(f)
        assertEquals(Steps.Phase.MOVING, st.phase)
        assertEquals(moves + 1, st.moves)
        assertEquals(Steps.Hold.OTHERS, st.hold)
        // Never made: half a second into the hand-over, the overlap.
        st.frame(f)
        assertEquals(Steps.Swap.TO_OWN, st.swap)
        st.notYet()
        repeat(3) {
            st.frame(f)
            st.notYet()
        }
        assertEquals(0, st.fallbacks)
        f.now += Steps.WAIT_MS
        st.frame(f)
        assertEquals(Steps.Swap.NONE, st.swap)
        assertEquals(Steps.Hold.BOTH, st.hold)
        assertEquals(1, st.fallbacks)
        st.frame(f)
        assertEquals(Steps.Phase.STILL, st.phase)
        assertEquals(Steps.Hold.OWN, st.hold)
    }

    /**
     * His window is put up again on top only for a window added after it that lies over it (the review's L3): the lights
     * under the bar and a side far from him leave it be, since putting it up again is a step and a new window list for
     * every accessibility service. One not up, or added before it, doesn't count either.
     */
    @Test fun onlyAWindowOverHisPutsHisUpAgain() {
        val onGround = Box(1170, g.groundY - 80, 1290, g.groundY + 10)
        val all = Win.entries.filterTo(HashSet()) { it != Win.THOMAS }
        assertTrue("the band lies over it", HolidayLayerRules.covered(onGround, setOf(Win.GROUND), all, g))
        assertFalse("the lights don't", HolidayLayerRules.covered(onGround, setOf(Win.LIGHTS), all, g))
        assertFalse("nor the sides", HolidayLayerRules.covered(onGround, setOf(Win.LEFT, Win.RIGHT), all, g))
        assertFalse("the band not up", HolidayLayerRules.covered(onGround, setOf(Win.GROUND), all - Win.GROUND, g))
        assertFalse("the band added before it", HolidayLayerRules.covered(onGround, setOf(Win.LEFT), all, g))
        // In a jump at the left side's foot, the left side lies over it.
        val jumping = Box(0, g.ground.top - 40, 120, g.groundY + 10)
        assertTrue(HolidayLayerRules.covered(jumping, setOf(Win.LEFT), all, g))
        assertFalse(HolidayLayerRules.covered(jumping, setOf(Win.RIGHT), all, g))
        // The sides under the lights while they are up.
        val high = Box(100, g.lights.top, 200, g.lights.bottom)
        assertTrue(HolidayLayerRules.covered(high, setOf(Win.LEFT), setOf(Win.LEFT), g))
        assertFalse(HolidayLayerRules.covered(high, setOf(Win.LEFT), setOf(Win.LEFT, Win.LIGHTS), g))
    }

    /**
     * Where no swap in one frame can be had, the overlap (2.5.3: Android won't have a window in it; nothing is heard of a
     * frame on the screen; or of the swap's commit), on a screen that shows every window's frames as late as the others:
     * he is in both for a frame or two at each hand-over (as in 2.5.2), never in none, and his window still steps after
     * him, through a turn, a jump and the shovel, and comes back after it.
     */
    @Test fun withoutASwapInOneFrameHeIsNeverLostAndNothingWaitsForEver() {
        for (way in listOf("refused", "never committed", "nothing heard")) {
            val v = visitOnG()
            v.runUntil { it.elf.x > 600f }
            val f = when (way) {
                "refused" -> Frames(v, adds = false, lagged = false)
                "never committed" -> Frames(v, commits = false, lagged = false)
                else -> Frames(v, heard = false, commits = false, lagged = false)
            }
            f.round()
            assertTrue("$way: it stepped, ${f.moves}", f.moves >= 8)
            val shown = f.shownIn
            for (i in shown.indices) assertTrue("$way: in frame $i: ${f.around(i)}", shown[i] >= 1)
            // What 2.5.2 showed at every step: him in both, darker and doubled, for a frame or two.
            assertTrue("$way: doubled", shown.count { it == 2 } >= f.moves)
            assertTrue("$way: ${f.s.steps.fallbacks}", f.s.steps.fallbacks >= 2 * f.moves)
            assertEquals(way, 0, f.s.steps.synced)
        }
    }

    private fun Visit.run(seconds: Float) = repeat(kotlin.math.round(seconds / frame).toInt()) { step(frame) }

    /**
     * Android adds up the opacity of one app's untouchable windows over a point and drops a touch through them above 0.8:
     * no two untouchable windows that are up together overlap. Thomas's own takes its touches and passes none on, so it
     * may lie over any of them. Swept over scenes of every effect, with Thomas on the ground, up a side and nowhere.
     */
    @Test fun noTwoUntouchableWindowsOverlap() {
        val onGround = visitOnG().apply { runUntil { it.elf.x > 300f } }
        val nearRight = visitOnG().apply { runUntil { it.elf.x > 2400f } }
        val upSide = visitOnG().apply { runUntil { it.elf.pose == Elf.Pose.WAVE } }
        var overlapsSeen = 0
        for (bits in 0 until (1 shl 8)) for (who in listOf(null, onGround, nearRight, upSide)) for (shown in listOf(false, true)) {
            val s = scene {
                lights = bits and 1 != 0
                snowLeft = bits and 2 != 0
                snowRight = bits and 4 != 0
                snowGround = bits and 8 != 0
                drift = bits and 16 != 0
                confetti = bits and 32 != 0
                if (bits and 64 != 0) actor(2400, 600, 2500, 700)
                if (bits and 128 != 0) actor(1200, g.groundY - 90, 1260, g.groundY)
            }.let { if (shown) it.stillFrom(who) else it.thomasFrom(who) }
            val b = boxes(s)
            val untouchable = b.filterKeys { !it.touchable }.entries.toList()
            for (i in untouchable.indices) for (j in i + 1 until untouchable.size) {
                val (wa, ba) = untouchable[i]
                val (wb, bb) = untouchable[j]
                assertFalse("$wa $ba and $wb $bb (scene $bits)", ba.intersects(bb))
            }
            if (Win.THOMAS in b && b.any { (w, box) -> w != Win.THOMAS && box.intersects(b.getValue(Win.THOMAS)) }) overlapsSeen++
        }
        assertTrue("his own window does lie over the others", overlapsSeen > 0)
        // Only his own takes touches.
        assertEquals(listOf(Win.THOMAS), Win.entries.filter { it.touchable })
        assertEquals("BentoBar Thomas", Win.THOMAS.title)
    }

    /**
     * The windows he is in are ready to take him in one frame once each that is up has shown a frame of its own (2.5.3):
     * a window just put up shows its first frame when the system does, and he would be in none meanwhile. A window he is
     * not in, or one not up, doesn't count.
     */
    @Test fun theOthersAreReadyOnceEachHasShownAFrameOfItsOwn() {
        val v = visitOnG()
        v.runUntil { it.elf.lift > 0f }
        val s = scene().thomasFrom(v)
        assertFalse(s.own)
        val now = up(s)
        assertEquals(setOf(Win.GROUND), now)
        assertFalse("the band has shown nothing yet", HolidayLayerRules.ready(s, g, now, shown = emptySet()))
        assertTrue("it has", HolidayLayerRules.ready(s, g, now, shown = setOf(Win.GROUND)))
        assertTrue("the right side, not up, doesn't count", HolidayLayerRules.ready(s, g, now + Win.LIGHTS, shown = setOf(Win.GROUND)))
        // Nobody: nothing to wait for.
        val none = scene().thomasFrom(null)
        assertTrue(HolidayLayerRules.ready(none, g, up(none), shown = emptySet()))
    }

    /**
     * Handed from his own window to the ones he is in by the overlap (2.5.2's, the review's M2), his own lets him go only
     * once each of those has drawn a frame since: one that drew before the hand-back drew him not yet, and would leave him
     * out for a frame.
     */
    @Test fun theOverlapWaitsForAFrameDrawnSinceTheHandBack() {
        val h = HolidayLayerRules.HandBack()
        val frames = IntArray(Win.entries.size)
        frames[Win.RIGHT.ordinal] = 40
        frames[Win.GROUND.ordinal] = 41
        h.back(frames)
        assertFalse("the band drew before he was handed to it", h.drawnSince(Win.GROUND, 41))
        assertTrue("and once since", h.drawnSince(Win.GROUND, 42))
        h.added(Win.LEFT)
        assertFalse("a window just put up has drawn nothing", h.drawnSince(Win.LEFT, 0))
        assertTrue(h.drawnSince(Win.LEFT, 1))
        // Off the ground into the band that has drawn since the morning: not handed until it has drawn once more.
        val v = visitOnG()
        v.runUntil { it.elf.lift > 0f }
        val s = scene().thomasFrom(v)
        val now = up(s)
        fun since(f: IntArray) = Win.entries.filterTo(HashSet()) { h.drawnSince(it, f[it.ordinal]) }
        assertFalse(HolidayLayerRules.handed(s, g, now, since(frames)))
        frames[Win.GROUND.ordinal]++
        assertTrue(HolidayLayerRules.handed(s, g, now, since(frames)))
    }
}
