package org.kde.kdeconnect.backends.mars.display

import android.util.Log
import androidx.annotation.WorkerThread
import kotlinx.serialization.json.JsonObject
import org.kde.kdeconnect.backends.mars.Core
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

object DisplayPackets {
    private const val TAG = "MarsLink/Display"

    const val START = "mars.display.start"
    const val STOP = "mars.display.stop"
    const val READY = "mars.display.ready"
    const val ACK = "mars.display.ack"
    const val ENDED = "mars.display.ended"
    const val INPUT = "mars.display.input"

    val INCOMING = setOf(START, STOP)
    val OUTGOING = setOf(READY, ACK, ENDED, INPUT)

    private val sender = Executors.newSingleThreadExecutor { Thread(it, "mars-link display sends") }
    private val nextAck = AtomicReference<Pair<String, JsonObject>?>()

    fun send(laptop: String, type: String, body: JsonObject = DisplayBodies.EMPTY) {
        sender.execute { deliver(laptop, type, body) }
    }

    fun ack(laptop: String, stream: Long, frame: Long) {
        if (nextAck.getAndSet(laptop to DisplayBodies.ack(stream, frame)) != null) return
        sender.execute {
            nextAck.getAndSet(null)?.let { (to, body) -> deliver(to, ACK, body) }
        }
    }

    @WorkerThread
    private fun deliver(laptop: String, type: String, body: JsonObject) {
        val message = DisplayBodies.packet(type, body, System.currentTimeMillis())
        runCatching { Core.ask("send", "device" to laptop, "message" to message.toString()) }
            .onFailure { Log.w(TAG, "couldn't send $type", it) }
    }
}
