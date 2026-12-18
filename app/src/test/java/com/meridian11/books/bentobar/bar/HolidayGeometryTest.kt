package com.meridian11.books.bentobar.bar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the holiday effects' windows go (docs/design/2.4/holiday.md, "Windows" and "The ground"), and what the window
 * list says to them: a panel of the system's over a snow window, a full-screen app that kept the bar. The screen is the
 * Googlebook the effects were measured on: 2560 by 1600 px at 1.5 px per dp, a 54 px status bar, a taskbar whose
 * `navigationBars` inset is 84 px.
 */
class HolidayGeometryTest {
    private val screen = Box(0, 0, 2560, 1600)
    private val density = 1.5f
    private val g = HolidayGeometry.of(screen, statusBarH = 54, navInsetBottom = 84, density = density)

    @Test fun sidesAreASixthCappedAt300dp() {
        // 17% of the width, as the spec's table has it: 435 px here, under 300 dp (450 px).
        assertEquals(435, g.left.width())
        assertEquals(435, g.right.width())
        assertEquals(Box(0, 54, 435, g.left.bottom), g.left)
        assertEquals(Box(2560 - 435, 54, 2560, g.right.bottom), g.right)
        val wide = HolidayGeometry.of(Box(0, 0, 4000, 1600), 54, 84, density)
        assertEquals("300 dp at the most", 450, wide.left.width())
        assertEquals(4000 - 450, wide.right.left)
    }

    @Test fun groundIsAboveTheTaskbarInset() {
        assertEquals(1516, g.groundY)
        // The band: 56 dp tall, its bottom on the ground, the screen's whole width.
        assertEquals(Box(0, 1516 - 84, 2560, 1516), g.ground)
    }

    @Test fun noInsetGroundIsTheScreensBottom() {
        val hidden = HolidayGeometry.of(screen, 54, navInsetBottom = 0, density = density)
        assertEquals(1600, hidden.groundY)
        assertEquals(1600, hidden.ground.bottom)
        assertEquals(1600 - 84, hidden.left.bottom)
    }

    @Test fun sideWindowsEndAboveTheBand() {
        assertEquals(g.ground.top, g.left.bottom)
        assertEquals(g.ground.top, g.right.bottom)
        assertFalse(g.left.intersects(g.ground))
        assertFalse(g.right.intersects(g.ground))
    }

    @Test fun theLightsAndTheConfettiHangUnderTheStatusBar() {
        assertEquals(Box(0, 54, 2560, 54 + 42), g.lights)
        assertEquals(Box(0, 54, 2560, 1600), g.confetti)
        assertEquals(54, g.top)
    }

    /**
     * Android adds up the opacity of one app's windows over a point: two of 0.8 make 0.96, and a touch there no longer
     * passes through. So no two windows that are up at once overlap: under the lights the sides start below them.
     */
    @Test fun noTwoWindowsThatAreUpTogetherOverlap() {
        val withLights = listOf(g.left(underLights = true), g.right(underLights = true), g.ground, g.lights)
        for (a in withLights.indices) for (b in withLights.indices) if (a != b) assertFalse("${withLights[a]} ${withLights[b]}", withLights[a].intersects(withLights[b]))
        assertEquals(g.lights.bottom, g.left(underLights = true).top)
        assertEquals(g.left, g.left(underLights = false))
        val without = listOf(g.left, g.right, g.ground)
        for (a in without.indices) for (b in without.indices) if (a != b) assertFalse(without[a].intersects(without[b]))
    }

    @Test fun aScreenTooShortForTheSidesHasNoneLeft() {
        val short = HolidayGeometry.of(Box(0, 0, 800, 130), 54, 0, density)
        assertTrue(short.left.height() <= 0)
        assertTrue(short.left(underLights = true).height() <= 0)
        assertEquals(130, short.groundY)
        assertTrue("the band never reaches above the status bar", short.ground.top >= 54)
    }

    @Test fun theGroundMovesWithTheTaskbarAndTheSidesFollow() {
        val tall = HolidayGeometry.of(screen, 54, navInsetBottom = 120, density = density)
        assertEquals(1480, tall.groundY)
        assertEquals(1480 - 84, tall.left.bottom)
        assertEquals(1480, tall.ground.bottom)
    }

