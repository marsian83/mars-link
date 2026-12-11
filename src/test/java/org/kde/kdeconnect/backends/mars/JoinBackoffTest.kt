package org.kde.kdeconnect.backends.mars

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JoinBackoffTest {
    @Test
    fun aFailureWaitsLongerEachTimeUntilReset() {
        val backoff = JoinBackoff(firstMs = 10, longestMs = 30)
        assertFalse(backoff.waits(0))
        backoff.failed(0)
        assertTrue(backoff.waits(9))
        assertFalse(backoff.waits(10))
        backoff.failed(10)
        assertTrue(backoff.waits(29))
        backoff.failed(30)
        assertTrue(backoff.waits(59))
        assertFalse(backoff.waits(60))
        backoff.failed(60)
        backoff.reset()
        assertFalse(backoff.waits(61))
    }
}
