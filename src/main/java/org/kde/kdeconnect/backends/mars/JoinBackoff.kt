package org.kde.kdeconnect.backends.mars

class JoinBackoff(private val firstMs: Long = 10_000L, private val longestMs: Long = 5 * 60_000L) {
    private var until = 0L
    private var nextMs = firstMs

    @Synchronized
    fun waits(now: Long): Boolean = now < until

    @Synchronized
    fun failed(now: Long) {
        if (now < until) return
        until = now + nextMs
        nextMs = (nextMs * 2).coerceAtMost(longestMs)
    }

    @Synchronized
    fun reset() {
        until = 0L
        nextMs = firstMs
    }
}
