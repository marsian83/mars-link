package org.kde.kdeconnect.backends.mars.display

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Decoder(private val surface: Surface, private val events: Events) {
    interface Events {
        fun shown(stream: Long, frame: Long)

        fun wantPicture()
    }

    private val thread = HandlerThread("mars-link display decoder", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)

    private var codec: MediaCodec? = null
    private var stream = NO_STREAM
    private var width = 0
    private var height = 0
    private var waitingForKey = true
    private var askedAt = 0L
    private var held: Frame? = null
    private var passedOver = 0L
    private val inputs = ArrayDeque<Int>()
    private val inFlight = ArrayDeque<Long>()

    fun start() {
        handler.post(::askForPicture)
    }

    fun offer(frame: Frame) {
        handler.post { take(frame) }
    }

    fun askAgain() {
        handler.post {
            held?.let(::passOver)
            held = null
            askForPicture()
        }
    }

    fun release() {
        val done = CountDownLatch(1)
        handler.post {
            closeCodec()
            done.countDown()
        }
        done.await(RELEASE_WAIT_MS, TimeUnit.MILLISECONDS)
        thread.quitSafely()
    }

    private fun take(frame: Frame) {
        val fits = codec != null && frame.stream == stream && frame.width == width && frame.height == height
        if (!fits && !frame.keyframe) {
            passOver(frame)
            askIfDue()
            return
        }
        if (!fits && !configure(frame)) {
            passOver(frame)
            askForPicture()
            return
        }
        if (frame.keyframe) {
            waitingForKey = false
        } else if (waitingForKey) {
            passOver(frame)
            askIfDue()
            return
        }
        val index = inputs.removeFirstOrNull()
        if (index != null) {
            queue(index, frame)
            return
        }
        val waiting = held
        when {
            waiting == null -> held = frame
            frame.keyframe -> {
                held = null
                passOver(waiting)
                held = frame
            }
            waiting.keyframe -> {
                passOver(frame)
                askForPicture()
            }
            else -> {
                held = null
                passOver(waiting)
                passOver(frame)
                askForPicture()
            }
        }
    }

    private fun queue(index: Int, frame: Frame) {
        val codec = codec ?: return
        try {
            val buffer = codec.getInputBuffer(index)
            if (buffer == null || buffer.capacity() < frame.unitSize) {
                Log.w(TAG, "frame ${frame.number} doesn't fit an input buffer: ${frame.unitSize} bytes")
                inputs.addFirst(index)
                passOver(frame)
                askForPicture()
                return
            }
            buffer.clear()
            buffer.put(frame.message, Frame.HEADER, frame.unitSize)
            val flags = if (frame.keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            codec.queueInputBuffer(index, 0, frame.unitSize, frame.number, flags)
            inFlight.addLast(frame.number)
        } catch (failure: IllegalStateException) {
            fail(failure)
        }
    }

    private fun shown(frame: Long) {
        while (inFlight.firstOrNull()?.let { it <= frame } == true) inFlight.removeFirst()
        val upTo = if (inFlight.isEmpty() && held == null) maxOf(frame, passedOver) else frame
        events.shown(stream, upTo)
    }

    private fun passOver(frame: Frame) {
        if (frame.stream != stream || (inFlight.isEmpty() && held == null)) {
            events.shown(frame.stream, frame.number)
        } else {
            passedOver = maxOf(passedOver, frame.number)
        }
    }

    private fun askForPicture() {
        waitingForKey = true
        askedAt = SystemClock.elapsedRealtime()
        events.wantPicture()
    }

    private fun askIfDue() {
        if (SystemClock.elapsedRealtime() - askedAt >= ASK_AGAIN_MS) askForPicture()
    }

    private fun fail(failure: Throwable) {
        Log.w(TAG, "the decoder failed; starting over", failure)
        closeCodec()
        askForPicture()
    }

    private fun configure(frame: Frame): Boolean {
        closeCodec()
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, frame.width, frame.height).apply {
            setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(frame.width * frame.height, frame.unitSize))
            frame.parameterSets()?.let { (sps, pps) ->
                setByteBuffer(CSD_SPS, ByteBuffer.wrap(sps))
                setByteBuffer(CSD_PPS, ByteBuffer.wrap(pps))
            }
        }
        val opened = runCatching { open(format) }
            .recoverCatching {
                Log.w(TAG, "the decoder refused the operating rate; trying without", it)
                format.removeKey(MediaFormat.KEY_OPERATING_RATE)
                open(format)
            }
            .onFailure { Log.e(TAG, "no decoder for ${frame.width}x${frame.height}", it) }
            .getOrNull() ?: return false
        codec = opened
        stream = frame.stream
        width = frame.width
        height = frame.height
        passedOver = 0L
        Log.i(TAG, "decoding stream $stream at ${width}x$height with ${opened.name}")
        return true
    }

    private fun open(format: MediaFormat): MediaCodec {
        val name = pick(format.getInteger(MediaFormat.KEY_WIDTH), format.getInteger(MediaFormat.KEY_HEIGHT))
        val created = name?.let(MediaCodec::createByCodecName) ?: MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            created.setCallback(Callback(created), handler)
            created.configure(format, surface, null, 0)
            created.start()
        } catch (failure: Exception) {
            created.release()
            throw failure
        }
        return created
    }

    private fun pick(width: Int, height: Int): String? =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { info -> !info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) } }
            .filter { info -> capabilities(info)?.videoCapabilities?.isSizeSupported(width, height) == true }
            .sortedWith(compareByDescending<MediaCodecInfo> { lowLatency(it) }.thenByDescending { it.isHardwareAccelerated })
            .firstOrNull()?.name

    private fun capabilities(info: MediaCodecInfo) =
        runCatching { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrNull()

    private fun lowLatency(info: MediaCodecInfo) =
        capabilities(info)?.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency) == true

    private fun closeCodec() {
        val last = listOfNotNull(inFlight.lastOrNull(), held?.number, passedOver.takeIf { it > 0 }).maxOrNull()
        if (stream != NO_STREAM && last != null) events.shown(stream, last)
        codec?.let { closing ->
            runCatching { closing.stop() }
            runCatching { closing.release() }
        }
        codec = null
        stream = NO_STREAM
        held = null
        passedOver = 0L
        inputs.clear()
        inFlight.clear()
        waitingForKey = true
    }

    private inner class Callback(private val owner: MediaCodec) : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
            if (owner !== this@Decoder.codec) return
            val waiting = held
            if (waiting == null) {
                inputs.addLast(index)
            } else {
                held = null
                queue(index, waiting)
            }
        }

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (owner !== this@Decoder.codec) return
            try {
                codec.releaseOutputBuffer(index, true)
            } catch (failure: IllegalStateException) {
                fail(failure)
                return
            }
            shown(info.presentationTimeUs)
        }

        override fun onError(codec: MediaCodec, failure: MediaCodec.CodecException) {
            if (owner !== this@Decoder.codec) return
            fail(failure)
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
            Log.d(TAG, "decoder output: $format")
        }
    }

    private companion object {
        const val TAG = "MarsLink/Decoder"
        const val NO_STREAM = -1L
        const val ASK_AGAIN_MS = 1_000L
        const val RELEASE_WAIT_MS = 1_000L
        const val CSD_SPS = "csd-0"
        const val CSD_PPS = "csd-1"
    }
}
