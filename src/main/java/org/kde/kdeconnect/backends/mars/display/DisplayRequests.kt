package org.kde.kdeconnect.backends.mars.display

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.annotation.MainThread
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import org.kde.kdeconnect.backends.mars.Laptop
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect_tp.R

object DisplayRequests {
    private const val TAG = "MarsLink/Display"
    private const val NOTIFICATION_TAG = "mars-link display"
    private const val NOTIFICATION_ID = 1
    private const val NOT_NOW = "com.marslinux.link.DISPLAY_NOT_NOW"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    const val EXTRA_LAPTOP = "com.marslinux.link.LAPTOP"

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var laptops: List<Laptop> = emptyList()
    private var viewer: DisplayActivity? = null

    fun onPacket(context: Context, laptop: String, type: String) {
        val app = context.applicationContext
        main.post {
            when (type) {
                DisplayPackets.START -> started(app, laptop)
                DisplayPackets.STOP -> stopped(app, laptop)
            }
        }
    }

    fun laptopsChanged(now: List<Laptop>) {
        laptops = now
        main.post { viewer?.let { it.linkChanged(linked(it.laptop)) } }
    }

    fun linked(laptop: String) = laptops.any { it.key == laptop && it.linked }

    @MainThread
    fun opened(viewer: DisplayActivity) {
        this.viewer = viewer
        cancel(viewer, viewer.laptop)
    }

    @MainThread
    fun closed(viewer: DisplayActivity) {
        if (this.viewer === viewer) this.viewer = null
    }

    fun viewerIntent(context: Context, laptop: String): Intent =
        Intent(context, DisplayActivity::class.java)
            .putExtra(EXTRA_LAPTOP, laptop)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    @MainThread
    private fun started(context: Context, laptop: String) {
        val open = viewer
        if (open != null && open.laptop == laptop) {
            open.restart()
            return
        }
        ask(context, laptop)
        if (open == null && mayStartNow(context)) {
            runCatching { context.startActivity(viewerIntent(context, laptop)) }
                .onFailure { Log.w(TAG, "couldn't open the viewer directly", it) }
        }
    }

    @MainThread
    private fun stopped(context: Context, laptop: String) {
        cancel(context, laptop)
        viewer?.takeIf { it.laptop == laptop }?.closeByLaptop()
    }

    private fun ask(context: Context, laptop: String) {
        val name = laptops.firstOrNull { it.key == laptop }?.name ?: laptop
        val code = laptop.hashCode()
        val show = PendingIntent.getActivity(context, code, viewerIntent(context, laptop), FLAGS)
        val notNow = Intent(context, DisplayRequestReceiver::class.java).setAction(NOT_NOW).putExtra(EXTRA_LAPTOP, laptop)
        val dismiss = PendingIntent.getBroadcast(context, code, notNow, FLAGS)
        val hidden = NotificationCompat.Builder(context, NotificationHelper.Channels.DISPLAY)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.mars_display_ask_hidden))
            .build()
        val notification = NotificationCompat.Builder(context, NotificationHelper.Channels.DISPLAY)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.mars_display_ask, name))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .setContentIntent(show)
            .setDeleteIntent(dismiss)
            .addAction(0, context.getString(R.string.mars_display_show), show)
            .addAction(0, context.getString(R.string.mars_display_not_now), dismiss)
            .build()
        runCatching { context.getSystemService<NotificationManager>()?.notify(NOTIFICATION_TAG + laptop, NOTIFICATION_ID, notification) }
            .onFailure { Log.w(TAG, "couldn't post the display request", it) }
    }

    private fun cancel(context: Context, laptop: String) {
        context.getSystemService<NotificationManager>()?.cancel(NOTIFICATION_TAG + laptop, NOTIFICATION_ID)
    }

    private fun mayStartNow(context: Context): Boolean {
        val awake = context.getSystemService<PowerManager>()?.isInteractive == true
        val unlocked = context.getSystemService<KeyguardManager>()?.isKeyguardLocked == false
        return awake && unlocked && visible()
    }

    private fun visible(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND ||
            state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
    }

    class DisplayRequestReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != NOT_NOW) return
            val laptop = intent.getStringExtra(EXTRA_LAPTOP) ?: return
            cancel(context, laptop)
            DisplayPackets.send(laptop, DisplayPackets.ENDED)
        }
    }
}
