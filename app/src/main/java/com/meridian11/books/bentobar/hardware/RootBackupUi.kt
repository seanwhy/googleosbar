package com.meridian11.books.bentobar.hardware

import android.widget.Toast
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.LocalPopupLayout
import com.meridian11.books.bentobar.items.Background
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.ui.BentoGroup
import com.meridian11.books.bentobar.ui.BentoSplitPane
import com.meridian11.books.bentobar.ui.InlineBanner
import com.meridian11.books.bentobar.ui.KeyValueRow
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuScaffold
import com.meridian11.books.bentobar.ui.ModePillRow
import com.meridian11.books.bentobar.ui.PopupTone
import com.meridian11.books.bentobar.ui.ScrollListPane
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.ui.SwitchRow
import com.meridian11.books.bentobar.util.Sym

/** One-tap background trigger reusable from other menus (e.g. HardwarePopupMenu). */
fun triggerQuickRootBackup() {
    RootBackupController.runBackupNow { ok ->
        Background.onMain {
            val msg = if (ok) {
                Env.strOr(R.string.rootbackup_status_run_started, "Backup started in background")
            } else {
                Env.strOr(R.string.rootbackup_status_runner_missing, "Backup scripts are not installed")
            }
            runCatching { Toast.makeText(Env.app, msg, Toast.LENGTH_SHORT).show() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RootBackupPopupMenu(@Suppress("UNUSED_PARAMETER") host: com.meridian11.books.bentobar.items.MenuHost) {
    val snap by RootBackupController.snapshot.collectAsState()
    var rightTab by remember { mutableIntStateOf(0) }

    val subtitle = when {
        !snap.checked -> stringResource(R.string.rootbackup_subtitle_loading)
        !snap.suGranted -> stringResource(R.string.rootbackup_subtitle_no_su)
        snap.runningNow -> stringResource(R.string.rootbackup_subtitle_running)
        !snap.binsReady -> stringResource(R.string.rootbackup_subtitle_missing_bins)
        snap.runState.lastStatus == "ok" -> stringResource(R.string.rootbackup_subtitle_ok)
        snap.runState.lastStatus == "error" -> stringResource(R.string.rootbackup_subtitle_error)
        else -> stringResource(R.string.rootbackup_subtitle_ready)
    }

    MenuScaffold(
        icon = RootBackupItem.icon,
        title = stringResource(R.string.item_rootbackup_title),
        subtitle = subtitle,
        trailing = {
            SmallIconButton(
                sym = Sym.REFRESH,
                label = stringResource(R.string.rootbackup_action_refresh),
                enabled = !snap.busy,
                onClick = { RootBackupController.refresh(force = true) },
            )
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
        if (!snap.suGranted) {
            BentoGroup {
                MenuNote(stringResource(R.string.rootbackup_no_su_note))
            }
            return@MenuScaffold
        }

        BentoSplitPane(
            leftWeight = 1.0f,
            rightWeight = 1.05f,
            left = {
                BentoGroup(title = stringResource(R.string.rootbackup_group_overview)) {
                    val engineVal = if (snap.binsReady) {
                        "${snap.resticVersion} · ${snap.rcloneVersion}"
                    } else {
                        stringResource(R.string.rootbackup_val_missing)
                    }
                    KeyValueRow(stringResource(R.string.rootbackup_row_engines), engineVal)

                    val schedLabel = if (snap.schedulerRunning) {
                        stringResource(R.string.rootbackup_val_running)
                    } else {
                        stringResource(R.string.rootbackup_val_stopped)
                    }
                    val gateLabel = "$schedLabel · ${if (snap.acPowered) "AC" else "BAT"}/${if (snap.wifiConnected) "Wi-Fi" else "NO-WF"}"
                    KeyValueRow(stringResource(R.string.rootbackup_row_scheduler), gateLabel)

                    val nowSec = System.currentTimeMillis() / 1000L
                    val age = RootBackupRules.formatAge(
                        snap.runState.lastOkEpoch.takeIf { it > 0L } ?: snap.runState.lastRunEpoch,
                        nowSec,
                    )
                    val lastRunText = when {
                        snap.runState.lastRunEpoch <= 0L -> stringResource(R.string.rootbackup_val_never)
                        snap.runState.lastDurationSec > 0 -> "${snap.runState.lastStatus} · $age · ${snap.runState.lastDurationSec}s"
                        else -> "${snap.runState.lastStatus} · $age"
                    }
                    KeyValueRow(stringResource(R.string.rootbackup_row_last_run), lastRunText)

                    KeyValueRow(
                        stringResource(R.string.rootbackup_row_retention),
                        stringResource(
                            R.string.rootbackup_val_retention,
                            snap.config.keepDaily,
                            snap.config.keepWeekly,
                            snap.config.keepMonthly,
                        ),
                    )
                }

                BentoGroup(title = stringResource(R.string.rootbackup_section_targets)) {
                    val nasVal = formatTargetSummary(
                        enabled = snap.config.nasEnabled,
                        configured = snap.nasRemoteConfigured,
                        status = snap.runState.nasStatus,
                        snapshots = snap.runState.nasSnapshots,
                    )
                    KeyValueRow(stringResource(R.string.rootbackup_row_nas, snap.config.nasRemote), nasVal)

                    val cloudVal = formatTargetSummary(
                        enabled = snap.config.cloudEnabled,
                        configured = snap.cloudRemoteConfigured,
                        status = snap.runState.cloudStatus,
                        snapshots = snap.runState.cloudSnapshots,
                    )
                    KeyValueRow(stringResource(R.string.rootbackup_row_cloud, snap.config.cloudRemote), cloudVal)

                    if (!snap.passwordExists || !snap.rcloneConfExists) {
                        MenuNote(stringResource(R.string.rootbackup_setup_hint))
                    }

                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { RootBackupController.runBackupNow() },
                            enabled = !snap.busy && !snap.runningNow && snap.binsReady && snap.runnerInstalled,
                        ) {
                            Text(stringResource(R.string.rootbackup_btn_run_now))
                        }
                        OutlinedButton(
                            onClick = { RootBackupController.runCheckNow() },
                            enabled = !snap.busy && !snap.runningNow && snap.binsReady && snap.runnerInstalled,
                        ) {
                            Text(stringResource(R.string.rootbackup_btn_check))
                        }
                        if (!snap.runnerInstalled || !snap.schedulerInstalled) {
                            OutlinedButton(
                                onClick = { RootBackupController.installAndEnable() },
                                enabled = !snap.busy,
                            ) {
                                Text(stringResource(R.string.rootbackup_btn_install))
                            }
                        }
                    }
                }
            },
            right = {
                BentoGroup {
                    ModePillRow(
                        labels = listOf(
                            stringResource(R.string.rootbackup_tab_logs),
                            stringResource(R.string.rootbackup_tab_config),
                        ),
                        selected = rightTab,
                        onSelect = { rightTab = it },
                    )
                    Spacer(Modifier.height(4.dp))
                    if (rightTab == 0) {
                        RootBackupLogsTab(snap)
                    } else {
                        RootBackupConfigTab(snap)
                    }
                }
            },
        )
    }
}

@Composable
private fun RootBackupLogsTab(snap: RootBackupRules.RootBackupSnapshot) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.rootbackup_section_logs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        val copiedLogs = stringResource(R.string.rootbackup_toast_logs_copied)
        SmallIconButton(
            sym = Sym.CONTENT_COPY,
            label = stringResource(R.string.rootbackup_btn_copy_logs),
            enabled = snap.recentLogs.isNotEmpty(),
            onClick = {
                Env.copy(snap.recentLogs.joinToString("\n"))
                Toast.makeText(Env.app, copiedLogs, Toast.LENGTH_SHORT).show()
            },
        )
    }
    ScrollListPane(
        isEmpty = snap.recentLogs.isEmpty(),
        emptyText = stringResource(R.string.rootbackup_logs_empty),
    ) {
        items(snap.recentLogs.takeLast(60)) { line ->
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RootBackupConfigTab(snap: RootBackupRules.RootBackupSnapshot) {
    var nasEnabled by remember(snap.config.nasEnabled) { mutableStateOf(snap.config.nasEnabled) }
    var nasRemote by remember(snap.config.nasRemote) { mutableStateOf(snap.config.nasRemote) }
    var nasSubpath by remember(snap.config.nasSubpath) { mutableStateOf(snap.config.nasSubpath) }
    var cloudEnabled by remember(snap.config.cloudEnabled) { mutableStateOf(snap.config.cloudEnabled) }
    var cloudRemote by remember(snap.config.cloudRemote) { mutableStateOf(snap.config.cloudRemote) }
    var cloudSubpath by remember(snap.config.cloudSubpath) { mutableStateOf(snap.config.cloudSubpath) }
    var cloudProxyAuto by remember(snap.config.cloudProxyMode) { mutableStateOf(snap.config.cloudProxyMode != "off") }

    val layout = LocalPopupLayout.current
    val formModifier = if (layout.collapsed) {
        Modifier.fillMaxWidth()
    } else {
        Modifier.fillMaxWidth().heightIn(max = layout.listMaxHeightDp.dp).verticalScroll(rememberScrollState())
    }

    Column(
        modifier = formModifier.padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(R.string.rootbackup_cfg_nas_enable), style = MaterialTheme.typography.bodySmall)
            Switch(checked = nasEnabled, onCheckedChange = { nasEnabled = it })
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = nasRemote,
                onValueChange = { nasRemote = it },
                label = { Text(stringResource(R.string.rootbackup_cfg_nas_remote)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = nasSubpath,
                onValueChange = { nasSubpath = it },
                label = { Text(stringResource(R.string.rootbackup_cfg_nas_subpath)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(R.string.rootbackup_cfg_cloud_enable), style = MaterialTheme.typography.bodySmall)
            Switch(checked = cloudEnabled, onCheckedChange = { cloudEnabled = it })
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = cloudRemote,
                onValueChange = { cloudRemote = it },
                label = { Text(stringResource(R.string.rootbackup_cfg_cloud_remote)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = cloudSubpath,
                onValueChange = { cloudSubpath = it },
                label = { Text(stringResource(R.string.rootbackup_cfg_cloud_subpath)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(R.string.rootbackup_cfg_cloud_proxy), style = MaterialTheme.typography.bodySmall)
            Switch(checked = cloudProxyAuto, onCheckedChange = { cloudProxyAuto = it })
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilledTonalButton(
                onClick = {
                    RootBackupController.saveConfig(
                        snap.config.copy(
                            nasEnabled = nasEnabled,
                            nasRemote = nasRemote.trim(),
                            nasSubpath = nasSubpath.trim(),
                            cloudEnabled = cloudEnabled,
                            cloudRemote = cloudRemote.trim(),
                            cloudSubpath = cloudSubpath.trim(),
                            cloudProxyMode = if (cloudProxyAuto) "auto" else "off",
                        ),
                    )
                },
                enabled = !snap.busy,
            ) {
                Text(stringResource(R.string.rootbackup_btn_save_config))
            }
            val copiedMsg = stringResource(R.string.rootbackup_toast_cmd_copied)
            OutlinedButton(
                onClick = {
                    Env.copy(RootBackupRules.RCLONE_CONFIG_CMD)
                    Toast.makeText(Env.app, copiedMsg, Toast.LENGTH_SHORT).show()
                },
            ) {
                Text(stringResource(R.string.rootbackup_btn_copy_rclone_cmd))
            }
            OutlinedButton(
                onClick = { RootBackupController.toggleScheduler(!snap.schedulerRunning) },
                enabled = !snap.busy && snap.schedulerInstalled,
            ) {
                Text(
                    if (snap.schedulerRunning) stringResource(R.string.rootbackup_btn_stop_sched)
                    else stringResource(R.string.rootbackup_btn_start_sched),
                )
            }
        }
    }
}

@Composable
private fun formatTargetSummary(
    enabled: Boolean,
    configured: Boolean,
    status: String,
    snapshots: Int,
): String = when {
    !enabled -> stringResource(R.string.rootbackup_target_disabled)
    !configured -> stringResource(R.string.rootbackup_target_unconfigured)
    snapshots >= 0 -> stringResource(R.string.rootbackup_target_status_snaps, status, snapshots)
    else -> status
}

@Composable
internal fun RootBackupItemOptions() {
    val snap by RootBackupController.snapshot.collectAsState()
    LaunchedEffect(Unit) {
        RootBackupController.refreshIfStale()
    }
    val enabled = snap.suGranted && !snap.busy
    val cfg = snap.config

    SwitchRow(
        label = stringResource(R.string.rootbackup_opt_schedule),
        checked = cfg.scheduleEnabled,
        help = stringResource(R.string.rootbackup_opt_schedule_help),
        enabled = enabled,
        onChange = { on -> RootBackupController.saveConfig(cfg.copy(scheduleEnabled = on)) },
    )
    SwitchRow(
        label = stringResource(R.string.rootbackup_opt_require_ac),
        checked = cfg.requireAc,
        help = stringResource(R.string.rootbackup_opt_require_ac_help),
        enabled = enabled,
        onChange = { on -> RootBackupController.saveConfig(cfg.copy(requireAc = on)) },
    )
    SwitchRow(
        label = stringResource(R.string.rootbackup_opt_require_wifi),
        checked = cfg.requireWifi,
        help = stringResource(R.string.rootbackup_opt_require_wifi_help),
        enabled = enabled,
        onChange = { on -> RootBackupController.saveConfig(cfg.copy(requireWifi = on)) },
    )
    SwitchRow(
        label = stringResource(R.string.rootbackup_opt_nas),
        checked = cfg.nasEnabled,
        help = stringResource(R.string.rootbackup_opt_nas_help),
        enabled = enabled,
        onChange = { on -> RootBackupController.saveConfig(cfg.copy(nasEnabled = on)) },
    )
    SwitchRow(
        label = stringResource(R.string.rootbackup_opt_cloud),
        checked = cfg.cloudEnabled,
        help = stringResource(R.string.rootbackup_opt_cloud_help),
        enabled = enabled,
        onChange = { on -> RootBackupController.saveConfig(cfg.copy(cloudEnabled = on)) },
    )
}
