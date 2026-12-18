package com.meridian11.books.bentobar.gesture

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.Glyphs
import com.meridian11.books.bentobar.items.Notify
import com.meridian11.books.bentobar.ui.MainActivity
import com.meridian11.books.bentobar.util.Sym

/**
 * After device reboot, non-root Shizuku requires re-activation via ADB or wireless debugging unless
 * root/boot script started it. If the user had 4-finger gestures enabled and Shizuku is not yet
 * running, prompt them gently via a standard BentoBar alert notification.
 */
class GestureBootReceiver : BroadcastReceiver() {
    companion object {
        private const val ID_GESTURE_BOOT = 9011
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        Env.init(context)
        if (!GestureController.config.value.enabled) return

        GestureController.refreshShizuku()
        val st = GestureController.status.value
        if (st.shizukuRunning) return
        if (!Notify.allowed(context)) return

        Notify.channels(context)
        val launchIntent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            ?: Intent(context, MainActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

        val pi = PendingIntent.getActivity(
            context,
            ID_GESTURE_BOOT,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val notification = Notification.Builder(context, Notify.ALERTS)
            .setSmallIcon(Glyphs.icon(Sym.TRACKPAD_INPUT))
            .setContentTitle(context.getString(R.string.gesture_boot_notif_title))
            .setContentText(context.getString(R.string.gesture_boot_notif_body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        context.getSystemService(NotificationManager::class.java)?.notify(ID_GESTURE_BOOT, notification)
    }
}
