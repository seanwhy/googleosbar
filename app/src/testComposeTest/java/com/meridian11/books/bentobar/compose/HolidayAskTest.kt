package com.meridian11.books.bentobar.compose

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.MenuSurface
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Position
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.data.hide
import com.meridian11.books.bentobar.data.without
import com.meridian11.books.bentobar.data.withoutArea
import com.meridian11.books.bentobar.items.Access
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.HolidayItem
import com.meridian11.books.bentobar.items.HolidayMenu
import com.meridian11.books.bentobar.items.HolidayRun
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.ui.BarPage
import com.meridian11.books.bentobar.ui.LocalLibraryClock
import com.meridian11.books.bentobar.ui.LocalWindowLayout
import com.meridian11.books.bentobar.ui.Setup
import com.meridian11.books.bentobar.ui.SettingsTheme
import com.meridian11.books.bentobar.ui.Undo
import com.meridian11.books.bentobar.ui.windowLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSettings
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Holiday cheer asks for "Display over other apps" up front (2.5): added in the settings window while Android hasn't
 * given it, by the library's + or a drop, the panel turns to its options, which lead with the ask; the bar's menu leads
 * with it too whenever it is missing; its own Allow is remembered, so that the access arriving switches the main effects
 * on. And Thomas's three tricks: under him in the menu while he is on, in the options always, with their help.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w1200dp-h800dp-mdpi")
class HolidayAskTest {
    /** In Holiday cheer's season, in every time zone. */
    private companion object {
        val DECEMBER = java.time.Instant.parse("2026-12-12T12:00:00Z").toEpochMilli()
        /** Out of the season, in every time zone. */
        val JUNE = java.time.Instant.parse("2026-06-12T12:00:00Z").toEpochMilli()
    }

    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var before: BarConfig
    private val setupBefore = Setup.state.value
    private val clockBefore = HolidayItem.clock
    private var selected by mutableStateOf<String?>(null)

    private object Host : MenuHost {
        var closed = 0
        override fun close() { closed++ }
        override fun openItemSettings(id: String) {}
        override fun afterClose(action: () -> Unit) {}
    }

    @Before fun env() {
        Env.init(app)
        before = Store.config.value
        Undo.last.value = null
        HolidayItem.clock = { DECEMBER }
        HolidayChoices.update { HolidayChoices.State() }
        Host.closed = 0
    }

    @After fun forget() {
        Store.update { before }
        Undo.last.value = null
        Setup.state.value = setupBefore
        HolidayItem.clock = clockBefore
        HolidayChoices.update { HolidayChoices.State() }
        HolidayRun.going(false)
    }

    /** Android has given "Display over other apps", or not, as the settings window observes it. */
    private fun access(given: Boolean) {
        Setup.state.value = Setup.state.value.copy(access = if (given) setOf(Access.OVERLAY) else emptySet())
        rule.waitForIdle()
    }

    private fun page(select: String?, vararg items: ItemConfig) {
        Store.update { BarConfig(items = items.toList(), position = Position.RIGHT) }
        selected = select
        rule.setContent {
            CompositionLocalProvider(LocalWindowLayout provides windowLayout(1180), LocalLibraryClock provides { DECEMBER }) {
                SettingsTheme(dark = false) { BarPage(selected, onSelect = { selected = it }) }
            }
        }
        rule.waitForIdle()
    }

    private fun menu() {
        rule.setContent { MenuSurface(HolidayItem.menuWidthDp.dp, 2000.dp, null) { HolidayMenu(Host) } }
        rule.waitForIdle()
    }

