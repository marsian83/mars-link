package com.marslinux.link.backends.mars

class JoinBackoff(private val firstMs: Long = 10_000L, private val longestMs: Long = 5 * 60_000L) {
    private var failedGroup = ""
    private var until = 0L
    private var nextMs = firstMs

    @Synchronized
    fun waits(group: String, now: Long): Boolean = group == failedGroup && now < until

    @Synchronized
    fun failed(group: String, now: Long) {
        if (group != failedGroup) reset()
        if (now < until) return
        failedGroup = group
        until = now + nextMs
        nextMs = (nextMs * 2).coerceAtMost(longestMs)
    }

    @Synchronized
    fun reset() {
        until = 0L
        nextMs = firstMs
    }
}
