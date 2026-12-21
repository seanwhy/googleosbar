package com.meridian11.books.bentobar.items

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.res.pluralStringResource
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
import com.meridian11.books.bentobar.ui.CompactIconActionButton
import com.meridian11.books.bentobar.ui.CompactIconButton
import com.meridian11.books.bentobar.ui.InlineBanner
import com.meridian11.books.bentobar.ui.KeyValueRow
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuScaffold
import com.meridian11.books.bentobar.ui.ModePillRow
import com.meridian11.books.bentobar.ui.PopupTone
import com.meridian11.books.bentobar.ui.ScrollListPane
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.util.Sym
import com.meridian11.books.bentobar.util.SymIcon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.Executors

data class TailnetUiSnapshot(
    val loading: Boolean = false,
    val acting: Boolean = false,
    val vpsSummary: TailnetSummaryResponse? = null,
    val vpsError: String? = null,
    val vmStatus: VmTailnetStatusResponse? = null,
    val vmReachable: Boolean = false,
    val actionMessage: String? = null,
    val actionOk: Boolean = true,
    val updateReply: VmNetTransferActionReply? = null,
    val identityRegistered: Boolean = false,
    val dashboardUrl: String = CloudClipboardProtocol.DEFAULT_VPS_URL,
    val updatedAtMs: Long = 0L,
)

object TailnetController {
    private const val POLL_INTERVAL_MS = 30_000L
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "BentoBar-Tailnet").apply { isDaemon = true }
    }
    private val _state = MutableStateFlow(TailnetUiSnapshot())
    val state: StateFlow<TailnetUiSnapshot> = _state.asStateFlow()

    @Volatile private var live = false
    @Volatile private var lastStartedMs = 0L
    @Volatile private var inFlightRefresh = false

    fun onLive() {
        live = true
        maybeRefresh(force = true)
    }

    fun onIdle() {
        live = false
    }

    fun tick(nowMs: Long) {
        if (!live) return
        if (nowMs - lastStartedMs >= POLL_INTERVAL_MS) {
            maybeRefresh(force = false)
        }
    }

    fun refresh(force: Boolean = true) {
        maybeRefresh(force = force)
    }

    private fun maybeRefresh(force: Boolean) {
        if (inFlightRefresh && !force) return
        val now = System.currentTimeMillis()
        if (!force && now - lastStartedMs < 3_000L) return
        lastStartedMs = now
        inFlightRefresh = true
        _state.value = _state.value.copy(loading = true)
        executor.execute {
            try {
                val snap = collectSnapshot(
                    previous = _state.value,
                    actionMessage = _state.value.actionMessage,
                    actionOk = _state.value.actionOk,
                    updateReply = _state.value.updateReply,
                )
                _state.value = snap
                runCatching { Ticker.refresh("tailnet") }
            } finally {
                inFlightRefresh = false
            }
        }
    }

    fun runAction(action: String, code: String? = null) {
        if (_state.value.acting) return
        _state.value = _state.value.copy(
            acting = true,
            actionMessage = Env.strOr(R.string.tailnet_action_running, "Running $action…", action),
            actionOk = true,
        )
        executor.execute {
            try {
                val timeoutMs = if (action == "upgrade" || action == "enroll") 90_000 else 30_000
                val reply = TailnetVmBridge.postAction(action = action, code = code, timeoutMs = timeoutMs)
                val nextUpdate = if (action == "check_update") reply else _state.value.updateReply
                val fallbackMsg = if (reply.ok) {
                    Env.strOr(R.string.tailnet_action_succeeded, "Action succeeded")
                } else {
                    Env.strOr(R.string.tailnet_action_failed, "Action failed")
                }
                val fresh = collectSnapshot(
                    previous = _state.value,
                    actionMessage = reply.message.ifBlank { fallbackMsg },
                    actionOk = reply.ok,
                    updateReply = nextUpdate,
                )
                _state.value = fresh.copy(acting = false)
                runCatching { Ticker.refresh("tailnet") }
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    acting = false,
                    actionOk = false,
                    actionMessage = t.message ?: t.javaClass.simpleName,
                )
            }
        }
    }

    private fun collectSnapshot(
        previous: TailnetUiSnapshot,
        actionMessage: String?,
        actionOk: Boolean,
        updateReply: VmNetTransferActionReply?,
    ): TailnetUiSnapshot {
        val vm = runCatching { TailnetVmBridge.fetchStatus() }.getOrNull()
        val identity = runCatching { CloudClipboardStore.loadIdentity() }.getOrElse { NetTransferIdentity() }
        var vpsSummary: TailnetSummaryResponse? = previous.vpsSummary
        var vpsError: String? = null
        if (identity.isRegistered) {
            runCatching { CloudClipboardClient.fetchTailnetSummary(identity) }
                .onSuccess { vpsSummary = it }
                .onFailure { vpsError = it.message ?: it.javaClass.simpleName }
        }
        val baseDashboard = (vpsSummary?.dashboardUrl?.takeIf { it.isNotBlank() }
            ?: vm?.agent?.vpsUrl?.takeIf { it.isNotBlank() }
            ?: identity.vpsUrl.takeIf { it.isNotBlank() }
            ?: CloudClipboardProtocol.DEFAULT_VPS_URL).trimEnd('/')
        return TailnetUiSnapshot(
            loading = false,
            acting = false,
            vpsSummary = vpsSummary,
            vpsError = vpsError,
            vmStatus = vm,
            vmReachable = vm != null,
            actionMessage = actionMessage,
            actionOk = actionOk,
            updateReply = updateReply,
            identityRegistered = identity.isRegistered,
            dashboardUrl = baseDashboard,
            updatedAtMs = System.currentTimeMillis(),
        )
    }
}

