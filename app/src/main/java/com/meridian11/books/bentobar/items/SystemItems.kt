package com.meridian11.books.bentobar.items

import android.content.Intent
import android.os.PowerManager
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.res.stringResource
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.ui.PopupSpec
import com.meridian11.books.bentobar.data.ItemConfig
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.ui.BentoGridRow
import com.meridian11.books.bentobar.ui.BentoGroup
import com.meridian11.books.bentobar.ui.BentoSplitPane
import com.meridian11.books.bentobar.ui.ChoiceRow
import com.meridian11.books.bentobar.ui.CompactFooterBar
import com.meridian11.books.bentobar.ui.CompactProcessRow
import com.meridian11.books.bentobar.ui.FooterAction
import com.meridian11.books.bentobar.ui.KeyValueRow
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuScaffold
import com.meridian11.books.bentobar.ui.Meter
import com.meridian11.books.bentobar.ui.ModePillRow
import com.meridian11.books.bentobar.ui.Sparkline
import com.meridian11.books.bentobar.ui.StatTile
import com.meridian11.books.bentobar.ui.rememberTick
import com.meridian11.books.bentobar.hardware.ChargeMode
import com.meridian11.books.bentobar.hardware.HardwareController
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.meridian11.books.bentobar.util.Fmt
import com.meridian11.books.bentobar.util.Sym
import java.util.Locale

object NetworkItem : ItemType("network", R.string.item_network_title, Sym.SWAP_VERT, R.string.item_network_desc) {
    override val group = ItemGroup.SYSTEM
    override val holds = true
    override val canBeActive = true
    override val menuWidthDp = 700
    override val popupSpec = PopupSpec.workspace(700)
    private val above = Threshold("activeKBs", 500, 50..5000, step = 50) { Fmt.bytes(it * 1000.0) + "/s" }
    override val trigger = Trigger(R.string.trigger_network, R.string.trigger_network_short, above)

    override fun onLive() = LinkWatch.live()
    override fun onIdle() = LinkWatch.idle()

    override fun sample(now: Long) {
        val items = com.meridian11.books.bentobar.data.Store.config.value.items
        val needsRssi = items.any { it.type == type && it.opt("show", "both") == "rssi" }
        val needsRtt = items.any { it.type == type && it.opt("show", "both") == "rtt" }
        if (needsRssi) NetworkDiagController.pollForBarIfNeeded("rssi")
        if (needsRtt) NetworkDiagController.pollForBarIfNeeded("rtt")
    }

    override fun state(item: ItemConfig): ItemState {
        val n = Env.net
        val diag = NetworkDiagController.currentForDisplay()
        val show = item.opt("show", "both")
        val text = NetworkRules.formatBarText(
            mode = show,
            downBps = n.down,
            upBps = n.up,
            rttMs = diag.latency.publicDns?.avgMs ?: diag.latency.gateway?.avgMs,
            rssiDbm = diag.wifiRadio.rssiDbm,
            connected = diag.wifiRadio.connected,
        )
        val threshold = above.of(item) * 1000.0
        return ItemState(icon = Sym.SWAP_VERT, text = text, active = maxOf(n.down, n.up) >= threshold, widthKey = "net-$show",
            desc = Env.str(R.string.network_state_desc, Fmt.bytes(n.down), Fmt.bytes(n.up)))
    }

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { item, host ->
        NetworkMenuContent(item, host)
    }

    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { item, set ->
        ChoiceRow(
            stringResource(R.string.option_show),
            listOf(
                "both" to stringResource(R.string.network_show_both),
                "down" to stringResource(R.string.network_download),
                "up" to stringResource(R.string.network_upload),
                "total" to stringResource(R.string.network_show_total),
                "rtt" to stringResource(R.string.network_show_rtt),
                "rssi" to stringResource(R.string.network_show_rssi),
            ),
            item.opt("show", "both"),
        ) { set(item.with("show", it)) }
    }

    override val stages = LinkSamples.names.map { "stage $it" } + "stage full"

    override fun debug(args: List<String>): String? = when {
        args.firstOrNull() == "stage" && args.getOrNull(1) == "full" -> {
            LinkWatch.debug(listOf("stage", "wifi"))
            NetworkDiagController.stageFullSample()
            Ticker.refresh(type)
            "staged full"
        }
        args.firstOrNull() == "off" -> {
            NetworkDiagController.clearStage()
            LinkWatch.debug(args)
        }
        else -> {
            if (args.firstOrNull() == "stage") NetworkDiagController.clearStage()
            LinkWatch.debug(args)
        }
    }
}

