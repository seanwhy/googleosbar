package com.meridian11.books.bentobar.bar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.SurfaceControl
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.window.SurfaceSyncGroup
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Scene
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Steps
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Win
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.Position
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.items.Access
import com.meridian11.books.bentobar.items.Accesses
import com.meridian11.books.bentobar.items.HolidayItem
import com.meridian11.books.bentobar.items.HolidayRules
import com.meridian11.books.bentobar.items.HolidayRun
import com.meridian11.books.bentobar.items.Ticker
import com.meridian11.books.bentobar.ui.Setup
import com.meridian11.books.bentobar.util.Now
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.util.EnumMap
import java.util.EnumSet
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Holiday cheer's effects over the screen's edges (docs/design/2.4/holiday.md, "How the effects are drawn"): snow down
 * the sides settling in a drift on the taskbar, Thomas the elf and his acts (2.5, docs/design/2.5/acts.md: a reindeer
 * dropping by, the shovel, a snowman that outlives his visit, and Santa's sleigh, which ends every visit while the layer
 * shows), string lights under the status bar and confetti at midnight. It belongs to [BarController] and lives as long
 * as the bar ([start], [stop]). The controller tells it what each look at the bar found ([update]): it reads nothing of
 * the accessibility API of its own.
 *
 * Plain app overlays (TYPE_APPLICATION_OVERLAY, "Display over other apps"), each drawn by a plain View on Android's Canvas
 * (no Compose: they draw every frame). They are added through a window context of that type, not the service's own
 * window manager: that one hangs every window it adds from the accessibility connection's token, which would put them
 * over the status bar, the taskbar and the system's panels. Each takes no touch and no focus, has an exact size and
 * place and a title, and an opacity of 0.8, the most at which Android lets a touch through an untrusted overlay; no two
 * overlap ([HolidayGeometry]). A window is up only while something is drawn in it ([HolidayLayerRules.up]: the band along
 * the ground waits for the first flake to fall that far), never while "Display over other apps" is not given, and an add
 * that throws (the access taken back) is caught, logged in one line and counts as not allowed.
 *
 * One window takes a touch (2.5.1): Thomas's own, "BentoBar Thomas", up only while a click on him can do something (he
 * walks or stands on the ground, or a click's turn or jump is under way), around him and moving with him
 * ([HolidayLayerRules.thomas]); busy, he is the band's again and a click reaches the app beneath. A click there
 * ([PokeGesture]) is a poke ([Visit.poke]: he turns around, jumps or gets his shovel out), and the pointer over it is a
 * hand while a click would do something. It takes no focus, passes no
 * touch on (so it may lie over the others), and is listed by Android as a window that takes touches: `BarService` leaves
 * it out of what it looks at ([thomasPlaced], [HolidayGeometry.thomasListed]). Nothing of a click is logged. He changes
 * hands between it and the others in one frame of every window that is up, applied together ([FrameSync], 2.5.3), and
 * only to a window that has shown a frame of its own; where that can't be had it is the overlap of 2.5.2.
 *
 * One Choreographer callback draws every window, and only while something moves: 30 frames a second, 8 for a nap or the
 * lights alone, 2 for a drift or a standing snowman alone, none while nothing moves ([HolidayLayerRules.fps]), each
 * asked for so that it lands on the display's refresh that keeps the rate ([HolidayLayerRules.nextDue]). The effects
 * step by the time that passed; a frame makes no object, and nothing is logged per frame. While the layer is hidden its
 * windows go and no frame is drawn; what runs comes back as it was. The times (when the snow stops, when Thomas's visit
 * ends) are [HolidayRun]'s and go on: a tick watches them, the season and midnight, once a second while the effects show
 * and around New Year's midnight, else once a minute ([HolidayLayerRules.tickMs]).
 */
