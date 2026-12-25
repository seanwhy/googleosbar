package com.meridian11.books.bentobar.hardware

import androidx.compose.runtime.Immutable
import java.util.Locale

enum class AwakeMode(val cli: String) {
    AC("ac"),
    ON("on"),
    OFF("off");

    companion object {
        fun fromCli(raw: String?): AwakeMode =
            entries.firstOrNull { it.cli.equals(raw?.trim(), ignoreCase = true) } ?: AC
    }
}

enum class LightbarMode(val cli: String) {
    LID("lid"),
    ALWAYS("always"),
    OFF("off");

    companion object {
        fun fromCli(raw: String?): LightbarMode =
            entries.firstOrNull { it.cli.equals(raw?.trim(), ignoreCase = true) } ?: LID
    }
}

enum class LightbarStyle(val cli: String) {
    GRADIENT("gradient"),
    METER("meter");

    companion object {
        fun fromCli(raw: String?): LightbarStyle =
            entries.firstOrNull { it.cli.equals(raw?.trim(), ignoreCase = true) } ?: GRADIENT
    }
}

enum class ChargeMode(val cli: String) {
    NORMAL("normal"),
    IDLE("idle"),
    TOPUP("topup");

    companion object {
        fun fromCli(raw: String?): ChargeMode =
            entries.firstOrNull { it.cli.equals(raw?.trim(), ignoreCase = true) } ?: NORMAL
    }
}

enum class FanMode(val cli: String) {
    AUTO("auto"),
    QUIET("quiet"),
    BALANCED("balanced"),
    COOL("cool"),
    MAX("max");

