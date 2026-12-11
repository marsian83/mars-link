package org.kde.kdeconnect.backends.mars

import android.Manifest
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.getSystemService
import org.kde.kdeconnect.helpers.ThreadHelper

object Presence {
    private const val JOIN_AGAIN_AFTER_MS = 10_000L
    private const val FRESH_SCAN_MS = 5 * 60_000L
    private const val RETRY_FIRST_MS = 30_000L
    private const val RETRY_LONGEST_MS = 10 * 60_000L
    private const val SIGHTING_LOG_MS = 60_000L
    private const val GATE_SLACK_MS = 1_000L
    private const val SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES = 5
    private const val SCAN_FAILED_SCANNING_TOO_FREQUENTLY = 6

    private var lastJoinAt = 0L
    private var lastSightingLogAt = 0L
    private var startedAt = 0L
    private var retryMs = RETRY_FIRST_MS
    private var eagerUntil = 0L
    private var watching: Set<String>? = null
    private var wanted: List<Laptop> = emptyList()
    private var app: Context? = null
    private val main = Handler(Looper.getMainLooper())
    @Volatile
    private var retryAt = 0L
    private val retry = Runnable {
        retryAt = 0L
        ThreadHelper.runOnNewThread { restart("retry") }
    }

    private val calmDown = Runnable { ThreadHelper.runOnNewThread { restart("look over") } }

