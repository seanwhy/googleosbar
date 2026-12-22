package com.meridian11.books.bentobar.items

import android.os.Handler
import android.os.Looper
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.BarService
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Section
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.util.Now
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class SmartRouterSnapshot(
    val enabled: Boolean = false,
    val desiredTarget: SmartRouteTarget = SmartRouteTarget.LOCAL,
    val reason: DecisionReason = DecisionReason.DISABLED,
    val detail: String = Env.strOr(R.string.keyboard_smart_detail_disabled, "Smart routing is off"),
    val manualCooldownRemainingMs: Long = 0L,
    val typingHoldActive: Boolean = false,
    val localPointerAgeMs: Long = RemoteActivitySample.NO_ACTIVITY_MS,
    val localLastKind: LocalPointerKind? = null,
    val remoteSamples: Map<String, RemoteActivitySample> = emptyMap(),
    val bridgeUsed: Boolean = false,
    val lastPollError: String? = null,
    val recentSwitches: List<String> = emptyList(),
)

/**
 * Coordinates real-time Smart Attention + Multi-Machine Cursor/Trackpad Keyboard Auto-Routing.
 */
object SmartKeyboardRouter {
    const val OPT_ENABLED = "smartAutoEnabled"
    const val OPT_USE_CAMERA = "smartUseCamera"
    const val OPT_AUTO_ATTENTION = "smartAutoAttention"
    const val OPT_SWITCH_TOAST = "smartSwitchToast"
    const val OPT_NESTED_TRACKPAD_ONLY = "smartNestedTrackpadOnly"
    const val OPT_TOPOLOGY = "smartTopology"

    private const val POLL_INTERVAL_MS = 180L
    private const val PREWARM_INTERVAL_MS = 30_000L