internal class HolidayLayer(
    private val context: Context,
    private val main: Handler,
    private val scope: CoroutineScope,
    /** How frames of several windows reach the screen together (2.5.3); a test gives its own. */
    private val sync: FrameSync = FrameSync.surfaces(main),
) {
    private val tag = BarService.TAG
    /** The service's own: the window metrics, as `BarController.check` reads them. */
    private val metricsWm = context.getSystemService(WindowManager::class.java)
    /** The app overlays' window context and its window manager, made before the first add and let go when an add is refused. */
    private var paneContext: Context? = null
    private var wm: WindowManager? = null
    private val choreographer: Choreographer by lazy { Choreographer.getInstance() }
    private val random = Random.Default

    private var started = false
    /** What the controller said last; null: nothing yet, so nothing shows. */
    private var facts: HolidayRules.LayerFacts? = null
    private var appAgainstBar = false
    /** The Holiday item's place on the screen, where the confetti bursts from; null: it isn't drawn. */
    private var itemAt: Rect? = null

    // What was last decided, away from the frames ([decide]).
    private var wants = HolidayLayerRules.Wants()
    private var season = false
    private var shows = false
    private var lightsShow = false
    /**
     * Android's answer to "is Display over other apps given?": asked on a look from `check` and when Setup's state says it
     * changed; null: to be asked at the next decision that needs it.
     */
    private var granted: Boolean? = null
    private var access = false
    /** When an add last threw: the layer waits [RETRY_MS] before it asks Android for a window again. */
    private var refusedAt = -RETRY_MS
    private var geo: HolidayGeometry.Windows? = null
    private var screen: Box? = null
    private var density = 0f
    /** The display's refreshes a second, which the frames are paced by. */
    private var hz = 60f

    // What runs, in memory only.
    private var field: SnowField? = null
    /** Thomas's visit, his acts and Santa coming for him (docs/design/2.5/acts.md); null: he isn't here. */
    private var visit: Visit? = null
    /** A snowman Thomas built, standing after his visit and melting; one still standing is handed to his next visit. */
    private var snowman: Snowman? = null
    private var strand: LightsStrand? = null
    private var strandColors: HolidayChoices.Lights? = null
    /** The lights' opacity: they fade out over 300 ms while an app's window lies against the bar, and in again. */
    private var lightsAlpha = 0f
    private var confetti: Confetti? = null
    /** A look a debug build staged ([HolidayRun.staged]), waiting for what it shows to be there. */
    private var staged: String? = null
    /** The local time at the last tick, for the confetti's midnight. */
    private var lastLocal: LocalDateTime? = null

    private val panes = EnumMap<Win, Pane>(Win::class.java)
    /** What runs as the windows see it, and the windows up for it: filled in again for each frame, never made anew. */
    private val scene = Scene()
    private val up: EnumSet<Win> = EnumSet.noneOf(Win::class.java)
    /**
     * For Thomas's hand-overs between windows: the windows that have drawn since he was last handed to them ([handBack]),
     * each one's frames so far, by its ordinal, and the windows that have shown a frame where they stand ([Pane.shown]).
     */
    private val drawn: EnumSet<Win> = EnumSet.noneOf(Win::class.java)
    private val shownWins: EnumSet<Win> = EnumSet.noneOf(Win::class.java)
    private val frameCounts = IntArray(Win.entries.size)
    private val handBack = HolidayLayerRules.HandBack()
    /** What the layer knows of its windows as a frame begins, for his own window's steps and hand-overs. */
    private val seen = Steps.Facts()
    /** The last [PLACED] places Thomas's own window was put at, as left, top, right, bottom: how the window list knows it. */
    private val placedAt = IntArray(PLACED * 4)
    private var placedCount = 0
    private var placedNext = 0
    /** When Thomas's own window last went (uptime ms): the window list may show it a moment longer ([thomasPlaced]). */
    private var thomasDownAt = 0L
    /**
     * A window added while Thomas's own was up lies over it, and would draw the snow over him: his is put up again on top,
     * in a step of its own ([Steps.stack]: the others take him, a new one comes on top, empty, and takes him back).
     * [above]: the windows added since his was last put on top. It is put up again only while it stands still and one of
     * them that lies over it is still up: not for the band that comes for a step and goes after it, nor for a window
     * elsewhere on the screen.
     */
    private val above: EnumSet<Win> = EnumSet.noneOf(Win::class.java)
    /**
     * The window his own was, while the one put up again on top hasn't taken him yet: it draws nothing, and takes a click on
     * him meanwhile, as Android passes a touch to a window only once it has shown a frame. It goes once the new one has him
     * ([Steps.Phase.STILL]).
     */
    private var oldThomas: Pane? = null
    /** The frames Thomas's own windows have drawn, all told: what his window's steps count by ([HolidayLayerRules.Steps]). */
    private var thomasFrames = 0
    /** The times his own window was moved (Android's `updateViewLayout`), for the debug line and the tests. */
    private var thomasMoves = 0
    private var frameAt = 0L
    /** When the next frame is due by its rate ([HolidayLayerRules.nextDue]), in ns; 0: none. */
    private var due = 0L
    /** The frames a second the next frame was asked for at; 0: none is asked for. */
    private var asked = 0
    private var inFrame = false
    /** The frames a second last decided, for the debug line. */
    private var fps = 0
    private var tickEvery = Long.MAX_VALUE

    fun start() {
        if (started) return
        started = true
        scope.launch { HolidayChoices.state.collect { decide() } }
        // "Display over other apps" given or taken back in Android's settings, as Setup and the item observe it: asked again.
        scope.launch { Setup.state.map { Access.OVERLAY in it.access }.distinctUntilChanged().collect { granted = null; decide() } }
        // The Holiday item taken out of the layout (or put back): what it ran ends at once, whatever the bar says next.
        scope.launch { Store.config.map { c -> c.items.any { it.type == HolidayItem.type } }.distinctUntilChanged().collect { decide() } }
        scope.launch { HolidayRun.staged.collect { staged = it; decide() } }
        scope.launch { HolidayRun.sweep.collect { field?.sweep(); apply() } }
        main.post(tick)
    }

    fun stop() {
        if (!started) return
        started = false
        main.removeCallbacks(tick)
        main.removeCallbacks(regrounded)
        main.removeCallbacks(again)
        frames(0)
        for (w in WINS) takeDown(w)
        drop()
        paneContext = null
        wm = null
    }

    /**
     * What a look at the bar found: [facts] for [HolidayRules.layerShows], whether an app's window lies against the bar
     * (the lights fade out for it), and where the Holiday item is drawn on the screen. With [measure] (a look by
     * `BarController.check`) the window metrics are read again (the ground, the status bar, the display's refresh) and
     * Android is asked whether the access is given, only while something may show; a strip coming or going reads neither.
     */
    fun update(facts: HolidayRules.LayerFacts, appAgainstBar: Boolean, itemAt: Rect?, measure: Boolean) {
        this.facts = facts
        this.appAgainstBar = appAgainstBar
        this.itemAt = itemAt
        decide(measure)
    }

    /** The bar left the screen: every window goes, and what runs waits as it is. */
    fun hide() {
        facts = facts?.copy(stripOnView = false)
        decide()
    }

    /** Thomas's own window is up: the one of the layer's that Android lists, since it takes touches. */
    val thomasUp: Boolean get() = panes[Win.THOMAS] != null || oldThomas != null

    /**
     * The places Thomas's own window was put at lately, newest first, while it is up and for [THOMAS_LISTED_MS] after it
     * went (none after that): what tells it apart in the window list ([HolidayGeometry.thomasListed]), whose box for it
     * can be a frame or two behind, and which can still list it a moment after it went.
     */
    fun thomasPlaced(): List<Box> {
        if (!thomasUp && SystemClock.uptimeMillis() - thomasDownAt > THOMAS_LISTED_MS) return emptyList()
        return List(placedCount) { n ->
            val i = Math.floorMod(placedNext - 1 - n, PLACED) * 4
            Box(placedAt[i], placedAt[i + 1], placedAt[i + 2], placedAt[i + 3])
        }
    }

    /**
     * A click on Thomas (his window's, or a debug build's `holiday poke`): what he did ([Visit.poke]), or null while it does
     * nothing (no visit, the layer hidden, or he isn't [Visit.pokeable]). The frames follow at once.
     */
    fun poke(): Poke? {
        if (!started || !shows || !access) return null
        val did = visit?.poke() ?: return null
        apply()
        return did
    }

    /** `debug holiday poke`: a click on Thomas, and what he did (`turn`, `jump`, `shovel`) or `nothing: why`. */
    fun pokeSaid(): String {
        val v = visit
        val why = when {
            !started -> "not started"
            v == null -> "no visit"
            !shows -> "hidden"
            !access -> "no access"
            else -> v.whyNot
        }
        if (why != null) return "nothing: $why"
        return poke()?.name?.lowercase() ?: "nothing"
    }

    /**
     * `debug holiday-layer`: what is up and what runs, in numbers; for Thomas's own window its place, its step, how often
     * it was moved, and how many hand-overs were one frame of every window (`synced`) or the overlap (`fallbacks`). Nothing
     * of the screen but its size.
     */
    fun dump(): String {
        val g = geo
        val f = field
        val st = scene.steps
        val own = panes[Win.THOMAS]?.params?.let { "[${it.x},${it.y}][${it.x + it.width},${it.y + it.height}]" } ?: "down"
        val step = if (st.placed) st.phase.name.lowercase() else "none"
        return "holiday-layer: windows=${panes.keys.joinToString(",") { it.name.lowercase() }} fps=$fps hz=${hz.roundToInt()} " +
            "tick=${tickEvery / 1000}s shows=$shows access=$access season=$season wants=$wants ground=${g?.groundY} top=${g?.top} side=${g?.side} " +
            "snow=${f?.let { "flakes=${it.flakes.size} falling=${it.falling} drift=${it.hasDrift}" } ?: "none"} " +
            "visit=${visitSaid()} thomas=$own step=$step moves=$thomasMoves synced=${st.synced} fallbacks=${st.fallbacks} " +
            "pokeable=${visit?.pokeable == true} " +
            "snowman=${snowmanSaid()} lights=${strand?.let { "${(lightsAlpha * 100).roundToInt()}%" } ?: "none"} " +
            "confetti=${confetti?.bits?.size ?: "none"} staged=${staged ?: "none"}"
    }

    /** The visit in the debug line: Thomas's pose, the act on, and whether Santa is on his way; or none. */
    private fun visitSaid(): String {
        val v = visit ?: return "none"
        return "${v.elf.pose.name.lowercase()} act=${v.act?.name?.lowercase() ?: "none"} home=${v.goingHome}"
    }

    /** The snowman in the debug line: none, building, or standing with how far it has melted. */
    private fun snowmanSaid(): String {
        val sm = visit?.snowman ?: snowman ?: return "none"
        return when {
            sm.gone -> "none"
            sm.standing -> "standing ${(sm.melt * 100).roundToInt()}%"
            else -> "building"
        }
    }

    // ---- deciding, off the frames

    /**
     * What the choices, the facts and the season ask for now: which effects run, whether the layer shows, and what is made
     * or let go. Runs on a look at the bar, a change of the choices, the access or the layout, a staged look, and the tick.
     */
    private fun decide(measure: Boolean = false) {
        if (!started) return
        var c = HolidayChoices.state.value
        val hasItem = Store.config.value.items.any { it.type == HolidayItem.type }
        val local = HolidayRules.local(Now.wall())
        season = HolidayRules.inSeason(local)
        wants = HolidayLayerRules.wants(c, hasItem, season)
        // Out of the season, or with the item gone, every effect stops at once.
        if (!hasItem || !season) drop()
        val f = facts?.copy(inSeason = season)
        shows = f != null && HolidayRules.layerShows(f)
        lightsShow = f != null && HolidayRules.lightsShow(f, appAgainstBar)
        // Hidden, the lights come back fading in, and confetti that was flying is over: nothing is saved up for later.
        if (!shows) { lightsAlpha = 0f; confetti = null }
        // Holiday cheer's own Allow, pressed with every effect off, waits for the access to be read.
        val allowed = c.asked && hasItem && season
        if (shows && (wants.any || alive() || allowed)) {
            if (measure || geo == null) measure()
            if (measure || granted == null) {
                granted = Accesses.granted(context, Access.OVERLAY)
                if (c.asked) {
                    HolidayChoices.update { HolidayRules.afterAllow(it, granted == true) }
                    c = HolidayChoices.state.value
                    wants = HolidayLayerRules.wants(c, hasItem, season)
                }
            }
            access = granted == true && SystemClock.uptimeMillis() - refusedAt >= RETRY_MS
        }
        follow(c)
        schedule(HolidayLayerRules.tickMs(wants, shows, local))
        apply()
    }

    /** Makes what the choices ask for and isn't there yet, while it can be shown; lets go of what they no longer ask for. */
    private fun follow(c: HolidayChoices.State) {
        val g = geo
        val s = screen
        val canMake = shows && access && g != null && s != null
        val fl = field
        if (wants.sides) {
            val made = fl ?: if (canMake) {
                SnowField(s!!.width().toFloat(), (s.bottom - g!!.top).toFloat(), g.side.toFloat(), density, random)
                    .apply { ground((g.groundY - g.top).toFloat()) }.also { field = it }
            } else null
            made?.apply { falling = true; settle = c.settle; amount(amountOf(c.amount)) }
        } else if (fl != null) {
            // Stopped: the last flakes fall, and the drift melts (over twenty minutes, quickly with Settle off).
            fl.falling = false
            fl.settle = c.settle
        }

        if (visit != null && !wants.elf) sendHome(timeUp = false)
        if (visit == null && wants.elf && canMake && !visitOver()) {
            visit = Visit(s.width().toFloat(), (s.bottom - g.top).toFloat(), g.side.toFloat(), density, random).apply {
                ground((g.groundY - g.top).toFloat())
                // One that stands from an earlier visit is his: he builds no second one beside it.
                snowman = this@HolidayLayer.snowman?.takeIf { !it.gone }
                drift = field
            }
            snowman = null
        }
        visit?.let { v ->
            if (v.tricks.deer != c.deer || v.tricks.shovel != c.shovel || v.tricks.snowman != c.snowman) {
                v.tricks = Tricks(c.deer, c.shovel, c.snowman)
            }
        }

        if (wants.lights && canMake && (strand == null || strandColors != c.lightColors)) {
            strand = LightsStrand(g!!.lights.width().toFloat(), density, paletteOf(c.lightColors), random)
            strandColors = c.lightColors
        }
        if (!wants.confetti) confetti = null

        when (staged) {
            "drift" -> field?.let { it.fill(); staged = null }
            "nap" -> visit?.let { it.elf.napNow(); staged = null }
            "midnight" -> if (canMake) { burst(); staged = null }
            "deer" -> visit?.let { it.stage(Act.DEER); staged = null }
            "snowman" -> visit?.let { it.stage(Act.SNOWMAN); staged = null }
            "santa" -> visit?.let { it.stage(Act.SANTA); staged = null }
            // A stretch of drift deep enough to shovel: the whole drift, as `drift` has it.
            "shovel" -> {
                val v = visit
                val fl = field
                if (v != null && fl != null) {
                    fl.fill()
                    v.drift = fl
                    v.stage(Act.SHOVEL)
                    staged = null
                }
            }
        }
    }

    /**
     * Thomas's visit is over ([timeUp]) or he was switched off: while the layer shows, Santa's sleigh comes for him
     * (acts.md, "When a visit ends"), and a visit whose time ran out turns him off once the sleigh has gone ([step]). While
     * it doesn't show nobody would see Santa come, and the visit is let go at once, as in 2.4; a snowman it built stays. A
     * sleigh already on its way finishes the pickup, hidden or not: hidden, it waits as it is, and comes back as it was.
     */
    private fun sendHome(timeUp: Boolean) {
        val v = visit
        if (v == null) {
            if (timeUp) HolidayRun.elfLeft()
            return
        }
        if (v.goingHome) return
        if (shows && access) {
            v.goHome()
            HolidayRun.going(v.goingHome)
            return
        }
        letGo(v)
        if (timeUp) HolidayRun.elfLeft()
    }

    /**
     * The visit is over and gone; a snowman it built stands on by itself. One still in the making stays as built, as when
     * Santa comes for him during the build ([Snowman.leave]).
     */
    private fun letGo(v: Visit) {
        v.snowman?.takeIf { !it.gone && (it.built || it.leave()) }?.let { sm ->
            sm.drift = field
            snowman = sm
        }
        visit = null
        HolidayRun.going(false)
    }

    private fun visitOver() = HolidayRun.elfUntil.value?.let { HolidayRun.clock() >= it } == true

    /** Confetti from the Holiday item's place in the bar, or the bar's middle while it isn't drawn. */
    private fun burst() {
        val g = geo ?: return
        val s = screen ?: return
        val at = itemAt
        val x = (at?.exactCenterX() ?: (s.left + s.width() / 2f)) - s.left
        val y = (at?.exactCenterY() ?: (s.top + g.top) / 2f) - g.top
        confetti = Confetti(x, y, g.confetti.width().toFloat(), g.confetti.height().toFloat(), random, density)
    }

    private fun alive() = field != null || visit != null || snowman != null || strand != null || confetti != null

    /** Everything that runs goes: no flake, no Thomas, no snowman, no lights, no confetti. */
    private fun drop() {
        field = null
        visit = null
        snowman = null
        HolidayRun.going(false)
        strand = null
        strandColors = null
        lightsAlpha = 0f
        confetti = null
        HolidayRun.hasDrift = false
    }

    /**
     * The window metrics, as `BarController.check` reads them: the screen, the status bar's height and the
     * `navigationBars` inset that shows, and the display's refresh. A ground that moved moves the drift (it falls away and
     * settles anew) and Thomas (he drops or hops to it); another screen (its size, its density, the status bar) lets
     * everything go, to start anew.
     */
    private fun measure() {
        val m = runCatching { metricsWm.currentWindowMetrics }.getOrNull() ?: return
        val insets = m.windowInsets
        val s = m.bounds.box()
        val d = context.resources.displayMetrics.density
        val next = HolidayGeometry.of(s, insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top,
            insets.getInsets(WindowInsets.Type.navigationBars()).bottom, d)
        val before = geo
        geo = next
        if (before == null || s != screen || d != density || next.top != before.top) {
            if (before != null) drop()
            screen = s
            density = d
        } else if (next.groundY != before.groundY) {
            val ground = (next.groundY - next.top).toFloat()
            field?.ground(ground)
            visit?.ground(ground)
            snowman?.ground(ground)
        }
        hz = runCatching { context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate }
            .getOrNull()?.takeIf { it >= 1f } ?: 60f
    }

    // ---- the windows

    /**
     * Which windows are up for what runs now, placed; then the frames for it. An add that fails takes every window down.
     * Runs for every frame: it fills in the one [scene] and [up] there are, and makes nothing.
     */
    private fun apply() {
        if (!started) return
        val g = geo
        val inOthers = scene.elfInOthers
        // What his own window's steps go by, from the windows as the last frame left them ([seen]).
        for (w in WINS) frameCounts[w.ordinal] = panes[w]?.frames ?: 0
        drawnSince()
        shownWins.clear()
        for (w in WINS) if (panes[w]?.shown == true) shownWins.add(w)
        val f = seen
        f.now = SystemClock.uptimeMillis()
        f.drew = thomasFrames
        f.handed = g == null || HolidayLayerRules.handed(scene, g, up, drawn)
        f.othersShown = g == null || HolidayLayerRules.ready(scene, g, up, shownWins)
        f.ownShown = Win.THOMAS in shownWins
        f.covered = coveredBy(g)
        fill()
        if (g == null) up.clear() else HolidayLayerRules.up(scene, g, up)
        // What comes is up before what goes leaves, so no frame shows neither. Thomas's own comes last ([WINS]' order).
        if (g != null) for (w in WINS) if (w in up && !place(w, g, Win.LIGHTS in up)) { refused(); return }
        for (w in WINS) if (w !in up) takeDown(w)
        // The one put up again on top has him: the one it was goes.
        if (scene.steps.phase == Steps.Phase.STILL) oldThomas?.let { oldThomas = null; gone(it) }
        // He changes hands in this frame: in one frame of every window, or by the overlap.
        if (g != null && scene.steps.swap != Steps.Swap.NONE) swap(g)
        // Handed from his own window to the ones he is in: from now on each counts once it has drawn again.
        if (!inOthers && scene.elfInOthers) {
            handBack.back(frameCounts)
            drawnSince()
        }
        for (w in WINS) panes[w]?.invalidate()
        panes[Win.THOMAS]?.hand(visit?.pokeable == true)
        fps = if (g == null) 0 else HolidayLayerRules.fps(scene)
        frames(fps)
    }

    /**
     * The swap [Steps.swap] asks for: the next frame of every window that is up, applied together ([FrameSync]), with
     * him in the ones that take him and out of the one that lets him go. Each of those must have shown a frame of its own
     * already (a new window's first is the system's): else it waits for a later frame ([Steps.notYet]; the steps fall back
     * to the overlap only half a second into the hand-over). Where Android won't have a window in it, the overlap.
     */
    private fun swap(g: HolidayGeometry.Windows) {
        val lightsUp = Win.LIGHTS in up
        var ok = panes[Win.THOMAS]?.shown == true
        for (w in WINS) {
            if (w == Win.THOMAS || w !in up || !scene.thomasIn(HolidayLayerRules.boxOf(w, g, lightsUp))) continue
            if (panes[w]?.shown != true) ok = false
        }
        if (!ok) {
            scene.steps.notYet()
            return
        }
        val group = sync.group()
        for (w in WINS) {
            val p = panes[w] ?: continue
            // One still showing its first frame has him in neither, and stays out of it.
            if (p.shown && !group.add(p)) ok = false
        }
        val id = scene.swapped(ok)
        group.ready(if (id == 0) null else Runnable { committed(id) })
    }

    /** The frame of swap [id] is on the screen: the hand-over goes on at once. */
    private fun committed(id: Int) {
        scene.steps.committed(id)
        apply()
    }

    /** A window of the layer's has shown a frame where it stands: a hand-over that waits for it goes on at once. */
    private fun onShown() {
        if (scene.steps.handing) apply()
    }

    /**
     * The windows that have drawn since Thomas was last handed to them ([handBack]), from their frames so far
     * ([frameCounts]): [drawn].
     */
    private fun drawnSince() {
        drawn.clear()
        for (w in WINS) if (w != Win.THOMAS && handBack.drawnSince(w, frameCounts[w.ordinal])) drawn.add(w)
    }

    /** [scene] as things stand now ([seen]: the windows, for his own window's steps); and whether Santa is on his way. */
    private fun fill() {
        val s = scene
        val g = geo
        val sc = screen
        val v = visit
        val target = lightsTarget()
        s.access = access
        s.shows = shows
        // First: the sides start under the lights while they are up, and the snow is placed by that.
        s.lights = strand != null && (lightsAlpha > 0f || target > 0f)
        s.lightsFading = strand != null && lightsAlpha != target
        HolidayLayerRules.snow(s, field, g, sc?.left ?: 0)
        HolidayLayerRules.acts(s, v, snowman, g, sc?.left ?: 0)
        HolidayLayerRules.thomas(s, v, g?.takeIf { sc != null }, sc?.left ?: 0, seen)
        s.confetti = confetti?.done == false
        HolidayRun.going(v?.goingHome == true)
    }

    private fun lightsTarget() = if (wants.lights && lightsShow && strand != null) 1f else 0f

    /** [w] up at its place: added, or moved and sized where it changed. False: Android doesn't allow it, or refused it. */
    private fun place(w: Win, g: HolidayGeometry.Windows, lightsUp: Boolean): Boolean {
        val s = scene
        // Thomas's own window stands where its steps put it ([Scene.steps]); while he leaves it, where it was.
        val mine = w == Win.THOMAS
        if (mine && !s.own) return true
        // To be put up again on top ([Steps.stack]): the others have him, and a new one comes over them, empty. This one,
        // empty too, stays and takes a click until that has him ([oldThomas]).
        var again = false
        if (mine) panes[Win.THOMAS]?.let { p ->
            if (p.stack != s.steps.stack) {
                panes.remove(Win.THOMAS)
                oldThomas?.let { gone(it) }
                oldThomas = p
                again = true
            }
        }
        val box = if (mine) null else HolidayLayerRules.boxOf(w, g, lightsUp)
        val left = box?.left ?: s.ownLeft
        val top = box?.top ?: s.ownTop
        val right = box?.right ?: s.ownRight
        val bottom = box?.bottom ?: s.ownBottom
        if (right <= left || bottom <= top) { takeDown(w); return true }
        panes[w]?.let { pane ->
            // Moved or resized by a pixel or more: Android is told; else nothing.
            if (pane.at(left, top, right, bottom, g)) {
                runCatching { pane.manager.updateViewLayout(pane, pane.params) }
                // It takes him (again) only once it has shown a frame where it stands now.
                pane.showNext()
                if (mine) {
                    thomasMoves++
                    placed(left, top, right, bottom)
                }
            }
            return true
        }
        // About to add: asked again, as Android has it now.
        if (!Accesses.granted(context, Access.OVERLAY)) return false
        val manager = windowManager() ?: return false
        val pane = Pane(paneContext ?: context, manager, w).also { it.at(left, top, right, bottom, g) }
        try {
            manager.addView(pane, pane.params)
        } catch (e: RuntimeException) {
            // The access taken back, or the window context gone: no window, no crash, and nothing of the exception's detail.
            // The next add makes a new window context; the windows that are up go through the one they came by.
            Log.w(tag, "holiday: a window was refused (${w.name.lowercase()})")
            refusedAt = SystemClock.uptimeMillis()
            paneContext = null
            wm = null
            return false
        }
        panes[w] = pane
        handBack.added(w)
        if (mine) {
            pane.stack = s.steps.stack
            // Put up again on top, it is the same window to the window list, which may still list where it was.
            if (!again) placedCount = 0
            above.clear()
            placed(left, top, right, bottom)
        } else if (panes[Win.THOMAS] != null) above.add(w)
        return true
    }

    /** A window added after Thomas's own lies over it and is up this frame ([above], [up], [HolidayLayerRules.covered]). */
    private fun coveredBy(g: HolidayGeometry.Windows?): Boolean {
        val p = panes[Win.THOMAS]?.params ?: return false
        if (g == null) return false
        return HolidayLayerRules.covered(Box(p.x, p.y, p.x + p.width, p.y + p.height), above, up, g)
    }

    /** Thomas's own window was put at [left], [top], [right], [bottom]: kept among the last [PLACED] ([thomasPlaced]). */
    private fun placed(left: Int, top: Int, right: Int, bottom: Int) {
        val i = placedNext * 4
        placedAt[i] = left
        placedAt[i + 1] = top
        placedAt[i + 2] = right
        placedAt[i + 3] = bottom
        placedNext = (placedNext + 1) % PLACED
        placedCount = min(PLACED, placedCount + 1)
    }

    /** The window context for app overlays on the default display, made once; the application's own where none can be made. */
    private fun windowManager(): WindowManager? {
        wm?.let { return it }
        val made = runCatching {
            val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            display?.let { context.createWindowContext(it, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) }
        }.getOrNull() ?: context.applicationContext
        paneContext = made
        return made.getSystemService(WindowManager::class.java).also { wm = it }
    }

    private fun takeDown(w: Win) {
        if (w == Win.THOMAS) {
            oldThomas?.let { oldThomas = null; gone(it) }
            above.clear()
            // The next window of his is put up anew, where he is then.
            scene.steps.gone()
        } else above.remove(w)
        val pane = panes.remove(w) ?: return
        gone(pane)
    }

    private fun gone(pane: Pane) {
        runCatching { pane.manager.removeViewImmediate(pane) }
        if (pane.win == Win.THOMAS && !thomasUp) thomasDownAt = SystemClock.uptimeMillis()
    }

    /**
     * Android didn't allow a window, or refused one: every window goes, nothing is drawn, and the access counts as not
     * given until Android says it is again. Setup's state is asked again, so the menu says what is missing.
     */
    private fun refused() {
        access = false
        for (w in WINS) takeDown(w)
        fps = 0
        frames(0)
        HolidayItem.askAccess()
    }

    /**
     * A window of the layer's: it draws what runs, each at its offset from the effects' frame. Thomas's own ([Win.THOMAS])
     * draws him alone, takes a click on him ([PokeGesture]) and shows a hand while a click would do something; the others
     * take no touch. None is for a screen reader: they are decoration that moves all the time.
     */
    @SuppressLint("ViewConstructor")
    private inner class Pane(context: Context, val manager: WindowManager, val win: Win) : View(context) {
        val params = WindowManager.LayoutParams().apply {
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            format = PixelFormat.TRANSLUCENT
            flags = (if (win.touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            alpha = OPACITY
            gravity = Gravity.TOP or Gravity.LEFT
            // Exactly where it is put, the bars' insets or not: the confetti falls past the taskbar's.
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setTitle(win.title)
        }
        private var dx = 0f
        private var dy = 0f
        /** The frames it has drawn since it was added, for Thomas's hand-over between windows. */
        var frames = 0
            private set
        /**
         * It has shown a frame where it stands now: its first, or its first since it was moved (2.5.3). Only then may it
         * take Thomas in a swap of one frame, as only then is that frame the swap's and not the system's.
         */
        var shown = false
            private set
        private var showing = 0
        /** For Thomas's own: the time it was put up on top for ([Steps.stack]). */
        var stack = 0
        private val gesture = if (win.touchable) {
            val vc = ViewConfiguration.get(context)
            PokeGesture(vc.scaledTouchSlop.toFloat(), ViewConfiguration.getLongPressTimeout().toLong())
        } else null
        private val handIcon = if (win.touchable) PointerIcon.getSystemIcon(context, PointerIcon.TYPE_HAND) else null
        private var handShown = false

        init {
            // New insets (the taskbar hidden or shown): the ground is read again.
            setOnApplyWindowInsetsListener { _, insets -> main.removeCallbacks(regrounded); main.post(regrounded); insets }
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        /** Its first frame: from now on Android has a window for it, and that frame is on the screen once it is shown. */
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            showNext()
        }

        /** Shown once its next frame is on the screen ([shown]); not until then. Not attached yet, [onAttachedToWindow] asks. */
        fun showNext() {
            shown = false
            val n = ++showing
            if (!isAttachedToWindow) return
            sync.next(this, Runnable {
                if (n == showing) {
                    shown = true
                    onShown()
                }
            })
        }

        /** Put from [left], [top] to [right], [bottom] (screen px); whether its place or size changed. */
        fun at(left: Int, top: Int, right: Int, bottom: Int, g: HolidayGeometry.Windows): Boolean {
            dx = (g.confetti.left - left).toFloat()
            dy = (g.top - top).toFloat()
            val changed = params.x != left || params.y != top || params.width != right - left || params.height != bottom - top
            params.x = left
            params.y = top
            params.width = right - left
            params.height = bottom - top
            return changed
        }

        override fun onDraw(c: Canvas) {
            frames++
            val v = visit
            val flying = confetti?.takeIf { !it.done }
            if (win == Win.THOMAS) {
                // The one it was, while one put up again on top takes him ([oldThomas]): nothing more, and no frame of his.
                if (this !== panes[Win.THOMAS]) return
                thomasFrames++
                // About to move, or moving: nothing, so that he is never drawn where the window was ([Steps]). The windows
                // he is in draw him meanwhile, and all that is in front of him.
                if (!scene.steps.draws) return
                // Him, and what the board draws in front of him, over the windows that draw what is behind him.
                v?.elf?.let { HolidayPaint.elf(c, it, dx, dy) }
                HolidayPaint.front(c, v, snowman, dx, dy)
                flying?.let { HolidayPaint.confetti(c, it, dx, dy) }
                return
            }
            field?.let { HolidayPaint.snow(c, it, dx, dy) }
            // The lights' own frame is their window's, which the confetti's shares.
            if (win == Win.LIGHTS || win == Win.CONFETTI) strand?.let { HolidayPaint.lights(c, it, lightsAlpha) }
            val own = panes[Win.THOMAS]?.params
            if (scene.elfInOthers || own == null) {
                HolidayPaint.acts(c, v, snowman, dx, dy)
                if (win == Win.CONFETTI) flying?.let { HolidayPaint.confetti(c, it, dx, dy) }
                return
            }
            // His own window has him: what is behind him is drawn here, and what is in front of him here only outside it.
            HolidayPaint.acts(c, v, snowman, dx, dy, elf = false, front = false)
            c.save()
            val x = (own.x - params.x).toFloat()
            val y = (own.y - params.y).toFloat()
            c.clipOutRect(x, y, x + own.width, y + own.height)
            HolidayPaint.front(c, v, snowman, dx, dy)
            if (win == Win.CONFETTI) flying?.let { HolidayPaint.confetti(c, it, dx, dy) }
            c.restore()
        }

        /** The hand over Thomas while a click would do something ([on]), else the pointer as it is: set as it changes. */
        fun hand(on: Boolean) {
            if (handIcon == null || on == handShown) return
            handShown = on
            pointerIcon = if (on) handIcon else null
        }

        override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon? =
            if (handShown) handIcon else super.onResolvePointerIcon(event, pointerIndex)

        /**
         * A press on Thomas's own window: a click (a mouse's or a finger's, [PokeGesture]) pokes him; anything else does
         * nothing. Every press is the window's: none passes on to what is under it.
         */
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val g = gesture ?: return false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    g.down(ev.rawX, ev.rawY, ev.eventTime, ev.buttonState and (MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_TERTIARY) == 0)
                MotionEvent.ACTION_MOVE -> g.move(ev.rawX, ev.rawY, ev.eventTime)
                MotionEvent.ACTION_UP -> if (g.up(ev.rawX, ev.rawY, ev.eventTime)) performClick()
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> g.cancel()
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            poke()
            return true
        }
    }

    // ---- the frames and the tick

    private val frame = Choreographer.FrameCallback { nanos -> onFrame(nanos) }

    /**
     * Frames at [rate] a second from now on; 0: none. From a frame the next is asked for to land on the display's refresh
     * that keeps the rate, whatever the display's ([HolidayLayerRules.nextDue], [HolidayLayerRules.askIn]); a faster rate
     * than the one asked for asks at once.
     */
    private fun frames(rate: Int) {
        if (rate <= 0) {
            if (asked > 0) choreographer.removeFrameCallback(frame)
            asked = 0
            frameAt = 0L
            due = 0L
            return
        }
        if (asked >= rate) return
        if (asked > 0) choreographer.removeFrameCallback(frame)
        val delay = if (inFrame) {
            due = HolidayLayerRules.nextDue(due, frameAt, rate)
            HolidayLayerRules.askIn(due, monotonicNanos(), hz)
        } else 0L
        choreographer.postFrameCallbackDelayed(frame, delay)
        asked = rate
    }

    /**
     * Now on the frames' clock: CLOCK_MONOTONIC, as Choreographer's frame times are (and a test's looper clock, which
     * `System.nanoTime` in the app's code is not). Before Android 15 in whole milliseconds, which the delay is anyway.
     */
    private fun monotonicNanos(): Long =
        if (Build.VERSION.SDK_INT >= 35) SystemClock.uptimeNanos() else SystemClock.uptimeMillis() * 1_000_000L

    private fun onFrame(nanos: Long) {
        asked = 0
        if (!started) return
        val dt = if (frameAt == 0L) 0f else (nanos - frameAt) / 1e9f
        frameAt = nanos
        step(dt)
        inFrame = true
        try { apply() } finally { inFrame = false }
    }

    /** Everything that runs moves on by [dt] seconds; what has nothing left to show is let go. */
    private fun step(dt: Float) {
        field?.let { f ->
            f.step(dt)
            HolidayRun.hasDrift = f.hasDrift
            if (f.idle) { field = null; HolidayRun.hasDrift = false }
        }
        visit?.let { v ->
            v.drift = field
            v.snowFalling = field?.falling == true
            v.step(dt)
            if (v.gone) {
                letGo(v)
                // The visit's time ran out: he is off now, with Santa. Switched on again meanwhile, he comes back in.
                if (HolidayChoices.state.value.elf && visitOver()) HolidayRun.elfLeft() else main.post(again)
            }
        }
        // A snowman of an earlier visit melts while it is drawn (frames run only then), Thomas being gone.
        snowman?.let { sm ->
            sm.drift = field
            sm.step(dt, melting = true)
            if (sm.gone) snowman = null
        }
        val target = lightsTarget()
        if (lightsAlpha < target) lightsAlpha = min(target, lightsAlpha + dt / FADE_S)
        else if (lightsAlpha > target) lightsAlpha = max(target, lightsAlpha - dt / FADE_S)
        strand?.step(dt)
        if (strand != null && !wants.lights && lightsAlpha <= 0f) { strand = null; strandColors = null }
        confetti?.let { k -> k.step(dt); if (k.done) confetti = null }
    }

    private val again = Runnable { decide() }
    /** New insets on a window of the layer's (the taskbar hidden or shown): the ground is read again, and nothing else. */
    private val regrounded = Runnable { if (started && geo != null) { measure(); decide() } }

    private val tick = Runnable { tick() }

    /** The tick within [every] ms: one asked for later than that is asked for again. */
    private fun schedule(every: Long) {
        if (every >= tickEvery) return
        main.removeCallbacks(tick)
        main.postDelayed(tick, delayOf(every))
        tickEvery = every
    }

    /** Once a second on the second (just after the Ticker's, so the year turns in the bar and the confetti together); else [every]. */
    private fun delayOf(every: Long) = if (every <= 1_000L) 1_000L - Math.floorMod(Now.wall(), 1_000L) + TICK_AFTER_MS else every

    /**
     * The snow's time and Thomas's visit, which run on while the layer is hidden; the season's first and last day; and
     * midnight on New Year's Eve, which fires only if the layer shows at that moment ([ConfettiRules.fires]). Then the
     * next, as [HolidayLayerRules.tickMs] says.
     */
    private fun tick() {
        if (!started) return
        main.removeCallbacks(tick)
        val now = HolidayRun.clock()
        val c = HolidayChoices.state.value
        if (c.sides && HolidayRun.sidesUntil.value?.let { now >= it } == true) HolidayRun.sidesExpired()
        if (c.elf && visitOver()) { sendHome(timeUp = true); apply() }
        val local = HolidayRules.local(Now.wall())
        val prev = lastLocal
        lastLocal = local
        if (HolidayRules.inSeason(local) != season) decide()
        if (prev != null && wants.confetti && ConfettiRules.fires(prev, local, shows && access)) {
            burst()
            // The bar says the new year in the same moment.
            Ticker.refresh(HolidayItem.type)
            apply()
        }
        tickEvery = HolidayLayerRules.tickMs(wants, shows, local)
        main.postDelayed(tick, delayOf(tickEvery))
    }

    private companion object {
        /** The windows' opacity: Android lets a touch through an untrusted overlay at this or below. */
        const val OPACITY = 0.8f
        /** The lights fade out and in over 300 ms. */
        const val FADE_S = 0.3f
        /** After a refused add, this long before the next. */
        const val RETRY_MS = 5_000L
        /** The tick once a second comes this long after the second (the Ticker's 5 ms after it). */
        const val TICK_AFTER_MS = 10L
        /** The windows, in their order, for the frames' loops (which make no iterator). */
        val WINS = Win.entries.toTypedArray()
        /** How many of the last places of Thomas's own window are kept for the window list ([thomasPlaced]). */
        const val PLACED = 16
        /** How long after Thomas's own window went the window list may still show it, in ms. */
        const val THOMAS_LISTED_MS = 3_000L

        fun amountOf(a: HolidayChoices.Amount) = when (a) {
            HolidayChoices.Amount.LIGHT -> SnowField.Amount.LIGHT
            HolidayChoices.Amount.STEADY -> SnowField.Amount.STEADY
            HolidayChoices.Amount.HEAVY -> SnowField.Amount.HEAVY
        }

        fun paletteOf(l: HolidayChoices.Lights) = when (l) {
            HolidayChoices.Lights.CLASSIC -> LightsStrand.CLASSIC
            HolidayChoices.Lights.WARM -> LightsStrand.WARM
            HolidayChoices.Lights.MINT -> LightsStrand.MINT
        }
    }
}

/**
 * How the holiday layer has the frames of several of its windows reach the screen together, and hears when a window's
 * frame is on the screen (2.5.3): each window's frames reach it on their own, so a hand-over of Thomas between two windows
 * would show him in both, or in neither, for a frame or two. Android's is [surfaces]; a test gives its own, since a test's
 * windows commit nothing.
 */
internal interface FrameSync {
    /** A frame of several windows: [Group.add] each, then [Group.ready]. */
    fun group(): Group

    /** [committed] runs on the main thread once [view]'s next frame is on the screen; never, if nothing tells. */
    fun next(view: View, committed: Runnable)

    interface Group {
        /** [view]'s next frame is one of this frame's, and it is asked to draw. False: Android won't have it in one. */
        fun add(view: View): Boolean

        /** Every window is in: their frames go together, and [committed] (null: none) runs once that is on the screen. */
        fun ready(committed: Runnable?)
    }

    companion object {
        /**
         * Android's `SurfaceSyncGroup` (API 34): the next frame of each window added is applied in one transaction, and an
         * empty transaction of its own, with a listener for its commit, says when that is on the screen. A window's next
         * frame alone is heard of by a transaction applied with that frame (`applyTransactionOnDraw`), with such a listener,
         * handed over just before the frame is drawn: as a window is attached its renderer isn't there yet, and the
         * transaction would be applied at once. A window's first frame goes to the window manager with it, which shows the
         * window with that frame. The listeners run on [main].
         */
        fun surfaces(main: Handler): FrameSync = object : FrameSync {
            private val onMain = Executor { main.post(it) }

            override fun group(): Group = object : Group {
                private val group = SurfaceSyncGroup("BentoBar Thomas")

                override fun add(view: View): Boolean {
                    val root = view.rootSurfaceControl ?: return false
                    return group.add(root) { view.invalidate() }
                }

                override fun ready(committed: Runnable?) {
                    if (committed != null) {
                        group.addTransaction(SurfaceControl.Transaction().addTransactionCommittedListener(onMain) { committed.run() })
                    }
                    group.markSyncReady()
                }
            }

            override fun next(view: View, committed: Runnable) {
                view.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        // The window's own observer, which a view's from before it was attached was merged into: once only.
                        val observer = view.viewTreeObserver
                        if (observer.isAlive) observer.removeOnPreDrawListener(this)
                        view.rootSurfaceControl?.applyTransactionOnDraw(
                            SurfaceControl.Transaction().addTransactionCommittedListener(onMain) { committed.run() },
                        )
                        return true
                    }
                })
                view.invalidate()
            }
        }
    }
}

