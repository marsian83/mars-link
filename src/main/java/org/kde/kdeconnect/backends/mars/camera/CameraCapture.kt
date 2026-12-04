package org.kde.kdeconnect.backends.mars.camera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.util.Range
import android.view.OrientationEventListener
import android.view.Surface
import androidx.core.content.getSystemService
import com.marslinux.link.LinkCore
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

class Lens(val name: String, val id: String, val sensorDegrees: Int, val front: Boolean)

class CameraCapture(
    context: Context,
    private val laptop: String,
    private val lens: Lens,
    private val request: CameraRequest,
    private val bitRate: Int,
    private val events: Events,
) {
    interface Events {
        fun opened(capture: CameraCapture)

        fun lost(capture: CameraCapture, busy: Boolean)
    }

    private val manager = context.applicationContext.getSystemService<CameraManager>()
    private val thread = HandlerThread("mars-link camera", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val onHandler = Executor { handler.post(it) }
    private val gate = FrameGate()
    private val orientation = object : OrientationEventListener(context.applicationContext) {
        override fun onOrientationChanged(degrees: Int) {
            if (degrees != ORIENTATION_UNKNOWN) deviceDegrees = degrees
        }
    }

    @Volatile
    private var deviceDegrees = 0

    @Volatile
    private var closed = false
    @Volatile
    private var encoder: MediaCodec? = null
    private var input: Surface? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var config: ByteArray? = null
    private var frame = 0L

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val cameras = manager ?: return false
        return try {
            val characteristics = cameras.getCameraCharacteristics(lens.id)
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = codec
            val size = pickSize(characteristics, codec) ?: return fail("no size both the camera and the encoder take")
            val fps = pickFps(characteristics)
            configure(codec, size)
            input = codec.createInputSurface()
            codec.start()
            orientation.enable()
            cameras.openCamera(lens.id, onHandler, Opening(fps))
            Log.i(TAG, "opening the ${lens.name} camera at ${size.first}x${size.second}, $fps fps, ${bitRate / BITS_PER_MEGABIT} Mb/s")
            true
        } catch (failed: Exception) {
            fail("the camera wouldn't open", failed)
        }
    }

    fun stop() {
        closed = true
        orientation.disable()
        val released = CountDownLatch(1)
        val posted = handler.post {
            release()
            released.countDown()
        }
        if (!posted || !released.await(STOP_WAIT_MS, TimeUnit.MILLISECONDS)) release()
        thread.quitSafely()
    }

    @Synchronized
    private fun release() {
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        encoder?.let {
            runCatching { it.stop() }
            it.release()
        }
        encoder = null
        input?.release()
        input = null
    }

    fun keyframe() {
        val codec = encoder ?: return
        runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
    }

    fun acked(frame: Long) = gate.acked(frame)

    private fun fail(why: String, error: Throwable? = null): Boolean {
        Log.w(TAG, why, error)
        stop()
        return false
    }

    private fun pickSize(characteristics: CameraCharacteristics, codec: MediaCodec): Pair<Int, Int>? {
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
        val video = codec.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities ?: return null
        val frameNs = NANOS_PER_SECOND / request.fps
        val sizes = map.getOutputSizes(MediaCodec::class.java).orEmpty()
            .filter { video.isSizeSupported(it.width, it.height) }
            .filter { map.getOutputMinFrameDuration(MediaCodec::class.java, it) <= frameNs }
            .map { it.width to it.height }
        return CameraChoice.size(sizes, request.width, request.height)
    }

    private fun pickFps(characteristics: CameraCharacteristics): Range<Int>? {
        val ranges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        val picked = CameraChoice.fpsRange(ranges.map { it.lower to it.upper }, request.fps) ?: return null
        return Range(picked.first, picked.second)
    }

    private fun configure(codec: MediaCodec, size: Pair<Int, Int>) {
        val encoding = codec.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).encoderCapabilities
        val cbr = encoding?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) == true
        try {
            codec.setCallback(Encoded(), handler)
            codec.configure(format(size, cbr, lowLatency = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (refused: RuntimeException) {
            Log.i(TAG, "the encoder refused the low-latency keys, trying without", refused)
            codec.reset()
            codec.setCallback(Encoded(), handler)
            codec.configure(format(size, cbr, lowLatency = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
    }

    private fun format(size: Pair<Int, Int>, cbr: Boolean, lowLatency: Boolean) =
        MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.first, size.second).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, request.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEYFRAME_SECONDS)
            if (cbr) setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            if (lowLatency) {
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_LATENCY, 1)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
            }
        }

    private fun rotation() = CameraChoice.rotation(lens.sensorDegrees, deviceDegrees, lens.front)

    private fun lose(busy: Boolean) {
        if (closed) return
        closed = true
        events.lost(this, busy)
    }

    private fun send(output: ByteBuffer, keyframe: Boolean, captureUs: Long) {
        val number = frame++
        if (gate.admit(keyframe)) {
            val prefix = config.takeIf { keyframe && !CameraChoice.startsWithSps(output) }
            val record = CameraPackets.frameRecord(keyframe, rotation(), number, captureUs, prefix, output)
            gate.delivered(number, keyframe, LinkCore.sendRecord(laptop, record))
        }
        if (gate.wantsSync(number)) keyframe()
    }

    private inner class Opening(private val fps: Range<Int>?) : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            if (closed) {
                camera.close()
                return
            }
            device = camera
            val surface = input ?: return lose(busy = true)
            try {
                val outputs = listOf(OutputConfiguration(surface))
                camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, onHandler, Configuring(camera, surface, fps)))
            } catch (failed: Exception) {
                Log.w(TAG, "the capture session wouldn't start", failed)
                lose(busy = true)
            }
        }

        override fun onDisconnected(camera: CameraDevice) {
            Log.i(TAG, "another app took the camera")
            camera.close()
            lose(busy = true)
        }

        override fun onError(camera: CameraDevice, error: Int) {
            Log.w(TAG, "the camera failed with $error")
            camera.close()
            lose(busy = error != ERROR_CAMERA_DISABLED)
        }
    }

    private inner class Configuring(
        private val camera: CameraDevice,
        private val surface: Surface,
        private val fps: Range<Int>?,
    ) : CameraCaptureSession.StateCallback() {
        override fun onConfigured(configured: CameraCaptureSession) {
            if (closed) {
                configured.close()
                return
            }
            session = configured
            try {
                val repeating = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                    addTarget(surface)
                    set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                    if (fps != null) set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
                }
                configured.setRepeatingRequest(repeating.build(), null, handler)
                events.opened(this@CameraCapture)
            } catch (failed: Exception) {
                Log.w(TAG, "the camera wouldn't start capturing", failed)
                lose(busy = true)
            }
        }

        override fun onConfigureFailed(configured: CameraCaptureSession) {
            Log.w(TAG, "the camera refused the capture session")
            lose(busy = true)
        }
    }

    private inner class Encoded : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            try {
                val output = codec.getOutputBuffer(index)
                if (output != null && info.size > 0) {
                    output.position(info.offset).limit(info.offset + info.size)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        config = ByteArray(info.size).also(output::get)
                    } else if (!closed) {
                        send(output, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0, info.presentationTimeUs)
                    }
                }
                codec.releaseOutputBuffer(index, false)
            } catch (stopped: IllegalStateException) {
                Log.w(TAG, "the video encoder stopped under a frame", stopped)
            }
        }

        override fun onError(codec: MediaCodec, error: MediaCodec.CodecException) {
            Log.w(TAG, "the video encoder failed", error)
            lose(busy = true)
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
    }

    companion object {
        private const val TAG = "MarsLink/Camera"
        private const val KEYFRAME_SECONDS = 2
        private const val NANOS_PER_SECOND = 1_000_000_000L
        private const val BITS_PER_MEGABIT = 1_000_000
        private const val STOP_WAIT_MS = 2_000L
    }
}
