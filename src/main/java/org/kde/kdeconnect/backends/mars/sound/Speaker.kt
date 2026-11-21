package org.kde.kdeconnect.backends.mars.sound

import android.util.Log

object Speaker : SpeakerOutput.Events {
    private const val TAG = "MarsLink/Sound"
    private const val HOLDER = "speaker"
    private const val NO_STREAM = -1L
    private const val DECODE_MARGIN_MS = 30

    private val lock = Any()
    private var output: SpeakerOutput? = null
    private var decoder: OpusDecoder? = null
    private var stream = NO_STREAM
    private var nextSequence = 0L

    fun onRecord(message: ByteArray) {
        val record = SoundPackets.parseSpeaker(message) ?: return
        if (!Sound.speakerMayPlay()) return
        synchronized(lock) {
            val sink = output?.takeIf(SpeakerOutput::alive) ?: start()
            sink.touch()
            if (stream != record.stream) {
                decoder?.release()
                decoder = openDecoder(sink)
                stream = record.stream
            } else if (record.sequence != nextSequence) {
                sink.gaps++
            }
            nextSequence = record.sequence + 1
            if (decoder?.feed(record.opus, record.playAtNs) != true) sink.refused++
        }
    }

    override fun playing() = Sound.speaker(Sound.PLAYING)

    override fun latency(ms: Int) = Sound.latency(ms + DECODE_MARGIN_MS)

    override fun ended(output: SpeakerOutput) {
        synchronized(lock) {
            if (this.output !== output) return
            this.output = null
            closeDecoder()
        }
        SoundLock.release(HOLDER)
        Sound.speaker(Sound.IDLE)
    }

    private fun start(): SpeakerOutput {
        closeDecoder()
        SoundLock.hold(HOLDER)
        return SpeakerOutput(Sound.context, this).also {
            output = it
            it.start()
        }
    }

    private fun closeDecoder() {
        decoder?.release()
        decoder = null
        stream = NO_STREAM
    }

    private fun openDecoder(sink: SpeakerOutput): OpusDecoder? = try {
        OpusDecoder(sink::offer)
    } catch (failed: java.io.IOException) {
        Log.e(TAG, "no opus decoder", failed)
        null
    } catch (failed: IllegalArgumentException) {
        Log.e(TAG, "no opus decoder", failed)
        null
    } catch (failed: IllegalStateException) {
        Log.e(TAG, "the opus decoder wouldn't start", failed)
        null
    }
}
