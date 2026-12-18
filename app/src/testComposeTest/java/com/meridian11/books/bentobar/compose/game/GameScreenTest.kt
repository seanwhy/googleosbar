package com.meridian11.books.bentobar.compose.game

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.game.Act
import com.meridian11.books.bentobar.game.Elf
import com.meridian11.books.bentobar.game.GameActivity
import com.meridian11.books.bentobar.game.GameProgress
import com.meridian11.books.bentobar.game.GameRules
import com.meridian11.books.bentobar.game.GameSession
import com.meridian11.books.bentobar.game.JobBarRules
import com.meridian11.books.bentobar.game.Job
import com.meridian11.books.bentobar.game.Levels
import com.meridian11.books.bentobar.game.Outcome
import com.meridian11.books.bentobar.game.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.min

/**
 * "To the sleigh", the game's window (docs/design/2.5/game.md, "Controls" and "The window"): the start card, the keys,
 * pause on focus loss, a click that gives an elf its job, the end cards, the level list with its ticks, the second press
 * that ends a round, and no text cut off from the window's least width up, at the standard text size and at twice it.
 * The rules run in whole steps here ([com.meridian11.books.bentobar.game.GameSession.run]): the frame loop is the
 * window's, and a test steps what it needs.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w1280dp-h900dp-mdpi")
class GameScreenTest {
    /** The window opens out of touch mode, as after a key: its controls take the keyboard's focus as on a desktop. */
    @get:Rule(order = 0) val keyboard = object : ExternalResource() {
        override fun before() = InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        override fun after() = InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<GameActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val activity get() = rule.activity
    private val session get() = rule.activity.session

    @Before fun nothingFinished() {
        rule.runOnUiThread {
            app.noBackupFilesDir.resolve("game.json").delete()
            GameProgress.init(app.noBackupFilesDir)
        }
        rule.waitForIdle()
    }

    private fun str(id: Int, vararg args: Any) = app.getString(id, *args)
    private fun plural(id: Int, n: Int, vararg args: Any) = app.resources.getQuantityString(id, n, *args)
    private fun tag(tag: String) = rule.onNodeWithTag(tag)
    private fun within(tag: String) = hasAnyAncestor(hasTestTag(tag))
    private fun press(tag: String) { tag(tag).performClick(); rule.waitForIdle() }

    /** A key pressed and let go, handed to the window as its views would get it: whether the window took the press. */
    private fun key(code: Int, meta: Int = 0): Boolean {
        var taken = false
        rule.runOnUiThread {
            taken = activity.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, meta))
            activity.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_UP, code, 0, meta))
        }
        rule.waitForIdle()
        return taken
    }

    /** A key as the system sends it, through the window's input stages ([WindowInput]), to whatever has the focus. */
    private fun typed(code: Int) {
        for (e in WindowInput.key(code)) {
            rule.runOnUiThread { WindowInput.send(activity, e) }
            rule.waitForIdle()
        }
    }

    private fun steps(n: Int) { rule.runOnUiThread { session.run(n) }; rule.waitForIdle() }

    private fun stepUntil(limit: Int = 3000, done: () -> Boolean) {
        rule.runOnUiThread { var n = 0; while (!done() && n < limit) { session.run(1); n++ } }
        rule.waitForIdle()
        assertTrue("reached within $limit steps", done())
    }

    private fun thomas(): Elf = session.round.elves[0]

    /** Level 1's moment for Dig: Thomas walking on the snowy ledge (Task 2's script: step 63). */
    private fun onLedge() = session.round.elves.firstOrNull()?.let { it.act == Act.WALK && it.y == 51 && it.x > 30 && it.x < 90 } == true

    /** A mouse click on the level at the middle of [e]'s body, in cells. */
    private fun clickElf(e: Elf) = clickCell(e.x + 0.5f, e.y + 1 - GameRules.ELF_H / 2f)

    private fun clickCell(cx: Float, cy: Float) {
        val node = tag("game-level").fetchSemanticsNode()
        val w = node.size.width.toFloat()
        val h = node.size.height.toFloat()
        val cs = min(w / GameRules.W, h / GameRules.H)
        val at = Offset((w - cs * GameRules.W) / 2 + cx * cs, (h - cs * GameRules.H) / 2 + cy * cs)
        tag("game-level").performMouseInput { click(at) }
        rule.waitForIdle()
    }

    /**
     * Every text on screen that its place cuts off: a line lost to a height that doesn't grow, a line that ends in an
     * ellipsis, or a line longer than its text is wide (as `WindowPicturesTest` has it).
     */
    private fun cutOff(): List<String> =
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            results.firstOrNull()?.takeIf { r -> r.didOverflowHeight || (0 until r.lineCount).any { r.getLineRight(it) - r.getLineLeft(it) > r.size.width + 1f } }
                ?.layoutInput?.text?.text
        }

    @Test fun startCardShowsLevelGoalAndTip() {
        assertEquals("the caption shows the title", str(R.string.game_title), activity.title.toString())
        assertEquals(Phase.INTRO, session.phase)
        val card = within("card:start")
        for (text in listOf(str(R.string.game_level_of, 1, Levels.all.size), str(R.string.game_level_1), str(R.string.game_goal, 6, 10), str(R.string.game_tip_1),
            str(R.string.game_job_chip, str(R.string.game_job_dig), 3)))
            rule.onNode(hasText(text) and card).assertIsDisplayed()
        // The jobs the level gives, and no other.
        rule.onNode(hasText(str(R.string.game_job_chip, str(R.string.game_job_climb), 0)) and card).assertDoesNotExist()
        rule.onNode(hasText(str(R.string.game_all_levels)) and hasClickAction() and card).assertExists()
        // The header says the same level, and nobody home yet.
        rule.onNode(hasText(str(R.string.game_level_1)) and within("header")).assertIsDisplayed()
        rule.onNode(hasText(str(R.string.game_home_line, 0, 10, 6))).assertIsDisplayed()
        // Dig is the level's job, and chosen; the others say there are none.
        tag("job:DIG").assertIsSelected()
        tag("job:DIG").assert(hasText(plural(R.plurals.game_job_left, 3, 3)))
        tag("job:CLIMB").assert(hasText(str(R.string.game_job_none)))
        // Start starts.
        rule.onNode(hasText(str(R.string.game_start)) and hasClickAction() and card).performClick()
        rule.waitForIdle()
        assertEquals(Phase.PLAY, session.phase)
        tag("card:start").assertDoesNotExist()
    }

    @Test fun keysChooseJobs1To5() {
        for ((i, job) in Job.entries.withIndex()) {
            assertTrue("key ${i + 1}", key(KeyEvent.KEYCODE_1 + i))
            assertEquals(job, session.job)
            tag("job:${job.name}").assertIsSelected()
            for (other in Job.entries - job) tag("job:${other.name}").assertIsNotSelected()
        }
        // With Ctrl held a digit is the system's, not the game's.
        key(KeyEvent.KEYCODE_2, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
        assertEquals(Job.DIG, session.job)
        // While a control has the keyboard the keys are still the game's.
        tag("tool:levels").requestFocus()
        tag("tool:levels").assertIsFocused()
        typed(KeyEvent.KEYCODE_3)
        assertEquals(Job.STOP, session.job)
        // The system's list of shortcuts names them, under the game's title, and the window takes every press it lists.
        val groups = mutableListOf<KeyboardShortcutGroup>()
        rule.runOnUiThread { activity.onProvideKeyboardShortcuts(groups, null, 0) }
        val group = groups.single { it.label == str(R.string.game_shortcuts) }
        val listed = group.items.associate { it.keycode to it.label.toString() }
        assertEquals(str(R.string.game_job_climb), listed[KeyEvent.KEYCODE_1])
        assertEquals(str(R.string.game_job_glide), listed[KeyEvent.KEYCODE_2])
        assertEquals(str(R.string.game_job_stop), listed[KeyEvent.KEYCODE_3])
        assertEquals(str(R.string.game_job_build), listed[KeyEvent.KEYCODE_4])
        assertEquals(str(R.string.game_job_dig), listed[KeyEvent.KEYCODE_5])
        assertEquals(str(R.string.game_start), listed[KeyEvent.KEYCODE_SPACE])
        assertEquals(str(R.string.game_faster), listed[KeyEvent.KEYCODE_F])
        assertEquals(str(R.string.game_restart), listed[KeyEvent.KEYCODE_R])
        assertTrue("Esc is listed only while the level list is open", KeyEvent.KEYCODE_ESCAPE !in listed)
        for (item in group.items) assertEquals("modifiers of ${item.label}", 0, item.modifiers)
        for (code in listOf(KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_F)) assertTrue(key(code))
        assertFalse(session.fast)
    }

    @Test fun spaceStartsAndPauses() {
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        assertEquals(Phase.PLAY, session.phase)
        assertFalse(session.paused)
        tag("card:start").assertDoesNotExist()
        tag("tool:play").assert(hasText(str(R.string.game_pause)))
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        assertTrue(session.paused)
        rule.onNode(hasText(str(R.string.game_note_paused)) and within("note")).assertIsDisplayed()
        tag("tool:play").assert(hasText(str(R.string.game_go_on)))
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        assertFalse(session.paused)
        tag("note").assertDoesNotExist()
        // Space while a control has the keyboard pauses and goes on, and never presses that control.
        tag("tool:levels").requestFocus()
        typed(KeyEvent.KEYCODE_SPACE)
        assertTrue(session.paused)
        assertFalse("the focused Levels was not pressed", session.picker)
        typed(KeyEvent.KEYCODE_SPACE)
        assertFalse(session.paused)
        assertFalse(session.picker)
        // Enter presses it.
        typed(KeyEvent.KEYCODE_ENTER)
        assertTrue(session.picker)
        // F turns Faster on and off, and the button shows it.
        assertTrue(key(KeyEvent.KEYCODE_ESCAPE))
        assertFalse(session.picker)
        assertTrue(key(KeyEvent.KEYCODE_F))
        assertTrue(session.fast)
        tag("tool:fast").assertIsSelected()
        assertTrue(key(KeyEvent.KEYCODE_F))
        tag("tool:fast").assertIsNotSelected()
    }

    @Test fun rRestarts() {
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        steps(200)
        val first = session.round
        assertEquals(200, first.step)
        assertTrue(first.released > 0)
        assertTrue(key(KeyEvent.KEYCODE_R))
        assertNotSame(first, session.round)
        assertEquals(0, session.round.step)
        assertEquals(0, session.round.released)
        assertEquals(Phase.PLAY, session.phase)
        assertFalse(session.paused)
        // From the end card too: the same level, from the start.
        tag("end-round").performClick(); tag("end-round").performClick()
        rule.waitForIdle()
        assertEquals(Phase.OVER, session.phase)
        assertTrue(key(KeyEvent.KEYCODE_R))
        assertEquals(Phase.PLAY, session.phase)
        assertEquals(Outcome.RUNNING, session.round.outcome)
        tag("card:end").assertDoesNotExist()
    }

    @Test fun focusLossPauses() {
        // Before a start there is nothing to pause.
        rule.runOnUiThread { activity.onWindowFocusChanged(false); activity.onWindowFocusChanged(true) }
        rule.waitForIdle()
        assertEquals(Phase.INTRO, session.phase)
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        assertFalse(session.paused)
        rule.runOnUiThread { activity.onWindowFocusChanged(false) }
        rule.waitForIdle()
        assertTrue(session.paused)
        rule.onNode(hasText(str(R.string.game_note_paused)) and within("note")).assertIsDisplayed()
        // The focus back goes on with nothing: only Space or Go on does.
        rule.runOnUiThread { activity.onWindowFocusChanged(true) }
        rule.mainClock.advanceTimeBy(5_000)
        rule.waitForIdle()
        assertTrue(session.paused)
        rule.onNode(hasText(str(R.string.game_go_on)) and hasClickAction() and within("note")).performClick()
        rule.waitForIdle()
        assertFalse(session.paused)
        tag("note").assertDoesNotExist()
    }

    /** Frames run the rules at 30 steps a second, three times as many with Faster, and none once the window lost its focus. */
    @Test fun framesStepWhileRunningAndFocused() {
        rule.mainClock.autoAdvance = false
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        rule.mainClock.advanceTimeBy(1_000)
        val second = session.round.step
        assertTrue("about 30 steps in a second: $second", second in 27..31)
        assertTrue(key(KeyEvent.KEYCODE_F))
        rule.mainClock.advanceTimeBy(1_000)
        val fast = session.round.step - second
        assertTrue("about 90 steps in a second with Faster: $fast", fast in 85..91)
        rule.runOnUiThread { activity.onWindowFocusChanged(false) }
        rule.mainClock.advanceTimeBy(1_000)
        val held = session.round.step
        rule.runOnUiThread { activity.onWindowFocusChanged(true) }
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals("paused, and not going on by itself", held, session.round.step)
        assertTrue(session.paused)
        rule.mainClock.autoAdvance = true
    }

    @Test fun clickOnElfGivesTheJob() {
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        stepUntil { onLedge() }
        // Paused: jobs can still be given.
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        assertTrue(session.paused)
        assertEquals(Job.DIG, session.job)
        clickElf(thomas())
        assertEquals("one Dig taken", 2, session.round.left(Job.DIG))
        assertEquals(Act.DIG, thomas().act)
        tag("job:DIG").assert(hasText(plural(R.plurals.game_job_left, 2, 2)))
        // Where nobody is, nothing.
        clickCell(150f, 10f)
        assertEquals(2, session.round.left(Job.DIG))
        tag("hint").assertDoesNotExist()
        // An elf that can't take the job says why, under the level, for two seconds.
        clickElf(thomas())
        assertEquals(2, session.round.left(Job.DIG))
        tag("hint").assertIsDisplayed().assert(hasText(str(R.string.game_hint_digging)))
        rule.mainClock.advanceTimeBy(2_100)
        rule.waitForIdle()
        tag("hint").assertDoesNotExist()
        // A job the level doesn't give.
        assertTrue(key(KeyEvent.KEYCODE_3))
        clickElf(thomas())
        tag("hint").assertIsDisplayed().assert(hasText(str(R.string.game_hint_none, str(R.string.game_job_stop))))
        assertEquals(Act.DIG, thomas().act)
    }

    @Test fun wonCardAfterScriptedLevel1() {
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        // Level 1's script: Dig on the first elf that walks on the snowy ledge (Thomas, at step 63).
        stepUntil { onLedge() }
        assertEquals(63, session.round.step)
        clickElf(thomas())
        assertEquals(Act.DIG, thomas().act)
        stepUntil { session.phase == Phase.OVER }
        assertEquals(Outcome.WON, session.round.outcome)
        assertEquals(10, session.round.home)
        val card = within("card:end")
        rule.onNode(hasText(str(R.string.game_done, 1)) and card).assertIsDisplayed()
        rule.onNode(hasText(plural(R.plurals.game_won_thomas, 9, 9)) and card).assertIsDisplayed()
        rule.onNode(hasText(str(R.string.game_won_needed, 6)) and card).assertIsDisplayed()
        rule.onNode(hasText(str(R.string.game_play_again)) and hasClickAction() and card).assertExists()
        rule.onNode(hasText(str(R.string.game_all_levels)) and hasClickAction() and card).assertExists()
        assertEquals("the level's tick is kept", setOf(0), GameProgress.done.value)
        rule.onNode(hasText(str(R.string.game_home_line, 10, 10, 6))).assertIsDisplayed()
        // Next level: level 2's start card.
        rule.onNode(hasText(str(R.string.game_next_level)) and hasClickAction() and card).performClick()
        rule.waitForIdle()
        assertEquals(1, session.index)
        assertEquals(Phase.INTRO, session.phase)
        rule.onNode(hasText(str(R.string.game_level_of, 2, Levels.all.size)) and within("card:start")).assertIsDisplayed()
        rule.onNode(hasText(str(R.string.game_level_2)) and within("card:start")).assertIsDisplayed()
        assertEquals("level 2 has Build only, and chooses it", Job.BUILD, session.job)
    }

    @Test fun levelListTicksDone() {
        press("tool:levels")
        assertTrue(session.picker)
        rule.onNode(hasText(str(R.string.game_choose_level)) and within("levels")).assertIsDisplayed()
        rule.onNode(hasText(str(R.string.game_levels_open)) and within("levels")).assertIsDisplayed()
        for (i in Levels.all.indices) rule.onNode(hasContentDescription(str(R.string.game_done, i + 1)) and within("tile:$i"), useUnmergedTree = true).assertDoesNotExist()
        rule.runOnUiThread { GameProgress.finished(0); GameProgress.finished(2) }
        rule.waitForIdle()
        rule.onNode(hasText(str(R.string.game_levels_done, 2, Levels.all.size)) and within("levels")).assertIsDisplayed()
        for (i in Levels.all.indices) {
            val tick = rule.onNode(hasContentDescription(str(R.string.game_done, i + 1)) and within("tile:$i"), useUnmergedTree = true)
            if (i == 0 || i == 2) tick.assertExists() else tick.assertDoesNotExist()
            tag("tile:$i").assert(hasText(str(Levels.all[i].nameRes)))
            tag("tile:$i").assert(hasText(str(R.string.game_tile_need, Levels.all[i].need, Levels.all[i].elves)))
        }
        tag("tile:0").assertIsSelected()
        tag("tile:1").assertIsNotSelected()
        // Esc closes it, and lists itself only while it is open.
        val groups = mutableListOf<KeyboardShortcutGroup>()
        rule.runOnUiThread { activity.onProvideKeyboardShortcuts(groups, null, 0) }
        assertEquals(str(R.string.game_back), groups.single().items.single { it.keycode == KeyEvent.KEYCODE_ESCAPE }.label.toString())
        assertTrue(key(KeyEvent.KEYCODE_ESCAPE))
        assertFalse(session.picker)
        tag("levels").assertDoesNotExist()
        // A tile opens its level's start card.
        press("tool:levels")
        tag("tile:4").performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(session.picker)
        assertEquals(4, session.index)
        rule.onNode(hasText(str(R.string.game_level_5)) and within("card:start")).assertIsDisplayed()
    }

    @Test fun endRoundNeedsSecondPressWithin3s() {
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        tag("end-round").assert(hasText(str(R.string.game_end_round)))
        press("end-round")
        assertEquals(Phase.PLAY, session.phase)
        tag("end-round").assert(hasText(str(R.string.game_end_round_again)))
        press("end-round")
        assertEquals(Phase.OVER, session.phase)
        assertTrue(session.round.early)
        val card = within("card:end")
        rule.onNode(hasText(str(R.string.game_level, 1)) and card).assertIsDisplayed()
        rule.onNode(hasText(str(R.string.game_lost_none)) and card).assertIsDisplayed()
        rule.onNode(hasText(str(R.string.game_lost_needs, 6)) and card).assertIsDisplayed()
        rule.onNode(hasText(str(R.string.game_try_again)) and hasClickAction() and card).performClick()
        rule.waitForIdle()
        assertEquals(Phase.PLAY, session.phase)
        // A first press that waits more than three seconds is forgotten: the next is a first press again.
        press("end-round")
        tag("end-round").assert(hasText(str(R.string.game_end_round_again)))
        rule.mainClock.advanceTimeBy(3_100)
        rule.waitForIdle()
        tag("end-round").assert(hasText(str(R.string.game_end_round)))
        press("end-round")
        assertEquals(Phase.PLAY, session.phase)
        tag("end-round").assert(hasText(str(R.string.game_end_round_again)))
    }

    @Test @Config(qualifiers = "w640dp-h520dp-mdpi", fontScale = 2f)
    fun noTextCutAt640And1180AtDoubleText() {
        everyCard("640 at 2x", COUNTS_BARE)
        // Narrow: the job buttons show their disc and count, with the name in what they say.
        tag("job:CLIMB").assert(!hasText(str(R.string.game_job_climb)))
        tag("job:CLIMB").assertContentDescriptionContains(str(R.string.game_job_climb), substring = true)
        RuntimeEnvironment.setQualifiers("w1180dp-h860dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        everyCard("1180 at 2x", STACKED_WORDS)
    }

    @Test @Config(qualifiers = "w760dp-h560dp-mdpi", fontScale = 2f)
    fun noTextCutAt760AtDoubleText() = everyCard("760 at 2x", STACKED_BARE)

    @Test @Config(qualifiers = "w900dp-h600dp-mdpi", fontScale = 2f)
    fun noTextCutAt900AtDoubleText() = everyCard("900 at 2x", STACKED_BARE)

    /**
     * At the standard text size, from the window's least width up to where the job bar has room for everything: the job
     * buttons take the form their room holds (docs/design/2.5/game.md, "Job bar"), so nothing is cut, and each still says
     * how many of its job are left, with its name in what it says. From the least width they show their names (2.5.1):
     * under the disc, with the end button's symbol alone at 640 and its words from 760.
     */
    @Test @Config(qualifiers = "w640dp-h520dp-mdpi")
    fun noTextCutAt640() = everyCard("640", STACKED_BARE)

    @Test @Config(qualifiers = "w760dp-h560dp-mdpi")
    fun noTextCutAt760() = everyCard("760", STACKED_WORDS)

    @Test @Config(qualifiers = "w900dp-h600dp-mdpi")
    fun noTextCutAt900() = everyCard("900", STACKED_WORDS)

    /** With the room for it, the job buttons show their names and keycaps, and the end button its words, also pressed once. */
    @Test fun namesAndKeycapsWhereTheyFit() {
        assertEquals("1280: level 1's start", emptyList<String>(), cutOff())
        assertEquals("1280", "KEYCAPS beside the words", shownForm())
        tag("job:CLIMB").assert(hasText(str(R.string.game_job_climb)))
        tag("job:CLIMB").assert(hasText(str(R.string.game_job_none)))
        tag("job:CLIMB").assert(hasText("1"))
        tag("end-round").assert(hasText(str(R.string.game_end_round)))
        picture("1280-level1")
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        press("end-round")
        tag("end-round").assert(hasText(str(R.string.game_end_round_again)))
        tag("job:DIG").assert(hasText(str(R.string.game_job_dig)))
        tag("job:DIG").assert(hasText("5"))
        assertEquals("1280: pressed once", emptyList<String>(), cutOff())
        picture("1280-pressed")
    }

    private companion object {
        const val STACKED_WORDS = "STACKED beside the words"
        const val STACKED_BARE = "STACKED beside the symbol"
        const val COUNTS_BARE = "COUNTS beside the symbol"
    }

    /** With `BENTOBAR_PICTURES=<directory>`, the window as drawn, to look at beside the design; else nothing. */
    private fun picture(name: String) {
        val dir = System.getenv("BENTOBAR_PICTURES")?.takeIf { it.isNotBlank() } ?: return
        rule.waitForIdle()
        val view = activity.window.decorView
        val bitmap = rule.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        File(dir).mkdirs()
        File(dir, "game-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * Each job button says how many of its job are left, on screen, and its name in what it says; in a form with names,
     * its name on screen too.
     */
    private fun jobsSay(width: String, form: String) {
        for (job in Job.entries) {
            val n = session.round.left(job)
            val count = if (n <= 0) str(R.string.game_job_none) else plural(R.plurals.game_job_left, n, n)
            val name = str(GameSession.nameOf(job))
            tag("job:${job.name}").assert(hasText(count), { "$width, level ${session.index + 1}: ${job.name} shows $count" })
            tag("job:${job.name}").assertContentDescriptionContains(name, substring = true)
            if (!form.startsWith("COUNTS")) tag("job:${job.name}").assert(hasText(name), { "$width: ${job.name} shows its name" })
        }
    }

    /**
     * The job bar's form as the screen shows it: the job buttons' (KEYCAPS, NAMES beside the disc, STACKED under it, or
     * COUNTS alone), and whether the end button shows its words beside its symbol or the symbol alone.
     */
    private fun shownForm(): String {
        val button = tag("job:CLIMB").fetchSemanticsNode().boundsInRoot
        fun inButton(text: String) = rule.onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag("job:CLIMB")), useUnmergedTree = true)
            .fetchSemanticsNodes().firstOrNull()?.boundsInRoot
        val name = inButton(str(R.string.game_job_climb))
        val disc = with(rule.density) { JobBarRules.DISC.dp.toPx() }
        val jobs = when {
            name == null -> "COUNTS"
            inButton("1") != null -> "KEYCAPS"
            name.top - button.top >= disc -> "STACKED"
            else -> "NAMES"
        }
        val end = rule.onAllNodes(hasTestTag("end-round") and (hasText(str(R.string.game_end_round)) or hasText(str(R.string.game_end_round_again))))
            .fetchSemanticsNodes().isNotEmpty()
        return "$jobs beside the ${if (end) "words" else "symbol"}"
    }

    /**
     * Level 1's start (four jobs with none here), then level 8's: its start card, the level list, the game paused, the
     * end button pressed once, and an end card: nothing cut off in any of them, and the job bar in [form] throughout.
     */
    private fun everyCard(width: String, form: String) {
        rule.runOnUiThread { session.goLevel(0) }
        rule.waitForIdle()
        tag("card:start").assertExists()
        assertEquals("$width: level 1's start", emptyList<String>(), cutOff())
        assertEquals("$width: the job bar's form", form, shownForm())
        jobsSay(width, form)
        picture("$width-level1")
        rule.runOnUiThread { session.goLevel(7) }
        rule.waitForIdle()
        tag("card:start").assertExists()
        assertEquals("$width: start card", emptyList<String>(), cutOff())
        jobsSay(width, form)
        press("tool:levels")
        rule.runOnUiThread { GameProgress.finished(1) }
        rule.waitForIdle()
        assertEquals("$width: level list", emptyList<String>(), cutOff())
        assertTrue(key(KeyEvent.KEYCODE_ESCAPE))
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        steps(400)
        assertTrue(key(KeyEvent.KEYCODE_SPACE))
        tag("note").assertExists()
        assertEquals("$width: paused", emptyList<String>(), cutOff())
        jobsSay(width, form)
        picture("$width-paused")
        tag("end-round").performClick()
        rule.waitForIdle()
        tag("end-round").assert(hasText(str(R.string.game_end_round_again)) or hasContentDescription(str(R.string.game_end_round_again)))
        assertEquals("$width: pressed once", emptyList<String>(), cutOff())
        assertEquals("$width: the job bar's form, pressed once", form, shownForm())
        picture("$width-pressed")
        tag("end-round").performClick()
        rule.waitForIdle()
        tag("card:end").assertExists()
        assertEquals("$width: end card", emptyList<String>(), cutOff())
    }
}
