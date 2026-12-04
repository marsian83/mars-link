package org.kde.kdeconnect.backends.mars.sound

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.core.content.getSystemService
import com.marslinux.link.LinkCore
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

class MicrophoneCapture(context: Context, private val laptop: String, private val events: Events) {
    interface Events {
        fun silenced(silenced: Boolean)

        fun failed()
    }

    private val audio = context.applicationContext.getSystemService<AudioManager>()
    private val stream = System.nanoTime().toInt()
    private val freeInputs = ConcurrentLinkedQueue<Int>()
    private val encoderThread = HandlerThread("mars-link opus encoder", Process.THREAD_PRIORITY_URGENT_AUDIO)
    private var record: AudioRecord? = null
    private var encoder: MediaCodec? = null
    private var reader: Thread? = null
    private var sequence = 0

    @Volatile
    private var running = false

    private val watcher = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            val session = record?.audioSessionId ?: return
            configs.firstOrNull { it.clientAudioSessionId == session }?.let { events.silenced(it.isClientSilenced) }
        }
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(Audio.SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val minimumBytes = AudioRecord.getMinBufferSize(Audio.SAMPLE_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return try {
            val source = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minimumBytes, BUFFER_FRAMES * Short.SIZE_BYTES))
                .build()
            if (source.state != AudioRecord.STATE_INITIALIZED) {
                source.release()
                return false
            }
            record = source
            openEncoder()
            audio?.registerAudioRecordingCallback(watcher, Handler(Looper.getMainLooper()))
            running = true
            source.startRecording()
            reader = thread(name = "mars-link microphone", priority = Thread.MAX_PRIORITY) { read(source) }
            true
        } catch (failed: RuntimeException) {
            Log.w(TAG, "the microphone wouldn't open", failed)
            stop()
            false
        }
    }

    fun stop() {
        running = false
        audio?.unregisterAudioRecordingCallback(watcher)
        reader?.join(JOIN_MS)
        reader = null
        record?.let {
            runCatching { it.stop() }
            it.release()
        }
        record = null
        encoder?.let {
            runCatching { it.stop() }
            it.release()
        }
        encoder = null
        encoderThread.quitSafely()
    }

    private fun openEncoder() {
        encoderThread.start()
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, Audio.SAMPLE_RATE_HZ, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
        }
        codec.setCallback(Callback(), Handler(encoderThread.looper))
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        encoder = codec
    }

    private fun read(source: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val pcm = ShortArray(CHUNK_FRAMES)
        while (running) {
            val read = source.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
            if (read < 0) {
                running = false
                events.failed()
                return
            }
            val codec = encoder ?: return
            val index = awaitInput() ?: continue
            try {
                val input = codec.getInputBuffer(index) ?: continue
                input.clear()
                input.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm, 0, read)
                codec.queueInputBuffer(index, 0, read * Short.SIZE_BYTES, System.nanoTime() / Audio.NANOS_PER_MICRO, 0)
            } catch (stopped: IllegalStateException) {
                return
            }
        }
    }

    private fun awaitInput(): Int? {
        repeat(INPUT_TRIES) {
            freeInputs.poll()?.let { return it }
            Thread.sleep(INPUT_RETRY_MS)
        }
        return null
    }

    private inner class Callback : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
            freeInputs.add(index)
        }

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            try {
                val output = codec.getOutputBuffer(index)
                if (output != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val opus = ByteArray(info.size)
                    output.position(info.offset).limit(info.offset + info.size)
                    output.get(opus)
                    LinkCore.sendRecord(laptop, SoundPackets.microphoneRecord(stream, sequence++, opus, opus.size))
                }
                codec.releaseOutputBuffer(index, false)
            } catch (stopped: IllegalStateException) {
                Log.w(TAG, "the opus encoder stopped under a packet", stopped)
            }
        }

        override fun onError(codec: MediaCodec, error: MediaCodec.CodecException) {
            Log.w(TAG, "the opus encoder failed", error)
            events.failed()
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
    }

    companion object {
        private const val TAG = "MarsLink/Sound"
        private const val BIT_RATE = 64_000
        private const val CHUNK_FRAMES = 960
        private const val BUFFER_FRAMES = CHUNK_FRAMES * 4
        private const val JOIN_MS = 500L
        private const val INPUT_TRIES = 10
        private const val INPUT_RETRY_MS = 2L
    }
}
