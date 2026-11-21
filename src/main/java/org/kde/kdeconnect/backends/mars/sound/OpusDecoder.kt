package org.kde.kdeconnect.backends.mars.sound

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OpusDecoder(private val onBlock: (PcmBlock) -> Unit) {
    private val thread = HandlerThread("mars-link opus decoder", Process.THREAD_PRIORITY_URGENT_AUDIO).apply { start() }
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
    private val handler = Handler(thread.looper)
    private val freeInputs = ArrayDeque<Int>()
    private val waiting = ArrayDeque<Packet>()
    private val playTimes = ArrayDeque<Long>()

    private class Packet(val opus: ByteArray, val playAtNs: Long)

    @Volatile
    private var released = false

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, Audio.SAMPLE_RATE_HZ, Audio.CHANNELS).apply {
            setByteBuffer("csd-0", head())
            setByteBuffer("csd-1", nanos(CODEC_DELAY_NS))
            setByteBuffer("csd-2", nanos(SEEK_PRE_ROLL_NS))
        }
        codec.setCallback(Callback(), handler)
        codec.configure(format, null, null, 0)
        codec.start()
    }

    fun feed(opus: ByteArray, playAtNs: Long): Boolean {
        if (released) return false
        return handler.post {
            if (waiting.size == MOST_WAITING) waiting.removeFirst()
            waiting.addLast(Packet(opus, playAtNs))
            drain()
        }
    }

    private fun drain() {
        while (!released && waiting.isNotEmpty() && freeInputs.isNotEmpty()) {
            val packet = waiting.removeFirst()
            val index = freeInputs.removeFirst()
            try {
                val input = codec.getInputBuffer(index) ?: continue
                input.clear()
                input.put(packet.opus)
                codec.queueInputBuffer(index, 0, packet.opus.size, packet.playAtNs / Audio.NANOS_PER_MICRO, 0)
                playTimes.addLast(packet.playAtNs)
            } catch (failed: IllegalStateException) {
                Log.w(TAG, "the opus decoder refused a packet", failed)
            }
        }
    }

    fun release() {
        released = true
        runCatching { codec.stop() }
        codec.release()
        thread.quitSafely()
    }

    private inner class Callback : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
            freeInputs.addLast(index)
            drain()
        }

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            try {
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val playAtNs = playTimes.removeFirstOrNull() ?: (info.presentationTimeUs * Audio.NANOS_PER_MICRO)
                    val output = codec.getOutputBuffer(index)
                    if (output != null && info.size > 0) {
                        output.position(info.offset).limit(info.offset + info.size)
                        val samples = ShortArray(info.size / Short.SIZE_BYTES)
                        output.order(ByteOrder.nativeOrder()).asShortBuffer().get(samples)
                        onBlock(PcmBlock(playAtNs, samples))
                    }
                }
                codec.releaseOutputBuffer(index, false)
            } catch (failed: IllegalStateException) {
                Log.w(TAG, "the opus decoder stopped under a block", failed)
            }
        }

        override fun onError(codec: MediaCodec, error: MediaCodec.CodecException) {
            Log.w(TAG, "the opus decoder failed", error)
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
    }

    companion object {
        private const val TAG = "MarsLink/Sound"
        private const val MOST_WAITING = 50
        private const val HEAD_BYTES = 19
        private const val HEAD_VERSION: Byte = 1
        private const val PRE_SKIP_SAMPLES: Short = 0
        private const val OUTPUT_GAIN: Short = 0
        private const val CHANNEL_MAPPING_FAMILY: Byte = 0
        private const val CODEC_DELAY_NS = 0L
        private const val SEEK_PRE_ROLL_NS = 80_000_000L
        private val MAGIC = "OpusHead".toByteArray(Charsets.US_ASCII)

        private fun head(): ByteBuffer = ByteBuffer.allocate(HEAD_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(MAGIC)
            put(HEAD_VERSION)
            put(Audio.CHANNELS.toByte())
            putShort(PRE_SKIP_SAMPLES)
            putInt(Audio.SAMPLE_RATE_HZ)
            putShort(OUTPUT_GAIN)
            put(CHANNEL_MAPPING_FAMILY)
            rewind()
        }

        private fun nanos(value: Long): ByteBuffer = ByteBuffer.allocate(Long.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            putLong(value)
            rewind()
        }
    }
}