    /**
     * Thomas's box is the one his painter draws him in, around his feet, on the screen: since 2.5 wide enough for the
     * shovel's blade ahead of him and tall enough for the "!" over his head (`HolidayPaintTest` holds the painter to it).
     */
    @Test fun thomasIsBoxedAroundHisFeet() {
        assertEquals(Box(1164, 54 + 1462 - 70, 1236, 54 + 1462 + 6), HolidayGeometry.thomas(1200f, 1462f, 1.5f, 0, 54))
        // At 3 px per dp, twice as big.
        assertEquals(Box(1128, 54 + 1462 - 140, 1272, 54 + 1462 + 12), HolidayGeometry.thomas(1200f, 1462f, 3f, 0, 54))
    }

    private fun box(edges: (((Int, Int, Int, Int) -> Box)) -> Box) = edges { l, t, r, b -> Box(l, t, r, b) }

    /**
     * The new characters' boxes (docs/design/2.5/acts.md, "Drawing"): drawn in the board's px around a point, times
     * density / 1.5, mirrored by the way they face and turned by the path's tilt, on the screen.
     */
    @Test fun theActorsAreBoxedWhereTheyAreDrawn() {
        val k = HolidayGeometry.DEER
        val right = box { HolidayGeometry.actor(1000f, 1462f, 1, 0f, 1.5f, k, 0, 54, it) }
        assertEquals(Box(1000 + k.left.toInt(), 54 + 1462 + k.top.toInt(), 1000 + k.right.toInt(), 54 + 1462 + k.bottom.toInt()), right)
        // Facing left, mirrored about its hooves.
        val left = box { HolidayGeometry.actor(1000f, 1462f, -1, 0f, 1.5f, k, 0, 54, it) }
        assertEquals(Box(1000 - k.right.toInt(), right.top, 1000 - k.left.toInt(), right.bottom), left)
        // At 3 px per dp, twice as far from its point.
        val big = box { HolidayGeometry.actor(1000f, 1462f, 1, 0f, 3f, k, 0, 54, it) }
        assertEquals(1000 + 2 * k.right.toInt(), big.right)
        assertEquals(54 + 1462 + 2 * k.top.toInt(), big.top)
        // Tilted on the sleigh's swoop: the box holds the turned shape, a corner at a time.
        val tilted = box { HolidayGeometry.actor(1000f, 1462f, 1, 0.5f, 1.5f, k, 0, 54, it) }
        val c = kotlin.math.cos(0.5f)
        val s = kotlin.math.sin(0.5f)
        assertEquals(kotlin.math.ceil(1000 + k.right * c - k.top * s).toInt(), tilted.right)
        assertEquals(kotlin.math.floor(54 + 1462 + k.left * s + k.top * c).toInt(), tilted.top)
        // The screen's left edge and the status bar move it as they move Thomas's.
        assertEquals(right.left + 100, box { HolidayGeometry.actor(1000f, 1462f, 1, 0f, 1.5f, k, 100, 54, it) }.left)
    }

    /** A rein is boxed from end to end, with its sag under the lower end. */
    @Test fun aReinIsBoxedEndToEndWithItsSag() {
        val r = box { HolidayGeometry.rein(100f, 500f, 154f, 490f, 1.5f, 0, 54, it) }
        assertEquals(Box(99, 54 + 489, 155, 54 + 500 + 4), r)
    }

    // ---- what the window list says to the effects

    private val bar = WindowFact(1, WindowFact.Kind.SYSTEM, Box(0, 0, 2560, 54))
    private val taskbar = WindowFact(9, WindowFact.Kind.SYSTEM, Box(0, 1516, 2560, 1600))
    private val home = WindowFact(5, WindowFact.Kind.APPLICATION, Box(0, 0, 2560, 1600))
    private val floating = WindowFact(24, WindowFact.Kind.APPLICATION, Box(358, 170, 2201, 1322))
    private val fullScreen = WindowFact(24, WindowFact.Kind.APPLICATION, Box(0, 0, 2560, 1600))
    private val strip = WindowFact(25, WindowFact.Kind.OVERLAY, Box(1354, 0, 2243, 54))
    private val snowBoxes = listOf(g.left, g.right, g.ground)

    private fun panel(vararg listed: WindowFact) = HolidayGeometry.panelOver(listed.toList(), barId = 1, over = snowBoxes, screen = screen)

    /** The device's quick panel (src/test/resources/windows/quick-panel.txt) opens over the right side's snow. */
    @Test fun aPanelFromTheBarOverASnowWindowCounts() {
        val quick = WindowFact(6, WindowFact.Kind.SYSTEM, Box(1960, 54, 2524, 993))
        assertTrue(panel(strip, taskbar, quick, bar, floating, home))
        // One in the middle of the screen covers no snow.
        assertFalse(panel(strip, taskbar, WindowFact(7, WindowFact.Kind.SYSTEM, Box(1000, 54, 1400, 400)), bar, home))
    }

