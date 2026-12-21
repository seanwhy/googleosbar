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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.mutableIntStateOf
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
import com.meridian11.books.bentobar.ui.BentoGridRow
import com.meridian11.books.bentobar.ui.BentoGroup
import com.meridian11.books.bentobar.ui.BentoSplitPane
import com.meridian11.books.bentobar.ui.ChipRow
import com.meridian11.books.bentobar.ui.CompactFooterBar
import com.meridian11.books.bentobar.ui.CompactProcessRow
import com.meridian11.books.bentobar.ui.FooterAction
import com.meridian11.books.bentobar.ui.KeyValueRow
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuScaffold
import com.meridian11.books.bentobar.ui.ModePillRow
import com.meridian11.books.bentobar.ui.PopupTone
import com.meridian11.books.bentobar.ui.ScrollListPane
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.ui.Sparkline
import com.meridian11.books.bentobar.ui.StatTile
import com.meridian11.books.bentobar.ui.StatusBadge
import com.meridian11.books.bentobar.ui.rememberTick
import com.meridian11.books.bentobar.util.Fmt
import com.meridian11.books.bentobar.util.Sym
import kotlinx.coroutines.delay

@Composable
fun NetworkMenuContent(@Suppress("UNUSED_PARAMETER") item: ItemConfig, host: MenuHost) {
    val liveDiag by NetworkDiagController.snapshot.collectAsState()
    val stagedDiag by NetworkDiagController.staged.collectAsState()
    val diag = stagedDiag ?: liveDiag
    var selectedTab by remember { mutableIntStateOf(0) }
    var probeStarted by remember { mutableStateOf(false) }

    LaunchedEffect(stagedDiag != null) {
        if (stagedDiag != null) return@LaunchedEffect
        NetworkDiagController.refreshFast()
        while (true) {
            delay(2_000L)
            NetworkDiagController.refreshFast()
        }
    }

    LaunchedEffect(selectedTab, stagedDiag != null) {
        if (selectedTab == 1 && !probeStarted && stagedDiag == null) {
            probeStarted = true
            NetworkDiagController.probeLatency()
        }
    }

    val genLabel = if (diag.suGranted && diag.wifiRadio.connected) diag.wifiRadio.generationLabel else ""
    val tabs = listOf(
        stringResource(R.string.network_tab_overview),
        stringResource(R.string.network_tab_diagnostics),
    )

    MenuScaffold(
        icon = Sym.SWAP_VERT,
        title = stringResource(R.string.network_menu_title),
        subtitle = NetworkHeaderSubtitle(genLabel),
        badge = if (genLabel.isNotEmpty()) {
            { StatusBadge(genLabel, PopupTone.ACTIVE) }
        } else null,
        trailing = {
            SmallIconButton(
                sym = Sym.REFRESH,
                label = stringResource(R.string.network_latency_probe),
                enabled = !diag.busy && !diag.latency.probing,
                onClick = {
                    NetworkDiagController.refreshFast()
                    if (selectedTab == 1) NetworkDiagController.probeLatency()
                },
            )
        },
        tabs = tabs,
        selectedTab = selectedTab,
        onSelectTab = { selectedTab = it },
        footer = {
            CompactFooterBar {
                FooterAction(Sym.WIFI, stringResource(R.string.network_internet_settings)) {
                    host.close()
                    Env.launch(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
                }
                FooterAction(Sym.DATA_USAGE, stringResource(R.string.network_data_usage)) {
                    host.close()
                    Env.launch(Intent(Settings.ACTION_DATA_USAGE_SETTINGS))
                }
            }
        },
    ) {
        if (selectedTab == 0) {
            NetworkOverviewTab(diag = diag, host = host)
        } else {
            NetworkDiagnosticsTab(diag = diag)
        }
    }
}

@Composable
private fun NetworkHeaderSubtitle(genLabel: String): String {
    rememberTick()
    val base = Env.net.describe(Env.app)
    return if (genLabel.isNotEmpty()) "$base${LinkRules.SEP}$genLabel" else base
}

@Composable
private fun NetworkOverviewTab(diag: NetworkRules.NetworkDiagSnapshot, host: MenuHost) {
    BentoSplitPane(
        leftWeight = 1.0f,
        rightWeight = 1.05f,
        left = {
            NetworkLiveThroughputGroup()
            if (diag.suGranted && diag.wifiRadio.connected) {
                NetworkWifiRadioGroup(diag.wifiRadio)
            }
            NetworkAddressesGroup()
        },
        right = {
            if (diag.suGranted && diag.ifaces.isNotEmpty()) {
                NetworkInterfacesGroup(diag.ifaces)
            }
            NetworkTopAppsGroup(diag = diag, host = host)
            if (diag.suGranted) {
                NetworkQuickOpsGroup(diag = diag)
            }
        },
    )
}

/** Isolated 1 Hz leaf so throughput ticks never recompose Wi-Fi, addresses, apps, or quick actions. */
@Composable
private fun NetworkLiveThroughputGroup() {
    rememberTick()
    val n = Env.net
    BentoGroup {
        BentoGridRow(
            first = {
                StatTile(
                    label = stringResource(R.string.network_download),
                    value = "${Fmt.bytes(n.down)}/s",
                    sub = "${stringResource(R.string.network_received)} ${Fmt.bytes(n.rxTotal.toDouble())}",
                    valueColor = MaterialTheme.colorScheme.primary,
                )
            },
            second = {
                StatTile(
                    label = stringResource(R.string.network_upload),
                    value = "${Fmt.bytes(n.up)}/s",
                    sub = "${stringResource(R.string.network_sent)} ${Fmt.bytes(n.txTotal.toDouble())}",
                    valueColor = MaterialTheme.colorScheme.tertiary,
                )
            },
        )
        Sparkline(n.downHistory.toList(), second = n.upHistory.toList())
    }
}

@Composable
private fun NetworkWifiRadioGroup(w: NetworkRules.WifiRadio) {
    BentoGroup(title = stringResource(R.string.network_radio_title)) {
        KeyValueRow(
            stringResource(R.string.network_radio_ssid),
            w.ssid.ifBlank { stringResource(R.string.network_radio_hidden_ssid) },
        )
        val stdBand = listOf(w.generationLabel, w.bandLabel).filter { it.isNotEmpty() }.joinToString(LinkRules.SEP)
        if (stdBand.isNotEmpty()) {
            KeyValueRow(stringResource(R.string.network_radio_standard), stdBand)
        }
        if (w.channel > 0) {
            val chText = if (w.channelWidthMhz > 0) {
                stringResource(R.string.network_radio_channel_width_fmt, w.channel, w.channelWidthMhz)
            } else {
                stringResource(R.string.network_radio_channel_fmt, w.channel)
            }
            KeyValueRow(stringResource(R.string.network_radio_channel), chText)
        }
        if (w.hasRssi) {
            val sigColor = when {
                w.signalLevel >= 3 -> MaterialTheme.colorScheme.primary
                w.signalLevel >= 2 -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.error
            }
            KeyValueRow(
                stringResource(R.string.network_radio_signal),
                stringResource(R.string.network_radio_signal_fmt, w.rssiDbm, w.signalLevel),
                valueColor = sigColor,
            )
        }
        if (w.txLinkMbps > 0 || w.rxLinkMbps > 0) {
            KeyValueRow(
                stringResource(R.string.network_radio_link_speed),
                stringResource(R.string.network_radio_link_speed_fmt, w.txLinkMbps, w.rxLinkMbps),
            )
        }
    }
}

@Composable
private fun NetworkAddressesGroup() {
    val link = LinkWatch.current()
    val addressRows = LinkRules.rows(
        link,
        LinkRules.Words(stringResource(R.string.common_on), stringResource(R.string.network_link_private_dns_unused)),
    )
    if (addressRows.isEmpty()) return
    BentoGroup(
        title = stringResource(R.string.network_link_title),
        subtitle = stringResource(R.string.network_copy_hint),
    ) {
        addressRows.forEach { row ->
            val full = LinkRules.fullValue(link, row.field) ?: row.value
            val copiedToast = stringResource(R.string.network_copied_toast, full)
            KeyValueRow(
                label = stringResource(networkLinkLabel(row.field)),
                value = row.value,
                onClick = {
                    Env.copy(full)
                    Toast.makeText(Env.app, copiedToast, Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

@Composable
private fun NetworkInterfacesGroup(ifaces: List<NetworkRules.IfaceStats>) {
    BentoGroup(title = stringResource(R.string.network_ifaces_title)) {
        ifaces.take(5).forEach { iface ->
            val stateColor = if (iface.up) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(stateColor))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = iface.name,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val idleUp = iface.up && iface.rxRateBps == 0.0 && iface.txRateBps == 0.0
                Text(
                    text = when {
                        !iface.up -> stringResource(R.string.network_iface_down)
                        idleUp -> stringResource(R.string.network_iface_up)
                        else -> stringResource(
                            R.string.network_iface_rate_fmt,
                            Fmt.rate(iface.rxRateBps),
                            Fmt.rate(iface.txRateBps),
                        )
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = if (iface.up) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun NetworkTopAppsGroup(diag: NetworkRules.NetworkDiagSnapshot, host: MenuHost) {
    if (diag.suGranted) {
        BentoGroup(title = stringResource(R.string.network_apps_live_title)) {
            when {
                !diag.topAppsReady -> MenuNote(stringResource(R.string.network_apps_sampling))
                diag.topApps.isEmpty() -> MenuNote(stringResource(R.string.network_apps_idle))
                else -> {
                    val protectedLabel = stringResource(R.string.network_apps_system)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        diag.topApps.forEach { app ->
                            CompactProcessRow(
                                name = app.label,
                                metric = stringResource(
                                    R.string.network_iface_rate_fmt,
                                    Fmt.rate(app.rxBps),
                                    Fmt.rate(app.txBps),
                                ),
                                stopLabel = if (app.stoppable) stringResource(R.string.network_apps_stop, app.label) else null,
                                onStop = if (app.stoppable) { { NetworkDiagController.forceStopPackage(app.pkg) } } else null,
                                protectedLabel = protectedLabel,
                            )
                        }
                    }
                }
            }
        }
    } else {
        BentoGroup {
            TopAppsSection(
                Usage.data,
                10_000,
                stringResource(R.string.usage_top_data),
                stringResource(R.string.usage_optin_data),
                stringResource(R.string.usage_none_data),
                host,
            )
        }
    }
}

@Composable
private fun NetworkQuickOpsGroup(diag: NetworkRules.NetworkDiagSnapshot) {
    BentoGroup(title = stringResource(R.string.network_ops_title)) {
        if (diag.adbWirelessEndpoint.isNotEmpty()) {
            val copiedAdb = stringResource(R.string.network_copied_toast, diag.adbWirelessEndpoint)
            KeyValueRow(
                label = stringResource(R.string.network_ops_adb),
                value = diag.adbWirelessEndpoint,
                monospace = true,
                onClick = {
                    Env.copy(diag.adbWirelessEndpoint)
                    Toast.makeText(Env.app, copiedAdb, Toast.LENGTH_SHORT).show()
                },
            )
        } else if (diag.adbLoopbackPort != null) {
            KeyValueRow(
                label = stringResource(R.string.network_ops_adb),
                value = stringResource(R.string.network_ops_adb_local, diag.adbLoopbackPort),
                monospace = true,
            )
        }

        KeyValueRow(
            label = stringResource(R.string.network_ops_proxy),
            value = if (diag.proxy.enabled) diag.proxy.label else stringResource(R.string.network_ops_proxy_off),
            valueColor = if (diag.proxy.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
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
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    exitText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = if (exit.error.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            OutlinedButton(
                onClick = { NetworkDiagController.queryExitIp() },
                enabled = !exit.loading,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 30.dp),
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
        NetworkActionStatusLine(diag)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetworkDiagnosticsTab(diag: NetworkRules.NetworkDiagSnapshot) {
    var showCustomHostEditor by remember { mutableStateOf(false) }
    var customHostDraft by remember(diag.customProbeHost) { mutableStateOf(diag.customProbeHost) }
    var customHostInvalid by remember { mutableStateOf(false) }

    var showDotEditor by remember(diag.privateDns.mode) {
        mutableStateOf(diag.privateDns.mode == NetworkRules.PrivateDnsMode.HOSTNAME)
    }
    var dotDraft by remember(diag.privateDns.specifier, diag.customDotHost) {
        mutableStateOf(diag.privateDns.specifier.ifBlank { diag.customDotHost })
    }

    BentoSplitPane(
        leftWeight = 1.0f,
        rightWeight = 1.05f,
        left = {
            // Latency probe card
            BentoGroup(
                title = stringResource(R.string.network_latency_title),
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { showCustomHostEditor = !showCustomHostEditor }) {
                            Text(stringResource(R.string.network_latency_edit_host), maxLines = 1)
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
                },
            ) {
                val lat = diag.latency
                if (lat.gateway == null && lat.publicDns == null && lat.customHost == null && !lat.probing) {
                    MenuNote(stringResource(R.string.network_latency_empty))
                } else {
                    lat.gateway?.let { hop -> HopRow(stringResource(R.string.network_latency_hop_gw), hop) }
                    lat.publicDns?.let { hop -> HopRow(stringResource(R.string.network_latency_hop_pub), hop) }
                    lat.customHost?.let { hop -> HopRow(stringResource(R.string.network_latency_hop_custom), hop) }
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
            }

            // Private DNS / DoT card (Root)
            if (diag.suGranted) {
                BentoGroup(title = stringResource(R.string.network_ops_pdns_title)) {
                    val pdnsModes = listOf(
                        NetworkRules.PrivateDnsMode.OFF,
                        NetworkRules.PrivateDnsMode.OPPORTUNISTIC,
                        NetworkRules.PrivateDnsMode.HOSTNAME,
                    )
                    ModePillRow(
                        labels = listOf(
                            stringResource(R.string.network_ops_pdns_off),
                            stringResource(R.string.network_ops_pdns_auto),
                            stringResource(R.string.network_ops_pdns_dot),
                        ),
                        selected = pdnsModes.indexOf(diag.privateDns.mode).coerceAtLeast(0),
                        onSelect = { idx ->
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
                        Spacer(Modifier.height(4.dp))
                        ChipRow(
                            labels = NetworkRules.DOT_PRESETS,
                            selected = NetworkRules.DOT_PRESETS.indexOf(dotDraft).takeIf { it >= 0 },
                            onClick = { idx ->
                                val preset = NetworkRules.DOT_PRESETS[idx]
                                dotDraft = preset
                                NetworkDiagController.setPrivateDns(NetworkRules.PrivateDnsMode.HOSTNAME, preset)
                            },
                        )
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
                    NetworkActionStatusLine(diag)
                }
            }
        },
        right = {
            // Virtualized active connections & listening ports
            val ports = diag.ports
            BentoGroup(
                title = stringResource(R.string.network_ports_title),
                subtitle = stringResource(R.string.network_ports_summary_fmt, ports.tcpEstab, ports.udpCount, ports.listenCount),
            ) {
                ScrollListPane(
                    isEmpty = ports.listeners.isEmpty(),
                    emptyText = stringResource(R.string.network_ports_empty),
                ) {
                    itemsIndexed(
                        items = ports.listeners,
                        key = { idx, it -> "$idx:${it.proto}:${it.localAddr}:${it.port}:${it.process}" },
                    ) { _, entry ->
                        val title = "${entry.proto.uppercase()} ${entry.localAddr}:${entry.port}"
                        val tail = listOf(entry.tag, entry.process).filter { it.isNotEmpty() }.joinToString(LinkRules.SEP)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp, horizontal = 2.dp),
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
                                Spacer(Modifier.width(6.dp))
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
        },
    )
}

@Composable
private fun NetworkActionStatusLine(diag: NetworkRules.NetworkDiagSnapshot) {
    if (diag.actionStatus.isEmpty()) return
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
        modifier = Modifier.padding(top = 2.dp),
    )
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
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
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
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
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
