package org.kde.kdeconnect.backends.mars.sound

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import androidx.core.content.getSystemService

object SoundLock {
    private const val TAG = "MarsLink/Sound"
    private const val LOCK_TAG = "mars-link sound"

    private val holders = HashSet<String>()
    private var locks: List<WifiManager.WifiLock> = emptyList()
    private var wifi: WifiManager? = null

    @Synchronized
    fun init(context: Context) {
        wifi = context.applicationContext.getSystemService()
    }

    @Synchronized
    @Suppress("DEPRECATION")
    fun hold(holder: String) {
        if (!holders.add(holder) || locks.isNotEmpty()) return
        val manager = wifi ?: return
        locks = listOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WifiManager.WIFI_MODE_FULL_HIGH_PERF).map { mode ->
            manager.createWifiLock(mode, LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        Log.i(TAG, "holding the Wi-Fi locks")
    }

    @Synchronized
    fun release(holder: String) {
        if (!holders.remove(holder) || holders.isNotEmpty()) return
        locks.forEach(WifiManager.WifiLock::release)
        locks = emptyList()
    }
}