object MemoryItem : ItemType("memory", R.string.item_memory_title, Sym.MEMORY_ALT, R.string.item_memory_desc) {
    override val group = ItemGroup.SYSTEM
    override val holds = true
    override val canBeActive = true
    private val above = Threshold("activePct", 85, 50..99) { com.meridian11.books.bentobar.util.Fmt.percent(it) }
    override val trigger = Trigger(R.string.trigger_memory, R.string.trigger_memory_short, above)
    override val menuWidthDp = 500
    override val popupSpec = PopupSpec.grid(500)

    override fun state(item: ItemConfig): ItemState {
        val m = Env.mem
        val limit = above.of(item) / 100.0
        return ItemState(icon = Sym.MEMORY_ALT, text = Fmt.percent(m.used), active = m.used >= limit || m.low, widthKey = "mem",
            tone = if (m.low) Tone.WARN else Tone.NORMAL, desc = Env.str(R.string.memory_state_desc, Fmt.percent(m.used)))
    }

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { _, host ->
        MenuScaffold(
            icon = Sym.MEMORY_ALT,
            title = stringResource(R.string.item_memory_title),
            subtitle = MemoryHeaderSubtitle(),
            footer = {
                CompactFooterBar {
                    FooterAction(Sym.APPS, stringResource(R.string.common_apps)) {
                        host.close(); Env.launch(Intent(Settings.ACTION_APPLICATION_SETTINGS))
                    }
                }
            },
        ) {
            BentoSplitPane(
                leftWeight = 1.0f,
                rightWeight = 1.0f,
                left = { MemoryLiveLeftPane() },
                right = { MemoryTopProcessesPane() },
            )
        }
    }

    @Composable
    private fun MemoryHeaderSubtitle(): String {
        rememberTick()
        return stringResource(R.string.memory_in_use, Fmt.percent(Env.mem.used))
    }

