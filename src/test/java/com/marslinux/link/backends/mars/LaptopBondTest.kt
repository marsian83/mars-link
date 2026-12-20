package com.marslinux.link.backends.mars

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaptopBondTest {
    @Test
    fun aBondTheLaptopNoLongerHoldsIsOld() {
        assertTrue(LaptopBond.old(heldHere = true, heldByLaptop = false, laptopAwaitsAClaim = false))
        assertTrue(LaptopBond.old(heldHere = true, heldByLaptop = false, laptopAwaitsAClaim = null))
    }

    @Test
    fun aBondTheLaptopHoldsOrStillWaitsToHaveClaimedIsNotOld() {
        assertFalse(LaptopBond.old(heldHere = true, heldByLaptop = true, laptopAwaitsAClaim = false))
        assertFalse(LaptopBond.old(heldHere = true, heldByLaptop = false, laptopAwaitsAClaim = true))
    }

    @Test
    fun anOlderLaptopThatTellsNothingNeverMakesABondOld() {
        assertFalse(LaptopBond.old(heldHere = true, heldByLaptop = null, laptopAwaitsAClaim = null))
    }

    @Test
    fun withNoBondHereNothingIsOld() {
        assertFalse(LaptopBond.old(heldHere = false, heldByLaptop = false, laptopAwaitsAClaim = false))
    }
}
