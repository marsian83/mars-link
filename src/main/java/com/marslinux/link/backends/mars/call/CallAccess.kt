package com.marslinux.link.backends.mars.call

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.telecom.TelecomManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import com.marslinux.link.R
import com.marslinux.link.backends.mars.Core
import com.marslinux.link.helpers.NotificationHelper

object CallAccess {
    private const val TAG = "MarsLink/Calls"
    private const val NOTIFICATION_TAG = "mars-link calls"
    private const val NOTIFICATION_ID = 1
    private const val ASK_TIMEOUT_MS = 120_000L
    private const val THE_LAPTOP = "the laptop"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    const val PERMISSION = Manifest.permission.ANSWER_PHONE_CALLS

    fun allowed(context: Context): Boolean = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun answer(context: Context): Boolean {
        if (context.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return false
        val telecom = context.getSystemService<TelecomManager>() ?: return false
        return runCatching {
            @Suppress("DEPRECATION")
            telecom.acceptRingingCall()
        }.onFailure { Log.w(TAG, "the phone call could not be answered", it) }.isSuccess
    }

    fun endCall(context: Context): Boolean {
        if (context.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return false
        val telecom = context.getSystemService<TelecomManager>() ?: return false
        return runCatching {
            @Suppress("DEPRECATION")
            telecom.endCall()
        }.onFailure { Log.w(TAG, "the phone call could not be ended", it) }.getOrDefault(false)
    }

    fun ask(context: Context, laptop: String) {
        val name = runCatching { Core.laptops().firstOrNull { it.key == laptop }?.name }.getOrNull() ?: THE_LAPTOP
        val open = Intent(context, AllowCallsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val allow = PendingIntent.getActivity(context, NOTIFICATION_ID, open, FLAGS)
        val notification = NotificationCompat.Builder(context, NotificationHelper.Channels.SOUND)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.mars_calls_ask, name))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(allow)
            .setAutoCancel(true)
            .setTimeoutAfter(ASK_TIMEOUT_MS)
            .addAction(0, context.getString(R.string.mars_sound_allow), allow)
            .build()
        runCatching { context.getSystemService<NotificationManager>()?.notify(NOTIFICATION_TAG, NOTIFICATION_ID, notification) }
            .onFailure { Log.w(TAG, "couldn't post the phone calls request", it) }
    }

    fun cancel(context: Context) {
        context.getSystemService<NotificationManager>()?.cancel(NOTIFICATION_TAG, NOTIFICATION_ID)
    }
}

class AllowCallsActivity : ComponentActivity() {
    private val request = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !shouldShowRequestPermissionRationale(CallAccess.PERMISSION)) openAppSettings()
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CallAccess.cancel(this)
        if (CallAccess.allowed(this)) {
            finish()
        } else if (savedInstanceState == null) {
            request.launch(CallAccess.PERMISSION)
        }
    }

    private fun openAppSettings() {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(details) }
    }
}
