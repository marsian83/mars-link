package com.marslinux.link.backends.mars

import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.util.Log
import androidx.annotation.WorkerThread
import com.marslinux.link.LinkCore
import com.marslinux.link.NetworkPacket
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class LinkRefused(reason: String) : IOException(reason)

object Core {
    private const val TAG = "MarsLink/Core"
    private const val NOT_STARTED = "mars-link was not started"
    private const val SHORT_KEY = 8

    fun interface NoticeListener {
        fun onNotice(notice: JSONObject)
    }

    private val listeners = CopyOnWriteArrayList<NoticeListener>()
    private var started = false
    private var appContext: Context? = null

    @Synchronized
    fun start(context: Context) {
        if (started) return
        appContext = context.applicationContext
        LinkCore.start(File(context.filesDir, "link").path, deviceName(context))
        started = true
        thread(name = "mars-link notices", isDaemon = true) {
            generateSequence { LinkCore.nextNotice() }.forEach(::tellListeners)
        }
    }

    @WorkerThread
    fun networksChanged() = askWithPlace("networksChanged")

    @WorkerThread
    fun lookNow() = askWithPlace("lookNow")

    @WorkerThread
    fun nearby(laptop: String) = ask("nearby", "device" to laptop)

    private fun askWithPlace(op: String) {
        val place = appContext?.let(NetworkPlace::current)
        if (place == null) ask(op) else ask(op, "place" to place)
    }

    fun listen(listener: NoticeListener) = listeners.addIfAbsent(listener)

    fun stopListening(listener: NoticeListener) = listeners.remove(listener)

    @WorkerThread
    fun ask(op: String, vararg fields: Pair<String, Any>): Any {
        val request = JSONObject().put("op", op)
        fields.forEach { (name, value) -> request.put(name, value) }
        val answer = JSONObject(LinkCore.call(request.toString()))
        if (answer.has("error")) throw LinkRefused(answer.getString("error"))
        return answer.get("ok")
    }

    @WorkerThread
    fun tell(laptop: String, packet: NetworkPacket): Boolean =
        ask("send", "device" to laptop, "message" to packet.serialize().trimEnd()) == true

    @WorkerThread
    fun handOver(fds: List<Int>, op: String, vararg fields: Pair<String, Any>): Any =
        try {
            ask(op, *fields)
        } catch (refused: LinkRefused) {
            if (refused.message == NOT_STARTED) fds.forEach { runCatching { ParcelFileDescriptor.adoptFd(it).close() } }
            throw refused
        }

    @WorkerThread
    fun laptops(): List<Laptop> {
        val rows = ask("devices") as JSONArray
        return (0 until rows.length()).map { Laptop.from(rows.getJSONObject(it)) }
    }

    @WorkerThread
    fun laptopName(key: String): String =
        runCatching { laptops().firstOrNull { it.key == key }?.name }.getOrNull() ?: key.take(SHORT_KEY)

    private fun tellListeners(text: String) {
        val notice = JSONObject(text)
        listeners.forEach { listener ->
            runCatching { listener.onNotice(notice) }
                .onFailure { Log.e(TAG, "a notice listener failed on ${notice.optString("kind")}", it) }
        }
    }

    private fun deviceName(context: Context): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL
}