/**
 * What the holiday layer decides, as plain facts ([HolidayLayer] carries it out; `HolidayLayerRulesTest`): which effects
 * the choices ask for, which windows are up for what runs, how many frames a second they are drawn at and when each is
 * asked for, how often the layer's tick runs, and whether a strip has snow in it.
 */
internal object HolidayLayerRules {
    /**
     * The layer's windows, by their titles (docs/design/2.4/holiday.md, "Windows"). Every one takes no touch but Thomas's
     * own (2.5.1, [touchable]): it takes a click on him, and passes no touch on. Last, so that it is added after the others
     * and lies over them.
     */
    enum class Win(val title: String, val touchable: Boolean = false) {
        LEFT("BentoBar snow left"),
        RIGHT("BentoBar snow right"),
        GROUND("BentoBar snow ground"),
        LIGHTS("BentoBar lights"),
        CONFETTI("BentoBar confetti"),
        THOMAS("BentoBar Thomas", touchable = true),
    }

    /** The effects over the screen the choices ask for. Snow in the bar is the strip's own and needs no window. */
    data class Wants(val sides: Boolean = false, val elf: Boolean = false, val lights: Boolean = false, val confetti: Boolean = false) {
        val any: Boolean get() = sides || elf || lights || confetti
    }

    /**
     * The choices [c] as effects: none without a Holiday item in the layout (confetti is on from the start, and bursts
     * from the item) or outside the season.
     */
    fun wants(c: HolidayChoices.State, hasItem: Boolean, inSeason: Boolean): Wants =
        if (!hasItem || !inSeason) Wants() else Wants(c.sides, c.elf, c.lights, c.confetti)

