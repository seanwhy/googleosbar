package com.meridian11.books.bentobar.hardware

import android.os.Build
import com.meridian11.books.bentobar.items.Background
import com.meridian11.books.bentobar.items.Ticker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.Executor

/**
 * Coordinates privileged status reads and configuration updates for the companion hardware
 * modules (`gb_touchpad`, `gb_awake`, `gb_lightbar`, `gb_power`) without opening any network
 * or IPC connections.
 */
object HardwareController {
    private val _snapshot = MutableStateFlow(HardwareSnapshot())
    val snapshot: StateFlow<HardwareSnapshot> = _snapshot.asStateFlow()

    @Volatile private var runner: ShellRunner = SuShellRunner
    @Volatile private var customRunnerSet = false

    private val inlineExecutor = Executor { it.run() }

    private fun executor(): Executor =
        if (customRunnerSet) inlineExecutor else runCatching { Background.executor("hardware") }.getOrElse { inlineExecutor }

    private fun isRobolectric(): Boolean =
        runCatching { Build.FINGERPRINT.equals("robolectric", ignoreCase = true) }.getOrDefault(false)

    private fun notifyTicker(extraType: String? = null) {
        if (!customRunnerSet) {
            runCatching { Ticker.refresh("hardware") }
            if (extraType != null) runCatching { Ticker.refresh(extraType) }
        }
    }

    private fun nowMs(): Long = System.currentTimeMillis()

    fun refreshIfStale(maxAgeMs: Long = 4_000L) {
        if (isRobolectric() && !customRunnerSet) return
        val snap = _snapshot.value
        if (snap.busy) return
        if (snap.checked && nowMs() - snap.lastUpdatedMs < maxAgeMs) return
        refresh()
    }

    fun refresh() {
        if (isRobolectric() && !customRunnerSet) return
        val current = _snapshot.value
        if (current.busy) return
        _snapshot.value = current.copy(busy = true, error = "")

        executor().execute {
            runProbeLocked()
        }
    }

    private fun runProbeLocked() {
        val result = runner.run(HardwareCommands.PROBE_SCRIPT, timeoutMs = 5_000L)
        val prev = _snapshot.value
        if (result.exitCode == 0 && result.stdout.contains("su_ok=1")) {
            val parsed = HardwareParser.parseProbeOutput(result.stdout, nowMs())
            _snapshot.value = parsed.copy(
                busy = false,
                demoRunning = prev.demoRunning,
                topCpu = prev.topCpu,
                topMem = prev.topMem,
                healMessage = prev.healMessage,
            )
        } else {
            val err = result.stderr.trim().ifEmpty {
                if (result.exitCode == -124) "timeout" else "exit_${result.exitCode}"
            }
            _snapshot.value = prev.copy(
                checked = true,
                busy = false,
                suGranted = false,
                error = err,
                lastUpdatedMs = nowMs(),
            )
        }
        notifyTicker()
    }

    private fun executeValidated(
        cmd: String?,
        optimistic: (HardwareSnapshot) -> HardwareSnapshot,
        timeoutMs: Long = 5_000L,
        markDemo: Boolean = false,
        extraRefreshType: String? = null,
    ) {
        if (cmd == null) return
        val prev = _snapshot.value
        _snapshot.value = optimistic(prev).let {
            if (markDemo) it.copy(demoRunning = true, error = "") else it.copy(error = "")
        }
        notifyTicker(extraRefreshType)

        executor().execute {
            val result = runner.run(cmd, timeoutMs = timeoutMs)
            if (result.exitCode != 0) {
                val err = result.stderr.trim().ifEmpty { "exit_${result.exitCode}" }
                _snapshot.value = _snapshot.value.copy(
                    error = err,
                    demoRunning = false,
                )
            } else if (markDemo) {
                _snapshot.value = _snapshot.value.copy(demoRunning = false)
            }
            runProbeLocked()
            if (extraRefreshType != null) notifyTicker(extraRefreshType)
        }
    }

    private fun effectiveTpCli(): String =
        _snapshot.value.touchpad.cliPath.ifEmpty { HardwareCommands.TP_PRIMARY }

    private fun effectiveAwakeCli(): String =
        _snapshot.value.awake.cliPath.ifEmpty { HardwareCommands.AWAKE_PRIMARY }

    private fun effectiveLightbarCli(): String =
        _snapshot.value.lightbar.cliPath.ifEmpty { HardwareCommands.LIGHTBAR_PRIMARY }

    private fun effectivePowerCli(): String =
        _snapshot.value.power.cliPath.ifEmpty { HardwareCommands.POWER_PRIMARY }

