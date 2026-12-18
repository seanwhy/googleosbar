package com.meridian11.books.bentobar.compose

import android.app.Application
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
import android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
import android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.bar.FrameSync
import com.meridian11.books.bentobar.bar.HolidayLayer
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.HolidayItem
import com.meridian11.books.bentobar.items.HolidayRules
import com.meridian11.books.bentobar.items.HolidayRun
import com.meridian11.books.bentobar.util.Now
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * The holiday layer on Android's window manager (`HolidayLayer`): which windows it adds and takes away as it is told what
 * the bar found, as the choices, the access and the layout change, and when it stops. Every window it puts up is an app
 * overlay that takes no focus, at 0.8, exactly sized and named, and takes no touch but Thomas's own (2.5.1), which takes a
 * click on him; none is up with nothing in it, none without "Display over other apps", none once the Holiday item is gone
 * or the layer has stopped. The date is a December one. A test's windows commit nothing to a screen, so the layer is
 * given [DrawnSync] for Android's `SurfaceSyncGroup` (2.5.3), but in one test that shows what Android's does here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w1280dp-h800dp-xhdpi")
class HolidayLayerTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var before: BarConfig
    private lateinit var scope: CoroutineScope
    private lateinit var layer: HolidayLayer
    private val main = Handler(Looper.getMainLooper())
    private val sync = DrawnSync(main)
    private val shown = HolidayRules.LayerFacts(stripOnView = true, appUnderBar = false, keyboardUp = false, panelOver = false,
        presenting = false, motionOff = false, inSeason = true)

    private fun wall(t: String) = LocalDateTime.parse(t).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before fun start() {
        Env.init(app)
        before = Store.config.value
        Now.ahead = wall("2026-12-12T12:00") - System.currentTimeMillis()
        HolidayRun.stage(null)
        HolidayChoices.update { HolidayChoices.State() }
        Store.update { BarConfig(items = listOf(ItemConfig("h", HolidayItem.type))) }
        ShadowSettings.setCanDrawOverlays(true)
        HolidayItem.askAccess()
        scope = MainScope()
        layer = HolidayLayer(app, main, scope, sync)
        layer.start()
        idle()
    }

    @After fun end() {
        layer.stop()
        scope.cancel()
        HolidayItem.debug(listOf("off"))
        HolidayRun.stage(null)
        HolidayChoices.update { HolidayChoices.State() }
        Store.update { before }
        Now.ahead = 0
    }

    private val wm get() = app.getSystemService(WindowManager::class.java)
    private fun windows(): List<View> = Shadow.extract<ShadowWindowManagerImpl>(wm).views
    private fun params(v: View) = v.layoutParams as WindowManager.LayoutParams
    private fun titles() = windows().map { params(it).title.toString() }.toSet()
    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** What `BarController.check` tells it when it found the strip on view and nothing in the way. */
    private fun look() {
        layer.update(shown, appAgainstBar = false, itemAt = null, measure = true)
        idle()
    }

    /** As Android must have every one of the layer's windows: Thomas's own alone takes a touch. */
    private fun assertOverlay(v: View) {
        val p = params(v)
        assertEquals(TYPE_APPLICATION_OVERLAY, p.type)
        if (p.title == THOMAS) assertTrue("${p.title}: takes a click", p.flags and FLAG_NOT_TOUCHABLE == 0)
        else assertTrue("${p.title}: takes no touch", p.flags and FLAG_NOT_TOUCHABLE != 0)
        assertEquals("${p.title}: nothing for a screen reader", View.IMPORTANT_FOR_ACCESSIBILITY_NO, v.importantForAccessibility)
        assertTrue("${p.title}: takes no focus", p.flags and FLAG_NOT_FOCUSABLE != 0)
        assertEquals(0.8f, p.alpha, 0f)
        assertTrue("${p.title}: an exact width, ${p.width}", p.width > 0)
        assertTrue("${p.title}: an exact height, ${p.height}", p.height > 0)
        assertTrue(p.title.startsWith("BentoBar "))
    }

    @Test fun theLightsHaveAWindowOfTheirOwnUnderTheBar() {
        HolidayChoices.update { it.copy(lights = true) }
        look()
        assertEquals(setOf("BentoBar lights"), titles())
        windows().forEach(::assertOverlay)
        val p = params(windows().single())
        assertEquals("the screen's width", wm.currentWindowMetrics.bounds.width(), p.width)
        assertEquals("28 dp", (28 * app.resources.displayMetrics.density).roundToInt(), p.height)
    }

    @Test fun thomasWalksInHisOwnWindowAndTheConfettiIsAlone() {
        HolidayChoices.update { it.copy(elf = true, lights = true) }
        look()
        // Walking in past the left side's foot, where no click does anything yet, he is the band's, as in 2.5.0.
        assertEquals(setOf("BentoBar snow ground", "BentoBar lights"), titles())
        windows().forEach(::assertOverlay)
        // On the ground beyond it, his own; the band goes once his own has drawn him (and comes back only for a step).
        idle(2_000)
        idleWhile(1_000) { step() != "still" }
        assertEquals(setOf(THOMAS, "BentoBar lights"), titles())
        windows().forEach(::assertOverlay)
        // Midnight (staged): the confetti's window is the only untouchable one while it flies, and his own lies over it.
        HolidayRun.stage("midnight")
        idle()
        assertEquals(setOf("BentoBar confetti", THOMAS), titles())
        windows().forEach(::assertOverlay)
        // Put up again over it once it stands still.
        idleWhile(1_000) { step() != "still" }
        idle(100)
        assertEquals("his own on top", THOMAS, params(windows().last()).title.toString())
        assertEquals(1, windows().count { params(it).title == THOMAS })
    }

    @Test fun nothingToDrawNoWindow() {
        // As a new item starts: the confetti waits for midnight, nothing else is on.
        look()
        idle(2_000)
        assertEquals(emptySet<String>(), titles())
        // Snow switched on: no window until a flake is in it, and the band waits for the first to fall that far.
        HolidayChoices.update { it.copy(sides = true) }
        idle()
        assertEquals(emptySet<String>(), titles())
        idle(1_000)
        assertEquals(setOf("BentoBar snow left", "BentoBar snow right"), titles())
        windows().forEach(::assertOverlay)
    }

    @Test fun noWindowWithoutTheAccess() {
        ShadowSettings.setCanDrawOverlays(false)
        HolidayItem.askAccess()
        HolidayChoices.update { it.copy(lights = true, elf = true) }
        look()
        idle(1_000)
        assertEquals(emptySet<String>(), titles())
        // Given in Android's settings: Setup's state follows it (the item asks every 5 s), and the windows come.
        ShadowSettings.setCanDrawOverlays(true)
        HolidayItem.askAccess()
        idle()
        assertTrue("${titles()}", titles() == setOf(THOMAS, "BentoBar lights") || titles() == setOf("BentoBar snow ground", "BentoBar lights"))
        // Taken back: they go.
        ShadowSettings.setCanDrawOverlays(false)
        HolidayItem.askAccess()
        idle()
        assertEquals(emptySet<String>(), titles())
    }

    @Test fun noWindowAfterStop() {
        HolidayChoices.update { it.copy(lights = true, elf = true, sides = true) }
        look()
        idle(1_000)
        assertTrue(windows().size >= 2)
        layer.stop()
        assertEquals(emptyList<View>(), windows())
        // No frame or tick that was on its way brings one back.
        idle(5_000)
        assertEquals(emptyList<View>(), windows())
    }

    @Test fun noWindowOnceTheItemIsRemoved() {
        HolidayChoices.update { it.copy(lights = true, elf = true) }
        look()
        assertEquals(2, windows().size)
        Store.update { it.copy(items = emptyList()) }
        idle()
        assertEquals(emptyList<View>(), windows())
        // The bar's next look brings none back: the confetti, on by default, has nothing to burst from either.
        look()
        idle(2_000)
        assertEquals(emptyList<View>(), windows())
    }

    @Test fun hiddenNoneAndBackAsTheyWere() {
        HolidayChoices.update { it.copy(lights = true) }
        look()
        layer.hide()
        idle()
        assertEquals(emptyList<View>(), windows())
        look()
        assertEquals(setOf("BentoBar lights"), titles())
        // An app full screen, the keyboard, a panel: hidden likewise.
        layer.update(shown.copy(appUnderBar = true), appAgainstBar = false, itemAt = null, measure = true)
        idle()
        assertEquals(emptyList<View>(), windows())
    }

    // ---- 2.5: Santa ends the visit, the snowman outlives it (docs/design/2.5/acts.md, "When a visit ends")

    private fun goingHome() = HolidayRun.goingHome.value

    /** Steps the layer 100 ms at a time while [whileTrue] holds, at most [most] ms; the windows seen meanwhile. */
    private fun idleWhile(most: Long = 30_000, whileTrue: () -> Boolean): Set<String> {
        val seen = HashSet<String>()
        var ms = 0L
        while (whileTrue()) {
            assertTrue("not within $most ms", ms < most)
            idle(100)
            ms += 100
            seen += titles()
        }
        return seen
    }

    @Test fun santaComesOnUntick() {
        HolidayChoices.update { it.copy(elf = true) }
        look()
        idle(3_000)
        idleWhile(1_000) { step() != "still" }
        assertEquals("he walks in from the left", setOf(THOMAS), titles())
        assertFalse(goingHome())
        HolidayChoices.update { it.copy(elf = false) }
        idle()
        assertTrue("Santa is on his way", goingHome())
        assertFalse("unticked at once, as in 2.4", HolidayChoices.state.value.elf)
        assertTrue(layer.dump(), layer.dump().contains("home=true"))
        // Down the side farther from Thomas (he is near the left), along the band to him, and off up the left side.
        val seen = idleWhile { goingHome() }
        assertTrue("$seen", "BentoBar snow right" in seen)
        assertTrue("$seen", "BentoBar snow left" in seen)
        windows().forEach(::assertOverlay)
        idle()
        assertEquals("gone with the sleigh: nothing is left to draw", emptySet<String>(), titles())
        assertTrue(layer.dump(), layer.dump().contains("visit=none"))
        assertFalse(HolidayChoices.state.value.elf)
    }

    @Test fun timeUpTicksOffAfterSleighGone() {
        // A ten-minute visit.
        HolidayChoices.update { it.copy(elf = true) }
        look()
        idle(3_000)
        Now.ahead += 10 * 60_000L
        idle(1_100)
        assertTrue("his time is up: Santa comes", goingHome())
        // He stays ticked until the sleigh has gone, and is ticked off then.
        idleWhile {
            val going = goingHome()
            if (going) assertTrue("ticked while the sleigh comes", HolidayChoices.state.value.elf)
            going
        }
        idle()
        assertFalse(HolidayChoices.state.value.elf)
        assertEquals(emptySet<String>(), titles())
    }

    @Test fun hiddenVisitEndsAtOnce() {
        HolidayChoices.update { it.copy(elf = true) }
        look()
        idle(2_000)
        layer.hide()
        idle()
        // Unticked while nobody would see Santa come: Thomas is let go at once, as in 2.4.
        HolidayChoices.update { it.copy(elf = false) }
        idle()
        assertFalse(goingHome())
        look()
        idle(1_000)
        assertEquals("he is gone", emptySet<String>(), titles())
        assertTrue(layer.dump(), layer.dump().contains("visit=none"))

        // His time running out while hidden: let go at once, and ticked off.
        HolidayChoices.update { it.copy(elf = true) }
        look()
        idle(2_000)
        assertEquals(setOf(THOMAS), titles())
        layer.hide()
        idle()
        Now.ahead += 11 * 60_000L
        // Hidden, the tick comes once a minute.
        idle(61_000)
        assertFalse(HolidayChoices.state.value.elf)
        assertFalse(goingHome())
        look()
        idle(1_000)
        assertEquals(emptySet<String>(), titles())
    }

    @Test fun retickDuringPickupWaits() {
        HolidayChoices.update { it.copy(elf = true) }
        look()
        idle(3_000)
        HolidayChoices.update { it.copy(elf = false) }
        idle(500)
        assertTrue(goingHome())
        // Ticked again while Santa is on his way: the pickup finishes first.
        HolidayChoices.update { it.copy(elf = true) }
        idle()
        assertTrue("the pickup goes on", goingHome())
        idleWhile {
            val going = goingHome()
            val d = layer.dump()
            if (going) assertTrue("one visit at a time: $d", d.contains("home=true"))
            going
        }
        // Then he walks in from the left, as in 2.4.
        idle(1_000)
        val d = layer.dump()
        assertTrue(d, d.contains("visit=walk") && d.contains("home=false"))
        assertEquals(setOf(THOMAS), titles())
        assertTrue(HolidayChoices.state.value.elf)
    }

    @Test fun snowmanOutlivesVisitAndMelts() {
        // Staged: he walks in and builds one at once.
        assertNotNull(HolidayItem.debug(listOf("stage", "snowman")))
        look()
        idleWhile(90_000) { !layer.dump().contains("snowman=standing") }
        // Sent home: Santa takes him, and the snowman stays in the band.
        HolidayChoices.update { it.copy(elf = false) }
        idle()
        assertTrue(goingHome())
        idleWhile { goingHome() }
        idle(1_000)
        assertEquals(setOf("BentoBar snow ground"), titles())
        windows().forEach(::assertOverlay)
        assertTrue(layer.dump(), layer.dump().contains("visit=none") && layer.dump().contains("snowman=standing"))
        assertTrue("a snowman alone stands still: ${layer.dump()}", layer.dump().contains("fps=2"))
        // It melts only while it is drawn: ten minutes hidden change nothing.
        val before = melt()
        layer.hide()
        idle(600_000)
        look()
        assertEquals(before, melt())
        // Shown, it melts away within twenty minutes, and its window goes with it.
        idleWhile(1_300_000) { layer.dump().contains("snowman=standing") }
        assertTrue(layer.dump(), layer.dump().contains("snowman=none"))
        idle()
        assertEquals(emptySet<String>(), titles())
    }

    /** The snowman's melt in the debug line, in percent. */
    private fun melt(): Int = Regex("snowman=standing (\\d+)%").find(layer.dump())!!.groupValues[1].toInt()

    @Test fun afterAllowOnDecide() {
        // Holiday cheer's own Allow was pressed with every effect off; the access is given, and the layer reads it first.
        HolidayChoices.update { it.copy(asked = true) }
        idle()
        look()
        val c = HolidayChoices.state.value
        assertTrue("snow down the sides and Thomas come on", c.sides && c.elf)
        assertFalse("once", c.asked)
        idle(1_000)
        assertTrue(titles().containsAll(setOf("BentoBar snow left", "BentoBar snow right", THOMAS)))
    }

    @Test fun outOfTheSeasonNone() {
        Now.ahead = wall("2027-02-01T12:00") - System.currentTimeMillis()
        HolidayChoices.update { it.copy(lights = true, elf = true) }
        look()
        idle(1_000)
        assertEquals(emptyList<View>(), windows())
    }

    // ---- 2.5.1: a click on Thomas

    private val THOMAS = "BentoBar Thomas"

    private fun thomas(): View = windows().single { params(it).title == THOMAS }

    /** A mouse's press at the middle of [v] with [button], let go [heldMs] later [movedPx] to the right of where it went down. */
    private fun press(v: View, heldMs: Long = 60, movedPx: Float = 0f, button: Int = MotionEvent.BUTTON_PRIMARY) {
        val x = v.width / 2f
        val y = v.height / 2f
        val down = SystemClock.uptimeMillis()
        fun ev(action: Int, at: Long, ex: Float): MotionEvent {
            val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
            val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = ex; this.y = y })
            val buttons = if (action == MotionEvent.ACTION_UP) 0 else button
            return MotionEvent.obtain(down, at, action, 1, props, coords, 0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        }
        v.dispatchTouchEvent(ev(MotionEvent.ACTION_DOWN, down, x))
        if (movedPx != 0f) v.dispatchTouchEvent(ev(MotionEvent.ACTION_MOVE, down + heldMs / 2, x + movedPx))
        v.dispatchTouchEvent(ev(MotionEvent.ACTION_UP, down + heldMs, x + movedPx))
    }

    private fun pokeable() = layer.dump().contains("pokeable=true")

    /** His own window's step (`still`, `handing`, `moving`, `back`; `none` without one), how often it was moved, his pose. */
    private fun step() = Regex("step=(\\w+)").find(layer.dump())!!.groupValues[1]
    private fun moves() = Regex("moves=(\\d+)").find(layer.dump())!!.groupValues[1].toInt()
    /** The hand-overs that were one frame of every window, and those that were the overlap (2.5.3). */
    private fun synced() = Regex("synced=(\\d+)").find(layer.dump())!!.groupValues[1].toInt()
    private fun fallbacks() = Regex("fallbacks=(\\d+)").find(layer.dump())!!.groupValues[1].toInt()
    private fun pose() = Regex("visit=(\\w+)").find(layer.dump())!!.groupValues[1]

    /**
     * Thomas walking on the ground has a window of his own around him, his box, 4 dp on every side and 32 dp more ahead of
     * him, that takes a click:
     * he turns around, then jumps (and takes no click mid-jump), then gets his shovel out. A drag, a hold and the mouse's
     * other button are nothing. The pointer over him is a hand while a click would do something. Busy with the shovel he
     * has no window of his own: the band draws him, and a click there reaches the app beneath.
     */
    @Test fun aClickOnThomasPokesHim() {
        HolidayChoices.update { it.copy(elf = true) }
        look()
        idle(3_000)
        val v = thomas()
        assertOverlay(v)
        val p = params(v)
        val density = app.resources.displayMetrics.density
        assertEquals("his box, 72 board px wide, 4 dp either side and 32 dp ahead", ((72 + 2 * 4 * 1.5f + 32 * 1.5f) * density / 1.5f).roundToInt().toFloat(), p.width.toFloat(), 2f)
        assertTrue(layer.dump(), layer.dump().contains("thomas=[${p.x},${p.y}][${p.x + p.width},${p.y + p.height}]"))
        assertTrue(layer.dump(), pokeable())
        assertEquals(PointerIcon.getSystemIcon(app, PointerIcon.TYPE_HAND), v.pointerIcon)

        // Nothing comes of a drag, a hold or the other button.
        press(v, movedPx = 40f)
        press(v, heldMs = 2_000)
        press(v, button = MotionEvent.BUTTON_SECONDARY)
        assertEquals("he walks on", 1, windows().count { params(it).title == THOMAS })
        // A click: he turns around (the round goes on the other way, and he is still pokeable).
        press(v)
        idle(400)
        assertTrue(pokeable())
        // The next: a jump, during which no click does anything, and the pointer is the plain one.
        press(thomas())
        idle(100)
        assertTrue(layer.dump(), !pokeable())
        assertEquals("nothing: mid-jump", layer.pokeSaid())
        assertEquals(null, thomas().pointerIcon)
        idle(600)
        // The next: the shovel. Busy, he is handed to the band in one frame of both, and his own window goes after it.
        assertEquals("shovel", layer.pokeSaid())
        assertTrue(layer.dump(), layer.dump().contains("act=shovel"))
        assertEquals("nothing: busy (shovel)", layer.pokeSaid())
        idle(200)
        assertEquals(setOf("BentoBar snow ground"), titles())
        assertTrue(layer.dump(), layer.dump().contains("thomas=down"))
        // Done with it and walking again, his own comes back: up empty, and he is swapped to it once it has shown a frame.
        idleWhile(60_000) { THOMAS !in titles() }
        assertTrue(layer.dump(), pokeable())
        idleWhile(1_000) { step() != "still" }
        assertEquals(0, fallbacks())
    }

    /**
     * A window added while Thomas's own is up that lies over it would draw the snow over him: his own is put up again on
     * top, in a step (2.5.3: the band takes him in one frame, a new one comes on top, empty, and takes him back, and the
     * one it was goes then). One elsewhere on the screen (the sides, while he is on the ground away from them) leaves it be.
     */
    @Test fun hisOwnWindowStaysOnTop() {
        HolidayChoices.update { it.copy(elf = true) }
        look()
        idle(2_000)
        idleWhile(1_000) { step() != "still" }
        assertEquals(setOf(THOMAS), titles())
        val first = thomas()
        HolidayChoices.update { it.copy(sides = true) }
        idle(300)
        assertTrue("${titles()}", titles().containsAll(setOf("BentoBar snow left", "BentoBar snow right")))
        assertEquals("the sides lie elsewhere: the same window", listOf(first), windows().filter { params(it).title == THOMAS })
        // The band once the first flake has fallen that far (not only for a step of his: it stays while his window stands
        // still): it lies over his own, and his is put up again once it stands still.
        idleWhile(60_000) {
            assertTrue(windows().count { params(it).title == THOMAS } <= 2)
            !("BentoBar snow ground" in titles() && step() == "still" && first !in windows())
        }
        idle(200)
        assertTrue("${titles()}", titles().containsAll(setOf("BentoBar snow left", "BentoBar snow right", "BentoBar snow ground", THOMAS)))
        assertEquals(THOMAS, params(windows().last()).title.toString())
        assertEquals(1, windows().count { params(it).title == THOMAS })
        windows().forEach(::assertOverlay)
        // Hidden and shown again, his own comes last.
        layer.hide()
        idle()
        look()
        idle(100)
        assertEquals(THOMAS, params(windows().last()).title.toString())
    }

    /**
     * Put up again on top (the review's L1), the window his own was stays and takes a click until the new one has shown a
     * frame and has him: Android passes a touch to a window only once it has shown a frame, and meanwhile a click on him
     * would reach the app beneath. Here each window's frame is on the screen 150 ms after it drew.
     */
    @Test fun putUpAgainOnTopTheOneItWasTakesAClickUntilTheNewOneHasHim() {
        layer.stop()
        HolidayChoices.update { HolidayChoices.State() }
        idle()
        val late = DrawnSync(main, lateMs = 150)
        layer = HolidayLayer(app, main, scope, late)
        layer.start()
        HolidayChoices.update { it.copy(elf = true) }
        look()
        idleWhile(10_000) { THOMAS !in titles() || step() != "still" }
        val first = thomas()
        HolidayChoices.update { it.copy(sides = true) }
        var before = listOf(first)
        var both = 0
        var clicked = false
        idleWhile(60_000) {
            val now = windows().filter { params(it).title == THOMAS }
            assertTrue(now.size <= 2)
            for (went in before) if (went !in now && went in late.shown) {
                assertTrue("one that took a click went with none that has shown a frame up: ${layer.dump()}",
                    now.isEmpty() || now.any { it in late.shown })
            }
            if (now.size == 2) {
                both++
                assertTrue("not before the new one has him", step() != "still")
                now.forEach(::assertOverlay)
                if (!clicked && pokeable()) {
                    // A click on the one it was, under the new one: he turns around.
                    press(now[0])
                    assertEquals(layer.dump(), "stand", pose())
                    clicked = true
                }
            }
            before = now
            !(first !in windows() && "BentoBar snow ground" in titles() && step() == "still")
        }
        assertTrue("the one it was stayed while the new one came", both > 0)
        assertTrue("and took a click", clicked)
        assertEquals(1, windows().count { params(it).title == THOMAS })
        assertEquals(0, fallbacks())
    }

    /**
     * A window's frame listener (2.5.3's `FrameSync.surfaces`) is there for one frame only (the review's L2): asked for
     * before the window is attached, it was put on the view's own observer, which is merged into the window's and dies at
     * the attach, and stayed for the window's whole life, making a transaction at every frame.
     */
    @Test fun aWindowsFrameListenerGoesAfterItsFrame() {
        val android = FrameSync.surfaces(main)
        fun overlay() = WindowManager.LayoutParams(200, 100, TYPE_APPLICATION_OVERLAY, FLAG_NOT_TOUCHABLE or FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT)
        fun listeners(v: View): Int {
            val f = ViewTreeObserver::class.java.getDeclaredField("mOnPreDrawListeners").apply { isAccessible = true }
            val list = f.get(v.viewTreeObserver) ?: return 0
            return list.javaClass.getDeclaredMethod("size").apply { isAccessible = true }.invoke(list) as Int
        }
        val early = View(app)
        val plain = View(app)
        val later = View(app)
        android.next(early, Runnable {})
        for (v in listOf(early, plain, later)) wm.addView(v, overlay())
        idle(100)
        android.next(later, Runnable {})
        repeat(3) {
            for (v in listOf(early, plain, later)) v.invalidate()
            idle(50)
        }
        assertEquals("asked before it was attached", listeners(plain), listeners(early))
        assertEquals("asked while attached", listeners(plain), listeners(later))
        for (v in listOf(early, plain, later)) wm.removeView(v)
    }

    /**
     * 2.5.2, measured on the window manager: over 10 s of his walk his own window is moved (`updateViewLayout`) at most 12
     * times, each a real change of its place, and stands still between; the band is up only while a step is under way.
     * While he stands in his round it isn't moved at all. 2.5.3: each step hands him to the band and back in one frame of
     * both windows, and none falls back to the overlap.
     */
    @Test fun hisOwnWindowMovesInSteps() {
        HolidayChoices.update { it.copy(elf = true) }
        look()
        idleWhile(10_000) { THOMAS !in titles() || step() != "still" }
        val v = thomas()
        val from = moves()
        val swaps = synced()
        sync.groups.clear()
        var changes = 0
        var at = listOf(params(v).x, params(v).y, params(v).width, params(v).height)
        // A step takes four frames at least, so looking at every frame sees each move. 10 s by the clock.
        val start = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - start < 10_000) {
            idle(10)
            assertEquals("he walks all along", "walk", pose())
            assertEquals("the same window", v, thomas())
            val now = listOf(params(v).x, params(v).y, params(v).width, params(v).height)
            if (now != at) changes++
            at = now
            if ("BentoBar snow ground" in titles()) assertTrue("the band only for a step", step() != "still")
        }
        val walked = moves() - from
        assertEquals("each move a real change of its place, and each change a move", changes, walked)
        assertTrue("$walked moves in 10 s", walked in 6..12)
        assertTrue("two swaps in one frame a step: ${layer.dump()}", synced() - swaps >= 2 * walked)
        assertEquals(0, fallbacks())
        assertTrue("each of his own window and the band: ${sync.groups}", sync.groups.all { it == setOf(THOMAS, "BentoBar snow ground") })
        // Standing in his round (after the right side and the walk back): none.
        idleWhile(120_000) { pose() != "stand" }
        idleWhile(1_000) { step() != "still" }
        val stood = moves()
        assertTrue(layer.dump(), pose() == "stand")
        idleWhile(5_000) { pose() == "stand" }
        assertEquals("no move while he stands", stood, moves())
    }

    /**
     * Android's own `SurfaceSyncGroup` on a test's windows, which commit nothing (2.5.3): no swap is heard of on the screen
     * (nor, without [DrawnSync], any window's frame), so each hand-over waits half a second and is the overlap, counted.
     * Nothing waits for ever: his own window comes, steps after him, goes for the shovel and comes back as ever, one at a
     * time.
     */
    @Test fun withAndroidsOwnSyncHereEachHandOverIsTheOverlapAndNothingWaits() {
        val android = FrameSync.surfaces(main)
        val framesHeard = object : FrameSync {
            override fun group() = android.group()
            override fun next(view: View, committed: Runnable) = sync.next(view, committed)
        }
        for (s in listOf(framesHeard, android)) {
            layer.stop()
            HolidayChoices.update { HolidayChoices.State() }
            idle()
            layer = HolidayLayer(app, main, scope, s)
            layer.start()
            HolidayChoices.update { it.copy(elf = true) }
            look()
            idleWhile(10_000) { THOMAS !in titles() || step() != "still" }
            val from = moves()
            val fell = fallbacks()
            idleWhile(20_000) {
                assertTrue(windows().count { params(it).title == THOMAS } <= 1)
                moves() - from < 3
            }
            assertEquals(layer.dump(), 0, synced())
            // Two a step: the last step's way back may be under way still.
            assertTrue(layer.dump(), fallbacks() - fell >= 2 * (moves() - from) - 1)
            // The shovel: he leaves it, and it goes; done, it comes back.
            idleWhile(20_000) { !pokeable() }
            while (layer.pokeSaid() != "shovel") idleWhile(20_000) { !pokeable() }
            var left = 0
            while (THOMAS in titles()) {
                assertTrue("${s === android}: ${layer.dump()}", left < 2_000)
                idle(100)
                left += 100
            }
            idleWhile(60_000) { THOMAS !in titles() || step() != "still" }
        }
    }
}

