package com.marslinux.link.backends.mars.notify

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.marslinux.link.backends.mars.call.LaptopCalls

class NotificationsListener : NotificationListenerService() {
    override fun onListenerConnected() {
        LaptopNotifications.listenerConnected(this)
        LaptopCalls.listenerConnected(this)
    }

    override fun onListenerDisconnected() {
        LaptopNotifications.listenerGone(this)
        LaptopCalls.listenerGone(this)
    }

    override fun onNotificationPosted(posted: StatusBarNotification, rankings: RankingMap) {
        val ranking = Ranking().takeIf { rankings.getRanking(posted.key, it) }
        LaptopNotifications.posted(posted, ranking)
        LaptopCalls.posted(posted, ranking)
    }

    override fun onNotificationRemoved(removed: StatusBarNotification, rankings: RankingMap, reason: Int) {
        LaptopNotifications.removed(removed.key)
        LaptopCalls.removed(removed.key)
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