    private val arbiter = SmartKeyboardArbiter()
    private val hoverTracker = LocalHoverBurstTracker()
    private val routerLock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "BentoBar-smart-router").apply { isDaemon = true }
    }
    private val directPollWorkers = Executors.newCachedThreadPool { r ->
        Thread(r, "BentoBar-smart-poll").apply { isDaemon = true }
    }
    private val pollingInFlight = AtomicBoolean(false)

    private val _snapshot = MutableStateFlow(SmartRouterSnapshot())
    val snapshotState: StateFlow<SmartRouterSnapshot> = _snapshot.asStateFlow()

    private val remoteSamples = ConcurrentHashMap<String, RemoteActivitySample>()

    @Volatile private var barLive = false
    @Volatile private var enabled = false
    @Volatile private var bridgeUsed = false
    @Volatile private var lastPollError: String? = null
    @Volatile private var lastPrewarmAtMs = 0L
    @Volatile private var startedAttentionByRouter = false

    @Volatile private var lastPointerMs = 0L
    @Volatile private var lastStrongPointerMs = 0L
    @Volatile private var lastClickOrScrollMs = 0L
    @Volatile private var lastConfirmedHoverMs = 0L
    @Volatile private var lastPointerKind: LocalPointerKind? = null
    @Volatile private var lastKeystrokeMs = 0L
    @Volatile private var lastLocalKeystrokeMs = 0L

    private val switchHistory = ArrayDeque<String>()
    private val historyLock = Any()

    private var pollFuture: ScheduledFuture<*>? = null

    val isEnabled: Boolean
        get() = enabled

    val wantsLocalOutsideWatch: Boolean
        get() = barLive && enabled

    fun isEnabledOf(item: ItemConfig?): Boolean =
        item?.optBool(OPT_ENABLED, false) ?: false

    fun useCameraOf(item: ItemConfig?): Boolean =
        item?.optBool(OPT_USE_CAMERA, true) ?: true

    fun autoAttentionOf(item: ItemConfig?): Boolean =
        item?.optBool(OPT_AUTO_ATTENTION, true) ?: true

    fun switchToastOf(item: ItemConfig?): Boolean =
        item?.optBool(OPT_SWITCH_TOAST, false) ?: false

    fun nestedReturnOnTrackpadOnlyOf(item: ItemConfig?): Boolean =
        item?.optBool(OPT_NESTED_TRACKPAD_ONLY, true) ?: true

    fun topologyOf(item: ItemConfig?, devices: List<RemoteDeviceSummary> = emptyList()): List<SmartDeviceTopology> {
        val raw = item?.opt(OPT_TOPOLOGY, "")
        val decoded = SmartTopologyCodec.decode(raw)
        return if (devices.isEmpty()) decoded else SmartTopologyCodec.mergeWithDevices(decoded, devices)
    }

    fun withUpdatedDeviceTopology(
        item: ItemConfig,
        devices: List<RemoteDeviceSummary>,
        updated: SmartDeviceTopology,
    ): ItemConfig {
        val list = topologyOf(item, devices).toMutableList()
        val idx = list.indexOfFirst { it.deviceId == updated.deviceId }
        if (idx >= 0) {
            list[idx] = updated
        } else {
            list.add(updated)
        }
        val encoded = SmartTopologyCodec.encode(list)
        return item.with(OPT_TOPOLOGY, encoded.takeIf { it.isNotEmpty() })
    }

    fun onBarLive() {
        barLive = true
        reconcileLifecycle()
    }

    fun onBarIdle() {
        barLive = false
        reconcileLifecycle()
    }

    fun onConfigChanged() {
        reconcileLifecycle()
    }

    fun setEnabled(item: ItemConfig, nextEnabled: Boolean) {
        Store.updateItem(item.id) {
            it.with(OPT_ENABLED, if (nextEnabled) "true" else null)
        }
        reconcileLifecycle()
    }

    fun setUseCamera(item: ItemConfig, nextUseCamera: Boolean) {
        Store.updateItem(item.id) {
            it.with(OPT_USE_CAMERA, if (nextUseCamera) null else "false")
        }
        reconcileLifecycle()
    }

    fun onLocalPointerEvent(kind: LocalPointerKind) {
        if (!enabled) return
        val now = Now.elapsed()
        lastPointerMs = now
        lastPointerKind = kind
        when (kind) {
            LocalPointerKind.CLICK, LocalPointerKind.SCROLL -> {
                lastStrongPointerMs = now
                lastClickOrScrollMs = now
                synchronized(routerLock) {
                    hoverTracker.reset()
                }
                evaluateNow()
            }
            LocalPointerKind.HOVER -> {
                lastStrongPointerMs = now
                val confirmed = synchronized(routerLock) { hoverTracker.onHover(now) }
                if (confirmed) {
                    lastConfirmedHoverMs = now
                }
                if (confirmed || currentSessionTarget() == SmartRouteTarget.LOCAL) {
                    evaluateNow()
                }
            }
            LocalPointerKind.FOCUS -> Unit
        }
    }

    fun onKeystroke(isMappedRemote: Boolean) {
        val now = Now.elapsed()
        lastKeystrokeMs = now
        if (isMappedRemote) {
            synchronized(routerLock) {
                hoverTracker.reset()
            }
        } else {
            lastLocalKeystrokeMs = now
        }
    }

    fun onManualOverride(target: SmartRouteTarget) {
        val now = Now.elapsed()
        synchronized(routerLock) {
            arbiter.recordManualOverride(target, now)
        }
        if (enabled) {
            evaluateNow()
        }
    }

    fun clearManualOverride() {
        synchronized(routerLock) {
            arbiter.clearManualOverride()
        }
        evaluateNow()
    }

    private fun hasAttentionItemInLayout(): Boolean {
        val cfg = runCatching { Store.config.value }.getOrNull() ?: return false
        return cfg.items.any { it.type == AttentionItem.type && it.section != Section.OFF }
    }

    private fun reconcileLifecycle() {
        val cfg = RemoteKeyboardItem.activeConfig()
        val nextEnabled = barLive && cfg != null && isEnabledOf(cfg)
        val wasEnabled = enabled
        enabled = nextEnabled

        BarService.refreshSmartOutsideWatch()

        if (nextEnabled) {
            val useCamera = useCameraOf(cfg)
            if (useCamera) {
                val autoAtt = autoAttentionOf(cfg)
                AttentionController.setExternalDemand(autoAtt)
                if (autoAtt && !AttentionController.state.value.userEnabled) {
                    startedAttentionByRouter = true
                    AttentionController.setUserEnabled(true)
                }
                AttentionController.onSnapshotUpdated = {
                    if (enabled) evaluateNow()
                }
            } else {
                AttentionController.onSnapshotUpdated = null
                AttentionController.setExternalDemand(false)
                if (startedAttentionByRouter) {
                    startedAttentionByRouter = false
                    AttentionController.setUserEnabled(false)
                }
            }
            ensurePollingStarted()
            if (!wasEnabled) {
                lastPrewarmAtMs = 0L
                RemoteKeyboardItem.refreshDevices(quiet = true)
            }
            maybePrewarm(Now.elapsed(), cfg)
            evaluateNow()
            if (!wasEnabled) {
                Ticker.refresh(RemoteKeyboardItem.type)
            }
        } else {
            stopPolling()
            AttentionController.onSnapshotUpdated = null
            AttentionController.setExternalDemand(false)
            if (startedAttentionByRouter && !hasAttentionItemInLayout()) {
                startedAttentionByRouter = false
                AttentionController.setUserEnabled(false)
            }
            synchronized(routerLock) {
                arbiter.reset()
                hoverTracker.reset()
            }
            lastConfirmedHoverMs = 0L
            synchronized(historyLock) {
                switchHistory.clear()
            }
            _snapshot.value = SmartRouterSnapshot(
                enabled = false,
                desiredTarget = currentSessionTarget(),
                reason = DecisionReason.DISABLED,
                detail = Env.strOr(R.string.keyboard_smart_detail_disabled, "Smart routing is off"),
            )
            if (wasEnabled) {
                Ticker.refresh(RemoteKeyboardItem.type)
            }
        }
    }

    private fun ensurePollingStarted() {
        synchronized(this) {
            if (pollFuture != null && !pollFuture!!.isCancelled) return
            pollFuture = scheduler.scheduleAtFixedRate(
                { runCatching { pollOnce() } },
                0L,
                POLL_INTERVAL_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    private fun stopPolling() {
        synchronized(this) {
            pollFuture?.cancel(false)
            pollFuture = null
        }
    }

    private fun currentSessionTarget(): SmartRouteTarget {
        val activeId = RemoteKeyboardItem.activeSessionState.value?.target?.id
        return if (!activeId.isNullOrBlank()) SmartRouteTarget.remote(activeId) else SmartRouteTarget.LOCAL
    }

    private fun maybePrewarm(now: Long, cfg: ItemConfig?) {
        if (now - lastPrewarmAtMs < PREWARM_INTERVAL_MS) return
        val devices = RemoteKeyboardItem.devicesState.value.filter { it.isKeyboardMenuVisible }
        if (devices.isEmpty()) return
        lastPrewarmAtMs = now
        val topoById = topologyOf(cfg, devices).associateBy { it.deviceId }
        val enabledDevices = devices.filter { topoById[it.id]?.enabled != false }
        if (enabledDevices.isNotEmpty()) {
            RemoteKeyboardItem.prewarmTargets(enabledDevices, cfg)
        }
    }

    private fun pickPollHost(dev: RemoteDeviceSummary): String? {
        val tsIp = dev.tailscaleIpCandidates().firstOrNull()
        if (!tsIp.isNullOrBlank()) return tsIp
        val lanIp = dev.rankedLanIpv4Addresses(RemoteKeyboardProtocol.currentLocalLanSubnets()).firstOrNull()
        if (!lanIp.isNullOrBlank()) return lanIp
        return dev.sourceIp.trim().takeIf { it.isNotEmpty() && !it.startsWith("127.") }
    }

    private fun pollOnce() {
        if (!enabled) return
        if (!pollingInFlight.compareAndSet(false, true)) return
        try {
            val now = Now.elapsed()
            val cfg = RemoteKeyboardItem.activeConfig()
            val devices = RemoteKeyboardItem.devicesState.value.filter { it.isKeyboardMenuVisible }
            maybePrewarm(now, cfg)

            val topoList = topologyOf(cfg, devices)
            val topoById = topoList.associateBy { it.deviceId }
            val targets = ArrayList<VmBridgeActivityTarget>()
            val directPairs = ArrayList<Pair<RemoteDeviceSummary, Int>>()

            for (dev in devices) {
                val topo = topoById[dev.id] ?: SmartDeviceTopology(dev.id)
                if (!topo.enabled) continue
                val host = pickPollHost(dev) ?: continue
                val primaryPort = topo.sanitizedPort
                val fallbackPort = if (primaryPort == RemoteKeyboardProtocol.DEFAULT_ACTIVITY_PORT) {
                    RemoteKeyboardProtocol.COMPANION_ACTIVITY_PORT
                } else {
                    RemoteKeyboardProtocol.DEFAULT_ACTIVITY_PORT
                }
                targets.add(
                    VmBridgeActivityTarget(
                        deviceId = dev.id,
                        host = host,
                        port = primaryPort,
                        fallbackPort = fallbackPort,
                    ),
                )
                directPairs.add(dev to primaryPort)
            }

            if (targets.isNotEmpty()) {
                val bridgeRes = VmKeyboardBridgeClient.fetchActivityBatchViaBridge(
                    targets = targets,
                    timeoutMs = 350,
                    executor = directPollWorkers,
                )
                val sampledAt = Now.elapsed()
                if (bridgeRes != null && bridgeRes.ok) {
                    bridgeUsed = true
                    lastPollError = null
                    for (item in bridgeRes.results) {
                        if (item.deviceId.isBlank()) continue
                        remoteSamples[item.deviceId] = RemoteActivitySample(
                            deviceId = item.deviceId,
                            reachable = item.ok,
                            sampledAtMs = sampledAt,
                            cursorMoveAgeMs = item.cursorMoveAgeMs,
                            trackpadAgeMs = item.trackpadAgeMs,
                            clickAgeMs = item.clickAgeMs,
                            scrollAgeMs = item.scrollAgeMs,
                            cursorDeltaPx = item.cursorDeltaPx,
                            trackpadGesture = item.trackpadGesture,
                            rttMs = item.rttMs,
                            permissionMode = item.permissionMode,
                            error = if (item.ok) "" else item.error.trim(),
                        )
                    }
                } else {
                    bridgeUsed = false
                    pollDirectFallback(directPairs, sampledAt)
                }
            }
            evaluateNow()
        } catch (t: Throwable) {
            lastPollError = t.message ?: t.javaClass.simpleName
        } finally {
            pollingInFlight.set(false)
        }
    }

    private fun pollDirectFallback(pairs: List<Pair<RemoteDeviceSummary, Int>>, sampledAt: Long) {
        val subnets = RemoteKeyboardProtocol.currentLocalLanSubnets()
        val futures = pairs.map { (dev, primaryPort) ->
            directPollWorkers.submit(
                Callable {
                    val ips = (dev.rankedLanIpv4Addresses(subnets) + dev.tailscaleIpCandidates()).distinct().take(3)
                    val fbPort = if (primaryPort == RemoteKeyboardProtocol.DEFAULT_ACTIVITY_PORT) {
                        RemoteKeyboardProtocol.COMPANION_ACTIVITY_PORT
                    } else {
                        RemoteKeyboardProtocol.DEFAULT_ACTIVITY_PORT
                    }
                    for (ip in ips) {
                        val t0 = System.nanoTime()
                        val reply = RemoteKeyboardClient.fetchDirectActivity(ip, primaryPort, timeoutMs = 240)
                            ?: if (fbPort != primaryPort) {
                                RemoteKeyboardClient.fetchDirectActivity(ip, fbPort, timeoutMs = 240)
                            } else null
                        if (reply != null) {
                            val rtt = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
                            return@Callable RemoteActivitySample(
                                deviceId = dev.id,
                                reachable = true,
                                sampledAtMs = Now.elapsed(),
                                cursorMoveAgeMs = reply.cursorMoveAgeMs,
                                trackpadAgeMs = reply.trackpadAgeMs,
                                clickAgeMs = reply.clickAgeMs,
                                scrollAgeMs = reply.scrollAgeMs,
                                cursorDeltaPx = reply.cursorDeltaPx,
                                trackpadGesture = reply.trackpadGesture,
                                rttMs = rtt,
                                permissionMode = reply.permissionMode,
                            )
                        }
                    }
                    RemoteActivitySample(
                        deviceId = dev.id,
                        reachable = false,
                        sampledAtMs = sampledAt,
                        error = if (ips.isEmpty()) "unreachable" else "direct_no_response",
                    )
                },
            )
        }
        var anyOk = false
        for (fut in futures) {
            val sample = runCatching { fut.get(450L, TimeUnit.MILLISECONDS) }.getOrNull() ?: continue
            remoteSamples[sample.deviceId] = sample
            if (sample.reachable) anyOk = true
        }
        lastPollError = if (anyOk || pairs.isEmpty()) null else Env.strOr(
            R.string.keyboard_smart_poll_all_failed,
            "No response from VM bridge or direct telemetry",
        )
    }

    fun evaluateNow() {
        val cfg = RemoteKeyboardItem.activeConfig()
        if (!enabled || cfg == null) return

        val now = Now.elapsed()
        val devices = RemoteKeyboardItem.devicesState.value.filter { it.isKeyboardMenuVisible }
        val topoById = topologyOf(cfg, devices).associateBy { it.deviceId }
        val att = AttentionController.state.value
        val curTarget = currentSessionTarget()

        val candidates = devices.map { dev ->
            val topo = topoById[dev.id] ?: SmartDeviceTopology(dev.id)
            val sample = remoteSamples[dev.id] ?: RemoteActivitySample(deviceId = dev.id, reachable = false)
            SmartCandidateDevice(
                deviceId = dev.id,
                displayTitle = dev.displayTitle,
                online = dev.online,
                topology = topo,
                activity = sample,
            )
        }

        val localSnap = LocalActivitySnapshot(
            lastPointerMs = lastPointerMs,
            lastStrongPointerMs = lastStrongPointerMs,
            lastClickOrScrollMs = lastClickOrScrollMs,
            lastConfirmedHoverMs = lastConfirmedHoverMs,
            lastKind = lastPointerKind,
            lastKeystrokeMs = lastKeystrokeMs,
            lastLocalKeystrokeMs = lastLocalKeystrokeMs,
        )

        val useCamera = useCameraOf(cfg)
        val decision = synchronized(routerLock) {
            arbiter.evaluate(
                SmartRoutingInput(
                    nowMs = now,
                    enabled = true,
                    currentTarget = curTarget,
                    attentionRunState = if (useCamera) att.runState else AttentionRunState.OFF,
                    attentionDirection = att.direction,
                    local = localSnap,
                    devices = candidates,
                    nestedReturnOnTrackpadOnly = nestedReturnOnTrackpadOnlyOf(cfg),
                    useCamera = useCamera,
                ),
            )
        }

        val localAge = if (lastStrongPointerMs > 0L) {
            (now - lastStrongPointerMs).coerceAtLeast(0L)
        } else {
            RemoteActivitySample.NO_ACTIVITY_MS
        }
        val typingActive = lastKeystrokeMs > 0L && (now - lastKeystrokeMs) < SmartKeyboardArbiter.TYPING_HOLD_MS

        if (decision.shouldSwitch && decision.target != curTarget) {
            fun labelFor(t: SmartRouteTarget): String = if (t.kind == SmartTargetKind.LOCAL) {
                Env.strOr(R.string.keyboard_local_device, "Local")
            } else {
                devices.firstOrNull { it.id == t.deviceId }?.displayTitle ?: t.deviceId
            }
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            val entry = "$stamp ${labelFor(curTarget)}→${labelFor(decision.target)} (${decision.reason.label})"
            synchronized(historyLock) {
                switchHistory.addFirst(entry)
                while (switchHistory.size > 4) {
                    switchHistory.removeLast()
                }
            }
        }

        val recent = synchronized(historyLock) { switchHistory.toList() }

        _snapshot.value = SmartRouterSnapshot(
            enabled = true,
            desiredTarget = decision.target,
            reason = decision.reason,
            detail = decision.detail,
            manualCooldownRemainingMs = decision.manualCooldownRemainingMs,
            typingHoldActive = typingActive,
            localPointerAgeMs = localAge,
            localLastKind = lastPointerKind,
            remoteSamples = remoteSamples.toMap(),
            bridgeUsed = bridgeUsed,
            lastPollError = lastPollError,
            recentSwitches = recent,
        )

        if (decision.shouldSwitch && decision.target != curTarget) {
            mainHandler.post {
                RemoteKeyboardItem.applySmartRoute(
                    target = decision.target,
                    decision = decision,
                    showToast = switchToastOf(cfg),
                )
            }
        }
    }
}
