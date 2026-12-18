package com.meridian11.books.bentobar.gesture

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.meridian11.books.bentobar.BuildConfig
import com.meridian11.books.bentobar.data.Kept
import com.meridian11.books.bentobar.items.Background
import com.meridian11.books.bentobar.items.Env
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import java.util.concurrent.Executor

/**
 * Coordinates the 4-finger touchpad gesture takeover lifecycle on the app side:
 * - Stores user settings per Android user profile in `Kept.own("gesture")` (HSUM-safe, non-backed-up).
 * - Monitors Shizuku availability & permission without crashing in JVM/Robolectric tests.
 * - Binds [GestureUserService], registers an app process [IBinder] death token so unexpected termination
 *   tears down `/dev/uinput` immediately, and pauses recognition while screen is off or locked.
 */
object GestureController {
    private const val TAG = "BentoBarGesture"
    private const val CONFIG_KEY = "config"
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val SHIZUKU_PERMISSION_REQ = 4104

    private val _config = MutableStateFlow(GestureConfig())
    val config: StateFlow<GestureConfig> = _config.asStateFlow()

    private val _status = MutableStateFlow(GestureStatus())
    val status: StateFlow<GestureStatus> = _status.asStateFlow()

    @Volatile private var appContext: Context? = null
    @Volatile private var io: Executor = Executor { it.run() }
    @Volatile private var service: IGestureDaemonService? = null
    @Volatile private var bindingInFlight = false
    @Volatile private var receiverRegistered = false
    @Volatile private var shizukuListenersAdded = false
    @Volatile private var writing = false

    private val clientDeathToken = Binder()

