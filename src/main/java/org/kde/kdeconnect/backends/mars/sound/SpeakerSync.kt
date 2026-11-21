package org.kde.kdeconnect.backends.mars.sound

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class SpeakerSync {
    private class Anchor(val index: Long, val ns: Long, val jump: Boolean)

    private val ring = FloatArray(RING_FRAMES * Audio.CHANNELS)
    private val anchors = ArrayDeque<Anchor>()
    private var end = HISTORY_FRAMES.toLong()
    private var pos = end.toDouble()
    private var realigning = true
    private var farChunks = 0
    private val recent = LongArray(MEDIAN_CHUNKS)
    private var recentCount = 0
    private var recentNext = 0
    private var rateOffset = 0.0

    var errorNs = 0L
        private set

    var realignments = 0
        private set

    val causes = IntArray(CAUSES)

    var largestJumpNs = 0L

    val rateOffsetPpm: Double
        get() = rateOffset * PPM

    fun push(block: PcmBlock) {
        val frames = block.frames
        if (frames == 0) return
        if (end - pos.toLong() + frames > RING_FRAMES - HISTORY_FRAMES) {
            causes[CAUSE_FULL]++
            reset()
        }
        val expected = anchors.lastOrNull()?.let { it.ns + ((end - it.index) * Audio.FRAME_NS).toLong() }
        val jump = expected == null || abs(block.playAtNs - expected) > JUMP_NS
        if (expected != null && jump && abs(block.playAtNs - expected) > abs(largestJumpNs)) largestJumpNs = block.playAtNs - expected
        anchors.addLast(Anchor(end, block.playAtNs, jump))
        val base = end.toInt() and RING_MASK
        for (frame in 0 until frames) {
            val slot = ((base + frame) and RING_MASK) * Audio.CHANNELS
            for (channel in 0 until Audio.CHANNELS) {
                ring[slot + channel] = block.samples[frame * Audio.CHANNELS + channel] / PCM_SCALE
            }
        }
        end += frames
    }

    fun reset() {
        anchors.clear()
        pos = end.toDouble()
        startRealigning()
        rateOffset = 0.0
    }

    fun render(out: ShortArray, frames: Int, heardNs: Long) {
        var made = 0
        var observed = false
        while (made < frames) {
            advanceAnchors()
            if (anchors.isEmpty() || end - pos.toLong() < LOOKAHEAD_FRAMES) {
                if (!realigning) causes[CAUSE_EMPTY]++
                startRealigning()
                silence(out, made, frames - made)
                return
            }
            val error = heardNs + (made * Audio.FRAME_NS).toLong() - timeAtPosition()
            errorNs = error
            if (!realigning && !observed) {
                observed = true
                observe(error)
            }
            if (realigning) {
                if (abs(error) < EXIT_NS) {
                    realigning = false
                    clearHistory()
                } else if (error < 0) {
                    val count = min(frames - made, framesFor(-error))
                    silence(out, made, count)
                    made += count
                } else {
                    val available = (end - pos.toLong() - LOOKAHEAD_FRAMES + 1).toInt()
                    pos += min(framesFor(error), available)
                }
                continue
            }
            emit(out, made)
            made++
        }
    }

    private fun startRealigning() {
        if (!realigning) realignments++
        realigning = true
        clearHistory()
    }

    private fun clearHistory() {
        recentCount = 0
        recentNext = 0
        farChunks = 0
    }

    private fun advanceAnchors() {
        val at = pos.toLong()
        while (anchors.size > 1 && anchors[1].index <= at) {
            anchors.removeFirst()
            if (anchors.first().jump) {
                if (!realigning) causes[CAUSE_JUMP]++
                startRealigning()
            }
        }
    }

    private fun timeAtPosition(): Long {
        val anchor = anchors.first()
        return anchor.ns + ((pos - anchor.index) * Audio.FRAME_NS).toLong()
    }

    private fun observe(error: Long) {
        if (abs(error) > FAR_NS) {
            farChunks++
            if (farChunks >= FAR_CHUNKS) {
                causes[CAUSE_FAR]++
                startRealigning()
            }
            return
        }
        farChunks = 0
        recent[recentNext] = error
        recentNext = (recentNext + 1) % MEDIAN_CHUNKS
        recentCount = min(recentCount + 1, MEDIAN_CHUNKS)
        if (recentCount < MIN_CHUNKS) return
        val median = recent.copyOf(recentCount).sorted()[recentCount / 2] / Audio.NANOS_PER_SECOND.toDouble()
        val wanted = if (abs(median) < DEADBAND_S) 0.0 else (median / TAU_S).coerceIn(-MAX_RATE_OFFSET, MAX_RATE_OFFSET)
        rateOffset += (wanted - rateOffset) * SMOOTHING
    }

    private fun emit(out: ShortArray, at: Int) {
        val index = pos.toLong()
        val t = (pos - index).toFloat()
        for (channel in 0 until Audio.CHANNELS) {
            val p0 = sample(index - 1, channel)
            val p1 = sample(index, channel)
            val p2 = sample(index + 1, channel)
            val p3 = sample(index + 2, channel)
            val value = p1 + HALF * t * (p2 - p0 + t * (2f * p0 - 5f * p1 + 4f * p2 - p3 + t * (3f * (p1 - p2) + p3 - p0)))
            out[at * Audio.CHANNELS + channel] = (value * PCM_SCALE).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        pos += 1.0 + rateOffset
    }

    private fun sample(index: Long, channel: Int) = ring[(index.toInt() and RING_MASK) * Audio.CHANNELS + channel]

    private fun silence(out: ShortArray, from: Int, frames: Int) {
        out.fill(0, from * Audio.CHANNELS, (from + frames) * Audio.CHANNELS)
    }

    private fun framesFor(ns: Long) = max(1, (ns / Audio.FRAME_NS).roundToInt())

    companion object {
        const val RING_FRAMES = 65_536
        const val CAUSES = 4
        const val CAUSE_JUMP = 0
        const val CAUSE_EMPTY = 1
        const val CAUSE_FAR = 2
        const val CAUSE_FULL = 3
        private const val RING_MASK = RING_FRAMES - 1
        private const val HISTORY_FRAMES = 4
        private const val LOOKAHEAD_FRAMES = 4
        private const val JUMP_NS = 2_000_000L
        private const val EXIT_NS = 1_000_000L
        private const val FAR_NS = 20_000_000L
        private const val FAR_CHUNKS = 3
        private const val MEDIAN_CHUNKS = 32
        private const val MIN_CHUNKS = 8
        private const val DEADBAND_S = 0.0002
        private const val TAU_S = 2.0
        private const val MAX_RATE_OFFSET = 0.001
        private const val SMOOTHING = 0.05
        private const val PCM_SCALE = 32_768f
        private const val HALF = 0.5f
        private const val PPM = 1_000_000.0
    }
}
