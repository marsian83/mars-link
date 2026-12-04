package org.kde.kdeconnect.backends.mars

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.backends.mars.camera.Camera
import org.kde.kdeconnect.backends.mars.sound.Sound
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect.backends.mars.clipboard.CopyWatch
import org.kde.kdeconnect.plugins.mpris.MprisMediaSession
import org.kde.kdeconnect.ui.link.HomeActivity
import org.kde.kdeconnect.ui.link.SendClipboardActivity
import org.kde.kdeconnect_tp.R

object LinkNotification {
    private const val OPEN = "org.kde.kdeconnect.FOREGROUND_NOTIFICATION"
    private const val SEND_CLIPBOARD = "org.kde.kdeconnect.FOREGROUND_NOTIFICATION_SEND_CLIPBOARD"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    @Volatile
    private var laptops: List<Laptop>? = null

    fun laptopsChanged(now: List<Laptop>) {
        if (now == laptops) return
        laptops = now
        BackgroundService.instance?.updateForegroundNotification()
    }

    fun build(context: Context): Notification =
        MprisMediaSession.instance.mediaNotification(context) ?: idle(context)

    private fun idle(context: Context): Notification {
        val known = laptops
        val linked = known.orEmpty().filter(Laptop::linked)
        val open = Intent(context, HomeActivity::class.java).setAction(OPEN)
        val summary = summary(context, known, linked)
        val active = Sound.lines(context) + Camera.lines(context)
        val notification = NotificationCompat.Builder(context, NotificationHelper.Channels.PERSISTENT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentText(active.firstOrNull() ?: summary)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, FLAGS))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (active.isNotEmpty()) {
            notification.setStyle(NotificationCompat.BigTextStyle().bigText((active + summary).joinToString("\n")))
        }
        if (linked.isNotEmpty() && !CopyWatch.on(context)) {
            val send = Intent(context, SendClipboardActivity::class.java)
                .setAction(SEND_CLIPBOARD)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            notification.addAction(0, context.getString(R.string.mars_send_clipboard), PendingIntent.getActivity(context, 0, send, FLAGS))
        }
        return notification.build()
    }

    private fun summary(context: Context, known: List<Laptop>?, linked: List<Laptop>): String {
        if (linked.isNotEmpty()) {
            val ways = linked.joinToString(", ") { laptop ->
                val way = when {
                    laptop.onCable -> R.string.mars_by_cable
                    laptop.onBluetooth -> R.string.mars_over_bluetooth
                    else -> R.string.mars_over_wifi
                }
                context.getString(way, laptop.name)
            }
            return context.getString(R.string.mars_linked_to, ways)
        }
        val only = known?.singleOrNull()
        return when {
            known?.isEmpty() == true -> context.getString(R.string.mars_none_paired)
            only != null -> context.getString(R.string.mars_not_nearby, only.name)
            else -> context.getString(R.string.mars_none_nearby)
        }
    }
}
