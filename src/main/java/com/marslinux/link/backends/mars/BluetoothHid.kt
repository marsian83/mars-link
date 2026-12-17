package com.marslinux.link.backends.mars

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import org.json.JSONObject
import com.marslinux.link.NetworkPacket
import com.marslinux.link.helpers.ThreadHelper
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@SuppressLint("MissingPermission")
object BluetoothHid : InputManager.InputDeviceListener {
    const val HELLO = "mars.bluetooth"
    const val HERE = "mars.pointer.here"
    const val STATE = "mars.bluetooth.state"
    const val PAIR = "mars.bluetooth.pair"
    val INCOMING = setOf(HELLO, HERE)
    val OUTGOING = setOf(STATE, PAIR)

    private const val TAG = "MarsLink/BluetoothHid"
    private val LINK_SERVICE: UUID = UUID.fromString("04eb1902-c3fe-4e70-b6ca-5976138480ab")
    private val CLAIM: UUID = UUID.fromString("f5f2f305-76a9-444b-9f4c-ee8402271a83")
    private val TOKEN = Regex("[0-9a-fA-F]{32}")
    private const val BLUEZ_VENDOR = 0x1d6b
    private const val BLUEZ_PRODUCT = 0x0246
    private const val SCAN_LIMIT_MS = 30_000L
    private const val BOND_LIMIT_MS = 60_000L
    private const val HAND_OFF_LIMIT_MS = 10_000L
    private const val RELAX_AFTER_MS = 30_000L
    private const val PREFERENCES = "mars_bluetooth"
    private const val DECLINED_PREFIX = "declined_"
    private const val HEX = 16
    private const val PRESENCE_RESERVE = 2
    private const val GATE_SLACK_MS = 1_000L

    private class Peer(val key: String, val address: String, val alias: String, val token: ByteArray)

    private class Bonding(val key: String) {
        @Volatile
        var address: String? = null
    }

    private lateinit var app: Context
    private val peers = ConcurrentHashMap<String, Peer>()
    private val claimers = ConcurrentHashMap<String, Claimer>()
    private val told = ConcurrentHashMap<String, String>()
    private val relaxing = ConcurrentHashMap<String, Runnable>()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var bonding: Bonding? = null

    @Volatile
    private var scan: ScanCallback? = null