object TailnetItem : ItemType("tailnet", R.string.item_tailnet_title, "brand:tailscale", R.string.item_tailnet_desc) {
    override val group = ItemGroup.TOOLS
    override val menuWidthDp = 680
    override val popupSpec = PopupSpec.workspace(680)
    override val refreshMs = 5_000L
    override val canBeActive = true
    override val trigger = Trigger(R.string.trigger_tailnet, R.string.trigger_tailnet_short)

    override fun onLive() {
        TailnetController.onLive()
    }

    override fun onIdle() {
        TailnetController.onIdle()
    }

    override fun sample(now: Long) {
        TailnetController.tick(System.currentTimeMillis())
    }

    override fun menuOpening(item: ItemConfig) {
        TailnetController.refresh(force = true)
    }

    override fun state(item: ItemConfig): ItemState = buildState(TailnetController.state.value)

    internal fun builtInAutoUpdateSummary(agent: VmNetTransferAgentStatus): Pair<String, Boolean> {
        val updater = agent.builtInUpdater
        return if (agent.isV040OrNewer) {
            val hasWarn = updater != null && (updater.failureCount > 0 || updater.lastError.isNotBlank())
            val label = updater?.summary?.takeIf { it.isNotBlank() }
                ?: Env.strOr(R.string.tailnet_auto_update_builtin_server, "v0.4.0+ built-in silent server auto-update")
            label to hasWarn
        } else if (agent.version.isNotBlank()) {
            Env.strOr(
                R.string.tailnet_auto_update_upgrade_hint,
                "Currently v${agent.version}; upgrade to v0.4.0+ for auto-updates",
                agent.version,
            ) to true
        } else {
            Env.strOr(R.string.tailnet_auto_update_builtin, "v0.4.0+ Agent built-in silent auto-update") to false
        }
    }

