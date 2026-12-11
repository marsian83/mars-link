package org.kde.kdeconnect.backends.mars.info

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.backends.mars.Core
import org.kde.kdeconnect.backends.mars.packetText
import org.kde.kdeconnect.backends.mars.Laptop
import java.util.concurrent.Executors

object Info {
    private const val TAG = "MarsLink/Info"

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "mars-link device info") }
    private val linked = LinkedHashSet<String>()
    private val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    private var app: Context? = null
    private var registered = false
    private var battery: Battery? = null
    private var storage = Storage(0, 0)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            worker.execute { batteryChanged(intent) }
        }
    }

    fun linkOpened(context: Context, laptop: Laptop) = worker.execute {
        val app = app ?: context.applicationContext.also { app = it }
        linked.add(laptop.key)
        if (!registered) {
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }
        refresh(laptop.key)
    }

    fun linkEnded(key: String) = worker.execute {
        if (!linked.remove(key) || linked.isNotEmpty()) return@execute
        if (registered) {
            runCatching { app?.unregisterReceiver(receiver) }
            registered = false
        }
        battery = null
    }

    fun onPacket(key: String, packet: NetworkPacket) = worker.execute {
        if (packet.type == InfoPackets.ASK && key in linked) refresh(key)
    }

    private fun refresh(key: String) {
        storage = readStorage()
        val before = battery
        val now = app?.let { ContextCompat.registerReceiver(it, null, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }?.let(::readBattery)
        if (now != null) battery = now
        if (now != null && !now.sameAs(before)) linked.forEach(::send) else send(key)
    }

    private fun batteryChanged(intent: Intent) {
        if (!registered) return
        val now = readBattery(intent)
        if (now.sameAs(battery)) return
        battery = now
        linked.forEach(::send)
    }

    private fun readBattery(intent: Intent): Battery {
        val manager = app?.getSystemService<BatteryManager>()
        return Battery.from(
            level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
            scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
            plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
            chargeTimeMs = manager?.computeChargeTimeRemaining() ?: -1L,
            temperature = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Battery.NO_TEMPERATURE),
        )
    }

    private fun readStorage(): Storage =
        runCatching { StatFs(Environment.getDataDirectory().path).let { Storage(it.availableBytes, it.totalBytes) } }
            .getOrElse { storage }

    private fun send(key: String) {
        val battery = battery ?: return
        val snapshot = Snapshot(battery, storage, Build.MODEL, Build.VERSION.RELEASE, null)
        runCatching { Core.ask("send", "device" to key, "message" to packetText(InfoPackets.INFO, InfoPackets.body(snapshot), System.currentTimeMillis())) }
            .onFailure { Log.w(TAG, "couldn't send the device info", it) }
    }
}
