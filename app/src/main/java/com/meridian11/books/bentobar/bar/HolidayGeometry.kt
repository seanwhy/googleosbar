package com.meridian11.books.bentobar.bar

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Where the holiday effects' windows go (docs/design/2.4/holiday.md, "Windows" and "The ground"), and what the window
 * list `BarController.check` already has says to them. Pure, so the screens the effects were measured on are tested
 * (`HolidayGeometryTest`); `HolidayLayer` reads the window metrics and places the windows by it.
 *
 * With the screen's bounds S, the status bar's height `top` (its `statusBars` inset) and the ground g (S's bottom less
 * the `navigationBars` inset that shows: the taskbar's top edge, or the screen's bottom with none): a side window at
 * either edge from `top` down to the band, 17% of S's width and 300 dp at most; the band, 56 dp tall, its bottom at g,
 * the whole width; the lights, 28 dp tall under the status bar; the confetti, the whole screen below `top`.
 *
 * Android adds up the opacity of one app's windows over a point, and lets a touch through only while that is 0.8 or less:
 * two of the effects' windows over one point (0.8 each, 0.96 together) would keep touches from the app below. So no two
 * untouchable windows that are up at once overlap: the sides end where the band starts, the sides start under the lights
 * while the lights are up ([Windows.left] with `underLights`), and the confetti is the only one while it flies
 * (`HolidayLayerRules.up`). Thomas's own window (2.5.1, [thomasWindow]) takes its touches and passes none on, so it may lie
 * over any of them: a touch there is his, and one beside him passes through the one window under it.
 */
internal object HolidayGeometry {
    /** A side window's share of the screen's width, and the most it takes, in dp. */
    const val SIDE_SHARE = 0.17f
    const val SIDE_MOST_DP = 300f
    /** The band along the ground: the drift, flakes landing, Thomas walking and napping. */
    const val BAND_DP = 56f
    /** The lights' window under the status bar. */
    const val LIGHTS_DP = 28f

    /**
     * The windows' places on the screen, in px. [groundY] is the ground (the band's bottom), [top] the status bar's lower
     * edge: the effects' own frame starts there, at the screen's left edge.
     */
    data class Windows(
        val left: Box,
        val right: Box,
        val ground: Box,
        val lights: Box,
        val confetti: Box,
        val groundY: Int,
    ) {
        val top: Int get() = lights.top
        val side: Int get() = left.width()

        private val leftUnder = left.copy(top = min(lights.bottom, left.bottom))
        private val rightUnder = right.copy(top = min(lights.bottom, right.bottom))

        /** The left side window; with [underLights] from the lights' lower edge, so the two don't overlap. Made once. */
        fun left(underLights: Boolean): Box = if (underLights) leftUnder else left

        /** The right side window, as [left] has it. */
        fun right(underLights: Boolean): Box = if (underLights) rightUnder else right
    }

    /**
     * The windows for a screen of [screen], a status bar [statusBarH] tall, a `navigationBars` inset of [navInsetBottom]
     * (0 with the taskbar hidden or absent) and [density] px per dp. A screen too short for them leaves the sides empty
     * (a height of 0 or less), never a band above the status bar.
     */
    fun of(screen: Box, statusBarH: Int, navInsetBottom: Int, density: Float): Windows {
        val top = screen.top + statusBarH.coerceAtLeast(0)
        val g = (screen.bottom - navInsetBottom.coerceAtLeast(0)).coerceIn(top, screen.bottom)
        val side = min((screen.width() * SIDE_SHARE).roundToInt(), (SIDE_MOST_DP * density).roundToInt())
        val bandTop = max(top, g - (BAND_DP * density).roundToInt())
        return Windows(
            left = Box(screen.left, top, screen.left + side, bandTop),
            right = Box(screen.right - side, top, screen.right, bandTop),
            ground = Box(screen.left, bandTop, screen.right, g),
            lights = Box(screen.left, top, screen.right, top + (LIGHTS_DP * density).roundToInt()),
            confetti = Box(screen.left, top, screen.right, screen.bottom),
            groundY = g,
        )
    }

