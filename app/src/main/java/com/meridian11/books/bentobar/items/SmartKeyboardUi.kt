package com.meridian11.books.bentobar.items

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.hardware.HardwareController
import com.meridian11.books.bentobar.ui.ChipRow
import com.meridian11.books.bentobar.ui.InfoRow
import com.meridian11.books.bentobar.ui.MenuDivider
import com.meridian11.books.bentobar.ui.MenuEntry
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.SectionLabel
import com.meridian11.books.bentobar.ui.SwitchRow
import com.meridian11.books.bentobar.ui.TextRow
import com.meridian11.books.bentobar.util.Now
import com.meridian11.books.bentobar.util.Sym

@Composable
private fun formatAgeLabel(ageMs: Long): String = when {
    ageMs >= RemoteActivitySample.NO_ACTIVITY_MS -> stringResource(R.string.keyboard_age_idle)
    ageMs < 1_000L -> stringResource(R.string.keyboard_age_just_now)
    ageMs < 60_000L -> stringResource(R.string.keyboard_age_seconds_ago, ageMs / 1000L)
    else -> stringResource(R.string.keyboard_age_idle)
}

@Composable
internal fun SmartKeyboardMenuCard(
    item: ItemConfig,
    devices: List<RemoteDeviceSummary>,
    host: MenuHost,
) {
    val smartEnabled = SmartKeyboardRouter.isEnabledOf(item)
    val useCamera = SmartKeyboardRouter.useCameraOf(item)
    val smartSnap by SmartKeyboardRouter.snapshotState.collectAsState()
    val attSnap by AttentionController.state.collectAsState()
    val desktopDevices = remember(devices) { devices.filter { it.isKeyboardMenuVisible } }
    val topoById = remember(item, desktopDevices) {
        SmartKeyboardRouter.topologyOf(item, desktopDevices).associateBy { it.deviceId }
    }
    val now = Now.elapsed()

    com.meridian11.books.bentobar.ui.BentoGroup {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (useCamera) R.string.keyboard_smart_card_title_camera
                        else R.string.keyboard_smart_card_title_cursor_only,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = when {
                        smartEnabled -> smartSnap.detail
                        useCamera -> stringResource(R.string.keyboard_smart_card_sub_camera)
                        else -> stringResource(R.string.keyboard_smart_card_sub_cursor_only)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = smartEnabled,
                onCheckedChange = { SmartKeyboardRouter.setEnabled(item, it) },
            )
        }

        if (smartEnabled) {
            Spacer(Modifier.height(8.dp))
            val targetTitle = if (smartSnap.desiredTarget.kind == SmartTargetKind.LOCAL) {
                stringResource(R.string.keyboard_smart_local_input)
            } else {
                desktopDevices.firstOrNull { it.id == smartSnap.desiredTarget.deviceId }?.displayTitle
                    ?: stringResource(R.string.keyboard_smart_remote_computer)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.keyboard_smart_arbitration_result, targetTitle, smartSnap.reason.label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (smartSnap.manualCooldownRemainingMs > 0L) {
                    TextButton(onClick = { SmartKeyboardRouter.clearManualOverride() }) {
                        Text(stringResource(R.string.keyboard_smart_resume_now, ((smartSnap.manualCooldownRemainingMs + 999L) / 1000L)))
                    }
                }
            }

            // Quick toggle for camera/gaze linkage + status row
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.keyboard_smart_link_camera),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(
                            if (useCamera) R.string.keyboard_smart_link_camera_on
                            else R.string.keyboard_smart_link_camera_off,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = useCamera,
                    onCheckedChange = { SmartKeyboardRouter.setUseCamera(item, it) },
                )
            }

            // Attention + Local Googlebook pointer status
            val attStatusText = when (attSnap.runState) {
                AttentionRunState.RUNNING -> "${attSnap.direction.label} (${String.format("%.1f", attSnap.fps)} FPS)"
                AttentionRunState.STARTING -> stringResource(R.string.keyboard_att_starting)
                AttentionRunState.PAUSED_BUSY -> stringResource(R.string.keyboard_att_busy)
                AttentionRunState.NO_PERMISSION -> stringResource(R.string.keyboard_att_no_permission)
                AttentionRunState.NO_CAMERA -> stringResource(R.string.keyboard_att_no_camera)
                AttentionRunState.REFUSED -> stringResource(R.string.keyboard_att_refused)
                AttentionRunState.FAILED -> stringResource(R.string.keyboard_att_failed)
                AttentionRunState.PAUSED_HIDDEN -> stringResource(R.string.keyboard_att_paused_hidden)
                AttentionRunState.OFF -> stringResource(R.string.keyboard_att_off)
            }
            val typingPrefix = if (smartSnap.typingHoldActive) "${stringResource(R.string.keyboard_smart_typing_prefix)} · " else ""
            val kind = smartSnap.localLastKind?.label ?: stringResource(R.string.keyboard_ptr_local)
            val ageText = formatAgeLabel(smartSnap.localPointerAgeMs)
            val localStatusText = "$typingPrefix$kind $ageText"
            if (useCamera) {
                InfoRow(
                    label = stringResource(R.string.keyboard_smart_row_gaze_local),
                    value = "$attStatusText · $localStatusText",
                    valueColor = if (attSnap.runState == AttentionRunState.NO_PERMISSION) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )

                if (attSnap.runState == AttentionRunState.NO_PERMISSION) {
                    MenuEntry(
                        icon = Sym.PHOTO_CAMERA_FRONT,
                        label = stringResource(R.string.keyboard_smart_grant_camera),
                        sub = stringResource(R.string.keyboard_smart_grant_camera_sub),
                    ) {
                        host.close()
                        Accesses.open(Env.app, Access.CAMERA)
                    }
                }
            } else {
                InfoRow(
                    label = stringResource(R.string.keyboard_smart_row_mode_local),
                    value = stringResource(R.string.keyboard_smart_mode_cursor_only_val, localStatusText),
                )
            }

            // Remote device telemetry breakdown
            if (desktopDevices.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                desktopDevices.forEach { dev ->
                    val topo = topoById[dev.id] ?: SmartDeviceTopology(dev.id)
                    val sample = smartSnap.remoteSamples[dev.id]
                    val hostTitle = topo.sanitizedHostId.takeIf { it.isNotEmpty() }?.let { hid ->
                        desktopDevices.firstOrNull { it.id == hid }?.displayTitle ?: hid
                    }
                    val nestedTag = if (hostTitle != null) stringResource(R.string.keyboard_smart_nested_in, hostTitle) else null
                    val disabledTag = if (!topo.enabled) stringResource(R.string.keyboard_smart_topo_disabled) else null
                    val roleTag = listOfNotNull(topo.direction.label, nestedTag, disabledTag).joinToString(" · ")
                    val actTag = when {
                        !topo.enabled -> stringResource(R.string.keyboard_smart_not_participating)
                        sample == null || !sample.reachable -> RemoteActivitySample.formatErrorLabel(sample?.error, topo.sanitizedPort)
                        else -> {
                            val tpAge = sample.trackpadEffectiveAgeMs(now)
                            val curAge = sample.cursorOrClickAgeMs(now)
                            val activityPart = if (tpAge < RemoteActivitySample.NO_ACTIVITY_MS && tpAge <= 2_500L) {
                                stringResource(R.string.keyboard_smart_trackpad_age, formatAgeLabel(tpAge))
                            } else {
                                stringResource(R.string.keyboard_smart_cursor_age, formatAgeLabel(curAge))
                            }
                            if (sample.rttMs > 0) "$activityPart (${sample.rttMs}ms)" else activityPart
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val dotColor = when {
                            !topo.enabled -> MaterialTheme.colorScheme.outline
                            sample?.reachable == true && sample.bestPointerAgeMs(now) <= 1_500L -> MaterialTheme.colorScheme.primary
                            sample?.reachable == true -> Color(0xFF2E7D32)
                            else -> Color(0xFFEF6C00)
                        }
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${dev.displayTitle} ($roleTag)",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = actTag,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (sample?.reachable == true) MaterialTheme.colorScheme.onSurface else Color(0xFFEF6C00),
                        )
                    }
                }
            }

            if (smartSnap.recentSwitches.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.keyboard_smart_recent_switches, smartSnap.recentSwitches.joinToString(" · ")),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val sameDirGroups = desktopDevices
                .mapNotNull { dev -> topoById[dev.id]?.takeIf { it.enabled }?.let { dev to it } }
                .filter { (_, t) -> t.direction != ScreenDirection.NONE && t.direction != ScreenDirection.OTHER }
                .groupBy { (_, t) -> t.direction }
            val missingNestedHint = sameDirGroups.values.any { list ->
                list.size >= 2 && list.none { (_, t) -> t.sanitizedHostId.isNotEmpty() }
            }
            if (missingNestedHint) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.keyboard_smart_missing_nested_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFEF6C00),
                )
            }

            if (!smartSnap.lastPollError.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = smartSnap.lastPollError!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFEF6C00),
                )
            }
        }
    }
}

