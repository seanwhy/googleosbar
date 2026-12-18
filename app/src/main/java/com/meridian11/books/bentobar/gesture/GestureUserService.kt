package com.meridian11.books.bentobar.gesture

import android.content.Context
import android.hardware.input.InputManager
import android.os.IBinder
import android.os.RemoteCallbackList
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.annotation.Keep
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService running under shell UID (`uid=2000`).
 * Owns non-exclusive evdev polling and trigger backend inside `libgb_gesture.so`,
 * cleaning up virtual `/dev/uinput` keyboards deterministically on stop, `destroy()`,
 * or unexpected app process death (`IBinder.linkToDeath`).
 */
@Keep
class GestureUserService : IGestureDaemonService.Stub {

    @Suppress("unused")
    constructor()

    @Suppress("unused")
    constructor(context: Context) {
        appContext = context.applicationContext ?: context
    }

    private var appContext: Context? = null
    private val stateLock = Any()
    private val callbacks = RemoteCallbackList<IGestureCallback>()
    private val deathLinks = HashMap<IBinder, IBinder.DeathRecipient>()

    @Volatile private var daemonHandle: Long = 0L
    @Volatile private var currentConfig: GestureConfig = GestureConfig()
    @Volatile private var paused: Boolean = false
    @Volatile private var running: Boolean = false
    @Volatile private var lastDevicePath: String = ""
    @Volatile private var lastDeviceName: String = ""
    @Volatile private var lastError: String = ""

    private val nativeCallback = object : GestureNative.Callback {
        override fun onGesture(
            gestureType: Int,
            activeFingers: Int,
            dxMm: Float,
            dyMm: Float,
            timestampUs: Long,
        ) {
            val cfg = currentConfig
            if (cfg.backend == GestureBackend.INJECT && !paused) {
                val delta = GestureRules.desktopDeltaForGesture(gestureType, cfg.naturalDirection)
                if (delta != 0) {
                    injectDesktopKeyCombo(delta)
                }
            }
            broadcast { it.onGesture(gestureType, activeFingers, dxMm, dyMm, timestampUs) }
        }

        override fun onStatusChanged(
            running: Boolean,
            devicePath: String,
            deviceName: String,
            error: String,
        ) {
            this@GestureUserService.running = running
            this@GestureUserService.lastDevicePath = devicePath
            this@GestureUserService.lastDeviceName = deviceName
            this@GestureUserService.lastError = error
            broadcast { it.onStatusChanged(running, devicePath, deviceName, error) }
        }
    }

    override fun start(config: GestureConfig?, callback: IGestureCallback?) {
        val cfg = GestureRules.sanitized(config ?: GestureConfig())
        synchronized(stateLock) {
            if (callback != null) {
                callbacks.register(callback)
            }
            stopLocked()
            currentConfig = cfg
            if (!GestureNative.loaded) {
                lastError = "native_lib_not_loaded"
                broadcast { it.onStatusChanged(false, "", "", lastError) }
                return
            }
            val handle = GestureNative.nativeStartDaemon(
                cfg.devicePath,
                cfg.enabled,
                cfg.minSwipeMm,
                cfg.edgeMarginMm,
                cfg.axisLockRatio,
                cfg.armStableMs,
                cfg.dropGraceMs,
                cfg.naturalDirection,
                cfg.verticalEnabled,
                cfg.cooldownReleaseAll,
                cfg.backend.nativeId,
                nativeCallback,
            )
            daemonHandle = handle
            if (handle == 0L) {
                lastError = "daemon_alloc_failed"
                broadcast { it.onStatusChanged(false, "", "", lastError) }
            } else if (paused) {
                GestureNative.nativeSetPaused(handle, true)
            }
        }
    }

    override fun updateConfig(config: GestureConfig?) {
        val cfg = GestureRules.sanitized(config ?: return)
        synchronized(stateLock) {
            currentConfig = cfg
            val handle = daemonHandle
            if (handle != 0L && GestureNative.loaded) {
                GestureNative.nativeUpdateDaemonConfig(
                    handle,
                    cfg.enabled,
                    cfg.minSwipeMm,
                    cfg.edgeMarginMm,
                    cfg.axisLockRatio,
                    cfg.armStableMs,
                    cfg.dropGraceMs,
                    cfg.naturalDirection,
                    cfg.verticalEnabled,
                    cfg.cooldownReleaseAll,
                    cfg.backend.nativeId,
                )
            }
        }
    }

