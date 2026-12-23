package com.marslinux.link.backends.mars

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JoinBackoffTest {
    @Test
    fun aFailureWaitsLongerEachTimeUntilReset() {
        val backoff = JoinBackoff(firstMs = 10, longestMs = 30)
        assertFalse(backoff.waits(GROUP, 0))
        backoff.failed(GROUP, 0)
        assertTrue(backoff.waits(GROUP, 9))
        assertFalse(backoff.waits(GROUP, 10))
        backoff.failed(GROUP, 10)
        assertTrue(backoff.waits(GROUP, 29))
        backoff.failed(GROUP, 30)
        assertTrue(backoff.waits(GROUP, 59))
        assertFalse(backoff.waits(GROUP, 60))
        backoff.failed(GROUP, 60)
        backoff.reset()
        assertFalse(backoff.waits(GROUP, 61))
    }

    @Test
    fun aRenamedGroupDoesNotWaitForTheOldNamesFailures() {
        val backoff = JoinBackoff(firstMs = 10, longestMs = 30)
        backoff.failed(GROUP, 0)
        backoff.failed(GROUP, 10)
        assertTrue(backoff.waits(GROUP, 29))
        assertFalse(backoff.waits(RENAMED, 11))
        backoff.failed(RENAMED, 11)
        assertTrue(backoff.waits(RENAMED, 20))
        assertFalse(backoff.waits(RENAMED, 21))
    }

    private companion object {
        const val GROUP = "DIRECT-first"
        const val RENAMED = "DIRECT-renamed"
    }
}
