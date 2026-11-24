package org.kde.kdeconnect.backends.mars

import org.junit.Assert.assertEquals
import org.junit.Test

class RejoinTest {
    @Test
    fun aLinkedLaptopNeedsNothing() {
        val rejoin = Rejoin()
        assertEquals(Rejoin.Verdict.Idle, rejoin.check(0L, linked = true, inGroup = true))
        assertEquals(Rejoin.Verdict.Idle, rejoin.check(0L, linked = false, inGroup = false))
    }

    @Test
    fun aGroupWithoutALinkIsLeftAfterTheGrace() {
        val rejoin = Rejoin()
        assertEquals(Rejoin.Verdict.Wait(30_000L), rejoin.check(0L, linked = false, inGroup = true))
        assertEquals(Rejoin.Verdict.Wait(10_000L), rejoin.check(20_000L, linked = false, inGroup = true))
        assertEquals(Rejoin.Verdict.Now, rejoin.check(30_000L, linked = false, inGroup = true))
    }

    @Test
    fun triesBackOffUpToTheLongest() {
        val rejoin = Rejoin()
        rejoin.check(0L, linked = false, inGroup = true)
        var now = 30_000L
        val gaps = mutableListOf<Long>()
        repeat(6) {
            assertEquals(Rejoin.Verdict.Now, rejoin.check(now, linked = false, inGroup = true))
            val gap = (rejoin.check(now, linked = false, inGroup = true) as Rejoin.Verdict.Wait).ms
            gaps += gap
            now += gap
        }
        assertEquals(listOf(30_000L, 60_000L, 120_000L, 240_000L, 480_000L, 480_000L), gaps)
    }

    @Test
    fun aLinkStartsOver() {
        val rejoin = Rejoin()
        rejoin.check(0L, linked = false, inGroup = true)
        rejoin.check(30_000L, linked = false, inGroup = true)
        assertEquals(1, rejoin.attempts)
        assertEquals(Rejoin.Verdict.Idle, rejoin.check(31_000L, linked = true, inGroup = true))
        assertEquals(0, rejoin.attempts)
        assertEquals(Rejoin.Verdict.Wait(30_000L), rejoin.check(40_000L, linked = false, inGroup = true))
    }

    @Test
    fun outsideTheGroupItStopsAfterAFewTries() {
        val rejoin = Rejoin()
        rejoin.check(0L, linked = false, inGroup = true)
        assertEquals(Rejoin.Verdict.Now, rejoin.check(30_000L, linked = false, inGroup = true))
        assertEquals(Rejoin.Verdict.Now, rejoin.check(60_000L, linked = false, inGroup = false))
        assertEquals(Rejoin.Verdict.Now, rejoin.check(120_000L, linked = false, inGroup = false))
        assertEquals(Rejoin.Verdict.Idle, rejoin.check(240_000L, linked = false, inGroup = false))
        assertEquals(0, rejoin.attempts)
    }

    @Test
    fun lookingAgainStartsTheTriesOver() {
        val rejoin = Rejoin()
        rejoin.check(0L, linked = false, inGroup = true)
        rejoin.check(30_000L, linked = false, inGroup = true)
        rejoin.check(60_000L, linked = false, inGroup = true)
        assertEquals(2, rejoin.attempts)
        rejoin.reset()
        assertEquals(0, rejoin.attempts)
        assertEquals(Rejoin.Verdict.Wait(30_000L), rejoin.check(61_000L, linked = false, inGroup = true))
    }
}