    @Test fun theTaskbarTheBarAndAppsAreNoPanel() {
        assertFalse(panel(strip, taskbar, bar, floating, home))
        // A taskbar window taller than its inset, as the window manager has it on the device, still is none.
        assertFalse(panel(WindowFact(9, WindowFact.Kind.SYSTEM, Box(0, 1425, 2560, 1600)), bar, home))
        // The bar's own window, whatever its size.
        assertFalse(panel(WindowFact(1, WindowFact.Kind.SYSTEM, Box(0, 0, 2560, 1600))))
    }

    @Test fun aTaskbarThatOpensOverTheScreenIsAPanel() {
        // The taskbar's window takes the whole screen while its own menu is open.
        assertTrue(panel(WindowFact(9, WindowFact.Kind.SYSTEM, Box(0, 0, 2560, 1600)), bar, home))
    }

    @Test fun theEffectsOwnWindowsAreNoPanel() {
        val listed = snowBoxes.mapIndexed { i, b -> WindowFact(100 + i, WindowFact.Kind.SYSTEM, b) }
        assertFalse(HolidayGeometry.panelOver(listed + bar, barId = 1, over = snowBoxes, screen = screen, ours = snowBoxes + g.lights + g.confetti))
    }

    private fun under(ids: Set<Int>) = ids.map { BarNeighbours.Under(it, 0, 2560) }.toSet()

    private fun fullScreenApp(under: Set<Int>, vararg listed: WindowFact, home: Int? = null) =
        HolidayGeometry.fullScreenApp(listed.toList(), under(under), screen, home)

    private fun home(under: Set<Int>, before: Int?, vararg listed: WindowFact) =
        HolidayGeometry.home(listed.toList(), under(under), screen, before)

    /** src/test/resources/windows/fullscreen.txt: the app lies under the bar and the taskbar has gone. */
    @Test fun aFullScreenAppThatKeptTheBarCounts() {
        assertTrue(fullScreenApp(setOf(24), strip, bar, fullScreen))
        assertTrue("whatever was remembered as the home screen", fullScreenApp(setOf(24), strip, bar, fullScreen, home = 5))
    }

    /** The home screen lies under the bar too, on every desktop: with the taskbar over it, it is no full-screen app. */
    @Test fun theHomeScreenUnderTheBarIsNoFullScreenApp() {
        assertFalse(fullScreenApp(setOf(5), strip, taskbar, bar, home))
        // floating.txt: an app's window over the home screen.
        assertFalse(fullScreenApp(setOf(5), strip, taskbar, bar, WindowFact(22, WindowFact.Kind.OTHER, Box(358, 170, 2201, 230)), floating, home))
        // A list that ends at a floating window (a dialog, the settings window): the remembered home screen is not listed.
        assertFalse(fullScreenApp(setOf(5), strip, bar, floating))
        // maximized.txt: against the bar, not under it.
        assertFalse(fullScreenApp(emptySet(), strip, taskbar, bar, WindowFact(24, WindowFact.Kind.APPLICATION, Box(0, 54, 2560, 1516))))
    }

    /**
     * The home screen is the app window that lies under the bar while a taskbar is listed (the lowest, under any other):
     * remembered while no taskbar is listed, and let go by a look with a taskbar that no longer lists it.
     */
    @Test fun theHomeScreenIsRememberedFromALookWithTheTaskbar() {
        assertEquals(5, home(setOf(5), null, strip, taskbar, bar, home))
        assertEquals(5, home(setOf(5), null, strip, taskbar, bar, WindowFact(22, WindowFact.Kind.OTHER, Box(358, 170, 2201, 230)), floating, home))
        assertEquals("no taskbar: what was remembered stays", 5, home(setOf(5), 5, strip, bar, home))
        assertEquals(5, home(setOf(24), 5, strip, bar, fullScreen))
        assertEquals("nothing remembered, nothing learned without a taskbar", null, home(setOf(5), null, strip, bar, home))
        assertEquals("a taskbar again, and the home screen not listed: let go", null, home(setOf(5), 5, strip, taskbar, bar, floating))
    }

