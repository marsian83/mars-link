package org.kde.kdeconnect.backends.mars.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class SpeakerSyncTest {
    private val blockFrames = 480
    private val blockNs = 10_000_000L
    private val chunkFrames = 240
    private val startNs = 5_000_000_000L
    private val settledChunks = 400

    private class Run(val sync: SpeakerSync, val worstLateError: Long, val finalError: Long)

    private fun block(index: Int, playAtNs: Long): PcmBlock {
        val samples = ShortArray(blockFrames * Audio.CHANNELS)
        for (frame in 0 until blockFrames) {
            val value = (sin((index * blockFrames + frame) * 0.05) * 8000).toInt().toShort()
            samples[frame * 2] = value
            samples[frame * 2 + 1] = value
        }
        return PcmBlock(playAtNs, samples)
    }

    private fun simulate(
        seconds: Int,
        hardwareDrift: Double,
        offsetNs: Long,
        lost: IntRange = IntRange.EMPTY,
        retimedAtBlock: Int = -1,
        retimeNs: Long = 0,
    ): Run {
        val sync = SpeakerSync()
        val out = ShortArray(chunkFrames * Audio.CHANNELS)
        var written = 0L
        var nextBlock = 0
        var worst = 0L
        val chunks = seconds * Audio.SAMPLE_RATE_HZ / chunkFrames
        for (chunk in 0 until chunks) {
            val heard = startNs + (written * Audio.FRAME_NS / (1 + hardwareDrift)).toLong()
            val now = heard - 40_000_000L
            while (true) {
                val shift = if (retimedAtBlock in 0..nextBlock) retimeNs else 0L
                val playAt = startNs + nextBlock * blockNs + offsetNs + shift
                if (playAt >= now + 150_000_000L) break
                if (nextBlock !in lost) sync.push(block(nextBlock, playAt))
                nextBlock++
            }
            sync.render(out, chunkFrames, heard)
            written += chunkFrames
            if (chunk > chunks - settledChunks) worst = maxOf(worst, abs(sync.errorNs))
        }
        return Run(sync, worst, sync.errorNs)
    }

    @Test
    fun aLargeStartingOffsetIsFixedAtOnce() {
        val run = simulate(seconds = 6, hardwareDrift = 0.0, offsetNs = 500_000_000L)
        assertTrue("error ${run.finalError}", abs(run.finalError) < 1_000_000L)
    }

    @Test
    fun anInputAlreadyLateIsCutIntoAtOnce() {
        val run = simulate(seconds = 6, hardwareDrift = 0.0, offsetNs = -30_000_000L)
        assertTrue("error ${run.finalError}", abs(run.finalError) < 1_000_000L)
    }

    @Test
    fun aFastClockIsFollowedByResampling() {
        val run = simulate(seconds = 40, hardwareDrift = 150e-6, offsetNs = 100_000_000L)
        assertTrue("worst ${run.worstLateError}", run.worstLateError < 1_000_000L)
        assertTrue("ppm ${run.sync.rateOffsetPpm}", abs(run.sync.rateOffsetPpm + 150.0) < 40.0)
    }

    @Test
    fun aSlowClockIsFollowedByResampling() {
        val run = simulate(seconds = 40, hardwareDrift = -300e-6, offsetNs = 100_000_000L)
        assertTrue("worst ${run.worstLateError}", run.worstLateError < 1_000_000L)
    }

    @Test
    fun lostPacketsBecomeSilenceInPlaceAndStaySynced() {
        val run = simulate(seconds = 8, hardwareDrift = 0.0, offsetNs = 100_000_000L, lost = 300..303)
        assertTrue("worst ${run.worstLateError}", run.worstLateError < 1_000_000L)
    }

    @Test
    fun aLaptopClockStepIsFollowed() {
        val run = simulate(seconds = 10, hardwareDrift = 0.0, offsetNs = 100_000_000L, retimedAtBlock = 400, retimeNs = 7_000_000L)
        assertTrue("worst ${run.worstLateError}", run.worstLateError < 1_000_000L)
    }

    @Test
    fun aSteadyStreamIsNotRealignedAgain() {
        val run = simulate(seconds = 20, hardwareDrift = 50e-6, offsetNs = 100_000_000L)
        assertTrue("realignments ${run.sync.realignments}", run.sync.realignments <= 2)
    }

    @Test
    fun silenceFillsWhatTheInputCannotCover() {
        val sync = SpeakerSync()
        val out = ShortArray(chunkFrames * Audio.CHANNELS) { 7 }
        sync.render(out, chunkFrames, startNs)
        assertEquals(0, out.count { it.toInt() != 0 })
    }
}
