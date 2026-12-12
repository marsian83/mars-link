/*
 * SPDX-FileCopyrightText: 2017 Matthijs Tijink <matthijstijink@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link.plugins.mpris

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import com.marslinux.link.LinkApp

class MprisMediaNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Intent.ACTION_MEDIA_BUTTON == intent.action) {
            val mediaSession = MprisMediaSession.getMediaSession() ?: return
            mediaSession.controller.dispatchMediaButtonEvent(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java))
        } else {
            val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID)
            val plugin = LinkApp.getInstance().getDevice(deviceId)?.getPlugin<MprisPlugin>() ?: return
            val player = plugin.getPlayerStatus(intent.getStringExtra(EXTRA_MPRIS_PLAYER))
                ?: return

            when (intent.action) {
                ACTION_PLAY -> player.sendPlay()
                ACTION_PAUSE -> player.sendPause()
                ACTION_PREVIOUS -> player.sendPrevious()
                ACTION_NEXT -> player.sendNext()
                else -> Log.w(TAG, "Unknown action: ${intent.action}, ignore.")
            }
        }
    }

    companion object {
        const val TAG: String = "M.M.N.Receiver"

        const val ACTION_PLAY: String = "ACTION_PLAY"
        const val ACTION_PAUSE: String = "ACTION_PAUSE"
        const val ACTION_PREVIOUS: String = "ACTION_PREVIOUS"
        const val ACTION_NEXT: String = "ACTION_NEXT"

        const val EXTRA_DEVICE_ID: String = "deviceId"
        const val EXTRA_MPRIS_PLAYER: String = "player"
    }
}
