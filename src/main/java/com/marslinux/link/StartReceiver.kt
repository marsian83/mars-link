/*
 * SPDX-FileCopyrightText: 2014 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_BOOT_COMPLETED -> BackgroundService.start(context)
            Intent.ACTION_SCREEN_ON -> BackgroundService.forceRefreshConnections(context)
            else -> Log.i("MarsLink/Start", "Ignoring broadcast event: ${intent.action}")
        }
    }
}