    private fun item(id: String, type: String) = ItemConfig(id, type, area = Position.RIGHT)
    private val bar = arrayOf(item("a", "memory"), item("b", "battery"))
    private fun str(id: Int, vararg args: Any) = app.getString(id, *args)
    private fun tag(tag: String) = rule.onNodeWithTag(tag)
    private fun within(tag: String) = hasAnyAncestor(hasTestTag(tag))
    private fun at(tag: String): Rect = tag(tag).fetchSemanticsNode().boundsInRoot
    private fun bounds(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInRoot
    private fun click(tag: String) { tag(tag).performScrollTo(); rule.waitForIdle(); tag(tag).performClick(); rule.waitForIdle() }
    private fun holiday() = Store.config.value.items.single { it.type == HolidayItem.type }
    private fun line(text: Int) = rule.onNode(hasText(str(text)) and isToggleable())
    private fun option(text: Int) = rule.onNode(hasText(str(text)) and isToggleable() and within("options"))

    // ---- Adding it

    @Test fun addingHolidayWithoutAccessTurnsToItsOptions() {
        access(false)
        page(null, *bar)
        click("add:holiday")
        assertEquals("selected, as a click on its row would", holiday().id, selected)
        tag("options").assertExists()
        tag("library").assertDoesNotExist()
        // The options lead with the ask, in Holiday cheer's own words, and its one button.
        rule.onNode(hasText(str(R.string.holiday_ask)) and within("needs-overlay")).assertExists()
        val allow = rule.onNode(hasText(str(R.string.common_allow)) and hasClickAction() and within("needs-overlay"))
        allow.assertExists()
        assertTrue("first, above Visibility", at("needs-overlay").top < at("visibility").top)

        // Its Allow is remembered before Android's page opens; the press is the device's, never the layout's.
        val layout = Store.config.value
        allow.performClick()
        rule.waitForIdle()
        assertTrue(HolidayChoices.state.value.asked)
        assertEquals(layout, Store.config.value)
        // Given: the notice goes.
        access(true)
        tag("needs-overlay").assertDoesNotExist()
    }

    @Test fun addingWithAccessStaysOnLibrary() {
        access(true)
        page(null, *bar)
        click("add:holiday")
        assertNull("nothing selected", selected)
        tag("library").assertExists()
        tag("options").assertDoesNotExist()
        tag("in-bar:holiday").performScrollTo().assertExists()

        // A type that needs no access stays on the library whatever is given.
        access(false)
        click("add:storage")
        assertNull(selected)
        tag("library").assertExists()
    }

    /** A drop from the library follows the same rule as the +: the new item is selected and the panel turns to it. */
    @Test fun droppingHolidayWithoutAccessTurnsToItsOptions() {
        access(false)
        page(null, *bar)
        tag("type:holiday").performScrollTo()
        rule.waitForIdle()
        val from = at("type:holiday").let { Offset(it.left + 80f, it.center.y) }
        val to = at("row:a").let { Offset(it.center.x, it.bottom) }
        rule.onRoot().performMouseInput {
            moveTo(from)
            press()
            for (i in 1..6) moveTo(from + (to - from) * (i / 6f))
        }
        rule.waitForIdle()
        rule.onRoot().performMouseInput { release() }
        rule.waitForIdle()
        assertEquals("dropped into the bar", 3, Store.config.value.items.size)
        assertEquals(holiday().id, selected)
        tag("options").assertExists()
        rule.onNode(hasText(str(R.string.holiday_ask)) and within("needs-overlay")).assertExists()
    }

    /** An item that comes any other way (a pasted layout, a restore, the debug hook) turns nothing. */
    @Test fun anItemThatArrivesAnotherWayTurnsNothing() {
        access(false)
        page(null, *bar)
        rule.runOnIdle { Store.update { it.copy(items = it.items + item("h", HolidayItem.type)) } }
        rule.waitForIdle()
        assertNull(selected)
        tag("library").assertExists()
    }

    /**
     * A device composes the frame after the + (or a drop) with the new selection and the page's collected layout one change
     * behind: the item is in the store but not yet in what the page collected. That frame must not take the new item for
     * one that left the bar and let it go (the panel stayed on the library on a device, while Robolectric delivers the layout
     * first). Staged here: the page is told of the selection (and to turn to it, as the bar's menu does) in a frame whose
     * layout lacks the item, and the item reaches the store in that same frame, before the page's effects run.
     */
    @Test fun aSelectionTheCollectedLayoutHasNotCaughtUpWithIsNotLetGo() {
        access(false)
        Store.update { BarConfig(items = bar.toList(), position = Position.RIGHT) }
        var turn by mutableStateOf(0)
        val added = item("h", HolidayItem.type)
        var staging = true
        rule.setContent {
            CompositionLocalProvider(LocalWindowLayout provides windowLayout(1180), LocalLibraryClock provides { DECEMBER }) {
                SettingsTheme(dark = false) { BarPage(selected, onSelect = { selected = it }, turn = turn) }
            }
            // The store has the item from this frame on; what the page collected catches up only in a later one.
            if (selected == added.id) SideEffect {
                if (staging) {
                    staging = false
                    Store.update { it.copy(items = it.items + added) }
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle {
            selected = added.id
            turn = 1
        }
        rule.waitForIdle()
        assertEquals("the new item stays selected", added.id, selected)
        tag("options").assertExists()
        rule.onNode(hasText(str(R.string.holiday_ask)) and within("needs-overlay")).assertExists()

        // An item that really left (the bar's own menu took it out) is still let go.
        rule.runOnIdle { Store.update { it.copy(items = it.items.filter { i -> i.id != added.id }) } }
        rule.waitForIdle()
        assertNull(selected)
        tag("options").assertDoesNotExist()
    }

    // ---- Its options

    @Test fun theOptionsHaveThomasTricksAlwaysWithTheirHelp() {
        access(true)
        page("h", *bar, item("h", HolidayItem.type))
        assertFalse("Thomas is off", HolidayChoices.state.value.elf)
        tag("needs-overlay").assertDoesNotExist()
        val thomas = option(R.string.holiday_elf).performScrollTo()
        for ((label, help) in listOf(R.string.holiday_deer to R.string.holiday_deer_help, R.string.holiday_shovel to R.string.holiday_shovel_help,
            R.string.holiday_snowman to R.string.holiday_snowman_help)) {
            val row = option(label).performScrollTo()
            row.assertIsOn()
            rule.onNode(hasText(str(help)) and within("options")).assertExists()
            assertTrue("$label stands in under Thomas", bounds(row).left > bounds(thomas).left)
            assertTrue("$label is under Thomas", bounds(row).top > bounds(thomas).top)
        }
        option(R.string.holiday_shovel).performClick()
        rule.waitForIdle()
        assertFalse(HolidayChoices.state.value.shovel)
        option(R.string.holiday_shovel).assertIsOff()
        assertTrue(HolidayChoices.state.value.deer && HolidayChoices.state.value.snowman)
    }

    @Test fun theOptionsAskWithEverythingOffAndNotOutOfTheSeason() {
        access(false)
        page("h", *bar, item("h", HolidayItem.type))
        rule.onNode(hasText(str(R.string.holiday_ask)) and within("needs-overlay")).assertExists()
        rule.onNode(hasText(str(R.string.access_overlay_explain))).assertDoesNotExist()
    }

    /**
     * The game is hidden from 2.5.1 (docs/design/2.5/game.md): the options have no button for it and name it nowhere, in
     * the season or out of it, and nothing they show starts its window.
     */
    @Test fun theOptionsNameNoGame() {
        access(true)
        page("h", *bar, item("h", HolidayItem.type))
        tag("options").assertExists()
        option(R.string.holiday_confetti).performScrollTo()
        rule.waitForIdle()
        assertNoGame()
        HolidayItem.clock = { JUNE }
        rule.runOnIdle { selected = null }
        rule.runOnIdle { selected = "h" }
        rule.waitForIdle()
        tag("options").assertExists()
        assertNoGame()
    }

    /** Nothing on screen names the game or opens it, and its window was never asked for. */
    private fun assertNoGame() {
        rule.onNode(hasText(str(R.string.holiday_play))).assertDoesNotExist()
        rule.onNode(hasText(str(R.string.game_title), substring = true)).assertDoesNotExist()
        assertNull("no window was started", org.robolectric.Shadows.shadowOf(app).nextStartedActivity)
    }

    // ---- The bar's menu

    /**
     * The bar's menu has no line for the game, whether Thomas is on or not, in the season or out of it: the confetti is the
     * last line before the note, and nothing in it starts the game's window.
     */
    @Test fun theMenuNamesNoGame() {
        access(true)
        menu()
        val note = rule.onNode(hasText(str(R.string.holiday_note, "").substringBefore(" The season"), substring = true))
        assertTrue("the confetti comes before the note", bounds(line(R.string.holiday_confetti)).top < bounds(note).top)
        assertNoGame()
        rule.runOnIdle { HolidayChoices.update { it.copy(elf = true) } }
        rule.waitForIdle()
        line(R.string.holiday_elf).assertIsOn()
        assertNoGame()
        // Every line that takes a click: an effect's switch, a trick's, the sweep; none of them is the game's.
        val lines = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size
        assertEquals("the effects, Thomas's three tricks and nothing more", 8, lines)
        assertEquals("the bar's menu stays open", 0, Host.closed)
    }

    @Test fun theMenuNamesNoGameOutOfTheSeason() {
        access(true)
        HolidayItem.clock = { JUNE }
        menu()
        assertNoGame()
    }

    @Test fun menuLeadsWithAskWhenMissing() {
        access(false)
        menu()
        assertEquals("every effect off but the confetti, as a new item has them", HolidayChoices.State(), HolidayChoices.state.value)
        val note = rule.onNode(hasText(str(R.string.holiday_ask)))
        note.assertExists()
        val allow = rule.onNode(hasText(str(R.string.common_allow)) and hasClickAction())
        assertTrue("it leads the menu", bounds(note).top < bounds(line(R.string.holiday_bar_snow)).top)
        assertTrue(bounds(allow).top < bounds(line(R.string.holiday_bar_snow)).top)
        allow.performClick()
        rule.waitForIdle()
        assertEquals("the menu closes", 1, Host.closed)
        assertTrue("its own Allow is remembered", HolidayChoices.state.value.asked)

        access(true)
        rule.onNode(hasText(str(R.string.holiday_ask))).assertDoesNotExist()
        rule.onNode(hasText(str(R.string.common_allow))).assertDoesNotExist()
    }

    /**
     * Its own Allow pressed and not given, then the item removed while nothing shows items (so no tick has told it it
     * left), then "Display over other apps" given from Setup's row: nothing comes on, then or when the item is added
     * again. The press goes with the item at once (acts.md (c)).
     */
    @Test fun aPressGoesWithTheItem() {
        ShadowSettings.setCanDrawOverlays(false)
        Store.update { BarConfig(items = listOf(item("h", HolidayItem.type)) + bar, position = Position.RIGHT) }
        HolidayItem.onAllow(Access.OVERLAY)
        Setup.refresh(app)
        assertTrue("its own Allow is remembered", HolidayChoices.state.value.asked)
        Store.update { it.copy(items = it.items.filter { i -> i.type != HolidayItem.type }) }
        assertFalse("the press goes with the item", HolidayChoices.state.value.asked)
        ShadowSettings.setCanDrawOverlays(true)
        Setup.refresh(app)
        assertTrue(Access.OVERLAY in Setup.state.value.access)
        assertEquals("given from Setup's row: nothing on", HolidayChoices.State(), HolidayChoices.state.value)
        Store.update { it.copy(items = it.items + item("h2", HolidayItem.type)) }
        Setup.refresh(app)
        assertEquals("added again: still nothing on", HolidayChoices.State(), HolidayChoices.state.value)
    }

    /**
     * An Undo that brings Holiday cheer back brings its Allow back as it was when the item left (2.5.1): a removal from
     * the options, then its Undo (the slip's, Ctrl+Z: both are [Undo.undo]), and "Display over other apps" given from
     * Setup's row switches the main effects on, with no second press.
     */
    @Test fun anUndoBringsThePressBack() {
        ShadowSettings.setCanDrawOverlays(false)
        Store.update { BarConfig(items = listOf(item("h", HolidayItem.type)) + bar, position = Position.RIGHT) }
        HolidayItem.onAllow(Access.OVERLAY)
        assertTrue(Undo.change(removed = "h") { it.without("h") })
        assertFalse("the press goes with the item", HolidayChoices.state.value.asked)
        assertTrue(Undo.undo())
        assertTrue("back with the item", Store.config.value.items.any { it.id == "h" })
        assertTrue("and its press with it", HolidayChoices.state.value.asked)
        ShadowSettings.setCanDrawOverlays(true)
        Setup.refresh(app)
        assertTrue("given: snow down the sides", HolidayChoices.state.value.sides)
        assertTrue("and Thomas", HolidayChoices.state.value.elf)
        assertFalse(HolidayChoices.state.value.asked)
    }

    /** The same for a removed area's Undo, which brings every item of the area back, Holiday cheer among them. */
    @Test fun aRemovedAreasUndoBringsThePressBack() {
        Store.update { BarConfig(items = listOf(ItemConfig("h", HolidayItem.type, area = Position.LEFT)) + bar, position = Position.RIGHT) }
        HolidayItem.onAllow(Access.OVERLAY)
        assertTrue(Undo.change(area = Position.LEFT) { it.withoutArea(Position.LEFT) })
        assertFalse(HolidayChoices.state.value.asked)
        assertTrue(Undo.undo())
        assertTrue(Store.config.value.items.any { it.id == "h" })
        assertTrue(HolidayChoices.state.value.asked)
    }

    /**
     * Only what the item had when it left comes back: a press that was never made isn't made by an Undo, and a removal
     * that is not undone (the next change, or the window closed) still forgets the press for good.
     */
    @Test fun anUndoBringsBackOnlyWhatWasThere() {
        Store.update { BarConfig(items = listOf(item("h", HolidayItem.type)) + bar, position = Position.RIGHT) }
        assertFalse(HolidayChoices.state.value.asked)
        assertTrue(Undo.change(removed = "h") { it.without("h") })
        assertTrue(Undo.undo())
        assertFalse("no press, none brought back", HolidayChoices.state.value.asked)

        HolidayItem.onAllow(Access.OVERLAY)
        assertTrue(Undo.change(removed = "h") { it.without("h") })
        // A next change: the removal can be undone no more.
        assertTrue(Undo.change { it.hide("a") })
        assertTrue(Undo.undo())
        assertFalse("the removal stands", Store.config.value.items.any { it.id == "h" })
        assertFalse(HolidayChoices.state.value.asked)

        // Added again with the library's +, then that undone: the press, made on the new item, goes with it.
        val before = Store.config.value
        val id = Store.addFresh(HolidayItem)
        assertTrue(Undo.note(before, added = id))
        HolidayItem.onAllow(Access.OVERLAY)
        assertTrue(Undo.undo())
        assertFalse(Store.config.value.items.any { it.type == HolidayItem.type })
        assertFalse("the press goes with the item the Undo took out", HolidayChoices.state.value.asked)

        // An Undo that doesn't bring the item back (it never left) leaves a press as it is.
        Store.update { it.copy(items = it.items + item("h", HolidayItem.type)) }
        HolidayItem.onAllow(Access.OVERLAY)
        assertTrue(Undo.change { it.hide("a") })
        assertTrue(Undo.undo())
        assertTrue(HolidayChoices.state.value.asked)
    }

    /**
     * A press still remembered with no Holiday cheer in the layout switches nothing on when Setup reads the access again:
     * only the item's own effects layer and the item itself, both there only with the item, act on it.
     */
    @Test fun setupWithoutTheItemSwitchesNothingOn() {
        Store.update { BarConfig(items = bar.toList(), position = Position.RIGHT) }
        HolidayChoices.update { it.copy(asked = true) }
        ShadowSettings.setCanDrawOverlays(true)
        Setup.refresh(app)
        assertTrue(Access.OVERLAY in Setup.state.value.access)
        assertFalse(HolidayChoices.state.value.sides)
        assertFalse(HolidayChoices.state.value.elf)
    }

    @Test fun tricksShowUnderThomasWhileOn() {
        access(true)
        menu()
        val tricks = listOf(R.string.holiday_deer, R.string.holiday_shovel, R.string.holiday_snowman)
        for (t in tricks) rule.onNode(hasText(str(t))).assertDoesNotExist()
        rule.runOnIdle { HolidayChoices.update { it.copy(elf = true) } }
        rule.waitForIdle()
        val thomas = bounds(line(R.string.holiday_elf))
        var above = thomas.top
        for (t in tricks) {
            line(t).assertIsOn()
            val b = bounds(line(t))
            assertTrue("${str(t)} stands in under Thomas", b.left > thomas.left)
            assertTrue("${str(t)} in its order under him", b.top > above)
            above = b.top
        }
        // The menu lines have no help.
        rule.onNode(hasText(str(R.string.holiday_deer_help))).assertDoesNotExist()
        line(R.string.holiday_deer).performClick()
        rule.waitForIdle()
        assertFalse(HolidayChoices.state.value.deer)
        line(R.string.holiday_deer).assertIsOff()
    }

    @Test fun goingHomeDetail() {
        access(true)
        rule.runOnIdle { HolidayChoices.update { it.copy(elf = true) } }
        menu()
        val going = str(R.string.holiday_elf_going)
        rule.onNode(hasText(going, substring = true)).assertDoesNotExist()
        rule.runOnIdle { HolidayRun.going(true) }
        rule.waitForIdle()
        rule.onNode(hasText(going, substring = true) and isToggleable()).assertExists()
        line(R.string.holiday_elf).assertIsOn()
        // Sent home from the menu: unticked, and Santa is still on his way.
        rule.runOnIdle { HolidayChoices.update { it.copy(elf = false) } }
        rule.waitForIdle()
        rule.onNode(hasText(going, substring = true) and isToggleable()).assertExists()
        rule.runOnIdle { HolidayRun.going(false) }
        rule.waitForIdle()
        rule.onNode(hasText(going, substring = true)).assertDoesNotExist()
    }
}