    private val serviceArgs: Shizuku.UserServiceArgs?
        get() = appContext?.let { ctx ->
            Shizuku.UserServiceArgs(ComponentName(ctx, GestureUserService::class.java))
                .daemon(false)
                .processNameSuffix("gesture")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE)
        }

    private val aidlCallback = object : IGestureCallback.Stub() {
        override fun onGesture(
            gestureType: Int,
            activeFingers: Int,
            dxMm: Float,
            dyMm: Float,
            timestampUs: Long,
        ) {
            updateStatus {
                it.copy(
                    lastGesture = gestureType,
                    triggerCount = it.triggerCount + 1L,
                )
            }
        }

        override fun onStatusChanged(
            running: Boolean,
            devicePath: String?,
            deviceName: String?,
            error: String?,
        ) {
            updateStatus {
                it.copy(
                    daemonRunning = running,
                    devicePath = devicePath.orEmpty().ifEmpty { it.devicePath },
                    deviceName = deviceName.orEmpty().ifEmpty { it.deviceName },
                    error = error.orEmpty(),
                )
            }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            bindingInFlight = false
            val svc = IGestureDaemonService.Stub.asInterface(binder)
            service = svc
            updateStatus { it.copy(serviceBound = true, error = "") }
            io.execute {
                runCatching {
                    svc.registerClientDeathToken(clientDeathToken)
                    val cfg = _config.value
                    val devices = runCatching { svc.probeDevices() }.getOrDefault("[]")
                    updateStatus { it.copy(probedDevicesJson = devices) }
                    if (cfg.enabled) {
                        svc.start(cfg, aidlCallback)
                        svc.setPaused(isDevicePausedNow())
                    }
                }.onFailure { e ->
                    Log.w(TAG, "service connect sync failed: ${e.javaClass.simpleName}")
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bindingInFlight = false
            service = null
            updateStatus { it.copy(serviceBound = false, daemonRunning = false) }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshShizuku()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        bindingInFlight = false
        service = null
        updateStatus {
            it.copy(
                shizukuRunning = false,
                serviceBound = false,
                daemonRunning = false,
            )
        }
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { reqCode, grantResult ->
        if (reqCode == SHIZUKU_PERMISSION_REQ) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            updateStatus { it.copy(shizukuGranted = granted) }
            if (granted) {
                reconcile()
            }
        }
    }

    private val lockStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            syncDeviceLockState()
        }
    }

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        io = runCatching { Background.executor("gesture") }.getOrElse { Executor { it.run() } }

        loadConfigFromKept()
        registerSystemWatchers(app)
        refreshShizuku()
        syncDeviceLockState()
    }

    private fun loadConfigFromKept() {
        val entry = runCatching { Kept.own("gesture").read(CONFIG_KEY) }.getOrNull()
        if (entry != null) {
            _config.value = GestureRules.fromJson(entry.text)
        }
    }

    private fun registerSystemWatchers(app: Context) {
        if (!receiverRegistered) {
            receiverRegistered = true
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            runCatching {
                app.registerReceiver(lockStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            }
        }
        if (!shizukuListenersAdded) {
            shizukuListenersAdded = true
            runCatching {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionListener)
            }
        }
    }

    fun updateConfig(change: (GestureConfig) -> GestureConfig) {
        val next = GestureRules.sanitized(change(_config.value))
        if (next == _config.value) return
        _config.value = next
        saveConfigToKept()
        reconcile()
    }

    fun setEnabled(enabled: Boolean) {
        updateConfig { it.copy(enabled = enabled) }
    }

    fun setBackend(backend: GestureBackend) {
        updateConfig { it.copy(backend = backend) }
    }

    private fun saveConfigToKept() {
        val serialized = GestureRules.toJson(_config.value)
        synchronized(this) {
            if (!writing) {
                writing = true
                io.execute {
                    synchronized(this) {
                        writing = false
                        runCatching {
                            Kept.own("gesture").write(CONFIG_KEY, serialized, System.currentTimeMillis())
                        }
                    }
                }
            }
        }
    }

    fun refreshShizuku() {
        val app = appContext ?: return
        val installed = runCatching {
            app.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        }.getOrDefault(false)

        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = running && runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        updateStatus {
            it.copy(
                shizukuInstalled = installed,
                shizukuRunning = running,
                shizukuGranted = granted,
            )
        }
        reconcile()
    }

    fun requestShizukuPermission(): Boolean {
        return runCatching {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    refreshShizuku()
                } else {
                    Shizuku.requestPermission(SHIZUKU_PERMISSION_REQ)
                }
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun openShizukuApp(context: Context): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launch)
            true
        }.getOrDefault(false)
    }

    fun syncDeviceLockState() {
        val paused = isDevicePausedNow()
        updateStatus { it.copy(paused = paused) }
        val svc = service ?: return
        io.execute {
            runCatching { svc.setPaused(paused) }
        }
    }

    private fun isDevicePausedNow(): Boolean {
        val app = appContext ?: return false
        val pm = app.getSystemService(PowerManager::class.java)
        val km = app.getSystemService(KeyguardManager::class.java)
        val interactive = pm?.isInteractive ?: true
        val locked = km?.isKeyguardLocked ?: false
        return GestureRules.shouldPauseForDeviceState(interactive, locked)
    }

    fun reconcile() {
        val cfg = _config.value
        val st = _status.value
        val shouldRun = GestureRules.shouldRunDaemon(cfg, st.shizukuRunning, st.shizukuGranted)

        if (!shouldRun) {
            stopAndUnbind()
            return
        }

        val existing = service
        if (existing != null) {
            io.execute {
                runCatching {
                    existing.updateConfig(cfg)
                    if (!_status.value.daemonRunning) {
                        existing.start(cfg, aidlCallback)
                    }
                    existing.setPaused(isDevicePausedNow())
                }.onFailure {
                    Log.w(TAG, "reconcile update failed: ${it.javaClass.simpleName}")
                }
            }
            return
        }

        if (!bindingInFlight) {
            val args = serviceArgs ?: return
            bindingInFlight = true
            runCatching {
                Shizuku.bindUserService(args, serviceConnection)
            }.onFailure { e ->
                bindingInFlight = false
                updateStatus { it.copy(error = "bind_failed:${e.javaClass.simpleName}") }
            }
        }
    }

    private fun stopAndUnbind() {
        val current = service
        service = null
        bindingInFlight = false
        if (current != null) {
            io.execute {
                runCatching { current.stop() }
                val args = serviceArgs
                if (args != null && runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
                    runCatching { Shizuku.unbindUserService(args, serviceConnection, true) }
                }
            }
        }
        updateStatus { it.copy(serviceBound = false, daemonRunning = false) }
    }

    fun probeDevicesNow() {
        val svc = service ?: return
        io.execute {
            val json = runCatching { svc.probeDevices() }.getOrDefault("[]")
            updateStatus { it.copy(probedDevicesJson = json) }
        }
    }

    fun triggerTest(gestureType: Int, done: (Boolean) -> Unit = {}) {
        val svc = service
        if (svc == null) {
            done(false)
            return
        }
        io.execute {
            val ok = runCatching { svc.triggerTest(gestureType) }.getOrDefault(false)
            done(ok)
        }
    }

    fun onServiceStopping() {
        // Keep active during accessibility rebinds; death token cleans up if app process exits.
    }

    private inline fun updateStatus(change: (GestureStatus) -> GestureStatus) {
        _status.value = change(_status.value)
    }

    /** Test-only hooks for Compose UI and unit tests on JVM. */
    internal fun setStateForTest(config: GestureConfig, status: GestureStatus) {
        _config.value = GestureRules.sanitized(config)
        _status.value = status
    }
}
