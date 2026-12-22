package com.marslinux.link.backends.mars

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import com.marslinux.link.backends.mars.NearbyPace.Sign
import com.marslinux.link.backends.mars.NearbyPace.Why
import com.marslinux.link.helpers.ThreadHelper
import java.util.concurrent.ConcurrentHashMap

@SuppressLint("MissingPermission")
object Nearby {
    private const val PREFERENCES = "mars_link_nearby"
    private const val ADDRESS_PREFIX = "address_"
    private const val PLACE_PREFIX = "place_"
    private const val AWAKE_AFTER_A_LOST_LINK_MS = 30_000L
    private const val SETTLE_MS = 2_000L
    private val LOST_LINK_TRIES_MS = listOf(SETTLE_MS, 8_000L, 20_000L)

    private var app: Context? = null
    private var linkedBefore: Set<String>? = null
    private var awake: PowerManager.WakeLock? = null
    private val pace = NearbyPace()
    private val connected = ConcurrentHashMap.newKeySet<String>()
    private val main = Handler(Looper.getMainLooper())

    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> ThreadHelper.runOnNewThread { reachAll(Why.WOKE) }
                BluetoothAdapter.ACTION_STATE_CHANGED ->
                    if (bluetoothWentOff(intent)) connected.clear()
                BluetoothDevice.ACTION_ACL_CONNECTED -> device(intent)?.let { device ->
                    connected.add(connection(device.address, transport(intent)))
                    ThreadHelper.runOnNewThread { reachAt(device.address) }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> device(intent)?.let { disconnected(it.address, transport(intent)) }
            }
        }
    }

    @Synchronized
    fun start(context: Context) {
        if (app != null) return
        val applicationContext = context.applicationContext
        app = applicationContext
        if (BluetoothChannel.permitted(applicationContext)) {
            applicationContext.getSystemService<BluetoothManager>()
                ?.getConnectedDevices(BluetoothProfile.GATT)
                .orEmpty()
                .forEach { connected.add(connection(it.address, BluetoothDevice.TRANSPORT_LE)) }
        }
        val wanted = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(applicationContext, events, wanted, ContextCompat.RECEIVER_EXPORTED)
    }

    fun learned(laptop: String, address: String) {
        val context = app ?: return
        val told = address.uppercase()
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (preferences.getString(ADDRESS_PREFIX + laptop, null) == told) return
        preferences.edit { putString(ADDRESS_PREFIX + laptop, told) }
    }

    @Synchronized
    @WorkerThread
    fun watch(laptops: List<Laptop>) {
        val context = app ?: return
        val known = laptops.map(Laptop::key).toSet()
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        preferences.all.keys
            .filter { name -> listOf(ADDRESS_PREFIX, PLACE_PREFIX).any { name.startsWith(it) && name.removePrefix(it) !in known } }
            .forEach { stale -> preferences.edit { remove(stale) } }
        pace.keepOnly(known)
        val linked = laptops.filter(Laptop::linked).map(Laptop::key).toSet()
        val place = if (linked.isEmpty()) null else NetworkPlace.wifi(context)
        if (place != null) {
            linked.filter { preferences.getString(PLACE_PREFIX + it, null) != place }
                .forEach { laptop -> preferences.edit { putString(PLACE_PREFIX + laptop, place) } }
        }
        val before = linkedBefore
        linkedBefore = linked
        if (before == null) {
            later(SETTLE_MS) { reachAll(Why.STARTED) }
            return
        }
        val lost = laptops.filter { it.key in before && !it.linked }
        if (lost.isEmpty()) return
        val lock = awake ?: context.getSystemService<PowerManager>()
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mars-link:nearby")
            ?.apply { setReferenceCounted(false) }
            ?.also { awake = it }
        lock?.acquire(AWAKE_AFTER_A_LOST_LINK_MS)
        lost.forEach { laptop ->
            LOST_LINK_TRIES_MS.forEach { wait -> later(wait) { reach(laptop.key, Why.LINK_LOST) } }
        }
    }

    fun joinedNetwork() = later(SETTLE_MS) { reachAll(Why.JOINED_NETWORK) }

    private fun later(ms: Long, work: () -> Unit) {
        main.postDelayed({ ThreadHelper.runOnNewThread(work) }, ms)
    }

    @WorkerThread
    private fun reachAll(why: Why) {
        unlinked().forEach { reach(it, why) }
    }

    @WorkerThread
    private fun reachAt(address: String) {
        unlinked().filter { address(it.key).equals(address, ignoreCase = true) }.forEach { reach(it, Why.CONNECTED) }
    }

    @WorkerThread
    private fun reach(laptop: String, why: Why) {
        unlinked().firstOrNull { it.key == laptop }?.let { reach(it, why) }
    }

    @WorkerThread
    private fun reach(laptop: Laptop, why: Why) {
        val context = app ?: return
        val address = address(laptop.key) ?: return
        if (!BluetoothChannel.permitted(context)) return
        val adapter = context.getSystemService<BluetoothManager>()?.adapter ?: return
        if (!adapter.isEnabled) return
        val sign = if (why == Why.WOKE) sign(context, laptop.key, address) else Sign.NONE
        if (!pace.due(laptop.key, SystemClock.elapsedRealtime(), why, sign)) return
        val device = device(adapter, address) ?: return
        if (BluetoothChannel.link(context, laptop.key, laptop.presence, device)) {
            LinkLog.add("nearby", "${why.words}: opening a Bluetooth link")
        }
        runCatching { Core.nearby(laptop.key) }.onFailure { LinkLog.add("nearby", "look failed: ${it.javaClass.simpleName}") }
    }

    @WorkerThread
    private fun unlinked(): List<Laptop> = runCatching { Core.laptops() }.getOrNull().orEmpty().filterNot(Laptop::linked)

    private fun address(laptop: String): String? =
        app?.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)?.getString(ADDRESS_PREFIX + laptop, null)

    private fun sign(context: Context, laptop: String, address: String): Sign = when {
        connected.any { it.startsWith("$address/") } -> Sign.BLUETOOTH
        lastLinkedOn(context, laptop)?.equals(NetworkPlace.wifi(context)) == true -> Sign.SAME_WIFI
        else -> Sign.NONE
    }

    private fun lastLinkedOn(context: Context, laptop: String): String? =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(PLACE_PREFIX + laptop, null)

    private fun bluetoothWentOff(intent: Intent): Boolean =
        intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) == BluetoothAdapter.STATE_OFF

    private fun disconnected(address: String, transport: Int) {
        if (transport == BluetoothDevice.TRANSPORT_AUTO) {
            connected.removeIf { it.startsWith("${address.uppercase()}/") }
        } else {
            connected.remove(connection(address, transport))
        }
    }

    private fun device(adapter: BluetoothAdapter, address: String): BluetoothDevice? =
        adapter.bondedDevices?.firstOrNull { it.address.equals(address, ignoreCase = true) }
            ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                adapter.getRemoteLeDevice(address, BluetoothDevice.ADDRESS_TYPE_PUBLIC)
            } else {
                adapter.getRemoteDevice(address)
            }

    private fun device(intent: Intent): BluetoothDevice? =
        IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)

    private fun transport(intent: Intent): Int =
        intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO)

    private fun connection(address: String, transport: Int): String = "${address.uppercase()}/$transport"
}