    internal fun buildState(snap: TailnetUiSnapshot): ItemState {
        val vps = snap.vpsSummary
        val vmTailnet = snap.vmStatus?.tailnet
        val agent = snap.vmStatus?.agent

        val online = when {
            vps != null -> vps.onlineNodes
            vmTailnet != null && vmTailnet.available -> vmTailnet.onlineNodes
            else -> -1
        }
        val total = when {
            vps != null -> vps.totalNodes
            vmTailnet != null && vmTailnet.available -> vmTailnet.totalNodes
            else -> -1
        }
        val agentAlert = snap.vmReachable && agent != null && agent.installed && !agent.active
        val netAlert = (vps?.alertCount ?: 0) > 0
        val hasAlert = agentAlert || netAlert

        val text = when {
            online >= 0 && total > 0 -> "$online/$total"
            snap.loading -> "…"
            !snap.vmReachable && vps == null -> Env.strOr(R.string.tailnet_bar_offline, "Offline")
            else -> "--"
        }
        val tone = when {
            hasAlert -> Tone.ALERT
            !snap.vmReachable && vps == null -> Tone.WARN
            else -> Tone.NORMAL
        }
        val agentDesc = when {
            !snap.vmReachable -> Env.strOr(R.string.tailnet_agent_vm_disconnected, "VM not connected")
            agent == null -> Env.strOr(R.string.tailnet_agent_unknown, "Unknown")
            !agent.installed -> Env.strOr(R.string.tailnet_agent_not_installed, "NetTransfer not installed")
            agent.active -> if (agent.version.isNotBlank()) {
                Env.strOr(R.string.tailnet_agent_active_version, "NetTransfer ${agent.version}", agent.version)
            } else {
                Env.strOr(R.string.tailnet_agent_active_running, "NetTransfer running")
            }
            else -> Env.strOr(R.string.tailnet_agent_stopped, "NetTransfer stopped (${agent.state})", agent.state)
        }
        val tailnetDesc = if (online >= 0 && total >= 0) {
            Env.strOr(R.string.tailnet_nodes_online_summary, "$online/$total nodes online", online, total)
        } else {
            Env.strOr(R.string.tailnet_not_ready, "Tailnet not ready")
        }
        val updaterSummary = agent?.builtInUpdater?.summary?.takeIf { it.isNotBlank() }
        val tip = buildString {
            append(Env.strOr(R.string.tailnet_tip_summary, "Tailscale $tailnetDesc · $agentDesc", tailnetDesc, agentDesc))
            updaterSummary?.let {
                append("\n")
                append(it)
            }
            vps?.topAlert?.takeIf { it.isNotBlank() }?.let {
                append("\n")
                append(Env.strOr(R.string.tailnet_tip_alert, "Alert: $it", it))
            }
        }
        return ItemState(
            icon = icon,
            filled = online > 0 || (agent?.active == true),
            text = text,
            desc = Env.strOr(R.string.tailnet_state_desc, "Tailscale $tailnetDesc, $agentDesc", tailnetDesc, agentDesc),
            active = hasAlert || (!snap.vmReachable && vps == null),
            tone = tone,
            tooltip = tip,
            textLimit = 10,
        )
    }

