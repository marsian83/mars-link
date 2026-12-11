package com.marslinux.link.ui.link

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

fun openAppInfo(context: Context) {
    val info = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(info) }
}
