package com.meridian11.books.bentobar.compose

import android.app.Application
import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.bar.MeasuredStrip
import com.meridian11.books.bentobar.bar.Strip
import com.meridian11.books.bentobar.bar.StripEntry
import com.meridian11.books.bentobar.bar.StripEvents
import com.meridian11.books.bentobar.bar.StripLook
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Pill
import com.meridian11.books.bentobar.data.TextSize
import com.meridian11.books.bentobar.items.BarSlider
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.ItemState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The seams between the strip's pure rules and its composables (finding F14): which of an item's pointer loops gets a press,
 * what the strip reports back, and what a screen reader finds on it. Pure tests can't reach these.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37])
class StripTest {
    @get:Rule val rule = createComposeRule()

    private class Recorded : StripEvents {
        val clicks = mutableListOf<String>()
        val contexts = mutableListOf<String>()
        val slides = mutableListOf<Pair<String, Float>>()
        val drags = mutableListOf<String>()
        val dropped = mutableListOf<String>()
        val takenAway = mutableListOf<String>()
        var chevrons = 0
        override fun click(item: ItemConfig, at: Rect) { clicks += item.id }
        override fun context(item: ItemConfig, at: Rect) { contexts += item.id }
        override fun scroll(item: ItemConfig, steps: Int) {}
        override fun chevron(at: Rect) { chevrons++ }
        override fun chevronContext(at: Rect) {}
        override fun hover(inside: Boolean) {}
        override fun placed(id: String, at: Rect) {}
        override fun slide(item: ItemConfig, level: Float, done: Boolean) { slides += item.id to level }
        override fun drag(item: ItemConfig, dx: Float, done: Boolean) { drags += item.id; if (done) dropped += item.id }
        override fun dragTakenAway(item: ItemConfig) { takenAway += item.id }
    }

    private val events = Recorded()
    private val look = StripLook(Color.White, lightText = true, TextSize.DEFAULT, 8.dp, Pill.NONE)
    private fun entry(id: String, state: ItemState) = StripEntry(ItemConfig(id, "cpu"), state)
    private val plain = entry("a", ItemState(icon = "X", text = "Alpha", desc = "Alpha desc"))
    private val sliderEntry = entry("s", ItemState(icon = "X", text = "50%", desc = "Volume", slider = BarSlider(0.5f, 15)))

    @Before fun env() = Env.init(ApplicationProvider.getApplicationContext<Application>())

    /** The system's long-press time, which a person can change in Accessibility settings while the service runs. */
    private class Timing(real: ViewConfiguration, var longPress: Long) : ViewConfiguration by real {
        override val longPressTimeoutMillis get() = longPress
    }