    /** The taskbar set to hide: the bare desktop lists the home screen under the bar and no taskbar, and the snow stays. */
    @Test fun theBareDesktopWithTheTaskbarHiddenIsNoFullScreenApp() {
        val remembered = home(setOf(5), null, strip, taskbar, bar, home)
        assertFalse(fullScreenApp(setOf(5), strip, bar, home, home = remembered))
        assertTrue("without the look that had the taskbar it would hide everything", fullScreenApp(setOf(5), strip, bar, home))
    }

    /** A full-screen app's own popup on top (a menu, a dialog of its own): the app under the bar is still listed, and counts. */
    @Test fun aFullScreenAppWithAPopupOfItsOwnOnTopCounts() {
        val popup = WindowFact(30, WindowFact.Kind.APPLICATION, Box(900, 400, 1400, 800))
        assertTrue(fullScreenApp(setOf(24), strip, bar, popup, fullScreen, home = 5))
        assertTrue(fullScreenApp(setOf(24), strip, bar, popup, fullScreen, home, home = 5))
    }

    /** A floating app over the home screen, with the taskbar: the effects show. */
    @Test fun aFloatingAppOverTheHomeScreenWithTheTaskbarIsNone() {
        assertFalse(fullScreenApp(setOf(5), strip, taskbar, bar, floating, home, home = 5))
        assertFalse(fullScreenApp(setOf(5), strip, taskbar, bar, floating, home))
    }

    // ---- 2.5.1: Thomas's own window, which takes a click

    /** Thomas's box ([thomasIsBoxedAroundHisFeet]) grown by 4 dp on every side: a click that just misses him is his. */
    @Test fun thomasWindowIsHisBoxGrownBy4dp() {
        fun own(x: Float, feetY: Float, density: Float, inside: Box = screen, up: Float = 0f) =
            HolidayGeometry.thomasWindow(x, feetY, up, density, 0, 54, inside) { l, t, r, b -> Box(l, t, r, b) }
        // 6 px at 1.5 px per dp, 12 at 3.
        assertEquals(Box(1164 - 6, 54 + 1462 - 70 - 6, 1236 + 6, 54 + 1462 + 6 + 6), own(1200f, 1462f, 1.5f))
        assertEquals(Box(1128 - 12, 54 + 1462 - 140 - 12, 1272 + 12, 54 + 1462 + 12 + 12), own(1200f, 1462f, 3f))
        // A jump's whole height above his hat, from his feet on the ground.
        assertEquals(Box(1158, 54 + 1462 - 70 - 22 - 6, 1242, 54 + 1462 + 12), own(1200f, 1462f, 1.5f, up = 22f))
    }

    /**
     * 2.5.2: as he walks, his window reaches 32 dp further, ahead of him (`lead`: 1 to the right, -1 to the left, 0 with
     * none, as while he stands or jumps), so it can stand still while he walks into it. At the screen's edge the lead is
     * cut, never his box: the window is not pushed back onto the screen for it.
     */
    @Test fun thomasWindowLeadsHimBy32dp() {
        fun own(x: Float, lead: Int, density: Float = 1.5f, up: Float = 0f) =
            HolidayGeometry.thomasWindow(x, 1462f, up, density, 0, 54, screen, lead) { l, t, r, b -> Box(l, t, r, b) }
        val still = own(1200f, 0)
        // 48 px at 1.5 px per dp, 96 at 3.
        assertEquals(still.copy(right = still.right + 48), own(1200f, 1))
        assertEquals(still.copy(left = still.left - 48), own(1200f, -1))
        val big = own(1200f, 0, density = 3f)
        assertEquals(big.copy(right = big.right + 96), own(1200f, 1, density = 3f))
        // A jump's room above him, and a lead beside it where one is asked for.
        val jump = own(1200f, 0, up = 22f)
        assertEquals(still.top - 22, jump.top)
        assertEquals(jump.copy(left = jump.left - 48), own(1200f, -1, up = 22f))
        // At the edges the lead is cut and his box with its margin stays whole.
        assertEquals(Box(2547 - 42, 54 + 1462 - 76, 2560, 54 + 1462 + 12), own(2547f, 1))
        assertEquals(Box(2500 - 42, 54 + 1462 - 76, 2560, 54 + 1462 + 12), own(2500f, 1))
        assertEquals(Box(0, 54 + 1462 - 76, 13 + 42, 54 + 1462 + 12), own(13f, -1))
        assertEquals("part of the lead", Box(0, 54 + 1462 - 76, 80 + 42, 54 + 1462 + 12), own(80f, -1))
        assertEquals("all of it", Box(100 - 42 - 48, 54 + 1462 - 76, 100 + 42, 54 + 1462 + 12), own(100f, -1))
        // None of him on the screen: none, though the lead would reach onto it.
        assertTrue(own(-50f, 1).width() <= 0)
        assertTrue(own(2610f, -1).width() <= 0)
    }