    override fun setPaused(paused: Boolean) {
        synchronized(stateLock) {
            this.paused = paused
            val handle = daemonHandle
            if (handle != 0L && GestureNative.loaded) {
                GestureNative.nativeSetPaused(handle, paused)
            }
        }
    }

    override fun stop() {
        synchronized(stateLock) {
            stopLocked()
        }
    }

    override fun destroy() {
        synchronized(stateLock) {
            stopLocked()
            deathLinks.forEach { (token, recipient) ->
                runCatching { token.unlinkToDeath(recipient, 0) }
            }
            deathLinks.clear()
            callbacks.kill()
        }
        exitProcess(0)
    }

    override fun triggerTest(gestureType: Int): Boolean {
        val cfg = currentConfig
        if (cfg.backend == GestureBackend.INJECT) {
            val delta = GestureRules.desktopDeltaForGesture(gestureType, cfg.naturalDirection)
            return if (delta != 0) injectDesktopKeyCombo(delta) else false
        }
        val handle = daemonHandle
        if (handle != 0L && GestureNative.loaded) {
            return GestureNative.nativeTriggerTest(handle, gestureType)
        }
        return false
    }

    override fun probeDevices(): String {
        if (!GestureNative.loaded) return "[]"
        return GestureNative.nativeProbeDevices()
    }

    override fun getStatus(): String {
        val handle = daemonHandle
        return if (handle != 0L && GestureNative.loaded) {
            GestureNative.nativeGetStatus(handle)
        } else {
            "{\"running\":$running,\"paused\":$paused,\"devicePath\":\"$lastDevicePath\",\"deviceName\":\"$lastDeviceName\",\"error\":\"$lastError\"}"
        }
    }

    override fun registerClientDeathToken(token: IBinder?) {
        if (token == null) return
        synchronized(stateLock) {
            if (deathLinks.containsKey(token)) return
            val recipient = IBinder.DeathRecipient {
                synchronized(stateLock) {
                    deathLinks.remove(token)
                    if (deathLinks.isEmpty()) {
                        stopLocked()
                    }
                }
            }
            runCatching {
                token.linkToDeath(recipient, 0)
                deathLinks[token] = recipient
            }
        }
    }

    private fun stopLocked() {
        val handle = daemonHandle
        daemonHandle = 0L
        running = false
        if (handle != 0L && GestureNative.loaded) {
            GestureNative.nativeStopDaemon(handle)
        }
        broadcast { it.onStatusChanged(false, lastDevicePath, lastDeviceName, "") }
    }

    private inline fun broadcast(call: (IGestureCallback) -> Unit) {
        synchronized(callbacks) {
            val count = callbacks.beginBroadcast()
            try {
                for (i in 0 until count) {
                    runCatching { call(callbacks.getBroadcastItem(i)) }
                }
            } finally {
                callbacks.finishBroadcast()
            }
        }
    }

    @android.annotation.SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun injectDesktopKeyCombo(delta: Int): Boolean {
        val im = appContext?.getSystemService(InputManager::class.java)
            ?: return false
        return runCatching {
            val method = InputManager::class.java.getMethod(
                "injectInputEvent",
                android.view.InputEvent::class.java,
                Int::class.javaPrimitiveType,
            )
            val asyncMode = 0 // INJECT_INPUT_EVENT_MODE_ASYNC
            val keyCode = if (delta > 0) KeyEvent.KEYCODE_RIGHT_BRACKET else KeyEvent.KEYCODE_LEFT_BRACKET
            val now = SystemClock.uptimeMillis()
            val meta = KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON or
                KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
            val down = KeyEvent(
                now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM,
                InputDevice.SOURCE_KEYBOARD,
            )
            val up = KeyEvent(
                now, now + 12, KeyEvent.ACTION_UP, keyCode, 0, meta,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM,
                InputDevice.SOURCE_KEYBOARD,
            )
            val r1 = method.invoke(im, down, asyncMode) as? Boolean ?: false
            val r2 = method.invoke(im, up, asyncMode) as? Boolean ?: false
            r1 && r2
        }.getOrDefault(false)
    }
}
