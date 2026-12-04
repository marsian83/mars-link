package org.kde.kdeconnect.backends.mars.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kde.kdeconnect.NetworkPacket

class ClipPacketsTest {
    @Test
    fun aCopyReadsBack() {
        assertEquals(TextArrival("hello", 0L, connect = false, announce = false), ClipPackets.read(ClipPackets.copy("hello")))
        assertEquals(TextArrival("hi", 42L, connect = true, announce = false), ClipPackets.read(ClipPackets.connect("hi", 42L)))
    }

    @Test
    fun anAnnouncedCopySaysSo() {
        val packet = NetworkPacket(ClipPackets.COPY).apply {
            this["text"] = "from the laptop"
            this["announce"] = true
        }
        assertTrue(ClipPackets.read(packet)!!.announce)
    }

    @Test
    fun emptyHugeAndOldStyleCopiesAreDropped() {
        assertNull(ClipPackets.read(ClipPackets.copy("")))
        assertNull(ClipPackets.read(ClipPackets.copy("a".repeat(ClipPackets.LONGEST_TEXT + 1))))
        assertNull(ClipPackets.read(NetworkPacket(ClipPackets.COPY).apply { this["content"] = "old" }))
    }

    @Test
    fun onALinkOnlyTheNewerSideWins() {
        assertTrue(ClipPackets.newer(timestamp = 0L, connect = false, changedAt = 500L))
        assertFalse(ClipPackets.newer(timestamp = 0L, connect = true, changedAt = 0L))
        assertFalse(ClipPackets.newer(timestamp = 400L, connect = true, changedAt = 500L))
        assertTrue(ClipPackets.newer(timestamp = 600L, connect = true, changedAt = 500L))
    }
}
