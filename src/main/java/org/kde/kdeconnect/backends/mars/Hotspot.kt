package org.kde.kdeconnect.backends.mars

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import org.kde.kdeconnect.helpers.ThreadHelper

object Hotspot {
    private const val STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
    private const val EXTRA_STATE = "wifi_state"
    private const val ENABLING = 12
    private const val ENABLED = 13

    @Volatile
    var on = false
        private set
    private var started = false

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = read(intent)
    }

    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true
        val last = ContextCompat.registerReceiver(
            context.applicationContext,
            changes,
            IntentFilter(STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        last?.let(::read)
    }

    @Synchronized
    private fun read(intent: Intent) {
        val now = intent.getIntExtra(EXTRA_STATE, 0).let { it == ENABLING || it == ENABLED }
        if (now == on) return
        on = now
        LinkLog.add("p2p", if (now) "hotspot on; not joining the group" else "hotspot off")
        ThreadHelper.runOnNewThread { Presence.hotspotChanged() }
    }
}