    /**
     * What runs, as the windows see it ([up], [fps]). The layer keeps one and fills it in again for every frame, so a frame
     * makes no object. [access]: "Display over other apps" is given; [shows]: [HolidayRules.layerShows]. [snowing]: snow
     * falls or flakes are still in flight, whether or not one has reached a window yet; [snowLeft], [snowRight],
     * [snowGround]: a flake or a puff of snow is in that window now ([snow], and the acts' puffs and clumps, [acts]);
     * [puffs]: snow thrown off the drift flies; [drift]: the drift stands; [elf]: Thomas is there, his box on the screen
     * from [elfLeft] to [elfBottom] ([thomas]); [lights]: the strand is drawn (fading counts); [confetti]: it flies.
     *
     * Thomas's acts (docs/design/2.5/acts.md) add their characters, each a box on the screen ([actor]: the reindeer, the
     * sleigh, its two reindeer and its reins, the snowman, a snowball): [actors] of them now. [moving]: something of the
     * visit moves (Thomas up and about, the reindeer, the sleigh, the shovel's clumps, puffs); a standing snowman doesn't.
     *
     * Thomas's own window (2.5.1, [own]): while a click on him can do something he is drawn in a window of his own, from
     * [ownLeft] to [ownBottom] on the screen, which takes a click; [ownShown]: it has him alone, so the others no longer
     * draw him ([elfInOthers]). It moves in steps after him ([steps], 2.5.2), the others having him for each step, and he
     * changes hands in one frame of every window ([handOver], [swapped], 2.5.3).
     */
    class Scene {
        private val boxes = IntArray(MOST_ACTORS * 4)
        /** How many actors' boxes this frame has. */
        var actors = 0
            private set
        var moving = false

