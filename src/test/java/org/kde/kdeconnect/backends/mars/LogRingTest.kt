package org.kde.kdeconnect.backends.mars

import org.junit.Assert.assertEquals
import org.junit.Test

class LogRingTest {
    @Test
    fun keepsOnlyTheNewest() {
        val ring = LogRing(3)
        (1..5).forEach { ring.add("line $it") }
        assertEquals(listOf("line 3", "line 4", "line 5"), ring.lines())
    }

    @Test
    fun sendsEachLineOnce() {
        val ring = LogRing(10)
        ring.add("a")
        ring.add("b")
        val (mark, lines) = ring.unsent()
        assertEquals(listOf("a", "b"), lines)
        ring.add("c")
        ring.sentUpTo(mark)
        assertEquals(listOf("c"), ring.unsent().second)
        ring.sentUpTo(ring.unsent().first)
        assertEquals(emptyList<String>(), ring.unsent().second)
    }

    @Test
    fun aFailedSendKeepsTheLines() {
        val ring = LogRing(10)
        ring.add("a")
        ring.unsent()
        assertEquals(listOf("a"), ring.unsent().second)
    }
}
