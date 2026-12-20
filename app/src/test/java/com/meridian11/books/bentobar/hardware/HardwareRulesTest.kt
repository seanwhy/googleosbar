package com.meridian11.books.bentobar.hardware

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareRulesTest {
    @After
    fun tearDown() {
        HardwareController.resetForTest()
    }

    @Test
    fun parseProbeOutputReadsAllThreeModules() {
        val sample = """
            ===META===
            su_ok=1
            tp_cli=/system/bin/gb_touchpad_ctl
            awake_cli=/system/bin/gb_awake
            lightbar_cli=/system/bin/gb_lightbar
            tp_running=1
            awake_running=1
            lightbar_running=1
            ===TP_CFG===
            enabled=1
            passthrough=0
            three_finger_drag=1
            three_finger_drag_release_ms=340
            three_finger_drag_speed=1.3
            tiptap_enabled=1
            tiptap_left=back
            tiptap_right=forward
            three_finger_tap=middle_click
            four_finger_tap=back
            dwt_enabled=1
            dwt_timeout_ms=280
            palm_edge_mm=3.0
            min_swipe_mm=16.0
            natural_desk_swipe=0
            g4_left=prev_desk
            g4_right=next_desk
            g4_up=overview
            g4_down=show_desktop
            pinch_in=all_apps
            pinch_out=show_desktop
            ===AWAKE_CFG===
            mode=ac
            disable_doze=1
            wifi_reconnect=1
            max_temp_c=46
            thermal_hysteresis_c=5
            unplug_grace_ms=2000
            min_power_w=15
            ===AWAKE_STATE===
            powered=1
            temp_c=33.5
            max_power_w=45.0
            capacity=82
            status=Charging
            want_awake=1
            thermal_tripped=0
            wakelock_active=1
            doze_disabled=1
            wlan0=up
            wifi_recovering=0
            ===LIGHTBAR_CFG===
            mode=lid
            style=meter
            min_brightness=30
            max_brightness=80
            poll_ms=250
            thermal_alert_c=43
            ===LIGHTBAR_STATE===
            active=1
            lid_closed=1
            load_pct=62.5
            temp_c=34.0
            rgb=12,180,299
        """.trimIndent()

        val snap = HardwareParser.parseProbeOutput(sample, nowMs = 1234L)
        assertTrue(snap.checked)
        assertTrue(snap.suGranted)
        assertEquals(1234L, snap.lastUpdatedMs)
        assertEquals(3, snap.installedCount)
        assertEquals(3, snap.runningCount)

        assertTrue(snap.touchpad.installed)
        assertTrue(snap.touchpad.running)
        assertEquals(340, snap.touchpad.config.threeFingerDragReleaseMs)
        assertEquals(1.3f, snap.touchpad.config.threeFingerDragSpeed, 0.01f)
        assertEquals(TouchpadAction.BACK, snap.touchpad.config.tiptapLeft)
        assertEquals(TouchpadAction.FORWARD, snap.touchpad.config.tiptapRight)
        assertFalse(snap.touchpad.config.naturalDeskSwipe)
        assertEquals(TouchpadAction.PREV_DESK, snap.touchpad.config.g4Left)

        assertTrue(snap.awake.installed)
        assertEquals(AwakeMode.AC, snap.awake.mode)
        assertEquals(46, snap.awake.maxTempC)
        assertEquals(2000, snap.awake.unplugGraceMs)
        assertEquals(15, snap.awake.minPowerW)
        assertTrue(snap.awake.powered)
        assertEquals(45.0f, snap.awake.maxPowerW, 0.01f)
        assertEquals(82, snap.awake.capacityPct)
        assertEquals("up", snap.awake.wlanOperState)
        assertTrue(snap.awake.wakelockActive)

        assertTrue(snap.lightbar.installed)
        assertEquals(LightbarMode.LID, snap.lightbar.mode)
        assertEquals(LightbarStyle.METER, snap.lightbar.style)
        assertEquals(30, snap.lightbar.minBrightness)
        assertEquals(80, snap.lightbar.maxBrightness)
        assertEquals(250, snap.lightbar.pollMs)
        assertEquals(43, snap.lightbar.thermalAlertC)
        assertTrue(snap.lightbar.active)
        assertTrue(snap.lightbar.lidClosed)
        assertEquals(62.5f, snap.lightbar.loadPct, 0.01f)
        assertEquals(12, snap.lightbar.rgbR)
        assertEquals(180, snap.lightbar.rgbG)
        assertEquals(255, snap.lightbar.rgbB)
    }

    @Test
    fun parseProbeOutputHandlesMissingRootAndPartialModules() {
        val noSu = HardwareParser.parseProbeOutput("error", nowMs = 99L)
        assertTrue(noSu.checked)
        assertFalse(noSu.suGranted)
        assertFalse(noSu.anyInstalled)

        val partial = """
            ===META===
            su_ok=1
            tp_cli=/system/bin/gb_touchpad_ctl
            awake_cli=
            lightbar_cli=/data/adb/modules/gb_lightbar/system/bin/gb_lightbar
            tp_running=0
            awake_running=0
            lightbar_running=1
        """.trimIndent()
        val snap = HardwareParser.parseProbeOutput(partial)
        assertTrue(snap.suGranted)
        assertEquals(2, snap.installedCount)
        assertEquals(1, snap.runningCount)
        assertTrue(snap.touchpad.installed)
        assertFalse(snap.touchpad.running)
        assertFalse(snap.awake.installed)
        assertTrue(snap.lightbar.installed)
        assertEquals("/data/adb/modules/gb_lightbar/system/bin/gb_lightbar", snap.lightbar.cliPath)
    }

    @Test
    fun commandBuildersEnforceAllowListsAndRejectInjection() {
        val tp = HardwareCommands.TP_PRIMARY
        assertEquals("$tp set three_finger_drag 1", HardwareParser.buildTouchpadSetCmd(tp, "three_finger_drag", "1"))
        assertEquals("$tp set tiptap_left back", HardwareParser.buildTouchpadSetCmd(tp, "tiptap_left", "back"))
        assertEquals("$tp test overview", HardwareParser.buildTouchpadTestCmd(tp, TouchpadAction.OVERVIEW))
        assertNull(HardwareParser.buildTouchpadSetCmd("/tmp/evil", "enabled", "1"))
        assertNull(HardwareParser.buildTouchpadSetCmd(tp, "enabled", "1;reboot"))
        assertNull(HardwareParser.buildTouchpadSetCmd(tp, "unknown_key", "1"))
        assertNull(HardwareParser.buildTouchpadSetCmd(tp, "three_finger_drag_speed", "9.9"))
        assertNull(HardwareParser.buildTouchpadSetCmd(tp, "tiptap_left", "$(id)"))

        val awake = HardwareCommands.AWAKE_PRIMARY
        assertEquals("$awake on", HardwareParser.buildAwakeModeCmd(awake, AwakeMode.ON))
        assertEquals("$awake set max_temp_c 0", HardwareParser.buildAwakeSetCmd(awake, "max_temp_c", "0"))
        assertEquals("$awake set max_temp_c 45", HardwareParser.buildAwakeSetCmd(awake, "max_temp_c", "45"))
        assertNull(HardwareParser.buildAwakeSetCmd(awake, "max_temp_c", "20"))
        assertNull(HardwareParser.buildAwakeSetCmd(awake, "disable_doze", "2"))

        val lb = HardwareCommands.LIGHTBAR_PRIMARY
        assertEquals("$lb always", HardwareParser.buildLightbarModeCmd(lb, LightbarMode.ALWAYS))
        assertEquals("$lb set style meter", HardwareParser.buildLightbarSetCmd(lb, "style", "meter"))
        assertNotNull(HardwareParser.buildLightbarDemoCmd(lb))
        assertNotNull(HardwareParser.buildLightbarAutoCmd(lb))
        assertNull(HardwareParser.buildLightbarSetCmd(lb, "style", "rainbow"))
        assertNull(HardwareParser.buildLightbarSetCmd(lb, "min_brightness", "1"))
        assertNull(HardwareParser.buildLightbarSetCmd(lb, "poll_ms", "10"))
    }

    @Test
    fun controllerDispatchesValidatedCommandsAndUpdatesState() {
        val calls = mutableListOf<String>()
        val probeReply = """
            ===META===
            su_ok=1
            tp_cli=/system/bin/gb_touchpad_ctl
            awake_cli=/system/bin/gb_awake
            lightbar_cli=/system/bin/gb_lightbar
            tp_running=1
            awake_running=1
            lightbar_running=1
            ===TP_CFG===
            three_finger_drag=0
            ===AWAKE_CFG===
            mode=on
            ===LIGHTBAR_CFG===
            mode=always
        """.trimIndent()

        HardwareController.setRunnerForTest(object : ShellRunner {
            override fun run(script: String, timeoutMs: Long): ShellResult {
                calls.add(script)
                return if (script.contains("===META===")) {
                    ShellResult(0, probeReply, "")
                } else {
                    ShellResult(0, "OK", "")
                }
            }
        })
        HardwareController.setStateForTest(
            HardwareSnapshot(
                checked = true,
                suGranted = true,
                touchpad = TouchpadState(installed = true, running = true, cliPath = HardwareCommands.TP_PRIMARY),
                awake = AwakeState(installed = true, running = true, cliPath = HardwareCommands.AWAKE_PRIMARY, mode = AwakeMode.AC),
                lightbar = LightbarState(installed = true, running = true, cliPath = HardwareCommands.LIGHTBAR_PRIMARY, mode = LightbarMode.LID),
            ),
        )

        HardwareController.setTouchpadThreeFingerDrag(false)
        assertTrue(calls.contains("${HardwareCommands.TP_PRIMARY} set three_finger_drag 0"))
        assertFalse(HardwareController.snapshot.value.touchpad.config.threeFingerDrag)

        HardwareController.setAwakeMode(AwakeMode.ON)
        assertTrue(calls.contains("${HardwareCommands.AWAKE_PRIMARY} on"))
        assertEquals(AwakeMode.ON, HardwareController.snapshot.value.awake.mode)

        HardwareController.setLightbarMode(LightbarMode.ALWAYS)
        assertTrue(calls.contains("${HardwareCommands.LIGHTBAR_PRIMARY} always"))
        assertEquals(LightbarMode.ALWAYS, HardwareController.snapshot.value.lightbar.mode)

        HardwareController.runLightbarDemo()
        assertTrue(calls.contains("${HardwareCommands.LIGHTBAR_PRIMARY} demo"))
        assertFalse(HardwareController.snapshot.value.demoRunning)
    }
}
