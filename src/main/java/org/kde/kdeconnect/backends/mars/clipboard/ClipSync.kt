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
    private var setHereAt = 0L

    @Volatile
    var wanted = false
        private set

    @Volatile
    private var wantedChanged: (() -> Unit)? = null

    fun onWantedChange(listener: (() -> Unit)?) {
        wantedChanged = listener
    }

    fun justSetHere(): Boolean = SystemClock.elapsedRealtime() - setHereAt < OWN_ECHO_MS

    fun allowed(context: Context, laptop: String): Boolean = !prefs(context).getBoolean(OFF + laptop, false)

    fun allow(context: Context, laptop: String, allowed: Boolean) {
        begin(context)
        prefs(context).edit { putBoolean(OFF + laptop, !allowed) }
        reconsider()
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
        worker.execute { textArrived(app, laptop, laptopName, arrival) }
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
            remember(app, copy)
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
                val copy = same?.also { drop(read) } ?: read.also { remember(app, it) }
                send(laptop, copy, changedAt, connect = false)
            }
        ).get()
    }

    fun wantsPicture(context: Context, laptop: String, mark: PictureMark): Boolean {
        begin(context)
        return allowed(context, laptop) && ClipPackets.newer(mark.timestamp, mark.connect, changedAt)
    }

    fun pictureArrived(context: Context, laptop: String, file: File, mime: String, mark: PictureMark) {
        val app = context.applicationContext
        worker.execute {
            val copy = ClipStore.picture(app, file, mime)
            if (copy == null || !ClipPackets.newer(mark.timestamp, mark.connect, changedAt) || copy.key == known) {
                file.delete()
                return@execute
            }
            remember(app, copy)
            setHereAt = SystemClock.elapsedRealtime()
            main.post { runCatching { DeviceClip.setPicture(app, file) }.onFailure { Log.w(TAG, "setting a picture failed: ${it.javaClass.name}") } }
            Log.i(TAG, "a picture from $laptop is on the clipboard")
        }
    }

    private fun textArrived(context: Context, laptop: String, laptopName: String, arrival: TextArrival) {
        if (!arrival.announce && !allowed(context, laptop)) return
        if (!arrival.announce && !ClipPackets.newer(arrival.timestamp, arrival.connect, changedAt)) return
        val copy = Copy.Words(arrival.text)
        if (arrival.announce || copy.key != known) {
            remember(context, copy)
            setHereAt = SystemClock.elapsedRealtime()
            main.post { runCatching { DeviceClip.setText(context, arrival.text) } }
        }
        if (arrival.announce) {
            val words = context.getString(R.string.mars_copied_from, laptopName)
            main.post { Toast.makeText(context, words, Toast.LENGTH_SHORT).show() }
        }
    }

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

    private fun remember(context: Context, copy: Copy) {
        known = copy.key
        changedAt = System.currentTimeMillis()
        latest = copy
        prefs(context).edit {
            putString(KNOWN, copy.key)
            putLong(CHANGED_AT, changedAt)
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
        when (copy) {
            is Copy.Words -> {
                val packet = if (connect) ClipPackets.connect(copy.text, timestamp) else ClipPackets.copy(copy.text)
                Core.tell(laptop, packet)
            }
            is Copy.Picture -> ClipPictures.send(laptop, copy, PictureMark(timestamp, connect))
        }
    }.onFailure { Log.w(TAG, "a copy didn't go to $laptop: ${it.javaClass.name}") }.getOrDefault(false)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
