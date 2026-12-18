package com.meridian11.books.bentobar.compose.game

import android.app.Application
import android.view.InputEvent
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.meridian11.books.bentobar.game.GameActivity
import com.meridian11.books.bentobar.game.GameProgress
import com.meridian11.books.bentobar.game.Job
import com.meridian11.books.bentobar.game.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The game's keys as the system delivers them (game.md, "Controls"): every press acts once, on the first press, whatever
 * has the focus and whatever the input mode. Here the window opens in touch mode, as after a tap or a click that came
 * as one, and every event goes through the window's input stages ([WindowInput]).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w1280dp-h900dp-mdpi")
class GameKeysTest {
    @get:Rule(order = 0) val touch = object : ExternalResource() {
        override fun before() = InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<GameActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val activity get() = rule.activity
    private val session get() = rule.activity.session
    private val inTouchMode get() = activity.window.decorView.isInTouchMode

    @Before fun nothingFinished() {
        rule.runOnUiThread {
            app.noBackupFilesDir.resolve("game.json").delete()
            GameProgress.init(app.noBackupFilesDir)
        }
        rule.waitForIdle()
    }

    private fun send(events: List<InputEvent>) {
        for (e in events) {
            rule.runOnUiThread { WindowInput.send(activity, e) }
            rule.waitForIdle()
        }
    }

    private fun press(code: Int) = send(WindowInput.key(code))

    /** A finger's tap on the level, near its top left: the sky, where nobody is. */
    private fun tapLevel() {
        val r = rule.onNodeWithTag("game-level").fetchSemanticsNode().boundsInWindow
        send(WindowInput.tap(r.left + r.width * 0.1f, r.top + r.height * 0.1f))
    }

    @Test fun firstSpaceFromTouchModeStartsTheRound() {
        assertTrue("the window opens in touch mode", inTouchMode)
        assertEquals(Phase.INTRO, session.phase)
        press(KeyEvent.KEYCODE_SPACE)
        assertFalse("the key left touch mode", inTouchMode)
        assertEquals("the first Space started the round", Phase.PLAY, session.phase)
        assertFalse(session.paused)
        rule.onNodeWithTag("card:start").assertDoesNotExist()
    }

    @Test fun firstDigitFromTouchModeChoosesTheJob() {
        press(KeyEvent.KEYCODE_2)
        assertEquals(Job.GLIDE, session.job)
    }

    @Test fun withStartFocusedOneSpaceTogglesOnce() {
        // The controls are still reached with Tab: the first one is the header's Start.
        press(KeyEvent.KEYCODE_TAB)
        assertFalse(inTouchMode)
        rule.onNodeWithTag("tool:play").assertIsFocused()
        press(KeyEvent.KEYCODE_SPACE)
        assertEquals(Phase.PLAY, session.phase)
        assertFalse("started, and not paused by the focused Start as well", session.paused)
        press(KeyEvent.KEYCODE_SPACE)
        assertTrue("one press pauses", session.paused)
        press(KeyEvent.KEYCODE_SPACE)
        assertFalse("one press goes on", session.paused)
        // Enter is the focused control's: it presses the button under the keyboard (here Start's place, now Pause).
        press(KeyEvent.KEYCODE_ENTER)
        assertTrue(session.paused)
    }

    @Test fun aSpaceAfterATapActsAtOnce() {
        rule.runOnUiThread { session.start() }
        rule.waitForIdle()
        press(KeyEvent.KEYCODE_TAB)
        rule.onNodeWithTag("tool:play").requestFocus()
        rule.onNodeWithTag("tool:play").assertIsFocused()
        tapLevel()
        assertTrue("a tap puts the window in touch mode", inTouchMode)
        press(KeyEvent.KEYCODE_SPACE)
        assertTrue("the first Space after the tap paused", session.paused)
        press(KeyEvent.KEYCODE_SPACE)
        assertFalse(session.paused)
        tapLevel()
        press(KeyEvent.KEYCODE_F)
        assertTrue("the first F after a tap", session.fast)
    }
}
