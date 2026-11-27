package org.kde.kdeconnect.backends.mars

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.WorkerThread
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect_tp.R
import java.net.URI

object OpenLink {
    const val PACKET = "mars.url.open"
    val INCOMING = setOf(PACKET)
    val OUTGOING = setOf(PACKET)

    private const val LONGEST = 8 * 1024
    private const val NOTIFICATION_TAG = "mars-link-url"
    private val SCHEMES = setOf("http", "https")
    private val WHITESPACE = Regex("\\s+")

    fun host(url: String?): String? {
        if (url == null || url.length > LONGEST || url.any { it.isWhitespace() || it.isISOControl() }) return null
        val parsed = runCatching { URI(url) }.getOrNull() ?: return null
        if (parsed.scheme?.lowercase() !in SCHEMES) return null
        val host = parsed.host ?: parsed.rawAuthority?.substringAfterLast('@')?.substringBefore(':')
        return host?.takeIf { it.isNotEmpty() }
    }

    fun webLinkIn(text: String): String? =
        text.trim().split(WHITESPACE).firstOrNull { host(it) != null }

    @WorkerThread
    fun openOn(laptop: String, url: String): Boolean =
        Core.tell(laptop, NetworkPacket(PACKET).apply { this["url"] = url })

    fun onPacket(context: Context, laptop: String, key: String, packet: NetworkPacket) {
        val url = packet.getStringOrNull("url")
        val host = host(url) ?: return
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val open = PendingIntent.getActivity(
            context,
            key.hashCode(),
            view,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, NotificationHelper.Channels.LINKS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.mars_link_open_from, laptop))
            .setContentText(host)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        context.getSystemService<NotificationManager>()?.notify(NOTIFICATION_TAG, key.hashCode(), notification)
    }
}
