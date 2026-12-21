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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.MenuSurface
import com.meridian11.books.bentobar.bar.PopupLayoutRules
import com.meridian11.books.bentobar.bar.PopupSpec
import com.meridian11.books.bentobar.hardware.RootBackupController
import com.meridian11.books.bentobar.hardware.RootBackupItemOptions
import com.meridian11.books.bentobar.hardware.RootBackupPopupMenu
import com.meridian11.books.bentobar.hardware.RootBackupRules
import com.meridian11.books.bentobar.hardware.ShellResult
import com.meridian11.books.bentobar.hardware.ShellRunner
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.MenuHost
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
@Config(sdk = [37], qualifiers = "w480dp-h1200dp-mdpi")
class RootBackupUiTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private object Host : MenuHost {
        override fun close() {}
        override fun openItemSettings(id: String) {}
        override fun afterClose(action: () -> Unit) {}
    }

    @Before fun setUp() {
        Env.init(app)
        RootBackupController.resetForTesting()
        RootBackupController.executor = { r -> r.run() }
        RootBackupController.delayedRunner = { _, _ -> }
    }

    @After fun tearDown() {
        RootBackupController.resetForTesting()
    }

    private fun sampleProbe(nasEnabled: Boolean = true, cloudEnabled: Boolean = false, scheduleEnabled: Boolean = true): String = """
        ===META===
        su_ok=1
        runner_installed=1
        scheduler_installed=1
        scheduler_running=1
        running_now=0
        password_exists=1
        rclone_conf_exists=1
        ===BINS===
        restic_version=0.20.0
        rclone_version=v1.76.1
        ===GATES===
        ac_powered=1
        wifi_connected=1
        ===REMOTES===
        [nas]
        [cloud]
        ===CONFIG===
        SCHEDULE_ENABLED=${if (scheduleEnabled) "1" else "0"}
        REQUIRE_AC=1
        REQUIRE_WIFI=1
        MIN_INTERVAL_HOURS=20
        KEEP_DAILY=7
        KEEP_WEEKLY=4
        KEEP_MONTHLY=3
        NAS_ENABLED=${if (nasEnabled) "1" else "0"}
        NAS_REMOTE=nas
        NAS_SUBPATH=googlebook-backup
        CLOUD_ENABLED=${if (cloudEnabled) "1" else "0"}
        CLOUD_REMOTE=cloud
        CLOUD_SUBPATH=googlebook-backup
        CLOUD_PROXY_MODE=auto
        ===STATE===
        LAST_RUN_EPOCH=1700000000
        LAST_OK_EPOCH=1700000000
        LAST_STATUS=ok
        LAST_DURATION_SEC=12
        NAS_STATUS=ok
        NAS_SNAPSHOTS=4
        CLOUD_STATUS=disabled
        CLOUD_SNAPSHOTS=-1
        LAST_MESSAGE=ok
        ===EXTRA===
        ===LOG===
        [2026-12-20 22:00:00] Snapshot saved
    """.trimIndent()

    @Test fun noRootShowsFallbackMessage() {
        RootBackupController.setSnapshotForTesting(
            RootBackupRules.RootBackupSnapshot(checked = true, suGranted = false)
        )
        rule.setContent {
            MenuSurface(360.dp, 2000.dp, null) {
                RootBackupPopupMenu(Host)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.rootbackup_no_su_note)).assertIsDisplayed()
    }

    @Test fun readyMenuTriggersBackupAndShowsLogsAndConfig() {
        val commands = mutableListOf<String>()
        RootBackupController.runner = object : ShellRunner {
            override fun run(script: String, timeoutMs: Long): ShellResult {
                commands += script
                return when {
                    script.contains("echo \"===META===\"") -> ShellResult(0, sampleProbe(), "")
                    script.contains("--manual") -> ShellResult(0, "STARTED\n", "")
                    else -> ShellResult(0, "OK\n", "")
                }
            }
        }
        RootBackupController.setSnapshotForTesting(
            RootBackupRules.parseProbeOutput(sampleProbe(), nowMs = 1_000L)
        )
        val layout = PopupLayoutRules.resolve(
            PopupSpec.workspace(660),
            screenWidthDp = 1200,
            screenHeightDp = 900,
            barBottomDp = 36,
            fontScale = 1.0f,
        )
        rule.setContent {
            MenuSurface(layout, null) {
                RootBackupPopupMenu(Host)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("0.20.0 · v1.76.1").assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.rootbackup_btn_run_now)).performClick()
        rule.waitForIdle()
        assertTrue(commands.any { "--manual" in it })

        // Logs tab is default on the right pane.
        rule.onNodeWithText("[2026-12-20 22:00:00] Snapshot saved").assertIsDisplayed()

        rule.onNodeWithText(app.getString(R.string.rootbackup_tab_config)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.rootbackup_btn_save_config)).performClick()
        rule.waitForIdle()
        assertTrue(commands.any { "EOF_BKP_CFG" in it })
    }

    @Test fun optionsTogglesPersistViaStatefulShellRunner() {
        var cloudOn = false
        val commands = mutableListOf<String>()
        RootBackupController.runner = object : ShellRunner {
            override fun run(script: String, timeoutMs: Long): ShellResult {
                commands += script
                if ("CLOUD_ENABLED=1" in script) cloudOn = true
                if ("CLOUD_ENABLED=0" in script) cloudOn = false
                return ShellResult(0, sampleProbe(cloudEnabled = cloudOn), "")
            }
        }
        RootBackupController.clockMs = { 50_000L }
        RootBackupController.setSnapshotForTesting(
            RootBackupRules.parseProbeOutput(sampleProbe(cloudEnabled = false), nowMs = 50_000L)
        )
        rule.setContent {
            SettingsTheme(dark = false) {
                Column {
                    RootBackupItemOptions()
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.rootbackup_opt_cloud)).performClick()
        rule.waitForIdle()
        assertTrue(commands.any { "CLOUD_ENABLED=1" in it })
        assertTrue(RootBackupController.snapshot.value.config.cloudEnabled)
    }

    @Test fun menuAndOptionsComposeCleanlyAtDoubleFontScaleAndRtl() {
        RootBackupController.runner = object : ShellRunner {
            override fun run(script: String, timeoutMs: Long): ShellResult =
                ShellResult(0, sampleProbe(), "")
        }
        RootBackupController.clockMs = { 50_000L }
        RootBackupController.setSnapshotForTesting(
            RootBackupRules.parseProbeOutput(sampleProbe(), nowMs = 50_000L)
        )
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                SettingsTheme(dark = false) {
                    Column {
                        MenuSurface(360.dp, 2000.dp, null) {
                            RootBackupPopupMenu(Host)
                        }
                        RootBackupItemOptions()
                    }
                }
            }
        }
        rule.waitForIdle()
        val node = rule.onNodeWithText(app.getString(R.string.rootbackup_opt_schedule)).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        assertTrue(layouts.all { !it.didOverflowHeight })
    }
}
