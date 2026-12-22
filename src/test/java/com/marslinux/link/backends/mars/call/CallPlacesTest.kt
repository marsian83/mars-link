package com.marslinux.link.backends.mars.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallPlacesTest {
    private fun call(key: String, number: String?, state: CallState = CallState.CALLING) = CallRecord(
        key = key,
        state = state,
        name = "Bob",
        number = number,
        video = false,
        since = null,
        handsFree = true,
        can = listOf(CallPress.HANG_UP),
    )

    @Test
    fun theFirstCallForThePlacedNumberTakesThePlaceKeyAndKeepsIt() {
        val places = CallPlaces()
        places.placed("place:1", "laptop", "5550100", nowMillis = 0L)
        assertNull(places.keyFor(call("other", "5550199"), 10L))
        assertEquals("place:1", places.keyFor(call("dialer", "+1 555-0100"), 20L))
        assertEquals("place:1", places.keyFor(call("dialer", "+1 555-0100", CallState.ACTIVE), 200_000L))
        assertNull(places.keyFor(call("later", "5550100"), 30L))
    }

    @Test
    fun aRingingCallOrAStalePlaceTakesNoKey() {
        val places = CallPlaces()
        places.placed("place:2", "laptop", "5550100", nowMillis = 0L)
        assertNull(places.keyFor(call("incoming", "5550100", CallState.RINGING), 10L))
        assertNull(places.keyFor(call("dialer", "5550100"), 60_001L))
        assertFalse(places.holds("place:2", 60_001L))
    }

    @Test
    fun aCallFirstSeenRingingNeverTakesAKeyLater() {
        val places = CallPlaces()
        places.placed("place:5", "laptop", "5550100", nowMillis = 0L)
        assertNull(places.keyFor(call("incoming", "5550100", CallState.RINGING), 10L))
        assertNull(places.keyFor(call("incoming", "5550100", CallState.ACTIVE), 20L))
        assertTrue(places.holds("place:5", 30L))
        places.callEnded("incoming")
        assertEquals("place:5", places.keyFor(call("incoming", "5550100"), 40L))
    }

    @Test
    fun anUnjoinedPlaceIsLetGoOnceItsTimeIsUpWhateverAsks() {
        val places = CallPlaces()
        places.placed("place:6", "laptop", "5550100", nowMillis = 0L)
        assertTrue(places.holds("place:6", 60_000L))
        assertFalse(places.holds("place:6", 60_001L))
        places.placed("place:7", "laptop", "5550123", nowMillis = 0L)
        places.keyFor(call("dialer", "5550123"), 1L)
        assertTrue(places.holds("place:7", 600_000L))
    }

    @Test
    fun aCallWithNoNumberTakesTheOnlyPlaceThatWaits() {
        val places = CallPlaces()
        places.placed("place:8", "laptop", "5550100", nowMillis = 0L)
        assertEquals("place:8", places.keyFor(call("hidden", null), 1L))
        assertEquals("place:8", places.keyFor(call("hidden", null, CallState.ACTIVE), 90_000L))
    }

    @Test
    fun aCallWithNoNumberTakesNoKeyWhenItCameFirstRangOrCouldBeEither() {
        val places = CallPlaces()
        assertNull(places.keyFor(call("before", null, CallState.ACTIVE), 0L))
        places.placed("place:9", "laptop", "5550100", nowMillis = 10L)
        assertNull(places.keyFor(call("before", null, CallState.ACTIVE), 20L))
        assertNull(places.keyFor(call("incoming", null, CallState.RINGING), 20L))
        assertNull(places.keyFor(call("incoming", null, CallState.ACTIVE), 30L))
        places.placed("place:10", "other-laptop", "5550123", nowMillis = 30L)
        assertNull(places.keyFor(call("hidden", null), 40L))
    }

    @Test
    fun aNewPlaceTakesOverFromOneNoCallJoined() {
        val places = CallPlaces()
        places.placed("place:11", "laptop", "5550100", nowMillis = 0L)
        places.placed("place:12", "laptop", "5550100", nowMillis = 47_000L)
        assertFalse(places.holds("place:11", 47_000L))
        assertEquals("place:12", places.keyFor(call("dialer", "5550100"), 48_000L))
        places.placed("place:13", "laptop", "5550123", nowMillis = 49_000L)
        assertTrue(places.holds("place:12", 49_000L))
    }

    @Test
    fun aPlaceIsDroppedWhenItsCallEndsOrItsLaptopLeaves() {
        val places = CallPlaces()
        places.placed("place:3", "alice-laptop", "5550100", nowMillis = 0L)
        places.placed("place:4", "bob-laptop", "5550123", nowMillis = 0L)
        assertTrue(places.holds("place:3", 0L))
        places.keyFor(call("dialer", "5550100"), 1L)
        places.callEnded("dialer")
        assertFalse(places.holds("place:3", 2L))
        places.laptopLeft("bob-laptop")
        assertFalse(places.holds("place:4", 2L))
    }
}
