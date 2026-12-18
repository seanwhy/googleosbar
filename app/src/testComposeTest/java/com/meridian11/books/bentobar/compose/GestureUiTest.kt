package com.meridian11.books.bentobar.compose

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.MenuSurface
import com.meridian11.books.bentobar.gesture.GestureBackend
import com.meridian11.books.bentobar.gesture.GestureConfig
import com.meridian11.books.bentobar.gesture.GestureController
import com.meridian11.books.bentobar.gesture.GesturePopupMenu
import com.meridian11.books.bentobar.gesture.GestureSettingsSection
import com.meridian11.books.bentobar.gesture.GestureStatus
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.ui.SettingsTheme
import org.junit.After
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w1180dp-h1900dp-mdpi")
class GestureUiTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private lateinit var beforeConfig: GestureConfig
    private lateinit var beforeStatus: GestureStatus

    private object DummyHost : MenuHost {
        override fun close() {}
        override fun openItemSettings(id: String) {}
        override fun afterClose(action: () -> Unit) { action() }
    }

    @Before
    fun setUp() {
        Env.init(app)
        beforeConfig = GestureController.config.value
        beforeStatus = GestureController.status.value
        GestureController.setStateForTest(GestureConfig(), GestureStatus())
    }

    @After
    fun tearDown() {
        GestureController.setStateForTest(beforeConfig, beforeStatus)
    }

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test
    fun lookSettingsToggleEnableAndSwitchBackend() {
        GestureController.setStateForTest(
            GestureConfig(enabled = false, backend = GestureBackend.UINPUT),
            GestureStatus(shizukuInstalled = true, shizukuRunning = true, shizukuGranted = true),
        )
        rule.setContent {
            SettingsTheme(dark = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    GestureSettingsSection()
                }
            }
        }
        rule.waitForIdle()

        val enableSwitch = hasText(app.getString(R.string.gesture_enable), substring = true) and role(Role.Switch)
        rule.onNode(enableSwitch).assertIsOff()
        rule.onNode(enableSwitch).performClick()
        rule.waitForIdle()
        assertTrue(GestureController.config.value.enabled)
        rule.onNode(enableSwitch).assertIsOn()

        val uinputRadio = hasText(app.getString(R.string.gesture_backend_uinput)) and role(Role.RadioButton)
        val wmshellRadio = hasText(app.getString(R.string.gesture_backend_wmshell)) and role(Role.RadioButton)
        rule.onNode(uinputRadio).performScrollTo().assertIsSelected()
        rule.onNode(wmshellRadio).performScrollTo().assertIsNotSelected().performClick()
        rule.waitForIdle()
        assertEquals(GestureBackend.WMSHELL, GestureController.config.value.backend)
        rule.onNode(wmshellRadio).assertIsSelected()

        rule.onNode(enableSwitch).performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(GestureController.config.value.enabled)
    }

    @Test
    fun popupMenuShowsAuthPromptWhenDeniedAndTestActionsWhenRunning() {
        GestureController.setStateForTest(
            GestureConfig(enabled = true),
            GestureStatus(
                shizukuInstalled = true,
                shizukuRunning = true,
                shizukuGranted = false,
            ),
        )
        rule.setContent {
            MenuSurface(336.dp, 900.dp, null) {
                GesturePopupMenu(DummyHost)
            }
        }
        rule.waitForIdle()
        rule.onNode(hasText(app.getString(R.string.gesture_shizuku_denied))).assertExists()
        rule.onNode(hasText(app.getString(R.string.gesture_action_authorize))).assertExists()

        GestureController.setStateForTest(
            GestureConfig(enabled = true),
            GestureStatus(
                shizukuInstalled = true,
                shizukuRunning = true,
                shizukuGranted = true,
                serviceBound = true,
                daemonRunning = true,
                devicePath = "/dev/input/event4",
                deviceName = "Synaptics Touchpad",
            ),
        )
        rule.waitForIdle()
        rule.onNode(hasText(app.getString(R.string.gesture_state_running))).assertExists()
        rule.onNode(hasText(app.getString(R.string.gesture_test_prev))).assertIsEnabled()
        rule.onNode(hasText(app.getString(R.string.gesture_test_next))).assertIsEnabled()
    }
}