    private fun strip(items: List<StripEntry>, maxWidth: Int = 2000, chevron: Boolean = false, onOverflow: (Set<String>) -> Unit = {}, direction: LayoutDirection? = null, timing: Long? = null): (Long) -> Unit {
        var said: Timing? = null
        rule.setContent {
            val real = LocalViewConfiguration.current
            val config = if (timing == null) real else remember { Timing(real, timing).also { said = it } }
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides (direction ?: androidx.compose.ui.platform.LocalLayoutDirection.current), LocalViewConfiguration provides config) {
                Strip(items, emptyList(), showChevron = chevron, chevronAlways = false, chevronReservePx = 30, expanded = false, chevronOnLeft = true,
                    look = look, maxWidthPx = maxWidth, heightDp = 36.dp, events = events, onOverflow = onOverflow)
            }
        }
        return { said!!.longPress = it }
    }

    /**
     * The first strip of several keeps a ‹'s room whether it draws one or not, and says how wide it is with that room: the
     * strips behind it stand by that number. So it must be the same number with the ‹ and without, at every text size, and
     * never less than the strip is wide; a strip with nothing listed says the room of a ‹ alone.
     */
    @Test fun aStripsReachIsTheSameWithAndWithoutItsChevronAndNeverLessThanItsWidth() {
        var chevron by mutableStateOf(false)
        var size by mutableStateOf(TextSize.SMALL)
        var items by mutableStateOf(listOf(plain, sliderEntry))
        var reach = 0; var width = 0; var reserve = 0; var ends = 0
        rule.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            reserve = (30 * density.density).toInt()
            ends = with(density) { 6.dp.roundToPx() }
            MeasuredStrip(bias = 1f, onWidth = { width = it }) {
                Strip(items, emptyList(), showChevron = chevron, chevronAlways = true, chevronReservePx = reserve, expanded = false, chevronOnLeft = true,
                    look = look.copy(textSize = size), maxWidthPx = 2000, heightDp = 36.dp, events = events, onReach = { reach = it })
            }
        }
        for (each in TextSize.entries) {
            size = each; chevron = false
            val (bare, without) = rule.runOnIdle { width to reach }
            assertEquals("$each: what it keeps, a ‹'s room, its ends", bare + reserve, without)
            chevron = true
            rule.runOnIdle {
                assertEquals("$each: the same with the ‹ drawn", without, reach)
                assertTrue("$each: the ‹ takes room ($bare, then $width) and no more than is kept for it ($reach)", width in (bare + 1)..reach)
            }
        }
        items = emptyList(); chevron = false
        rule.runOnIdle { assertEquals(0, width); assertEquals(reserve + 2 * ends, reach) }
        chevron = true
        rule.runOnIdle { assertEquals(reserve + 2 * ends, reach); assertTrue("$width in 1..$reach", width in 1..reach) }
    }

    /**
     * A ticking number's place and the place of texts that take turns are measured in pixels. A strip outlives a change of
     * the display's size or of the font size (its window stays), so its places are measured again then: a strip is as wide
     * after the change as one made after it.
     */
    @Test fun aStripThatLivesThroughAChangeOfDisplayOrFontSizeIsAsWideAsOneMadeAfterIt() {
        val items = listOf(entry("t", ItemState(icon = "X", text = "100%", desc = "Battery", widthKey = "bat")),
            entry("q", ItemState(icon = "X", text = "AB 1", desc = "Stocks", turns = listOf("AB 1", "ABCD 123.45"))))
        var density by mutableStateOf(Density(1f, 1f))
        var made by mutableStateOf(0)
        var width = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides density) {
                key(made) {
                    MeasuredStrip(bias = 1f, onWidth = { width = it }) {
                        Strip(items, emptyList(), showChevron = false, chevronAlways = false, chevronReservePx = 0, expanded = false, chevronOnLeft = true,
                            look = look, maxWidthPx = 4000, heightDp = 36.dp, events = events)
                    }
                }
            }
        }
        // Up and down again, each by display size alone, by font size alone and by both, as a person's settings do.
        for (next in listOf(Density(3f, 2f), Density(1f, 2f), Density(2f, 1f), Density(2f, 2f), Density(1f, 1f))) {
            density = next
            val lived = rule.runOnIdle { width }
            made++
            val fresh = rule.runOnIdle { width }
            assertEquals("at $next", fresh, lived)
        }
    }

    @Test fun aPressOnAnItemIsAClickAndAMoveAlongTheStripIsADrag() {
        strip(listOf(plain))
        val node = rule.onNodeWithContentDescription("Alpha desc")
        node.performTouchInput { click(center) }
        rule.runOnIdle { assertEquals(listOf("a"), events.clicks) }
        node.performTouchInput { swipeRight() }
        rule.runOnIdle { assertEquals(listOf("a"), events.clicks); assertTrue(events.drags.contains("a")); assertEquals(listOf("a"), events.dropped) }
    }

    @Test fun aPressOnTheSliderIsTheSlidersAndNeitherAClickNorADrag() {
        strip(listOf(sliderEntry))
        val node = rule.onNodeWithContentDescription("Volume")
        // The zone runs to the item's end; well inside it, a mouse sets the level at once.
        node.performTouchInput { click(centerRight - Offset(20f, 0f)) }
        rule.runOnIdle {
            assertTrue("the slider got the press", events.slides.isNotEmpty())
            assertTrue("no click on the item: ${events.clicks}", events.clicks.isEmpty())
            assertTrue("no drag of the item: ${events.drags}", events.drags.isEmpty())
        }
    }

    @Test fun aPressTheSystemTakesAwayIsNotAClick() {
        strip(listOf(plain))
        val node = rule.onNodeWithContentDescription("Alpha desc")
        node.performTouchInput { down(center); cancel() }
        rule.runOnIdle { assertTrue("a cancelled press is no click: ${events.clicks}", events.clicks.isEmpty()) }
    }

    @Test fun aDragTheSystemTakesAwayNeverLands() {
        strip(listOf(plain))
        val node = rule.onNodeWithContentDescription("Alpha desc")
        node.performTouchInput { down(center); moveBy(Offset(60f, 0f)); moveBy(Offset(20f, 0f)); cancel() }
        rule.runOnIdle {
            assertTrue(events.drags.contains("a"))
            assertTrue("no drop: ${events.dropped}", events.dropped.isEmpty())
            assertEquals(listOf("a"), events.takenAway)
        }
    }

    /**
     * A second finger put on an item being dragged and lifted again is nothing to the drag: it lands where the first lets
     * go, not when the second lifts.
     */
    @Test fun aSecondFingerOnADraggedItemLeavesTheDragToTheFirst() {
        strip(listOf(plain))
        val node = rule.onNodeWithContentDescription("Alpha desc")
        node.performTouchInput { down(0, center); moveBy(0, Offset(30f, 0f)); moveBy(0, Offset(10f, 0f)) }
        node.performTouchInput { down(1, center); up(1) }
        rule.runOnIdle { assertTrue("the drag goes on: ${events.dropped}", events.dropped.isEmpty()) }
        node.performTouchInput { moveBy(0, Offset(3f, 0f)); up(0) }
        rule.runOnIdle {
            assertEquals(listOf("a"), events.dropped)
            assertTrue("not taken away: ${events.takenAway}", events.takenAway.isEmpty())
            assertTrue("no click: ${events.clicks}", events.clicks.isEmpty())
        }
    }

    /** A finger resting on one item while another taps the next: the tap is the next item's click, and none of the first's. */
    @Test fun aTapBesideAFingerRestingOnAnItemIsTheOtherItemsClickAlone() {
        val beta = entry("b", ItemState(icon = "X", text = "Beta", desc = "Beta desc"))
        strip(listOf(plain, beta), timing = 60_000)
        val a = rule.onNodeWithContentDescription("Alpha desc").getBoundsInRoot()
        val b = rule.onNodeWithContentDescription("Beta desc").getBoundsInRoot()
        fun mid(r: androidx.compose.ui.unit.DpRect) = with(rule.density) { Offset(((r.left + r.right) / 2).toPx(), ((r.top + r.bottom) / 2).toPx()) }
        rule.onRoot().performTouchInput {
            down(0, mid(a))
            down(1, mid(b))
            up(1)
            // The resting finger is pulled down off its item and lifted: no click of its own either.
            moveBy(0, Offset(0f, 300f))
            up(0)
        }
        rule.runOnIdle {
            assertEquals(listOf("b"), events.clicks)
            assertTrue("no menu: ${events.contexts}", events.contexts.isEmpty())
        }
    }

    @Test fun aFingerHeldStillOpensTheMenuAtTheSystemsTimeAndNotAClick() {
        strip(listOf(plain))
        rule.onNodeWithContentDescription("Alpha desc").performTouchInput { longClick() }
        rule.runOnIdle {
            assertEquals(listOf("a"), events.contexts)
            assertTrue(events.clicks.isEmpty())
        }
    }

    @Test fun aChangedLongPressTimeTakesOnTheNextPress() {
        val setTiming = strip(listOf(plain, sliderEntry), timing = 400)
        fun holdFor(desc: String, at: androidx.compose.ui.test.TouchInjectionScope.() -> Offset, ms: Long) =
            rule.onNodeWithContentDescription(desc).performTouchInput { down(at()); advanceEventTime(ms); up() }
        val onItem: androidx.compose.ui.test.TouchInjectionScope.() -> Offset = { center }
        val onTrack: androidx.compose.ui.test.TouchInjectionScope.() -> Offset = { centerRight - Offset(20f, 0f) }
        holdFor("Alpha desc", onItem, 600)
        holdFor("Volume", onTrack, 600)
        rule.runOnIdle { assertEquals(listOf("a", "s"), events.contexts) }

        // The setting went to Long while the item stayed on the strip. The same press is now too short to be a hold.
        setTiming(1500)
        holdFor("Alpha desc", onItem, 600)
        holdFor("Volume", onTrack, 600)
        rule.runOnIdle {
            assertEquals("no menu at the old time", listOf("a", "s"), events.contexts)
            assertEquals("a tap on the item", listOf("a"), events.clicks)
            assertEquals("a tap on the slider", 1, events.slides.size)
        }
        holdFor("Alpha desc", onItem, 1600)
        holdFor("Volume", onTrack, 1600)
        rule.runOnIdle { assertEquals("the menu at the new time", listOf("a", "s", "a", "s"), events.contexts) }
    }

    @Test fun aFingerPulledDownOffTheItemIsNoHoldAndNothingComesOfIt() {
        strip(listOf(plain, sliderEntry))
        for (desc in listOf("Alpha desc", "Volume"))
            rule.onNodeWithContentDescription(desc).performTouchInput { down(centerRight - Offset(20f, 0f)); moveBy(Offset(0f, 300f)); advanceEventTime(1000); up() }
        rule.runOnIdle {
            assertTrue("no menu: ${events.contexts}", events.contexts.isEmpty())
            assertTrue("no click: ${events.clicks}", events.clicks.isEmpty())
            assertTrue("nothing set: ${events.slides}", events.slides.isEmpty())
        }
    }

    @Test fun whatDoesNotFitIsReported() {
        val second = entry("b", ItemState(icon = "X", text = "Beta long text", desc = "Beta desc"))
        var over: Set<String> = emptySet()
        strip(listOf(second, plain), maxWidth = 100, onOverflow = { over = it })
        rule.runOnIdle { assertEquals("only what has no room is dropped", setOf("b"), over) }
    }

    @Test fun aScreenReaderCanPressAnItemAndOpenItsMenu() {
        strip(listOf(plain))
        val node = rule.onNodeWithContentDescription("Alpha desc")
        node.performSemanticsAction(SemanticsActions.OnClick)
        node.performSemanticsAction(SemanticsActions.OnLongClick)
        rule.runOnIdle { assertEquals(listOf("a"), events.clicks); assertEquals(listOf("a"), events.contexts) }
    }

    @Test fun aScreenReaderCanSetAVolume() {
        strip(listOf(sliderEntry))
        val node = rule.onNodeWithContentDescription("Volume")
        node.assert(SemanticsMatcher("range 0 to 15") { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.range == 0f..15f })
        rule.runOnIdle { }
        node.performSemanticsAction(SemanticsActions.SetProgress) { it(10f) }
        rule.runOnIdle { assertEquals("a steps value out of 15", "s" to 10 / 15f, events.slides.single()) }
    }

    @Test fun aStateWithNoWordsIsNamedAfterItsType() {
        // CPU's title is what an item with no description and no text is called.
        strip(listOf(entry("x", ItemState(icon = "X"))))
        rule.onNodeWithContentDescription("CPU", substring = true).assertIsDisplayed()
    }

    @Test fun inARightToLeftLanguageTheStripKeepsItsOrderAndASliderStillGoesItsReadingWay() {
        val second = entry("b", ItemState(icon = "X", text = "Beta", desc = "Beta desc"))
        strip(listOf(plain, second, sliderEntry), direction = LayoutDirection.Rtl)
        val a = rule.onNodeWithContentDescription("Alpha desc").getBoundsInRoot()
        val b = rule.onNodeWithContentDescription("Beta desc").getBoundsInRoot()
        assertFalse("the first item stays on the left: $a, $b", b.left < a.left)
        // Inside the item the real direction holds: the slider's zone is on the item's left, its track's low end on the right.
        val slider = rule.onNodeWithContentDescription("Volume")
        slider.performTouchInput { click(Offset(62.dp.toPx(), centerY)) }
        rule.runOnIdle { assertTrue("low at the right: ${events.slides}", events.slides.single().second < 0.3f) }
        events.slides.clear()
        slider.performTouchInput { click(Offset(8.dp.toPx(), centerY)) }
        rule.runOnIdle { assertTrue("high at the left: ${events.slides}", events.slides.single().second > 0.7f) }
        rule.runOnIdle { assertTrue("the slider had the presses: ${events.clicks}", events.clicks.isEmpty()) }
    }

    @Test fun inARightToLeftLanguageAnItemSlidesFromWhereItWasAndNotFromTheFarSide() {
        val second = entry("b", ItemState(icon = "X", text = "Beta", desc = "Beta desc"))
        var order by mutableStateOf(listOf(plain, second))
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Strip(order, emptyList(), showChevron = false, chevronAlways = false, chevronReservePx = 30, expanded = false, chevronOnLeft = true,
                    look = look, maxWidthPx = 2000, heightDp = 36.dp, events = events, onOverflow = {})
            }
        }
        rule.waitForIdle()
        val from = rule.onNodeWithContentDescription("Beta desc").getBoundsInRoot().left
        val to = rule.onNodeWithContentDescription("Alpha desc").getBoundsInRoot().left
        // Swapped: Beta goes left to where Alpha stood, frame by frame. It must never be drawn left of where it is going.
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { order = listOf(second, plain) }
        var moving = false
        repeat(30) {
            rule.mainClock.advanceTimeByFrame()
            val left = rule.onNodeWithContentDescription("Beta desc").getBoundsInRoot().left
            if (left > to + 1.dp && left < from - 1.dp) moving = true
            assertTrue("drawn at $left, between $to and $from", left >= to - 1.dp && left <= from + 1.dp)
        }
        assertTrue("it slid between the two places", moving)
    }

    @Test fun quotaTimeoutRingShowsToBadgeAndIconDisplayStaysLegible() {
        val ringTimeout = entry(
            "ag",
            ItemState(
                icon = "ai:antigravity",
                text = "TO",
                quotaRing = com.meridian11.books.bentobar.items.QuotaRing(
                    status = com.meridian11.books.bentobar.items.QuotaRingStatus.TIMEOUT
                ),
                desc = "Antigravity: timeout"
            )
        )
        val iconOnlyTimeout = StripEntry(
            ItemConfig("cx", "cpu", display = com.meridian11.books.bentobar.data.Display.ICON),
            ItemState(
                icon = "ai:codex",
                text = "TO",
                quotaRing = com.meridian11.books.bentobar.items.QuotaRing(
                    status = com.meridian11.books.bentobar.items.QuotaRingStatus.TIMEOUT
                ),
                desc = "Codex: timeout"
            )
        )
        strip(listOf(ringTimeout, iconOnlyTimeout))
        rule.mainClock.advanceTimeBy(500L)
        rule.onNode(androidx.compose.ui.test.hasText("TO"), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Antigravity: timeout").assertIsDisplayed()
        rule.onNodeWithContentDescription("Codex: timeout").assertIsDisplayed()
    }

    @Test fun quotaItemsStageTimeoutAndOkStatesUnderRobolectric() {
        val types = listOf(
            com.meridian11.books.bentobar.items.AntigravityItem,
            com.meridian11.books.bentobar.items.CodexItem,
            com.meridian11.books.bentobar.items.GrokItem,
            com.meridian11.books.bentobar.items.GrokBotItem,
        )
        com.meridian11.books.bentobar.data.Store.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val before = com.meridian11.books.bentobar.data.Store.config.value
        val items = types.map {
            ItemConfig("test-${it.type}", it.type, com.meridian11.books.bentobar.data.Section.SHOWN)
        }
        // Staged.of(item) only supplies staged snapshots for the first configured item of each type.
        com.meridian11.books.bentobar.data.Store.update { before.copy(items = items) }
        com.meridian11.books.bentobar.items.AiUsageReader.clearCacheForTesting()
        try {
            for ((type, item) in types.zip(items)) {
                org.junit.Assert.assertNull(type.debug(listOf("stage", "no-such-state")))
                for (mode in listOf("timeout", "timeout-cached")) {
                    org.junit.Assert.assertNotNull(type.debug(listOf("stage", mode)))
                    val st = type.state(item)
                    assertEquals(com.meridian11.books.bentobar.items.QuotaRingStatus.TIMEOUT, st.quotaRing?.status)
                    assertEquals("TO", st.text)
                    assertFalse(st.active)
                }
                org.junit.Assert.assertNotNull(type.debug(listOf("stage", "ok")))
                val ok = type.state(item)
                assertEquals(com.meridian11.books.bentobar.items.QuotaRingStatus.NORMAL, ok.quotaRing?.status)
                assertTrue(ok.text != "TO")
                org.junit.Assert.assertNotNull(type.debug(listOf("off")))
            }
        } finally {
            types.forEach { it.debug(listOf("off")) }
            com.meridian11.books.bentobar.items.AiUsageReader.clearCacheForTesting()
            com.meridian11.books.bentobar.data.Store.update { before }
        }
    }
}