        /** No actor this frame (yet). */
        fun noActors() {
            actors = 0
        }

        /** An actor drawn in the box from [left], [top] to [right], [bottom] on the screen; past [MOST_ACTORS], none. */
        fun actor(left: Int, top: Int, right: Int, bottom: Int) {
            if (actors >= MOST_ACTORS) return
            val i = actors * 4
            boxes[i] = left
            boxes[i + 1] = top
            boxes[i + 2] = right
            boxes[i + 3] = bottom
            actors++
        }

        /** An actor overlaps [b], as `Box.intersects` has it. */
        fun actorIn(b: Box): Boolean {
            for (a in 0 until actors) {
                val i = a * 4
                if (boxes[i] < b.right && b.left < boxes[i + 2] && boxes[i + 1] < b.bottom && b.top < boxes[i + 3]) return true
            }
            return false
        }

        var access = false
        var shows = false
        var snowing = false
        var snowLeft = false
        var snowRight = false
        var snowGround = false
        var puffs = false
        var drift = false
        var elf = false
            private set
        var elfLeft = 0
            private set
        var elfTop = 0
            private set
        var elfRight = 0
            private set
        var elfBottom = 0
            private set
        var elfNapping = false
        var lights = false
        var lightsFading = false
        var confetti = false

        /** Thomas is in [box] on the screen; null: he isn't there. */
        fun thomas(box: Box?) {
            if (box == null) elf = false else thomas(box.left, box.top, box.right, box.bottom)
        }

        /** Thomas is in the box from [left], [top] to [right], [bottom] on the screen. */
        fun thomas(left: Int, top: Int, right: Int, bottom: Int) {
            elf = true
            elfLeft = left
            elfTop = top
            elfRight = right
            elfBottom = bottom
        }

        /** Thomas overlaps [b], as `Box.intersects` has it. */
        fun thomasIn(b: Box): Boolean = elf && elfLeft < b.right && b.left < elfRight && elfTop < b.bottom && b.top < elfBottom

        /** Thomas is in his own window ([Win.THOMAS]) this frame. */
        var own = false
            private set
        var ownLeft = 0
            private set
        var ownTop = 0
            private set
        var ownRight = 0
            private set
        var ownBottom = 0
            private set
        /**
         * His own window has him alone ([Steps.shown]): the windows he overlaps no longer draw him. Until it has shown a frame
         * of its own, and while it steps, they do, so he never blinks out.
         */
        var ownShown = false

        /**
         * A hand-over of his own window's is under way ([Steps.handing], 2.5.3): the windows he is in are up for him, whether
         * or not they draw him yet, so they have shown a frame of their own before he is swapped to them.
         */
        var handOver = false

        /** Where his own window stands, its steps after him (2.5.2) and its hand-overs (2.5.3): kept from frame to frame. */
        val steps = Steps()

        /**
         * The layer made the swap [Steps.swap] asked for, in one frame of every window ([ok]), or couldn't: what draws him
         * from now on, and the swap's number for [Steps.committed] (0: none).
         */
        fun swapped(ok: Boolean): Int {
            val id = steps.swapped(ok)
            ownShown = own && steps.shown
            return id
        }

        /** Thomas's own window is from [left], [top] to [right], [bottom] on the screen; one with no room is none. */
        fun own(left: Int, top: Int, right: Int, bottom: Int) {
            own = right > left && bottom > top
            ownLeft = left
            ownTop = top
            ownRight = right
            ownBottom = bottom
        }

        /** Thomas has no window of his own this frame. */
        fun noOwn() {
            own = false
        }

        /** Thomas is drawn by the windows he overlaps, as before 2.5.1: not while his own window has him and has shown him. */
        val elfInOthers: Boolean get() = elf && !(own && ownShown)
    }