    override val menu: (@Composable (ItemConfig, MenuHost) -> Unit) = { _, host ->
        val snap by TailnetController.state.collectAsState()
        var showLogs by remember { mutableStateOf(false) }
        var enrollCode by remember { mutableStateOf("") }
        var nodeTab by rememberSaveable { mutableIntStateOf(0) }

        val vps = snap.vpsSummary
        val vmTailnet = snap.vmStatus?.tailnet
        val onlineCount = vps?.onlineNodes ?: vmTailnet?.onlineNodes ?: 0
        val totalCount = vps?.totalNodes ?: vmTailnet?.totalNodes ?: 0
        val directRatioPct = ((vps?.directRatio ?: vmTailnet?.directRatio ?: 0.0) * 100.0).toInt()
        val primaryDerp = (vps?.primaryDerp ?: vmTailnet?.primaryDerp).orEmpty().ifBlank { "--" }
        val derpMs = vps?.primaryDerpMs?.let { String.format(Locale.US, "%.1f ms", it) }
        val derpLabel = if (derpMs != null) "$primaryDerp ($derpMs)" else primaryDerp

        val subtitle = when {
            totalCount > 0 -> stringResource(
                R.string.tailnet_subtitle_stats,
                onlineCount,
                totalCount,
                directRatioPct,
                derpLabel,
            )
            snap.loading -> stringResource(R.string.tailnet_subtitle_loading)
            else -> stringResource(R.string.tailnet_subtitle_idle)
        }

        val bannerText = vps?.topAlert?.takeIf { it.isNotBlank() }?.let { alert ->
            pluralStringResource(R.plurals.tailnet_vps_alert, vps.alertCount, vps.alertCount, alert)
        } ?: snap.vpsError?.takeIf { it.isNotBlank() }?.let { err ->
            stringResource(R.string.tailnet_vps_error, err)
        }

        MenuScaffold(
            icon = icon,
            title = stringResource(R.string.item_tailnet_title),
            subtitle = subtitle,
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SmallIconButton(
                        sym = Sym.REFRESH,
                        label = stringResource(R.string.tailnet_action_refresh),
                        enabled = !snap.loading && !snap.acting,
                        onClick = { TailnetController.refresh(force = true) },
                    )
                    SmallIconButton(
                        sym = Sym.LAN,
                        label = stringResource(R.string.tailnet_action_open_dashboard),
                        onClick = {
                            openExternalUrl("${snap.dashboardUrl.trimEnd('/')}/tailnet")
                            host.close()
                        },
                    )
                }
            },
            banner = if (bannerText != null) {
                { InlineBanner(title = bannerText, tone = PopupTone.WARN, icon = Sym.WARNING) }
            } else null,
        ) {
            val displayNodes = buildDisplayNodes(vps, vmTailnet)
            val onlineNodes = displayNodes.filter { it.online }
            val offlineNodes = displayNodes.filter { !it.online }
            val visibleNodes = if (nodeTab == 0) onlineNodes else offlineNodes
            val emptyNodesText = when {
                displayNodes.isEmpty() && !snap.identityRegistered && !snap.vmReachable ->
                    stringResource(R.string.tailnet_nodes_unconfigured)
                displayNodes.isEmpty() -> stringResource(R.string.tailnet_nodes_empty)
                nodeTab == 0 -> stringResource(R.string.tailnet_nodes_online_empty)
                else -> stringResource(R.string.tailnet_nodes_offline_empty)
            }
            BentoSplitPane(
                leftWeight = 1.1f,
                rightWeight = 0.95f,
                left = {
                    BentoGroup(title = stringResource(R.string.tailnet_section_nodes, displayNodes.size)) {
                        ModePillRow(
                            labels = listOf(
                                stringResource(R.string.tailnet_tab_online, onlineNodes.size),
                                stringResource(R.string.tailnet_tab_offline, offlineNodes.size),
                            ),
                            selected = nodeTab,
                            onSelect = { nodeTab = it },
                        )
                        ScrollListPane(
                            isEmpty = visibleNodes.isEmpty(),
                            emptyText = emptyNodesText,
                        ) {
                            itemsIndexed(
                                items = visibleNodes,
                                key = { idx, it -> "$idx:${it.ip}:${it.name}" },
                            ) { _, node ->
                                val nameLabel = node.displayName.ifBlank { node.name }.ifBlank { node.ip }
                                val modeText = when {
                                    !node.online -> stringResource(R.string.tailnet_node_offline)
                                    node.mode.equals("direct", ignoreCase = true) -> {
                                        node.rttMs?.let { stringResource(R.string.tailnet_node_direct_rtt, it.toInt()) }
                                            ?: stringResource(R.string.tailnet_node_direct)
                                    }
                                    node.mode.isNotBlank() -> {
                                        val via = if (node.relay.isNotBlank()) "${node.mode}(${node.relay})" else node.mode
                                        node.rttMs?.let { stringResource(R.string.tailnet_node_via_rtt, it.toInt(), via) } ?: via
                                    }
                                    else -> stringResource(R.string.tailnet_node_online)
                                }
                                val serviceAlertText = if (node.serviceAlert) stringResource(R.string.tailnet_node_service_alert) else null
                                val subLine = buildString {
                                    if (node.ip.isNotBlank()) append(node.ip)
                                    if (node.os.isNotBlank()) {
                                        if (isNotEmpty()) append(" · ")
                                        append(node.os)
                                    }
                                    if (serviceAlertText != null) {
                                        if (isNotEmpty()) append(" · ")
                                        append(serviceAlertText)
                                    }
                                }.ifBlank { null }
                                val rowSource = remember { MutableInteractionSource() }
                                val rowHovered by rowSource.collectIsHoveredAsState()
                                val copiedMsg = stringResource(R.string.tailnet_toast_copied_ip, node.ip)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 38.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(if (rowHovered) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f) else Color.Transparent)
                                        .hoverable(rowSource)
                                        .clickable(interactionSource = rowSource, indication = null) {
                                            val targetUrl = node.sshUrl.takeIf { it.isNotBlank() }?.let { path ->
                                                if (path.startsWith("http")) path else "${snap.dashboardUrl.trimEnd('/')}$path"
                                            } ?: "${snap.dashboardUrl.trimEnd('/')}/tailnet"
                                            openExternalUrl(targetUrl)
                                            host.close()
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SymIcon(
                                        if (node.online) Sym.CHECK_CIRCLE else Sym.CLOUD_OFF,
                                        size = 15.sp,
                                        filled = node.online,
                                        color = if (node.online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = nameLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (!subLine.isNullOrBlank()) {
                                            Text(
                                                text = subLine,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                color = if (node.serviceAlert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = modeText,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                    if (node.ip.isNotBlank()) {
                                        Spacer(Modifier.width(2.dp))
                                        CompactIconButton(
                                            sym = Sym.CONTENT_COPY,
                                            label = stringResource(R.string.tailnet_action_copy_ip),
                                            onClick = {
                                                Env.copy(node.ip)
                                                Toast.makeText(Env.app, copiedMsg, Toast.LENGTH_SHORT).show()
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                right = {
                    BentoGroup(title = stringResource(R.string.tailnet_section_local_agent)) {
                        val agent = snap.vmStatus?.agent
                        if (!snap.vmReachable || agent == null) {
                            MenuNote(stringResource(R.string.tailnet_vm_unreachable))
                            Spacer(Modifier.height(4.dp))
                            FilledTonalButton(
                                onClick = {
                                    AiUsageReader.launchTerminalNow()
                                    host.close()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.tailnet_launch_terminal))
                            }
                        } else {
                            val stateLabel = when {
                                !agent.installed -> stringResource(R.string.tailnet_agent_state_not_installed)
                                agent.active -> if (agent.pid > 0) {
                                    stringResource(R.string.tailnet_agent_state_running_pid, agent.pid)
                                } else {
                                    stringResource(R.string.tailnet_agent_state_running)
                                }
                                else -> stringResource(R.string.tailnet_agent_state_stopped, agent.state)
                            }
                            KeyValueRow(
                                stringResource(R.string.tailnet_row_status),
                                stateLabel,
                                valueColor = if (agent.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            )
                            KeyValueRow(
                                stringResource(R.string.tailnet_row_version_arch),
                                "${agent.version.ifBlank { "--" }} / ${agent.arch.ifBlank { "--" }}",
                            )
                            KeyValueRow(
                                stringResource(R.string.tailnet_row_registration),
                                when {
                                    agent.revoked -> stringResource(R.string.tailnet_reg_revoked)
                                    agent.registered -> stringResource(R.string.tailnet_reg_registered, agent.deviceId.take(8))
                                    else -> stringResource(R.string.tailnet_reg_unregistered)
                                },
                                valueColor = if (agent.registered && !agent.revoked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                            )
                            val (autoUpdateText, autoUpdateWarn) = builtInAutoUpdateSummary(agent)
                            KeyValueRow(
                                stringResource(R.string.tailnet_row_auto_update),
                                autoUpdateText,
                                valueColor = if (autoUpdateWarn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                            MenuNote(agent.autoUpdateNote.takeIf { it.isNotBlank() } ?: stringResource(R.string.tailnet_auto_update_fallback_note))

                            snap.updateReply?.let { up ->
                                val updateLine = when {
                                    up.latestVersion.isNotBlank() && up.hasUpdate ->
                                        stringResource(R.string.tailnet_update_available, up.latestVersion, up.currentVersion)
                                    up.latestVersion.isNotBlank() ->
                                        stringResource(R.string.tailnet_update_latest, up.latestVersion)
                                    else -> up.message
                                }
                                if (updateLine.isNotBlank()) MenuNote(updateLine)
                            }
                            snap.actionMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (snap.actionOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CompactIconActionButton(
                                    sym = if (agent.active) Sym.STOP else Sym.PLAY_ARROW,
                                    label = stringResource(if (agent.active) R.string.tailnet_btn_stop else R.string.tailnet_btn_start),
                                    enabled = !snap.acting && agent.binaryExists,
                                    danger = agent.active,
                                    emphasized = !agent.active,
                                    modifier = Modifier.weight(1f),
                                    onClick = { TailnetController.runAction(if (agent.active) "stop" else "start") },
                                )
                                CompactIconActionButton(
                                    sym = Sym.RESTART_ALT,
                                    label = stringResource(R.string.tailnet_btn_restart),
                                    enabled = !snap.acting && agent.binaryExists,
                                    modifier = Modifier.weight(1f),
                                    onClick = { TailnetController.runAction("restart") },
                                )
                                CompactIconActionButton(
                                    sym = Sym.UPDATE,
                                    label = stringResource(R.string.tailnet_btn_check_update),
                                    enabled = !snap.acting,
                                    modifier = Modifier.weight(1f),
                                    onClick = { TailnetController.runAction("check_update") },
                                )
                                CompactIconActionButton(
                                    sym = Sym.DOWNLOADING,
                                    label = stringResource(R.string.tailnet_btn_upgrade),
                                    enabled = !snap.acting,
                                    emphasized = snap.updateReply?.hasUpdate == true,
                                    modifier = Modifier.weight(1f),
                                    onClick = { TailnetController.runAction("upgrade") },
                                )
                                if (agent.hasBackup) {
                                    CompactIconActionButton(
                                        sym = Sym.HISTORY,
                                        label = stringResource(R.string.tailnet_btn_rollback),
                                        enabled = !snap.acting,
                                        modifier = Modifier.weight(1f),
                                        onClick = { TailnetController.runAction("rollback") },
                                    )
                                }
                            }

                            if (!agent.registered || agent.revoked) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    OutlinedTextField(
                                        value = enrollCode,
                                        onValueChange = { enrollCode = it },
                                        label = { Text(stringResource(R.string.tailnet_enroll_code_label)) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    FilledTonalButton(
                                        onClick = {
                                            val code = enrollCode.trim()
                                            if (code.isNotEmpty()) {
                                                TailnetController.runAction("enroll", code)
                                            }
                                        },
                                        enabled = !snap.acting && enrollCode.trim().isNotEmpty(),
                                    ) {
                                        Text(stringResource(R.string.tailnet_btn_enroll))
                                    }
                                }
                            }

                            if (agent.recentLogs.isNotEmpty()) {
                                TextButton(
                                    onClick = { showLogs = !showLogs },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        if (showLogs) {
                                            stringResource(R.string.tailnet_logs_hide)
                                        } else {
                                            stringResource(R.string.tailnet_logs_show, agent.recentLogs.size)
                                        },
                                    )
                                }
                                if (showLogs) {
                                    ScrollListPane(maxHeight = 140.dp) {
                                        items(agent.recentLogs.takeLast(12)) { line ->
                                            Text(
                                                text = line,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
            )
        }
    }

    private fun openExternalUrl(rawUrl: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        Env.launch(intent)
    }

    internal data class DisplayNode(
        val id: String,
        val name: String,
        val displayName: String,
        val ip: String,
        val os: String,
        val online: Boolean,
        val rttMs: Double?,
        val mode: String,
        val relay: String,
        val serviceAlert: Boolean,
        val sshUrl: String,
    )

    internal fun buildDisplayNodes(
        vps: TailnetSummaryResponse?,
        vm: VmTailnetFallback?,
    ): List<DisplayNode> {
        val list = if (vps != null && vps.nodes.isNotEmpty()) {
            vps.nodes.map {
                DisplayNode(
                    id = it.id,
                    name = it.name,
                    displayName = it.displayName,
                    ip = it.ip,
                    os = it.os,
                    online = it.online,
                    rttMs = it.rttMs,
                    mode = it.mode,
                    relay = it.relay,
                    serviceAlert = it.serviceAlert,
                    sshUrl = it.sshUrl,
                )
            }
        } else if (vm != null && vm.nodes.isNotEmpty()) {
            vm.nodes.map {
                DisplayNode(
                    id = it.id,
                    name = it.name,
                    displayName = it.displayName,
                    ip = it.ip,
                    os = it.os,
                    online = it.online,
                    rttMs = null,
                    mode = it.mode,
                    relay = it.relay,
                    serviceAlert = false,
                    sshUrl = "",
                )
            }
        } else {
            emptyList()
        }
        return list.sortedWith(
            compareByDescending<DisplayNode> { it.online }
                .thenByDescending { it.serviceAlert }
                .thenBy { it.displayName.ifBlank { it.name }.lowercase(Locale.US) }
        )
    }
}
