package com.meridian11.books.bentobar.hardware

import android.view.KeyEvent
import org.junit.After
import com.meridian11.books.bentobar.items.RemoteKeyboardKeyMapper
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
    fun parseProbeOutputReadsAllFourModules() {
        val sample = """
            ===META===
            su_ok=1
            tp_cli=/system/bin/gb_touchpad_ctl
            awake_cli=/system/bin/gb_awake
            lightbar_cli=/system/bin/gb_lightbar
            power_cli=/system/bin/gb_power
            kbd_grab_cli=/system/bin/gb_kbd_grab
            tp_running=1
            awake_running=1
            lightbar_running=1
            power_running=1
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
            remote_palm_edge_mm=18.0
            kbd_auto_off_sec=45
            min_swipe_mm=16.0
            natural_desk_swipe=0
            unified_spaces=0
            g4_left=prev_desk
            g4_right=next_desk
            g4_up=overview
            g4_down=toggle_fullscreen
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
            ac_only=0
            ===LIGHTBAR_STATE===
            active=1
            lid_closed=1
            powered=1
            load_pct=62.5
            temp_c=34.0
            rgb=12,180,299
            ===POWER_CFG===
            charge_mode=idle
            charge_limit=80
            fan_mode=cool
            fan_duty=70
            fan_failsafe_c=72
            perf_profile=performance
            ===POWER_STATE===
            topup_active=0
            battery_health_pct=95.3
            cycle_count=19
            charge_full_mah=8653
            charge_design_mah=9080
            battery_watts=12.4
            usb0_online=1
            usb0_watts=18.7
            usb0_max_watts=108
            usb1_online=0
            usb1_watts=0.0
            usb1_max_watts=108
            fan0_rpm=2100
            fan1_rpm=1950
            fan_failsafe_tripped=0
            temp_pmic_c=33
            temp_ambient_c=30
            temp_ssd_c=32
            temp_charger_c=29
            cpu_gov=performance
            gpu_busy_pct=22
            kbd_brightness=35
            kbd_max_brightness=100
        """.trimIndent()

        val snap = HardwareParser.parseProbeOutput(sample, nowMs = 1234L)
        assertTrue(snap.checked)
        assertTrue(snap.suGranted)
        assertEquals(1234L, snap.lastUpdatedMs)
        assertEquals(4, snap.installedCount)
        assertEquals(4, snap.runningCount)
        assertEquals("/system/bin/gb_kbd_grab", snap.kbdGrabCli)
        assertEquals(18.0f, snap.touchpad.config.remotePalmEdgeMm, 0.01f)
        assertEquals(45, snap.touchpad.config.kbdAutoOffSec)
        assertFalse(snap.touchpad.config.unifiedSpaces)
        assertEquals(TouchpadAction.TOGGLE_FULLSCREEN, snap.touchpad.config.g4Down)

        assertTrue(snap.power.installed)
        assertTrue(snap.power.running)
        assertEquals(ChargeMode.IDLE, snap.power.chargeMode)
        assertEquals(80, snap.power.chargeLimit)
        assertEquals(95.3f, snap.power.batteryHealthPct, 0.01f)
        assertEquals(19, snap.power.cycleCount)
        assertEquals(18.7f, snap.power.usb0Watts, 0.01f)
        assertEquals(FanMode.COOL, snap.power.fanMode)
        assertEquals(2100, snap.power.fan0Rpm)
        assertEquals(1950, snap.power.fan1Rpm)
        assertEquals(33, snap.power.tempPmicC)
        assertEquals(PerfProfile.PERFORMANCE, snap.power.perfProfile)
        assertEquals("performance", snap.power.cpuGov)
        assertEquals(22, snap.power.gpuBusyPct)
        assertEquals(35, snap.power.kbdBrightness)
        assertFalse(snap.lightbar.acOnly)
        assertTrue(snap.lightbar.powered)

        val defaultLbSnap = HardwareParser.parseProbeOutput(
            "===META===\nsu_ok=1\nlightbar_cli=/system/bin/gb_lightbar\n===LIGHTBAR_CFG===\nmode=lid\n",
        )
        assertTrue(defaultLbSnap.lightbar.acOnly)
        assertEquals(14.0f, defaultLbSnap.touchpad.config.remotePalmEdgeMm, 0.01f)
        assertTrue(defaultLbSnap.touchpad.config.unifiedSpaces)
        assertEquals(TouchpadAction.TOGGLE_FULLSCREEN, defaultLbSnap.touchpad.config.g4Down)
    }

    @Test
    fun topProcessParserAndKillValidationEnforceSafety() {
        val raw = """
            5917|crosvm_debian|69.2|3072540
            2512|com.android.systemui|2.6|297908
            8888|com.example.browser|12.5|204800
            badline
        """.trimIndent()
        val list = HardwareParser.parseTopProcesses(raw)
        assertEquals(3, list.size)
        assertFalse(list[0].isStoppablePackage)
        assertFalse(list[1].isStoppablePackage)
        assertTrue(list[2].isStoppablePackage)

        val pw = HardwareCommands.POWER_PRIMARY
        assertEquals("$pw kill com.example.browser", HardwareParser.buildPowerKillCmd(pw, "com.example.browser"))
        assertNull(HardwareParser.buildPowerKillCmd(pw, "com.android.systemui"))
        assertNull(HardwareParser.buildPowerKillCmd(pw, "com.meridian11.books.bentobar"))
        assertNull(HardwareParser.buildPowerKillCmd(pw, "system_server"))
        assertNull(HardwareParser.buildPowerKillCmd(pw, "com.example.app;reboot"))
        assertNotNull(HardwareParser.buildPowerHealCmd(pw))
    }

    @Test
    fun commandBuildersEnforceAllowListsAndRejectInjection() {
        val tp = HardwareCommands.TP_PRIMARY
        assertEquals("$tp set three_finger_drag 1", HardwareParser.buildTouchpadSetCmd(tp, "three_finger_drag", "1"))
        assertEquals("$tp set kbd_auto_off_sec 60", HardwareParser.buildTouchpadSetCmd(tp, "kbd_auto_off_sec", "60"))
        assertEquals("$tp set remote_palm_edge_mm 16.0", HardwareParser.buildTouchpadSetCmd(tp, "remote_palm_edge_mm", "16.0"))
        assertEquals("$tp set unified_spaces 0", HardwareParser.buildTouchpadSetCmd(tp, "unified_spaces", "0"))
        assertEquals("$tp set g4_down toggle_fullscreen", HardwareParser.buildTouchpadSetCmd(tp, "g4_down", "toggle_fullscreen"))
        assertNull(HardwareParser.buildTouchpadSetCmd(tp, "remote_palm_edge_mm", "35.0"))
        assertNull(HardwareParser.buildTouchpadSetCmd(tp, "kbd_auto_off_sec", "999"))
        assertNull(HardwareParser.buildTouchpadSetCmd("/tmp/evil", "enabled", "1"))
        assertNull(HardwareParser.buildTouchpadSetCmd(tp, "enabled", "1;reboot"))

        val pw = HardwareCommands.POWER_PRIMARY
        assertEquals("$pw charge idle 80", HardwareParser.buildPowerChargeCmd(pw, ChargeMode.IDLE, 80))
        assertNull(HardwareParser.buildPowerChargeCmd(pw, ChargeMode.NORMAL, 40))
        assertEquals("$pw fan cool", HardwareParser.buildPowerFanCmd(pw, FanMode.COOL))
        assertEquals("$pw perf powersave", HardwareParser.buildPowerPerfCmd(pw, PerfProfile.POWERSAVE))
        assertEquals("$pw kbd 50", HardwareParser.buildPowerKbdCmd(pw, 50))
        assertNull(HardwareParser.buildPowerKbdCmd(pw, 150))

        val lb = HardwareCommands.LIGHTBAR_PRIMARY
        assertEquals("$lb set ac_only 1", HardwareParser.buildLightbarSetCmd(lb, "ac_only", "1"))
        assertEquals("$lb set ac_only 0", HardwareParser.buildLightbarSetCmd(lb, "ac_only", "0"))
        assertNull(HardwareParser.buildLightbarSetCmd(lb, "ac_only", "2"))
    }

    @Test
    fun linuxKeyMapTranslatesKeysAndModifiers() {
        assertEquals(KeyEvent.KEYCODE_ESCAPE, LinuxKeyMap.toAndroidKeyCode(1))
        assertEquals(KeyEvent.KEYCODE_Q, LinuxKeyMap.toAndroidKeyCode(16))
        assertEquals(KeyEvent.KEYCODE_ENTER, LinuxKeyMap.toAndroidKeyCode(28))
        assertEquals(KeyEvent.KEYCODE_META_LEFT, LinuxKeyMap.toAndroidKeyCode(125))
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, LinuxKeyMap.toAndroidKeyCode(999))

        val mask = LinuxKeyMap.modifierMaskForHeld(setOf(29, 56, 125))
        assertTrue((mask and KeyEvent.META_CTRL_ON) != 0)
        assertTrue((mask and KeyEvent.META_ALT_ON) != 0)
        assertTrue((mask and KeyEvent.META_META_ON) != 0)
        assertEquals(0, mask and KeyEvent.META_SHIFT_ON)
    }

    @Test
    fun topRowKeysTranslateToF1ThroughF12WhenEnabled() {
        val topRowPairs = listOf(
            158 to KeyEvent.KEYCODE_F1,
            172 to KeyEvent.KEYCODE_F2,
            120 to KeyEvent.KEYCODE_F3,
            372 to KeyEvent.KEYCODE_F4,
            99 to KeyEvent.KEYCODE_F5,
            224 to KeyEvent.KEYCODE_F6,
            225 to KeyEvent.KEYCODE_F7,
            228 to KeyEvent.KEYCODE_F8,
            248 to KeyEvent.KEYCODE_F9,
            113 to KeyEvent.KEYCODE_F10,
            114 to KeyEvent.KEYCODE_F11,
            115 to KeyEvent.KEYCODE_F12,
        )
        val expectedWinScans = listOf(
            0x3B, 0x3C, 0x3D, 0x3E, 0x3F, 0x40, 0x41, 0x42, 0x43, 0x44, 0x57, 0x58,
        )
        topRowPairs.forEachIndexed { idx, (linuxCode, expectedFn) ->
            assertEquals(expectedFn, LinuxKeyMap.toAndroidKeyCode(linuxCode, topRowAsFn = true))
            val mapped = RemoteKeyboardKeyMapper.mapAndroidKey(
                keyCode = KeyEvent.KEYCODE_UNKNOWN,
                hardwareScanCode = linuxCode,
                topRowAsFn = true,
            )
            assertEquals(0x70 + idx, mapped?.vkCode)
            assertEquals(expectedWinScans[idx], mapped?.scanCode)
            assertEquals("F${idx + 1}", mapped?.keyName)
        }
        assertEquals(KeyEvent.KEYCODE_BACK, LinuxKeyMap.toAndroidKeyCode(158, topRowAsFn = false))
        assertEquals(KeyEvent.KEYCODE_HOME, LinuxKeyMap.toAndroidKeyCode(172, topRowAsFn = false))
        assertEquals(KeyEvent.KEYCODE_SYSRQ, LinuxKeyMap.toAndroidKeyCode(99, topRowAsFn = false))
        assertEquals(KeyEvent.KEYCODE_BRIGHTNESS_DOWN, LinuxKeyMap.toAndroidKeyCode(224, topRowAsFn = false))
        assertEquals(KeyEvent.KEYCODE_BRIGHTNESS_UP, LinuxKeyMap.toAndroidKeyCode(225, topRowAsFn = false))
        assertEquals(KeyEvent.KEYCODE_VOLUME_MUTE, LinuxKeyMap.toAndroidKeyCode(113, topRowAsFn = false))
    }

    @Test
    fun controllerDispatchesPowerAndHealCommands() {
        val calls = mutableListOf<String>()
        val probeReply = """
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
            ===POWER_CFG===
            charge_mode=idle
            charge_limit=75
            fan_mode=cool
            perf_profile=performance
            ===POWER_STATE===
            kbd_brightness=40
        """.trimIndent()

        HardwareController.setRunnerForTest(object : ShellRunner {
            override fun run(script: String, timeoutMs: Long): ShellResult {
                calls.add(script)
                return when {
                    script.contains("===META===") -> ShellResult(0, probeReply, "")
                    script.contains("===CPU===") -> ShellResult(0, "===CPU===\n1001|com.example.app|15.0|102400\n===MEM===\n1001|com.example.app|15.0|102400\n", "")
                    script.contains("heal-bentobar") -> ShellResult(0, "OK healed BentoBar (grants=5)", "")
                    else -> ShellResult(0, "OK", "")
                }
            }
        })
        HardwareController.setStateForTest(
            HardwareSnapshot(
                checked = true,
                suGranted = true,
                power = PowerState(installed = true, running = true, cliPath = HardwareCommands.POWER_PRIMARY),
            ),
        )

        HardwareController.setChargeLimit(75)
        assertTrue(calls.contains("${HardwareCommands.POWER_PRIMARY} charge normal 75"))
        HardwareController.setChargeMode(ChargeMode.IDLE)
        assertTrue(calls.contains("${HardwareCommands.POWER_PRIMARY} charge idle 75"))
        HardwareController.setFanMode(FanMode.COOL)
        assertTrue(calls.contains("${HardwareCommands.POWER_PRIMARY} fan cool"))
        HardwareController.setPerfProfile(PerfProfile.PERFORMANCE)
        assertTrue(calls.contains("${HardwareCommands.POWER_PRIMARY} perf performance"))
        HardwareController.setKbdBrightness(40)
        assertTrue(calls.contains("${HardwareCommands.POWER_PRIMARY} kbd 40"))
        HardwareController.setTouchpadRemotePalmEdgeMm(18f)
        assertTrue(calls.contains("${HardwareCommands.TP_PRIMARY} set remote_palm_edge_mm 18.0"))
        HardwareController.setTouchpadUnifiedSpaces(false)
        assertTrue(calls.contains("${HardwareCommands.TP_PRIMARY} set unified_spaces 0"))
        HardwareController.refreshTopProcesses()
        assertEquals(1, HardwareController.snapshot.value.topCpu.size)
        HardwareController.forceStopPackage("com.example.app")
        assertTrue(calls.contains("${HardwareCommands.POWER_PRIMARY} kill com.example.app"))

        var healed = false
        HardwareController.healPermissions { healed = it }
        assertTrue(healed)
        assertTrue(HardwareController.snapshot.value.healMessage.contains("OK healed"))
    }

    @Test
    fun kbdActivityThrottleSpacesPokesAndResetsCleanly() {
        val throttle = ActivityPokeThrottle(minIntervalMs = 5_000L)
        assertTrue(throttle.shouldPoke(1_000L))
        assertFalse(throttle.shouldPoke(1_001L))
        assertFalse(throttle.shouldPoke(5_999L))
        assertTrue(throttle.shouldPoke(6_000L))
        assertFalse(throttle.shouldPoke(6_500L))
        throttle.reset()
        assertTrue(throttle.shouldPoke(6_500L))
    }

    @Test
    fun parseProbeOutputReadsFiveModulesIncludingEthernet() {
        val sample = """
            ===META===
            su_ok=1
            tp_cli=/system/bin/gb_touchpad_ctl
            awake_cli=/system/bin/gb_awake
            lightbar_cli=/system/bin/gb_lightbar
            power_cli=/system/bin/gb_power
            eth_cli=/system/bin/gb_eth
            tp_running=1
            awake_running=1
            lightbar_running=1
            power_running=1
            eth_running=1
            ===ETH_CFG===
            mode=auto
            iface=eth0
            static_ip=192.168.1.235
            prefix_len=24
            gateway=192.168.1.1
            dns=223.5.5.5
            dhcp_timeout_sec=7
            use_default_route=0
            bypass_vpn=1
            vm_nat=1
            ===ETH_STATE===
            iface=eth0
            present=1
            carrier=1
            speed_mbps=1000
            duplex=full
            mac=00:e0:4c:25:00:41
            usb_name=USB 10/100/1000 LAN
            usb_vidpid=0bda:8153
            active_source=static
            active_ip=192.168.1.235
            active_prefix=24
            active_subnet=192.168.1.0/24
            route_active=1
            vm_nat_active=1
        """.trimIndent()

        val snap = HardwareParser.parseProbeOutput(sample, nowMs = 999L)
        assertEquals(5, snap.installedCount)
        assertEquals(5, snap.runningCount)
        assertTrue(snap.ethernet.installed)
        assertTrue(snap.ethernet.running)
        assertEquals(EthernetMode.AUTO, snap.ethernet.mode)
        assertEquals("192.168.1.235", snap.ethernet.staticIp)
        assertEquals(24, snap.ethernet.prefixLen)
        assertEquals("192.168.1.1", snap.ethernet.gateway)
        assertEquals(7, snap.ethernet.dhcpTimeoutSec)
        assertFalse(snap.ethernet.useDefaultRoute)
        assertTrue(snap.ethernet.bypassVpn)
        assertTrue(snap.ethernet.vmNat)
        assertTrue(snap.ethernet.present)
        assertTrue(snap.ethernet.carrier)
        assertEquals(1000, snap.ethernet.speedMbps)
        assertEquals("full", snap.ethernet.duplex)
        assertEquals("static", snap.ethernet.activeSource)
        assertEquals("192.168.1.235", snap.ethernet.activeIp)
        assertTrue(snap.ethernet.routeActive)
        assertTrue(snap.ethernet.vmNatActive)
    }

    @Test
    fun ethernetValidatorsAndCommandBuildersEnforceSafety() {
        assertTrue(HardwareParser.isValidIpv4("192.168.1.235"))
        assertTrue(HardwareParser.isValidIpv4("10.0.0.1"))
        assertFalse(HardwareParser.isValidIpv4("127.0.0.1"))
        assertFalse(HardwareParser.isValidIpv4("0.0.0.0"))
        assertFalse(HardwareParser.isValidIpv4("256.1.1.1"))
        assertFalse(HardwareParser.isValidIpv4("192.168.01.1"))
        assertFalse(HardwareParser.isValidIpv4("192.168.1.235;id"))

        assertEquals("192.168.1.235" to 24, HardwareParser.parseCidrOrIp("192.168.1.235/24"))
        assertEquals("192.168.1.200" to 24, HardwareParser.parseCidrOrIp("192.168.1.200", 24))
        assertNull(HardwareParser.parseCidrOrIp("192.168.1.235/32"))
        assertNull(HardwareParser.parseCidrOrIp("bad/24"))

        val eth = HardwareCommands.ETH_PRIMARY
        assertEquals("$eth static", HardwareParser.buildEthernetModeCmd(eth, EthernetMode.STATIC))
        assertNull(HardwareParser.buildEthernetModeCmd("/tmp/evil", EthernetMode.STATIC))
        assertEquals("$eth set cidr 192.168.1.235/24", HardwareParser.buildEthernetSetCidrCmd(eth, "192.168.1.235/24"))
        assertNull(HardwareParser.buildEthernetSetCidrCmd(eth, "192.168.1.235;rm -rf /"))
        assertEquals("$eth set gateway none", HardwareParser.buildEthernetSetGatewayCmd(eth, ""))
        assertEquals("$eth set gateway 192.168.1.1", HardwareParser.buildEthernetSetGatewayCmd(eth, "192.168.1.1"))
        assertNull(HardwareParser.buildEthernetSetGatewayCmd(eth, "192.168.1.1 && id"))
        assertEquals("$eth set dhcp_timeout_sec 8", HardwareParser.buildEthernetSetKeyCmd(eth, "dhcp_timeout_sec", 8))
        assertNull(HardwareParser.buildEthernetSetKeyCmd(eth, "dhcp_timeout_sec", 2))
        assertEquals("$eth set vm_nat 1", HardwareParser.buildEthernetSetKeyCmd(eth, "vm_nat", 1))
        assertNull(HardwareParser.buildEthernetSetKeyCmd(eth, "unknown", 1))
        assertEquals("$eth reapply", HardwareParser.buildEthernetReapplyCmd(eth))
    }

    @Test
    fun ethernetControllerDispatchesValidatedCommands() {
        val calls = mutableListOf<String>()
        HardwareController.setRunnerForTest(object : ShellRunner {
            override fun run(script: String, timeoutMs: Long): ShellResult {
                calls.add(script)
                return if (script.contains("===META===")) {
                    ShellResult(0, "===META===\nsu_ok=1\neth_cli=${HardwareCommands.ETH_PRIMARY}\neth_running=1\n===ETH_CFG===\nmode=static\nstatic_ip=192.168.1.235\nprefix_len=24\n", "")
                } else {
                    ShellResult(0, "OK", "")
                }
            }
        })
        HardwareController.setStateForTest(
            HardwareSnapshot(
                checked = true,
                suGranted = true,
                ethernet = EthernetState(installed = true, running = true, cliPath = HardwareCommands.ETH_PRIMARY),
            ),
        )
        val eth = HardwareCommands.ETH_PRIMARY
        HardwareController.setEthernetMode(EthernetMode.STATIC)
        assertTrue(calls.contains("$eth static"))
        HardwareController.setEthernetCidr("192.168.1.236/24")
        assertTrue(calls.contains("$eth set cidr 192.168.1.236/24"))
        HardwareController.setEthernetGateway("192.168.1.1")
        assertTrue(calls.contains("$eth set gateway 192.168.1.1"))
        HardwareController.setEthernetDhcpTimeoutSec(10)
        assertTrue(calls.contains("$eth set dhcp_timeout_sec 10"))
        HardwareController.setEthernetBypassVpn(false)
        assertTrue(calls.contains("$eth set bypass_vpn 0"))
        HardwareController.setEthernetVmNat(true)
        assertTrue(calls.contains("$eth set vm_nat 1"))
        HardwareController.setEthernetUseDefaultRoute(false)
        assertTrue(calls.contains("$eth set use_default_route 0"))
        HardwareController.reapplyEthernet()
        assertTrue(calls.contains("$eth reapply"))
    }
}
