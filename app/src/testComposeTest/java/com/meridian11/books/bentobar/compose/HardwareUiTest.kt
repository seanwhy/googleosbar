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
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.MenuSurface
import com.meridian11.books.bentobar.bar.PopupLayoutRules
import com.meridian11.books.bentobar.bar.PopupSpec
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.hardware.AwakeMode
import com.meridian11.books.bentobar.hardware.AwakeState
import com.meridian11.books.bentobar.hardware.ChargeMode
import com.meridian11.books.bentobar.hardware.FanMode
import com.meridian11.books.bentobar.hardware.HardwareCommands
import com.meridian11.books.bentobar.hardware.HardwareController
import com.meridian11.books.bentobar.hardware.HardwarePopupMenu
import com.meridian11.books.bentobar.hardware.HardwareSettingsSection
import com.meridian11.books.bentobar.hardware.HardwareSnapshot
import com.meridian11.books.bentobar.hardware.LightbarMode
import com.meridian11.books.bentobar.hardware.LightbarState
import com.meridian11.books.bentobar.hardware.PerfProfile
import com.meridian11.books.bentobar.hardware.PowerState
import com.meridian11.books.bentobar.hardware.ShellResult
import com.meridian11.books.bentobar.hardware.ShellRunner
import com.meridian11.books.bentobar.hardware.TopProcess
import com.meridian11.books.bentobar.hardware.TouchpadConfig
import com.meridian11.books.bentobar.hardware.TouchpadState
import com.meridian11.books.bentobar.items.BatteryItem
import com.meridian11.books.bentobar.items.CpuItem
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.HeatItem
import com.meridian11.books.bentobar.items.MemoryItem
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
@Config(sdk = [37], qualifiers = "w1180dp-h1900dp-mdpi")
class HardwareUiTest {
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
    }

    @After
    fun tearDown() {
        HardwareController.resetForTest()
    }

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun readySnapshot(
        dragOn: Boolean = true,
        awakeMode: AwakeMode = AwakeMode.AC,
        lbMode: LightbarMode = LightbarMode.LID,
    ) = HardwareSnapshot(
        checked = true,
        suGranted = true,
        kbdGrabCli = HardwareCommands.KBD_GRAB_PRIMARY,
        touchpad = TouchpadState(
            installed = true,
            running = true,
            cliPath = HardwareCommands.TP_PRIMARY,
            config = TouchpadConfig(threeFingerDrag = dragOn),
        ),
        awake = AwakeState(
            installed = true,
            running = true,
            cliPath = HardwareCommands.AWAKE_PRIMARY,
            mode = awakeMode,
            powered = true,
            maxPowerW = 45f,
            capacityPct = 80,
            tempC = 32f,
            wakelockActive = true,
            wlanOperState = "up",
        ),
        lightbar = LightbarState(
            installed = true,
            running = true,
            cliPath = HardwareCommands.LIGHTBAR_PRIMARY,
            mode = lbMode,
            active = true,
            lidClosed = true,
            loadPct = 28f,
            rgbR = 20,
            rgbG = 140,
            rgbB = 220,
        ),
        power = PowerState(
            installed = true,
            running = true,
            cliPath = HardwareCommands.POWER_PRIMARY,
            chargeMode = ChargeMode.NORMAL,
            chargeLimit = 80,
            batteryHealthPct = 95.3f,
            cycleCount = 19,
            chargeFullMah = 8653,
            chargeDesignMah = 9080,
            usb0Watts = 18.7f,
            fanMode = FanMode.AUTO,
            fan0Rpm = 1200,
            fan1Rpm = 1100,
            tempPmicC = 33,
            tempSsdC = 31,
            tempChargerC = 29,
            tempAmbientC = 30,
            perfProfile = PerfProfile.BALANCED,
            gpuBusyPct = 15,
            kbdBrightness = 40,
            kbdMaxBrightness = 100,
        ),
        topCpu = listOf(TopProcess(1234, "com.example.heavy", 24.5f, 204800L)),
        topMem = listOf(TopProcess(1234, "com.example.heavy", 24.5f, 204800L)),
    )

    @Test
    fun settingsSectionSwitchesAllFourTabsAndDispatchesCommands() {
        val calls = mutableListOf<String>()
        var dragState = true
        var awakeState = AwakeMode.AC
        var lbState = LightbarMode.LID
        var chargeMode = ChargeMode.NORMAL
        var fanMode = FanMode.AUTO
        var perfMode = PerfProfile.BALANCED

        HardwareController.setRunnerForTest(object : ShellRunner {
            override fun run(script: String, timeoutMs: Long): ShellResult {
                calls.add(script)
                when {
                    script.contains("three_finger_drag 0") -> dragState = false
                    script.endsWith("gb_awake on") -> awakeState = AwakeMode.ON
                    script.endsWith("gb_lightbar always") -> lbState = LightbarMode.ALWAYS
                    script.contains("gb_power charge idle") -> chargeMode = ChargeMode.IDLE
                    script.endsWith("gb_power fan cool") -> fanMode = FanMode.COOL
                    script.endsWith("gb_power perf performance") -> perfMode = PerfProfile.PERFORMANCE
                }
                return if (script.contains("===META===")) {
                    val reply = """
                        ===META===
                        su_ok=1
                        tp_cli=${HardwareCommands.TP_PRIMARY}
                        awake_cli=${HardwareCommands.AWAKE_PRIMARY}
                        lightbar_cli=${HardwareCommands.LIGHTBAR_PRIMARY}
                        power_cli=${HardwareCommands.POWER_PRIMARY}
                        tp_running=1
                        awake_running=1
                        lightbar_running=1
                        power_running=1
                        ===TP_CFG===
                        three_finger_drag=${if (dragState) "1" else "0"}
                        ===AWAKE_CFG===
                        mode=${awakeState.cli}
                        ===LIGHTBAR_CFG===
                        mode=${lbState.cli}
                        ===POWER_CFG===
                        charge_mode=${chargeMode.cli}
                        charge_limit=80
                        fan_mode=${fanMode.cli}
                        perf_profile=${perfMode.cli}
                    """.trimIndent()
                    ShellResult(0, reply, "")
                } else if (script.contains("===CPU===")) {
                    ShellResult(0, "===CPU===\n1234|com.example.heavy|24.5|204800\n===MEM===\n1234|com.example.heavy|24.5|204800\n", "")
                } else {
                    ShellResult(0, "OK", "")
                }
            }
        })
        HardwareController.setStateForTest(readySnapshot())

        rule.setContent {
            SettingsTheme(dark = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    HardwareSettingsSection()
                }
            }
        }
        rule.waitForIdle()

        // Touchpad tab toggle
        val dragSwitch = hasText(app.getString(R.string.hardware_tp_3f_drag), substring = true) and role(Role.Switch)
        rule.onNode(dragSwitch).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(calls.any { it.contains("gb_touchpad_ctl set three_finger_drag 0") })

        // Switch to Awake tab
        rule.onNode(hasText(app.getString(R.string.hardware_tab_awake)) and role(Role.Tab)).performScrollTo().performClick()
        rule.waitForIdle()
        val alwaysAwake = hasText(app.getString(R.string.hardware_awake_mode_on)) and role(Role.RadioButton)
        rule.onNode(alwaysAwake).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(calls.any { it.endsWith("gb_awake on") })
        rule.onNode(alwaysAwake).assertIsSelected()

        // Switch to Lightbar tab
        rule.onNode(hasText(app.getString(R.string.hardware_tab_lightbar)) and role(Role.Tab)).performScrollTo().performClick()
        rule.waitForIdle()
        val alwaysLb = hasText(app.getString(R.string.hardware_lb_mode_always)) and role(Role.RadioButton)
        rule.onNode(alwaysLb).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(calls.any { it.endsWith("gb_lightbar always") })
        rule.onNode(alwaysLb).assertIsSelected()

        val demoBtn = hasText(app.getString(R.string.hardware_lb_demo)) and role(Role.Button)
        rule.onNode(demoBtn).performScrollTo().assertIsEnabled().performClick()
        rule.waitForIdle()
        assertTrue(calls.any { it.endsWith("gb_lightbar demo") })

        // Switch to Power tab
        rule.onNode(hasText(app.getString(R.string.hardware_tab_power)) and role(Role.Tab)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNode(hasText(app.getString(R.string.hardware_pw_charge_idle)) and role(Role.RadioButton)).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(calls.any { it.contains("gb_power charge idle") })

        rule.onNode(hasText(app.getString(R.string.hardware_pw_fan_cool)) and role(Role.RadioButton)).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(calls.any { it.endsWith("gb_power fan cool") })

        rule.onNode(hasText(app.getString(R.string.hardware_pw_perf_max)) and role(Role.RadioButton)).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(calls.any { it.endsWith("gb_power perf performance") })
    }

    @Test
    fun systemItemMenusComposeWithRootPowerTelemetry() {
        HardwareController.setStateForTest(readySnapshot())
        rule.setContent {
            Column {
                MenuSurface(320.dp, 900.dp, null) {
                    BatteryItem.menu(ItemConfig("b", "battery"), DummyHost)
                }
                MenuSurface(320.dp, 900.dp, null) {
                    HeatItem.menu(ItemConfig("h", "heat"), DummyHost)
                }
                MenuSurface(320.dp, 900.dp, null) {
                    CpuItem.menu(ItemConfig("c", "cpu"), DummyHost)
                }
                MenuSurface(320.dp, 900.dp, null) {
                    MemoryItem.menu(ItemConfig("m", "memory"), DummyHost)
                }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasText(app.getString(R.string.hardware_pw_ec_title), substring = true, ignoreCase = true)).assertExists()
        rule.onNode(hasText(app.getString(R.string.hardware_pw_fan_title), substring = true, ignoreCase = true)).assertExists()
        rule.onNode(hasText(app.getString(R.string.hardware_pw_top_cpu), substring = true, ignoreCase = true)).assertExists()
        rule.onNode(hasText(app.getString(R.string.hardware_pw_top_mem), substring = true, ignoreCase = true)).assertExists()
    }

    @Test
    fun popupMenuShowsRootPromptAndQuickControls() {
        val layout = PopupLayoutRules.resolve(
            PopupSpec.grid(540),
            screenWidthDp = 1180,
            screenHeightDp = 900,
            barBottomDp = 36,
            fontScale = 1.0f,
        )
        HardwareController.setStateForTest(HardwareSnapshot(checked = true, suGranted = false))
        rule.setContent {
            MenuSurface(layout, null) {
                HardwarePopupMenu(DummyHost)
            }
        }
        rule.waitForIdle()
        rule.onNode(hasText(app.getString(R.string.hardware_su_missing))).assertExists()
        rule.onAllNodes(hasText(app.getString(R.string.hardware_action_refresh)))[0].assertExists()

        HardwareController.setStateForTest(readySnapshot())
        rule.waitForIdle()
        rule.onNode(hasText(app.getString(R.string.hardware_pw_charge_idle))).assertExists()
        rule.onNode(hasText(app.getString(R.string.hardware_pw_fan_cool))).assertExists()
        rule.onNode(hasText(app.getString(R.string.hardware_pw_perf_max))).assertExists()
        rule.onNode(hasText(app.getString(R.string.hardware_menu_ac_only))).assertExists()
        rule.onNode(hasText(app.getString(R.string.hardware_menu_demo_short))).assertIsEnabled()
    }
}
