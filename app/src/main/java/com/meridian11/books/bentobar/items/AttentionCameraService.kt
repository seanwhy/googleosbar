package com.meridian11.books.bentobar.items

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.meridian11.books.bentobar.R

/**
 * Non-exported foreground service (`foregroundServiceType="camera"`) keeping Camera2 capture
 * active while the user works in other apps. Started only when the user explicitly starts
 * attention monitoring and stopped immediately when paused, hidden, locked, or removed.
 */
class AttentionCameraService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_FROM_NOTIFICATION -> {
                AttentionController.setUserEnabled(false)
                stopSelfCleanly()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopSelfCleanly()
                return START_NOT_STICKY
            }
            else -> {
                val statusText = intent?.getStringExtra(EXTRA_STATUS) ?: getString(R.string.attention_notif_title)
                val pauseIntent = PendingIntent.getService(
                    this,
                    0,
                    Intent(this, AttentionCameraService::class.java).setAction(ACTION_PAUSE_FROM_NOTIFICATION),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val notification = Notify.attentionNotification(this, statusText, pauseIntent)
                runCatching {
                    ServiceCompat.startForeground(
                        this,
                        Notify.ID_ATTENTION,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
                    )
                    onForegroundReady?.invoke()
                }.onFailure { e ->
                    Log.w(Env.TAG, "attention: startForeground failed: ${e.javaClass.simpleName}")
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }
    }

    private fun stopSelfCleanly() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.meridian11.books.bentobar.attention.START"
        const val ACTION_UPDATE = "com.meridian11.books.bentobar.attention.UPDATE"
        const val ACTION_STOP = "com.meridian11.books.bentobar.attention.STOP"
        const val ACTION_PAUSE_FROM_NOTIFICATION = "com.meridian11.books.bentobar.attention.PAUSE"
        const val EXTRA_STATUS = "status"

        @Volatile internal var onForegroundReady: (() -> Unit)? = null

        fun start(context: Context, statusText: String): Boolean = runCatching {
            val intent = Intent(context, AttentionCameraService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_STATUS, statusText)
            ContextCompat.startForegroundService(context, intent)
            true
        }.onFailure { e ->
            Log.w(Env.TAG, "attention: startForegroundService failed: ${e.javaClass.simpleName}")
        }.getOrDefault(false)

        fun update(context: Context, statusText: String) {
            runCatching {
                val intent = Intent(context, AttentionCameraService::class.java)
                    .setAction(ACTION_UPDATE)
                    .putExtra(EXTRA_STATUS, statusText)
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, AttentionCameraService::class.java))
            }
        }
    }
}