    /** Held inside the screen below the status bar: at the left edge, the right edge and the bottom, and off it, none. */
    @Test fun thomasWindowIsHeldInsideTheScreen() {
        val inside = g.confetti
        fun own(x: Float, feetY: Float) = HolidayGeometry.thomasWindow(x, feetY, 0f, density, 0, g.top, inside) { l, t, r, b -> Box(l, t, r, b) }
        // Walking in from the left, 24 px off it.
        assertEquals(Box(0, 54 + 1462 - 76, -24 + 36 + 6, 54 + 1462 + 12), own(-24f, 1462f))
        // At the right side's foot.
        assertEquals(Box(2547 - 42, 54 + 1462 - 76, 2560, 54 + 1462 + 12), own(2547f, 1462f))
        // With no taskbar the ground is the screen's bottom: the margin below his feet is cut off.
        assertEquals(1600, own(1200f, 1600f - 54f).bottom)
        // All of him (and his margin) off the screen: no room at all.
        val off = own(-70f, 1462f)
        assertTrue("$off", off.width() <= 0)
        val farRight = own(2660f, 1462f)
        assertTrue("$farRight", farRight.width() <= 0)
        // Never above the status bar.
        assertEquals(54, own(1200f, 20f).top)
    }

    /**
     * Android lists a window that takes touches, so Thomas's own is in the window list (the effects' others are not), and
     * `BarService` must tell it from a panel. It is a listed window inside one of the places it was put at lately, with
     * that place's top edge and width: a taskbar over its foot cuts the listed box's bottom off.
     */
    @Test fun thomasWindowIsFoundInTheListByWhereItWasPut() {
        val placed = listOf(Box(1152, 1434, 1248, 1534), Box(1150, 1434, 1246, 1534), Box(1148, 1434, 1244, 1534))
        fun listed(vararg w: WindowFact, known: Set<Int> = emptySet()) =
            HolidayGeometry.thomasListed(listOf(bar, strip, taskbar, home) + w, placed, known)
        assertEquals("where it was put last", setOf(40), listed(WindowFact(40, WindowFact.Kind.SYSTEM, Box(1152, 1434, 1248, 1534))))
        assertEquals("the taskbar over its foot", setOf(40), listed(WindowFact(40, WindowFact.Kind.SYSTEM, Box(1152, 1434, 1248, 1516))))
        assertEquals("a frame or two behind", setOf(40), listed(WindowFact(40, WindowFact.Kind.SYSTEM, Box(1148, 1434, 1244, 1534))))
        assertEquals("listed as an app's window", setOf(41), listed(WindowFact(41, WindowFact.Kind.APPLICATION, Box(1149, 1435, 1245, 1534))))
        assertEquals("nothing of it listed", emptySet<Int>(), listed())
        assertEquals("a panel elsewhere is none", emptySet<Int>(), listed(WindowFact(42, WindowFact.Kind.SYSTEM, Box(1960, 54, 2524, 993))))
        assertEquals("a window around it is none", emptySet<Int>(), listed(WindowFact(43, WindowFact.Kind.SYSTEM, Box(1100, 1400, 1300, 1534))))
        assertEquals("one far from where it was put is none", emptySet<Int>(),
            listed(WindowFact(44, WindowFact.Kind.SYSTEM, Box(1100, 1434, 1196, 1534))))
        assertEquals("an accessibility overlay of BentoBar's (the strip) is none", emptySet<Int>(),
            listed(WindowFact(45, WindowFact.Kind.OVERLAY, Box(1152, 1434, 1248, 1534))))
        // Found once, it is known by its id while it is listed, wherever the list has it.
        assertEquals(setOf(40), listed(WindowFact(40, WindowFact.Kind.SYSTEM, Box(900, 1434, 996, 1534)), known = setOf(40)))
        // Put up again over a window added after it: the old one and the new one, for a moment.
        assertEquals(setOf(40, 46), listed(WindowFact(40, WindowFact.Kind.SYSTEM, Box(1148, 1434, 1244, 1534)),
            WindowFact(46, WindowFact.Kind.SYSTEM, Box(1152, 1434, 1248, 1534)), known = setOf(40)))
        // Gone from the list: forgotten.
        assertEquals(setOf(46), listed(WindowFact(46, WindowFact.Kind.SYSTEM, Box(1152, 1434, 1248, 1534)), known = setOf(40)))
        // Not put anywhere lately and none known (its window down a while): nothing is taken for it.
        assertEquals(emptySet<Int>(), HolidayGeometry.thomasListed(listOf(WindowFact(40, WindowFact.Kind.SYSTEM, Box(1152, 1434, 1248, 1534))),
            emptyList(), emptySet()))
    }

