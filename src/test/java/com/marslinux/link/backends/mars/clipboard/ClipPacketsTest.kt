package com.marslinux.link.backends.mars.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.marslinux.link.NetworkPacket

class ClipPacketsTest {
    @Test
    fun aCopyReadsBack() {
        assertEquals(TextArrival("hello", 41L, connect = false, sentByHand = false), ClipPackets.read(ClipPackets.copy("hello", 41L)))
        assertEquals(TextArrival("hi", 42L, connect = true, sentByHand = false), ClipPackets.read(ClipPackets.connect("hi", 42L)))
    }

    @Test
    fun textSentByHandSaysSo() {
        val packet = NetworkPacket(ClipPackets.SENT_TEXT).apply { this["text"] = "from the laptop" }
        assertTrue(ClipPackets.read(packet)!!.sentByHand)
    }

    @Test
    fun withCopiesOffOnlyTextSentByHandIsTaken() {
        assertEquals(ClipPackets.INCOMING, ClipPackets.accepted(copies = true))
        assertEquals(setOf(ClipPackets.SENT_TEXT), ClipPackets.accepted(copies = false))
    }

    @Test
    fun emptyHugeAndOldStyleCopiesAreDropped() {
        assertNull(ClipPackets.read(ClipPackets.copy("", 1L)))
        assertNull(ClipPackets.read(ClipPackets.copy("a".repeat(ClipPackets.LONGEST_TEXT + 1), 1L)))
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
