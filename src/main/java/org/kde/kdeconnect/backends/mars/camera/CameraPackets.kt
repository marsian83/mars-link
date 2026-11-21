package org.kde.kdeconnect.backends.mars.camera

import android.util.Log
import androidx.annotation.WorkerThread
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.backends.mars.Core
import java.nio.ByteBuffer

data class CameraRequest(val lens: String, val width: Int, val height: Int, val fps: Int)

object CameraPackets {
    private const val TAG = "MarsLink/Camera"

    const val START = "mars.camera.start"
    const val STOP = "mars.camera.stop"
    const val KEYFRAME = "mars.camera.keyframe"
    const val ACK = "mars.camera.ack"
    const val STATE = "mars.camera.state"

    val INCOMING = setOf(START, STOP, KEYFRAME, ACK)
    val OUTGOING = setOf(STATE)

    const val IDLE = "idle"
    const val STREAMING = "streaming"
    const val ALLOW = "allow"
    const val DENIED = "denied"
    const val BUSY = "busy"

    const val BACK = "back"
    const val FRONT = "front"

    const val RECORD_KIND: Byte = 4
    const val HEADER_BYTES = 16
    private const val KEYFRAME_FLAG = 1
    private const val DEFAULT_WIDTH = 1920
    private const val DEFAULT_HEIGHT = 1080
    private const val DEFAULT_FPS = 30
    private const val MIN_SIDE = 16
    private const val MAX_SIDE = 4096
    private const val MIN_FPS = 1
    private const val MAX_FPS = 60
    private const val U32_MASK = 0xFFFF_FFFFL

    fun request(packet: NetworkPacket) = CameraRequest(
        lens = packet.getString("lens", BACK),
        width = packet.getInt("width", DEFAULT_WIDTH).coerceIn(MIN_SIDE, MAX_SIDE),
        height = packet.getInt("height", DEFAULT_HEIGHT).coerceIn(MIN_SIDE, MAX_SIDE),
        fps = packet.getInt("fps", DEFAULT_FPS).coerceIn(MIN_FPS, MAX_FPS),
    )

    fun ackedFrame(packet: NetworkPacket): Long = packet.getLong("frame", -1L)

    fun frameRecord(keyframe: Boolean, rotation: Int, frame: Long, captureUs: Long, prefix: ByteArray?, au: ByteBuffer): ByteArray {
        val prefixBytes = prefix?.size ?: 0
        val record = ByteBuffer.allocate(HEADER_BYTES + prefixBytes + au.remaining())
        record.put(RECORD_KIND)
            .put((if (keyframe) KEYFRAME_FLAG else 0).toByte())
            .putShort(rotation.toShort())
            .putInt((frame and U32_MASK).toInt())
            .putLong(captureUs)
        if (prefix != null) record.put(prefix)
        record.put(au)
        return record.array()
    }

    @WorkerThread
    fun sendState(laptop: String, state: String, lenses: List<String>) {
        val body = buildJsonObject {
            put("state", state)
            putJsonArray("lenses") { lenses.forEach { add(it) } }
        }
        val message = buildJsonObject {
            put("id", System.currentTimeMillis())
            put("type", STATE)
            put("body", body)
        }
        runCatching { Core.ask("send", "device" to laptop, "message" to message.toString()) }
            .onFailure { Log.w(TAG, "couldn't send the camera state", it) }
    }
}
