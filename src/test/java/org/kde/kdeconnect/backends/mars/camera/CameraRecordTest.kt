package org.kde.kdeconnect.backends.mars.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class CameraRecordTest {
    private val sps = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1f)
    private val idr = byteArrayOf(0, 0, 0, 1, 0x65, 0x11, 0x22)
    private val slice = byteArrayOf(0, 0, 1, 0x41, 0x33)

    @Test
    fun packsTheHeaderBigEndian() {
        val record = CameraPackets.frameRecord(true, 270, 0x01020304L, 0x0A0B0C0D0E0F1011L, null, ByteBuffer.wrap(idr))
        val header = byteArrayOf(
            4, 1,
            0x01, 0x0E,
            0x01, 0x02, 0x03, 0x04,
            0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11,
        )
        assertArrayEquals(header + idr, record)
    }

    @Test
    fun aDeltaFrameHasNoKeyframeFlag() {
        val record = CameraPackets.frameRecord(false, 0, 7, 0, null, ByteBuffer.wrap(slice))
        assertEquals(0.toByte(), record[1])
        assertEquals(CameraPackets.HEADER_BYTES + slice.size, record.size)
    }

    @Test
    fun putsTheConfigBeforeTheAccessUnit() {
        val record = CameraPackets.frameRecord(true, 90, 0, 0, sps, ByteBuffer.wrap(idr))
        assertArrayEquals(sps + idr, record.copyOfRange(CameraPackets.HEADER_BYTES, record.size))
    }

    @Test
    fun readsOnlyTheBufferWindow() {
        val buffer = ByteBuffer.wrap(byteArrayOf(9, 9) + slice + byteArrayOf(9))
        buffer.position(2).limit(2 + slice.size)
        val record = CameraPackets.frameRecord(false, 0, 0, 0, null, buffer)
        assertArrayEquals(slice, record.copyOfRange(CameraPackets.HEADER_BYTES, record.size))
    }

    @Test
    fun wrapsTheFrameNumberAtThirtyTwoBits() {
        val record = CameraPackets.frameRecord(false, 0, 0x1_0000_0005L, 0, null, ByteBuffer.wrap(slice))
        assertEquals(5, ByteBuffer.wrap(record).getInt(4))
    }

    @Test
    fun findsTheSequenceParameterSet() {
        assertTrue(CameraChoice.startsWithSps(ByteBuffer.wrap(sps + idr)))
        assertTrue(CameraChoice.startsWithSps(ByteBuffer.wrap(sps.copyOfRange(1, sps.size))))
        assertFalse(CameraChoice.startsWithSps(ByteBuffer.wrap(idr)))
        assertFalse(CameraChoice.startsWithSps(ByteBuffer.wrap(byteArrayOf(0, 1, 0x67))))
        assertFalse(CameraChoice.startsWithSps(ByteBuffer.wrap(byteArrayOf())))
    }
}