    @Composable
    private fun MemoryLiveLeftPane() {
        rememberTick()
        val m = Env.mem
        BentoGroup {
            StatTile(
                label = stringResource(R.string.item_memory_title),
                value = Fmt.percent(m.used),
                sub = "${Fmt.bytes((m.total - m.avail).toDouble())} / ${Fmt.bytes(m.total.toDouble())}",
                valueColor = if (m.low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                meterFraction = m.used.toFloat(),
                meterColor = if (m.low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Sparkline(m.usedHistory.toList(), max = 1.0)
            KeyValueRow(stringResource(R.string.common_used), Fmt.bytes((m.total - m.avail).toDouble()))
            KeyValueRow(stringResource(R.string.memory_available), Fmt.bytes(m.avail.toDouble()))
            KeyValueRow(stringResource(R.string.memory_total), Fmt.bytes(m.total.toDouble()))
            if (m.advertised > m.total) {
                KeyValueRow(stringResource(R.string.memory_installed), Fmt.bytes(m.advertised.toDouble()))
            }
            KeyValueRow(
                stringResource(R.string.memory_state),
                stringResource(if (m.low) R.string.memory_low else R.string.memory_normal),
                valueColor = if (m.low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (m.threshold > 0) {
                KeyValueRow(stringResource(R.string.memory_low_below), Fmt.bytes(m.threshold.toDouble()))
            }
        }
    }

    @Composable
    private fun MemoryTopProcessesPane() {
        val hw by HardwareController.snapshot.collectAsState()
        if (hw.suGranted && hw.power.installed) {
            LaunchedEffect(Unit) { HardwareController.refreshTopProcesses() }
            BentoGroup(title = stringResource(R.string.hardware_pw_top_mem)) {
                if (hw.topMem.isEmpty()) {
                    MenuNote(stringResource(R.string.usage_loading))
                } else {
                    val protectedLabel = stringResource(R.string.hardware_pw_protected_proc)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        hw.topMem.take(5).forEach { proc ->
                            val shortName = proc.name.substringAfterLast('.')
                            CompactProcessRow(
                                name = shortName,
                                metric = "${proc.rssKb / 1024L} MB",
                                stopLabel = if (proc.isStoppablePackage) "${stringResource(R.string.hardware_pw_kill_btn)} $shortName" else null,
                                onStop = if (proc.isStoppablePackage) { { HardwareController.forceStopPackage(proc.name) } } else null,
                                protectedLabel = protectedLabel,
                            )
                        }
                    }
                }
            }
        } else {
            BentoGroup {
                MenuNote(stringResource(R.string.memory_per_app_note))
            }
        }
    }
}

object BatteryItem : ItemType("battery", R.string.item_battery_title, Sym.BOLT, R.string.item_battery_desc) {
    override val group = ItemGroup.SYSTEM
    override val canBeActive = true
    /** A newer key: 20 was the fixed cutoff before it, so configs without it behave as they did. */
    private val below = Threshold("lowPct", 20, 5..50, step = 5) { com.meridian11.books.bentobar.util.Fmt.percent(it) }
    override val trigger = Trigger(R.string.trigger_battery, R.string.trigger_battery_short, below)
    override val menuWidthDp = 520
    override val popupSpec = PopupSpec.grid(520)

    override fun state(item: ItemConfig): ItemState {
        val b = Env.battery
        val hot = b.tempC >= 42 || b.thermal >= PowerManager.THERMAL_STATUS_MODERATE
        val low = !b.charging && b.level < 0.2
        // The trigger has its own cutoff; the colors keep the fixed 20% and 10% warnings.
        val belowLimit = !b.charging && b.level < below.of(item) / 100.0
        val text = when (item.opt("show", "watts")) {
            "percent" -> Fmt.percent(b.level)
            "temp" -> String.format(Locale.ROOT, "%.0f°", b.tempC)
            "time" -> if (b.chargeTimeMs > 0) Fmt.duration(b.chargeTimeMs) else Fmt.percent(b.level)
            else -> Fmt.oneDecimal(kotlin.math.abs(b.watts)) + "W"
        }
        return ItemState(
            icon = if (b.charging) Sym.BOLT else if (b.level < 0.1) Sym.BATTERY_0_BAR else Sym.BATTERY_FULL,
            filled = b.charging, text = text, active = belowLimit || hot, widthKey = "bat",
            tone = when { !b.charging && b.level < 0.1 -> Tone.ALERT; low || hot -> Tone.WARN; else -> Tone.NORMAL },
            desc = Env.str(R.string.battery_state_desc, Fmt.percent(b.level), b.statusText(), Fmt.oneDecimal(kotlin.math.abs(b.watts))),
        )
    }

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { _, host ->
        MenuScaffold(
            icon = BatteryHeaderIcon(),
            title = stringResource(R.string.battery_menu_title),
            subtitle = BatteryHeaderSubtitle(),
            footer = {
                CompactFooterBar {
                    FooterAction(Sym.BOLT, stringResource(R.string.battery_usage)) {
                        host.close(); Env.launch(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
                    }
                    FooterAction(Sym.SETTINGS, stringResource(R.string.battery_saver)) {
                        host.close(); Env.launch(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
                    }
                }
            },
        ) {
            BentoSplitPane(
                leftWeight = 1.0f,
                rightWeight = 1.0f,
                left = { BatteryLiveLeftPane() },
                right = { BatteryEcAndHealthPane() },
            )
        }
    }

    @Composable
    private fun BatteryHeaderIcon(): String {
        rememberTick()
        return if (Env.battery.charging) Sym.BOLT else Sym.BATTERY_FULL
    }

    @Composable
    private fun BatteryHeaderSubtitle(): String {
        rememberTick()
        val b = Env.battery
        return "${Fmt.percent(b.level)} · ${b.statusText()}"
    }

    @Composable
    private fun BatteryLiveLeftPane() {
        rememberTick()
        val b = Env.battery
        val levelColor = if (!b.charging && b.level < 0.2) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        BentoGroup {
            BentoGridRow(
                first = {
                    StatTile(
                        label = stringResource(R.string.battery_menu_title),
                        value = Fmt.percent(b.level),
                        valueColor = levelColor,
                        meterFraction = b.level.toFloat(),
                        meterColor = levelColor,
                    )
                },
                second = {
                    StatTile(
                        label = stringResource(if (b.watts >= 0) R.string.battery_charging_at else R.string.battery_using),
                        value = String.format(Locale.ROOT, "%.1f W", kotlin.math.abs(b.watts)),
                        sub = if (b.chargeTimeMs > 0) Fmt.duration(b.chargeTimeMs) else null,
                    )
                },
            )
            Sparkline(b.wattHistory.toList())
            KeyValueRow(stringResource(R.string.battery_power_source), b.sourceText())
            KeyValueRow(stringResource(R.string.battery_voltage), String.format(Locale.ROOT, "%.2f V", b.voltageMv / 1000.0))
            KeyValueRow(stringResource(R.string.battery_current), String.format(Locale.ROOT, "%d mA", kotlin.math.abs(b.currentUa) / 1000))
        }
    }

    @Composable
    private fun BatteryEcAndHealthPane() {
        rememberTick()
        val b = Env.battery
        BentoGroup {
            KeyValueRow(
                stringResource(R.string.battery_temperature),
                String.format(Locale.ROOT, "%.1f °C", b.tempC),
                valueColor = if (b.tempC >= 42) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            KeyValueRow(stringResource(R.string.battery_health), b.healthText())
            if (b.cycles >= 0) KeyValueRow(stringResource(R.string.battery_cycles), b.cycles.toString())
            if (b.chargeTimeMs > 0) KeyValueRow(stringResource(R.string.battery_full_in), Fmt.duration(b.chargeTimeMs))
            KeyValueRow(stringResource(R.string.battery_thermal_state), b.thermalText())
        }
        val hw by HardwareController.snapshot.collectAsState()
        if (hw.suGranted && hw.power.installed) {
            val pw = hw.power
            BentoGroup(title = stringResource(R.string.hardware_pw_ec_title)) {
                if (pw.batteryHealthPct > 0f) {
                    KeyValueRow(
                        stringResource(R.string.hardware_pw_health_label),
                        "${String.format(Locale.ROOT, "%.1f%%", pw.batteryHealthPct)} (${pw.chargeFullMah}/${pw.chargeDesignMah} mAh)",
                    )
                }
                if (pw.cycleCount > 0) {
                    KeyValueRow(stringResource(R.string.hardware_pw_cycles_label), pw.cycleCount.toString())
                }
                KeyValueRow(
                    stringResource(R.string.hardware_pw_usb_label),
                    "${String.format(Locale.ROOT, "%.1fW", pw.usb0Watts)} / ${String.format(Locale.ROOT, "%.1fW", pw.usb1Watts)}",
                )
                val modes = listOf(ChargeMode.NORMAL, ChargeMode.IDLE, ChargeMode.TOPUP)
                ModePillRow(
                    labels = listOf(
                        "${pw.chargeLimit}%",
                        stringResource(R.string.hardware_pw_charge_idle),
                        stringResource(R.string.hardware_pw_charge_topup),
                    ),
                    selected = modes.indexOf(pw.chargeMode).coerceAtLeast(0),
                    onSelect = { HardwareController.setChargeMode(modes[it]) },
                )
            }
        }
    }

    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { item, set ->
        ChoiceRow(stringResource(R.string.option_show), listOf("watts" to stringResource(R.string.battery_show_watts),
            "percent" to stringResource(R.string.battery_show_percent), "temp" to stringResource(R.string.battery_temperature),
            "time" to stringResource(R.string.battery_show_time)),
            item.opt("show", "watts")) { set(item.with("show", it)) }
    }
}

object StorageItem : ItemType("storage", R.string.item_storage_title, Sym.HARD_DRIVE, R.string.item_storage_desc) {
    override val group = ItemGroup.SYSTEM
    override val refreshMs = 30_000L
    override val canBeActive = true
    /** A newer key: 10 was the fixed cutoff before it. */
    private val below = Threshold("freePct", 10, 1..50) { com.meridian11.books.bentobar.util.Fmt.percent(it) }
    override val trigger = Trigger(R.string.trigger_storage, R.string.trigger_storage_short, below)
    override val menuWidthDp = 460
    override val popupSpec = PopupSpec.grid(460)

    override fun state(item: ItemConfig): ItemState {
        val s = Env.storage
        val freeFrac = if (s.total == 0L) 1.0 else s.free.toDouble() / s.total
        return ItemState(icon = Sym.HARD_DRIVE, text = Fmt.bytes(s.free.toDouble()).replace(" ", ""),
            active = freeFrac < below.of(item) / 100.0, tone = if (freeFrac < 0.05) Tone.ALERT else if (freeFrac < 0.1) Tone.WARN else Tone.NORMAL,
            desc = Env.str(R.string.storage_state_desc, Fmt.bytes(s.free.toDouble())))
    }

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { _, host ->
        rememberTick() // the sampler's fields aren't observable: redraw with the tick, like the other menus
        val s = Env.storage
        val used = if (s.total == 0L) 0.0 else (s.total - s.free).toDouble() / s.total
        MenuScaffold(
            icon = Sym.HARD_DRIVE,
            title = stringResource(R.string.item_storage_title),
            subtitle = stringResource(R.string.storage_free_of, Fmt.bytes(s.free.toDouble()), Fmt.bytes(s.total.toDouble())),
            footer = {
                CompactFooterBar {
                    FooterAction(Sym.HARD_DRIVE, stringResource(R.string.storage_settings)) {
                        host.close(); Env.launch(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
                    }
                    FooterAction(Sym.DELETE, stringResource(R.string.storage_free_up)) {
                        host.close(); Env.launch(Intent(StorageManager.ACTION_MANAGE_STORAGE))
                    }
                }
            },
        ) {
            BentoSplitPane(
                leftWeight = 0.9f,
                rightWeight = 1.1f,
                left = {
                    BentoGroup {
                        StatTile(
                            label = stringResource(R.string.common_used),
                            value = Fmt.bytes((s.total - s.free).toDouble()),
                            sub = "${stringResource(R.string.storage_free)} ${Fmt.bytes(s.free.toDouble())}",
                            meterFraction = used.toFloat(),
                        )
                    }
                },
                right = {
                    BentoGroup {
                        TopAppsSection(
                            Usage.storage,
                            60_000,
                            stringResource(R.string.usage_top_storage),
                            stringResource(R.string.usage_optin_storage),
                            stringResource(R.string.usage_none_storage),
                            host,
                        )
                    }
                },
            )
        }
    }
}
