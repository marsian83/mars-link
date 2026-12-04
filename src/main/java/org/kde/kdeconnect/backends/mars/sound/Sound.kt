package org.kde.kdeconnect.backends.mars.sound

import android.content.Context
import android.os.Build
import android.util.Log
import com.marslinux.link.LinkCore
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.backends.mars.Laptop
import org.kde.kdeconnect_tp.R
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.concurrent.thread

object Sound : MicrophoneCapture.Events {
    private const val TAG = "MarsLink/Sound"
    private const val HOLDER = "microphone"
    private const val ON = "on"
    private const val SPEAKER_ASK_FROM_SDK = 37
    private const val LATENCY_STEP_MS = 2
    private const val ASK_REPEAT_NS = 120_000_000_000L
    private const val THE_LAPTOP = "the laptop"

    const val IDLE = "idle"
    const val PLAYING = "playing"
    const val RECORDING = "recording"
    const val ALLOW = "allow"
    const val DENIED = "denied"
    const val BUSY = "busy"

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "mars-link sound") }
    private val linked = LinkedHashMap<String, String>()
    private var app: Context? = null

    val context: Context?
        get() = app

    @Volatile
    private var speaker = IDLE

    @Volatile
    private var microphone = IDLE

    @Volatile
    private var shownName = THE_LAPTOP
    private var latencyMs = 0
    private var told: Triple<String, String, Int>? = null
    private var micFor: String? = null
    private var micWanted = false
    private var capture: MicrophoneCapture? = null
    private var peer: String? = null

    @Volatile
    private var speakerAskedNs = 0L

    @Synchronized
    fun start(context: Context) {
        if (app != null) return
        app = context.applicationContext
        SoundLock.init(context)
        thread(name = "mars-link audio in", isDaemon = true) {
            runCatching { generateSequence { LinkCore.nextAudio() }.forEach(Speaker::onRecord) }
                .onFailure { Log.e(TAG, "reading audio records stopped", it) }
        }
    }

    fun linkOpened(laptop: Laptop) = worker.execute {
        linked[laptop.key] = laptop.name
        peer = laptop.key
        shownName = nameOfPeer()
        publish(only = laptop.key)
    }

    fun linkEnded(key: String) = worker.execute {
        linked.remove(key)
        if (peer == key) peer = linked.keys.firstOrNull()
        shownName = nameOfPeer()
        if (micFor == key) stopMicrophone()
    }

    fun onPacket(key: String, packet: NetworkPacket) {
        if (packet.type != SoundPackets.MICROPHONE) return
        val on = packet.getBoolean(ON, false)
        worker.execute {
            peer = key
            if (on) startMicrophone(key) else if (micFor == key) stopMicrophone()
        }
    }

    fun accessChanged() = worker.execute {
        val context = app ?: return@execute
        if (speaker == ALLOW) {
            speakerAskedNs = 0L
            SoundAccess.cancel(context, SoundAccess.Kind.Speaker)
            changeSpeaker(IDLE)
        }
        if (micWanted && capture == null) micFor?.let(::startMicrophone)
    }

    fun speakerMayPlay(): Boolean {
        if (Build.VERSION.SDK_INT < SPEAKER_ASK_FROM_SDK || SoundAccess.hasWhileInUse) return true
        val now = System.nanoTime()
        if (speakerAskedNs == 0L || now - speakerAskedNs > ASK_REPEAT_NS) {
            speakerAskedNs = now
            worker.execute {
                val context = app ?: return@execute
                SoundAccess.ask(context, nameOfPeer(), SoundAccess.Kind.Speaker)
                changeSpeaker(ALLOW)
            }
        }
        return false
    }

    fun speaker(state: String) = worker.execute { changeSpeaker(state) }

    fun latency(ms: Int) = worker.execute {
        if (abs(ms - latencyMs) < LATENCY_STEP_MS && latencyMs != 0) return@execute
        latencyMs = ms
        publish()
    }

    fun lines(context: Context): List<String> {
        val name = shownName
        return buildList {
            if (speaker == PLAYING) add(context.getString(R.string.mars_sound_playing, name))
            if (microphone == RECORDING || microphone == BUSY) add(context.getString(R.string.mars_sound_recording, name))
        }
    }

    override fun silenced(silenced: Boolean) {
        worker.execute { if (capture != null) changeMicrophone(if (silenced) BUSY else RECORDING) }
    }

    override fun failed() {
        worker.execute {
            if (capture == null) return@execute
            stopMicrophone()
            changeMicrophone(BUSY)
        }
    }

    private fun startMicrophone(key: String) {
        val context = app ?: return
        micFor = key
        micWanted = true
        if (capture != null) return
        if (!SoundAccess.microphoneAllowed(context)) {
            changeMicrophone(DENIED)
            return
        }
        if (!SoundAccess.hasWhileInUse || runCatching { BackgroundService.instance?.refreshForeground() }.getOrNull() != true) {
            SoundAccess.ask(context, nameOfPeer(), SoundAccess.Kind.Microphone)
            changeMicrophone(ALLOW)
            return
        }
        SoundAccess.cancel(context, SoundAccess.Kind.Microphone)
        SoundLock.hold(HOLDER)
        val opened = MicrophoneCapture(context, key, this)
        if (opened.start()) {
            capture = opened
            changeMicrophone(RECORDING)
        } else {
            SoundLock.release(HOLDER)
            changeMicrophone(BUSY)
        }
    }

    private fun stopMicrophone() {
        val context = app
        capture?.stop()
        if (capture != null) SoundLock.release(HOLDER)
        capture = null
        micWanted = false
        micFor = null
        if (context != null) SoundAccess.cancel(context, SoundAccess.Kind.Microphone)
        changeMicrophone(IDLE)
    }

    private fun changeSpeaker(state: String) {
        if (speaker == state) return
        speaker = state
        changed()
    }

    private fun changeMicrophone(state: String) {
        if (microphone == state) return
        microphone = state
        changed()
    }

    private fun changed() {
        shownName = nameOfPeer()
        publish()
        BackgroundService.instance?.updateForegroundNotification()
    }

    private fun publish(only: String? = null) {
        val now = Triple(speaker, microphone, latencyMs)
        if (only == null && now == told) return
        told = now
        val keys = if (only != null) listOf(only) else linked.keys.toList()
        keys.forEach { SoundPackets.sendState(it, now.first, now.second, now.third) }
    }

    private fun nameOfPeer(): String = linked[micFor] ?: linked[peer] ?: linked.values.firstOrNull() ?: THE_LAPTOP
}
