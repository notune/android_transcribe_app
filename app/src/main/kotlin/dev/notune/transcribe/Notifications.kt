package dev.notune.transcribe

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import dev.notune.transcribe.ui.MainActivity

object Notifications {
    const val DICTATION = 1
    const val FILE = 2
    const val SUBTITLES = 3
    private const val CHANNEL = "status"

    /** A button that starts a service. */
    class Action(val label: String, val service: Intent)

    fun build(
        context: Context,
        @DrawableRes icon: Int,
        title: String,
        text: String? = null,
        screen: String? = null,
        progress: Float? = null,
        ongoing: Boolean = true,
        urgent: Boolean = false,
        action: Action? = null,
    ): Notification {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) },
        )
        val open = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_SCREEN, screen)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(if (progress != null) NotificationCompat.CATEGORY_PROGRESS else NotificationCompat.CATEGORY_SERVICE)
            // Work that ends within seconds should not flash a notification.
            .setForegroundServiceBehavior(
                if (urgent) NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE else NotificationCompat.FOREGROUND_SERVICE_DEFERRED,
            )
            .setContentIntent(
                PendingIntent.getActivity(
                    context, screen.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .apply {
                if (progress != null) setProgress(1000, (progress * 1000).toInt(), progress < 0)
                if (action != null) {
                    val intent = PendingIntent.getService(
                        context, action.service.action.hashCode(), action.service, PendingIntent.FLAG_IMMUTABLE,
                    )
                    addAction(0, action.label, intent)
                }
            }
            .build()
    }
}

/**
 * Like ServiceCompat.startForeground, which drops types that it does not know,
 * such as media processing. [type] is 0 where Android has no type for it yet.
 */
fun Service.goToForeground(id: Int, notification: Notification, type: Int) =
    if (Build.VERSION.SDK_INT >= 29 && type != 0) startForeground(id, notification, type) else startForeground(id, notification)