    /** Thomas's box above (and below) his feet while he jumps: the most of a jump, so the window needn't move for it. */
    private fun jumpRoom(e: Elf) = if (e.jumping) Elf.JUMP_UP * e.density / 1.5f else 0f

    /**
     * Fills in [s]'s Thomas from the visit [v] (null: none; none either while he is gone or rides in the sleigh, which
     * draws him): his box where the painter draws him, whether he naps, and his own window (2.5.1). That is up only while a
     * click on him can do something: he walks or stands on the ground between the sides' feet ([Visit.pokeable]), or a
     * click's turn or jump is under way ([Elf.tricking]; it holds the jump's whole height). Busy (an act, sitting, napping,
     * the ground moving, Santa on his way), at the edge, up a side or riding he has none and is drawn as in 2.5.0, and a
     * click there reaches the app beneath. Where it stands is [Scene.steps]' (2.5.2): around his box grown by
     * [HolidayGeometry.THOMAS_MARGIN_DP] on every side, with [HolidayGeometry.THOMAS_LEAD_DP] more ahead of him as he
     * walks, held inside the screen below the status bar ([HolidayGeometry.Windows.confetti]); it steps after him, and he
     * is handed between it and the windows he is in by [Scene.steps] (2.5.2, 2.5.3), which also says whether it draws him
     * ([Steps.draws]) and has him alone ([Steps.shown]). Off the ground or busy, he leaves it: it stays where it is until he
     * is the others' ([Steps.Phase.LEAVING]), then goes. [f]: what the layer knows of the windows this frame. The visit's
     * frame starts at the screen's left edge [screenLeft] and the status bar's lower edge, as the snow's does.
     */
    fun thomas(s: Scene, v: Visit?, g: HolidayGeometry.Windows?, screenLeft: Int, f: Steps.Facts = Steps.Facts()) {
        val st = s.steps
        val drawn = v?.elf?.takeIf { !it.gone && !it.riding }
        if (drawn == null || g == null) {
            // Nobody to hand over: his window, if up, just goes.
            s.thomas(null)
            st.drop()
            s.noOwn()
            s.ownShown = false
            s.handOver = false
            s.elfNapping = false
            return
        }
        HolidayGeometry.thomas(drawn.x, drawn.y, drawn.density, screenLeft, g.top) { l, t, r, b -> s.thomas(l, t, r, b) }
        s.elfNapping = drawn.napping
        // A turn's stand that a jump cut short is no trick once an act is on: three quick clicks, and he is busy.
        val wanted = drawn.lift == 0f && (v.pokeable || (drawn.tricking && v.act == null))
        // In a jump the window holds the whole of it from his feet on the ground, and has no lead.
        val up = jumpRoom(drawn)
        val feet = if (up > 0f) drawn.groundY else drawn.y
        val way = if (wanted && drawn.pose == Elf.Pose.WALK) drawn.facing else 0
        HolidayGeometry.thomasWindow(drawn.x, feet, up, drawn.density, screenLeft, g.top, g.confetti) { l, t, r, b -> st.need(l, t, r, b) }
        HolidayGeometry.thomasWindow(drawn.x, feet, up, drawn.density, screenLeft, g.top, g.confetti, way) { l, t, r, b -> st.want(l, t, r, b) }
        st.follow(wanted, way, f)
        if (st.placed) s.own(st.left, st.top, st.right, st.bottom) else s.noOwn()
        s.ownShown = s.own && st.shown
        s.handOver = s.own && st.handing
    }

    /**
     * Where Thomas's own window stands, how it steps after him (2.5.2), and how he changes hands between it and the windows
     * he is in (2.5.3). Moving a window costs the system a relayout, and, as this one takes touches, a new window list for
     * every accessibility service: with every frame that was a quarter of a core. So it stands still while his box and its
     * margin ([need]) are inside it and its lead is ahead of him (or he doesn't walk), and steps, to his box with the lead
     * ahead ([want]), only once they would leave it, or as he walks the other way: about once a second while he walks,
     * never while he stands.
     *
     * Each window's frames reach the screen on their own, at 0.8 each: him in two of them is darker, with a ghost, and in
     * none a blink. So he changes hands in one frame of every window that is up, applied together ([swap]: the layer does
     * it with Android's `SurfaceSyncGroup` and tells when that frame is on the screen, [committed]), and only to a window
     * that has shown a frame of its own already, since a new window's first frame is the system's to show. A window that
     * comes for a hand-over is up without him first. Nor is it ever moved with him in it: Android may show a window's new
     * place and its new picture in different frames.
     * - [Phase.STILL]: it has him alone ([Hold.OWN]).
     * - [Phase.HANDING]: once the windows he is in are up and have shown a frame ([Facts.othersShown]), they take him, in one
     *   frame with it letting go ([Swap.TO_OTHERS]); once that is on the screen it is moved, once, to his box and the lead
     *   ahead of him (or, covered, put up anew on top: [stack]).
     * - [Phase.MOVING]: the others have him ([Hold.OTHERS]), and it draws nothing; once it has shown a frame where it is now
     *   ([Facts.ownShown]), and each of them has shown one of its own ([Facts.othersShown]), it takes him back in one frame
     *   with them ([Swap.TO_OWN]).
     * - [Phase.BACK]: that frame on its way; once it is on the screen, still, and a window that came only for the step goes.
     * - [Phase.LEAVING]: he wants it no longer (busy, up a side, off with Santa): the others take him as for a step, and it
     *   goes.
     * Put up anew it is up empty, the others having him, as after a move ([Phase.MOVING]).
     *
     * Every window in a swap must have shown a frame of its own: one that hasn't yet (its first frames come in any order,
     * and a window may come up for him in the very frame a swap is asked for) leaves the swap for a later frame
     * ([notYet]). A swap that can't be had in one frame (a window Android won't add to it, a frame or a commit that doesn't
     * come within [WAIT_MS]) is 2.5.2's overlap ([Hold.BOTH], counted in [fallbacks]): both draw him until the one taking
     * him has drawn him, so he is never lost and nothing waits for ever. A click on it is taken all along: the poke is the
     * visit's, wherever the window is. The layer moves the window where this says, and only when it says something else
     * ([moves]).
     */
    class Steps {
        enum class Phase { STILL, HANDING, MOVING, BACK, LEAVING }

        /** Who draws him: his own window, the windows he is in, or both (the overlap, where no swap in one frame was had). */
        enum class Hold { OWN, OTHERS, BOTH }

        /** A swap for the layer to make now, in one frame of every window: him to the others, or back to his own. */
        enum class Swap { NONE, TO_OTHERS, TO_OWN }

        /**
         * What the layer knows of its windows as a frame begins (2.5.3): kept and filled in again, never made anew.
         * [drew]: the frames his own window has drawn so far; [handed]: the windows he is in have drawn since they were
         * handed him ([handed]); [othersShown]: they are up and have shown a frame of their own ([ready]); [ownShown]: his
         * own has shown a frame where it stands now, put up or moved; [covered]: a window put up after his own lies over
         * it; [now]: uptime, in ms, which the waits are timed by.
         */
        class Facts {
            var drew = 0
            var handed = false
            var othersShown = false
            var ownShown = false
            var covered = false
            var now = 0L
        }

        var phase = Phase.MOVING
            private set
        /** Who draws him while it is up ([placed]). */
        var hold = Hold.OTHERS
            private set
        /** It has a place: the window is up, or about to be put up. */
        var placed = false
            private set
        var left = 0
            private set
        var top = 0
            private set
        var right = 0
            private set
        var bottom = 0
            private set
        /** The side its lead is on: 1 right, -1 left, 0 none (put while he stood or jumped). */
        var lead = 0
            private set
        /** The times it was moved (not counting its putting up), for the tests. */
        var moves = 0
            private set
        /** Each time it is to be put up anew on top of the others (covered: [Facts.covered]), one more. */
        var stack = 0
            private set
        /** The swap the layer is to make in this frame; it says how that went ([swapped]). */
        var swap = Swap.NONE
            private set
        /** A swap made in one frame is on its way to the screen ([committed]). */
        var syncing = false
            private set
        /** The swaps that reached the screen in one frame, and those that fell back to the overlap: for the debug line. */
        var synced = 0
            private set
        var fallbacks = 0
            private set
        private var syncId = 0
        private var committedId = 0
        /** It is to go up anew on top once the others have him. */
        private var restack = false
        /** When the wait under way began, in ms. */
        private var since = 0L
        private var now = 0L
        private var drew = 0
        /** Its frames when the overlap's turn began: the one taking him has drawn him once it has drawn more. */
        private var mark = 0
        private var needLeft = 0
        private var needTop = 0
        private var needRight = 0
        private var needBottom = 0
        private var wantLeft = 0
        private var wantTop = 0
        private var wantRight = 0
        private var wantBottom = 0

        /** It draws him (and what the board draws in front of him). */
        val draws: Boolean get() = placed && hold != Hold.OTHERS

        /** It has him alone: the windows he is in leave him out. */
        val shown: Boolean get() = placed && hold == Hold.OWN

        /** A hand-over is under way: the windows he is in are up for him ([Scene.handOver]). */
        val handing: Boolean get() = placed && phase != Phase.STILL

        /** What must be inside it this frame: his box and its margin. */
        fun need(left: Int, top: Int, right: Int, bottom: Int) {
            needLeft = left
            needTop = top
            needRight = right
            needBottom = bottom
        }

        /** Where it steps to this frame: his box, its margin and the lead ahead of him. */
        fun want(left: Int, top: Int, right: Int, bottom: Int) {
            wantLeft = left
            wantTop = top
            wantRight = right
            wantBottom = bottom
        }

        /**
         * A frame, after [need] and [want]: he wants a window of his own ([wanted]: he walks or stands on the ground, or a
         * click's turn or jump is under way), walks the way [way] says (1 right, -1 left, 0 he doesn't), and the windows are
         * as [f] says.
         */
        fun follow(wanted: Boolean, way: Int, f: Facts) {
            drew = f.drew
            now = f.now
            // A swap asked for and not answered: none was made.
            if (swap != Swap.NONE) swapped(false)
            if (!placed) {
                if (!wanted) return
                // Up empty, where he is; the others have him until it has shown a frame of its own.
                put(way)
                placed = true
                hold = Hold.OTHERS
                restack = false
                to(Phase.MOVING)
                return
            }
            when (phase) {
                Phase.STILL -> when {
                    !wanted -> to(Phase.LEAVING)
                    f.covered -> {
                        restack = true
                        to(Phase.HANDING)
                    }
                    !holds(way) -> to(Phase.HANDING)
                }
                Phase.HANDING, Phase.LEAVING -> {
                    if (phase == Phase.HANDING && !wanted) phase = Phase.LEAVING
                    // Back on his feet before anything changed hands: it stays as it is, and steps from there if it must.
                    if (phase == Phase.LEAVING && wanted && hold == Hold.OWN && !syncing) {
                        phase = Phase.STILL
                        restack = false
                    } else toOthers(wanted, way, f)
                }
                Phase.MOVING -> when {
                    // The others have him: it just goes.
                    !wanted -> drop()
                    // It and every window that is to let him go have shown a frame of their own: a swap in one frame.
                    f.ownShown && f.othersShown -> backOrOn(way, together = true)
                    // Nothing heard of their frames: once it has drawn one, back by the overlap.
                    late() && drew > mark -> backOrOn(way, together = false)
                }
                Phase.BACK -> toOwn(wanted, way, f)
            }
        }