    /**
     * How far a character is drawn around its point, in the board's px (1.5 per dp), facing right and untilted: [left]
     * and [top] are below 0. The painter draws nothing outside it (`HolidayPaintTest` holds it to that), and skips a
     * character whose reach lies outside a window's canvas.
     */
    class Reach(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * Thomas around his feet: his hat, an arm raised, a nap's z's, the shovel's blade and its scoop of snow reaching out
     * ahead of him (or behind, as he flicks it), and the "!" popping over his head (60 px up, 8 px round at its biggest).
     */
    val THOMAS = Reach(-36f, -70f, 36f, 6f)
    /** A reindeer around its hooves: its tail and hind legs flying back, its antlers and a puff of breath, its nose. */
    val DEER = Reach(-26f, -53f, 30f, 3f)
    /** Santa's sleigh around its runners' middle: the sack behind him, his hat, the runner's curl ahead; Thomas riding. */
    val SLEIGH = Reach(-36f, -59f, 34f, 3f)
    /** A snowman around the middle of its foot: its arms, the carrot, the scarf's end, the hat tilting as it melts. */
    val SNOWMAN = Reach(-20f, -60f, 20f, 3f)

    /**
     * Thomas's own window reaches this far around his box on every side, in dp: a little room for a click on a moving
     * figure that just misses him (his box already holds the "!" and the shovel).
     */
    const val THOMAS_MARGIN_DP = 4f

    /**
     * Thomas's own window reaches this much further ahead of him as he walks, in dp (2.5.2): it stands still while he walks
     * into it, and steps after him about once a second (`HolidayLayerRules.Steps`), where it moved with every frame.
     */
    const val THOMAS_LEAD_DP = 32f

    /**
     * Thomas's own window (2.5.1): his box with his feet at [x], [feetY] ([thomas]), [up] px more above his hat (a jump's
     * whole height, while he jumps), grown by [THOMAS_MARGIN_DP] on every side, and by [THOMAS_LEAD_DP] more on the side
     * [lead] says (1 to the right, -1 to the left, 0 none: the way he walks), held inside [inside] (the screen below the
     * status bar), its edges handed to [edges]; empty (no width or no height) when none of it is inside. At an edge of
     * [inside] the lead is cut, never his box: the window is not pushed back onto the screen for it.
     */
    inline fun <T> thomasWindow(
        x: Float, feetY: Float, up: Float, density: Float, screenLeft: Int, top: Int, inside: Box, lead: Int = 0,
        edges: (Int, Int, Int, Int) -> T,
    ): T {
        val m = ceil(THOMAS_MARGIN_DP * density).toInt()
        val ahead = ceil(THOMAS_LEAD_DP * density).toInt()
        val lift = ceil(up).toInt()
        return thomas(x, feetY, density, screenLeft, top) { l, t, r, b ->
            val left = max(inside.left, l - m - if (lead < 0) ahead else 0)
            // None of him inside: none, whatever of the lead would be.
            val off = r + m <= inside.left || l - m >= inside.right
            val right = if (off) left else max(left, min(inside.right, r + m + if (lead > 0) ahead else 0))
            val tp = max(inside.top, t - lift - m)
            val bottom = max(tp, min(inside.bottom, b + m))
            edges(left, tp, right, bottom)
        }
    }

    /**
     * Thomas's own window as the window list has it: Android lists a window that takes touches, so this one is listed
     * where the effects' others are not. A listed window that is not an accessibility overlay, at one of the places the
     * layer put that window at lately ([placed]): its top edge and its width within [LISTED_SLACK], its bottom no lower
     * than that place's (the listed box is the window's own touchable region in its frame; the slack covers rounding and
     * a box a frame or two behind); or one found so before ([known]) that is still listed. Usually one; two for a moment
     * while it is put up again over a window added after it (`HolidayLayer`), and none while it is down.
     */
    fun thomasListed(listed: List<WindowFact>, placed: List<Box>, known: Set<Int>): Set<Int> {
        if (placed.isEmpty() && known.isEmpty()) return emptySet()
        val found = HashSet<Int>()
        for (w in listed) {
            if (w.id in known) { found.add(w.id); continue }
            if (w.kind == WindowFact.Kind.OVERLAY) continue
            val b = w.box
            if (b.width() <= 0 || b.height() <= 0) continue
            if (placed.any { p ->
                    abs(b.top - p.top) <= LISTED_SLACK && abs(b.left - p.left) <= LISTED_SLACK && abs(b.right - p.right) <= LISTED_SLACK &&
                        b.bottom <= p.bottom + LISTED_SLACK
                }) found.add(w.id)
        }
        return found
    }

    /** The listed box of Thomas's window may be off by this many px from where it was put (rounding, a frame's move). */
    const val LISTED_SLACK = 2

    /**
     * [w] may be Thomas's own window, whether or not it matched one of his [placed] places: a listed window that is no
     * accessibility overlay, over one of those places, and no more than twice as wide or tall as the largest of them. The
     * taskbar, the home screen and a panel are far larger. Such a window that matched nothing is left out of what the
     * effects judge ([forEffects]) and makes a look a miss ([thomasMissed]).
     */
    fun thomasLike(w: WindowFact, placed: List<Box>): Boolean {
        if (w.kind == WindowFact.Kind.OVERLAY || placed.isEmpty()) return false
        var wide = 0
        var tall = 0
        var over = false
        for (p in placed) {
            wide = max(wide, p.width())
            tall = max(tall, p.height())
            if (w.box.intersects(p)) over = true
        }
        return over && w.box.width() <= 2 * wide && w.box.height() <= 2 * tall
    }

    /**
     * A look missed Thomas's own window: it lists a window like his ([thomasLike]) that matched none of his places
     * ([found] holds those that did). A list that has no such window yet missed nothing: it lags a little behind an add.
     */
    fun thomasMissed(listed: List<WindowFact>, placed: List<Box>, found: Set<Int>): Boolean =
        listed.any { it.id !in found && thomasLike(it, placed) }

    /**
     * The window list as the effects judge it ([panelOver], [isTaskbar], [home], [fullScreenApp]): without a window like
     * Thomas's own that matched none of his places. Listed by Android since it takes touches, unknown it would be a system
     * panel over the band with the taskbar shown, and with it hidden a taskbar along the screen's bottom.
     */
    fun forEffects(listed: List<WindowFact>, placed: List<Box>): List<WindowFact> =
        if (placed.isEmpty()) listed else listed.filter { !thomasLike(it, placed) }

    /** [thomasEvent]: a look soon that finds Thomas's own window. */
    const val FIND = 1
    /** [thomasEvent]: the bar's quick look, started again (and so put off), as for any window coming, going or moving. */
    const val LOOK = 2

    /**
     * What a window event [id] does while Thomas's own window may be [up] (2.5.1): [FIND], [LOOK], both or neither.
     * - His own known window's ([his]) events: nothing; they say nothing of the bar.
     * - A window the last look listed ([seen]): as in 2.5.0, a quick look if it came, went or moved, put off by the next.
     * - A window no look has seen yet that comes or moves while his is up: a look soon to find his (it is most likely his,
     *   just added or put up again), which nothing puts off; and its moves, many a second, don't put off a quick look
     *   already on its way.
     */
    fun thomasEvent(
        id: Int, his: Set<Int>, seen: Set<Int>, up: Boolean, added: Boolean, removed: Boolean, bounds: Boolean, lookPending: Boolean,
    ): Int {
        if (id in his) return 0
        val unseen = up && id !in seen
        var does = 0
        if (unseen && (added || bounds)) does = does or FIND
        val relevant = added || removed || bounds
        if (relevant && !(unseen && bounds && !added && !removed && lookPending)) does = does or LOOK
        return does
    }

    /**
     * Thomas's box on the screen, with his feet at [x], [feetY] in the effects' frame (the screen's left edge [screenLeft],
     * the status bar's lower edge [top]): as far as he is ever drawn ([THOMAS]; `HolidayPaint.elf` skips him outside it).
     * A window he overlaps draws him.
     */
    fun thomas(x: Float, feetY: Float, density: Float, screenLeft: Int, top: Int): Box =
        thomas(x, feetY, density, screenLeft, top) { l, t, r, b -> Box(l, t, r, b) }

    /** Thomas's box as [thomas] has it, its edges handed to [edges]: the layer's frames take them so, and make no box. */
    inline fun <T> thomas(x: Float, feetY: Float, density: Float, screenLeft: Int, top: Int, edges: (Int, Int, Int, Int) -> T): T {
        val k = density / 1.5f
        val sx = screenLeft + x
        val sy = top + feetY
        return edges(floor(sx + THOMAS.left * k).toInt(), floor(sy + THOMAS.top * k).toInt(),
            ceil(sx + THOMAS.right * k).toInt(), ceil(sy + THOMAS.bottom * k).toInt())
    }

    /**
     * The box on the screen of a character drawn at [x], [y] of the effects' frame, as far as [reach], facing [facing] and
     * turned by [tilt] rad (a reindeer of the sleigh's team on its swoop), its edges handed to [edges]: the painter's
     * frame is `translate(x, y)`, `scale(facing · k, k)`, `rotate(tilt)`, so each corner of the reach is turned, mirrored
     * and scaled, and the box holds all four.
     */
    inline fun <T> actor(
        x: Float, y: Float, facing: Int, tilt: Float, density: Float, reach: Reach, screenLeft: Int, top: Int,
        edges: (Int, Int, Int, Int) -> T,
    ): T {
        val k = density / 1.5f
        val c = cos(tilt)
        val s = sin(tilt)
        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        var up = Float.MAX_VALUE
        var down = -Float.MAX_VALUE
        for (i in 0 until 4) {
            val lx = if (i and 1 == 0) reach.left else reach.right
            val ly = if (i and 2 == 0) reach.top else reach.bottom
            val wx = facing * k * (lx * c - ly * s)
            val wy = k * (lx * s + ly * c)
            lo = min(lo, wx)
            hi = max(hi, wx)
            up = min(up, wy)
            down = max(down, wy)
        }
        val sx = screenLeft + x
        val sy = top + y
        return edges(floor(sx + lo).toInt(), floor(sy + up).toInt(), ceil(sx + hi).toInt(), ceil(sy + down).toInt())
    }

    /**
     * A rein from [ax], [ay] to [bx], [by] of the effects' frame, its edges handed to [edges]: it sags 3 board px under its
     * lower end, and its line is a board px wide at most.
     */
    inline fun <T> rein(
        ax: Float, ay: Float, bx: Float, by: Float, density: Float, screenLeft: Int, top: Int, edges: (Int, Int, Int, Int) -> T,
    ): T {
        val k = density / 1.5f
        return edges(floor(screenLeft + min(ax, bx) - k).toInt(), floor(top + min(ay, by) - k).toInt(),
            ceil(screenLeft + max(ax, bx) + k).toInt(), ceil(top + max(ay, by) + REIN_SAG * k + k).toInt())
    }

    /** A rein sags this far under its lower end, in the board's px. */
    const val REIN_SAG = 3f

    /** The sleigh's reins: one from its dash to the near reindeer's harness, one from there to the lead's. */
    const val REINS = 2

    /**
     * The sleigh's rein [i] (0: from its dash to the near reindeer's harness, 1: from that harness to the lead's), its two
     * ends in the effects' frame handed to [ends] as ax, ay, bx, by: each a point of its team member's frame, turned with
     * it.
     */
    inline fun <T> reinEnds(sl: Sleigh, i: Int, ends: (Float, Float, Float, Float) -> T): T {
        val k = sl.density / 1.5f
        val a = if (i == 0) sl.body else sl.near
        val b = if (i == 0) sl.near else sl.lead
        val alx = if (i == 0) DASH_X else HARNESS_FRONT_X
        val aly = if (i == 0) DASH_Y else HARNESS_Y
        return ends(teamX(a, sl.heading, k, alx, aly), teamY(a, k, alx, aly), teamX(b, sl.heading, k, HARNESS_X, HARNESS_Y),
            teamY(b, k, HARNESS_X, HARNESS_Y))
    }

    /** The box on the screen of the sleigh's rein [i] ([reinEnds]), its edges handed to [edges]. */
    inline fun <T> rein(sl: Sleigh, i: Int, screenLeft: Int, top: Int, edges: (Int, Int, Int, Int) -> T): T =
        reinEnds(sl, i) { ax, ay, bx, by -> rein(ax, ay, bx, by, sl.density, screenLeft, top, edges) }

    /** Where a point given in the frame of one of the sleigh's team ([lx], [ly], board px) lies, across... */
    fun teamX(p: Sleigh.Place, heading: Int, k: Float, lx: Float, ly: Float): Float =
        p.x + heading * k * (lx * cos(p.tilt) - ly * sin(p.tilt))

    /** ...and down. */
    fun teamY(p: Sleigh.Place, k: Float, lx: Float, ly: Float): Float = p.y + k * (lx * sin(p.tilt) + ly * cos(p.tilt))

    /** The reins' ends in the team's frames: the sleigh's dash, and the near reindeer's harness, back and front. */
    const val DASH_X = 23f
    const val DASH_Y = -13f
    const val HARNESS_X = 3.3f
    const val HARNESS_FRONT_X = 9f
    const val HARNESS_Y = -21f

    /**
     * The taskbar where it rests: a system window along the screen's bottom edge, a quarter of the screen tall at the
     * most. The window manager makes its window taller than its inset (room for its tooltips), so it can reach into the
     * band; that is no panel. Open over the screen (its own menu), it is one.
     */
    fun isTaskbar(w: WindowFact, screen: Box): Boolean =
        w.kind == WindowFact.Kind.SYSTEM && w.box.bottom >= screen.bottom && w.box.height() * 4 <= screen.height()

    /**
     * A panel of the system's lies over a snow window ([over]: the side windows and the band): a listed system window that
     * is not the status bar's ([barId]), not the taskbar where it rests and not one of the effects' own ([ours]; their
     * windows take no touch, and a window that takes none is not listed, but a list that had one must not hide them).
     * Thomas's own window, which takes a click and is listed, never gets here: `BarService.look` leaves it out of the list
     * first ([thomasListed]), and one like it that matched none of his places too ([forEffects]).
     */
    fun panelOver(listed: List<WindowFact>, barId: Int?, over: List<Box>, screen: Box, ours: Collection<Box> = emptyList()): Boolean =
        listed.any { w ->
            w.kind == WindowFact.Kind.SYSTEM && w.id != barId && !isTaskbar(w, screen) && w.box !in ours && over.any { w.box.intersects(it) }
        }

    /**
     * The home screen's window as this look shows it, from what an earlier look remembered ([home], null: none): with a
     * taskbar listed, the lowest listed app window under the bar (the desktop the taskbar stands on), or none; with no
     * taskbar listed, what was remembered, since only a look with the taskbar tells the home screen from an app. So a
     * later look with the taskbar and no such window forgets it.
     */
    fun home(listed: List<WindowFact>, under: Set<BarNeighbours.Under>, screen: Box, home: Int?): Int? {
        if (listed.none { isTaskbar(it, screen) }) return home
        return listed.lastOrNull { w -> w.kind == WindowFact.Kind.APPLICATION && under.any { it.id == w.id } }?.id
    }

    /**
     * A full-screen app kept the bar: no taskbar is listed, and an app window listed lies under the bar
     * (`BarNeighbours.under`) that is not the home screen [home] remembered ([HolidayGeometry.home]). The home screen lies
     * under the bar on every desktop, alone once the taskbar hides itself; an app's own popup on top of it full screen
     * leaves the app listed under it, which counts.
     */
    fun fullScreenApp(listed: List<WindowFact>, under: Set<BarNeighbours.Under>, screen: Box, home: Int?): Boolean =
        listed.none { isTaskbar(it, screen) } &&
            listed.any { w -> w.kind == WindowFact.Kind.APPLICATION && w.id != home && under.any { it.id == w.id } }
}
