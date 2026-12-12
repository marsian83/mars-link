package com.marslinux.link.backends.mars.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.PowerManager
import android.util.Log
import androidx.core.content.getSystemService
import com.marslinux.link.BackgroundService
import com.marslinux.link.NetworkPacket
import com.marslinux.link.backends.mars.Core
import com.marslinux.link.backends.mars.Laptop
import com.marslinux.link.backends.mars.sound.SoundAccess
import com.marslinux.link.backends.mars.sound.SoundLock
import com.marslinux.link.R
import java.util.concurrent.Executors

object Camera : CameraCapture.Events {
    private const val TAG = "MarsLink/Camera"
    private const val HOLDER = "camera"
    private const val THE_LAPTOP = "the laptop"
    private const val WIFI_BIT_RATE = 6_000_000
    private const val CABLE_BIT_RATE = 12_000_000

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "mars-link camera control") }
    private val linked = LinkedHashMap<String, String>()
    private val flow = CameraFlow()
    private var app: Context? = null
    private var lenses: List<Lens>? = null
    private var capture: CameraCapture? = null
    private var awake: PowerManager.WakeLock? = null
    private var watching = false
    private var told: String? = null

    @Volatile
    private var streamingFor: String? = null

    private val availability = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            worker.execute {
                val wanted = flow.request ?: return@execute
                if (lensFor(wanted.lens)?.id == cameraId) apply(flow.available(access()))
            }
        }
    }

    @Synchronized
    fun start(context: Context) {
        if (app == null) app = context.applicationContext
    }

    fun linkOpened(laptop: Laptop) = worker.execute {
        linked[laptop.key] = laptop.name
        CameraPackets.sendState(laptop.key, flow.state, lensNames())
    }

    fun linkEnded(key: String) = worker.execute {
        linked.remove(key)
        apply(flow.stop(key))
    }

    fun onPacket(key: String, packet: NetworkPacket) = worker.execute {
        when (packet.type) {
            CameraPackets.START -> apply(flow.start(key, CameraPackets.request(packet), access()))
            CameraPackets.STOP -> apply(flow.stop(key))
            CameraPackets.KEYFRAME -> if (flow.owner == key) capture?.keyframe()
            CameraPackets.ACK -> if (flow.owner == key) capture?.acked(CameraPackets.ackedFrame(packet))
        }
    }

    fun accessChanged() = worker.execute { apply(flow.accessChanged(access())) }

    fun allowed(context: Context) =
        context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun lines(context: Context): List<String> {
        val key = streamingFor ?: return emptyList()
        return listOf(context.getString(R.string.mars_camera_using, linked[key] ?: THE_LAPTOP))
    }

    override fun opened(capture: CameraCapture) = worker.execute {
        if (this.capture === capture) apply(flow.opened())
    }

    override fun lost(capture: CameraCapture, busy: Boolean) = worker.execute {
        if (this.capture === capture) apply(flow.lost(busy))
    }

    private fun access(): CameraFlow.Access {
        val context = app ?: return CameraFlow.Access.Denied
        return when {
            !allowed(context) -> CameraFlow.Access.Denied
            !SoundAccess.hasWhileInUse -> CameraFlow.Access.NeedsAllow
            runCatching { BackgroundService.instance?.refreshForeground() }.getOrNull() != true -> CameraFlow.Access.NeedsAllow
            else -> CameraFlow.Access.Granted
        }
    }

    private fun apply(effects: List<CameraFlow.Effect>) {
        val before = streamingFor
        val context = app
        effects.forEach { effect ->
            when (effect) {
                CameraFlow.Effect.Open -> open()
                CameraFlow.Effect.Close -> close()
                CameraFlow.Effect.Ask -> context?.let { SoundAccess.ask(it, nameOf(flow.owner), SoundAccess.Kind.Camera) }
                CameraFlow.Effect.Unask -> context?.let { SoundAccess.cancel(it, SoundAccess.Kind.Camera) }
                CameraFlow.Effect.WatchAvailability -> watch(true)
                CameraFlow.Effect.StopWatching -> watch(false)
            }
        }
        streamingFor = flow.owner.takeIf { flow.state == CameraPackets.STREAMING }
        publish()
        if (before != streamingFor) BackgroundService.instance?.updateForegroundNotification()
    }

    private fun publish() {
        if (flow.state == told) return
        told = flow.state
        val names = lensNames()
        linked.keys.forEach { CameraPackets.sendState(it, flow.state, names) }
    }

    private fun open() {
        val context = app ?: return
        val wanted = flow.request ?: return
        val owner = flow.owner ?: return
        val lens = lensFor(wanted.lens)
        if (lens == null) {
            apply(flow.lost(busy = true))
            return
        }
        SoundLock.hold(HOLDER)
        holdAwake(context)
        val opened = CameraCapture(context, owner, lens, wanted, bitRateFor(owner), this)
        capture = opened
        if (!opened.start()) {
            capture = null
            releaseLocks()
            apply(flow.lost(busy = true))
        }
    }

    private fun close() {
        val closing = capture ?: return
        capture = null
        closing.stop()
        releaseLocks()
    }

    private fun releaseLocks() {
        SoundLock.release(HOLDER)
        awake?.takeIf { it.isHeld }?.release()
        awake = null
    }

    private fun holdAwake(context: Context) {
        if (awake != null) return
        awake = context.getSystemService<PowerManager>()
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mars-link:camera")
            ?.apply {
                setReferenceCounted(false)
                @SuppressLint("WakelockTimeout")
                acquire()
            }
    }

    private fun watch(on: Boolean) {
        if (on == watching) return
        val manager = app?.getSystemService<CameraManager>() ?: return
        watching = on
        if (on) manager.registerAvailabilityCallback(worker, availability) else manager.unregisterAvailabilityCallback(availability)
    }

    private fun bitRateFor(owner: String): Int {
        val cabled = runCatching { Core.laptops().any { it.key == owner && it.onCable } }.getOrDefault(false)
        return if (cabled) CABLE_BIT_RATE else WIFI_BIT_RATE
    }

    private fun lensFor(name: String): Lens? {
        val known = knownLenses()
        return known.firstOrNull { it.name == name } ?: known.firstOrNull()
    }

    private fun lensNames() = knownLenses().map(Lens::name)

    private fun knownLenses(): List<Lens> {
        lenses?.let { return it }
        val manager = app?.getSystemService<CameraManager>() ?: return emptyList()
        val found = runCatching {
            manager.cameraIdList.mapNotNull { id ->
                val characteristics = manager.getCameraCharacteristics(id)
                val name = when (characteristics.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_BACK -> CameraPackets.BACK
                    CameraCharacteristics.LENS_FACING_FRONT -> CameraPackets.FRONT
                    else -> return@mapNotNull null
                }
                Lens(name, id, characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0, name == CameraPackets.FRONT)
            }.distinctBy(Lens::name).sortedBy { if (it.name == CameraPackets.BACK) 0 else 1 }
        }.onFailure { Log.w(TAG, "couldn't list the cameras", it) }.getOrDefault(emptyList())
        if (found.isNotEmpty()) lenses = found
        return found
    }

    private fun nameOf(key: String?): String = key?.let(linked::get) ?: THE_LAPTOP
}