        /** The windows he is in take him: in one frame, or by the overlap; then it is moved, put up anew, or goes. */
        private fun toOthers(wanted: Boolean, way: Int, f: Facts) {
            when {
                syncing -> when {
                    committedId == syncId -> {
                        syncing = false
                        synced++
                        handedOver(wanted, way)
                    }
                    // The frame may not be on the screen: both draw him, as in 2.5.2, until the others have.
                    late() -> overlap()
                }
                // Asked for once they and it have shown a frame of their own, and again each frame the layer couldn't make it
                // yet ([notYet]); half a second into the hand-over, the overlap whatever they say.
                hold == Hold.OWN -> when {
                    late() -> overlap()
                    f.othersShown && f.ownShown -> swap = Swap.TO_OTHERS
                }
                hold == Hold.BOTH -> if (f.handed) {
                    hold = Hold.OTHERS
                    mark = drew
                }
                // Let go by the overlap: it has drawn nothing once since.
                drew > mark -> handedOver(wanted, way)
            }
        }

        /** It takes him back: once that frame is on the screen, or by the overlap, still. */
        private fun toOwn(wanted: Boolean, way: Int, f: Facts) {
            when {
                syncing -> when {
                    committedId == syncId -> {
                        syncing = false
                        synced++
                        phase = Phase.STILL
                    }
                    late() -> overlap()
                }
                // Gone busy before it took him: the others have him, and it goes.
                !wanted -> drop()
                hold == Hold.BOTH -> if (drew > mark) {
                    hold = Hold.OWN
                    phase = Phase.STILL
                }
                // The swap not made yet ([notYet]: a window he is in had shown no frame of its own): asked again once they
                // all have, stepping on first if he has left it meanwhile; half a second on, the overlap.
                else -> when {
                    !holds(way) -> {
                        if (put(way)) moves++
                        to(Phase.MOVING)
                    }
                    late() -> overlap()
                    f.ownShown && f.othersShown -> swap = Swap.TO_OWN
                }
            }
        }

        /** The others have him: moved (or put up anew) once, then back to him; or, not wanted any more, gone. */
        private fun handedOver(wanted: Boolean, way: Int) {
            if (phase == Phase.LEAVING && !wanted) {
                drop()
                return
            }
            if (restack) {
                restack = false
                stack++
                put(way)
            } else if (put(way)) moves++
            to(Phase.MOVING)
        }

        /** Shown where it stands: it takes him back where he still fits, else it steps on first, still empty. */
        private fun backOrOn(way: Int, together: Boolean) {
            if (!holds(way)) {
                if (put(way)) moves++
                to(Phase.MOVING)
                return
            }
            to(Phase.BACK)
            if (together) swap = Swap.TO_OWN else overlap()
        }

        /** The swap in one frame can't be had: both draw him until the one taking him has. */
        private fun overlap() {
            syncing = false
            hold = Hold.BOTH
            mark = drew
            fallbacks++
            since = now
        }

        /**
         * The layer made the swap [swap] asked for, in one frame of every window that is up ([ok]), or couldn't: then it is
         * the overlap. The swap's number, for [committed]; 0: none.
         */
        fun swapped(ok: Boolean): Int {
            val toward = swap
            swap = Swap.NONE
            if (toward == Swap.NONE) return 0
            if (!ok) {
                overlap()
                return 0
            }
            hold = if (toward == Swap.TO_OTHERS) Hold.OTHERS else Hold.OWN
            syncing = true
            since = now
            return ++syncId
        }

        /**
         * The layer couldn't make the swap [swap] asked for in this frame: a window he is in, or his own, has shown no frame
         * of its own yet (one put up or that he stepped into in this very frame, or one whose first frame came later than
         * another's). Nothing changes hands; it is asked for again in a later frame, and only [WAIT_MS] into the hand-over
         * is it the overlap.
         */
        fun notYet() {
            swap = Swap.NONE
        }

        /** The frame of swap [id] is on the screen (Android committed it). */
        fun committed(id: Int) {
            if (id != 0 && id == syncId) committedId = id
        }

        /** The window went: the next frame that wants it puts it up anew. */
        fun gone() {
            placed = false
            hold = Hold.OTHERS
            phase = Phase.MOVING
            swap = Swap.NONE
            syncing = false
            restack = false
        }

        /** Nobody to hand over, or the others have him: it goes. */
        fun drop() = gone()

        private fun to(p: Phase) {
            phase = p
            since = now
            mark = drew
        }

        /** Waited [WAIT_MS] in this phase. */
        private fun late() = now - since >= WAIT_MS

        /** It may stand: all of [need] inside it, and the lead ahead of him or he doesn't walk. */
        private fun holds(way: Int): Boolean =
            needLeft >= left && needTop >= top && needRight <= right && needBottom <= bottom && (way == 0 || way == lead)

        /** To his box and the lead ahead now; whether that is somewhere else. */
        private fun put(way: Int): Boolean {
            val moved = left != wantLeft || top != wantTop || right != wantRight || bottom != wantBottom
            left = wantLeft
            top = wantTop
            right = wantRight
            bottom = wantBottom
            lead = way
            return moved
        }

        companion object {
            /** How long a hand-over waits for a frame or a commit before it is done by the overlap, in ms. */
            const val WAIT_MS = 500L
        }
    }

    /**
     * Thomas's own window, at [own] on the screen, is covered: a window of [above] (added after it) that is in [up] lies
     * over it, on [g]. One elsewhere on the screen (the lights under the bar, a side he is far from) leaves it be, since
     * putting it up again on top is a step and, as it takes touches, a new window list for every accessibility service.
     */
    fun covered(own: Box, above: Set<Win>, up: Set<Win>, g: HolidayGeometry.Windows): Boolean {
        val lightsUp = Win.LIGHTS in up
        val all = Win.entries
        for (i in all.indices) {
            val w = all[i]
            if (w == Win.THOMAS || w !in above || w !in up) continue
            if (boxOf(w, g, lightsUp).intersects(own)) return true
        }
        return false
    }

    /**
     * Every window of [up] but his own that Thomas is in has drawn since he was handed to it ([drawn]: the windows that
     * have, [HandBack]): they show him. The overlap's hand-over waits for that ([Steps.Hold.BOTH]).
     */
    fun handed(s: Scene, g: HolidayGeometry.Windows, up: Set<Win>, drawn: Set<Win>): Boolean {
        if (!s.elf) return true
        val all = Win.entries
        for (i in all.indices) {
            val w = all[i]
            if (w == Win.THOMAS || w !in up || w in drawn) continue
            if (s.thomasIn(boxOf(w, g, s.lights))) return false
        }
        return true
    }

    /**
     * Every window of [up] but his own that Thomas is in has shown a frame of its own ([shown]): it may take him in one
     * frame with his own ([Steps.Facts.othersShown]). [up] is the last frame's, which had them up for him.
     */
    fun ready(s: Scene, g: HolidayGeometry.Windows, up: Set<Win>, shown: Set<Win>): Boolean = handed(s, g, up, shown)

    /**
     * Which windows have drawn since Thomas was last handed to them from his own: the overlap's hand-over waits for those,
     * since one that drew before has not drawn him yet, and would leave him out for a frame. Each window counts the frames
     * it drew; [back] notes every count as he is handed to them, [added] starts a window put up anew at none.
     */
    class HandBack {
        private val at = IntArray(Win.entries.size)

        /** He is handed back to the windows he is in now; [frames]: each window's frames so far, by its ordinal. */
        fun back(frames: IntArray) {
            frames.copyInto(at, endIndex = at.size)
        }

        /** [w] was put up anew: its frames count from none. */
        fun added(w: Win) {
            at[w.ordinal] = 0
        }

        /** [w], having drawn [frames] frames, has drawn one since he was handed back. */
        fun drawnSince(w: Win, frames: Int): Boolean = frames > at[w.ordinal]
    }

    /**
     * Where [w] is on [g] (the sides under the lights while [lightsUp]). Thomas's own window moves with him: its place is
     * the [Scene]'s ([Scene.own]), and here it stands for the screen below the status bar it is held inside.
     */
    fun boxOf(w: Win, g: HolidayGeometry.Windows, lightsUp: Boolean): Box = when (w) {
        Win.LEFT -> g.left(lightsUp)
        Win.RIGHT -> g.right(lightsUp)
        Win.GROUND -> g.ground
        Win.LIGHTS -> g.lights
        Win.CONFETTI, Win.THOMAS -> g.confetti
    }

    /**
     * Fills in [s]'s snow from the field [f] (null: none): whether it snows, puffs fly or a drift stands, and in which of
     * the snow windows on [g] a flake or a puff is now, as far as its painter reaches; the sides start under the lights
     * while [Scene.lights]. The field's frame starts at the screen's left edge [screenLeft] and the status bar's lower edge.
     */
    fun snow(s: Scene, f: SnowField?, g: HolidayGeometry.Windows?, screenLeft: Int) {
        s.snowing = f != null && (f.falling || f.flakes.isNotEmpty())
        s.puffs = f != null && f.puffs.isNotEmpty()
        s.drift = f?.hasDrift == true
        s.snowLeft = false
        s.snowRight = false
        s.snowGround = false
        if (f == null || g == null) return
        val left = g.left(s.lights)
        val right = g.right(s.lights)
        val ground = g.ground
        val flakes = f.flakes
        for (i in flakes.indices) {
            val fl = flakes[i]
            if (fl.alpha <= 0f) continue
            mark(s, screenLeft + fl.x, g.top + fl.y, f.reach(fl), left, right, ground)
            if (s.snowLeft && s.snowRight && s.snowGround) return
        }
        val puffs = f.puffs
        for (i in puffs.indices) {
            val p = puffs[i]
            mark(s, screenLeft + p.x, g.top + p.y, f.reach(p), left, right, ground)
        }
    }

    /** Something drawn around ([x], [y]) on the screen as far as [r] is in the windows it overlaps. */
    private fun mark(s: Scene, x: Float, y: Float, r: Float, left: Box, right: Box, ground: Box) {
        if (!s.snowLeft && touches(left, x, y, r)) s.snowLeft = true
        if (!s.snowRight && touches(right, x, y, r)) s.snowRight = true
        if (!s.snowGround && touches(ground, x, y, r)) s.snowGround = true
    }

