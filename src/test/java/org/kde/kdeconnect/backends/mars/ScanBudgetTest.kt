package org.kde.kdeconnect.backends.mars

import org.junit.Assert.assertEquals
import org.junit.Test

class ScanBudgetTest {
    @Test
    fun fourStartsFitInThirtySeconds() {
        val budget = ScanBudget()
        repeat(4) {
            assertEquals(0L, budget.waitBefore(it * 1_000L))
            budget.started(it * 1_000L)
        }
        assertEquals(26_000L, budget.waitBefore(4_000L))
        assertEquals(0L, budget.waitBefore(30_000L))
    }

    @Test
    fun aReserveKeepsRoomForPresence() {
        val budget = ScanBudget()
        budget.started(0L)
        budget.started(1_000L)
        assertEquals(30_000L - 2_000L, budget.waitBefore(2_000L, reserve = 2))
        assertEquals(0L, budget.waitBefore(2_000L))
        assertEquals(0L, budget.waitBefore(31_000L, reserve = 2))
    }

    @Test
    fun oldStartsAreForgotten() {
        val budget = ScanBudget()
        repeat(10) { budget.started(it * 40_000L) }
        assertEquals(0L, budget.waitBefore(400_000L))
    }
}