    private val power = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> ThreadHelper.runOnNewThread { screenOn() }
                WifiManager.WIFI_STATE_CHANGED_ACTION -> ThreadHelper.runOnNewThread { wifiChanged() }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) != BluetoothAdapter.STATE_ON) return
                    ThreadHelper.runOnNewThread { restart("Bluetooth on") }
                }
            }
        }
    }

    @Synchronized
    fun watch(context: Context, laptops: List<Laptop>) {
        follow(context)
        wanted = laptops
        DirectGroup.follow(laptops)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) return
        val presences = laptops.filter(::lookedFor).map(Laptop::presence).toSet()
        if (presences == watching) return
        val scanner = context.getSystemService<BluetoothManager>()?.adapter?.bluetoothLeScanner ?: return
        val sightings = sightings(context)
        if (presences.isEmpty()) {
            runCatching { scanner.stopScan(sightings) }
            if (!watching.isNullOrEmpty()) LinkLog.add("scan", "stopped")
            watching = presences
            cancelRetry()
            return
        }
        if (!ScanGate.tryStart()) {
            later(ScanGate.waitBefore() + GATE_SLACK_MS, "scan start limit")
            return
        }
        watching = null
        runCatching { scanner.stopScan(sightings) }
        val filters = presences.map { ScanFilter.Builder().setServiceUuid(ParcelUuid.fromString(it)).build() }
        val settings = ScanSettings.Builder()
            .setScanMode(if (SystemClock.elapsedRealtime() < eagerUntil) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_LOW_POWER)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()
        val status = runCatching { scanner.startScan(filters, settings, sightings) }.getOrDefault(-1)
        startedAt = SystemClock.elapsedRealtime()
        if (status == 0) {
            watching = presences
            cancelRetry()
        } else {
            later(retryMs, "start failed")
        }
        LinkLog.add("scan", "watching for ${filters.size} laptop(s): ${if (status == 0) "started" else "failed $status"}")
    }

    @Synchronized
    fun failed(code: Int) {
        LinkLog.add("scan", "failed: ${failure(code)}")
        if (code == ScanCallback.SCAN_FAILED_ALREADY_STARTED) return
        watching = null
        later(retryMs, "scan failed")
        retryMs = (retryMs * 2).coerceAtMost(RETRY_LONGEST_MS)
    }

    @Synchronized
    fun lookNow() {
        retryMs = RETRY_FIRST_MS
        lastJoinAt = 0L
        eagerUntil = SystemClock.elapsedRealtime() + Reach.LOOK_MS
        main.removeCallbacks(calmDown)
        main.postDelayed(calmDown, Reach.LOOK_MS)
        restart("look again")
    }

    fun hotspotChanged() = wifiChanged()

    @Synchronized
    private fun wifiChanged() {
        DirectGroup.wifiChanged()
        app?.let { watch(it, wanted) }
    }

    @Synchronized
    private fun screenOn() {
        if (watching.isNullOrEmpty()) return
        if (SystemClock.elapsedRealtime() - startedAt < FRESH_SCAN_MS) return
        restart("screen on")
    }

    @Synchronized
    private fun restart(why: String) {
        val context = app ?: return
        if (wanted.none(::lookedFor)) return
        LinkLog.add("scan", "restarting: $why")
        watching = null
        watch(context, wanted)
    }

    private fun later(ms: Long, why: String) {
        val at = SystemClock.elapsedRealtime() + ms
        if (retryAt in (SystemClock.elapsedRealtime() + 1)..at) return
        retryAt = at
        main.removeCallbacks(retry)
        main.postDelayed(retry, ms)
        LinkLog.add("scan", "trying again in ${ms / 1000} s: $why")
    }

    private fun cancelRetry() {
        retryAt = 0L
        main.removeCallbacks(retry)
    }

    private fun failure(code: Int) = when (code) {
        ScanCallback.SCAN_FAILED_ALREADY_STARTED -> "already started"
        ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "registration failed"
        ScanCallback.SCAN_FAILED_INTERNAL_ERROR -> "internal error"
        ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED -> "unsupported"
        SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES -> "out of hardware resources"
        SCAN_FAILED_SCANNING_TOO_FREQUENTLY -> "scanning too frequently"
        else -> "code $code"
    }

    private fun follow(context: Context) {
        if (app != null) return
        val applicationContext = context.applicationContext
        app = applicationContext
        Hotspot.start(applicationContext)
        val events = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(applicationContext, power, events, ContextCompat.RECEIVER_EXPORTED)
    }

    private fun lookedFor(laptop: Laptop) = !laptop.onNetwork && (!laptop.linked || (laptop.group != null && DirectGroup.reachable()))

    @Synchronized
    @WorkerThread
    fun seen(sightings: Map<String, BluetoothDevice>) {
        val now = SystemClock.elapsedRealtime()
        retryMs = RETRY_FIRST_MS
        if (now - lastJoinAt < JOIN_AGAIN_AFTER_MS) return
        val nearby = Core.laptops().firstOrNull { it.presence in sightings && lookedFor(it) } ?: return
        lastJoinAt = now
        if (now - lastSightingLogAt >= SIGHTING_LOG_MS) {
            lastSightingLogAt = now
            LinkLog.add("scan", "marker seen")
        }
        if (DirectGroup.reachable()) nearby.group?.let(DirectGroup::join)
        val context = app ?: return
        if (!nearby.linked) BluetoothChannel.link(context, nearby.key, nearby.presence, sightings[nearby.presence])
    }

    private fun sightings(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, LaptopSeenReceiver::class.java),
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class LaptopSeenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getIntExtra(BluetoothLeScanner.EXTRA_ERROR_CODE, 0)
        if (code != 0) {
            val pending = goAsync()
            ThreadHelper.runOnNewThread {
                try {
                    Reach.start(context)
                    Presence.failed(code)
                } finally {
                    pending.finish()
                }
            }
            return
        }
        val results = IntentCompat.getParcelableArrayListExtra(intent, BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, ScanResult::class.java)
            ?: return
        val sightings = results
            .flatMap { result -> result.scanRecord?.serviceUuids.orEmpty().map { it.toString() to result.device } }
            .toMap()
        val pending = goAsync()
        ThreadHelper.runOnNewThread {
            try {
                Reach.start(context)
                Presence.seen(sightings)
            } finally {
                pending.finish()
            }
        }
    }
}