@Composable
internal fun SmartKeyboardOptionsSection(
    item: ItemConfig,
    devices: List<RemoteDeviceSummary>,
    set: (ItemConfig) -> Unit,
) {
    val smartEnabled = SmartKeyboardRouter.isEnabledOf(item)
    val useCamera = SmartKeyboardRouter.useCameraOf(item)
    val autoAttention = SmartKeyboardRouter.autoAttentionOf(item)
    val switchToast = SmartKeyboardRouter.switchToastOf(item)

    fun updateAndSync(next: ItemConfig) {
        set(next)
        SmartKeyboardRouter.onConfigChanged()
    }

    Spacer(Modifier.height(8.dp))
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(stringResource(R.string.keyboard_smart_opt_header), style = MaterialTheme.typography.labelLarge)
        SwitchRow(
            label = stringResource(R.string.keyboard_smart_opt_enable),
            checked = smartEnabled,
            help = stringResource(R.string.keyboard_smart_opt_enable_help),
        ) { enabled ->
            updateAndSync(item.with(SmartKeyboardRouter.OPT_ENABLED, if (enabled) "true" else null))
        }

        SwitchRow(
            label = stringResource(R.string.keyboard_smart_opt_use_camera),
            checked = useCamera,
            help = stringResource(R.string.keyboard_smart_opt_use_camera_help),
        ) { enabled ->
            updateAndSync(item.with(SmartKeyboardRouter.OPT_USE_CAMERA, if (enabled) null else "false"))
        }

        if (useCamera) {
            SwitchRow(
                label = stringResource(R.string.keyboard_smart_opt_auto_attention),
                checked = autoAttention,
                help = stringResource(R.string.keyboard_smart_opt_auto_attention_help),
            ) { enabled ->
                updateAndSync(item.with(SmartKeyboardRouter.OPT_AUTO_ATTENTION, if (enabled) null else "false"))
            }
        }

        SwitchRow(
            label = stringResource(R.string.keyboard_smart_opt_switch_toast),
            checked = switchToast,
            help = stringResource(R.string.keyboard_smart_opt_switch_toast_help),
        ) { enabled ->
            updateAndSync(item.with(SmartKeyboardRouter.OPT_SWITCH_TOAST, if (enabled) "true" else null))
        }

        val nestedTrackpadOnly = SmartKeyboardRouter.nestedReturnOnTrackpadOnlyOf(item)
        SwitchRow(
            label = stringResource(R.string.keyboard_smart_opt_nested_trackpad_only),
            checked = nestedTrackpadOnly,
            help = stringResource(R.string.keyboard_smart_opt_nested_trackpad_only_help),
        ) { enabled ->
            updateAndSync(item.with(SmartKeyboardRouter.OPT_NESTED_TRACKPAD_ONLY, if (enabled) null else "false"))
        }

        val hwSnap by HardwareController.snapshot.collectAsState()
        if (hwSnap.suGranted && hwSnap.touchpad.installed) {
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.keyboard_smart_opt_remote_edge), style = MaterialTheme.typography.labelMedium)
            val edgePresets = listOf(0, 10, 14, 18, 24)
            val edgeLabels = edgePresets.map { mm ->
                if (mm == 0) stringResource(R.string.hardware_off_short)
                else stringResource(R.string.hardware_mm_fmt, mm)
            }
            val curEdge = hwSnap.touchpad.config.remotePalmEdgeMm
            val selEdgeIdx = edgePresets.indices.minByOrNull { kotlin.math.abs(edgePresets[it] - curEdge) } ?: 2
            ChipRow(labels = edgeLabels, selected = selEdgeIdx) { idx ->
                HardwareController.setTouchpadRemotePalmEdgeMm(edgePresets[idx].toFloat())
            }
            MenuNote(stringResource(R.string.keyboard_smart_opt_remote_edge_note))
        }

        Spacer(Modifier.height(6.dp))
        val desktopList = remember(devices) { devices.filter { it.isKeyboardCapable } }
        val topoList = remember(item, desktopList) { SmartKeyboardRouter.topologyOf(item, desktopList) }
        val topoById = remember(topoList) { topoList.associateBy { it.deviceId } }

        if (desktopList.isNotEmpty()) {
            SectionLabel(stringResource(R.string.keyboard_smart_topo_section, desktopList.size))
            MenuNote(stringResource(R.string.keyboard_smart_topo_note))
            Spacer(Modifier.height(4.dp))

            val dirOptions = listOf(
                ScreenDirection.UP,
                ScreenDirection.LEFT,
                ScreenDirection.RIGHT,
                ScreenDirection.OTHER,
                ScreenDirection.NONE,
            )

            desktopList.forEach { dev ->
                val topo = topoById[dev.id] ?: SmartDeviceTopology(deviceId = dev.id)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "${dev.displayTitle} (${dev.platformLabel})",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(
                                    if (dev.online) R.string.keyboard_smart_dev_online_port
                                    else R.string.keyboard_smart_dev_offline_port,
                                    topo.sanitizedPort,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = topo.enabled,
                            onCheckedChange = { checked ->
                                updateAndSync(
                                    SmartKeyboardRouter.withUpdatedDeviceTopology(
                                        item,
                                        desktopList,
                                        topo.copy(enabled = checked),
                                    ),
                                )
                            },
                        )
                    }

                    if (topo.enabled) {
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.keyboard_smart_screen_pos), style = MaterialTheme.typography.labelMedium)
                        val dirLabels = dirOptions.map { it.label }
                        val selDirIdx = dirOptions.indexOf(topo.direction).coerceAtLeast(0)
                        ChipRow(labels = dirLabels, selected = selDirIdx) { idx ->
                            updateAndSync(
                                SmartKeyboardRouter.withUpdatedDeviceTopology(
                                    item,
                                    desktopList,
                                    topo.copy(directionKey = dirOptions[idx].key),
                                ),
                            )
                        }

                        val candidateHosts = desktopList.filter { other ->
                            other.id != dev.id && !SmartTopologyCodec.wouldCycle(dev.id, other.id, topoById)
                        }
                        if (candidateHosts.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.keyboard_smart_nested_host), style = MaterialTheme.typography.labelMedium)
                            val hostLabels = listOf(stringResource(R.string.keyboard_smart_standalone_host)) +
                                candidateHosts.map { stringResource(R.string.keyboard_smart_nested_in, it.displayTitle) }
                            val hostIds = listOf("") + candidateHosts.map { it.id }
                            val selHostIdx = hostIds.indexOf(topo.sanitizedHostId).coerceAtLeast(0)
                            ChipRow(labels = hostLabels, selected = selHostIdx) { idx ->
                                updateAndSync(
                                    SmartKeyboardRouter.withUpdatedDeviceTopology(
                                        item,
                                        desktopList,
                                        topo.copy(hostedOnDeviceId = hostIds[idx]),
                                    ),
                                )
                            }
                        }

                        var portInput by remember(dev.id, topo.sanitizedPort) {
                            mutableStateOf(topo.sanitizedPort.toString())
                        }
                        TextRow(
                            label = stringResource(R.string.keyboard_smart_activity_port),
                            value = portInput,
                            placeholder = "19878",
                            numeric = true,
                        ) { next ->
                            portInput = next
                            val parsed = next.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 19878
                            updateAndSync(
                                SmartKeyboardRouter.withUpdatedDeviceTopology(
                                    item,
                                    desktopList,
                                    topo.copy(activityPort = parsed),
                                ),
                            )
                        }
                    }
                }
            }
        } else {
            MenuNote(stringResource(R.string.keyboard_smart_topo_empty_note))
        }

        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.keyboard_smart_telemetry_header), style = MaterialTheme.typography.labelLarge)
        MenuNote(stringResource(R.string.keyboard_smart_telemetry_note))
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = {
                    RemoteKeyboardItem.copyToClipboard("python3 mac_input_activity.py --port 19880")
                    RemoteKeyboardItem.toast(
                        Env.strOr(R.string.keyboard_toast_mac_telemetry_copied, "Copied Mac telemetry launch command"),
                    )
                },
            ) {
                Text(stringResource(R.string.keyboard_btn_copy_mac_telemetry))
            }
            OutlinedButton(
                onClick = {
                    RemoteKeyboardItem.copyToClipboard("powershell -NoProfile -ExecutionPolicy Bypass -File .\\win_input_activity.ps1 -Port 19880")
                    RemoteKeyboardItem.toast(
                        Env.strOr(R.string.keyboard_toast_win_telemetry_copied, "Copied Win telemetry launch command"),
                    )
                },
            ) {
                Text(stringResource(R.string.keyboard_btn_copy_win_telemetry))
            }
        }
    }
}
