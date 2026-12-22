package com.marslinux.link.backends.mars

import com.marslinux.link.backends.mars.NearbyPace.Sign
import com.marslinux.link.backends.mars.NearbyPace.Why
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbyPaceTest {
    @Test
    fun aBluetoothConnectionOrALostLinkIsTriedAtOnceAndAgainSoon() {
        val pace = NearbyPace()
        assertTrue(pace.due("laptop", 0L, Why.CONNECTED, Sign.BLUETOOTH))
        assertFalse(pace.due("laptop", 2_000L, Why.LINK_LOST, Sign.BLUETOOTH))
        assertTrue(pace.due("laptop", 4_000L, Why.LINK_LOST, Sign.NONE))
    }

    @Test
    fun wakingTriesALaptopConnectedOverBluetoothOnceAMinute() {
        val pace = NearbyPace()
        assertTrue(pace.due("laptop", 0L, Why.WOKE, Sign.BLUETOOTH))
        assertFalse(pace.due("laptop", 30_000L, Why.WOKE, Sign.BLUETOOTH))
        assertTrue(pace.due("laptop", 60_000L, Why.WOKE, Sign.BLUETOOTH))
    }

    @Test
    fun wakingOnTheWifiTheLaptopWasLastLinkedOnTriesEveryFiveMinutes() {
        val pace = NearbyPace()
        assertTrue(pace.due("laptop", 0L, Why.WOKE, Sign.SAME_WIFI))
        assertFalse(pace.due("laptop", 4 * 60_000L, Why.WOKE, Sign.SAME_WIFI))
        assertTrue(pace.due("laptop", 5 * 60_000L, Why.WOKE, Sign.SAME_WIFI))
    }

    @Test
    fun wakingWithNoSignOfTheLaptopNeverTries() {
        val pace = NearbyPace()
        assertFalse(pace.due("laptop", 0L, Why.WOKE, Sign.NONE))
        assertFalse(pace.due("laptop", 60 * 60_000L, Why.WOKE, Sign.NONE))
        assertTrue(pace.due("laptop", 60 * 60_000L, Why.WOKE, Sign.SAME_WIFI))
    }

    @Test
    fun theAppStartingTriesOnceWithoutASign() {
        val pace = NearbyPace()
        assertTrue(pace.due("laptop", 0L, Why.STARTED, Sign.NONE))
        assertFalse(pace.due("laptop", 1_000L, Why.STARTED, Sign.NONE))
    }

    @Test
    fun joiningANetworkIsTriedAtOnceEvenRightAfterWaking() {
        val pace = NearbyPace()
        assertTrue(pace.due("laptop", 0L, Why.WOKE, Sign.SAME_WIFI))
        assertTrue(pace.due("laptop", 5_000L, Why.JOINED_NETWORK, Sign.NONE))
        assertFalse(pace.due("laptop", 7_000L, Why.JOINED_NETWORK, Sign.NONE))
    }

    @Test
    fun aBluetoothConnectionIsTriedEvenRightAfterWaking() {
        val pace = NearbyPace()
        assertTrue(pace.due("laptop", 0L, Why.WOKE, Sign.BLUETOOTH))
        assertTrue(pace.due("laptop", 5_000L, Why.CONNECTED, Sign.BLUETOOTH))
    }

    @Test
    fun laptopsAreCountedApartAndOneNoLongerKeptStartsOver() {
        val pace = NearbyPace()
        assertTrue(pace.due("one", 0L, Why.STARTED, Sign.NONE))
        assertTrue(pace.due("two", 1_000L, Why.STARTED, Sign.NONE))
        pace.keepOnly(setOf("two"))
        assertTrue(pace.due("one", 2_000L, Why.STARTED, Sign.NONE))
        assertFalse(pace.due("two", 2_000L, Why.STARTED, Sign.NONE))
    }
}
