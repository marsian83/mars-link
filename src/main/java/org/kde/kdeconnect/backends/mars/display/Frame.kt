package org.kde.kdeconnect.backends.mars.display

class Frame(
    val keyframe: Boolean,
    val stream: Long,
    val number: Long,
    val width: Int,
    val height: Int,
    val capturedAtUs: Long,
    val message: ByteArray,
) {
    val unitSize: Int
        get() = message.size - HEADER

    fun parameterSets(): Pair<ByteArray, ByteArray>? {
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        nalUnits(message, HEADER).forEach { unit ->
            when (message[unit.first].toInt() and NAL_TYPE) {
                NAL_SPS -> if (sps == null) sps = START_CODE + message.copyOfRange(unit.first, unit.last + 1)
                NAL_PPS -> if (pps == null) pps = START_CODE + message.copyOfRange(unit.first, unit.last + 1)
            }
        }
        return sps?.let { found -> pps?.let { found to it } }
    }

    companion object {
        const val KIND: Byte = 2
        const val HEADER = 22
        private const val KEYFRAME = 1
        private const val NAL_TYPE = 0x1f
        private const val NAL_SPS = 7
        private const val NAL_PPS = 8
        private val START_CODE = byteArrayOf(0, 0, 0, 1)

        fun parse(message: ByteArray): Frame? {
            if (message.size <= HEADER || message[0] != KIND) return null
            return Frame(
                keyframe = message[1].toInt() and KEYFRAME != 0,
                stream = number(message, 2, 4),
                number = number(message, 6, 4),
                width = number(message, 10, 2).toInt(),
                height = number(message, 12, 2).toInt(),
                capturedAtUs = number(message, 14, 8),
                message = message,
            )
        }

        fun nalUnits(bytes: ByteArray, from: Int): List<IntRange> {
            val starts = mutableListOf<Int>()
            var at = from
            while (at + 2 < bytes.size) {
                if (bytes[at] == ZERO && bytes[at + 1] == ZERO && bytes[at + 2] == ONE) {
                    starts.add(at + 3)
                    at += 3
                } else {
                    at++
                }
            }
            return starts.mapIndexedNotNull { index, start ->
                var end = if (index + 1 < starts.size) starts[index + 1] - 3 else bytes.size
                while (end > start && bytes[end - 1] == ZERO) end--
                if (end > start) start until end else null
            }
        }

        private const val ZERO: Byte = 0
        private const val ONE: Byte = 1

        private fun number(bytes: ByteArray, at: Int, size: Int): Long =
            (at until at + size).fold(0L) { value, index -> (value shl Byte.SIZE_BITS) or (bytes[index].toLong() and 0xff) }
    }
}
