package org.kde.kdeconnect.backends.mars.sound

import android.util.Log
import androidx.annotation.WorkerThread
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.kde.kdeconnect.backends.mars.Core
import java.nio.ByteBuffer

class SpeakerRecord(val stream: Long, val sequence: Long, val playAtNs: Long, val opus: ByteArray)

object SoundPackets {
    private const val TAG = "MarsLink/Sound"

    const val SPEAKER = "mars.audio.speaker"
    const val MICROPHONE = "mars.audio.microphone"
    const val STATE = "mars.audio.state"

    val INCOMING = setOf(SPEAKER, MICROPHONE)
    val OUTGOING = setOf(STATE)

    private const val AUDIO_MESSAGE: Byte = 3
    private const val SPEAKER_KIND: Byte = 0
    private const val MICROPHONE_KIND: Byte = 1
    private const val SPEAKER_HEADER_BYTES = 18
    private const val MICROPHONE_HEADER_BYTES = 10
    private const val U32_MASK = 0xFFFF_FFFFL

    fun parseSpeaker(message: ByteArray): SpeakerRecord? {
        if (message.size <= SPEAKER_HEADER_BYTES || message[0] != AUDIO_MESSAGE || message[1] != SPEAKER_KIND) return null
        val header = ByteBuffer.wrap(message)
        return SpeakerRecord(
            stream = header.getInt(2).toLong() and U32_MASK,
            sequence = header.getInt(6).toLong() and U32_MASK,
            playAtNs = header.getLong(10),
            opus = message.copyOfRange(SPEAKER_HEADER_BYTES, message.size),
        )
    }

    fun microphoneRecord(stream: Int, sequence: Int, opus: ByteArray, length: Int): ByteArray {
        val record = ByteBuffer.allocate(MICROPHONE_HEADER_BYTES + length)
        record.put(AUDIO_MESSAGE).put(MICROPHONE_KIND).putInt(stream).putInt(sequence).put(opus, 0, length)
        return record.array()
    }

    @WorkerThread
    fun sendState(laptop: String, speaker: String, microphone: String, latencyMs: Int) {
        val body = buildJsonObject {
            put("speaker", speaker)
            put("microphone", microphone)
            put("outputLatencyMs", latencyMs)
        }
        val message = buildJsonObject {
            put("id", System.currentTimeMillis())
            put("type", STATE)
            put("body", body)
        }
        runCatching { Core.ask("send", "device" to laptop, "message" to message.toString()) }
            .onFailure { Log.w(TAG, "couldn't send the sound state", it) }
    }
}
