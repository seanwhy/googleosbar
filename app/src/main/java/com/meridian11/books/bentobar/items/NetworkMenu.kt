package com.meridian11.books.bentobar.items

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.ui.ChipRow
import com.meridian11.books.bentobar.ui.InfoRow
import com.meridian11.books.bentobar.ui.MenuCard
import com.meridian11.books.bentobar.ui.MenuDivider
import com.meridian11.books.bentobar.ui.MenuEntry
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuSegment
import com.meridian11.books.bentobar.ui.SectionLabel
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.ui.Sparkline
import com.meridian11.books.bentobar.ui.rememberTick
import com.meridian11.books.bentobar.util.Fmt
import com.meridian11.books.bentobar.util.Sym
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetworkMenuContent(item: ItemConfig, host: MenuHost) {
    rememberTick()
    val liveDiag by NetworkDiagController.snapshot.collectAsState()
    val stagedDiag by NetworkDiagController.staged.collectAsState()
    val diag = stagedDiag ?: liveDiag
    val n = Env.net

    var showCustomHostEditor by remember { mutableStateOf(false) }
    var customHostDraft by remember(diag.customProbeHost) { mutableStateOf(diag.customProbeHost) }
    var customHostInvalid by remember { mutableStateOf(false) }

    var showPorts by remember { mutableStateOf(false) }

    var showDotEditor by remember(diag.privateDns.mode) {
        mutableStateOf(diag.privateDns.mode == NetworkRules.PrivateDnsMode.HOSTNAME)
    }
    var dotDraft by remember(diag.privateDns.specifier, diag.customDotHost) {
        mutableStateOf(diag.privateDns.specifier.ifBlank { diag.customDotHost })
    }

    LaunchedEffect(stagedDiag != null) {
        if (stagedDiag != null) return@LaunchedEffect
        NetworkDiagController.refreshFast()
        NetworkDiagController.probeLatency()
        while (true) {
            delay(2_000L)
            NetworkDiagController.refreshFast()
        }
    }

    val link = LinkWatch.current()
    val addressRows = LinkRules.rows(
        link,
        LinkRules.Words(stringResource(R.string.common_on), stringResource(R.string.network_link_private_dns_unused)),
    )

    val subtitle = buildString {
        append(n.describe(Env.app))
        if (diag.suGranted && diag.wifiRadio.connected && diag.wifiRadio.generationLabel.isNotEmpty()) {
            append(LinkRules.SEP)
            append(diag.wifiRadio.generationLabel)
        }
    }

    MenuCard(
        icon = Sym.SWAP_VERT,
        title = stringResource(R.string.network_menu_title),
        subtitle = subtitle,
        trailing = {
            SmallIconButton(
                sym = Sym.REFRESH,
                label = stringResource(R.string.network_latency_probe),
                enabled = !diag.busy && !diag.latency.probing,
                onClick = {
                    NetworkDiagController.refreshFast()
                    NetworkDiagController.probeLatency()
                },
            )
        },
    ) {
        // 1. Live aggregate throughput & sparkline
        InfoRow(stringResource(R.string.network_download), "${Fmt.bytes(n.down)}/s", MaterialTheme.colorScheme.primary)
        InfoRow(stringResource(R.string.network_upload), "${Fmt.bytes(n.up)}/s", MaterialTheme.colorScheme.tertiary)
        Sparkline(n.downHistory.toList(), second = n.upHistory.toList())
        InfoRow(stringResource(R.string.network_received), Fmt.bytes(n.rxTotal.toDouble()))
        InfoRow(stringResource(R.string.network_sent), Fmt.bytes(n.txTotal.toDouble()))

        // 2. Wi-Fi radio telemetry (Root)
        if (diag.suGranted && diag.wifiRadio.connected) {
            val w = diag.wifiRadio
            MenuDivider()
            SectionLabel(stringResource(R.string.network_radio_title))
            InfoRow(
                stringResource(R.string.network_radio_ssid),
                w.ssid.ifBlank { stringResource(R.string.network_radio_hidden_ssid) },
            )
            val stdBand = listOf(w.generationLabel, w.bandLabel).filter { it.isNotEmpty() }.joinToString(LinkRules.SEP)
            if (stdBand.isNotEmpty()) {
                InfoRow(stringResource(R.string.network_radio_standard), stdBand)
            }
            if (w.channel > 0) {
                val chText = if (w.channelWidthMhz > 0) {
                    stringResource(R.string.network_radio_channel_width_fmt, w.channel, w.channelWidthMhz)
                } else {
                    stringResource(R.string.network_radio_channel_fmt, w.channel)
                }
                InfoRow(stringResource(R.string.network_radio_channel), chText)
            }
            if (w.hasRssi) {
                val sigColor = when {
                    w.signalLevel >= 3 -> MaterialTheme.colorScheme.primary
                    w.signalLevel >= 2 -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.error
                }
                InfoRow(
                    stringResource(R.string.network_radio_signal),
                    stringResource(R.string.network_radio_signal_fmt, w.rssiDbm, w.signalLevel),
                    sigColor,
                )
            }
            if (w.txLinkMbps > 0 || w.rxLinkMbps > 0) {
                InfoRow(
                    stringResource(R.string.network_radio_link_speed),
                    stringResource(R.string.network_radio_link_speed_fmt, w.txLinkMbps, w.rxLinkMbps),
                )
            }
        }

        // 3. Per-interface live rates from /proc/net/dev (Root)
        if (diag.suGranted && diag.ifaces.isNotEmpty()) {
            MenuDivider()
            SectionLabel(stringResource(R.string.network_ifaces_title))
            diag.ifaces.take(5).forEach { iface ->
                val stateColor = if (iface.up) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(7.dp).clip(CircleShape).background(stateColor),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = iface.name,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (iface.up) {
                            stringResource(
                                R.string.network_iface_rate_fmt,
                                Fmt.rate(iface.rxRateBps),
                                Fmt.rate(iface.txRateBps),
                            )
                        } else {
                            stringResource(R.string.network_iface_down)
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = if (iface.up) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                    )
                }
                if (iface.up && iface.rxRateBps == 0.0 && iface.txRateBps == 0.0) {
                    val stateLabel = stringResource(R.string.network_iface_up)
                    Text(
                        text = stateLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 13.dp),
                    )
                }
            }
        }

        // 4. 3-hop latency, jitter & packet loss (on-demand when menu opens)
        MenuDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                SectionLabel(stringResource(R.string.network_latency_title))
            }
            TextButton(
                onClick = { NetworkDiagController.probeLatency() },
                enabled = !diag.latency.probing,
            ) {
                Text(
                    stringResource(
                        if (diag.latency.probing) R.string.network_latency_probing else R.string.network_latency_probe,
                    ),
                    maxLines = 1,
                )
            }
        }
        val lat = diag.latency
        if (lat.gateway == null && lat.publicDns == null && lat.customHost == null && !lat.probing) {
            MenuNote(stringResource(R.string.network_latency_empty))
        } else {
            lat.gateway?.let { hop -> HopRow(stringResource(R.string.network_latency_hop_gw), hop) }
            lat.publicDns?.let { hop -> HopRow(stringResource(R.string.network_latency_hop_pub), hop) }
            lat.customHost?.let { hop -> HopRow(stringResource(R.string.network_latency_hop_custom), hop) }
        }
        TextButton(
            onClick = { showCustomHostEditor = !showCustomHostEditor },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.network_latency_edit_host), maxLines = 1)
        }
        if (showCustomHostEditor) {
            OutlinedTextField(
                value = customHostDraft,
                onValueChange = {
                    customHostDraft = it
                    customHostInvalid = false
                },
                label = { Text(stringResource(R.string.network_latency_host_label)) },
                placeholder = { Text(stringResource(R.string.network_latency_host_hint)) },
                isError = customHostInvalid,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (customHostInvalid) {
                Text(
                    text = stringResource(R.string.network_latency_host_invalid),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        if (NetworkDiagController.saveCustomProbeHost(customHostDraft)) {
                            customHostInvalid = false
                            showCustomHostEditor = false
                            NetworkDiagController.probeLatency()
                        } else {
                            customHostInvalid = true
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.network_latency_save), maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        customHostDraft = ""
                        customHostInvalid = false
                        NetworkDiagController.saveCustomProbeHost("")
                        showCustomHostEditor = false
                    },
                ) {
                    Text(stringResource(R.string.network_latency_clear), maxLines = 1)
                }
            }
        }

        // 5. Addresses (tap any row to copy full value + Toast)
        if (addressRows.isNotEmpty()) {
            MenuDivider()
            SectionLabel(stringResource(R.string.network_link_title))
            addressRows.forEach { row ->
                val full = LinkRules.fullValue(link, row.field) ?: row.value
                val copiedToast = stringResource(R.string.network_copied_toast, full)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            Env.copy(full)
                            Toast.makeText(Env.app, copiedToast, Toast.LENGTH_SHORT).show()
                        }
                        .padding(vertical = 3.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(networkLinkLabel(row.field)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        row.value,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFeatureSettings = if (row.value.any(Char::isDigit)) "tnum" else null,
                        ),
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            MenuNote(stringResource(R.string.network_copy_hint))
        }

        // 6. Real-time Top 5 apps (Root BPF UID differential speed; fallback to UsageStats when unrooted)
        if (diag.suGranted) {
            MenuDivider()
            SectionLabel(stringResource(R.string.network_apps_live_title))
            when {
                !diag.topAppsReady -> MenuNote(stringResource(R.string.network_apps_sampling))
                diag.topApps.isEmpty() -> MenuNote(stringResource(R.string.network_apps_idle))
                else -> diag.topApps.forEach { app ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(
                                    R.string.network_iface_rate_fmt,
                                    Fmt.rate(app.rxBps),
                                    Fmt.rate(app.txBps),
                                ),
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        if (app.stoppable) {
                            SmallIconButton(
                                sym = Sym.STOP,
                                label = stringResource(R.string.network_apps_stop, app.label),
                                onClick = { NetworkDiagController.forceStopPackage(app.pkg) },
                            )
                        }
                    }
                }
            }
        } else {
            TopAppsSection(
                Usage.data,
                10_000,
                stringResource(R.string.usage_top_data),
                stringResource(R.string.usage_optin_data),
                stringResource(R.string.usage_none_data),
                host,
            )
        }

        // 7. Collapsible active connections & listening ports (Root)
        if (diag.suGranted) {
            MenuDivider()
            SectionLabel(stringResource(R.string.network_ports_title))
            val ports = diag.ports
            MenuEntry(
                icon = if (showPorts) Sym.EXPAND_LESS else Sym.EXPAND_MORE,
                label = stringResource(R.string.network_ports_summary_fmt, ports.tcpEstab, ports.udpCount, ports.listenCount),
                detail = stringResource(if (showPorts) R.string.network_ports_hide else R.string.network_ports_show),
                onClick = { showPorts = !showPorts },
            )
            if (showPorts) {
                if (ports.listeners.isEmpty()) {
                    MenuNote(stringResource(R.string.network_ports_empty))
                } else {
                    ports.listeners.take(16).forEach { entry ->
                        val title = buildString {
                            append(entry.proto.uppercase())
                            append(' ')
                            append(entry.localAddr)
                            append(':')
                            append(entry.port)
                        }
                        val tail = listOf(entry.tag, entry.process).filter { it.isNotEmpty() }.joinToString(LinkRules.SEP)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (tail.isNotEmpty()) {
                                Text(
                                    text = tail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (entry.tag.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 8. Quick ops (Root / on-demand)
        if (diag.suGranted) {
            MenuDivider()
            SectionLabel(stringResource(R.string.network_ops_title))

            if (diag.adbWirelessEndpoint.isNotEmpty()) {
                val copiedAdb = stringResource(R.string.network_copied_toast, diag.adbWirelessEndpoint)
                MenuEntry(
                    icon = Sym.CONTENT_COPY,
                    label = stringResource(R.string.network_ops_adb),
                    detail = diag.adbWirelessEndpoint,
                    onClick = {
                        Env.copy(diag.adbWirelessEndpoint)
                        Toast.makeText(Env.app, copiedAdb, Toast.LENGTH_SHORT).show()
                    },
                )
            } else if (diag.adbLoopbackPort != null) {
                InfoRow(
                    stringResource(R.string.network_ops_adb),
                    stringResource(R.string.network_ops_adb_local, diag.adbLoopbackPort),
                )
            }

            InfoRow(
                stringResource(R.string.network_ops_proxy),
                if (diag.proxy.enabled) diag.proxy.label else stringResource(R.string.network_ops_proxy_off),
                if (diag.proxy.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val exit = diag.exitIp
            val exitText = when {
                exit.loading -> stringResource(R.string.network_ops_querying_ip)
                exit.ip.isNotEmpty() -> stringResource(
                    if (exit.viaProxy) R.string.network_ops_exit_ip_proxy_fmt else R.string.network_ops_exit_ip_direct_fmt,
                    exit.ip,
                )
                exit.error.isNotEmpty() -> stringResource(R.string.network_ops_exit_ip_failed)
                else -> "--"
            }
            val copiedExit = stringResource(R.string.network_copied_toast, exit.ip)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = exit.ip.isNotEmpty()) {
                            Env.copy(exit.ip)
                            Toast.makeText(Env.app, copiedExit, Toast.LENGTH_SHORT).show()
                        },
                ) {
                    Text(
                        stringResource(R.string.network_ops_exit_ip),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        exitText,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = if (exit.error.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = { NetworkDiagController.queryExitIp() },
                    enabled = !exit.loading,
                ) {
                    Text(
                        stringResource(
                            if (exit.loading) R.string.network_ops_querying_ip else R.string.network_ops_query_ip,
                        ),
                        maxLines = 1,
                        fontSize = 12.sp,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.network_ops_pdns_title),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            val pdnsModes = listOf(
                NetworkRules.PrivateDnsMode.OFF,
                NetworkRules.PrivateDnsMode.OPPORTUNISTIC,
                NetworkRules.PrivateDnsMode.HOSTNAME,
            )
            MenuSegment(
                labels = listOf(
                    stringResource(R.string.network_ops_pdns_off),
                    stringResource(R.string.network_ops_pdns_auto),
                    stringResource(R.string.network_ops_pdns_dot),
                ),
                selected = pdnsModes.indexOf(diag.privateDns.mode).coerceAtLeast(0),
                onChoose = { idx ->
                    val chosen = pdnsModes[idx]
                    if (chosen == NetworkRules.PrivateDnsMode.HOSTNAME) {
                        showDotEditor = true
                    } else {
                        showDotEditor = false
                        NetworkDiagController.setPrivateDns(chosen)
                    }
                },
            )
            if (showDotEditor) {
                Spacer(Modifier.height(6.dp))
                ChipRow(
                    labels = NetworkRules.DOT_PRESETS,
                    selected = NetworkRules.DOT_PRESETS.indexOf(dotDraft).takeIf { it >= 0 },
                    onClick = { idx ->
                        val preset = NetworkRules.DOT_PRESETS[idx]
                        dotDraft = preset
                        NetworkDiagController.setPrivateDns(NetworkRules.PrivateDnsMode.HOSTNAME, preset)
                    },
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = dotDraft,
                        onValueChange = { dotDraft = it },
                        label = { Text(stringResource(R.string.network_ops_dot_label)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            NetworkDiagController.setPrivateDns(NetworkRules.PrivateDnsMode.HOSTNAME, dotDraft)
                        },
                        enabled = !diag.actionBusy && dotDraft.isNotBlank(),
                    ) {
                        Text(stringResource(R.string.network_ops_dot_apply), maxLines = 1)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            FilledTonalButton(
                onClick = { NetworkDiagController.reconnectWifi() },
                enabled = !diag.actionBusy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(
                        if (diag.actionBusy) R.string.network_ops_reconnecting else R.string.network_ops_reconnect,
                    ),
                    maxLines = 1,
                )
            }
            if (diag.actionStatus.isNotEmpty()) {
                val statusMsg = when (diag.actionStatus) {
                    "private_dns_ok" -> stringResource(R.string.network_ops_status_pdns_ok)
                    "wifi_reconnected" -> stringResource(R.string.network_ops_status_wifi_ok)
                    "stopped" -> stringResource(R.string.network_ops_status_stopped)
                    "invalid_host" -> stringResource(R.string.network_ops_status_invalid_host)
                    else -> if (diag.actionOk) {
                        stringResource(R.string.network_ops_status_ok)
                    } else {
                        stringResource(R.string.network_ops_status_err, diag.actionStatus)
                    }
                }
                Text(
                    text = statusMsg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (diag.actionOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        MenuDivider()
        MenuEntry(Sym.WIFI, stringResource(R.string.network_internet_settings)) {
            host.close()
            Env.launch(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
        }
        MenuEntry(Sym.DATA_USAGE, stringResource(R.string.network_data_usage)) {
            host.close()
            Env.launch(Intent(Settings.ACTION_DATA_USAGE_SETTINGS))
        }
    }
}

@Composable
private fun HopRow(label: String, hop: NetworkRules.HopResult) {
    val valueText = if (hop.reachable && hop.avgMs != null) {
        stringResource(
            R.string.network_latency_detail_fmt,
            NetworkRules.formatLatency(hop.avgMs),
            NetworkRules.formatLatency(hop.jitterMs ?: 0.0),
            hop.lossPct,
        )
    } else {
        stringResource(R.string.network_latency_unreachable)
    }
    val valueColor = when {
        !hop.reachable || hop.lossPct >= 50 -> MaterialTheme.colorScheme.error
        hop.lossPct > 0 || (hop.avgMs ?: 0.0) >= 120.0 -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hop.target.isNotEmpty()) {
                Text(
                    text = hop.target,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = valueText,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 1,
        )
    }
}

private fun networkLinkLabel(field: LinkRules.Field): Int = when (field) {
    LinkRules.Field.IPV4 -> R.string.network_link_ipv4
    LinkRules.Field.IPV6 -> R.string.network_link_ipv6
    LinkRules.Field.GATEWAY -> R.string.network_link_gateway
    LinkRules.Field.DNS -> R.string.network_link_dns
    LinkRules.Field.PRIVATE_DNS -> R.string.network_link_private_dns
}
