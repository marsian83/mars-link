package org.kde.kdeconnect.backends.mars.clipboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.backends.mars.Core
import org.kde.kdeconnect_tp.R
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

object ClipSync {
    private const val TAG = "MarsLink/Clipboard"
    private const val PREFS = "mars-link-clipboard"
    private const val OFF = "off:"
    private const val KNOWN = "known"
    private const val CHANGED_AT = "changedAt"
    private const val OWN_ECHO_MS = 1_500L

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "mars-link clipboard") }
    private val able = ConcurrentHashMap.newKeySet<String>()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var app: Context? = null
    private var known: String? = null
    @Volatile
    private var changedAt = ClipPackets.UNKNOWN_TIME
    private var latest: Copy? = null

    @Volatile
    private var seenAt = 0L

    @Volatile
    private var setHereAt = 0L

    @Volatile
    var wanted = false
        private set

    @Volatile
    private var wantedChanged: (() -> Unit)? = null

    @Volatile
    private var allowedChanged: ((String) -> Unit)? = null

    fun onAllowedChange(listener: ((String) -> Unit)?) {
        allowedChanged = listener
    }

    fun onWantedChange(listener: (() -> Unit)?) {
        wantedChanged = listener
    }

    fun justSetHere(): Boolean = SystemClock.elapsedRealtime() - setHereAt < OWN_ECHO_MS

    fun allowed(context: Context, laptop: String): Boolean = !prefs(context).getBoolean(OFF + laptop, false)

    fun allow(context: Context, laptop: String, allowed: Boolean) {
        begin(context)
        prefs(context).edit { putBoolean(OFF + laptop, !allowed) }
        reconsider()
        worker.execute {
            runCatching { allowedChanged?.invoke(laptop) }
            if (allowed && laptop in able) linked(laptop)
        }
    }

    fun speaks(laptop: String): Boolean = laptop in able

    fun capabilitiesTold(context: Context, laptop: String, incoming: Set<String>?) {
        begin(context)
        if (incoming?.contains(ClipPackets.COPY) != true) {
            able.remove(laptop)
            reconsider()
            return
        }
        if (able.add(laptop)) {
            reconsider()
            worker.execute { linked(laptop) }
        }
    }

    fun linkEnded(laptop: String) {
        able.remove(laptop)
        reconsider()
    }

    fun onPacket(context: Context, laptop: String, laptopName: String, packet: NetworkPacket) {
        begin(context)
        val app = context.applicationContext
        val arrival = ClipPackets.read(packet) ?: return
        val offeredAt = System.currentTimeMillis()
        worker.execute {
            if (arrival.sentByHand) sentByHand(app, laptopName, arrival.text) else textArrived(app, laptop, arrival, offeredAt)
        }
    }

    fun copiedHere(context: Context, clip: Clip) {
        begin(context)
        val app = context.applicationContext
        worker.execute {
            val copy = copyOf(app, clip) ?: return@execute
            if (copy.key == known) {
                drop(copy)
                return@execute
            }
            copiedNow(app, copy)
            able.filter { allowed(app, it) }.forEach { send(it, copy, changedAt, connect = false) }
        }
    }

    @WorkerThread
    fun sendNow(context: Context, laptop: String, clip: Clip): Boolean {
        begin(context)
        if (!speaks(laptop)) return false
        val app = context.applicationContext
        return worker.submit(
            Callable {
                val read = copyOf(app, clip) ?: return@Callable false
                val same = latest?.takeIf { it.key == read.key && (it !is Copy.Picture || it.file.isFile) }
                val copy = same?.also { drop(read) } ?: read.also { copiedNow(app, it) }
                send(laptop, copy, changedAt, connect = false)
            }
        ).get()
    }

    fun wantsPicture(context: Context, laptop: String, mark: PictureMark, offeredAt: Long): Boolean {
        begin(context)
        return allowed(context, laptop) && takes(mark.timestamp, mark.connect, offeredAt)
    }

    fun pictureArrived(context: Context, laptop: String, file: File, mime: String, mark: PictureMark, offeredAt: Long) {
        val app = context.applicationContext
        worker.execute {
            val copy = ClipStore.picture(app, file, mime)
            if (copy == null || !takes(mark.timestamp, mark.connect, offeredAt)) {
                file.delete()
                return@execute
            }
            val alreadyHere = mark.connect && copy.key == known
            remember(app, copy, ClipPackets.copiedAt(mark.timestamp, offeredAt), offeredAt)
            if (alreadyHere) return@execute
            setHere { DeviceClip.setPicture(app, file) }
            Log.i(TAG, "a picture from $laptop is on the clipboard")
        }
    }

    private fun textArrived(context: Context, laptop: String, arrival: TextArrival, offeredAt: Long) {
        if (!allowed(context, laptop) || !takes(arrival.timestamp, arrival.connect, offeredAt)) return
        val copy = Copy.Words(arrival.text)
        val alreadyHere = arrival.connect && copy.key == known
        remember(context, copy, ClipPackets.copiedAt(arrival.timestamp, offeredAt), offeredAt)
        if (!alreadyHere) setHere { DeviceClip.setText(context, arrival.text) }
    }

    private fun sentByHand(context: Context, laptopName: String, text: String) {
        copiedNow(context, Copy.Words(text))
        setHere { DeviceClip.setText(context, text) }
        val words = context.getString(R.string.mars_copied_from, laptopName)
        main.post { Toast.makeText(context, words, Toast.LENGTH_SHORT).show() }
    }

    private fun setHere(set: () -> Unit) {
        setHereAt = SystemClock.elapsedRealtime()
        main.post { runCatching(set).onFailure { Log.w(TAG, "setting the clipboard failed: ${it.javaClass.name}") } }
    }

    private fun takes(timestamp: Long, connect: Boolean, offeredAt: Long): Boolean =
        seenAt <= offeredAt && ClipPackets.newer(timestamp, connect, changedAt)

    private fun linked(laptop: String) {
        val context = app ?: return
        val copy = latest ?: return
        if (changedAt == ClipPackets.UNKNOWN_TIME || !allowed(context, laptop)) return
        send(laptop, copy, changedAt, connect = true)
    }

    @Synchronized
    private fun begin(context: Context) {
        if (app != null) return
        val appContext = context.applicationContext
        val saved = prefs(appContext)
        known = saved.getString(KNOWN, null)
        changedAt = saved.getLong(CHANGED_AT, ClipPackets.UNKNOWN_TIME)
        app = appContext
    }

    @Synchronized
    private fun reconsider() {
        val context = app ?: return
        val now = able.any { allowed(context, it) }
        if (now == wanted) return
        wanted = now
        main.post { wantedChanged?.invoke() }
    }

    private fun copiedNow(context: Context, copy: Copy) {
        val now = System.currentTimeMillis()
        remember(context, copy, changed = now, seen = now)
    }

    private fun remember(context: Context, copy: Copy, changed: Long, seen: Long) {
        known = copy.key
        changedAt = changed
        seenAt = seen
        latest = copy
        prefs(context).edit {
            putString(KNOWN, copy.key)
            putLong(CHANGED_AT, changed)
        }
    }

    private fun drop(copy: Copy) {
        if (copy is Copy.Picture) copy.file.delete()
    }

    private fun copyOf(context: Context, clip: Clip): Copy? = when (clip) {
        is Clip.Text -> clip.text.takeIf(ClipPackets::fits)?.let { Copy.Words(it) }
        is Clip.Picture -> ClipStore.keep(context, clip.uri, clip.mime)
        Clip.Empty, Clip.Hidden -> null
    }

    private fun send(laptop: String, copy: Copy, timestamp: Long, connect: Boolean): Boolean = runCatching {
        ClipPictures.stopSending(laptop)
        when (copy) {
            is Copy.Words -> {
                val packet = if (connect) ClipPackets.connect(copy.text, timestamp) else ClipPackets.copy(copy.text, timestamp)
                Core.tell(laptop, packet)
            }
            is Copy.Picture -> ClipPictures.send(laptop, copy, PictureMark(timestamp, connect))
        }
    }.onFailure { Log.w(TAG, "a copy didn't go to $laptop: ${it.javaClass.name}") }.getOrDefault(false)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
