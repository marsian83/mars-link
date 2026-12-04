package org.kde.kdeconnect.backends.mars.clipboard

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.getSystemService

object CopyWatch {
    private const val DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"

    fun on(context: Context): Boolean {
        val ours = ComponentName(context, CopyWatchService::class.java)
        val enabled = context.getSystemService<AccessibilityManager>()
            ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .orEmpty()
        return enabled.any { it.resolveInfo?.serviceInfo?.let { info -> ComponentName(info.packageName, info.name) } == ours }
    }

    fun openSwitch(context: Context) {
        val ours = ComponentName(context, CopyWatchService::class.java).flattenToString()
        val details = Intent(DETAILS).putExtra(Intent.EXTRA_COMPONENT_NAME, ours).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val list = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(details) }.recoverCatching { context.startActivity(list) }
    }

    fun openAppInfo(context: Context) {
        val info = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(info) }
    }
}
