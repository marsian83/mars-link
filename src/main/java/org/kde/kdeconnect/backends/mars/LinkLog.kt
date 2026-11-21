package org.kde.kdeconnect.backends.mars

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors

class LogRing(private val capacity: Int) {
    private val entries = ArrayDeque<Pair<Long, String>>()
    private var next = 1L
    private var sent = 0L

    fun add(line: String) {
        entries.addLast(next++ to line)
        while (entries.size > capacity) entries.removeFirst()
    }

    fun lines(): List<String> = entries.map { it.second }

    fun unsent(): Pair<Long, List<String>> {
        val fresh = entries.filter { it.first > sent }
        return (fresh.lastOrNull()?.first ?: sent) to fresh.map { it.second }
    }

    fun sentUpTo(mark: Long) {
        if (mark > sent) sent = mark
    }
}

object LinkLog {
    const val PACKET = "mars.debug.log"
    private const val TAG = "MarsLink/LinkLog"
    private const val CAPACITY = 200
    private const val FILE = "link.log"

    private var ring = LogRing(CAPACITY)
    private val io = Executors.newSingleThreadExecutor()
    private var file: File? = null
    private var flushing = false

    fun start(context: Context) {
        val app = context.applicationContext
        io.execute {
            if (file != null) return@execute
            val target = File(app.filesDir, FILE)
            val saved = runCatching { target.readLines() }.getOrNull().orEmpty()
            synchronized(this) {
                val pending = ring.lines()
                ring = LogRing(CAPACITY).apply { (saved + pending).forEach(::add) }
            }
            file = target
            flush()
        }
    }

    fun add(tag: String, message: String) {
        val line = "${Instant.now().truncatedTo(ChronoUnit.MILLIS)} $tag $message"
        Log.i(TAG, "$tag $message")
        synchronized(this) {
            ring.add(line)
            if (flushing) return
            flushing = true
        }
        io.execute(::flush)
    }

    fun linkOpened(laptop: String) {
        io.execute {
            val (mark, lines) = synchronized(this) { ring.unsent() }
            if (lines.isEmpty()) return@execute
            val message = JSONObject()
                .put("id", System.currentTimeMillis())
                .put("type", PACKET)
                .put("body", JSONObject().put("lines", JSONArray(lines)))
            val sent = runCatching { Core.ask("send", "device" to laptop, "message" to message.toString()) }.isSuccess
            if (sent) synchronized(this) { ring.sentUpTo(mark) }
        }
    }

    private fun flush() {
        val lines = synchronized(this) {
            flushing = false
            ring.lines()
        }
        val target = file ?: return
        runCatching {
            val fresh = File(target.parentFile, "$FILE.new")
            fresh.writeText(lines.joinToString("") { it + "\n" })
            fresh.renameTo(target)
        }
    }
}
