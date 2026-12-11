package org.kde.kdeconnect.backends.mars.notify

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat

class NotificationsListener : NotificationListenerService() {
    override fun onListenerConnected() {
        LaptopNotifications.listenerConnected(this)
    }

    override fun onListenerDisconnected() {
        LaptopNotifications.listenerGone(this)
    }

    override fun onNotificationPosted(posted: StatusBarNotification, rankings: RankingMap) {
        val ranking = Ranking().takeIf { rankings.getRanking(posted.key, it) }
        LaptopNotifications.posted(posted, ranking)
    }

    override fun onNotificationRemoved(removed: StatusBarNotification, rankings: RankingMap, reason: Int) {
        LaptopNotifications.removed(removed.key)
    }

    fun stop() {
        runCatching {
            requestRebind(component(this))
            requestUnbind()
        }
    }

    companion object {
        fun granted(context: Context): Boolean =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        fun component(context: Context) = ComponentName(context, NotificationsListener::class.java)

        fun rebind(context: Context) {
            if (granted(context)) runCatching { requestRebind(component(context)) }
        }
    }
}
