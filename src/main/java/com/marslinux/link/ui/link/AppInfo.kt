package com.marslinux.link.ui.link

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri

fun openAppInfo(context: Context) {
    val info = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(info) }
}
