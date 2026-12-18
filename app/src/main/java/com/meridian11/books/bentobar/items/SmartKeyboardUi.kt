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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.data.ItemConfig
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

private fun formatAgeLabel(ageMs: Long): String = when {
    ageMs >= RemoteActivitySample.NO_ACTIVITY_MS -> "静止"
    ageMs < 1_000L -> "刚刚"
    ageMs < 60_000L -> "${ageMs / 1000L}s 前"
    else -> "静止"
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (smartEnabled) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                else MaterialTheme.colorScheme.surfaceContainerLow,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (useCamera) "智能焦点联动 (注意力 + 光标)" else "智能焦点联动 (仅光标模式)",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = when {
                        smartEnabled -> smartSnap.detail
                        useCamera -> "根据视线方向与各机鼠标/触控板活跃度自动切换键盘目标"
                        else -> "不联动摄像头，仅以本机与远端鼠标/触控板活跃机器为准切换键盘"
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
                "本机输入"
            } else {
                desktopDevices.firstOrNull { it.id == smartSnap.desiredTarget.deviceId }?.displayTitle ?: "远程电脑"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "仲裁结果：$targetTitle · ${smartSnap.reason.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (smartSnap.manualCooldownRemainingMs > 0L) {
                    TextButton(onClick = { SmartKeyboardRouter.clearManualOverride() }) {
                        Text("立即恢复 (${((smartSnap.manualCooldownRemainingMs + 999L) / 1000L)}s)")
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
                        text = "联动摄像头视线",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = if (useCamera) "开启：结合视线与离席超时切换" else "关闭后仅按光标/触控板运动切换，不调用摄像头",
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
                AttentionRunState.STARTING -> "启动中…"
                AttentionRunState.PAUSED_BUSY -> "摄像头被占用"
                AttentionRunState.NO_PERMISSION -> "缺少相机权限"
                AttentionRunState.NO_CAMERA -> "无可用摄像头"
                AttentionRunState.REFUSED -> "相机被拒绝"
                AttentionRunState.FAILED -> "初始化失败"
                AttentionRunState.PAUSED_HIDDEN -> "已休眠"
                AttentionRunState.OFF -> "未启动"
            }
            val localStatusText = buildString {
                if (smartSnap.typingHoldActive) append("打字中 · ")
                val kind = smartSnap.localLastKind?.label ?: "本机指针"
                append("$kind ${formatAgeLabel(smartSnap.localPointerAgeMs)}")
            }
            if (useCamera) {
                InfoRow(
                    label = "视线 / 本机",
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
                        label = "授予摄像头权限以启用视线检测",
                        sub = "无相机权限时仍会依据本机与远端鼠标/触控板自动切换",
                    ) {
                        host.close()
                        Accesses.open(Env.app, Access.CAMERA)
                    }
                }
            } else {
                InfoRow(
                    label = "模式 / 本机",
                    value = "仅光标 · $localStatusText",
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
                    val roleTag = buildString {
                        append(topo.direction.label)
                        if (hostTitle != null) append(" · 嵌套于 $hostTitle")
                        if (!topo.enabled) append(" · 已停用")
                    }
                    val actTag = when {
                        !topo.enabled -> "未参与联动"
                        sample == null || !sample.reachable -> RemoteActivitySample.formatErrorLabel(sample?.error, topo.sanitizedPort)
                        else -> {
                            val tpAge = sample.trackpadEffectiveAgeMs(now)
                            val curAge = sample.cursorOrClickAgeMs(now)
                            buildString {
                                if (tpAge < RemoteActivitySample.NO_ACTIVITY_MS && tpAge <= 2_500L) {
                                    append("触控板 ${formatAgeLabel(tpAge)}")
                                } else {
                                    append("光标 ${formatAgeLabel(curAge)}")
                                }
                                if (sample.rttMs > 0) append(" (${sample.rttMs}ms)")
                            }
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
                    text = "最近切换：${smartSnap.recentSwitches.joinToString(" · ")}",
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
                    text = "提示：同方向有多台桌面设备，若其中一台为全屏远程桌面，请在选项中设置「嵌套宿主关系」以防频繁互切",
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
    MenuDivider()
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
        Text("智能焦点联动与多屏拓扑 (注意力 + 光标)", style = MaterialTheme.typography.labelLarge)
        SwitchRow(
            label = "启用智能键盘跟随切换",
            checked = smartEnabled,
            help = "综合 Googlebook 摄像头视线（可选）、本机触控点击及各远端电脑鼠标/触控板状态自动切换键盘目标；手动快捷键接管后自动让步 8 秒",
        ) { enabled ->
            updateAndSync(item.with(SmartKeyboardRouter.OPT_ENABLED, if (enabled) "true" else null))
        }

        SwitchRow(
            label = "联动摄像头视线检测",
            checked = useCamera,
            help = "开启后结合摄像头视线方向与离席超时辅助切换；关闭后不调用摄像头，完全以触发光标/触控板运动的机器为准切换键盘",
        ) { enabled ->
            updateAndSync(item.with(SmartKeyboardRouter.OPT_USE_CAMERA, if (enabled) null else "false"))
        }

        if (useCamera) {
            SwitchRow(
                label = "开启联动时自动启动注意力检测",
                checked = autoAttention,
                help = "即使未在状态栏放置「注意力监测」图标，开启智能联动时也会自动拉起相机视线识别；离开视野 5 秒自动切回本机",
            ) { enabled ->
                updateAndSync(item.with(SmartKeyboardRouter.OPT_AUTO_ATTENTION, if (enabled) null else "false"))
            }
        }

        SwitchRow(
            label = "自动切换目标时显示底部气泡提示",
            checked = switchToast,
            help = "关闭时仅在状态栏图标默默切换目标，避免频繁切换时打扰视线",
        ) { enabled ->
            updateAndSync(item.with(SmartKeyboardRouter.OPT_SWITCH_TOAST, if (enabled) "true" else null))
        }

        val nestedTrackpadOnly = SmartKeyboardRouter.nestedReturnOnTrackpadOnlyOf(item)
        SwitchRow(
            label = "全屏远程嵌套保活（仅宿主机触控板切回宿主机）",
            checked = nestedTrackpadOnly,
            help = "当前映射到嵌套远端电脑时，宿主机普通鼠标移动或停止不再切回宿主机；仅在宿主机触控板滑动/手势切换（如四指切桌面）时才切回宿主机，避免频繁抖动",
        ) { enabled ->
            updateAndSync(item.with(SmartKeyboardRouter.OPT_NESTED_TRACKPAD_ONLY, if (enabled) null else "false"))
        }

        Spacer(Modifier.height(6.dp))
        val desktopList = remember(devices) { devices.filter { it.isKeyboardCapable } }
        val topoList = remember(item, desktopList) { SmartKeyboardRouter.topologyOf(item, desktopList) }
        val topoById = remember(topoList) { topoList.associateBy { it.deviceId } }

        if (desktopList.isNotEmpty()) {
            SectionLabel("各设备屏幕方向与远程嵌套关系 (${desktopList.size})")
            MenuNote("若某台 Windows 是通过另一台 Mac 里的远程桌面控制的，请将它的「宿主机器」设为该 Mac：当两者光标同动时自动切给远程目标，仅 Mac 触控板在动时切回 Mac。")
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
                                text = if (dev.online) "在线 · 遥测端口 ${topo.sanitizedPort}" else "离线 · 遥测端口 ${topo.sanitizedPort}",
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
                        Text("屏幕方位（对应注意力方向）", style = MaterialTheme.typography.labelMedium)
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
                            Text("嵌套宿主关系（防远程桌面光标冲突）", style = MaterialTheme.typography.labelMedium)
                            val hostLabels = listOf("独立主机") + candidateHosts.map { "嵌套于 ${it.displayTitle}" }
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
                            label = "活动遥测端口 (默认 19878，自动兼容 19880)",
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
            MenuNote("同步到目标桌面设备后，可在此配置每台电脑的屏幕方位与远程桌面嵌套关系。")
        }

        Spacer(Modifier.height(6.dp))
        Text("对端光标/触控板遥测来源 (优先 NetTransfer :19878 · 兼容脚本 :19880)", style = MaterialTheme.typography.labelLarge)
        MenuNote("若桌面端 NetTransfer 已内置 /api/input/activity，直接复用 :19878 零配置即可用；未升级前也可在 Mac/Windows 运行仓库 tools/activity_agent/ 下的伴侣脚本（自动回退 :19880）。")
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = {
                    RemoteKeyboardItem.copyToClipboard("python3 mac_input_activity.py --port 19880")
                    RemoteKeyboardItem.toast("已复制 Mac 遥测启动命令")
                },
            ) {
                Text("复制 Mac 启动命令")
            }
            OutlinedButton(
                onClick = {
                    RemoteKeyboardItem.copyToClipboard("powershell -NoProfile -ExecutionPolicy Bypass -File .\\win_input_activity.ps1 -Port 19880")
                    RemoteKeyboardItem.toast("已复制 Win 启动命令")
                },
            ) {
                Text("复制 Win 启动命令")
            }
        }
    }
}
