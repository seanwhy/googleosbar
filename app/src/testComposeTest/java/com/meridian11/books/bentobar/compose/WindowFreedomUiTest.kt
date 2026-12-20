package com.meridian11.books.bentobar.compose

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.MenuSurface
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.hardware.HardwareController
import com.meridian11.books.bentobar.hardware.HardwarePopupMenu
import com.meridian11.books.bentobar.hardware.HardwareSnapshot
import com.meridian11.books.bentobar.hardware.ShellResult
import com.meridian11.books.bentobar.hardware.ShellRunner
import com.meridian11.books.bentobar.hardware.WindowFreedomController
import com.meridian11.books.bentobar.hardware.WindowFreedomRules.AppWindowOverride
import com.meridian11.books.bentobar.hardware.WindowFreedomRules.AppWindowPreset
import com.meridian11.books.bentobar.hardware.WindowFreedomRules.ForegroundTask
import com.meridian11.books.bentobar.hardware.WindowFreedomRules.GlobalWindowConfig
import com.meridian11.books.bentobar.hardware.WindowFreedomRules.WindowFreedomSnapshot
import com.meridian11.books.bentobar.hardware.WindowFreedomSettingsSection
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.items.ToolsItem
import com.meridian11.books.bentobar.ui.SettingsTheme
import org.junit.After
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
class WindowFreedomUiTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private object DummyHost : MenuHost {
        override fun close() {}
        override fun openItemSettings(id: String) {}
        override fun afterClose(action: () -> Unit) { action() }
    }

    @Before
    fun setUp() {
        Env.init(app)
        HardwareController.resetForTest()
        WindowFreedomController.resetForTest()
    }

    @After
    fun tearDown() {
        HardwareController.resetForTest()
        WindowFreedomController.resetForTest()
    }

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test
    fun settingsSectionTogglesGlobalFlagAndResetsOverride() {
        val calls = mutableListOf<String>()
        var resizable = false
        var hasOverride = true
        WindowFreedomController.setRunnerForTest(object : ShellRunner {
            override fun run(script: String, timeoutMs: Long): ShellResult {
                calls.add(script)
                when {
                    script.contains("settings put global force_resizable_activities 1") -> resizable = true
                    script.contains("settings put global force_resizable_activities 0") -> resizable = false
                    script.contains("am compat reset-all --no-kill com.example.reader") -> hasOverride = false
                }
                return if (script.contains("===META===")) {
                    ShellResult(
                        0,
                        """
                        ===META===
                        su_ok=1
                        boot_script=1
                        ===GLOBAL===
                        force_resizable_activities=${if (resizable) "1" else "0"}
                        enable_non_resizable_multi_window=0
                        enable_freeform_support=0
                        force_desktop_mode_on_external_displays=0
                        ===ORIENT===
                        ignoreOrientationRequest true for displayId=0
                        ===TOP===
                        topResumedActivity=ActivityRecord{1 u10 com.example.reader/.Main t1000088}
                        ===APPS===
                        ${if (hasOverride) "com.example.reader=unlock_all" else ""}
                        """.trimIndent(),
                        "",
                    )
                } else {
                    ShellResult(0, "OK", "")
                }
            }
        })
        WindowFreedomController.setStateForTest(
            WindowFreedomSnapshot(
                checked = true,
                suGranted = true,
                bootScriptInstalled = true,
                global = GlobalWindowConfig(forceResizable = false, ignoreOrientation = true),
                foreground = ForegroundTask(1000088, "com.example.reader"),
                overrides = listOf(AppWindowOverride("com.example.reader", AppWindowPreset.UNLOCK_ALL)),
            ),
        )

        rule.setContent {
            SettingsTheme(dark = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    WindowFreedomSettingsSection()
                }
            }
        }
        rule.waitForIdle()

        rule.onNode(hasText(app.getString(R.string.window_flag_resizable), substring = true) and role(Role.Switch))
            .performScrollTo()
            .performClick()
        rule.waitForIdle()
        assertTrue(calls.any { it.contains("settings put global force_resizable_activities 1") })

        rule.onNode(hasText("com.example.reader")).assertExists()
        rule.onNode(hasText(app.getString(R.string.window_action_reset)) and role(Role.Button))
            .performScrollTo()
            .performClick()
        rule.waitForIdle()
        assertTrue(calls.any { it.contains("am compat reset-all --no-kill com.example.reader") })
    }

    @Test
    fun hardwareAndToolsPopupsShowQuickWindowUnlock() {
        HardwareController.setStateForTest(HardwareSnapshot(checked = true, suGranted = true))
        WindowFreedomController.setStateForTest(
            WindowFreedomSnapshot(
                checked = true,
                suGranted = true,
                foreground = ForegroundTask(1000099, "com.example.reader"),
            ),
        )
        rule.setContent {
            Column {
                MenuSurface(320.dp, 900.dp, null) {
                    HardwarePopupMenu(DummyHost)
                }
                MenuSurface(320.dp, 900.dp, null) {
                    ToolsItem.menu!!(ItemConfig("t", "tools"), DummyHost)
                }
            }
        }
        rule.waitForIdle()
        val nodes = rule.onAllNodes(hasText(app.getString(R.string.window_quick_unlock))).fetchSemanticsNodes()
        assertTrue("expected quick unlock entry in both Hardware and Tools popups", nodes.size >= 2)
    }
}
