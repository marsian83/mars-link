package com.marslinux.link.backends.mars

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.os.ParcelUuid
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.coroutines.resume

@SuppressLint("MissingPermission")
object BluetoothChannel {
    private const val TAG = "bluetooth"
    private const val FIND_MS = 20_000L
    private const val JOIN_STARTS_MS = 2_000L
    private const val REACHING_POLL_MS = 500L
    private const val GATE_SLACK_MS = 1_000L
    private const val TRY_AGAIN_MS = 1_000L
    private const val BUFFER_BYTES = 16 * 1024

    private val later = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, failure ->
        LinkLog.add(TAG, "link failed: ${failure.javaClass.simpleName}")
    })

    private val opening = mutableSetOf<String>()

    suspend fun carryJoin(context: Context, presence: String, found: (BluetoothDevice) -> Unit) {
        val device = whileReaching { find(context, presence, Long.MAX_VALUE) } ?: return
        found(device)
        if (!reaching()) return
        val fd = connect(device) ?: return
        val taken = try {
            Core.handOver(listOf(fd), "offerJoinCarrier", "fd" to fd) == true
        } catch (refused: LinkRefused) {
            false
        } catch (failure: RuntimeException) {
            false
        }
        LinkLog.add(TAG, if (taken) "channel offered to pairing" else "pairing did not take the channel")
    }

    fun link(context: Context, laptop: String, presence: String, device: BluetoothDevice?): Boolean {
        if (!synchronized(opening) { opening.add(laptop) }) return false
        val app = context.applicationContext
        later.launch {
            try {
                open(app, laptop, presence, device)
            } finally {
                synchronized(opening) { opening.remove(laptop) }
            }
        }
        return true
    }

    private suspend fun open(context: Context, laptop: String, presence: String, device: BluetoothDevice?) {
        if (!permitted(context)) return
        val target = device ?: find(context, presence) ?: return
        val fd = connect(target) ?: return
        try {
            Core.handOver(listOf(fd), "openBluetooth", "fd" to fd, "laptop" to laptop)
            LinkLog.add(TAG, "linked")
        } catch (refused: LinkRefused) {
            LinkLog.add(TAG, "link refused")
        } catch (failure: RuntimeException) {
            LinkLog.add(TAG, "link failed: ${failure.javaClass.simpleName}")
        }
    }

    private suspend fun <T : Any> whileReaching(work: suspend () -> T?): T? = coroutineScope {
        val running = async { work() }
        val startedAt = SystemClock.elapsedRealtime()
        var seen = false
        while (running.isActive) {
            val now = reaching()
            val gaveUp = if (seen) !now else SystemClock.elapsedRealtime() - startedAt > JOIN_STARTS_MS
            if (gaveUp) {
                running.cancel()
                return@coroutineScope null
            }
            seen = seen || now
            withTimeoutOrNull(REACHING_POLL_MS) { running.join() }
        }
        running.await()
    }

    private suspend fun find(context: Context, presence: String, ms: Long = FIND_MS): BluetoothDevice? {
        if (!permitted(context)) return null
        val adapter = context.getSystemService<BluetoothManager>()?.adapter ?: return null
        if (!adapter.isEnabled) return null
        val uuid = runCatching { ParcelUuid.fromString(presence) }.getOrNull() ?: return null
        val filter = ScanFilter.Builder().setServiceUuid(uuid).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val device = withTimeoutOrNull(ms) { look(adapter, filter, settings) }
        LinkLog.add(TAG, if (device != null) "laptop found" else "laptop not found")
        return device
    }

    private suspend fun look(adapter: BluetoothAdapter, filter: ScanFilter, settings: ScanSettings): BluetoothDevice? {
        while (true) {
            if (!ScanGate.tryStart()) {
                delay(ScanGate.waitBefore() + GATE_SLACK_MS)
                continue
            }
            val scanner = adapter.bluetoothLeScanner ?: return null
            scan(scanner, filter, settings)?.let { return it }
            delay(TRY_AGAIN_MS)
        }
    }

    private suspend fun scan(scanner: BluetoothLeScanner, filter: ScanFilter, settings: ScanSettings): BluetoothDevice? {
        val sighting = CompletableDeferred<BluetoothDevice?>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                sighting.complete(result.device)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.firstOrNull()?.let { sighting.complete(it.device) }
            }

            override fun onScanFailed(errorCode: Int) {
                LinkLog.add(TAG, "scan failed: code $errorCode")
                sighting.complete(null)
            }
        }
        return try {
            if (runCatching { scanner.startScan(listOf(filter), settings, callback) }.isFailure) return null
            sighting.await()
        } finally {
            runCatching { scanner.stopScan(callback) }
        }
    }

    private suspend fun connect(device: BluetoothDevice): Int? {
        val socket = try {
            device.createInsecureL2capChannel(psm())
        } catch (failure: Exception) {
            LinkLog.add(TAG, "channel failed: ${failure.javaClass.simpleName}")
            return null
        }
        val open = try {
            suspendCancellableCoroutine<Boolean> { waiting ->
                waiting.invokeOnCancellation { runCatching { socket.close() } }
                thread(name = "mars-link bluetooth connect", isDaemon = true) {
                    val opened = try {
                        socket.connect()
                        true
                    } catch (failure: Exception) {
                        false
                    }
                    waiting.resume(opened)
                }
            }
        } catch (cancelled: CancellationException) {
            runCatching { socket.close() }
            throw cancelled
        }
        if (!open) {
            runCatching { socket.close() }
            LinkLog.add(TAG, "channel did not open")
            return null
        }
        LinkLog.add(TAG, "channel open")
        return bridge(socket)
    }

    private fun bridge(socket: BluetoothSocket): Int? {
        val ends = try {
            ParcelFileDescriptor.createSocketPair()
        } catch (failure: IOException) {
            runCatching { socket.close() }
            return null
        }
        val ours = ends[0]
        val reading = try {
            ours.dup()
        } catch (failure: IOException) {
            runCatching { socket.close() }
            ends.forEach { runCatching { it.close() } }
            return null
        }
        val ended = AtomicBoolean()
        val end = {
            if (ended.compareAndSet(false, true)) {
                runCatching { Os.shutdown(ours.fileDescriptor, OsConstants.SHUT_RDWR) }
                runCatching { socket.close() }
                LinkLog.add(TAG, "channel closed")
            }
        }
        val fd = ends[1].detachFd()
        pump("in", socket.inputStream, ParcelFileDescriptor.AutoCloseOutputStream(ours), end)
        pump("out", ParcelFileDescriptor.AutoCloseInputStream(reading), socket.outputStream, end)
        return fd
    }

    private fun pump(way: String, from: InputStream, to: OutputStream, end: () -> Unit) =
        thread(name = "mars-link bluetooth $way", isDaemon = true) {
            val buffer = ByteArray(BUFFER_BYTES)
            runCatching {
                while (true) {
                    val count = from.read(buffer)
                    if (count < 0) break
                    to.write(buffer, 0, count)
                    to.flush()
                }
            }
            end()
            runCatching { from.close() }
            runCatching { to.close() }
        }

    private fun psm(): Int = Core.ask("bluetoothChannel") as Int

    private fun reaching(): Boolean = runCatching { Core.ask("joinReaching") == true }.getOrDefault(false)

    fun permitted(context: Context): Boolean =
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            .all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
}
