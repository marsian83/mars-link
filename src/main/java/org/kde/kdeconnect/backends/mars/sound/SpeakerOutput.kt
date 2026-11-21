package org.kde.kdeconnect.backends.mars.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.kde.kdeconnect.backends.mars.BluetoothHid

class SpeakerOutput(private val context: Context?, private val events: Events) : Thread("mars-link speaker") {
    interface Events {
        fun playing()

        fun latency(ms: Int)

        fun ended(output: SpeakerOutput)
    }

    private val queue = ArrayBlockingQueue<PcmBlock>(QUEUE_BLOCKS)
    private val finished = AtomicBoolean()

    @Volatile
    private var lastPacketNs = System.nanoTime()

    val alive: Boolean
        get() = !finished.get()

    fun touch() {
        lastPacketNs = System.nanoTime()
    }

    @Volatile
    var refused = 0

    @Volatile
    var gaps = 0

    @Volatile
    private var offered = 0

    @Volatile
    private var late = 0

    fun offer(block: PcmBlock) {
        if (finished.get()) return
        offered++
        val now = System.nanoTime()
        if (block.endNs < now) {
            late++
            return
        }
        while (!queue.offer(block)) queue.poll()
    }

    override fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        events.playing()
        try {
            play()
        } catch (failed: RuntimeException) {
            Log.e(TAG, "the speaker output stopped", failed)
        }
        finished.set(true)
        events.ended(this)
    }

    private fun play() {
        val track = open() ?: return
        try {
            val sync = SpeakerSync()
            val out = ShortArray(CHUNK_FRAMES * Audio.CHANNELS)
            val stamp = AudioTimestamp()
            var stampFrames = 0L
            var stampNs = 0L
            var stamped = false
            var written = 0L
            var latencyNs = 0.0
            var reportedMs = 0
            var underruns = 0
            var bufferFrames = track.bufferSizeInFrames
            track.addOnRoutingChangedListener({ _ -> avoidLaptop(track) }, Handler(Looper.getMainLooper()))
            track.play()
            avoidLaptop(track)
            var nextStatsNs = System.nanoTime() + STATS_EVERY_NS
            while (System.nanoTime() - lastPacketNs < IDLE_NS) {
                generateSequence { queue.poll() }.forEach(sync::push)
                if (track.getTimestamp(stamp) && stamp.framePosition > 0) {
                    stampFrames = stamp.framePosition
                    stampNs = stamp.nanoTime
                    stamped = true
                }
                if (stamped) {
                    val heard = stampNs + ((written - stampFrames) * Audio.FRAME_NS).toLong()
                    val ahead = heard - System.nanoTime()
                    if (ahead in 0..MAX_LATENCY_NS) {
                        latencyNs = if (latencyNs == 0.0) ahead.toDouble() else latencyNs + (ahead - latencyNs) * LATENCY_SMOOTHING
                        val ms = (latencyNs / Audio.NANOS_PER_MILLI).toInt()
                        if (abs(ms - reportedMs) >= LATENCY_STEP_MS || reportedMs == 0) {
                            reportedMs = ms
                            events.latency(ms)
                        }
                    }
                    sync.render(out, CHUNK_FRAMES, heard)
                } else {
                    out.fill(0)
                }
                if (System.nanoTime() >= nextStatsNs) {
                    nextStatsNs += STATS_EVERY_NS
                    Log.i(TAG, "speaker: blocks $offered, late $late, refused $refused, realigned ${sync.realignments} (jump ${sync.causes[SpeakerSync.CAUSE_JUMP]}, empty ${sync.causes[SpeakerSync.CAUSE_EMPTY]}, far ${sync.causes[SpeakerSync.CAUSE_FAR]}, full ${sync.causes[SpeakerSync.CAUSE_FULL]}, largest jump ${sync.largestJumpNs / 1000} us), gaps $gaps, error ${sync.errorNs / 1000} us, rate ${"%.0f".format(sync.rateOffsetPpm)} ppm, underruns $underruns, ahead $reportedMs ms")
                }
                if (track.write(out, 0, out.size, AudioTrack.WRITE_BLOCKING) < 0) return
                written += CHUNK_FRAMES
                if (track.underrunCount > underruns) {
                    underruns = track.underrunCount
                    bufferFrames = min(bufferFrames + CHUNK_FRAMES, MAX_BUFFER_FRAMES)
                    track.setBufferSizeInFrames(bufferFrames)
                    Log.i(TAG, "speaker underrun $underruns, buffer now $bufferFrames frames")
                }
            }
        } finally {
            track.release()
        }
    }

    private fun avoidLaptop(track: AudioTrack) {
        val routed = track.routedDevice ?: return
        if (routed.type !in BLUETOOTH_OUTPUTS || routed.address.uppercase() !in BluetoothHid.laptopAddresses()) return
        val builtIn = context?.getSystemService(AudioManager::class.java)
            ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            ?: return
        Log.i(TAG, "the media output is the laptop itself; playing on the built-in speaker")
        track.preferredDevice = builtIn
    }

    private fun open(): AudioTrack? {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(Audio.SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        val minimumBytes = AudioTrack.getMinBufferSize(Audio.SAMPLE_RATE_HZ, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setBufferSizeInBytes(max(minimumBytes, START_BUFFER_FRAMES * FRAME_BYTES))
            .build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return null
        }
        track.setBufferSizeInFrames(min(max(START_BUFFER_FRAMES, minimumBytes / FRAME_BYTES), track.bufferCapacityInFrames))
        Log.i(TAG, "speaker track ${track.bufferSizeInFrames} of ${track.bufferCapacityInFrames} frames, low latency ${track.performanceMode == AudioTrack.PERFORMANCE_MODE_LOW_LATENCY}")
        return track
    }

    companion object {
        private const val TAG = "MarsLink/Sound"
        private const val QUEUE_BLOCKS = 64
        private const val CHUNK_FRAMES = 240
        private const val FRAME_BYTES = Audio.CHANNELS * Short.SIZE_BYTES
        private const val START_BUFFER_FRAMES = 960
        private const val MAX_BUFFER_FRAMES = 3_840
        private const val IDLE_NS = 3_000_000_000L
        private const val MAX_LATENCY_NS = 1_000_000_000L
        private const val LATENCY_SMOOTHING = 0.02
        private const val LATENCY_STEP_MS = 3
        private const val STATS_EVERY_NS = 10_000_000_000L
        private val BLUETOOTH_OUTPUTS = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST,
        )
    }
}