    /**
     * A listed window that may be Thomas's own though it matched none of his places (the review's M1): not an
     * accessibility overlay, over one of his places, and no more than twice his window's size. It is no panel, no taskbar
     * and no home screen to the effects, and a look that saw one and matched nothing missed him.
     */
    @Test fun aWindowLikeHisIsNoPanelNoTaskbarAndAMiss() {
        val placed = listOf(Box(1158, 1440, 1242, 1534), Box(1156, 1440, 1240, 1534))
        val off = WindowFact(40, WindowFact.Kind.SYSTEM, Box(1160, 1450, 1250, 1540))
        assertTrue("off by more than the slack, still like his", HolidayGeometry.thomasLike(off, placed))
        assertFalse("the taskbar is no such window", HolidayGeometry.thomasLike(taskbar, placed))
        assertFalse("nor the home screen", HolidayGeometry.thomasLike(home, placed))
        assertFalse("nor a panel elsewhere", HolidayGeometry.thomasLike(WindowFact(42, WindowFact.Kind.SYSTEM, Box(1960, 54, 2524, 993)), placed))
        assertFalse("nor BentoBar's strip", HolidayGeometry.thomasLike(WindowFact(45, WindowFact.Kind.OVERLAY, Box(1158, 1440, 1242, 1534)), placed))
        assertFalse("nor anything with no place of his", HolidayGeometry.thomasLike(off, emptyList()))
        // A miss: such a window listed, and none matched. Nothing listed yet is no miss: the list lags behind an add.
        val list = listOf(bar, strip, taskbar, home)
        assertTrue(HolidayGeometry.thomasMissed(list + off, placed, found = emptySet()))
        assertFalse("not listed yet", HolidayGeometry.thomasMissed(list, placed, found = emptySet()))
        val his = WindowFact(41, WindowFact.Kind.SYSTEM, Box(1158, 1440, 1242, 1534))
        assertFalse("found", HolidayGeometry.thomasMissed(list + his, placed, found = setOf(41)))
        assertFalse("no place of his", HolidayGeometry.thomasMissed(list + off, emptyList(), found = emptySet()))
        // Left out of what the effects judge: the unmatched one over the band is no panel, and the taskbar stays the taskbar.
        val judged = HolidayGeometry.forEffects(list + off, placed)
        assertEquals(list, judged)
        assertFalse(HolidayGeometry.panelOver(judged, barId = 1, over = snowBoxes, screen = screen))
    }

    /**
     * What a window event does while Thomas's own window may be up (the review's I2 and M1): his own known window's events
     * nothing; another window the last look saw does as in 2.5.0 (a quick look, put off by the next); a window no look has
     * seen yet that comes or moves, while his is up, asks for a look that finds his, and a move of one doesn't put off a
     * quick look already on its way.
     */
    @Test fun windowEventsWhileHisWindowIsUp() {
        val find = HolidayGeometry.FIND
        val look = HolidayGeometry.LOOK
        fun ev(id: Int, up: Boolean = true, added: Boolean = false, bounds: Boolean = false, removed: Boolean = false, pending: Boolean = false) =
            HolidayGeometry.thomasEvent(id, his = setOf(40), seen = setOf(1, 5, 9, 24, 25, 40), up = up, added = added, removed = removed,
                bounds = bounds, lookPending = pending)
        assertEquals("his own, moving", 0, ev(40, bounds = true))
        assertEquals("a window seen before, dragged", look, ev(24, bounds = true))
        assertEquals("…and with a look on its way, it is put off as in 2.5.0", look, ev(24, bounds = true, pending = true))
        assertEquals("one not seen yet comes", find or look, ev(41, added = true))
        assertEquals("one not seen yet moves", find or look, ev(41, bounds = true))
        assertEquals("…and doesn't put off a look on its way", find, ev(41, bounds = true, pending = true))
        assertEquals("one going", look, ev(41, removed = true, pending = true))
        assertEquals("a title or focus change: nothing", 0, ev(41))
        assertEquals("his window down: as in 2.5.0", look, ev(41, up = false, bounds = true, pending = true))
        assertEquals(look, ev(41, up = false, added = true))
    }
}