    private fun effectiveEthCli(): String =
        _snapshot.value.ethernet.cliPath.ifEmpty { HardwareCommands.ETH_PRIMARY }

    // --- Touchpad controls ---

    private fun setTpBool(
        key: String,
        on: Boolean,
        update: (TouchpadConfig) -> TouchpadConfig,
    ) {
        val cmd = HardwareParser.buildTouchpadSetCmd(effectiveTpCli(), key, if (on) "1" else "0")
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(touchpad = snap.touchpad.copy(config = update(snap.touchpad.config)))
        })
    }

    fun setTouchpadEnabled(on: Boolean) = setTpBool("enabled", on) { it.copy(enabled = on) }
    fun setTouchpadPassthrough(on: Boolean) = setTpBool("passthrough", on) { it.copy(passthrough = on) }
    fun setTouchpadThreeFingerDrag(on: Boolean) = setTpBool("three_finger_drag", on) { it.copy(threeFingerDrag = on) }
    fun setTouchpadTipTapEnabled(on: Boolean) = setTpBool("tiptap_enabled", on) { it.copy(tiptapEnabled = on) }
    fun setTouchpadDwtEnabled(on: Boolean) = setTpBool("dwt_enabled", on) { it.copy(dwtEnabled = on) }
    fun setTouchpadNaturalSwipe(on: Boolean) = setTpBool("natural_desk_swipe", on) { it.copy(naturalDeskSwipe = on) }
    fun setTouchpadUnifiedSpaces(on: Boolean) = setTpBool("unified_spaces", on) { it.copy(unifiedSpaces = on) }

    fun setTouchpadDragReleaseMs(ms: Int) {
        val clamped = ms.coerceIn(0, 1000)
        val cmd = HardwareParser.buildTouchpadSetCmd(effectiveTpCli(), "three_finger_drag_release_ms", clamped.toString())
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(touchpad = snap.touchpad.copy(config = snap.touchpad.config.copy(threeFingerDragReleaseMs = clamped)))
        })
    }

    fun setTouchpadDragSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.3f, 3.0f)
        val text = String.format(Locale.US, "%.1f", clamped)
        val cmd = HardwareParser.buildTouchpadSetCmd(effectiveTpCli(), "three_finger_drag_speed", text)
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(touchpad = snap.touchpad.copy(config = snap.touchpad.config.copy(threeFingerDragSpeed = text.toFloat())))
        })
    }

    fun setTouchpadDwtTimeoutMs(ms: Int) {
        val clamped = ms.coerceIn(0, 1000)
        val cmd = HardwareParser.buildTouchpadSetCmd(effectiveTpCli(), "dwt_timeout_ms", clamped.toString())
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(touchpad = snap.touchpad.copy(config = snap.touchpad.config.copy(dwtTimeoutMs = clamped)))
        })
    }

    fun setTouchpadPalmEdgeMm(mm: Float) {
        val clamped = mm.coerceIn(0f, 15f)
        val text = String.format(Locale.US, "%.1f", clamped)
        val cmd = HardwareParser.buildTouchpadSetCmd(effectiveTpCli(), "palm_edge_mm", text)
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(touchpad = snap.touchpad.copy(config = snap.touchpad.config.copy(palmEdgeMm = text.toFloat())))
        })
    }

    fun setTouchpadRemotePalmEdgeMm(mm: Float) {
        val clamped = mm.coerceIn(0f, 30f)
        val text = String.format(Locale.US, "%.1f", clamped)
        val cmd = HardwareParser.buildTouchpadSetCmd(effectiveTpCli(), "remote_palm_edge_mm", text)
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(touchpad = snap.touchpad.copy(config = snap.touchpad.config.copy(remotePalmEdgeMm = text.toFloat())))
        })
    }

    fun setTouchpadKbdAutoOffSec(sec: Int) {
        val clamped = sec.coerceIn(0, 300)
        val cmd = HardwareParser.buildTouchpadSetCmd(effectiveTpCli(), "kbd_auto_off_sec", clamped.toString())
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(touchpad = snap.touchpad.copy(config = snap.touchpad.config.copy(kbdAutoOffSec = clamped)))
        })
    }

    fun setTouchpadMinSwipeMm(mm: Float) {
        val clamped = mm.coerceIn(4f, 50f)
        val text = String.format(Locale.US, "%.1f", clamped)
        val cmd = HardwareParser.buildTouchpadSetCmd(effectiveTpCli(), "min_swipe_mm", text)
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(touchpad = snap.touchpad.copy(config = snap.touchpad.config.copy(minSwipeMm = text.toFloat())))
        })
    }

    fun setTouchpadAction(key: String, action: TouchpadAction) {
        val cmd = HardwareParser.buildTouchpadSetCmd(effectiveTpCli(), key, action.cli)
        executeValidated(cmd, optimistic = { snap ->
            val cfg = snap.touchpad.config
            val next = when (key) {
                "tiptap_left" -> cfg.copy(tiptapLeft = action)
                "tiptap_right" -> cfg.copy(tiptapRight = action)
                "three_finger_tap" -> cfg.copy(threeFingerTap = action)
                "four_finger_tap" -> cfg.copy(fourFingerTap = action)
                "g4_left" -> cfg.copy(g4Left = action)
                "g4_right" -> cfg.copy(g4Right = action)
                "g4_up" -> cfg.copy(g4Up = action)
                "g4_down" -> cfg.copy(g4Down = action)
                "pinch_in" -> cfg.copy(pinchIn = action)
                "pinch_out" -> cfg.copy(pinchOut = action)
                else -> cfg
            }
            snap.copy(touchpad = snap.touchpad.copy(config = next))
        })
    }

    fun testTouchpadAction(action: TouchpadAction) {
        val cmd = HardwareParser.buildTouchpadTestCmd(effectiveTpCli(), action) ?: return
        executor().execute {
            runner.run(cmd, timeoutMs = 4_000L)
        }
    }

    // --- Keep-Awake controls ---

    fun setAwakeMode(mode: AwakeMode) {
        val cmd = HardwareParser.buildAwakeModeCmd(effectiveAwakeCli(), mode)
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(awake = snap.awake.copy(mode = mode))
        })
    }

    fun setAwakeDisableDoze(on: Boolean) {
        val cmd = HardwareParser.buildAwakeSetCmd(effectiveAwakeCli(), "disable_doze", if (on) "1" else "0")
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(awake = snap.awake.copy(disableDoze = on))
        })
    }

    fun setAwakeWifiReconnect(on: Boolean) {
        val cmd = HardwareParser.buildAwakeSetCmd(effectiveAwakeCli(), "wifi_reconnect", if (on) "1" else "0")
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(awake = snap.awake.copy(wifiReconnect = on))
        })
    }

    fun setAwakeMaxTempC(tempC: Int) {
        val normalized = if (tempC <= 0) 0 else tempC.coerceIn(35, 60)
        val cmd = HardwareParser.buildAwakeSetCmd(effectiveAwakeCli(), "max_temp_c", normalized.toString())
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(awake = snap.awake.copy(maxTempC = normalized))
        })
    }

    fun setAwakeUnplugGraceMs(ms: Int) {
        val clamped = ms.coerceIn(0, 10000)
        val cmd = HardwareParser.buildAwakeSetCmd(effectiveAwakeCli(), "unplug_grace_ms", clamped.toString())
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(awake = snap.awake.copy(unplugGraceMs = clamped))
        })
    }

    fun setAwakeMinPowerW(watts: Int) {
        val clamped = watts.coerceIn(0, 100)
        val cmd = HardwareParser.buildAwakeSetCmd(effectiveAwakeCli(), "min_power_w", clamped.toString())
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(awake = snap.awake.copy(minPowerW = clamped))
        })
    }

    // --- Lightbar controls ---

    fun setLightbarMode(mode: LightbarMode) {
        val cmd = HardwareParser.buildLightbarModeCmd(effectiveLightbarCli(), mode)
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(lightbar = snap.lightbar.copy(mode = mode))
        })
    }

    fun setLightbarAcOnly(on: Boolean) {
        val cmd = HardwareParser.buildLightbarSetCmd(effectiveLightbarCli(), "ac_only", if (on) "1" else "0")
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(lightbar = snap.lightbar.copy(acOnly = on))
        })
    }

    fun setLightbarStyle(style: LightbarStyle) {
        val cmd = HardwareParser.buildLightbarSetCmd(effectiveLightbarCli(), "style", style.cli)
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(lightbar = snap.lightbar.copy(style = style))
        })
    }

    fun setLightbarMinBrightness(pct: Int) {
        val clamped = pct.coerceIn(5, 100).coerceAtMost(_snapshot.value.lightbar.maxBrightness)
        val cmd = HardwareParser.buildLightbarSetCmd(effectiveLightbarCli(), "min_brightness", clamped.toString())
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(lightbar = snap.lightbar.copy(minBrightness = clamped))
        })
    }

    fun setLightbarMaxBrightness(pct: Int) {
        val clamped = pct.coerceIn(10, 100).coerceAtLeast(_snapshot.value.lightbar.minBrightness)
        val cmd = HardwareParser.buildLightbarSetCmd(effectiveLightbarCli(), "max_brightness", clamped.toString())
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(lightbar = snap.lightbar.copy(maxBrightness = clamped))
        })
    }

    fun setLightbarPollMs(ms: Int) {
        val clamped = ms.coerceIn(100, 5000)
        val cmd = HardwareParser.buildLightbarSetCmd(effectiveLightbarCli(), "poll_ms", clamped.toString())
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(lightbar = snap.lightbar.copy(pollMs = clamped))
        })
    }

    fun setLightbarThermalAlertC(tempC: Int) {
        val normalized = if (tempC <= 0) 0 else tempC.coerceIn(35, 60)
        val cmd = HardwareParser.buildLightbarSetCmd(effectiveLightbarCli(), "thermal_alert_c", normalized.toString())
        executeValidated(cmd, optimistic = { snap ->
            snap.copy(lightbar = snap.lightbar.copy(thermalAlertC = normalized))
        })
    }

    fun runLightbarDemo() {
        if (_snapshot.value.demoRunning) return
        val cmd = HardwareParser.buildLightbarDemoCmd(effectiveLightbarCli())
        executeValidated(cmd, optimistic = { it }, timeoutMs = 15_000L, markDemo = true)
    }

    fun restoreLightbarAuto() {
        val cmd = HardwareParser.buildLightbarAutoCmd(effectiveLightbarCli())
        executeValidated(cmd, optimistic = { it })
    }

    // --- Power, Fan, Performance, Keyboard Backlight, Processes & Heal ---

    fun setChargeMode(mode: ChargeMode) {
        val limit = _snapshot.value.power.chargeLimit.coerceIn(60, 100)
        val cmd = HardwareParser.buildPowerChargeCmd(effectivePowerCli(), mode, limit)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(
                    power = snap.power.copy(
                        chargeMode = mode,
                        topupActive = mode == ChargeMode.TOPUP,
                    ),
                )
            },
            extraRefreshType = "battery",
        )
    }

    fun setChargeLimit(limit: Int) {
        val clamped = limit.coerceIn(60, 100)
        val mode = if (_snapshot.value.power.chargeMode == ChargeMode.IDLE) ChargeMode.IDLE else ChargeMode.NORMAL
        val cmd = HardwareParser.buildPowerChargeCmd(effectivePowerCli(), mode, clamped)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(power = snap.power.copy(chargeMode = mode, chargeLimit = clamped))
            },
            extraRefreshType = "battery",
        )
    }

    fun triggerTopUp() = setChargeMode(ChargeMode.TOPUP)

    fun setFanMode(mode: FanMode) {
        val cmd = HardwareParser.buildPowerFanCmd(effectivePowerCli(), mode)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(power = snap.power.copy(fanMode = mode, fanFailsafeTripped = false))
            },
            extraRefreshType = "heat",
        )
    }

    fun setPerfProfile(profile: PerfProfile) {
        val cmd = HardwareParser.buildPowerPerfCmd(effectivePowerCli(), profile)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(power = snap.power.copy(perfProfile = profile))
            },
            extraRefreshType = "cpu",
        )
    }

    fun setKbdBrightness(brightness: Int) {
        val clamped = brightness.coerceIn(0, 100)
        val cmd = HardwareParser.buildPowerKbdCmd(effectivePowerCli(), clamped)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(power = snap.power.copy(kbdBrightness = clamped))
            },
            extraRefreshType = "keylight",
        )
    }

    // --- USB Ethernet controls ---

    fun setEthernetMode(mode: EthernetMode) {
        val cmd = HardwareParser.buildEthernetModeCmd(effectiveEthCli(), mode)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(ethernet = snap.ethernet.copy(mode = mode))
            },
            extraRefreshType = "network",
        )
    }

    fun setEthernetCidr(raw: String) {
        val fallbackPrefix = _snapshot.value.ethernet.prefixLen.coerceIn(8, 30)
        val parsed = HardwareParser.parseCidrOrIp(raw, fallbackPrefix) ?: return
        val cmd = HardwareParser.buildEthernetSetCidrCmd(effectiveEthCli(), raw, fallbackPrefix)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(ethernet = snap.ethernet.copy(staticIp = parsed.first, prefixLen = parsed.second))
            },
            extraRefreshType = "network",
        )
    }

    fun setEthernetGateway(raw: String) {
        val clean = raw.trim().let { if (it.equals("none", ignoreCase = true)) "" else it }
        if (clean.isNotEmpty() && !HardwareParser.isValidIpv4(clean)) return
        val cmd = HardwareParser.buildEthernetSetGatewayCmd(effectiveEthCli(), raw)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(ethernet = snap.ethernet.copy(gateway = clean))
            },
            extraRefreshType = "network",
        )
    }

    fun setEthernetDhcpTimeoutSec(sec: Int) {
        val clamped = sec.coerceIn(3, 30)
        val cmd = HardwareParser.buildEthernetSetKeyCmd(effectiveEthCli(), "dhcp_timeout_sec", clamped)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(ethernet = snap.ethernet.copy(dhcpTimeoutSec = clamped))
            },
            extraRefreshType = "network",
        )
    }

    fun setEthernetUseDefaultRoute(on: Boolean) {
        val cmd = HardwareParser.buildEthernetSetKeyCmd(effectiveEthCli(), "use_default_route", if (on) 1 else 0)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(ethernet = snap.ethernet.copy(useDefaultRoute = on))
            },
            extraRefreshType = "network",
        )
    }

    fun setEthernetBypassVpn(on: Boolean) {
        val cmd = HardwareParser.buildEthernetSetKeyCmd(effectiveEthCli(), "bypass_vpn", if (on) 1 else 0)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(ethernet = snap.ethernet.copy(bypassVpn = on))
            },
            extraRefreshType = "network",
        )
    }

    fun setEthernetVmNat(on: Boolean) {
        val cmd = HardwareParser.buildEthernetSetKeyCmd(effectiveEthCli(), "vm_nat", if (on) 1 else 0)
        executeValidated(
            cmd = cmd,
            optimistic = { snap ->
                snap.copy(ethernet = snap.ethernet.copy(vmNat = on))
            },
            extraRefreshType = "network",
        )
    }

    fun reapplyEthernet() {
        val cmd = HardwareParser.buildEthernetReapplyCmd(effectiveEthCli())
        executeValidated(
            cmd = cmd,
            optimistic = { it },
            extraRefreshType = "network",
        )
    }

    fun refreshTopProcesses() {
        if (isRobolectric() && !customRunnerSet) return
        val cmd = HardwareParser.buildPowerTopBatchCmd(effectivePowerCli()) ?: return
        executor().execute {
            val result = runner.run(cmd, timeoutMs = 5_000L)
            if (result.exitCode == 0) {
                val sections = HardwareParser.splitSections(result.stdout)
                val cpu = HardwareParser.parseTopProcesses(sections["CPU"].orEmpty())
                val mem = HardwareParser.parseTopProcesses(sections["MEM"].orEmpty())
                _snapshot.value = _snapshot.value.copy(topCpu = cpu, topMem = mem)
                notifyTicker("cpu")
                notifyTicker("memory")
            }
        }
    }

    fun forceStopPackage(pkg: String) {
        val cmd = HardwareParser.buildPowerKillCmd(effectivePowerCli(), pkg) ?: return
        executor().execute {
            runner.run(cmd, timeoutMs = 5_000L)
            refreshTopProcesses()
        }
    }

    fun healPermissions(onComplete: (Boolean) -> Unit = {}) {
        if (isRobolectric() && !customRunnerSet) {
            onComplete(false)
            return
        }
        val cmd = HardwareParser.buildPowerHealCmd(effectivePowerCli()) ?: run {
            onComplete(false)
            return
        }
        executor().execute {
            val result = runner.run(cmd, timeoutMs = 10_000L)
            val ok = result.exitCode == 0 && result.stdout.contains("OK")
            val msg = if (ok) result.stdout.trim() else result.stderr.trim().ifEmpty { "exit_${result.exitCode}" }
            _snapshot.value = _snapshot.value.copy(healMessage = msg, error = if (ok) "" else msg)
            runProbeLocked()
            if (customRunnerSet) {
                onComplete(ok)
            } else {
                Background.onMain { onComplete(ok) }
            }
        }
    }

    // --- Test hooks ---

    internal fun setStateForTest(snapshot: HardwareSnapshot) {
        _snapshot.value = snapshot
    }

    internal fun setRunnerForTest(testRunner: ShellRunner?) {
        if (testRunner == null) {
            runner = SuShellRunner
            customRunnerSet = false
        } else {
            runner = testRunner
            customRunnerSet = true
        }
    }

    internal fun resetForTest() {
        runner = SuShellRunner
        customRunnerSet = false
        _snapshot.value = HardwareSnapshot()
    }
}