/**
 * Android's `SurfaceSyncGroup` as far as a test's windows go, which commit nothing to a screen (2.5.3): a window's frame
 * is on the screen once it has drawn it ([lateMs] after that), and a frame of several windows once each has. What each
 * frame of several held, by the windows' titles; and the windows that have had a frame of their own on the screen.
 */
private class DrawnSync(private val main: Handler, private val lateMs: Long = 0) : FrameSync {
    val groups = ArrayList<Set<String>>()
    val shown = HashSet<View>()

    override fun group(): FrameSync.Group = object : FrameSync.Group {
        private val views = ArrayList<View>()

        override fun add(view: View): Boolean {
            views += view
            view.invalidate()
            return true
        }

        override fun ready(committed: Runnable?) {
            groups += views.map { (it.layoutParams as WindowManager.LayoutParams).title.toString() }.toSet()
            if (committed != null) drawn(views, committed)
        }
    }

    override fun next(view: View, committed: Runnable) {
        drawn(listOf(view), Runnable { shown += view; committed.run() }, lateMs)
        view.invalidate()
    }

    /** [done] once each of [views] has drawn a frame from now on, and [after] ms more. */
    private fun drawn(views: List<View>, done: Runnable, after: Long = 0) {
        var left = views.size
        for (v in views) {
            v.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
                private var heard = false

                override fun onDraw() {
                    if (heard) return
                    heard = true
                    val self = this
                    // Not from inside its own call; from the window's observer, which one from before the attach was merged into.
                    main.post { v.viewTreeObserver.let { if (it.isAlive) it.removeOnDrawListener(self) } }
                    if (--left == 0) main.postDelayed(done, after)
                }
            })
        }
    }
}
