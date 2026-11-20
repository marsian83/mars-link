package org.kde.kdeconnect.backends.mars.display

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameTest {
    private val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1f)
    private val pps = byteArrayOf(0x68, 0xce.toByte(), 0x3c, 0x80.toByte())
    private val slice = byteArrayOf(0x65, 0x11, 0x22, 0x00, 0x00, 0x03, 0x01)

    private fun header(keyframe: Boolean, stream: Long, frame: Long, width: Int, height: Int, at: Long) = byteArrayOf(
        Frame.KIND,
        (if (keyframe) 1 else 0).toByte(),
        (stream ushr 24).toByte(), (stream ushr 16).toByte(), (stream ushr 8).toByte(), stream.toByte(),
        (frame ushr 24).toByte(), (frame ushr 16).toByte(), (frame ushr 8).toByte(), frame.toByte(),
        (width ushr 8).toByte(), width.toByte(),
        (height ushr 8).toByte(), height.toByte(),
        (at ushr 56).toByte(), (at ushr 48).toByte(), (at ushr 40).toByte(), (at ushr 32).toByte(),
        (at ushr 24).toByte(), (at ushr 16).toByte(), (at ushr 8).toByte(), at.toByte(),
    )

    private val fourByteStart = byteArrayOf(0, 0, 0, 1)
    private val threeByteStart = byteArrayOf(0, 0, 1)

    @Test
    fun readsTheHeader() {
        val unit = fourByteStart + slice
        val message = header(true, 0xfedcba98L, 4_000_000_001L, 2560, 1600, 0x0102030405060708L) + unit
        val frame = Frame.parse(message)!!
        assertTrue(frame.keyframe)
        assertEquals(0xfedcba98L, frame.stream)
        assertEquals(4_000_000_001L, frame.number)
        assertEquals(2560, frame.width)
        assertEquals(1600, frame.height)
        assertEquals(0x0102030405060708L, frame.capturedAtUs)
        assertEquals(unit.size, frame.unitSize)
        assertArrayEquals(unit, frame.message.copyOfRange(Frame.HEADER, frame.message.size))
    }

    @Test
    fun deltaFramesAreNotKeyframes() {
        val frame = Frame.parse(header(false, 1, 2, 1080, 2400, 0) + fourByteStart + slice)!!
        assertFalse(frame.keyframe)
        assertEquals(2L, frame.number)
    }

    @Test
    fun refusesOtherMessages() {
        assertNull(Frame.parse(byteArrayOf()))
        assertNull(Frame.parse(header(true, 1, 1, 10, 10, 0)))
        val chunk = header(true, 1, 1, 10, 10, 0) + slice
        chunk[0] = 0
        assertNull(Frame.parse(chunk))
        chunk[0] = '{'.code.toByte()
        assertNull(Frame.parse(chunk))
    }

    @Test
    fun findsParameterSetsInAKeyframe() {
        val message = header(true, 1, 1, 1920, 1080, 0) + fourByteStart + sps + fourByteStart + pps + threeByteStart + slice
        val (foundSps, foundPps) = Frame.parse(message)!!.parameterSets()!!
        assertArrayEquals(fourByteStart + sps, foundSps)
        assertArrayEquals(fourByteStart + pps, foundPps)
    }

    @Test
    fun noParameterSetsInADelta() {
        val message = header(false, 1, 2, 1920, 1080, 0) + fourByteStart + slice
        assertNull(Frame.parse(message)!!.parameterSets())
    }

    @Test
    fun splitsUnitsAtBothStartCodes() {
        val bytes = byteArrayOf(9, 9) + fourByteStart + sps + threeByteStart + pps + fourByteStart + slice
        val units = Frame.nalUnits(bytes, 2).map { bytes.copyOfRange(it.first, it.last + 1) }
        assertEquals(3, units.size)
        assertArrayEquals(sps, units[0])
        assertArrayEquals(pps, units[1])
        assertArrayEquals(slice, units[2])
    }
}