    companion object {
        fun fromCli(raw: String?): FanMode =
            entries.firstOrNull { it.cli.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

enum class PerfProfile(val cli: String) {
    POWERSAVE("powersave"),
    BALANCED("balanced"),
    PERFORMANCE("performance");

    companion object {
        fun fromCli(raw: String?): PerfProfile =
            entries.firstOrNull { it.cli.equals(raw?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

enum class EthernetMode(val cli: String) {
    AUTO("auto"),
    STATIC("static"),
    DHCP("dhcp"),
    OFF("off");

    companion object {
        fun fromCli(raw: String?): EthernetMode =
            entries.firstOrNull { it.cli.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

enum class TouchpadAction(val cli: String) {
    NONE("none"),
    BACK("back"),
    FORWARD("forward"),
    PREV_DESK("prev_desk"),
    NEXT_DESK("next_desk"),
    OVERVIEW("overview"),
    SHOW_DESKTOP("show_desktop"),
    HOME("home"),
    ALL_APPS("all_apps"),
    NOTIFICATIONS("notifications"),
    QUICK_SETTINGS("quick_settings"),
    SNAP_LEFT("snap_left"),
    SNAP_RIGHT("snap_right"),
    MAXIMIZE("maximize"),
    MINIMIZE("minimize"),
    MOVE_WIN_PREV_DESK("move_win_prev_desk"),
    MOVE_WIN_NEXT_DESK("move_win_next_desk"),
    SCREENSHOT("screenshot"),
    LOCK_SCREEN("lock_screen"),
    MIDDLE_CLICK("middle_click"),
    TOGGLE_FULLSCREEN("toggle_fullscreen");

    companion object {
        fun fromCli(raw: String?): TouchpadAction =
            entries.firstOrNull { it.cli.equals(raw?.trim(), ignoreCase = true) } ?: NONE
    }
}

@Immutable
data class TouchpadConfig(
    val enabled: Boolean = true,
    val passthrough: Boolean = false,
    val threeFingerDrag: Boolean = true,
    val threeFingerDragReleaseMs: Int = 300,
    val threeFingerDragSpeed: Float = 1.0f,
    val tiptapEnabled: Boolean = true,
    val tiptapLeft: TouchpadAction = TouchpadAction.BACK,
    val tiptapRight: TouchpadAction = TouchpadAction.FORWARD,
    val threeFingerTap: TouchpadAction = TouchpadAction.MIDDLE_CLICK,
    val fourFingerTap: TouchpadAction = TouchpadAction.BACK,
    val dwtEnabled: Boolean = true,
    val dwtTimeoutMs: Int = 250,
    val palmEdgeMm: Float = 0f,
    val remotePalmEdgeMm: Float = 14f,
    val kbdAutoOffSec: Int = 0,
    val minSwipeMm: Float = 14f,
    val naturalDeskSwipe: Boolean = true,
    val unifiedSpaces: Boolean = true,
    val g4Left: TouchpadAction = TouchpadAction.NEXT_DESK,
    val g4Right: TouchpadAction = TouchpadAction.PREV_DESK,
    val g4Up: TouchpadAction = TouchpadAction.OVERVIEW,
    val g4Down: TouchpadAction = TouchpadAction.TOGGLE_FULLSCREEN,
    val pinchIn: TouchpadAction = TouchpadAction.ALL_APPS,
    val pinchOut: TouchpadAction = TouchpadAction.SHOW_DESKTOP,
)

@Immutable
data class TouchpadState(
    val installed: Boolean = false,
    val running: Boolean = false,
    val cliPath: String = "",
    val config: TouchpadConfig = TouchpadConfig(),
)

@Immutable
data class AwakeState(
    val installed: Boolean = false,
    val running: Boolean = false,
    val cliPath: String = "",
    val mode: AwakeMode = AwakeMode.AC,
    val disableDoze: Boolean = true,
    val wifiReconnect: Boolean = true,
    val maxTempC: Int = 45,
    val thermalHysteresisC: Int = 4,
    val unplugGraceMs: Int = 1500,
    val minPowerW: Int = 0,
    val powered: Boolean = false,
    val maxPowerW: Float = 0f,
    val capacityPct: Int = -1,
    val batteryStatus: String = "",
    val tempC: Float = 0f,
    val wantAwake: Boolean = false,
    val thermalTripped: Boolean = false,
    val wakelockActive: Boolean = false,
    val dozeDisabled: Boolean = false,
    val wlanOperState: String = "",
    val wifiRecovering: Boolean = false,
)

@Immutable
data class LightbarState(
    val installed: Boolean = false,
    val running: Boolean = false,
    val cliPath: String = "",
    val mode: LightbarMode = LightbarMode.LID,
    val style: LightbarStyle = LightbarStyle.GRADIENT,
    val minBrightness: Int = 35,
    val maxBrightness: Int = 70,
    val pollMs: Int = 500,
    val thermalAlertC: Int = 44,
    val acOnly: Boolean = true,
    val active: Boolean = false,
    val lidClosed: Boolean = false,
    val powered: Boolean = false,
    val loadPct: Float = 0f,
    val tempC: Float = 0f,
    val rgbR: Int = 0,
    val rgbG: Int = 0,
    val rgbB: Int = 0,
)

@Immutable
data class PowerState(
    val installed: Boolean = false,
    val running: Boolean = false,
    val cliPath: String = "",
    val chargeMode: ChargeMode = ChargeMode.NORMAL,
    val chargeLimit: Int = 80,
    val topupActive: Boolean = false,
    val batteryHealthPct: Float = 0f,
    val cycleCount: Int = 0,
    val chargeFullMah: Int = 0,
    val chargeDesignMah: Int = 0,
    val batteryWatts: Float = 0f,
    val usb0Online: Boolean = false,
    val usb0Watts: Float = 0f,
    val usb0MaxWatts: Int = 0,
    val usb1Online: Boolean = false,
    val usb1Watts: Float = 0f,
    val usb1MaxWatts: Int = 0,
    val fanMode: FanMode = FanMode.AUTO,
    val fanDuty: Int = 45,
    val fanFailsafeC: Int = 72,
    val fan0Rpm: Int = 0,
    val fan1Rpm: Int = 0,
    val fanFailsafeTripped: Boolean = false,
    val tempPmicC: Int = 0,
    val tempAmbientC: Int = 0,
    val tempSsdC: Int = 0,
    val tempChargerC: Int = 0,
    val perfProfile: PerfProfile = PerfProfile.BALANCED,
    val cpuGov: String = "walt",
    val gpuBusyPct: Int = 0,
    val kbdBrightness: Int = 0,
    val kbdMaxBrightness: Int = 100,
)

@Immutable
data class EthernetState(
    val installed: Boolean = false,
    val running: Boolean = false,
    val cliPath: String = "",
    val mode: EthernetMode = EthernetMode.AUTO,
    val iface: String = "eth0",
    val staticIp: String = "192.168.1.235",
    val prefixLen: Int = 24,
    val gateway: String = "192.168.1.1",
    val dns: String = "223.5.5.5",
    val dhcpTimeoutSec: Int = 5,
    val useDefaultRoute: Boolean = false,
    val bypassVpn: Boolean = true,
    val vmNat: Boolean = true,
    val present: Boolean = false,
    val carrier: Boolean = false,
    val speedMbps: Int = 0,
    val duplex: String = "",
    val mac: String = "",
    val usbName: String = "",
    val usbVidPid: String = "",
    val activeSource: String = "none",
    val activeIp: String = "",
    val activePrefix: Int = 0,
    val activeSubnet: String = "",
    val routeActive: Boolean = false,
    val vmNatActive: Boolean = false,
)

@Immutable
data class TopProcess(
    val pid: Int,
    val name: String,
    val cpuPct: Float,
    val rssKb: Long,
) {
    val isStoppablePackage: Boolean
        get() = HardwareParser.isKillablePackage(name)
}

@Immutable
data class HardwareSnapshot(
    val checked: Boolean = false,
    val busy: Boolean = false,
    val demoRunning: Boolean = false,
    val suGranted: Boolean = false,
    val error: String = "",
    val touchpad: TouchpadState = TouchpadState(),
    val awake: AwakeState = AwakeState(),
    val lightbar: LightbarState = LightbarState(),
    val power: PowerState = PowerState(),
    val ethernet: EthernetState = EthernetState(),
    val kbdGrabCli: String = "",
    val topCpu: List<TopProcess> = emptyList(),
    val topMem: List<TopProcess> = emptyList(),
    val healMessage: String = "",
    val lastUpdatedMs: Long = 0L,
) {
    val anyInstalled: Boolean
        get() = touchpad.installed || awake.installed || lightbar.installed || power.installed || ethernet.installed

    val runningCount: Int
        get() = listOf(touchpad.running, awake.running, lightbar.running, power.running, ethernet.running).count { it }

    val installedCount: Int
        get() = listOf(touchpad.installed, awake.installed, lightbar.installed, power.installed, ethernet.installed).count { it }
}

/**
 * Pure parsers and strictly allow-listed command builders for companion modules.
 * Keeping every CLI argument validated here prevents arbitrary shell interpolation.
 */
object HardwareParser {
    private val SAFE_VALUE_RE = Regex("^[a-z0-9_.]{1,32}$")
    private val SAFE_PKG_RE = Regex("^[a-zA-Z0-9._]{3,128}$")
    private val ACTION_CLI_SET = TouchpadAction.entries.map { it.cli }.toSet()

    private val PROTECTED_PACKAGES = setOf(
        "android",
        "system_server",
        "surfaceflinger",
        "com.android.phone",
        "com.android.settings",
        "com.meridian11.books.bentobar",
    )

    private val ALLOWED_TP_PATHS = setOf(
        HardwareCommands.TP_PRIMARY,
        HardwareCommands.TP_FALLBACK,
    )
    private val ALLOWED_AWAKE_PATHS = setOf(
        HardwareCommands.AWAKE_PRIMARY,
        HardwareCommands.AWAKE_FALLBACK,
    )
    private val ALLOWED_LIGHTBAR_PATHS = setOf(
        HardwareCommands.LIGHTBAR_PRIMARY,
        HardwareCommands.LIGHTBAR_FALLBACK,
    )
    private val ALLOWED_POWER_PATHS = setOf(
        HardwareCommands.POWER_PRIMARY,
        HardwareCommands.POWER_FALLBACK,
    )
    private val ALLOWED_ETH_PATHS = setOf(
        HardwareCommands.ETH_PRIMARY,
        HardwareCommands.ETH_FALLBACK,
    )
    private val ALLOWED_KBD_GRAB_PATHS = setOf(
        HardwareCommands.KBD_GRAB_PRIMARY,
        HardwareCommands.KBD_GRAB_FALLBACK,
    )
    private val ALLOWED_ETH_KEYS = setOf(
        "dhcp_timeout_sec",
        "use_default_route",
        "bypass_vpn",
        "vm_nat",
    )

    private val ALLOWED_TP_BOOL_KEYS = setOf(
        "enabled",
        "passthrough",
        "three_finger_drag",
        "tiptap_enabled",
        "dwt_enabled",
        "natural_desk_swipe",
        "unified_spaces",
    )
    private val ALLOWED_TP_INT_RANGES = mapOf(
        "three_finger_drag_release_ms" to (0..1000),
        "dwt_timeout_ms" to (0..1000),
        "kbd_auto_off_sec" to (0..300),
    )
    private val ALLOWED_TP_FLOAT_RANGES = mapOf(
        "three_finger_drag_speed" to (0.3f..3.0f),
        "palm_edge_mm" to (0.0f..15.0f),
        "remote_palm_edge_mm" to (0.0f..30.0f),
        "min_swipe_mm" to (4.0f..50.0f),
    )
    private val ALLOWED_TP_ACTION_KEYS = setOf(
        "tiptap_left",
        "tiptap_right",
        "three_finger_tap",
        "four_finger_tap",
        "g3_left",
        "g3_right",
        "g3_up",
        "g3_down",
        "g4_left",
        "g4_right",
        "g4_up",
        "g4_down",
        "g5_left",
        "g5_right",
        "g5_up",
        "g5_down",
        "pinch_in",
        "pinch_out",
    )

    private val ALLOWED_AWAKE_KEYS = setOf(
        "disable_doze",
        "wifi_reconnect",
        "max_temp_c",
        "thermal_hysteresis_c",
        "unplug_grace_ms",
        "min_power_w",
    )

    private val ALLOWED_LIGHTBAR_KEYS = setOf(
        "style",
        "min_brightness",
        "max_brightness",
        "poll_ms",
        "thermal_alert_c",
        "ac_only",
    )

    fun isKillablePackage(name: String): Boolean {
        val clean = name.trim()
        if (!SAFE_PKG_RE.matches(clean)) return false
        if ('.' !in clean || ':' in clean) return false
        if (clean in PROTECTED_PACKAGES) return false
        if (com.meridian11.books.bentobar.bar.BarRules.isSystemUiPackage(clean)) return false
        return true
    }

    fun parseKv(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith('#') || line.startsWith("===")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val k = line.substring(0, eq).trim()
            val v = line.substring(eq + 1).trim()
            if (k.isNotEmpty()) out[k] = v
        }
        return out
    }

    fun parseBool(raw: String?, default: Boolean): Boolean {
        val v = raw?.trim()?.lowercase(Locale.US) ?: return default
        return when (v) {
            "1", "true", "on", "yes" -> true
            "0", "false", "off", "no" -> false
            else -> default
        }
    }

    fun parseInt(raw: String?, default: Int): Int = raw?.trim()?.toIntOrNull() ?: default

    fun parseFloat(raw: String?, default: Float): Float =
        raw?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() } ?: default

    fun parseRgbCsv(raw: String?): Triple<Int, Int, Int> {
        val parts = raw?.trim()?.split(',') ?: return Triple(0, 0, 0)
        if (parts.size != 3) return Triple(0, 0, 0)
        val r = parts[0].trim().toIntOrNull()?.coerceIn(0, 255) ?: 0
        val g = parts[1].trim().toIntOrNull()?.coerceIn(0, 255) ?: 0
        val b = parts[2].trim().toIntOrNull()?.coerceIn(0, 255) ?: 0
        return Triple(r, g, b)
    }

    fun parseTopProcesses(stdout: String): List<TopProcess> {
        val out = ArrayList<TopProcess>(5)
        for (raw in stdout.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val parts = line.split('|')
            if (parts.size < 4) continue
            val pid = parts[0].trim().toIntOrNull() ?: continue
            val name = parts[1].trim().ifEmpty { continue }
            val cpu = parts[2].trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
            val rss = parts[3].trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            out.add(TopProcess(pid = pid, name = name, cpuPct = cpu, rssKb = rss))
        }
        return out
    }

    fun parseProbeOutput(stdout: String, nowMs: Long = 0L): HardwareSnapshot {
        val sections = splitSections(stdout)
        val meta = parseKv(sections["META"].orEmpty())
        val suOk = parseBool(meta["su_ok"], false)
        if (!suOk) {
            return HardwareSnapshot(
                checked = true,
                suGranted = false,
                lastUpdatedMs = nowMs,
            )
        }

        val tpCli = meta["tp_cli"].orEmpty().takeIf { it in ALLOWED_TP_PATHS }.orEmpty()
        val awakeCli = meta["awake_cli"].orEmpty().takeIf { it in ALLOWED_AWAKE_PATHS }.orEmpty()
        val lbCli = meta["lightbar_cli"].orEmpty().takeIf { it in ALLOWED_LIGHTBAR_PATHS }.orEmpty()
        val powerCli = meta["power_cli"].orEmpty().takeIf { it in ALLOWED_POWER_PATHS }.orEmpty()
        val ethCli = meta["eth_cli"].orEmpty().takeIf { it in ALLOWED_ETH_PATHS }.orEmpty()
        val kbdGrabCli = meta["kbd_grab_cli"].orEmpty().takeIf { it in ALLOWED_KBD_GRAB_PATHS }.orEmpty()

        val tpCfgMap = parseKv(sections["TP_CFG"].orEmpty())
        val tpCfg = TouchpadConfig(
            enabled = parseBool(tpCfgMap["enabled"], true),
            passthrough = parseBool(tpCfgMap["passthrough"], false),
            threeFingerDrag = parseBool(tpCfgMap["three_finger_drag"], true),
            threeFingerDragReleaseMs = parseInt(tpCfgMap["three_finger_drag_release_ms"], 300).coerceIn(0, 1000),
            threeFingerDragSpeed = parseFloat(tpCfgMap["three_finger_drag_speed"], 1.0f).coerceIn(0.3f, 3.0f),
            tiptapEnabled = parseBool(tpCfgMap["tiptap_enabled"], true),
            tiptapLeft = TouchpadAction.fromCli(tpCfgMap["tiptap_left"] ?: "back"),
            tiptapRight = TouchpadAction.fromCli(tpCfgMap["tiptap_right"] ?: "forward"),
            threeFingerTap = TouchpadAction.fromCli(tpCfgMap["three_finger_tap"] ?: "middle_click"),
            fourFingerTap = TouchpadAction.fromCli(tpCfgMap["four_finger_tap"] ?: "back"),
            dwtEnabled = parseBool(tpCfgMap["dwt_enabled"], true),
            dwtTimeoutMs = parseInt(tpCfgMap["dwt_timeout_ms"], 250).coerceIn(0, 1000),
            palmEdgeMm = parseFloat(tpCfgMap["palm_edge_mm"], 0f).coerceIn(0f, 15f),
            remotePalmEdgeMm = parseFloat(tpCfgMap["remote_palm_edge_mm"], 14f).coerceIn(0f, 30f),
            kbdAutoOffSec = parseInt(tpCfgMap["kbd_auto_off_sec"], 0).coerceIn(0, 300),
            minSwipeMm = parseFloat(tpCfgMap["min_swipe_mm"], 14f).coerceIn(4f, 50f),
            naturalDeskSwipe = parseBool(tpCfgMap["natural_desk_swipe"], true),
            unifiedSpaces = parseBool(tpCfgMap["unified_spaces"], true),
            g4Left = TouchpadAction.fromCli(tpCfgMap["g4_left"] ?: "next_desk"),
            g4Right = TouchpadAction.fromCli(tpCfgMap["g4_right"] ?: "prev_desk"),
            g4Up = TouchpadAction.fromCli(tpCfgMap["g4_up"] ?: "overview"),
            g4Down = TouchpadAction.fromCli(tpCfgMap["g4_down"] ?: "toggle_fullscreen"),
            pinchIn = TouchpadAction.fromCli(tpCfgMap["pinch_in"] ?: "all_apps"),
            pinchOut = TouchpadAction.fromCli(tpCfgMap["pinch_out"] ?: "show_desktop"),
        )

        val awakeCfg = parseKv(sections["AWAKE_CFG"].orEmpty())
        val awakeState = parseKv(sections["AWAKE_STATE"].orEmpty())
        val awakeCapRaw = awakeState["capacity"] ?: awakeState["battery_cap"]
        val awakeStatusRaw = awakeState["status"].orEmpty().ifEmpty { awakeState["battery_status"].orEmpty() }

        val lbCfg = parseKv(sections["LIGHTBAR_CFG"].orEmpty())
        val lbState = parseKv(sections["LIGHTBAR_STATE"].orEmpty())
        val (rgbR, rgbG, rgbB) = parseRgbCsv(lbState["rgb"])

        val pwCfg = parseKv(sections["POWER_CFG"].orEmpty())
        val pwState = parseKv(sections["POWER_STATE"].orEmpty())

        val ethCfg = parseKv(sections["ETH_CFG"].orEmpty())
        val ethState = parseKv(sections["ETH_STATE"].orEmpty())

        return HardwareSnapshot(
            checked = true,
            suGranted = true,
            lastUpdatedMs = nowMs,
            kbdGrabCli = kbdGrabCli,
            touchpad = TouchpadState(
                installed = tpCli.isNotEmpty(),
                running = parseBool(meta["tp_running"], false),
                cliPath = tpCli,
                config = tpCfg,
            ),
            awake = AwakeState(
                installed = awakeCli.isNotEmpty(),
                running = parseBool(meta["awake_running"], false),
                cliPath = awakeCli,
                mode = AwakeMode.fromCli(awakeCfg["mode"]),
                disableDoze = parseBool(awakeCfg["disable_doze"], true),
                wifiReconnect = parseBool(awakeCfg["wifi_reconnect"], true),
                maxTempC = parseInt(awakeCfg["max_temp_c"], 45).let { if (it == 0) 0 else it.coerceIn(35, 60) },
                thermalHysteresisC = parseInt(awakeCfg["thermal_hysteresis_c"], 4).coerceIn(1, 15),
                unplugGraceMs = parseInt(awakeCfg["unplug_grace_ms"], 1500).coerceIn(0, 10000),
                minPowerW = parseInt(awakeCfg["min_power_w"], 0).coerceIn(0, 100),
                powered = parseBool(awakeState["powered"], false),
                maxPowerW = parseFloat(awakeState["max_power_w"], 0f).coerceAtLeast(0f),
                capacityPct = parseInt(awakeCapRaw, -1).let { if (it < 0) -1 else it.coerceIn(0, 100) },
                batteryStatus = awakeStatusRaw,
                tempC = parseFloat(awakeState["temp_c"], 0f),
                wantAwake = parseBool(awakeState["want_awake"], false),
                thermalTripped = parseBool(awakeState["thermal_tripped"], false),
                wakelockActive = parseBool(awakeState["wakelock_active"], false),
                dozeDisabled = parseBool(awakeState["doze_disabled"], false),
                wlanOperState = awakeState["wlan0"].orEmpty(),
                wifiRecovering = parseBool(awakeState["wifi_recovering"], false),
            ),
            lightbar = LightbarState(
                installed = lbCli.isNotEmpty(),
                running = parseBool(meta["lightbar_running"], false),
                cliPath = lbCli,
                mode = LightbarMode.fromCli(lbCfg["mode"] ?: lbState["mode"]),
                style = LightbarStyle.fromCli(lbCfg["style"] ?: lbState["style"]),
                minBrightness = parseInt(lbCfg["min_brightness"], 35).coerceIn(5, 100),
                maxBrightness = parseInt(lbCfg["max_brightness"], 70).coerceIn(10, 100),
                pollMs = parseInt(lbCfg["poll_ms"], 500).coerceIn(100, 5000),
                thermalAlertC = parseInt(lbCfg["thermal_alert_c"], 44).let { if (it == 0) 0 else it.coerceIn(35, 60) },
                acOnly = parseBool(lbCfg["ac_only"] ?: lbState["ac_only"], true),
                active = parseBool(lbState["active"], false),
                lidClosed = parseBool(lbState["lid_closed"], false),
                powered = parseBool(lbState["powered"], false),
                loadPct = parseFloat(lbState["load_pct"], 0f).coerceIn(0f, 100f),
                tempC = parseFloat(lbState["temp_c"], 0f),
                rgbR = rgbR,
                rgbG = rgbG,
                rgbB = rgbB,
            ),
            power = PowerState(
                installed = powerCli.isNotEmpty(),
                running = parseBool(meta["power_running"], false),
                cliPath = powerCli,
                chargeMode = ChargeMode.fromCli(pwCfg["charge_mode"] ?: pwState["charge_mode"]),
                chargeLimit = parseInt(pwCfg["charge_limit"] ?: pwState["charge_limit"], 80).coerceIn(60, 100),
                topupActive = parseBool(pwState["topup_active"], false),
                batteryHealthPct = parseFloat(pwState["battery_health_pct"], 0f).coerceIn(0f, 100f),
                cycleCount = parseInt(pwState["cycle_count"], 0).coerceAtLeast(0),
                chargeFullMah = parseInt(pwState["charge_full_mah"], 0).coerceAtLeast(0),
                chargeDesignMah = parseInt(pwState["charge_design_mah"], 0).coerceAtLeast(0),
                batteryWatts = parseFloat(pwState["battery_watts"], 0f).coerceAtLeast(0f),
                usb0Online = parseBool(pwState["usb0_online"], false),
                usb0Watts = parseFloat(pwState["usb0_watts"], 0f).coerceAtLeast(0f),
                usb0MaxWatts = parseFloat(pwState["usb0_max_watts"], 0f).toInt().coerceAtLeast(0),
                usb1Online = parseBool(pwState["usb1_online"], false),
                usb1Watts = parseFloat(pwState["usb1_watts"], 0f).coerceAtLeast(0f),
                usb1MaxWatts = parseFloat(pwState["usb1_max_watts"], 0f).toInt().coerceAtLeast(0),
                fanMode = FanMode.fromCli(pwCfg["fan_mode"] ?: pwState["fan_mode"]),
                fanDuty = parseInt(pwCfg["fan_duty"] ?: pwState["fan_duty"], 45).coerceIn(0, 100),
                fanFailsafeC = parseInt(pwCfg["fan_failsafe_c"] ?: pwState["fan_failsafe_c"], 72).coerceIn(55, 85),
                fan0Rpm = parseInt(pwState["fan0_rpm"], 0).coerceAtLeast(0),
                fan1Rpm = parseInt(pwState["fan1_rpm"], 0).coerceAtLeast(0),
                fanFailsafeTripped = parseBool(pwState["fan_failsafe_tripped"], false),
                tempPmicC = parseInt(pwState["temp_pmic_c"], 0),
                tempAmbientC = parseInt(pwState["temp_ambient_c"], 0),
                tempSsdC = parseInt(pwState["temp_ssd_c"], 0),
                tempChargerC = parseInt(pwState["temp_charger_c"], 0),
                perfProfile = PerfProfile.fromCli(pwCfg["perf_profile"] ?: pwState["perf_profile"]),
                cpuGov = pwState["cpu_gov"].orEmpty().ifEmpty { "walt" },
                gpuBusyPct = parseInt(pwState["gpu_busy_pct"], 0).coerceIn(0, 100),
                kbdBrightness = parseInt(pwState["kbd_brightness"], 0).coerceIn(0, 100),
                kbdMaxBrightness = parseInt(pwState["kbd_max_brightness"], 100).coerceIn(1, 255),
            ),
            ethernet = EthernetState(
                installed = ethCli.isNotEmpty(),
                running = parseBool(meta["eth_running"], false),
                cliPath = ethCli,
                mode = EthernetMode.fromCli(ethCfg["mode"] ?: ethState["mode"]),
                iface = ethState["iface"].orEmpty().ifEmpty { ethCfg["iface"].orEmpty() }.ifEmpty { "eth0" },
                staticIp = ethCfg["static_ip"]?.trim()?.takeIf { isValidIpv4(it) } ?: "192.168.1.235",
                prefixLen = parseInt(ethCfg["prefix_len"], 24).coerceIn(8, 30),
                gateway = ethCfg["gateway"]?.trim().orEmpty().let { raw ->
                    if (raw == "none") "" else if (raw.isEmpty()) "192.168.1.1" else raw.takeIf { isValidIpv4(it) }.orEmpty()
                },
                dns = ethCfg["dns"]?.trim().orEmpty().let { raw ->
                    if (raw == "none") "" else if (raw.isEmpty()) "223.5.5.5" else raw.takeIf { isValidIpv4(it) }.orEmpty()
                },
                dhcpTimeoutSec = parseInt(ethCfg["dhcp_timeout_sec"], 5).coerceIn(3, 30),
                useDefaultRoute = parseBool(ethCfg["use_default_route"], false),
                bypassVpn = parseBool(ethCfg["bypass_vpn"], true),
                vmNat = parseBool(ethCfg["vm_nat"], true),
                present = parseBool(ethState["present"], false),
                carrier = parseBool(ethState["carrier"], false),
                speedMbps = parseInt(ethState["speed_mbps"], 0).coerceAtLeast(0),
                duplex = ethState["duplex"].orEmpty(),
                mac = ethState["mac"].orEmpty(),
                usbName = ethState["usb_name"].orEmpty(),
                usbVidPid = ethState["usb_vidpid"].orEmpty(),
                activeSource = ethState["active_source"].orEmpty().ifEmpty { "none" },
                activeIp = ethState["active_ip"].orEmpty(),
                activePrefix = parseInt(ethState["active_prefix"], 0).coerceIn(0, 30),
                activeSubnet = ethState["active_subnet"].orEmpty(),
                routeActive = parseBool(ethState["route_active"], false),
                vmNatActive = parseBool(ethState["vm_nat_active"], false),
            ),
        )
    }

    internal fun splitSections(stdout: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var currentKey: String? = null
        val buf = StringBuilder()
        for (line in stdout.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("===") && trimmed.endsWith("===") && trimmed.length > 6) {
                currentKey?.let { result[it] = buf.toString() }
                currentKey = trimmed.substring(3, trimmed.length - 3)
                buf.setLength(0)
            } else if (currentKey != null) {
                buf.append(line).append('\n')
            }
        }
        currentKey?.let { result[it] = buf.toString() }
        return result
    }

    fun buildTouchpadSetCmd(cliPath: String, key: String, value: String): String? {
        if (cliPath !in ALLOWED_TP_PATHS) return null
        val cleanKey = key.trim()
        val cleanVal = value.trim().lowercase(Locale.US)
        if (!SAFE_VALUE_RE.matches(cleanVal)) return null

        val valid = when {
            cleanKey in ALLOWED_TP_BOOL_KEYS -> cleanVal == "0" || cleanVal == "1"
            cleanKey in ALLOWED_TP_INT_RANGES -> {
                val n = cleanVal.toIntOrNull()
                n != null && n in ALLOWED_TP_INT_RANGES.getValue(cleanKey)
            }
            cleanKey in ALLOWED_TP_FLOAT_RANGES -> {
                val f = cleanVal.toFloatOrNull()
                f != null && f.isFinite() && f in ALLOWED_TP_FLOAT_RANGES.getValue(cleanKey)
            }
            cleanKey in ALLOWED_TP_ACTION_KEYS -> cleanVal in ACTION_CLI_SET
            else -> false
        }
        return if (valid) "$cliPath set $cleanKey $cleanVal" else null
    }

    fun buildTouchpadTestCmd(cliPath: String, action: TouchpadAction): String? {
        if (cliPath !in ALLOWED_TP_PATHS) return null
        return "$cliPath test ${action.cli}"
    }

    fun buildAwakeModeCmd(cliPath: String, mode: AwakeMode): String? {
        if (cliPath !in ALLOWED_AWAKE_PATHS) return null
        return "$cliPath ${mode.cli}"
    }

    fun buildAwakeSetCmd(cliPath: String, key: String, value: String): String? {
        if (cliPath !in ALLOWED_AWAKE_PATHS) return null
        val cleanKey = key.trim()
        if (cleanKey !in ALLOWED_AWAKE_KEYS) return null
        val n = value.trim().toIntOrNull() ?: return null
        val valid = when (cleanKey) {
            "disable_doze", "wifi_reconnect" -> n in 0..1
            "max_temp_c" -> n == 0 || n in 35..60
            "thermal_hysteresis_c" -> n in 1..15
            "unplug_grace_ms" -> n in 0..10000
            "min_power_w" -> n in 0..100
            else -> false
        }
        return if (valid) "$cliPath set $cleanKey $n" else null
    }

    fun buildLightbarModeCmd(cliPath: String, mode: LightbarMode): String? {
        if (cliPath !in ALLOWED_LIGHTBAR_PATHS) return null
        return "$cliPath ${mode.cli}"
    }

    fun buildLightbarSetCmd(cliPath: String, key: String, value: String): String? {
        if (cliPath !in ALLOWED_LIGHTBAR_PATHS) return null
        val cleanKey = key.trim()
        if (cleanKey !in ALLOWED_LIGHTBAR_KEYS) return null
        val cleanVal = value.trim().lowercase(Locale.US)
        val valid = when (cleanKey) {
            "style" -> cleanVal == "gradient" || cleanVal == "meter"
            "min_brightness" -> cleanVal.toIntOrNull()?.let { it in 5..100 } == true
            "max_brightness" -> cleanVal.toIntOrNull()?.let { it in 10..100 } == true
            "poll_ms" -> cleanVal.toIntOrNull()?.let { it in 100..5000 } == true
            "thermal_alert_c" -> cleanVal.toIntOrNull()?.let { it == 0 || it in 35..60 } == true
            "ac_only" -> cleanVal == "0" || cleanVal == "1"
            else -> false
        }
        return if (valid) "$cliPath set $cleanKey $cleanVal" else null
    }

    fun buildLightbarDemoCmd(cliPath: String): String? {
        if (cliPath !in ALLOWED_LIGHTBAR_PATHS) return null
        return "$cliPath demo"
    }

    fun buildLightbarAutoCmd(cliPath: String): String? {
        if (cliPath !in ALLOWED_LIGHTBAR_PATHS) return null
        return "$cliPath auto"
    }

    fun buildPowerChargeCmd(cliPath: String, mode: ChargeMode, limit: Int? = null): String? {
        if (cliPath !in ALLOWED_POWER_PATHS) return null
        if (limit != null) {
            if (limit !in 60..100) return null
            return "$cliPath charge ${mode.cli} $limit"
        }
        return "$cliPath charge ${mode.cli}"
    }

    fun buildPowerFanCmd(cliPath: String, mode: FanMode): String? {
        if (cliPath !in ALLOWED_POWER_PATHS) return null
        return "$cliPath fan ${mode.cli}"
    }

    fun buildPowerPerfCmd(cliPath: String, profile: PerfProfile): String? {
        if (cliPath !in ALLOWED_POWER_PATHS) return null
        return "$cliPath perf ${profile.cli}"
    }

    fun buildPowerKbdCmd(cliPath: String, brightness: Int): String? {
        if (cliPath !in ALLOWED_POWER_PATHS) return null
        if (brightness !in 0..100) return null
        return "$cliPath kbd $brightness"
    }

    fun buildPowerTopBatchCmd(cliPath: String): String? {
        if (cliPath !in ALLOWED_POWER_PATHS) return null
        return "echo ===CPU===; $cliPath top cpu; echo ===MEM===; $cliPath top mem"
    }

    fun buildPowerKillCmd(cliPath: String, pkg: String): String? {
        if (cliPath !in ALLOWED_POWER_PATHS) return null
        if (!isKillablePackage(pkg)) return null
        return "$cliPath kill ${pkg.trim()}"
    }

    fun buildPowerHealCmd(cliPath: String): String? {
        if (cliPath !in ALLOWED_POWER_PATHS) return null
        return "$cliPath heal-bentobar"
    }

    /** Pure-Kotlin strict IPv4 validator (avoids `java.net.*` per OneWayOutTest). */
    fun isValidIpv4(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty()) return false
        val parts = s.split('.')
        if (parts.size != 4) return false
        val octets = IntArray(4)
        for (i in 0..3) {
            val p = parts[i]
            if (p.isEmpty() || p.length > 3) return false
            if (p.length > 1 && p[0] == '0') return false
            var v = 0
            for (ch in p) {
                if (ch !in '0'..'9') return false
                v = v * 10 + (ch - '0')
            }
            if (v !in 0..255) return false
            octets[i] = v
        }
        if (octets[0] !in 1..223 || octets[0] == 127) return false
        return true
    }

    fun parseCidrOrIp(raw: String, fallbackPrefix: Int = 24): Pair<String, Int>? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val slash = s.indexOf('/')
        return if (slash < 0) {
            if (isValidIpv4(s) && fallbackPrefix in 8..30) s to fallbackPrefix else null
        } else {
            val ip = s.substring(0, slash).trim()
            val pfxStr = s.substring(slash + 1).trim()
            val pfx = pfxStr.toIntOrNull() ?: return null
            if (isValidIpv4(ip) && pfx in 8..30) ip to pfx else null
        }
    }

    fun buildEthernetModeCmd(cliPath: String, mode: EthernetMode): String? {
        if (cliPath !in ALLOWED_ETH_PATHS) return null
        return "$cliPath ${mode.cli}"
    }

    fun buildEthernetSetCidrCmd(cliPath: String, raw: String, fallbackPrefix: Int = 24): String? {
        if (cliPath !in ALLOWED_ETH_PATHS) return null
        val (ip, pfx) = parseCidrOrIp(raw, fallbackPrefix) ?: return null
        return "$cliPath set cidr $ip/$pfx"
    }

    fun buildEthernetSetGatewayCmd(cliPath: String, raw: String): String? {
        if (cliPath !in ALLOWED_ETH_PATHS) return null
        val clean = raw.trim()
        if (clean.isEmpty() || clean.equals("none", ignoreCase = true)) {
            return "$cliPath set gateway none"
        }
        if (!isValidIpv4(clean)) return null
        return "$cliPath set gateway $clean"
    }

    fun buildEthernetSetKeyCmd(cliPath: String, key: String, value: Int): String? {
        if (cliPath !in ALLOWED_ETH_PATHS) return null
        val cleanKey = key.trim()
        if (cleanKey !in ALLOWED_ETH_KEYS) return null
        val valid = when (cleanKey) {
            "dhcp_timeout_sec" -> value in 3..30
            "use_default_route", "bypass_vpn", "vm_nat" -> value in 0..1
            else -> false
        }
        return if (valid) "$cliPath set $cleanKey $value" else null
    }

    fun buildEthernetReapplyCmd(cliPath: String): String? {
        if (cliPath !in ALLOWED_ETH_PATHS) return null
        return "$cliPath reapply"
    }
}
