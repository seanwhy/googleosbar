package com.meridian11.books.bentobar.items

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.ui.PopupSpec
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.ui.BentoGroup
import com.meridian11.books.bentobar.ui.BentoSplitPane
import com.meridian11.books.bentobar.ui.CompactIconButton
import com.meridian11.books.bentobar.ui.InlineBanner
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuScaffold
import com.meridian11.books.bentobar.ui.ModePillRow
import com.meridian11.books.bentobar.ui.PopupTone
import com.meridian11.books.bentobar.ui.ScrollListPane
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.ui.StatTile
import com.meridian11.books.bentobar.ui.SwitchRow
import com.meridian11.books.bentobar.util.Sym
import com.meridian11.books.bentobar.util.SymIcon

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
    override val menuWidthDp = 680
    override val popupSpec = PopupSpec.workspace(680)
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
    var rightTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    var newUnitText by remember { mutableStateOf("") }

    val counts = LinuxVmRules.countServices(snap.services)
    val subtitle = when {
        !snap.vmReachable && snap.bootWatching -> stringResource(R.string.linuxvm_subtitle_waking)
        !snap.vmReachable -> stringResource(R.string.linuxvm_subtitle_offline)
        snap.bridgeOutdated -> stringResource(R.string.linuxvm_subtitle_outdated)
        snap.loading && !snap.checked -> stringResource(R.string.linuxvm_subtitle_loading)
        else -> stringResource(R.string.linuxvm_subtitle_counts, counts.running, counts.installed)
    }

    MenuScaffold(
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
        banner = if (snap.statusMessage.isNotBlank()) {
            {
                InlineBanner(
                    title = snap.statusMessage,
                    tone = if (snap.statusOk) PopupTone.NEUTRAL else PopupTone.ERROR,
                )
            }
        } else null,
    ) {
        when {
            !snap.vmReachable -> {
                BentoGroup {
                    MenuNote(stringResource(R.string.linuxvm_offline_note))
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
            }

            snap.bridgeOutdated -> {
                BentoGroup {
                    MenuNote(stringResource(R.string.linuxvm_outdated_note))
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
            }

            else -> {
                val vm = snap.vm
                val editingAllowlist = rightTab == 1
                BentoSplitPane(
                    leftWeight = 1.15f,
                    rightWeight = 0.90f,
                    left = {
                        // Compact 3-up VM KPI strip
                        if (vm.hostname.isNotBlank() || vm.uptimeSec > 0L || vm.memTotalMb > 0L || vm.load1m > 0.0 || vm.diskUsedPct > 0) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (vm.hostname.isNotBlank() || vm.uptimeSec > 0L) {
                                    StatTile(
                                        label = stringResource(R.string.linuxvm_row_host),
                                        value = vm.hostname.ifBlank { LinuxVmRules.formatUptime(vm.uptimeSec) },
                                        sub = if (vm.hostname.isNotBlank() && vm.uptimeSec > 0L) LinuxVmRules.formatUptime(vm.uptimeSec) else null,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (vm.memTotalMb > 0L) {
                                    StatTile(
                                        label = stringResource(R.string.linuxvm_row_memory),
                                        value = LinuxVmRules.formatMemoryRatio(vm.memUsedMb, vm.memTotalMb),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (vm.load1m > 0.0 || vm.diskUsedPct > 0) {
                                    StatTile(
                                        label = stringResource(R.string.linuxvm_row_load_disk),
                                        value = stringResource(R.string.linuxvm_val_load_disk, vm.load1m, vm.diskUsedPct),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }

                        // Virtualized systemd services list
                        BentoGroup(
                            title = stringResource(R.string.linuxvm_section_services, counts.running, counts.installed),
                        ) {
                            ScrollListPane(
                                isEmpty = snap.services.isEmpty(),
                                emptyText = stringResource(R.string.linuxvm_services_empty),
                            ) {
                                itemsIndexed(items = snap.services, key = { idx, it -> "${it.unit}:$idx" }) { _, svc ->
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

                                    LinuxVmServiceRow(
                                        svc = svc,
                                        sub = sub,
                                        statusIcon = statusIcon,
                                        selected = snap.selectedLogUnit == svc.unit,
                                        busy = busy,
                                        editingAllowlist = editingAllowlist,
                                        onToggleLogs = {
                                            if (svc.installed) {
                                                rightTab = 0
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
                        }
                    },
                    right = {
                        BentoGroup {
                            ModePillRow(
                                labels = listOf(
                                    stringResource(R.string.linuxvm_tab_logs),
                                    stringResource(R.string.linuxvm_tab_allowlist),
                                ),
                                selected = rightTab,
                                onSelect = { rightTab = it },
                            )
                            Spacer(Modifier.height(4.dp))
                            if (rightTab == 0) {
                                val logUnit = snap.selectedLogUnit
                                if (logUnit == null) {
                                    MenuNote(stringResource(R.string.linuxvm_logs_select_hint))
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.linuxvm_logs_title, logUnit),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                            CompactIconButton(
                                                sym = Sym.REFRESH,
                                                label = stringResource(R.string.linuxvm_logs_refresh),
                                                enabled = !snap.logsLoading,
                                                onClick = { LinuxVmController.openLogs(logUnit) },
                                            )
                                            val copiedMsg = stringResource(R.string.linuxvm_toast_logs_copied)
                                            CompactIconButton(
                                                sym = Sym.CONTENT_COPY,
                                                label = stringResource(R.string.linuxvm_logs_copy),
                                                enabled = snap.logs.isNotEmpty(),
                                                onClick = {
                                                    Env.copy(snap.logs.joinToString("\n"))
                                                    Toast.makeText(Env.app, copiedMsg, Toast.LENGTH_SHORT).show()
                                                },
                                            )
                                            CompactIconButton(
                                                sym = Sym.CLOSE,
                                                label = stringResource(R.string.linuxvm_logs_close),
                                                onClick = { LinuxVmController.closeLogs() },
                                            )
                                        }
                                    }
                                    when {
                                        snap.logsLoading -> MenuNote(stringResource(R.string.linuxvm_logs_loading))
                                        snap.logsError != null -> Text(
                                            text = snap.logsError.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                        else -> ScrollListPane(
                                            isEmpty = snap.logs.isEmpty(),
                                            emptyText = stringResource(R.string.linuxvm_logs_empty),
                                        ) {
                                            items(snap.logs.takeLast(80)) { line ->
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
                            } else {
                                Text(
                                    text = stringResource(R.string.linuxvm_allowlist_section),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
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
                                    Spacer(Modifier.height(4.dp))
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

                                TextButton(
                                    onClick = { LinuxVmController.resetAllowlist() },
                                    enabled = snap.actingUnit == null,
                                ) {
                                    Text(stringResource(R.string.linuxvm_btn_reset_allowlist))
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun LinuxVmServiceRow(
    svc: VmServiceInfo,
    sub: String,
    statusIcon: String,
    selected: Boolean,
    busy: Boolean,
    editingAllowlist: Boolean,
    onToggleLogs: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val scheme = MaterialTheme.colorScheme
    val statusColor = when {
        !svc.installed -> scheme.onSurfaceVariant.copy(alpha = 0.6f)
        svc.active -> scheme.primary
        svc.state.equals("failed", ignoreCase = true) -> scheme.error
        else -> scheme.onSurfaceVariant
    }
    val rowBg = when {
        selected -> scheme.primaryContainer.copy(alpha = 0.55f)
        hovered -> scheme.onSurface.copy(alpha = 0.08f)
        else -> Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(rowBg)
            .hoverable(source, enabled = svc.installed)
            .clickable(enabled = svc.installed, interactionSource = source, indication = null, onClick = onToggleLogs)
            .then(if (svc.installed) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SymIcon(statusIcon, size = 15.sp, filled = svc.active, color = statusColor)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = svc.unit,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(4.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (svc.installed && !svc.active) {
                CompactIconButton(
                    sym = Sym.PLAY_ARROW,
                    label = stringResource(R.string.linuxvm_action_start, svc.unit),
                    enabled = !busy,
                    onClick = { LinuxVmController.performServiceAction(svc.unit, "start") },
                )
            }
            if (svc.installed && svc.active && !svc.selfDaemon) {
                CompactIconButton(
                    sym = Sym.STOP,
                    label = stringResource(R.string.linuxvm_action_stop, svc.unit),
                    enabled = !busy,
                    tint = scheme.error.copy(alpha = 0.85f),
                    onClick = { LinuxVmController.performServiceAction(svc.unit, "stop") },
                )
            }
            if (svc.installed) {
                CompactIconButton(
                    sym = Sym.RESTART_ALT,
                    label = stringResource(R.string.linuxvm_action_restart, svc.unit),
                    enabled = !busy,
                    onClick = { LinuxVmController.performServiceAction(svc.unit, "restart") },
                )
                CompactIconButton(
                    sym = Sym.DESCRIPTION,
                    label = stringResource(R.string.linuxvm_action_logs, svc.unit),
                    enabled = true,
                    onClick = onToggleLogs,
                )
            }
            if (editingAllowlist) {
                CompactIconButton(
                    sym = Sym.CLOSE,
                    label = stringResource(R.string.linuxvm_action_remove_unit, svc.unit),
                    enabled = !busy,
                    onClick = { LinuxVmController.removeAllowlist(svc.unit) },
                )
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