    @Synchronized
    fun start(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        val events = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_PAIRING_REQUEST)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(app, bonds, events, ContextCompat.RECEIVER_EXPORTED)
        app.getSystemService<InputManager>()?.registerInputDeviceListener(this, main)
        Core.listen { notice ->
            if (notice.optString("kind") == "devicesChanged") ThreadHelper.runOnNewThread { prune() }
        }
    }

    @WorkerThread
    fun onPacket(laptop: String, packet: NetworkPacket) {
        when (packet.type) {
            HELLO -> hello(laptop, packet)
            HERE -> here(laptop, packet.getBoolean("here", false))
        }
    }

    fun laptopAddresses(): Set<String> = peers.values.map { it.address }.filter(String::isNotEmpty).toSet()

    fun bondedAddress(laptop: String): String? =
        peers[laptop]?.takeIf { it.address.isNotEmpty() && permitted() }?.let { bonded(it)?.address }

    private fun permitted(): Boolean = listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        .all { ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED }

    private fun adapter() = app.getSystemService<BluetoothManager>()?.adapter

    @WorkerThread
    private fun hello(laptop: String, packet: NetworkPacket) {
        val token = packet.getString("token", "")
        val address = packet.getString("address", "").uppercase()
        if (!TOKEN.matches(token) || (address.isNotEmpty() && !BluetoothAdapter.checkBluetoothAddress(address))) {
            Log.w(TAG, "a Bluetooth greeting didn't make sense")
            return
        }
        val bytes = token.chunked(2).map { it.toInt(HEX).toByte() }.toByteArray()
        val peer = Peer(laptop, address, packet.getString("alias", ""), bytes)
        peers[laptop] = peer
        told.remove(laptop)
        if (!permitted() || peer.address.isEmpty()) {
            tellState(laptop)
            return
        }
        val ask = packet.getBoolean("ask", false)
        if (ask) forgetDeclined(laptop)
        val device = bonded(peer)
        when {
            device != null -> claim(peer, device)
            ask || !declined(laptop) -> bond(peer)
        }
        tellState(laptop)
    }

    private fun bonded(peer: Peer): BluetoothDevice? =
        adapter()?.bondedDevices?.firstOrNull { it.address.equals(peer.address, ignoreCase = true) }

    @WorkerThread
    private fun bondIfStillWanted(peer: Peer) {
        if (peers[peer.key] !== peer || bonded(peer) != null || declined(peer.key)) return
        bond(peer)
    }

    @WorkerThread
    private fun bond(peer: Peer) {
        val presence = Core.laptops().firstOrNull { it.key == peer.key }?.presence ?: return
        val scanner = adapter()?.bluetoothLeScanner ?: return
        if (bonding != null) return
        if (!ScanGate.tryStart(reserve = PRESENCE_RESERVE)) {
            val wait = ScanGate.waitBefore(PRESENCE_RESERVE) + GATE_SLACK_MS
            LinkLog.add("bluetooth", "bond scan waits ${wait / 1000} s: scan start limit")
            main.postDelayed({ ThreadHelper.runOnNewThread { bondIfStillWanted(peer) } }, wait)
            return
        }
        val asked = Bonding(peer.key)
        synchronized(this) {
            if (bonding != null) return
            bonding = asked
        }
        send(peer.key, PAIR, JSONObject())
        val found = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (!result.isConnectable || !foundAt(asked, result.device.address)) return
                stopScan()
                Log.i(TAG, "bonding with ${peer.alias} over LE")
                open(peer, result.device, auto = false)
            }

            override fun onScanFailed(errorCode: Int) {
                LinkLog.add("bluetooth", "bond scan failed: $errorCode")
                endBonding(asked, failed = true)
            }
        }
        scan = found
        main.postDelayed(Runnable { endBonding(asked, failed = true) }, asked, BOND_LIMIT_MS)
        main.postDelayed(Runnable { if (asked.address == null) endBonding(asked, failed = true) }, asked, SCAN_LIMIT_MS)
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid.fromString(presence)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val started = runCatching { scanner.startScan(listOf(filter), settings, found) }.isSuccess
        LinkLog.add("bluetooth", "bond scan ${if (started) "started" else "refused"}")
        if (!started) endBonding(asked, failed = true)
    }

    @Synchronized
    private fun foundAt(asked: Bonding, address: String): Boolean {
        if (bonding !== asked || asked.address != null) return false
        asked.address = address
        return true
    }

    private fun endBonding(asked: Bonding, failed: Boolean) {
        synchronized(this) {
            if (bonding !== asked) return
            bonding = null
        }
        main.removeCallbacksAndMessages(asked)
        stopScan()
        if (failed) claimers[asked.key]?.takeIf { !it.auto }?.let(::retire)
    }

    private fun stopScan() {
        val running = scan ?: return
        scan = null
        runCatching { adapter()?.bluetoothLeScanner?.stopScan(running) }
    }

    private val bonds = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                ?: return
            val asked = bonding ?: return
            if (!device.address.equals(asked.address, ignoreCase = true)) return
            when (intent.action) {
                BluetoothDevice.ACTION_PAIRING_REQUEST -> passkey(asked, intent)
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> bondChanged(asked, device, intent)
            }
        }
    }

    private fun passkey(asked: Bonding, intent: Intent) {
        val passkey = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, -1)
        if (passkey < 0) return
        ThreadHelper.runOnNewThread { send(asked.key, PAIR, JSONObject().put("passkey", passkey)) }
    }

    private fun bondChanged(asked: Bonding, device: BluetoothDevice, intent: Intent) {
        val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
        val before = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE)
        when {
            state == BluetoothDevice.BOND_BONDED -> {
                endBonding(asked, failed = false)
                Log.i(TAG, "bonded with the laptop")
                ThreadHelper.runOnNewThread {
                    peers[asked.key]?.let { settle(it, device) }
                    tellState(asked.key)
                }
            }
            state == BluetoothDevice.BOND_NONE && before == BluetoothDevice.BOND_BONDING -> {
                endBonding(asked, failed = true)
                Log.i(TAG, "the bond with the laptop was declined or failed")
                app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putBoolean(DECLINED_PREFIX + asked.key, true) }
                ThreadHelper.runOnNewThread { tellState(asked.key) }
            }
        }
    }

    private fun declined(laptop: String) =
        app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(DECLINED_PREFIX + laptop, false)

    private fun forgetDeclined(laptop: String) {
        app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { remove(DECLINED_PREFIX + laptop) }
    }

    @WorkerThread
    private fun prune() {
        val known = runCatching { Core.laptops().map(Laptop::key).toSet() }.getOrNull() ?: return
        (peers.keys + claimers.keys + told.keys + relaxing.keys).filter { it !in known }.forEach(::forget)
    }

    private fun forget(laptop: String) {
        peers.remove(laptop)
        told.remove(laptop)
        relaxing.remove(laptop)?.let(main::removeCallbacks)
        claimers[laptop]?.let(::retire)
        bonding?.takeIf { it.key == laptop }?.let { endBonding(it, failed = true) }
        forgetDeclined(laptop)
    }

    private fun claim(peer: Peer, device: BluetoothDevice) {
        val open = claimers[peer.key]
        if (open != null && open.address.equals(device.address, ignoreCase = true)) {
            open.peer = peer
            if (open.connected) open.claimNow() else open.reconnect()
            return
        }
        open(peer, device, auto = true)
    }

    @WorkerThread
    private fun settle(peer: Peer, device: BluetoothDevice) {
        val first = claimers[peer.key]?.takeIf { !it.auto && it.address.equals(device.address, ignoreCase = true) }
        if (first == null) {
            claim(peer, device)
            return
        }
        first.whenIdle { open(peer, device, auto = true) }
        main.postDelayed({ first.handOff() }, HAND_OFF_LIMIT_MS)
    }

    private fun open(peer: Peer, device: BluetoothDevice, auto: Boolean) {
        val claimer = Claimer(peer, device.address, auto)
        val gatt = runCatching { device.connectGatt(app, auto, claimer, BluetoothDevice.TRANSPORT_LE) }.getOrNull()
        if (gatt == null) {
            Log.w(TAG, "couldn't reach ${peer.alias} over LE")
            if (!auto) bonding?.takeIf { it.key == peer.key }?.let { endBonding(it, failed = true) }
            return
        }
        claimer.gatt = gatt
        claimers.put(peer.key, claimer)?.close()
    }

    private fun retire(claimer: Claimer) {
        claimers.remove(claimer.peer.key, claimer)
        claimer.close()
    }

    private fun write(gatt: BluetoothGatt, claim: BluetoothGattCharacteristic, token: ByteArray): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(claim, token, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                claim.value = token
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(claim)
            }
        }.getOrDefault(false)

    private class Claimer(@Volatile var peer: Peer, val address: String, val auto: Boolean) : BluetoothGattCallback() {
        @Volatile
        var gatt: BluetoothGatt? = null

        @Volatile
        var connected = false
            private set

        private var discovered = false
        private var writing: ByteArray? = null
        private var written: ByteArray? = null
        private var next: (() -> Unit)? = null
        private var closed = false

        fun claimNow() {
            val gatt = gatt ?: return
            val token = synchronized(this) {
                val token = peer.token
                if (closed || !discovered || writing != null || written?.contentEquals(token) == true) return
                writing = token
                token
            }
            val claim = gatt.getService(LINK_SERVICE)?.getCharacteristic(CLAIM)
            if (claim != null && write(gatt, claim, token)) return
            Log.w(TAG, "the claim to ${peer.alias} was not written")
            idle(synchronized(this) {
                writing = null
                takeNext()
            })
        }

        fun whenIdle(then: () -> Unit) {
            val now = synchronized(this) {
                if (writing == null) {
                    true
                } else {
                    next = then
                    false
                }
            }
            if (now) then()
        }

        fun handOff() = idle(synchronized(this) { takeNext() })

        fun reconnect() {
            if (auto) runCatching { gatt?.connect() }
        }

        fun close() {
            synchronized(this) {
                if (closed) return
                closed = true
                next = null
            }
            runCatching { gatt?.close() }
        }

        private fun takeNext(): (() -> Unit)? = next.also { next = null }

        private fun idle(then: (() -> Unit)?) {
            if (then != null) ThreadHelper.runOnNewThread { then() }
        }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (this.gatt == null) this.gatt = gatt
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                connected = true
                synchronized(this) {
                    discovered = false
                    writing = null
                    written = null
                }
                if (!auto && gatt.device.bondState == BluetoothDevice.BOND_NONE) {
                    if (!runCatching { gatt.device.createBond() }.getOrDefault(false)) lost(gatt)
                    return
                }
                if (!runCatching { gatt.discoverServices() }.getOrDefault(false)) lost(gatt)
                return
            }
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) lost(gatt)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "no services from ${peer.alias}: status $status")
                if (!auto) lost(gatt)
                return
            }
            synchronized(this) { discovered = true }
            claimNow()
        }

        override fun onServiceChanged(gatt: BluetoothGatt) {
            synchronized(this) {
                discovered = false
                written = null
            }
            runCatching { gatt.discoverServices() }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (characteristic.uuid != CLAIM) return
            Log.i(TAG, "claimed on ${peer.alias}: status $status")
            idle(synchronized(this) {
                if (status == BluetoothGatt.GATT_SUCCESS) written = writing
                writing = null
                takeNext()
            })
        }

        private fun lost(gatt: BluetoothGatt) {
            connected = false
            val then = synchronized(this) {
                discovered = false
                writing = null
                written = null
                takeNext()
            }
            val stillBonded = runCatching { gatt.device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
            if (auto && stillBonded && peers.containsKey(peer.key)) return
            retire(this)
            if (!auto) bonding?.takeIf { it.key == peer.key && !stillBonded }?.let { endBonding(it, failed = true) }
            idle(then)
        }
    }

    @WorkerThread
    private fun here(laptop: String, here: Boolean) {
        val claimer = claimers[laptop] ?: return
        relaxing.remove(laptop)?.let(main::removeCallbacks)
        if (here) {
            prioritise(claimer, BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            return
        }
        val relax = Runnable {
            relaxing.remove(laptop)
            ThreadHelper.runOnNewThread { prioritise(claimer, BluetoothGatt.CONNECTION_PRIORITY_BALANCED) }
        }
        relaxing[laptop] = relax
        main.postDelayed(relax, RELAX_AFTER_MS)
    }

    @WorkerThread
    private fun prioritise(claimer: Claimer, priority: Int) {
        if (!permitted()) return
        val gatt = claimer.gatt ?: return
        runCatching { gatt.requestConnectionPriority(priority) }
    }

    private fun inputSeen(peer: Peer): Boolean {
        val input = app.getSystemService<InputManager>() ?: return false
        return input.inputDeviceIds.toList().mapNotNull(input::getInputDevice).any { device ->
            !device.isVirtual && (
                (device.vendorId == BLUEZ_VENDOR && device.productId == BLUEZ_PRODUCT) ||
                    (peer.alias.isNotEmpty() && device.name.startsWith(peer.alias))
                )
        }
    }

    @WorkerThread
    private fun tellState(laptop: String) {
        val peer = peers[laptop] ?: return
        val body = JSONObject()
            .put("bonded", permitted() && bonded(peer) != null)
            .put("input", inputSeen(peer))
        val text = body.toString()
        if (told.put(laptop, text) == text) return
        send(laptop, STATE, body)
    }

    override fun onInputDeviceAdded(deviceId: Int) = inputChanged()

    override fun onInputDeviceRemoved(deviceId: Int) = inputChanged()

    override fun onInputDeviceChanged(deviceId: Int) = inputChanged()

    private fun inputChanged() {
        ThreadHelper.runOnNewThread { peers.keys.forEach(::tellState) }
    }

    @WorkerThread
    private fun send(laptop: String, type: String, body: JSONObject) {
        val message = JSONObject()
            .put("id", System.currentTimeMillis())
            .put("type", type)
            .put("body", body)
        runCatching { Core.ask("send", "device" to laptop, "message" to message.toString()) }
    }
}
