package com.meridian11.books.bentobar.items

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.ui.InfoRow
import com.meridian11.books.bentobar.ui.MenuCard
import com.meridian11.books.bentobar.ui.MenuDivider
import com.meridian11.books.bentobar.ui.MenuEntry
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.SectionLabel
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.ui.SwitchRow
import com.meridian11.books.bentobar.util.Sym

/**
 * Status bar item for managing allowlisted systemd services inside the local
 * Linux VM (`127.0.0.1:19876`) with silent boot-launch and keep-alive.
 */
object LinuxVmItem : ItemType(
    type = LinuxVmRules.TYPE,
    titleRes = R.string.item_linuxvm_title,
    icon = Sym.DATA_OBJECT,
    blurbRes = R.string.item_linuxvm_desc,
) {
    override val group = ItemGroup.TOOLS
    override val menuWidthDp = 360
    override val refreshMs = 5_000L
    override val canBeActive = true
    override val trigger = Trigger(R.string.trigger_linuxvm, R.string.trigger_linuxvm_short)

    override fun onLive() {
        LinuxVmController.onLive()
    }

    override fun onIdle() {
        LinuxVmController.onIdle()
    }

    override fun sample(now: Long) {
        LinuxVmController.tick()
    }

    override fun menuOpening(item: ItemConfig) {
        LinuxVmController.refresh(force = true)
    }

    override fun state(item: ItemConfig): ItemState = buildState(LinuxVmController.state.value)

    internal fun buildState(snap: LinuxVmSnapshot): ItemState {
        val summary = LinuxVmRules.buildBarSummary(snap)
        val desc = when {
            !snap.checked -> Env.strOr(R.string.linuxvm_desc_ready, "Linux VM")
            !snap.vmReachable -> Env.strOr(R.string.linuxvm_desc_offline, "Linux VM offline")
            snap.bridgeOutdated -> Env.strOr(R.string.linuxvm_desc_outdated, "Linux VM daemon update required")
            else -> Env.strOr(
                R.string.linuxvm_desc_counts,
                "Linux VM: ${summary.counts.running}/${summary.counts.installed} running",
                summary.counts.running,
                summary.counts.installed,
            )
        }
        return ItemState(
            icon = icon,
            filled = snap.vmReachable && !snap.bridgeOutdated,
            text = summary.text,
            desc = desc,
            active = summary.active,
            tone = summary.tone,
            tooltip = desc,
            textLimit = 10,
        )
    }

    override val menu: @Composable (item: ItemConfig, host: MenuHost) -> Unit = { _, host ->
        LinuxVmPopupMenu(host)
    }

    override val options: @Composable (item: ItemConfig, set: (ItemConfig) -> Unit) -> Unit = { _, _ ->
        LinuxVmItemOptions()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinuxVmPopupMenu(host: MenuHost) {
    val snap by LinuxVmController.state.collectAsState()
    var editingAllowlist by remember { mutableStateOf(false) }
    var newUnitText by remember { mutableStateOf("") }

    val counts = LinuxVmRules.countServices(snap.services)
    val subtitle = when {
        !snap.vmReachable && snap.bootWatching -> stringResource(R.string.linuxvm_subtitle_waking)
        !snap.vmReachable -> stringResource(R.string.linuxvm_subtitle_offline)
        snap.bridgeOutdated -> stringResource(R.string.linuxvm_subtitle_outdated)
        snap.loading && !snap.checked -> stringResource(R.string.linuxvm_subtitle_loading)
        else -> stringResource(R.string.linuxvm_subtitle_counts, counts.running, counts.installed)
    }

    MenuCard(
        icon = LinuxVmItem.icon,
        title = stringResource(R.string.item_linuxvm_title),
        subtitle = subtitle,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallIconButton(
                    sym = Sym.REFRESH,
                    label = stringResource(R.string.linuxvm_action_refresh),
                    enabled = !snap.loading && snap.actingUnit == null,
                    onClick = { LinuxVmController.refresh(force = true) },
                )
                SmallIconButton(
                    sym = Sym.OPEN_IN_NEW,
                    label = stringResource(R.string.linuxvm_action_open_terminal),
                    onClick = {
                        LinuxVmController.openTerminal()
                        host.close()
                    },
                )
            }
        },
    ) {
        if (snap.statusMessage.isNotBlank()) {
            Text(
                text = snap.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (snap.statusOk) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }

        when {
            !snap.vmReachable -> {
                MenuNote(stringResource(R.string.linuxvm_offline_note))
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilledTonalButton(
                        onClick = { LinuxVmController.wakeSilently() },
                        enabled = !snap.loading,
                    ) {
                        Text(stringResource(R.string.linuxvm_btn_wake_silent))
                    }
                    OutlinedButton(
                        onClick = {
                            LinuxVmController.openTerminal()
                            host.close()
                        },
                    ) {
                        Text(stringResource(R.string.linuxvm_action_open_terminal))
                    }
                }
            }

            snap.bridgeOutdated -> {
                MenuNote(stringResource(R.string.linuxvm_outdated_note))
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilledTonalButton(
                        onClick = { LinuxVmController.refresh(force = true) },
                        enabled = !snap.loading,
                    ) {
                        Text(stringResource(R.string.linuxvm_btn_retry))
                    }
                    OutlinedButton(
                        onClick = {
                            LinuxVmController.openTerminal()
                            host.close()
                        },
                    ) {
                        Text(stringResource(R.string.linuxvm_action_open_terminal))
                    }
                }
            }

            else -> {
                val vm = snap.vm
                if (vm.hostname.isNotBlank() || vm.uptimeSec > 0L) {
                    val hostLine = if (vm.hostname.isNotBlank() && vm.uptimeSec > 0L) {
                        "${vm.hostname} · ${LinuxVmRules.formatUptime(vm.uptimeSec)}"
                    } else if (vm.hostname.isNotBlank()) {
                        vm.hostname
                    } else {
                        LinuxVmRules.formatUptime(vm.uptimeSec)
                    }
                    InfoRow(stringResource(R.string.linuxvm_row_host), hostLine)
                }
                if (vm.memTotalMb > 0L) {
                    InfoRow(
                        stringResource(R.string.linuxvm_row_memory),
                        LinuxVmRules.formatMemoryRatio(vm.memUsedMb, vm.memTotalMb),
                    )
                }
                if (vm.load1m > 0.0 || vm.diskUsedPct > 0) {
                    InfoRow(
                        stringResource(R.string.linuxvm_row_load_disk),
                        stringResource(R.string.linuxvm_val_load_disk, vm.load1m, vm.diskUsedPct),
                    )
                }

                MenuDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                        SectionLabel(stringResource(R.string.linuxvm_section_services, counts.running, counts.installed))
                    }
                    TextButton(onClick = { editingAllowlist = !editingAllowlist }) {
                        Text(
                            if (editingAllowlist) {
                                stringResource(R.string.linuxvm_btn_done_edit)
                            } else {
                                stringResource(R.string.linuxvm_btn_edit_allowlist)
                            }
                        )
                    }
                }

                if (snap.services.isEmpty()) {
                    MenuNote(stringResource(R.string.linuxvm_services_empty))
                } else {
                    snap.services.forEach { svc ->
                        val memText = LinuxVmRules.formatServiceMemory(svc.memoryMb)
                        val stateLabel = when {
                            !svc.installed -> stringResource(R.string.linuxvm_svc_not_installed)
                            svc.active -> stringResource(R.string.linuxvm_svc_active)
                            svc.state.equals("failed", ignoreCase = true) -> stringResource(R.string.linuxvm_svc_failed)
                            else -> stringResource(R.string.linuxvm_svc_stopped)
                        }
                        val selfLabel = stringResource(R.string.linuxvm_svc_self)
                        val sub = buildString {
                            append(stateLabel)
                            if (svc.active && svc.pid > 0) {
                                append(" · PID ")
                                append(svc.pid)
                            }
                            if (memText != null) {
                                append(" · ")
                                append(memText)
                            }
                            if (svc.selfDaemon) {
                                append(" · ")
                                append(selfLabel)
                            }
                        }
                        val busy = snap.actingUnit != null
                        val statusIcon = when {
                            !svc.installed -> Sym.CLOUD_OFF
                            svc.active -> Sym.CHECK_CIRCLE
                            svc.state.equals("failed", ignoreCase = true) -> Sym.ERROR
                            else -> Sym.PAUSE_CIRCLE
                        }

                        MenuEntry(
                            icon = statusIcon,
                            label = svc.unit,
                            sub = sub,
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (svc.installed && !svc.active) {
                                        SmallIconButton(
                                            sym = Sym.PLAY_ARROW,
                                            label = stringResource(R.string.linuxvm_action_start, svc.unit),
                                            enabled = !busy,
                                            onClick = { LinuxVmController.performServiceAction(svc.unit, "start") },
                                        )
                                    }
                                    if (svc.installed && svc.active && !svc.selfDaemon) {
                                        SmallIconButton(
                                            sym = Sym.STOP,
                                            label = stringResource(R.string.linuxvm_action_stop, svc.unit),
                                            enabled = !busy,
                                            onClick = { LinuxVmController.performServiceAction(svc.unit, "stop") },
                                        )
                                    }
                                    if (svc.installed) {
                                        SmallIconButton(
                                            sym = Sym.RESTART_ALT,
                                            label = stringResource(R.string.linuxvm_action_restart, svc.unit),
                                            enabled = !busy,
                                            onClick = { LinuxVmController.performServiceAction(svc.unit, "restart") },
                                        )
                                        SmallIconButton(
                                            sym = Sym.DESCRIPTION,
                                            label = stringResource(R.string.linuxvm_action_logs, svc.unit),
                                            enabled = true,
                                            onClick = {
                                                if (snap.selectedLogUnit == svc.unit) {
                                                    LinuxVmController.closeLogs()
                                                } else {
                                                    LinuxVmController.openLogs(svc.unit)
                                                }
                                            },
                                        )
                                    }
                                    if (editingAllowlist) {
                                        SmallIconButton(
                                            sym = Sym.CLOSE,
                                            label = stringResource(R.string.linuxvm_action_remove_unit, svc.unit),
                                            enabled = !busy,
                                            onClick = { LinuxVmController.removeAllowlist(svc.unit) },
                                        )
                                    }
                                }
                            },
                            onClick = {
                                if (svc.installed) {
                                    if (snap.selectedLogUnit == svc.unit) {
                                        LinuxVmController.closeLogs()
                                    } else {
                                        LinuxVmController.openLogs(svc.unit)
                                    }
                                }
                            },
                        )
                    }
                }

                // Inline journal log viewer
                val logUnit = snap.selectedLogUnit
                if (logUnit != null) {
                    MenuDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                            SectionLabel(stringResource(R.string.linuxvm_logs_title, logUnit))
                        }
                        SmallIconButton(
                            sym = Sym.REFRESH,
                            label = stringResource(R.string.linuxvm_logs_refresh),
                            enabled = !snap.logsLoading,
                            onClick = { LinuxVmController.openLogs(logUnit) },
                        )
                        val copiedMsg = stringResource(R.string.linuxvm_toast_logs_copied)
                        SmallIconButton(
                            sym = Sym.CONTENT_COPY,
                            label = stringResource(R.string.linuxvm_logs_copy),
                            enabled = snap.logs.isNotEmpty(),
                            onClick = {
                                Env.copy(snap.logs.joinToString("\n"))
                                Toast.makeText(Env.app, copiedMsg, Toast.LENGTH_SHORT).show()
                            },
                        )
                        SmallIconButton(
                            sym = Sym.CLOSE,
                            label = stringResource(R.string.linuxvm_logs_close),
                            onClick = { LinuxVmController.closeLogs() },
                        )
                    }
                    when {
                        snap.logsLoading -> MenuNote(stringResource(R.string.linuxvm_logs_loading))
                        snap.logsError != null -> Text(
                            text = snap.logsError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        snap.logs.isEmpty() -> MenuNote(stringResource(R.string.linuxvm_logs_empty))
                        else -> Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                        ) {
                            snap.logs.takeLast(30).forEach { line ->
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // Inline allowlist editor
                if (editingAllowlist) {
                    MenuDivider()
                    SectionLabel(stringResource(R.string.linuxvm_allowlist_section))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = newUnitText,
                            onValueChange = { newUnitText = it },
                            label = { Text(stringResource(R.string.linuxvm_allowlist_input_label)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = {
                                val candidate = newUnitText.trim()
                                if (candidate.isNotEmpty()) {
                                    LinuxVmController.addAllowlist(candidate)
                                    if (LinuxVmRules.normalizeUnitName(candidate) != null) {
                                        newUnitText = ""
                                    }
                                }
                            },
                            enabled = snap.actingUnit == null && newUnitText.trim().isNotEmpty(),
                        ) {
                            Text(stringResource(R.string.linuxvm_btn_add_unit))
                        }
                    }

                    val suggestions = LinuxVmRules.unaddedSuggestions(snap.allowlist)
                    if (suggestions.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            suggestions.take(6).forEach { candidate ->
                                OutlinedButton(
                                    onClick = { LinuxVmController.addAllowlist(candidate) },
                                    enabled = snap.actingUnit == null,
                                ) {
                                    Text(candidate)
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = { LinuxVmController.resetAllowlist() },
                        enabled = snap.actingUnit == null,
                    ) {
                        Text(stringResource(R.string.linuxvm_btn_reset_allowlist))
                    }
                }
            }
        }
    }
}

@Composable
internal fun LinuxVmItemOptions() {
    val keepAlive by LinuxVmController.keepAliveEnabled.collectAsState()
    val autoMin by AiUsageTerminal.autoMinimizeEnabled.collectAsState()

    SwitchRow(
        label = stringResource(R.string.linuxvm_opt_keep_alive),
        checked = keepAlive,
        help = stringResource(R.string.linuxvm_opt_keep_alive_help),
        onChange = { on ->
            LinuxVmController.setKeepAliveEnabled(on)
            if (on) {
                AiUsageTerminal.setAutoStartEnabled(true)
            }
        },
    )

    SwitchRow(
        label = stringResource(R.string.linuxvm_opt_auto_minimize),
        checked = autoMin,
        help = stringResource(R.string.linuxvm_opt_auto_minimize_help),
        onChange = { on -> AiUsageTerminal.setAutoMinimizeEnabled(on) },
    )
}