    private fun touches(b: Box, x: Float, y: Float, r: Float) = x + r > b.left && x - r < b.right && y + r > b.top && y - r < b.bottom

    /** The most actors a frame has: a reindeer, the sleigh, its team and two reins, a snowman, its ball and a loose one. */
    const val MOST_ACTORS = 12

    /**
     * Fills in [s]'s actors from the visit [v] (null: none) and the snowman [kept] that outlived an earlier one (null:
     * none), where the painter draws them on [g]: the reindeer, Santa's sleigh with its two reindeer and its reins, the
     * snowman with the ball in the making and one left lying beside it; and whether the visit moves. Thomas is
     * [Scene.thomas]'s (not while he rides: the sleigh draws him). The snow the acts throw (a hoof's puffs, the shovel's
     * clumps and what they break into) counts as snow in the windows it is in, as [snow]'s puffs do: call this after
     * [snow]. The visit's frame starts at the screen's left edge [screenLeft] and the status bar's lower edge, as the
     * snow's does.
     */
    fun acts(s: Scene, v: Visit?, kept: Snowman?, g: HolidayGeometry.Windows?, screenLeft: Int) {
        s.noActors()
        s.moving = v?.moving == true
        if (g == null) return
        val top = g.top
        if (v != null) {
            val d = v.density
            v.deer?.let { r ->
                HolidayGeometry.actor(r.x, r.y, r.facing, 0f, d, HolidayGeometry.DEER, screenLeft, top) { l, t, rr, b ->
                    s.actor(l, t, rr, b)
                }
            }
            v.sleigh?.let { sl -> team(s, sl, d, screenLeft, top) }
            val left = g.left(s.lights)
            val right = g.right(s.lights)
            val ground = g.ground
            val puffs = v.puffs
            for (i in puffs.indices) {
                val p = puffs[i]
                s.puffs = true
                mark(s, screenLeft + p.x, top + p.y, p.r + 1f, left, right, ground)
            }
            val clumps = v.clumps
            for (i in clumps.indices) {
                val c = clumps[i]
                mark(s, screenLeft + c.x, top + c.y, c.r + 1f, left, right, ground)
            }
        }
        (v?.snowman ?: kept)?.let { sm -> snowman(s, sm, screenLeft, top) }
    }

    /** The sleigh, its near reindeer and its lead, each turned to the path, and the two reins between them. */
    private fun team(s: Scene, sl: Sleigh, density: Float, screenLeft: Int, top: Int) {
        val h = sl.heading
        val body = sl.body
        val near = sl.near
        val lead = sl.lead
        HolidayGeometry.actor(body.x, body.y, h, body.tilt, density, HolidayGeometry.SLEIGH, screenLeft, top) { l, t, r, b ->
            s.actor(l, t, r, b)
        }
        HolidayGeometry.actor(near.x, near.y, h, near.tilt, density, HolidayGeometry.DEER, screenLeft, top) { l, t, r, b ->
            s.actor(l, t, r, b)
        }
        HolidayGeometry.actor(lead.x, lead.y, h, lead.tilt, density, HolidayGeometry.DEER, screenLeft, top) { l, t, r, b ->
            s.actor(l, t, r, b)
        }
        for (i in 0 until HolidayGeometry.REINS) {
            HolidayGeometry.rein(sl, i, screenLeft, top) { l, t, r, b -> s.actor(l, t, r, b) }
        }
    }

    /** The snowman as it stands, the ball in the making (rolled, lifted, or in his hands), and one left lying beside it. */
    private fun snowman(s: Scene, sm: Snowman, screenLeft: Int, top: Int) {
        if (sm.gone) return
        val k = sm.density / 1.5f
        if (sm.base.r > 0f) {
            HolidayGeometry.actor(sm.x, sm.footY, 1, 0f, sm.density, HolidayGeometry.SNOWMAN, screenLeft, top) { l, t, r, b ->
                s.actor(l, t, r, b)
            }
        }
        if (sm.ballOut) ball(s, sm.ballX, sm.ballY, sm.ballR * k, screenLeft, top)
        if (sm.looseR > 0f) ball(s, sm.looseX, sm.looseY, sm.looseR * k, screenLeft, top)
    }

    /** A snowball of radius [r] px around [x], [y], with its rim. */
    private fun ball(s: Scene, x: Float, y: Float, r: Float, screenLeft: Int, top: Int) {
        if (r <= 0f) return
        val reach = r + 1.5f
        s.actor(
            floor(screenLeft + x - reach).toInt(), floor(top + y - reach).toInt(),
            ceil(screenLeft + x + reach).toInt(), ceil(top + y + reach).toInt(),
        )
    }

    /** The windows up for [s] on [g], in a set of the test's own. */
    fun up(s: Scene, g: HolidayGeometry.Windows): Set<Win> = up(s, g, EnumSet.noneOf(Win::class.java))

    /**
     * The windows up for [s] on [g], put in [into] (emptied first; the layer keeps one): each only while something is drawn
     * in it. Flakes fall in the sides and the band, puffs fly there; the drift is the band's; Thomas and each actor of his
     * acts are in every window they overlap (the sleigh down a side, the snowman in the band); the lights have theirs, and
     * the sides start under it. While confetti flies its window, the whole screen below the status bar, is the only one of
     * those and draws everything: under it, two untouchable windows over one point would keep touches from the app below.
     *
     * Thomas has his own window while a click on him can do something ([Scene.own], 2.5.1), which takes a click and so
     * passes no touch on: it may lie over the others, the confetti's too. While it has him alone ([Scene.ownShown]) the
     * windows he overlaps are not up for him; while he changes hands ([Scene.handOver]) they are, drawing him or not yet.
     */
    fun up(s: Scene, g: HolidayGeometry.Windows, into: EnumSet<Win>): EnumSet<Win> {
        into.clear()
        if (!s.access || !s.shows) return into
        if (s.own) into.add(Win.THOMAS)
        if (s.confetti) {
            into.add(Win.CONFETTI)
            return into
        }
        if (s.lights) into.add(Win.LIGHTS)
        val left = g.left(s.lights)
        val right = g.right(s.lights)
        val elf = s.elfInOthers || (s.elf && s.handOver)
        if (s.snowLeft || (elf && s.thomasIn(left)) || s.actorIn(left)) into.add(Win.LEFT)
        if (s.snowRight || (elf && s.thomasIn(right)) || s.actorIn(right)) into.add(Win.RIGHT)
        if (s.snowGround || s.drift || (elf && s.thomasIn(g.ground)) || s.actorIn(g.ground)) into.add(Win.GROUND)
        return into
    }

    /**
     * Frames a second for [s]: 30 for falling snow, puffs, confetti, a Thomas who is up and about, anything of his acts
     * that moves and the lights fading; 8 for his nap or the lights twinkling; 2 for a drift or a standing snowman alone
     * (they melt); none while nothing moves or nothing shows. Frames don't wait for a window: the first flakes are stepped
     * until they reach one, a reindeer trotting in from past the edge until it is on the screen, and the sleigh flying off
     * above the top until it is gone.
     */
    fun fps(s: Scene): Int = when {
        !s.access || !s.shows -> 0
        s.confetti || s.snowing || s.puffs || s.moving || (s.elf && !s.elfNapping) || s.lightsFading -> 30
        s.elf || s.lights -> 8
        s.drift || s.actors > 0 -> 2
        else -> 0
    }

    /**
     * How often the layer's tick runs at [t], in ms: once a second while effects are wanted and the layer shows (Thomas's
     * visit and the snow's time end on the second the menu says), and within two minutes of New Year's midnight while the
     * confetti is on, shown or not, so the tick that sees the year turn is late by a second at most; else once a minute.
     */
    fun tickMs(wants: Wants, shows: Boolean, t: LocalDateTime): Long =
        if ((wants.any && shows) || (wants.confetti && HolidayRules.nearNewYear(t, before = 2, after = 2))) 1_000L else 60_000L

    /**
     * When the frame after the one at [frame] is due at [rate] a second, in ns, the last one having been due at [due] (0:
     * none). Frames keep to their own grid, so a frame drawn a refresh early or late doesn't change the rate; one that
     * fell more than half a period off it (the first, or one after a pause) starts the grid again from itself.
     */
    fun nextDue(due: Long, frame: Long, rate: Int): Long {
        val period = 1_000_000_000L / rate
        return if (due == 0L || abs(frame - due) > period / 2) frame + period else due + period
    }

    /**
     * The delay to ask Choreographer for at [now] (ns) so that the frame comes on the display's refresh nearest to [due],
     * on a display refreshing [hz] times a second, in whole ms: Choreographer runs a callback on the first refresh after
     * its delay, so it is asked half a refresh early.
     */
    fun askIn(due: Long, now: Long, hz: Float): Long = max(0L, ((due - now - 500_000_000f / hz) / 1_000_000f).toLong())

    /**
     * Snow in the bar falls in the strip of [area] while it is switched on, the Holiday item is in that area, the date
     * is in the season, and neither presenting nor "No animations" stops every effect.
     */
    fun barSnow(c: HolidayChoices.State, cfg: BarConfig, area: Position, inSeason: Boolean): Boolean =
        c.barSnow && inSeason && !cfg.presenting && !cfg.noAnimations && cfg.items.any { it.type == HolidayItem.type && it.area == area }
}

/**
 * A press on Thomas's own window (2.5.1): a click is the pointer going down and up again within the touch slop ([slop],
 * in px on the screen, since the window moves with him) and before the long-press time ([longPressMs]); a mouse's click
 * and a finger's tap alike. A drag, a hold, a press of the mouse's other buttons, a second finger and a press the system
 * takes away come to nothing. Pure, so `PokeGestureTest` holds it; the window's View hands it its events.
 */
internal class PokeGesture(private val slop: Float, private val longPressMs: Long) {
    /** A press is under way that may still be a click. */
    var armed = false
        private set
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L

    /** The pointer went down at [x], [y] (on the screen) at [at] ms; [primary]: a touch, or a mouse's primary button. */
    fun down(x: Float, y: Float, at: Long, primary: Boolean) {
        armed = primary
        downX = x
        downY = y
        downAt = at
    }

    /** It moved: past the slop, or held past the long-press time, it is no click. */
    fun move(x: Float, y: Float, at: Long) {
        if (armed && (beyond(x, y) || at - downAt >= longPressMs)) armed = false
    }

    /** It went up at [x], [y] at [at] ms: true if that was a click. */
    fun up(x: Float, y: Float, at: Long): Boolean {
        val click = armed && !beyond(x, y) && at - downAt < longPressMs
        armed = false
        return click
    }

    /** A second pointer went down, or the system took the press away: nothing comes of it. */
    fun cancel() {
        armed = false
    }

    private fun beyond(x: Float, y: Float) = abs(x - downX) > slop || abs(y - downY) > slop
}
