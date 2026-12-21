package com.marslinux.link.backends.mars.call

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.telecom.InCallService
import android.telecom.TelecomManager
import androidx.core.content.getSystemService

object PhoneCallApps {
    fun of(context: Context): Set<String> = buildSet {
        addAll(dialers(context))
        runCatching { holding(context.packageManager, Manifest.permission.MANAGE_OWN_CALLS) }.getOrNull().orEmpty()
            .mapTo(this) { it.packageName }
    }

    fun dialers(context: Context): Set<String> = buildSet {
        runCatching { context.getSystemService<TelecomManager>()?.defaultDialerPackage }.getOrNull()?.let(::add)
        runCatching { inCallScreens(context.packageManager) }.getOrNull().orEmpty()
            .mapNotNull { it.serviceInfo }
            .filter { it.permission == Manifest.permission.BIND_INCALL_SERVICE }
            .filter { it.metaData?.getBoolean(TelecomManager.METADATA_IN_CALL_SERVICE_UI) == true }
            .mapTo(this) { it.packageName }
    }

    private fun holding(packages: PackageManager, permission: String): List<PackageInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.getPackagesHoldingPermissions(arrayOf(permission), PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packages.getPackagesHoldingPermissions(arrayOf(permission), 0)
        }

    private fun inCallScreens(packages: PackageManager): List<ResolveInfo> {
        val intent = Intent(InCallService.SERVICE_INTERFACE)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            @Suppress("DEPRECATION")
            packages.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }
    }
}
