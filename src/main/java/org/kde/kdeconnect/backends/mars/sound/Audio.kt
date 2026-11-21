package org.kde.kdeconnect.backends.mars.sound

object Audio {
    const val SAMPLE_RATE_HZ = 48_000
    const val CHANNELS = 2
    const val NANOS_PER_SECOND = 1_000_000_000L
    const val NANOS_PER_MICRO = 1_000L
    const val NANOS_PER_MILLI = 1_000_000L
    const val FRAME_NS = NANOS_PER_SECOND.toDouble() / SAMPLE_RATE_HZ
}

class PcmBlock(val playAtNs: Long, val samples: ShortArray) {
    val frames: Int
        get() = samples.size / Audio.CHANNELS

    val endNs: Long
        get() = playAtNs + (frames * Audio.FRAME_NS).toLong()
}
