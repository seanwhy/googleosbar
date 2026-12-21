package com.meridian11.books.bentobar.compose

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.MenuSurface
import com.meridian11.books.bentobar.bar.PopupLayoutRules
import com.meridian11.books.bentobar.bar.PopupSpec
import com.meridian11.books.bentobar.items.AiUsageTerminal
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.LinuxVmController
import com.meridian11.books.bentobar.items.LinuxVmItemOptions
import com.meridian11.books.bentobar.items.LinuxVmPopupMenu
import com.meridian11.books.bentobar.items.LinuxVmSnapshot
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.items.VmAllowlistReply
import com.meridian11.books.bentobar.items.VmHostStats
import com.meridian11.books.bentobar.items.VmServiceActionReply
import com.meridian11.books.bentobar.items.VmServiceInfo
import com.meridian11.books.bentobar.items.VmServiceLogsReply
import com.meridian11.books.bentobar.items.VmServicesResponse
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
@Config(sdk = [37], qualifiers = "w480dp-h1200dp-mdpi")
class LinuxVmUiTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private object Host : MenuHost {
        override fun close() {}
        override fun openItemSettings(id: String) {}
        override fun afterClose(action: () -> Unit) {}
    }

    @Before fun setUp() {
        Env.init(app)
        LinuxVmController.resetForTesting()
        AiUsageTerminal.resetForTesting()
        LinuxVmController.executor = { r -> r.run() }
        LinuxVmController.delayedRunner = { _, _ -> }
    }

    @After fun tearDown() {
        LinuxVmController.resetForTesting()
        AiUsageTerminal.resetForTesting()
    }

    @Test fun offlineMenuTriggersSilentWakeAndOpenTerminal() {
        var silentCalls = 0
        var openCalls = 0
        LinuxVmController.launchSilentImpl = { silentCalls++; true }
        LinuxVmController.launchInteractiveImpl = { openCalls++; true }
        LinuxVmController.setSnapshotForTesting(
            LinuxVmSnapshot(checked = true, vmReachable = false)
        )

        rule.setContent {
            MenuSurface(360.dp, 2000.dp, null) {
                LinuxVmPopupMenu(Host)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.linuxvm_btn_wake_silent)).performClick()
        rule.waitForIdle()
        assertEquals(1, silentCalls)

        rule.onNodeWithText(app.getString(R.string.linuxvm_action_open_terminal)).performClick()
        rule.waitForIdle()
        assertEquals(1, openCalls)
    }

    @Test fun outdatedBridgeMenuShowsRestartHint() {
        LinuxVmController.setSnapshotForTesting(
            LinuxVmSnapshot(checked = true, vmReachable = true, bridgeOutdated = true)
        )
        rule.setContent {
            MenuSurface(360.dp, 2000.dp, null) {
                LinuxVmPopupMenu(Host)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.linuxvm_outdated_note)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.linuxvm_btn_retry)).assertIsDisplayed()
    }

    @Test fun readyMenuControlsServicesLogsAndAllowlist() {
        val sampleServices = listOf(
            VmServiceInfo(unit = "sshd", installed = true, active = true, enabled = true, state = "active", pid = 200, memoryMb = 12.0),
            VmServiceInfo(unit = "ai-usage-daemon", installed = true, active = true, enabled = true, state = "active", pid = 201, memoryMb = 48.0, selfDaemon = true),
            VmServiceInfo(unit = "nginx", installed = true, active = false, enabled = false, state = "inactive"),
        )
        val snapResp = VmServicesResponse(
            ok = true,
            apiVersion = 1,
            vm = VmHostStats(hostname = "debian", uptimeSec = 7_500L, load1m = 0.42, memUsedMb = 1536L, memTotalMb = 6016L, diskUsedPct = 35),
            allowlist = listOf("sshd", "ai-usage-daemon", "nginx"),
            services = sampleServices,
        )
        val recordedActions = mutableListOf<Pair<String, String>>()
        val recordedAllow = mutableListOf<Pair<String, String>>()

        LinuxVmController.postActionImpl = { unit, action ->
            recordedActions += unit to action
            VmServiceActionReply(ok = true, message = "$unit $action ok", unit = unit, action = action, snapshot = snapResp)
        }
        LinuxVmController.fetchLogsImpl = { unit, _ ->
            VmServiceLogsReply(ok = true, unit = unit, lines = listOf("2026-12-20 sshd ready"), count = 1)
        }
        LinuxVmController.postAllowlistImpl = { op, unit ->
            recordedAllow += op to unit
            VmAllowlistReply(ok = true, message = "ok", allowlist = listOf("sshd", "ai-usage-daemon", "nginx", "caddy"), snapshot = snapResp)
        }
        LinuxVmController.setSnapshotForTesting(
            LinuxVmSnapshot(
                checked = true,
                vmReachable = true,
                vm = snapResp.vm,
                allowlist = snapResp.allowlist,
                services = snapResp.services,
            )
        )

        val layout = PopupLayoutRules.resolve(
            PopupSpec.workspace(680),
            screenWidthDp = 1200,
            screenHeightDp = 900,
            barBottomDp = 36,
            fontScale = 1.0f,
        )
        rule.setContent {
            MenuSurface(layout, null) {
                LinuxVmPopupMenu(Host)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("debian").assertIsDisplayed()
        rule.onNodeWithText("2h 5m").assertIsDisplayed()
        rule.onNodeWithContentDescription(app.getString(R.string.linuxvm_action_stop, "sshd")).assertExists().performClick()
        rule.waitForIdle()
        assertEquals("sshd" to "stop", recordedActions.last())

        // Self daemon must not expose Stop button.
        rule.onNodeWithContentDescription(app.getString(R.string.linuxvm_action_stop, "ai-usage-daemon")).assertDoesNotExist()
        rule.onNodeWithContentDescription(app.getString(R.string.linuxvm_action_start, "nginx")).performClick()
        rule.waitForIdle()
        assertEquals("nginx" to "start", recordedActions.last())

        // Log viewer.
        rule.onNodeWithContentDescription(app.getString(R.string.linuxvm_action_logs, "sshd")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2026-12-20 sshd ready").assertIsDisplayed()

        // Allowlist editor tab.
        rule.onNodeWithText(app.getString(R.string.linuxvm_tab_allowlist)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.linuxvm_allowlist_input_label)).performTextInput("caddy")
        rule.onNodeWithText(app.getString(R.string.linuxvm_btn_add_unit)).performClick()
        rule.waitForIdle()
        assertEquals("add" to "caddy", recordedAllow.last())

        rule.onNodeWithText(app.getString(R.string.linuxvm_btn_reset_allowlist)).performClick()
        rule.waitForIdle()
        assertEquals("reset" to "", recordedAllow.last())
    }

    @Test fun optionsSwitchesUpdateKeepAliveAndAutoMinimize() {
        LinuxVmController.setKeepAliveForTesting(true)
        AiUsageTerminal.setAutoMinimizeEnabledForTesting(true)

        rule.setContent {
            SettingsTheme(dark = false) {
                Column {
                    LinuxVmItemOptions()
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.linuxvm_opt_keep_alive)).performClick()
        rule.waitForIdle()
        assertFalse(LinuxVmController.keepAliveEnabled.value)

        rule.onNodeWithText(app.getString(R.string.linuxvm_opt_auto_minimize)).performClick()
        rule.waitForIdle()
        assertFalse(AiUsageTerminal.autoMinimizeEnabled.value)
    }

    @Test fun menuAndOptionsComposeCleanlyAtDoubleFontScaleAndRtl() {
        LinuxVmController.setSnapshotForTesting(
            LinuxVmSnapshot(
                checked = true,
                vmReachable = true,
                vm = VmHostStats(hostname = "debian", uptimeSec = 3600L, load1m = 0.5, memUsedMb = 2048L, memTotalMb = 6016L, diskUsedPct = 40),
                services = listOf(
                    VmServiceInfo(unit = "sshd", installed = true, active = true, state = "active", pid = 100, memoryMb = 10.0),
                ),
            )
        )
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                SettingsTheme(dark = false) {
                    Column {
                        MenuSurface(360.dp, 2000.dp, null) {
                            LinuxVmPopupMenu(Host)
                        }
                        LinuxVmItemOptions()
                    }
                }
            }
        }
        rule.waitForIdle()
        val node = rule.onNodeWithText(app.getString(R.string.linuxvm_opt_keep_alive)).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        assertTrue(layouts.all { !it.didOverflowHeight })
    }
}
