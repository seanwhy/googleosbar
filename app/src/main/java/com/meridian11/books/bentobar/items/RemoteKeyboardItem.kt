package com.meridian11.books.bentobar.items

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.itemsIndexed
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.ui.PopupSpec
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Section
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.hardware.ActivityPokeThrottle
import com.meridian11.books.bentobar.hardware.HardwareController
import com.meridian11.books.bentobar.hardware.HardwareKbdGrab
import com.meridian11.books.bentobar.ui.BentoGroup
import com.meridian11.books.bentobar.ui.BentoSplitPane
import com.meridian11.books.bentobar.ui.ChipRow
import com.meridian11.books.bentobar.ui.CompactFooterBar
import com.meridian11.books.bentobar.ui.FooterAction
import com.meridian11.books.bentobar.ui.InfoRow
import com.meridian11.books.bentobar.ui.InlineBanner
import com.meridian11.books.bentobar.ui.MenuDivider
import com.meridian11.books.bentobar.ui.MenuEntry
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuScaffold
import com.meridian11.books.bentobar.ui.ModePillRow
import com.meridian11.books.bentobar.ui.PopupTone
import com.meridian11.books.bentobar.ui.ScrollListPane
import com.meridian11.books.bentobar.ui.SectionLabel
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.ui.SwitchRow
import com.meridian11.books.bentobar.ui.TextRow
import com.meridian11.books.bentobar.util.Sym
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object RemoteKeyboardItem : ItemType(
    "remote_keyboard",
    R.string.item_remote_keyboard_title,
    "brand:remote_keyboard",
    R.string.item_remote_keyboard_desc,
) {
    override val group = ItemGroup.TOOLS
    override val menuWidthDp = 680
    override val popupSpec = PopupSpec.workspace(680)
    override val canBeActive = true
    override val discreet = true
    override val trigger = Trigger(R.string.trigger_remote_keyboard, R.string.trigger_remote_keyboard_short)

    enum class ChannelKind { PROBING, TAILSCALE, DIRECT, RELAY }

    data class ActiveSession(
        val target: RemoteDeviceSummary,
        val transportMode: String, // "auto" | "tailscale" | "direct" | "relay"
        val customDirectAddress: String = "",
        val startedAtMs: Long = System.currentTimeMillis(),
        val activeChannelLabel: String = Env.strOr(R.string.keyboard_channel_connecting, "Connecting…"),
        val channelKind: ChannelKind = ChannelKind.PROBING,
        val verifiedTailscaleBridge: VerifiedTailscaleBridge? = null,
        val consecutiveTailscaleFailures: Int = 0,
        val lastTailscaleProbeMs: Long = 0L,
        val verifiedDirectEndpoint: DirectTargetEndpoint? = null,
        val consecutiveDirectFailures: Int = 0,
        val lastDirectProbeMs: Long = 0L,
        val lastRttMs: Int = 0,
        val sentKeyCount: Long = 0L,
        val ackedKeyCount: Long = 0L,
        val lastKeyLabel: String = "",
        val targetReceiverReady: Boolean = true,
    )

    internal const val REPROBE_INTERVAL_MS = 6_000L
    internal const val MAX_DIRECT_CANDIDATES = 8
    private const val CHANNEL_CACHE_TTL_MS = 60_000L
    private const val CHANNEL_PREWARM_FRESH_MS = 20_000L

    private data class CachedChannel(
        val tailscaleBridge: VerifiedTailscaleBridge? = null,
        val directEndpoint: DirectTargetEndpoint? = null,
        val rttMs: Int = 0,
        val verifiedAtMs: Long = 0L,
    )

    private val channelCache = ConcurrentHashMap<String, CachedChannel>()

    private val deviceExecutor = Executors.newSingleThreadExecutor()
    private val sendExecutor = Executors.newSingleThreadExecutor()
    private val probeExecutor = Executors.newSingleThreadExecutor()
    private val probeWorkers = Executors.newCachedThreadPool()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    internal val identityState = MutableStateFlow(NetTransferIdentity())
    internal val bridgeIdentityState = MutableStateFlow<VmKeyboardBridgeHealthResponse?>(null)
    internal val devicesState = MutableStateFlow<List<RemoteDeviceSummary>>(emptyList())
    internal val activeSessionState = MutableStateFlow<ActiveSession?>(null)
    internal val loadingDevicesState = MutableStateFlow(false)
    internal val statusMessageState = MutableStateFlow<String?>(null)
    internal val errorMessageState = MutableStateFlow<String?>(null)

    private val eventSeq = AtomicLong(1L)
    private val pendingEvents = ConcurrentLinkedQueue<RemoteKeyboardEvent>()
    private val senderScheduled = AtomicBoolean(false)
    private val pressedAndroidKeys = ConcurrentHashMap.newKeySet<Int>()
    private val kbdActivityThrottle = ActivityPokeThrottle(minIntervalMs = 5_000L)
    @Volatile private var kbdActivityLock: PowerManager.WakeLock? = null
    private val releaseKbdActivityLock = Runnable {
        runCatching {
            kbdActivityLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        }
    }

    @Volatile private var initialized = false
    @Volatile private var lastDeviceSyncMs = 0L
    @Volatile private var lastEscDownMs = 0L
    @Volatile private var consecutiveEscCount = 0
    @Volatile private var lastHandledEventKey = ""

    private fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            runCatching {
                identityState.value = CloudClipboardStore.loadIdentity()
            }
        }
    }

    override fun onLive() {
        ensureInitialized()
        refreshIdentityFromStore()
        refreshDevices(quiet = true)
        HardwareController.refreshIfStale()
        SmartKeyboardRouter.onBarLive()
    }

    override fun menuOpening(item: ItemConfig) {
        HardwareController.refreshIfStale()
    }

    override fun onIdle() {
        SmartKeyboardRouter.onBarIdle()
        if (activeSessionState.value != null) {
            stopMapping(
                reason = Env.strOr(R.string.keyboard_stop_bar_hidden, "Status bar hidden; remote keyboard mapping ended"),
                keepConnections = false,
                fromSmartRouter = true,
            )
        }
    }

    override fun settle(why: Settle) {
        if (why == Settle.LEFT_LAYOUT || why == Settle.SERVICE_ENDING) {
            SmartKeyboardRouter.onBarIdle()
            if (activeSessionState.value != null) {
                stopMapping(reason = null, silent = true, fromSmartRouter = true, keepConnections = false)
            }
        }
    }

    override fun sample(now: Long) {
        ensureInitialized()
        refreshIdentityFromStore()
        SmartKeyboardRouter.onConfigChanged()
        val interval = if (activeSessionState.value != null) 15_000L else 45_000L
        if (now - lastDeviceSyncMs >= interval) {
            lastDeviceSyncMs = now
            refreshDevices(quiet = true)
        }
    }

    @Suppress("DEPRECATION")
    private fun ensureKbdActivityLock(pm: PowerManager): PowerManager.WakeLock {
        kbdActivityLock?.let { return it }
        return synchronized(this) {
            kbdActivityLock ?: pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE,
                "BentoBar:kbdActivity",
            ).apply {
                setReferenceCounted(false)
                kbdActivityLock = this
            }
        }
    }

    private fun pokeScreenUserActivity() {
        val now = SystemClock.elapsedRealtime()
        if (!kbdActivityThrottle.shouldPoke(now)) return
        runCatching {
            val pm = Env.app.getSystemService(PowerManager::class.java) ?: return
            if (!pm.isInteractive) return
            val lock = ensureKbdActivityLock(pm)
            // Finite 500 ms safety timeout satisfies Lint; explicit release at 150 ms
            // triggers ON_AFTER_RELEASE to reset PowerManagerService's idle clock
            // and un-dim the display if dimming had just begun.
            lock.acquire(500L)
            mainHandler.removeCallbacks(releaseKbdActivityLock)
            mainHandler.postDelayed(releaseKbdActivityLock, 150L)
        }
    }

    private fun releaseKbdActivityNow() {
        kbdActivityThrottle.reset()
        runCatching { mainHandler.removeCallbacks(releaseKbdActivityLock) }
        runCatching {
            kbdActivityLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        }
    }

    fun refreshIdentityFromStore() {
        runCatching {
            val loaded = CloudClipboardStore.loadIdentity()
            if (loaded != identityState.value) {
                identityState.value = loaded
            }
        }
    }

    internal fun activeConfig(): ItemConfig? {
        val cfg = runCatching { Store.config.value }.getOrNull() ?: return null
        return cfg.items.firstOrNull { it.type == type && it.section != Section.OFF }
    }

    internal fun exitShortcutOf(item: ItemConfig?): CloudClipboardShortcut {
        val raw = item?.options?.get("exitShortcut")
        return if (raw.isNullOrBlank()) RemoteKeyboardProtocol.DEFAULT_EXIT_SHORTCUT else CloudClipboardShortcut.parse(raw)
    }

    fun deviceShortcutOptionKey(deviceId: String): String = "shortcut_$deviceId"

    fun deviceShortcutOf(item: ItemConfig?, deviceId: String): CloudClipboardShortcut? {
        if (item == null || deviceId.isBlank()) return null
        val raw = item.options[deviceShortcutOptionKey(deviceId)]
        return CloudClipboardShortcut.parseOrNull(raw)
    }

    internal fun isTripleEscEnabled(item: ItemConfig?): Boolean =
        item?.optBool("tripleEscExit", true) ?: true

    internal fun isRootGrabEnabled(item: ItemConfig?): Boolean =
        item?.optBool("rootGrab", true) ?: true

    internal fun isTopRowAsFnEnabled(item: ItemConfig?): Boolean =
        item?.optBool("topRowAsFn", true) ?: true

    internal fun transportModeOf(item: ItemConfig?): String {
        val raw = item?.opt("transportMode", RemoteKeyboardProtocol.MODE_AUTO)?.lowercase() ?: RemoteKeyboardProtocol.MODE_AUTO
        return when (raw) {
            RemoteKeyboardProtocol.MODE_TAILSCALE,
            RemoteKeyboardProtocol.MODE_RELAY,
            RemoteKeyboardProtocol.MODE_DIRECT,
            -> raw
            else -> RemoteKeyboardProtocol.MODE_AUTO
        }
    }

    internal fun customDirectAddressOf(item: ItemConfig?): String =
        item?.opt("directAddress", "")?.trim().orEmpty()

    internal fun selectedTargetIdOf(item: ItemConfig?): String =
        item?.opt("targetDeviceId", "")?.trim().orEmpty()

    internal fun menuTargetsFor(
        devices: List<RemoteDeviceSummary>,
        activeTargetId: String? = null,
    ): List<RemoteDeviceSummary> =
        devices.filter { it.isKeyboardMenuVisible || (activeTargetId != null && it.id == activeTargetId) }

    internal fun shortcutEligibleTargetsFor(
        item: ItemConfig?,
        devices: List<RemoteDeviceSummary>,
    ): List<RemoteDeviceSummary> =
        devices.filter { it.isKeyboardCapable || deviceShortcutOf(item, it.id) != null }

    internal fun selectedTargetFor(item: ItemConfig?, devices: List<RemoteDeviceSummary>): RemoteDeviceSummary? {
        val eligible = menuTargetsFor(devices)
        val wantedId = selectedTargetIdOf(item)
        if (wantedId.isNotEmpty()) {
            eligible.firstOrNull { it.id == wantedId }?.let { return it }
        }
        return eligible.firstOrNull { it.keyboardActive } ?: eligible.firstOrNull()
    }

    val isMappingActive: Boolean
        get() = activeSessionState.value != null

    /**
     * Left-clicking the status bar item:
     * - When mapping is active and `clickToStop` is enabled (default true): immediately stops mapping
     *   and restores local keyboard input with a single mouse click.
     * - When mapping is inactive and `clickToStart` is enabled: immediately starts mapping to the
     *   selected target computer.
     */
    override fun onClick(item: ItemConfig): Boolean {
        ensureInitialized()
        if (activeSessionState.value != null && item.optBool("clickToStop", true)) {
            stopMapping(reason = Env.strOr(R.string.keyboard_stop_bar_click, "Remote keyboard mapping stopped via status bar click"))
            return true
        }
        if (activeSessionState.value == null && item.optBool("clickToStart", false)) {
            val target = selectedTargetFor(item, devicesState.value)
            if (target != null) {
                startMapping(target, item)
                return true
            }
        }
        return false
    }

    /**
     * Intercepts physical keystrokes from `BarService.onKeyEvent(event)`:
     * - When mapping is inactive: checks if the pressed shortcut matches any target device's
     *   configured activation shortcut (e.g. `Alt + 1`, `Ctrl + Alt + 1`), instantly activating
     *   remote mapping to that device.
     * - When mapping is active: returns `true` for all keystrokes to prevent local input and
     *   forward them to the remote computer.
     * - Checks for the exit shortcut (default `Ctrl + Alt + Q`) or rapid `Esc x 3` to exit mapping
     *   and release any held keys on the remote computer.
     */
    fun onKeyEvent(event: KeyEvent): Boolean {
        val session = activeSessionState.value
        val cfg = activeConfig()

        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val devices = devicesState.value
            for (dev in devices) {
                if (!dev.isKeyboardCapable) continue
                val sc = deviceShortcutOf(cfg, dev.id) ?: continue
                if (sc.matches(event)) {
                    if (!dev.online) {
                        toastOnMain(
                            Env.strOr(
                                R.string.keyboard_toast_device_offline,
                                "${dev.displayTitle} is offline; cannot start keyboard mapping",
                                dev.displayTitle,
                            ),
                        )
                        return true
                    }
                    if (session?.target?.id == dev.id) {
                        SmartKeyboardRouter.onManualOverride(SmartRouteTarget.remote(dev.id))
                        return true
                    }
                    startMapping(dev, cfg?.with("targetDeviceId", dev.id))
                    return true
                }
            }
        }

        if (session == null) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                SmartKeyboardRouter.onKeystroke(isMappedRemote = false)
            }
            return false
        }

        if (event.eventTime > 0L) {
            val dedupKey = "${event.action}:${event.keyCode}:${event.eventTime}:${event.repeatCount}"
            if (dedupKey == lastHandledEventKey) return true
            lastHandledEventKey = dedupKey
        }
        val exitShortcut = exitShortcutOf(cfg)

        if (event.action == KeyEvent.ACTION_DOWN) {
            SmartKeyboardRouter.onKeystroke(isMappedRemote = true)
            // 1. Check primary exit shortcut (e.g. Ctrl + Alt + Q)
            if (exitShortcut.matches(event)) {
                val label = exitShortcut.format()
                stopMapping(
                    reason = Env.strOr(
                        R.string.keyboard_stop_exit_shortcut,
                        "Pressed exit shortcut ($label); restored local keyboard input",
                        label,
                    ),
                )
                return true
            }

            // 2. Check emergency triple-Esc exit (3x Esc within 900 ms)
            if (isTripleEscEnabled(cfg) &&
                event.keyCode == KeyEvent.KEYCODE_ESCAPE &&
                event.repeatCount == 0 &&
                !event.isCtrlPressed &&
                !event.isAltPressed &&
                !event.isShiftPressed &&
                !event.isMetaPressed
            ) {
                val now = System.currentTimeMillis()
                if (now - lastEscDownMs <= 650L) {
                    consecutiveEscCount += 1
                } else {
                    consecutiveEscCount = 1
                }
                lastEscDownMs = now
                if (consecutiveEscCount >= 3) {
                    consecutiveEscCount = 0
                    stopMapping(
                        reason = Env.strOr(
                            R.string.keyboard_stop_triple_esc,
                            "Pressed Esc 3 times; restored local keyboard input",
                        ),
                    )
                    return true
                }
            } else if (event.keyCode != KeyEvent.KEYCODE_ESCAPE) {
                consecutiveEscCount = 0
            }

            pressedAndroidKeys.add(event.keyCode)
        } else if (event.action == KeyEvent.ACTION_UP) {
            pressedAndroidKeys.remove(event.keyCode)
        } else if (event.action == KeyEvent.ACTION_MULTIPLE) {
            val chars = event.characters
            if (!chars.isNullOrEmpty()) {
                enqueueEvent(
                    RemoteKeyboardEvent(
                        seq = eventSeq.getAndIncrement(),
                        action = "text",
                        text = chars,
                        keyName = "Text(${chars.length})",
                        sentAtMs = System.currentTimeMillis(),
                    ),
                    session,
                )
            }
            return true
        } else {
            return true
        }

        // Intercept Ctrl+V before forwarding when a pending file needs on-demand materialize on the target PC/Mac
        if (LiveClipboardSync.interceptRemoteCtrlV(session, event)) {
            return true
        }

        // Convert and queue for remote transmission
        val seq = eventSeq.getAndIncrement()
        val protoEvent = RemoteKeyboardKeyMapper.toProtocolEvent(
            event,
            seq,
            topRowAsFn = isTopRowAsFnEnabled(cfg),
        )
        if (protoEvent != null) {
            enqueueEvent(protoEvent, session)
        }

        // Always consume the key event while mapping is active so local apps receive nothing
        return true
    }

    fun startMapping(
        target: RemoteDeviceSummary,
        item: ItemConfig? = activeConfig(),
        fromSmartRouter: Boolean = false,
        showToast: Boolean = true,
    ) {
        ensureInitialized()
        refreshIdentityFromStore()
        val id = identityState.value
        val mode = transportModeOf(item)
        val customAddr = customDirectAddressOf(item)
        RemoteKeyboardProtocol.invalidateLocalSubnetCache()
        val bridgeReady = bridgeIdentityState.value?.identityReady == true || devicesState.value.isNotEmpty()
        if (mode != RemoteKeyboardProtocol.MODE_DIRECT &&
            mode != RemoteKeyboardProtocol.MODE_TAILSCALE &&
            !id.isRegistered &&
            id.sessionCookie.isBlank() &&
            !bridgeReady
        ) {
            errorMessageState.value = Env.strOr(
                R.string.keyboard_err_register_vps_first,
                "Register this device in Settings or Cloud clipboard first, or ensure the Debian VM bridge is online.",
            )
            if (!fromSmartRouter) {
                toastOnMain(Env.strOr(R.string.keyboard_toast_register_vps_first, "Register VPS device credentials first"))
            }
            return
        }

        // If switching targets while active, release keys on the previous target first (keep connections warm)
        if (activeSessionState.value != null) {
            stopMapping(reason = null, silent = true, fromSmartRouter = fromSmartRouter, keepConnections = true)
        }

        pressedAndroidKeys.clear()
        pendingEvents.clear()
        consecutiveEscCount = 0

        val nowMs = System.currentTimeMillis()
        val cached = channelCache[target.id]?.takeIf { nowMs - it.verifiedAtMs <= CHANNEL_CACHE_TTL_MS }
        val usableBridge = if (mode == RemoteKeyboardProtocol.MODE_AUTO || mode == RemoteKeyboardProtocol.MODE_TAILSCALE) {
            cached?.tailscaleBridge
        } else null
        val usableDirect = if (mode == RemoteKeyboardProtocol.MODE_AUTO || mode == RemoteKeyboardProtocol.MODE_DIRECT ||
            (mode == RemoteKeyboardProtocol.MODE_TAILSCALE && usableBridge == null && cached?.directEndpoint != null && RemoteKeyboardProtocol.isTailscaleIpv4(cached.directEndpoint.host))
        ) {
            cached?.directEndpoint
        } else null

        val initialKind: ChannelKind
        val initialChannel: String
        when {
            usableBridge != null -> {
                initialKind = ChannelKind.TAILSCALE
                initialChannel = formatTailscaleChannelLabel(usableBridge)
            }
            usableDirect != null -> {
                initialKind = if (RemoteKeyboardProtocol.isTailscaleIpv4(usableDirect.host)) ChannelKind.TAILSCALE else ChannelKind.DIRECT
                initialChannel = formatDirectChannelLabel(usableDirect, cached?.rttMs ?: 0)
            }
            mode == RemoteKeyboardProtocol.MODE_TAILSCALE -> {
                initialKind = ChannelKind.PROBING
                initialChannel = Env.strOr(R.string.keyboard_channel_probing_ts, "Probing Tailscale…")
            }
            mode == RemoteKeyboardProtocol.MODE_DIRECT -> {
                initialKind = ChannelKind.PROBING
                initialChannel = Env.strOr(R.string.keyboard_channel_probing_lan, "Probing LAN direct…")
            }
            mode == RemoteKeyboardProtocol.MODE_RELAY -> {
                initialKind = ChannelKind.RELAY
                initialChannel = Env.strOr(R.string.keyboard_channel_vps_relay, "VPS Relay")
            }
            else -> {
                initialKind = ChannelKind.PROBING
                initialChannel = Env.strOr(R.string.keyboard_channel_probing_auto, "Probing TS first…")
            }
        }

        val session = ActiveSession(
            target = target,
            transportMode = mode,
            customDirectAddress = customAddr,
            startedAtMs = nowMs,
            activeChannelLabel = initialChannel,
            channelKind = initialKind,
            verifiedTailscaleBridge = usableBridge,
            verifiedDirectEndpoint = usableDirect,
            lastRttMs = if (usableBridge != null || usableDirect != null) (cached?.rttMs ?: 0) else 0,
            lastTailscaleProbeMs = nowMs,
            lastDirectProbeMs = nowMs,
            targetReceiverReady = target.keyboardActive || usableBridge != null || usableDirect != null,
        )
        activeSessionState.value = session
        errorMessageState.value = null
        val exitHint = exitShortcutOf(item).format()
        statusMessageState.value = Env.strOr(
            R.string.keyboard_status_controlling,
            "Controlling ${target.displayTitle} · Press $exitHint to exit",
            target.displayTitle,
            exitHint,
        )
        Ticker.refresh(type)

        if (!fromSmartRouter) {
            SmartKeyboardRouter.onManualOverride(SmartRouteTarget.remote(target.id))
        }
        LiveClipboardSync.onFocusSwitched(target.id)

        // Probe unless forced RELAY or recently verified (<20s)
        val cacheFresh = cached != null && (usableBridge != null || usableDirect != null) && (nowMs - cached.verifiedAtMs <= CHANNEL_PREWARM_FRESH_MS)
        if (mode != RemoteKeyboardProtocol.MODE_RELAY && !cacheFresh) {
            probeDirectEndpointsAsync(session)
        }

        if (isRootGrabEnabled(item)) {
            val startGrab = { cliPath: String ->
                HardwareKbdGrab.start(
                    cliPath = cliPath,
                    onKeyEvent = { ev -> onKeyEvent(ev) },
                    onEmergencyExit = {
                        stopMapping(
                            reason = Env.strOr(R.string.keyboard_stop_exit_shortcut, "Exit shortcut pressed; restored local keyboard input"),
                        )
                    },
                    topRowAsFn = { isTopRowAsFnEnabled(activeConfig()) },
                    onUserActivity = { pokeScreenUserActivity() },
                )
            }
            val hw = HardwareController.snapshot.value
            if (hw.suGranted && hw.kbdGrabCli.isNotEmpty()) {
                startGrab(hw.kbdGrabCli)
            } else if (!hw.checked) {
                HardwareController.refresh()
                val sessionId = session.startedAtMs
                probeExecutor.execute {
                    repeat(10) {
                        if (activeSessionState.value?.startedAtMs != sessionId) return@execute
                        if (HardwareKbdGrab.activeState.value) return@execute
                        val snap = HardwareController.snapshot.value
                        if (snap.checked) {
                            if (snap.suGranted && snap.kbdGrabCli.isNotEmpty()) {
                                startGrab(snap.kbdGrabCli)
                            }
                            return@execute
                        }
                        try {
                            Thread.sleep(250L)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return@execute
                        }
                    }
                }
            }
        }

        if (showToast) {
            val toastText = if (fromSmartRouter) {
                Env.strOr(
                    R.string.keyboard_toast_smart_switched,
                    "Smart switched keyboard → ${target.displayTitle}",
                    target.displayTitle,
                )
            } else {
                Env.strOr(
                    R.string.keyboard_toast_started,
                    "Remote keyboard mapping on → ${target.displayTitle} (press $exitHint or tap bar to exit)",
                    target.displayTitle,
                    exitHint,
                )
            }
            toastOnMain(toastText)
        }
    }

    fun stopMapping(
        reason: String? = Env.strOr(R.string.keyboard_stop_default, "Remote keyboard mapping stopped"),
        silent: Boolean = false,
        fromSmartRouter: Boolean = false,
        keepConnections: Boolean = false,
    ) {
        val prev = activeSessionState.value
        HardwareKbdGrab.stop()
        releaseKbdActivityNow()
        if (prev == null) {
            if (!fromSmartRouter && !silent) {
                SmartKeyboardRouter.onManualOverride(SmartRouteTarget.LOCAL)
            }
            return
        }
        activeSessionState.value = null
        pressedAndroidKeys.clear()
        pendingEvents.clear()
        consecutiveEscCount = 0

        if (!reason.isNullOrBlank()) {
            statusMessageState.value = reason
            if (!silent) {
                toastOnMain(reason)
            }
        }
        Ticker.refresh(type)

        if (!fromSmartRouter && !silent) {
            SmartKeyboardRouter.onManualOverride(SmartRouteTarget.LOCAL)
        }
        LiveClipboardSync.onFocusSwitched(null)

        // Always send a release_all event so the remote PC never keeps Ctrl/Alt/Shift stuck down
        val releaseEvent = RemoteKeyboardKeyMapper.createReleaseAllEvent(eventSeq.getAndIncrement())
        sendExecutor.execute {
            runCatching {
                dispatchBatch(prev, listOf(releaseEvent))
            }
            if (!keepConnections && !SmartKeyboardRouter.isEnabled) {
                RemoteKeyboardClient.closeConnections()
                VmKeyboardBridgeClient.closeConnections()
            }
        }
    }

    internal fun applySmartRoute(
        target: SmartRouteTarget,
        decision: SmartRoutingDecision,
        showToast: Boolean = false,
    ) {
        ensureInitialized()
        val cfg = activeConfig()
        when (target.kind) {
            SmartTargetKind.LOCAL -> {
                if (activeSessionState.value != null) {
                    stopMapping(
                        reason = decision.detail,
                        silent = !showToast,
                        fromSmartRouter = true,
                        keepConnections = true,
                    )
                }
            }
            SmartTargetKind.REMOTE -> {
                if (activeSessionState.value?.target?.id == target.deviceId) return
                val dev = devicesState.value.firstOrNull { it.id == target.deviceId && it.online } ?: return
                startMapping(
                    target = dev,
                    item = cfg?.with("targetDeviceId", dev.id),
                    fromSmartRouter = true,
                    showToast = showToast,
                )
            }
        }
    }

    internal fun prewarmTargets(targets: List<RemoteDeviceSummary>, item: ItemConfig? = activeConfig()) {
        if (targets.isEmpty()) return
        val mode = transportModeOf(item)
        if (mode == RemoteKeyboardProtocol.MODE_RELAY) return
        val customAddr = customDirectAddressOf(item)
        val localSubnets = RemoteKeyboardProtocol.currentLocalLanSubnets()
        probeExecutor.execute {
            val nowMs = System.currentTimeMillis()
            for (dev in targets) {
                if (!dev.online) continue
                val existing = channelCache[dev.id]
                if (existing != null && nowMs - existing.verifiedAtMs < CHANNEL_PREWARM_FRESH_MS) continue
                val fakeSession = ActiveSession(
                    target = dev,
                    transportMode = mode,
                    customDirectAddress = customAddr,
                )
                if (mode == RemoteKeyboardProtocol.MODE_AUTO || mode == RemoteKeyboardProtocol.MODE_TAILSCALE) {
                    val tsCandidates = tailscaleCandidatesFor(fakeSession)
                    if (tsCandidates.isNotEmpty()) {
                        val outcome = VmKeyboardBridgeClient.probeTailscaleCandidates(
                            candidates = tsCandidates,
                            executor = probeWorkers,
                            expectedDeviceId = dev.id,
                        )
                        if (outcome is TailscaleBridgeProbeOutcome.Connected) {
                            channelCache[dev.id] = CachedChannel(
                                tailscaleBridge = outcome.bridge,
                                rttMs = outcome.bridge.rttMs,
                                verifiedAtMs = System.currentTimeMillis(),
                            )
                            continue
                        }
                    }
                }
                if (mode != RemoteKeyboardProtocol.MODE_TAILSCALE) {
                    val directCands = dev.candidateDirectEndpointsFor(localSubnets).take(MAX_DIRECT_CANDIDATES)
                    val t0 = System.nanoTime()
                    val ep = RemoteKeyboardClient.probeBestDirectEndpoint(
                        candidates = directCands,
                        executor = probeWorkers,
                        expectedDeviceId = dev.id,
                    )
                    if (ep != null) {
                        val rtt = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
                        channelCache[dev.id] = CachedChannel(
                            directEndpoint = ep,
                            rttMs = rtt,
                            verifiedAtMs = System.currentTimeMillis(),
                        )
                    }
                }
            }
        }
    }

    private fun updateActiveSession(sessionId: Long, transform: (ActiveSession) -> ActiveSession) {
        activeSessionState.update { cur ->
            if (cur != null && cur.startedAtMs == sessionId) transform(cur) else cur
        }
    }

    internal fun directCandidatesFor(
        session: ActiveSession,
        localSubnets: List<LocalInterfaceSubnet> = RemoteKeyboardProtocol.currentLocalLanSubnets(),
    ): List<DirectTargetEndpoint> {
        val out = ArrayList<DirectTargetEndpoint>()
        val seen = HashSet<String>()
        val defaultPort = session.target.directPort.takeIf { it in 1..65535 }
            ?: RemoteKeyboardProtocol.DEFAULT_DIRECT_PORT
        fun addUnique(ep: DirectTargetEndpoint?) {
            if (ep != null && seen.add("${ep.host}:${ep.port}")) {
                out.add(ep)
            }
        }
        addUnique(session.verifiedDirectEndpoint)
        addUnique(RemoteKeyboardProtocol.parseDirectEndpoint(session.customDirectAddress, defaultPort))
        for (ep in session.target.candidateDirectEndpointsFor(localSubnets)) {
            addUnique(ep)
        }
        return out
    }

    internal fun tailscaleCandidatesFor(session: ActiveSession): List<DirectTargetEndpoint> {
        val out = ArrayList<DirectTargetEndpoint>()
        val seen = HashSet<String>()
        val defaultPort = session.target.directPort.takeIf { it in 1..65535 }
            ?: RemoteKeyboardProtocol.DEFAULT_DIRECT_PORT
        fun addIfTailscale(ep: DirectTargetEndpoint?) {
            if (ep != null && RemoteKeyboardProtocol.isTailscaleIpv4(ep.host) && seen.add("${ep.host}:${ep.port}")) {
                out.add(ep)
            }
        }
        addIfTailscale(session.verifiedTailscaleBridge?.targetEndpoint)
        addIfTailscale(RemoteKeyboardProtocol.parseDirectEndpoint(session.customDirectAddress, defaultPort))
        for (ep in session.target.candidateTailscaleEndpoints()) {
            addIfTailscale(ep)
        }
        return out
    }

    internal fun formatTailscaleChannelLabel(bridge: VerifiedTailscaleBridge): String {
        val modeTag = when {
            bridge.direct -> Env.strOr(R.string.keyboard_channel_ts_direct, "TS Direct")
            bridge.relay.isNotBlank() -> "TS DERP(${bridge.relay})"
            else -> Env.strOr(R.string.keyboard_channel_ts_generic, "TS Channel")
        }
        val rttSuffix = if (bridge.rttMs > 0) " · ${bridge.rttMs}ms" else ""
        return "$modeTag (${bridge.targetEndpoint.host}:${bridge.targetEndpoint.port}$rttSuffix)"
    }

    internal fun formatDirectChannelLabel(ep: DirectTargetEndpoint, rttMs: Int): String {
        val kind = if (RemoteKeyboardProtocol.isTailscaleIpv4(ep.host)) {
            Env.strOr(R.string.keyboard_channel_ts_direct, "TS Direct")
        } else {
            Env.strOr(R.string.keyboard_channel_lan_direct, "LAN Direct")
        }
        val rttSuffix = if (rttMs > 0) " · ${rttMs}ms" else ""
        return "$kind (${ep.host}:${ep.port}$rttSuffix)"
    }

    internal fun shortChannelBadge(session: ActiveSession): String {
        val rttPart = if (session.lastRttMs > 0) " · ${session.lastRttMs}ms" else ""
        return when (session.channelKind) {
            ChannelKind.TAILSCALE -> {
                val bridge = session.verifiedTailscaleBridge
                val prefix = if (bridge != null && !bridge.direct && bridge.relay.isNotBlank()) {
                    "TS DERP"
                } else {
                    Env.strOr(R.string.keyboard_channel_ts_direct, "TS Direct")
                }
                "$prefix$rttPart"
            }
            ChannelKind.DIRECT -> "${Env.strOr(R.string.keyboard_channel_lan_direct, "LAN Direct")}$rttPart"
            ChannelKind.RELAY -> "${Env.strOr(R.string.keyboard_channel_vps_relay, "VPS Relay")}$rttPart"
            ChannelKind.PROBING -> Env.strOr(R.string.keyboard_channel_probing, "Probing…")
        }
    }

    private fun probeDirectEndpointsAsync(session: ActiveSession) {
        val sessionId = session.startedAtMs
        probeExecutor.execute {
            if (activeSessionState.value?.startedAtMs != sessionId) return@execute

            val mode = session.transportMode
            val tsCandidates = tailscaleCandidatesFor(session)

            // 1. Tailscale VM bridge first in MODE_TAILSCALE and MODE_AUTO
            if (mode == RemoteKeyboardProtocol.MODE_TAILSCALE || mode == RemoteKeyboardProtocol.MODE_AUTO) {
                if (tsCandidates.isEmpty()) {
                    if (mode == RemoteKeyboardProtocol.MODE_TAILSCALE) {
                        updateActiveSession(sessionId) { cur ->
                            cur.copy(
                                verifiedTailscaleBridge = null,
                                verifiedDirectEndpoint = null,
                                channelKind = ChannelKind.PROBING,
                                activeChannelLabel = Env.strOr(R.string.keyboard_channel_no_ts_ip, "No Tailscale IP found"),
                            )
                        }
                        errorMessageState.value = Env.strOr(
                            R.string.keyboard_err_no_ts_ip_probe,
                            "No Tailscale IP (100.64.0.0/10) found for ${session.target.displayTitle}; ensure the peer is online or enter a 100.x address below",
                            session.target.displayTitle,
                        )
                        Ticker.refresh(type)
                        return@execute
                    }
                } else {
                    val outcome = VmKeyboardBridgeClient.probeTailscaleCandidates(
                        candidates = tsCandidates,
                        executor = probeWorkers,
                        expectedDeviceId = session.target.id,
                    )
                    if (activeSessionState.value?.startedAtMs != sessionId) return@execute
                    when (outcome) {
                        is TailscaleBridgeProbeOutcome.Connected -> {
                            val bridge = outcome.bridge
                            channelCache[session.target.id] = CachedChannel(
                                tailscaleBridge = bridge,
                                rttMs = bridge.rttMs,
                                verifiedAtMs = System.currentTimeMillis(),
                            )
                            updateActiveSession(sessionId) { cur ->
                                cur.copy(
                                    verifiedTailscaleBridge = bridge,
                                    channelKind = ChannelKind.TAILSCALE,
                                    activeChannelLabel = formatTailscaleChannelLabel(bridge),
                                    consecutiveTailscaleFailures = 0,
                                    lastRttMs = bridge.rttMs,
                                    targetReceiverReady = true,
                                )
                            }
                            errorMessageState.value = null
                            Ticker.refresh(type)
                            return@execute
                        }
                        is TailscaleBridgeProbeOutcome.BridgeUnreachable -> {
                            // If Android itself runs Tailscale VPN (no VM bridge), still allow direct 100.x:19878
                            if (mode == RemoteKeyboardProtocol.MODE_TAILSCALE) {
                                val t0 = System.nanoTime()
                                val matchedTs = RemoteKeyboardClient.probeBestDirectEndpoint(
                                    candidates = tsCandidates,
                                    executor = probeWorkers,
                                    expectedDeviceId = session.target.id,
                                )
                                if (activeSessionState.value?.startedAtMs != sessionId) return@execute
                                if (matchedTs != null) {
                                    val rtt = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
                                    updateActiveSession(sessionId) { cur ->
                                        cur.copy(
                                            verifiedTailscaleBridge = null,
                                            verifiedDirectEndpoint = matchedTs,
                                            channelKind = ChannelKind.TAILSCALE,
                                            activeChannelLabel = formatDirectChannelLabel(matchedTs, rtt),
                                            lastRttMs = rtt,
                                            consecutiveDirectFailures = 0,
                                            targetReceiverReady = true,
                                        )
                                    }
                                    errorMessageState.value = null
                                    Ticker.refresh(type)
                                    return@execute
                                }
                                val primary = tsCandidates.first()
                                updateActiveSession(sessionId) { cur ->
                                    cur.copy(
                                        verifiedTailscaleBridge = null,
                                        verifiedDirectEndpoint = null,
                                        channelKind = ChannelKind.PROBING,
                                        activeChannelLabel = Env.strOr(
                                            R.string.keyboard_channel_ts_bridge_down,
                                            "TS bridge off (${primary.host})",
                                            primary.host,
                                        ),
                                    )
                                }
                                errorMessageState.value = Env.strOr(
                                    R.string.keyboard_err_ts_bridge_unreachable,
                                    "Tailscale bridge disconnected (VM :${VmKeyboardBridgeClient.BRIDGE_PORT} unresponsive) and direct ${primary.host}:${primary.port} failed",
                                    VmKeyboardBridgeClient.BRIDGE_PORT,
                                    primary.host,
                                    primary.port,
                                )
                                Ticker.refresh(type)
                                return@execute
                            }
                        }
                        is TailscaleBridgeProbeOutcome.TargetUnreachable -> {
                            if (mode == RemoteKeyboardProtocol.MODE_TAILSCALE) {
                                updateActiveSession(sessionId) { cur ->
                                    cur.copy(
                                        verifiedTailscaleBridge = null,
                                        verifiedDirectEndpoint = null,
                                        channelKind = ChannelKind.PROBING,
                                        activeChannelLabel = Env.strOr(
                                            R.string.keyboard_channel_ts_target_unreachable,
                                            "TS unreachable (${outcome.endpoint.host})",
                                            outcome.endpoint.host,
                                        ),
                                    )
                                }
                                errorMessageState.value = Env.strOr(
                                    R.string.keyboard_err_forced_ts_failed,
                                    "Forced Tailscale failed: ${outcome.endpoint.host}:${outcome.endpoint.port} (${outcome.detail})",
                                    outcome.endpoint.host,
                                    outcome.endpoint.port,
                                    outcome.detail,
                                )
                                Ticker.refresh(type)
                                return@execute
                            }
                        }
                    }
                }
            }

            // 2. Direct LAN / P2P probing (raised candidate cap from 4 to 8)
            val candidates = directCandidatesFor(session).take(MAX_DIRECT_CANDIDATES)
            if (activeSessionState.value?.startedAtMs != sessionId) return@execute
            val directT0 = System.nanoTime()
            val matched = RemoteKeyboardClient.probeBestDirectEndpoint(
                candidates = candidates,
                executor = probeWorkers,
                expectedDeviceId = session.target.id,
            )
            if (activeSessionState.value?.startedAtMs != sessionId) return@execute
            if (matched != null) {
                val rtt = ((System.nanoTime() - directT0) / 1_000_000L).toInt().coerceAtLeast(1)
                channelCache[session.target.id] = CachedChannel(
                    directEndpoint = matched,
                    rttMs = rtt,
                    verifiedAtMs = System.currentTimeMillis(),
                )
                val kind = if (RemoteKeyboardProtocol.isTailscaleIpv4(matched.host)) {
                    ChannelKind.TAILSCALE
                } else {
                    ChannelKind.DIRECT
                }
                updateActiveSession(sessionId) { cur ->
                    cur.copy(
                        verifiedDirectEndpoint = matched,
                        channelKind = kind,
                        activeChannelLabel = formatDirectChannelLabel(matched, rtt),
                        lastRttMs = rtt,
                        consecutiveDirectFailures = 0,
                        targetReceiverReady = true,
                    )
                }
                errorMessageState.value = null
                Ticker.refresh(type)
                return@execute
            }

            // 3. Fallback when neither Tailscale nor LAN Direct connected
            val current = activeSessionState.value ?: return@execute
            if (current.startedAtMs == sessionId &&
                current.verifiedTailscaleBridge == null &&
                current.verifiedDirectEndpoint == null
            ) {
                if (current.transportMode == RemoteKeyboardProtocol.MODE_DIRECT) {
                    val primaryHint = candidates.firstOrNull()?.let { "${it.host}:${it.port}" } ?: "19878"
                    updateActiveSession(sessionId) { cur ->
                        if (cur.verifiedDirectEndpoint != null) cur
                        else cur.copy(
                            channelKind = ChannelKind.PROBING,
                            activeChannelLabel = Env.strOr(
                                R.string.keyboard_channel_direct_unreachable,
                                "Direct failed ($primaryHint)",
                                primaryHint,
                            ),
                        )
                    }
                    errorMessageState.value = Env.strOr(
                        R.string.keyboard_err_direct_probe_failed,
                        "Direct probe failed ($primaryHint): check target port, firewall, or LAN connection",
                        primaryHint,
                    )
                } else {
                    updateActiveSession(sessionId) { cur ->
                        if (cur.verifiedTailscaleBridge != null || cur.verifiedDirectEndpoint != null) cur
                        else cur.copy(
                            channelKind = ChannelKind.RELAY,
                            activeChannelLabel = Env.strOr(R.string.keyboard_channel_vps_relay, "VPS Relay"),
                        )
                    }
                }
                Ticker.refresh(type)
            }
        }
    }

    private fun enqueueEvent(event: RemoteKeyboardEvent, session: ActiveSession) {
        pendingEvents.add(event)
        updateActiveSession(session.startedAtMs) { cur ->
            val arrow = when (event.action) {
                "down" -> "↓"
                "up" -> "↑"
                else -> Env.strOr(R.string.keyboard_key_text_label, "Text")
            }
            cur.copy(
                sentKeyCount = cur.sentKeyCount + 1L,
                lastKeyLabel = "${event.keyName} ($arrow)",
            )
        }
        scheduleFlush()
    }

    private fun scheduleFlush() {
        if (!senderScheduled.compareAndSet(false, true)) return
        sendExecutor.execute {
            try {
                while (true) {
                    val batch = ArrayList<RemoteKeyboardEvent>(16)
                    while (batch.size < 32) {
                        val next = pendingEvents.poll() ?: break
                        batch.add(next)
                    }
                    if (batch.isEmpty()) break
                    val session = activeSessionState.value ?: break
                    dispatchBatch(session, batch)
                }
            } finally {
                senderScheduled.set(false)
                if (pendingEvents.isNotEmpty() && activeSessionState.value != null) {
                    scheduleFlush()
                }
            }
        }
    }

    private fun sendRelayWithRetry(
        identity: NetTransferIdentity,
        request: RemoteKeyboardSendRequest,
        sessionId: Long,
        allowAbortCheck: Boolean = true,
    ): RemoteKeyboardSendResponse {
        var lastErr: Throwable? = null
        val delays = longArrayOf(80L, 200L)
        for (attempt in 0..delays.size) {
            if (allowAbortCheck && attempt > 0 && activeSessionState.value?.startedAtMs != sessionId) {
                break
            }
            try {
                return if (identity.isRegistered || identity.sessionCookie.isNotBlank()) {
                    RemoteKeyboardClient.sendRelay(identity, request)
                } else {
                    VmKeyboardBridgeClient.sendRelayViaBridge(request, deviceExecutor)
                }
            } catch (t: Throwable) {
                lastErr = t
                if (attempt < delays.size) {
                    try {
                        Thread.sleep(delays[attempt])
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        }
        throw lastErr ?: IllegalStateException(Env.strOr(R.string.keyboard_err_vps_relay_failed, "VPS relay failed"))
    }

    private fun dispatchBatch(session: ActiveSession, batch: List<RemoteKeyboardEvent>) {
        if (batch.isEmpty()) return
        val sessionId = session.startedAtMs
        val currentSession = activeSessionState.value?.takeIf { it.startedAtMs == sessionId } ?: session
        val isStoppingReleaseAll = batch.size == 1 && batch[0].action == "release_all" && activeSessionState.value == null
        val id = identityState.value
        val bridgeInfo = bridgeIdentityState.value
        val effectiveSourceId = id.deviceId.ifBlank { bridgeInfo?.selfDeviceId.orEmpty() }
        val effectiveSourceName = id.displayName.ifBlank {
            bridgeInfo?.selfDisplayName?.ifBlank { "googlebook" } ?: "googlebook"
        }
        val req = RemoteKeyboardSendRequest(
            targetDeviceId = currentSession.target.id,
            sourceDeviceId = effectiveSourceId,
            sourceName = effectiveSourceName,
            events = batch,
        )
        val payloadJson = CloudClipboardProtocol.json.encodeToString(req)
        val payloadBytes = payloadJson.toByteArray(StandardCharsets.UTF_8)

        // 0. Forced Tailscale path (never falls back silently to VPS relay)
        if (currentSession.transportMode == RemoteKeyboardProtocol.MODE_TAILSCALE) {
            val tsCandidates = tailscaleCandidatesFor(currentSession)
            if (tsCandidates.isEmpty()) {
                errorMessageState.value = Env.strOr(
                    R.string.keyboard_err_no_ts_ip_switch_auto,
                    "No Tailscale IP (100.64.0.0/10) found for target device; ensure Tailscale is running on the peer or switch to Auto mode.",
                )
                Ticker.refresh(type)
                return
            }

            var activeBridge = currentSession.verifiedTailscaleBridge
            if (activeBridge != null) {
                val fwd = VmKeyboardBridgeClient.sendForwardOverBridge(activeBridge, payloadJson)
                if (fwd.ok) {
                    val updatedBridge = activeBridge.copy(rttMs = fwd.rttMs)
                    val acked = fwd.accepted.takeIf { it > 0 } ?: batch.size
                    updateActiveSession(sessionId) { cur ->
                        val switched = cur.channelKind != ChannelKind.TAILSCALE || cur.lastRttMs != fwd.rttMs
                        cur.copy(
                            verifiedTailscaleBridge = updatedBridge,
                            ackedKeyCount = cur.ackedKeyCount + acked,
                            lastRttMs = fwd.rttMs,
                            channelKind = ChannelKind.TAILSCALE,
                            activeChannelLabel = formatTailscaleChannelLabel(updatedBridge),
                            consecutiveTailscaleFailures = 0,
                        ).also { if (switched) Ticker.refresh(type) }
                    }
                    errorMessageState.value = null
                    return
                }
                activeBridge = null
                updateActiveSession(sessionId) { cur ->
                    cur.copy(verifiedTailscaleBridge = null, consecutiveTailscaleFailures = 0)
                }
            }

            // Re-establish via VM bridge (or direct Android Tailscale if bridge unavailable)
            if (!isStoppingReleaseAll) {
                when (val outcome = VmKeyboardBridgeClient.probeTailscaleCandidates(
                    candidates = tsCandidates,
                    executor = probeWorkers,
                    expectedDeviceId = currentSession.target.id,
                )) {
                    is TailscaleBridgeProbeOutcome.Connected -> {
                        val fwd = VmKeyboardBridgeClient.sendForwardOverBridge(outcome.bridge, payloadJson)
                        if (fwd.ok) {
                            val updatedBridge = outcome.bridge.copy(rttMs = fwd.rttMs)
                            val acked = fwd.accepted.takeIf { it > 0 } ?: batch.size
                            updateActiveSession(sessionId) { cur ->
                                cur.copy(
                                    verifiedTailscaleBridge = updatedBridge,
                                    verifiedDirectEndpoint = null,
                                    ackedKeyCount = cur.ackedKeyCount + acked,
                                    lastRttMs = fwd.rttMs,
                                    channelKind = ChannelKind.TAILSCALE,
                                    activeChannelLabel = formatTailscaleChannelLabel(updatedBridge),
                                    consecutiveTailscaleFailures = 0,
                                )
                            }
                            errorMessageState.value = null
                            Ticker.refresh(type)
                            return
                        }
                        updateActiveSession(sessionId) { cur ->
                            cur.copy(
                                channelKind = ChannelKind.PROBING,
                                activeChannelLabel = Env.strOr(
                                    R.string.keyboard_channel_ts_send_failed,
                                    "TS send failed (${fwd.detail})",
                                    fwd.detail,
                                ),
                            )
                        }
                        errorMessageState.value = Env.strOr(
                            R.string.keyboard_err_ts_send_failed,
                            "Tailscale send failed: ${outcome.bridge.targetEndpoint.host}:${outcome.bridge.targetEndpoint.port} (${fwd.detail})",
                            outcome.bridge.targetEndpoint.host,
                            outcome.bridge.targetEndpoint.port,
                            fwd.detail,
                        )
                        Ticker.refresh(type)
                        return
                    }
                    is TailscaleBridgeProbeOutcome.BridgeUnreachable -> {
                        var directTsEp: DirectTargetEndpoint? = null
                        var directRtt = 0
                        for (ep in tsCandidates) {
                            val t0 = System.nanoTime()
                            val res = RemoteKeyboardClient.sendDirectTcpWithStatus(ep, payloadBytes)
                            if (res.ok) {
                                directTsEp = ep
                                directRtt = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
                                break
                            }
                        }
                        if (directTsEp != null) {
                            updateActiveSession(sessionId) { cur ->
                                cur.copy(
                                    verifiedTailscaleBridge = null,
                                    verifiedDirectEndpoint = directTsEp,
                                    ackedKeyCount = cur.ackedKeyCount + batch.size,
                                    lastRttMs = directRtt,
                                    channelKind = ChannelKind.TAILSCALE,
                                    activeChannelLabel = formatDirectChannelLabel(directTsEp, directRtt),
                                    consecutiveDirectFailures = 0,
                                )
                            }
                            errorMessageState.value = null
                            Ticker.refresh(type)
                            return
                        }
                        val firstEp = tsCandidates.first()
                        updateActiveSession(sessionId) { cur ->
                            cur.copy(
                                channelKind = ChannelKind.PROBING,
                                activeChannelLabel = Env.strOr(
                                    R.string.keyboard_channel_ts_bridge_disconnected,
                                    "TS bridge offline",
                                ),
                            )
                        }
                        errorMessageState.value = Env.strOr(
                            R.string.keyboard_err_ts_bridge_send_failed,
                            "Tailscale bridge disconnected (VM :${VmKeyboardBridgeClient.BRIDGE_PORT} unresponsive) and direct ${firstEp.host}:${firstEp.port} failed",
                            VmKeyboardBridgeClient.BRIDGE_PORT,
                            firstEp.host,
                            firstEp.port,
                        )
                        Ticker.refresh(type)
                        return
                    }
                    is TailscaleBridgeProbeOutcome.TargetUnreachable -> {
                        updateActiveSession(sessionId) { cur ->
                            cur.copy(
                                channelKind = ChannelKind.PROBING,
                                activeChannelLabel = Env.strOr(
                                    R.string.keyboard_channel_ts_unreachable_detail,
                                    "TS failed (${outcome.detail})",
                                    outcome.detail,
                                ),
                            )
                        }
                        errorMessageState.value = Env.strOr(
                            R.string.keyboard_err_forced_ts_unreachable,
                            "Forced Tailscale unreachable: ${outcome.endpoint.host}:${outcome.endpoint.port} (${outcome.detail})",
                            outcome.endpoint.host,
                            outcome.endpoint.port,
                            outcome.detail,
                        )
                        Ticker.refresh(type)
                        return
                    }
                }
            }
            return
        }

        // 1. Direct P2P / LAN path (prefer reliable TCP keep-alive; require real ACK in direct mode)
        if (currentSession.transportMode == RemoteKeyboardProtocol.MODE_DIRECT) {
            val candidates = directCandidatesFor(currentSession)
            if (candidates.isEmpty()) {
                errorMessageState.value = Env.strOr(
                    R.string.keyboard_err_no_lan_ip,
                    "No LAN IP found for target device; enter a direct address or switch to Auto mode.",
                )
                return
            }
            val tcpTargets = if (currentSession.verifiedDirectEndpoint != null) {
                candidates.take(4)
            } else {
                candidates.take(MAX_DIRECT_CANDIDATES)
            }
            var deliveredEp: DirectTargetEndpoint? = null
            var deliveredRttMs = 0
            val failures = ArrayList<Pair<DirectTargetEndpoint, String>>()
            val unresponsiveMsg = Env.strOr(R.string.keyboard_err_target_unresponsive, "Target unresponsive")
            for (ep in tcpTargets) {
                val t0 = System.nanoTime()
                val res = RemoteKeyboardClient.sendDirectTcpWithStatus(ep, payloadBytes)
                if (res.ok) {
                    deliveredEp = ep
                    deliveredRttMs = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
                    break
                }
                val reason = res.detail.takeIf { it.isNotBlank() } ?: unresponsiveMsg
                failures.add(ep to reason)
            }
            if (deliveredEp == null && !isStoppingReleaseAll) {
                val udpEp = candidates.first()
                val t0 = System.nanoTime()
                if (RemoteKeyboardClient.sendDirectUdpWithAck(udpEp, payloadBytes)) {
                    deliveredEp = udpEp
                    deliveredRttMs = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
                }
            }
            if (deliveredEp != null) {
                updateActiveSession(sessionId) { cur ->
                    val kind = if (RemoteKeyboardProtocol.isTailscaleIpv4(deliveredEp.host)) {
                        ChannelKind.TAILSCALE
                    } else {
                        ChannelKind.DIRECT
                    }
                    val switched = cur.channelKind != kind || cur.verifiedDirectEndpoint != deliveredEp
                    cur.copy(
                        verifiedDirectEndpoint = deliveredEp,
                        ackedKeyCount = cur.ackedKeyCount + batch.size,
                        lastRttMs = deliveredRttMs,
                        channelKind = kind,
                        activeChannelLabel = formatDirectChannelLabel(deliveredEp, deliveredRttMs),
                        consecutiveDirectFailures = 0,
                    ).also { if (switched) Ticker.refresh(type) }
                }
                errorMessageState.value = null
            } else {
                val summary = if (failures.isNotEmpty()) {
                    failures.take(2).joinToString("; ") { (ep, reason) -> "${ep.host}:${ep.port} ($reason)" }
                } else {
                    val firstEp = candidates.first()
                    "${firstEp.host}:${firstEp.port} ($unresponsiveMsg)"
                }
                val firstFailure = failures.firstOrNull()?.second ?: unresponsiveMsg
                updateActiveSession(sessionId) { cur ->
                    val switched = cur.channelKind != ChannelKind.PROBING || cur.verifiedDirectEndpoint != null
                    cur.copy(
                        verifiedDirectEndpoint = null,
                        channelKind = ChannelKind.PROBING,
                        activeChannelLabel = Env.strOr(
                            R.string.keyboard_channel_direct_unreachable,
                            "Direct failed ($firstFailure)",
                            firstFailure,
                        ),
                    ).also { if (switched) Ticker.refresh(type) }
                }
                errorMessageState.value = Env.strOr(
                    R.string.keyboard_err_lan_direct_failed,
                    "LAN direct failed: $summary",
                    summary,
                )
                Ticker.refresh(type)
            }
            return
        }

        // In AUTO mode, route Tailscale bridge first, then LAN direct TCP (zero duplicate VPS relay race).
        if (currentSession.transportMode == RemoteKeyboardProtocol.MODE_AUTO) {
            val verifiedTs = currentSession.verifiedTailscaleBridge
            if (verifiedTs != null) {
                val fwd = VmKeyboardBridgeClient.sendForwardOverBridge(verifiedTs, payloadJson)
                if (fwd.ok) {
                    val updatedBridge = verifiedTs.copy(rttMs = fwd.rttMs)
                    val acked = fwd.accepted.takeIf { it > 0 } ?: batch.size
                    updateActiveSession(sessionId) { cur ->
                        val switched = cur.channelKind != ChannelKind.TAILSCALE
                        cur.copy(
                            verifiedTailscaleBridge = updatedBridge,
                            ackedKeyCount = cur.ackedKeyCount + acked,
                            lastRttMs = fwd.rttMs,
                            channelKind = ChannelKind.TAILSCALE,
                            activeChannelLabel = formatTailscaleChannelLabel(updatedBridge),
                            consecutiveTailscaleFailures = 0,
                        ).also { if (switched) Ticker.refresh(type) }
                    }
                    errorMessageState.value = null
                    return
                }
                val newTsFailures = currentSession.consecutiveTailscaleFailures + 1
                if (newTsFailures >= 2) {
                    updateActiveSession(sessionId) { cur ->
                        cur.copy(
                            verifiedTailscaleBridge = null,
                            consecutiveTailscaleFailures = 0,
                        )
                    }
                    Ticker.refresh(type)
                } else {
                    updateActiveSession(sessionId) { cur ->
                        cur.copy(consecutiveTailscaleFailures = newTsFailures)
                    }
                }
            }

            val verified = currentSession.verifiedDirectEndpoint
            if (verified != null) {
                val t0 = System.nanoTime()
                val res = RemoteKeyboardClient.sendDirectTcpWithStatus(verified, payloadBytes)
                if (res.ok) {
                    val rtt = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
                    val kind = if (RemoteKeyboardProtocol.isTailscaleIpv4(verified.host)) {
                        ChannelKind.TAILSCALE
                    } else {
                        ChannelKind.DIRECT
                    }
                    updateActiveSession(sessionId) { cur ->
                        val switched = cur.channelKind != kind
                        cur.copy(
                            ackedKeyCount = cur.ackedKeyCount + batch.size,
                            lastRttMs = rtt,
                            channelKind = kind,
                            activeChannelLabel = formatDirectChannelLabel(verified, rtt),
                            consecutiveDirectFailures = 0,
                        ).also { if (switched) Ticker.refresh(type) }
                    }
                    errorMessageState.value = null
                    return
                }
                val newFailures = currentSession.consecutiveDirectFailures + 1
                if (newFailures >= 2) {
                    updateActiveSession(sessionId) { cur ->
                        cur.copy(
                            verifiedDirectEndpoint = null,
                            channelKind = ChannelKind.RELAY,
                            activeChannelLabel = Env.strOr(R.string.keyboard_channel_vps_relay, "VPS Relay"),
                            consecutiveDirectFailures = 0,
                        )
                    }
                    Ticker.refresh(type)
                } else {
                    updateActiveSession(sessionId) { cur ->
                        cur.copy(consecutiveDirectFailures = newFailures)
                    }
                }
            }

            if (currentSession.verifiedTailscaleBridge == null && currentSession.verifiedDirectEndpoint == null) {
                val nowMs = System.currentTimeMillis()
                val lastProbe = maxOf(currentSession.lastTailscaleProbeMs, currentSession.lastDirectProbeMs)
                if (!isStoppingReleaseAll && nowMs - lastProbe >= REPROBE_INTERVAL_MS) {
                    updateActiveSession(sessionId) { cur ->
                        cur.copy(lastTailscaleProbeMs = nowMs, lastDirectProbeMs = nowMs)
                    }
                    probeDirectEndpointsAsync(currentSession)
                }
            }
        }

        // 2. VPS Relay path (works across any NAT / network; reuses TLS Keep-Alive + retries on hiccups)
        val relayT0 = System.nanoTime()
        runCatching {
            val reply = sendRelayWithRetry(id, req, sessionId, allowAbortCheck = !isStoppingReleaseAll)
            val relayRtt = ((System.nanoTime() - relayT0) / 1_000_000L).toInt().coerceAtLeast(1)
            updateActiveSession(sessionId) { cur ->
                val targetKind = when {
                    cur.verifiedTailscaleBridge != null -> ChannelKind.TAILSCALE
                    cur.verifiedDirectEndpoint != null -> cur.channelKind
                    else -> ChannelKind.RELAY
                }
                val switched = cur.channelKind != targetKind
                val hasDirect = cur.verifiedTailscaleBridge != null || cur.verifiedDirectEndpoint != null
                val label = if (hasDirect) {
                    cur.activeChannelLabel
                } else if (reply.targetReceiverReady) {
                    Env.strOr(
                        R.string.keyboard_channel_vps_relay_ready,
                        "VPS Relay (peer ready · ${relayRtt}ms)",
                        relayRtt,
                    )
                } else {
                    Env.strOr(
                        R.string.keyboard_channel_vps_relay_waiting,
                        "VPS Relay (waiting for peer · ${relayRtt}ms)",
                        relayRtt,
                    )
                }
                cur.copy(
                    channelKind = targetKind,
                    activeChannelLabel = label,
                    lastRttMs = if (hasDirect) cur.lastRttMs else relayRtt,
                    ackedKeyCount = cur.ackedKeyCount + (reply.accepted.takeIf { it > 0 } ?: batch.size),
                    targetReceiverReady = reply.targetReceiverReady,
                ).also { if (switched) Ticker.refresh(type) }
            }
            errorMessageState.value = null
        }.onFailure { e ->
            errorMessageState.value = e.message ?: Env.strOr(R.string.keyboard_err_send_keys_failed, "Failed to send keys")
            Ticker.refresh(type)
        }
    }

    fun sendTextAsKeystrokes(text: String) {
        val session = activeSessionState.value ?: return
        val cleaned = text.replace("\r\n", "\n")
        if (cleaned.isEmpty()) return
        val ev = RemoteKeyboardEvent(
            seq = eventSeq.getAndIncrement(),
            action = "text",
            text = cleaned,
            keyName = "Text(${cleaned.length})",
            sentAtMs = System.currentTimeMillis(),
        )
        enqueueEvent(ev, session)
        statusMessageState.value = Env.strOr(
            R.string.keyboard_status_sent_text,
            "Sent text (${cleaned.length} chars) to ${session.target.displayTitle}",
            cleaned.length,
            session.target.displayTitle,
        )
    }

    fun refreshDevices(quiet: Boolean = false) {
        ensureInitialized()
        refreshIdentityFromStore()
        val id = identityState.value
        loadingDevicesState.value = true
        if (!quiet) errorMessageState.value = null
        deviceExecutor.execute {
            val useDirectVps = id.isRegistered || id.sessionCookie.isNotBlank()
            val listRes: Result<List<RemoteDeviceSummary>> = if (useDirectVps) {
                runCatching { RemoteKeyboardClient.fetchDevices(id) }
            } else {
                runCatching {
                    val bridgeRes = VmKeyboardBridgeClient.fetchDevicesViaBridge(executor = deviceExecutor)
                    bridgeIdentityState.value = VmKeyboardBridgeHealthResponse(
                        ok = true,
                        port = VmKeyboardBridgeClient.BRIDGE_PORT,
                        identityReady = true,
                        selfDeviceId = bridgeRes.selfDeviceId,
                        selfDisplayName = bridgeRes.selfDisplayName,
                    )
                    bridgeRes.devices
                }.onFailure {
                    bridgeIdentityState.value = null
                }
            }
            loadingDevicesState.value = false
            listRes.onSuccess { list ->
                devicesState.value = list
                // Update active session's target summary if active
                activeSessionState.value?.let { cur ->
                    val updatedTarget = list.firstOrNull { it.id == cur.target.id }
                    if (updatedTarget != null) {
                        activeSessionState.value = cur.copy(
                            target = updatedTarget,
                            targetReceiverReady = cur.targetReceiverReady || updatedTarget.keyboardActive,
                        )
                    }
                }
                if (!quiet) {
                    statusMessageState.value = if (useDirectVps) {
                        pluralOr(
                            R.plurals.keyboard_status_synced_devices,
                            list.size,
                            "Synced ${list.size} device",
                            "Synced ${list.size} devices",
                        )
                    } else {
                        pluralOr(
                            R.plurals.keyboard_status_synced_devices_bridge,
                            list.size,
                            "Synced ${list.size} device (via VM bridge)",
                            "Synced ${list.size} devices (via VM bridge)",
                        )
                    }
                }
                errorMessageState.value = null
            }.onFailure { e ->
                if (!quiet) {
                    errorMessageState.value = e.message ?: Env.strOr(
                        R.string.keyboard_err_fetch_devices_failed,
                        "Failed to fetch device list",
                    )
                }
            }
            Ticker.refresh(type)
        }
    }

    fun copyToClipboard(text: String) {
        runCatching {
            val cm = Env.app.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("text", text))
        }
    }

    internal fun toast(message: String) = toastOnMain(message)

    private fun toastOnMain(message: String) {
        mainHandler.post {
            runCatching {
                Toast.makeText(Env.app, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    internal fun iconNameForSession(session: ActiveSession?): String = when (session?.channelKind) {
        ChannelKind.TAILSCALE, ChannelKind.DIRECT -> "brand:remote_keyboard_direct"
        ChannelKind.RELAY -> "brand:remote_keyboard_relay"
        else -> "brand:remote_keyboard"
    }

    override fun state(item: ItemConfig): ItemState {
        ensureInitialized()
        val session = activeSessionState.value
        val devices = devicesState.value
        val error = errorMessageState.value
        val exitShortcut = exitShortcutOf(item)
        val showTextInBar = item.optBool("showActiveText", true)
        val smartEnabled = SmartKeyboardRouter.isEnabledOf(item)
        val smartSnap = SmartKeyboardRouter.snapshotState.value
        val iconName = iconNameForSession(session)

        val barText = when {
            session != null && showTextInBar -> {
                val badge = shortChannelBadge(session)
                val prefix = if (smartEnabled) "✦ " else ""
                "$prefix${session.target.displayTitle.take(7)} · $badge"
            }
            session == null && smartEnabled && showTextInBar -> Env.strOr(R.string.keyboard_bar_smart_local, "✦ Local")
            else -> null
        }

        val channelIp = session?.verifiedTailscaleBridge?.targetEndpoint?.host
            ?: session?.verifiedDirectEndpoint?.host
            ?: ""

        val statusSummary = when {
            session != null -> buildString {
                if (smartEnabled) {
                    append(Env.strOr(R.string.keyboard_desc_smart_prefix, "[Smart:${smartSnap.reason.label}]", smartSnap.reason.label))
                    append(" ")
                }
                append(session.target.displayTitle)
                append(" [")
                append(shortChannelBadge(session))
                append("]")
                if (channelIp.isNotEmpty()) {
                    append(" ")
                    append(channelIp)
                }
                append(" · ")
                val exitFmt = exitShortcut.format()
                append(
                    Env.strOr(
                        R.string.keyboard_desc_active_stats,
                        "Sent ${session.sentKeyCount}/${session.ackedKeyCount} keys · Press $exitFmt to exit",
                        session.sentKeyCount,
                        session.ackedKeyCount,
                        exitFmt,
                    ),
                )
            }
            smartEnabled -> Env.strOr(
                R.string.keyboard_desc_smart_idle,
                "Smart routing (${smartSnap.reason.label}) · ${smartSnap.detail}",
                smartSnap.reason.label,
                smartSnap.detail,
            )
            error != null -> error
            devices.any { it.isKeyboardMenuVisible } -> {
                val onlineCount = devices.count { it.isKeyboardMenuVisible }
                pluralOr(
                    R.plurals.keyboard_desc_ready_count,
                    onlineCount,
                    "Ready · $onlineCount mappable computer online",
                    "Ready · $onlineCount mappable computers online",
                )
            }
            devices.isNotEmpty() -> Env.strOr(R.string.keyboard_desc_none_online, "No mappable computers online")
            identityState.value.isRegistered -> Env.strOr(
                R.string.keyboard_desc_ready_click,
                "Ready · Click to pick a target computer",
            )
            bridgeIdentityState.value?.identityReady == true -> {
                val selfName = bridgeIdentityState.value?.selfDisplayName?.ifBlank { "googlebook" } ?: "googlebook"
                Env.strOr(
                    R.string.keyboard_desc_vm_bridge_connected,
                    "Connected via VM bridge ($selfName)",
                    selfName,
                )
            }
            else -> Env.strOr(R.string.keyboard_desc_unregistered, "VPS device not registered")
        }

        val itemTitle = Env.strOr(R.string.item_remote_keyboard_title, "Remote keyboard")
        return ItemState(
            icon = iconName,
            filled = session != null,
            text = barText,
            label = session?.target?.displayTitle ?: itemTitle,
            active = session != null,
            tone = when {
                session != null -> Tone.ACCENT
                error != null -> Tone.WARN
                else -> Tone.NORMAL
            },
            desc = Env.strOr(R.string.keyboard_state_desc, "$itemTitle: $statusSummary", itemTitle, statusSummary),
            tooltip = Env.strOr(R.string.keyboard_state_tooltip, "$itemTitle · $statusSummary", itemTitle, statusSummary),
            textLimit = 22,
            widthKey = if (session != null) "rk_active" else null,
        )
    }

    private fun pluralOr(resId: Int, count: Int, oneFallback: String, otherFallback: String): String =
        runCatching { Env.plural(resId, count, count) }.getOrDefault(if (count == 1) oneFallback else otherFallback)

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { item, host ->
        ensureInitialized()
        val id by identityState.collectAsState()
        val bridgeInfo by bridgeIdentityState.collectAsState()
        val devices by devicesState.collectAsState()
        val session by activeSessionState.collectAsState()
        val loading by loadingDevicesState.collectAsState()
        val statusMsg by statusMessageState.collectAsState()
        val errorMsg by errorMessageState.collectAsState()

        val exitShortcut = remember(item) { exitShortcutOf(item) }
        val transportMode = remember(item) { transportModeOf(item) }
        val selectedTarget = remember(item, devices) { selectedTargetFor(item, devices) }
        var quickTypeText by remember { mutableStateOf("") }

        LaunchedEffect(Unit) {
            refreshIdentityFromStore()
            refreshDevices(quiet = true)
        }

        val bridgeReady = bridgeInfo?.identityReady == true
        val localLabel = stringResource(R.string.keyboard_local_device)
        val subtitle = when {
            session != null -> stringResource(
                R.string.keyboard_menu_sub_mapping,
                session!!.target.displayTitle,
                session!!.activeChannelLabel,
            )
            loading -> stringResource(R.string.keyboard_menu_sub_loading)
            id.isRegistered -> stringResource(
                R.string.keyboard_menu_sub_connected,
                id.displayName.ifBlank { localLabel },
                exitShortcut.format(),
            )
            bridgeReady -> stringResource(
                R.string.keyboard_menu_sub_bridge,
                bridgeInfo?.selfDisplayName?.ifBlank { "googlebook" } ?: "googlebook",
                exitShortcut.format(),
            )
            else -> stringResource(R.string.keyboard_menu_sub_unregistered)
        }

        MenuScaffold(
            icon = iconNameForSession(session),
            title = stringResource(R.string.item_remote_keyboard_title),
            subtitle = subtitle,
            subtitleColor = when {
                errorMsg != null -> MaterialTheme.colorScheme.error
                session != null -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            trailing = {
                SmallIconButton(
                    sym = Sym.REFRESH,
                    label = stringResource(R.string.keyboard_btn_refresh_devices),
                    enabled = !loading,
                ) {
                    refreshDevices(quiet = false)
                }
            },
            banner = when {
                session != null -> {
                    {
                        ActiveMappingBannerLeaf(active = session!!, exitShortcut = exitShortcut)
                    }
                }
                selectedTarget != null -> {
                    {
                        InlineBanner(
                            title = stringResource(R.string.keyboard_entry_start_mapping, selectedTarget.displayTitle),
                            subtitle = stringResource(
                                R.string.keyboard_entry_start_mapping_sub,
                                selectedTarget.platformLabel,
                                exitShortcut.format(),
                            ),
                            tone = PopupTone.NEUTRAL,
                            icon = Sym.BOLT,
                            action = {
                                FilledTonalButton(
                                    onClick = {
                                        host.close()
                                        startMapping(selectedTarget, item)
                                    },
                                ) {
                                    Text(stringResource(R.string.keyboard_device_detail_start), maxLines = 1)
                                }
                            },
                        )
                    }
                }
                else -> null
            },
            footer = {
                CompactFooterBar {
                    if (session != null) {
                        FooterAction(Sym.BOLT, stringResource(R.string.keyboard_entry_send_test, session!!.target.displayTitle)) {
                            sendTextAsKeystrokes("ok")
                        }
                    }
                    FooterAction(Sym.CONTENT_PASTE, stringResource(R.string.keyboard_entry_copy_mac_update)) {
                        copyToClipboard("curl -fsSL https://vps.why.band/download/update-keyboard-macos.sh | bash")
                        toastOnMain(
                            Env.strOr(
                                R.string.keyboard_toast_mac_update_copied,
                                "Copied macOS update command; paste and run it in Mac Terminal",
                            ),
                        )
                    }
                    FooterAction(Sym.OPEN_IN_NEW, stringResource(R.string.keyboard_entry_open_vps)) {
                        host.close()
                        val targetUrl = id.vpsUrl.ifBlank { CloudClipboardProtocol.DEFAULT_VPS_URL }
                        Env.launch(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
                    }
                    FooterAction(Sym.SETTINGS, stringResource(R.string.context_item_settings)) {
                        host.openItemSettings(item.id)
                    }
                }
            },
        ) {
            val desktopDevices = remember(devices, session?.target?.id) {
                menuTargetsFor(devices, session?.target?.id)
            }
            BentoSplitPane(
                leftWeight = 1.0f,
                rightWeight = 1.05f,
                left = {
                    if (session != null) {
                        BentoGroup(title = stringResource(R.string.keyboard_quick_type_label)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = quickTypeText,
                                    onValueChange = { quickTypeText = it },
                                    label = { Text(stringResource(R.string.keyboard_quick_type_label)) },
                                    placeholder = { Text(stringResource(R.string.keyboard_quick_type_placeholder)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                FilledTonalButton(
                                    enabled = quickTypeText.isNotEmpty(),
                                    onClick = {
                                        val toSend = quickTypeText
                                        quickTypeText = ""
                                        sendTextAsKeystrokes(toSend)
                                    },
                                ) {
                                    Text(stringResource(R.string.keyboard_btn_type_send))
                                }
                            }
                            MenuEntry(
                                icon = Sym.CONTENT_PASTE,
                                label = stringResource(R.string.keyboard_entry_type_clipboard),
                                sub = stringResource(R.string.keyboard_entry_type_clipboard_sub),
                            ) {
                                val clip = CloudClipboardItem.readLocalClipboard()
                                if (!clip.isNullOrEmpty()) {
                                    sendTextAsKeystrokes(clip)
                                } else {
                                    toastOnMain(Env.strOr(R.string.keyboard_toast_clipboard_empty, "No text in local clipboard to type"))
                                }
                            }
                        }
                    }

                    // Transport mode selector
                    BentoGroup(title = stringResource(R.string.keyboard_section_transport_mode)) {
                        val modeLabels = listOf(
                            stringResource(R.string.keyboard_mode_auto),
                            stringResource(R.string.keyboard_mode_tailscale),
                            stringResource(R.string.keyboard_mode_direct),
                            stringResource(R.string.keyboard_mode_relay),
                        )
                        val modeValues = listOf(
                            RemoteKeyboardProtocol.MODE_AUTO,
                            RemoteKeyboardProtocol.MODE_TAILSCALE,
                            RemoteKeyboardProtocol.MODE_DIRECT,
                            RemoteKeyboardProtocol.MODE_RELAY,
                        )
                        val currentModeIdx = modeValues.indexOf(transportMode).coerceAtLeast(0)
                        ModePillRow(
                            labels = modeLabels,
                            selected = currentModeIdx,
                        ) { idx ->
                            val chosen = modeValues[idx]
                            Store.updateItem(item.id) {
                                it.with("transportMode", chosen.takeIf { m -> m != RemoteKeyboardProtocol.MODE_AUTO })
                            }
                        }
                        if (errorMsg != null) {
                            MenuNote(errorMsg!!)
                        } else if (statusMsg != null) {
                            MenuNote(statusMsg!!)
                        }
                    }

                    SmartKeyboardMenuCard(item = item, devices = devices, host = host)
                },
                right = {
                    BentoGroup(title = stringResource(R.string.keyboard_section_targets, desktopDevices.size)) {
                        ScrollListPane(
                            isEmpty = desktopDevices.isEmpty(),
                            emptyText = stringResource(
                                if (id.isRegistered || bridgeReady) R.string.keyboard_note_no_online_devices
                                else R.string.keyboard_note_not_connected,
                            ),
                        ) {
                            itemsIndexed(items = desktopDevices, key = { idx, it -> "${it.id}:$idx" }) { _, dev ->
                                val assignedShortcut = deviceShortcutOf(item, dev.id)
                                val isSelected = selectedTarget?.id == dev.id
                                val isCurrentlyMapped = session?.target?.id == dev.id
                                val tsIp = dev.tailscaleIpCandidates().firstOrNull()
                                val lanIp = dev.lanIpv4Addresses.firstOrNull { !RemoteKeyboardProtocol.isTailscaleIpv4(it) }
                                val onlineTag = stringResource(
                                    if (dev.online) R.string.keyboard_device_online else R.string.keyboard_device_offline,
                                )
                                val shortcutTag = assignedShortcut?.let {
                                    stringResource(R.string.keyboard_device_shortcut_tag, it.format())
                                }
                                val readyTag = if (dev.keyboardActive) stringResource(R.string.keyboard_device_ready) else null
                                val tsTag = tsIp?.takeIf { it.isNotBlank() }?.let { "TS $it" }
                                val lanTag = when {
                                    !lanIp.isNullOrBlank() -> "LAN $lanIp"
                                    dev.sourceIp.isNotBlank() && tsIp.isNullOrBlank() -> dev.sourceIp
                                    else -> null
                                }
                                val statusTag = listOfNotNull(
                                    dev.platformLabel,
                                    shortcutTag,
                                    onlineTag,
                                    readyTag,
                                    tsTag,
                                    lanTag,
                                ).joinToString(" · ")
                                MenuEntry(
                                    icon = if (isCurrentlyMapped) Sym.BOLT else if (isSelected) Sym.CHECK else Sym.DESKTOP_WINDOWS,
                                    label = dev.displayTitle,
                                    sub = statusTag,
                                    detail = stringResource(
                                        when {
                                            isCurrentlyMapped -> R.string.keyboard_device_detail_mapping
                                            isSelected -> R.string.keyboard_device_detail_selected
                                            else -> R.string.keyboard_device_detail_start
                                        },
                                    ),
                                ) {
                                    Store.updateItem(item.id) { it.with("targetDeviceId", dev.id) }
                                    if (isCurrentlyMapped) {
                                        stopMapping(
                                            reason = Env.strOr(
                                                R.string.keyboard_stop_device,
                                                "Stopped keyboard mapping to ${dev.displayTitle}",
                                                dev.displayTitle,
                                            ),
                                        )
                                    } else {
                                        host.close()
                                        startMapping(dev, item.with("targetDeviceId", dev.id))
                                    }
                                }
                            }
                        }
                    }
                },
            )
        }
    }

    @Composable
    private fun ActiveMappingBannerLeaf(active: ActiveSession, exitShortcut: CloudClipboardShortcut) {
        val grabActive by HardwareKbdGrab.activeState.collectAsState()
        val grabLabel = stringResource(R.string.hardware_kbd_grab_active)
        val statsText = stringResource(
            R.string.keyboard_banner_stats,
            active.sentKeyCount,
            active.ackedKeyCount,
        )
        val detail = buildString {
            append(shortChannelBadge(active))
            append(" · ")
            append(active.activeChannelLabel)
            if (grabActive) {
                append(" · ")
                append(grabLabel)
            }
            append(" · ")
            append(statsText)
            if (active.lastKeyLabel.isNotBlank()) {
                append(" (")
                append(active.lastKeyLabel)
                append(")")
            }
            append("\n")
            append(stringResource(R.string.keyboard_banner_exit_ways, exitShortcut.format()))
            if (!active.targetReceiverReady && !active.target.keyboardActive) {
                append(" · ")
                append(
                    stringResource(
                        if (active.target.isMac) R.string.keyboard_hint_mac_receiver
                        else R.string.keyboard_hint_win_receiver,
                    ),
                )
            }
        }
        InlineBanner(
            title = stringResource(R.string.keyboard_banner_active, active.target.displayTitle),
            subtitle = detail,
            tone = PopupTone.ACTIVE,
            icon = Sym.BOLT,
            action = {
                FilledTonalButton(
                    onClick = {
                        stopMapping(
                            reason = Env.strOr(
                                R.string.keyboard_stop_manual,
                                "Remote keyboard mapping stopped manually",
                            ),
                        )
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Text(stringResource(R.string.keyboard_btn_stop_mapping), fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { item, set ->
        ensureInitialized()
        val id by identityState.collectAsState()
        val bridgeInfo by bridgeIdentityState.collectAsState()
        val devices by devicesState.collectAsState()
        val loading by loadingDevicesState.collectAsState()
        val statusMsg by statusMessageState.collectAsState()
        val errorMsg by errorMessageState.collectAsState()

        val currentExitShortcut = exitShortcutOf(item)
        var recordingShortcut by remember { mutableStateOf(false) }
        val captureFocus = remember { FocusRequester() }

        var recordingDeviceId by remember { mutableStateOf<String?>(null) }
        val deviceFocusRequester = remember { FocusRequester() }

        LaunchedEffect(recordingShortcut) {
            if (recordingShortcut) {
                runCatching { captureFocus.requestFocus() }
            }
        }

        LaunchedEffect(recordingDeviceId) {
            if (recordingDeviceId != null) {
                runCatching { deviceFocusRequester.requestFocus() }
            }
        }

        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(stringResource(R.string.keyboard_opt_exit_shortcut_header), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(
                        width = if (recordingShortcut) 2.dp else 1.dp,
                        color = if (recordingShortcut) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .focusRequester(captureFocus)
                    .onFocusChanged { if (!it.isFocused) recordingShortcut = false }
                    .focusable()
                    .onPreviewKeyEvent { keyEvent ->
                        if (!recordingShortcut) return@onPreviewKeyEvent false
                        val native = keyEvent.nativeKeyEvent
                        if (native.action == KeyEvent.ACTION_DOWN) {
                            if (native.keyCode == KeyEvent.KEYCODE_ESCAPE &&
                                !native.isCtrlPressed && !native.isAltPressed && !native.isShiftPressed
                            ) {
                                recordingShortcut = false
                                return@onPreviewKeyEvent true
                            }
                            val captured = CloudClipboardShortcut.fromKeyEvent(native)
                            if (captured != null) {
                                set(item.with("exitShortcut", captured.serialize()))
                                recordingShortcut = false
                                return@onPreviewKeyEvent true
                            }
                        }
                        false
                    }
                    .clickable { recordingShortcut = !recordingShortcut }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (recordingShortcut) {
                            stringResource(R.string.keyboard_opt_exit_recording)
                        } else {
                            stringResource(R.string.keyboard_opt_exit_current, currentExitShortcut.format())
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (recordingShortcut) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.keyboard_opt_exit_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { recordingShortcut = !recordingShortcut }) {
                    Text(
                        stringResource(
                            if (recordingShortcut) R.string.keyboard_btn_cancel_record
                            else R.string.keyboard_btn_record_exit,
                        ),
                    )
                }
            }

            val presetLabels = RemoteKeyboardProtocol.EXIT_SHORTCUT_PRESETS.map { it.format() }
            val selectedPresetIndex = RemoteKeyboardProtocol.EXIT_SHORTCUT_PRESETS.indexOfFirst { it == currentExitShortcut }.takeIf { it >= 0 }
            ChipRow(
                labels = presetLabels,
                selected = selectedPresetIndex,
            ) { idx ->
                val chosen = RemoteKeyboardProtocol.EXIT_SHORTCUT_PRESETS[idx]
                set(item.with("exitShortcut", chosen.serialize().takeIf { it != RemoteKeyboardProtocol.DEFAULT_EXIT_SHORTCUT.serialize() }))
            }

            SwitchRow(
                label = stringResource(R.string.keyboard_opt_triple_esc),
                checked = item.optBool("tripleEscExit", true),
                help = stringResource(R.string.keyboard_opt_triple_esc_help),
            ) { enabled ->
                set(item.with("tripleEscExit", if (enabled) null else "false"))
            }

            if (HardwareController.snapshot.collectAsState().value.kbdGrabCli.isNotEmpty()) {
                SwitchRow(
                    label = stringResource(R.string.hardware_kbd_grab_title),
                    checked = isRootGrabEnabled(item),
                    help = stringResource(R.string.hardware_kbd_grab_help),
                ) { enabled ->
                    set(item.with("rootGrab", if (enabled) null else "false"))
                }
            }

            SwitchRow(
                label = stringResource(R.string.keyboard_opt_top_row_fn),
                checked = isTopRowAsFnEnabled(item),
                help = stringResource(R.string.keyboard_opt_top_row_fn_help),
            ) { enabled ->
                set(item.with("topRowAsFn", if (enabled) null else "false"))
            }

            SwitchRow(
                label = stringResource(R.string.keyboard_opt_click_to_stop),
                checked = item.optBool("clickToStop", true),
                help = stringResource(R.string.keyboard_opt_click_to_stop_help),
            ) { enabled ->
                set(item.with("clickToStop", if (enabled) null else "false"))
            }

            SwitchRow(
                label = stringResource(R.string.keyboard_opt_click_to_start),
                checked = item.optBool("clickToStart", false),
                help = stringResource(R.string.keyboard_opt_click_to_start_help),
            ) { enabled ->
                set(item.with("clickToStart", if (enabled) "true" else null))
            }

            SwitchRow(
                label = stringResource(R.string.keyboard_opt_show_active_text),
                checked = item.optBool("showActiveText", true),
                help = stringResource(R.string.keyboard_opt_show_active_text_help),
            ) { enabled ->
                set(item.with("showActiveText", if (enabled) null else "false"))
            }
        }

        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(stringResource(R.string.keyboard_opt_device_shortcuts_header), style = MaterialTheme.typography.labelLarge)
            Text(
                text = stringResource(R.string.keyboard_opt_device_shortcuts_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))

            val desktopList = shortcutEligibleTargetsFor(item, devices)
            if (desktopList.isNotEmpty()) {
                desktopList.forEach { dev ->
                    val isRecordingThis = recordingDeviceId == dev.id
                    val currentShortcut = deviceShortcutOf(item, dev.id)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(
                                width = if (isRecordingThis) 2.dp else 1.dp,
                                color = if (isRecordingThis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .then(
                                if (isRecordingThis) {
                                    Modifier
                                        .focusRequester(deviceFocusRequester)
                                        .onFocusChanged { if (!it.isFocused) recordingDeviceId = null }
                                        .focusable()
                                        .onPreviewKeyEvent { keyEvent ->
                                            val native = keyEvent.nativeKeyEvent
                                            if (native.action == KeyEvent.ACTION_DOWN) {
                                                if (native.keyCode == KeyEvent.KEYCODE_ESCAPE &&
                                                    !native.isCtrlPressed && !native.isAltPressed && !native.isShiftPressed
                                                ) {
                                                    recordingDeviceId = null
                                                    return@onPreviewKeyEvent true
                                                }
                                                val captured = CloudClipboardShortcut.fromKeyEvent(native)
                                                if (captured != null) {
                                                    set(item.with(deviceShortcutOptionKey(dev.id), captured.serialize()))
                                                    recordingDeviceId = null
                                                    return@onPreviewKeyEvent true
                                                }
                                            }
                                            false
                                        }
                                } else Modifier
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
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
                                    text = when {
                                        isRecordingThis -> stringResource(R.string.keyboard_opt_device_shortcut_recording)
                                        currentShortcut != null -> stringResource(
                                            R.string.keyboard_opt_device_shortcut_current,
                                            currentShortcut.format(),
                                        )
                                        else -> stringResource(R.string.keyboard_opt_device_shortcut_none)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isRecordingThis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = { recordingDeviceId = if (isRecordingThis) null else dev.id }) {
                                Text(
                                    stringResource(
                                        if (isRecordingThis) R.string.keyboard_btn_cancel
                                        else R.string.keyboard_btn_record_key,
                                    ),
                                )
                            }
                        }

                        // Preset chips row
                        val presetLabels = RemoteKeyboardProtocol.DEVICE_ACTIVATION_SHORTCUT_PRESETS.map { it.format() } +
                            listOf(stringResource(R.string.keyboard_btn_clear_shortcut))
                        val selectedIdx = RemoteKeyboardProtocol.DEVICE_ACTIVATION_SHORTCUT_PRESETS.indexOfFirst { it == currentShortcut }.takeIf { it >= 0 }
                        ChipRow(
                            labels = presetLabels,
                            selected = selectedIdx,
                        ) { idx ->
                            if (idx < RemoteKeyboardProtocol.DEVICE_ACTIVATION_SHORTCUT_PRESETS.size) {
                                val chosen = RemoteKeyboardProtocol.DEVICE_ACTIVATION_SHORTCUT_PRESETS[idx]
                                set(item.with(deviceShortcutOptionKey(dev.id), chosen.serialize()))
                            } else {
                                set(item.with(deviceShortcutOptionKey(dev.id), null))
                            }
                        }
                    }
                }
            } else {
                MenuNote(stringResource(R.string.keyboard_opt_no_devices_for_shortcuts))
            }
        }

        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(stringResource(R.string.keyboard_opt_direct_header), style = MaterialTheme.typography.labelLarge)
            var directAddressInput by remember(item.options["directAddress"]) {
                mutableStateOf(item.opt("directAddress", ""))
            }
            TextRow(
                label = stringResource(R.string.keyboard_opt_direct_label),
                value = directAddressInput,
                placeholder = stringResource(R.string.keyboard_opt_direct_placeholder),
                help = stringResource(R.string.keyboard_opt_direct_help),
            ) { next ->
                directAddressInput = next
                set(item.with("directAddress", next.trim().takeIf { it.isNotEmpty() }))
            }
        }

        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            val receiveEnabled by RemoteKeyboardReceiver.receiveEnabledState.collectAsState()
            val receiveStatus by RemoteKeyboardReceiver.statusState.collectAsState()
            val lastReceived by RemoteKeyboardReceiver.lastEventSummaryState.collectAsState()
            Text(stringResource(R.string.keyboard_opt_receive_header), style = MaterialTheme.typography.labelLarge)
            SwitchRow(
                label = stringResource(R.string.keyboard_opt_receive_enable),
                checked = receiveEnabled,
                help = stringResource(R.string.keyboard_opt_receive_enable_help),
            ) { enabled ->
                RemoteKeyboardReceiver.setReceiveEnabled(enabled)
            }
            InfoRow(
                label = stringResource(R.string.keyboard_opt_receive_status),
                value = RemoteKeyboardReceiver.statusLabel(receiveStatus),
                valueColor = when (receiveStatus) {
                    ReceiveStatus.RECEIVING -> MaterialTheme.colorScheme.primary
                    ReceiveStatus.ERROR -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (!lastReceived.isNullOrBlank()) {
                InfoRow(
                    label = stringResource(R.string.keyboard_opt_receive_last),
                    value = lastReceived!!,
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(stringResource(R.string.keyboard_opt_cloud_header), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            val bridgeReady = bridgeInfo?.identityReady == true
            val localLabel = stringResource(R.string.keyboard_local_device)
            InfoRow(
                label = stringResource(R.string.keyboard_opt_vps_status),
                value = when {
                    id.isRegistered -> stringResource(
                        R.string.keyboard_opt_vps_registered,
                        id.displayName.ifBlank { localLabel },
                    )
                    bridgeReady -> stringResource(
                        R.string.keyboard_desc_vm_bridge_connected,
                        bridgeInfo?.selfDisplayName?.ifBlank { "googlebook" } ?: "googlebook",
                    )
                    else -> stringResource(R.string.keyboard_recv_status_unregistered)
                },
                valueColor = if (id.isRegistered || bridgeReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            InfoRow(
                label = stringResource(R.string.keyboard_opt_mappable_devices),
                value = stringResource(
                    R.string.keyboard_opt_mappable_count,
                    devices.count { it.isKeyboardMenuVisible },
                ),
            )
            if (errorMsg != null) {
                Text(
                    text = errorMsg!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            } else if (statusMsg != null) {
                Text(
                    text = statusMsg!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    enabled = !loading,
                    onClick = { refreshDevices(quiet = false) },
                ) {
                    Text(stringResource(R.string.keyboard_btn_refresh_devices))
                }
            }
        }

        SmartKeyboardOptionsSection(item = item, devices = devices, set = set)
    }

    override fun debug(args: List<String>): String? {
        ensureInitialized()
        return when (args.firstOrNull()) {
            null -> "registered=${identityState.value.isRegistered} devices=${devicesState.value.size} active=${activeSessionState.value != null}"
            "sync" -> {
                refreshDevices(quiet = false)
                "syncing remote devices"
            }
            "stop" -> {
                stopMapping(reason = "stopped via debug")
                "stopped remote keyboard mapping"
            }
            "stage" -> {
                val sample = listOf(
                    RemoteDeviceSummary(
                        id = "dev-win-1",
                        name = "Workstation-Win11",
                        hostname = "WORKSTATION",
                        platform = "windows",
                        os = "windows",
                        online = true,
                        keyboardActive = true,
                    ),
                    RemoteDeviceSummary(
                        id = "dev-mac-1",
                        name = "Mac-mini",
                        hostname = "Mac-mini.local",
                        platform = "darwin",
                        os = "darwin",
                        online = true,
                        keyboardActive = true,
                    ),
                )
                devicesState.value = sample
                Ticker.refresh(type)
                "staged 2 remote computers"
            }
            else -> null
        }
    }
}
