package org.kde.kdeconnect.backends.mars.sound

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.backends.mars.camera.Camera
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect_tp.R

object SoundAccess {
    private const val TAG = "MarsLink/Sound"
    private const val NOTIFICATION_TAG = "mars-link sound"
    private const val ASK_TIMEOUT_MS = 120_000L
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    enum class Kind(val id: Int, @StringRes val title: Int) {
        Microphone(1, R.string.mars_sound_ask_microphone),
        Speaker(2, R.string.mars_sound_ask_speaker),
        Camera(3, R.string.mars_camera_ask),
    }

    @Volatile
    var hasWhileInUse = false
        private set

    fun watchActivities(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) = gainWhileInUse(activity)

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    fun gainWhileInUse(context: Context) {
        if (!BackgroundService.startWhileVisible(context)) return
        val first = !hasWhileInUse
        hasWhileInUse = true
        if (first) Log.i(TAG, "the service was restarted while an activity was visible")
        Sound.accessChanged()
        Camera.accessChanged()
    }

    fun lostWhileInUse() {
        hasWhileInUse = false
    }

    fun microphoneAllowed(context: Context) =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun foregroundTypes(context: Context): Int {
        val connected = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (!hasWhileInUse) return connected
        val microphone = if (microphoneAllowed(context)) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        val camera = if (Camera.allowed(context)) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
        return connected or microphone or camera
    }

    fun ask(context: Context, laptop: String, kind: Kind) {
        val open = Intent(context, AllowSoundActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val allow = PendingIntent.getActivity(context, kind.id, open, FLAGS)
        val notification = NotificationCompat.Builder(context, NotificationHelper.Channels.SOUND)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(kind.title, laptop))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(allow)
            .setAutoCancel(true)
            .setTimeoutAfter(ASK_TIMEOUT_MS)
            .addAction(0, context.getString(R.string.mars_sound_allow), allow)
            .build()
        runCatching { context.getSystemService<NotificationManager>()?.notify(NOTIFICATION_TAG, kind.id, notification) }
            .onFailure { Log.w(TAG, "couldn't post the sound request", it) }
    }

    fun cancel(context: Context, kind: Kind) {
        context.getSystemService<NotificationManager>()?.cancel(NOTIFICATION_TAG, kind.id)
    }

    fun cancelAll(context: Context) = Kind.entries.forEach { cancel(context, it) }
}

class AllowSoundActivity : Activity() {
    override fun onResume() {
        super.onResume()
        SoundAccess.gainWhileInUse(this)
        finish()
    }
}
