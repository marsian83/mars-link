package org.kde.kdeconnect.backends.mars

class Rejoin(
    private val graceMs: Long = 30_000L,
    private val longestMs: Long = 8 * 60_000L,
    private val blindTries: Int = 3,
) {
    sealed interface Verdict {
        data object Idle : Verdict
        data object Now : Verdict
        data class Wait(val ms: Long) : Verdict
    }

    var attempts = 0
        private set
    private var nextAt = -1L

    fun reset() {
        attempts = 0
        nextAt = -1L
    }

    fun check(now: Long, linked: Boolean, inGroup: Boolean): Verdict {
        if (linked || (!inGroup && (attempts == 0 || attempts >= blindTries))) {
            attempts = 0
            nextAt = -1L
            return Verdict.Idle
        }
        if (nextAt < 0) nextAt = now + graceMs
        if (now < nextAt) return Verdict.Wait(nextAt - now)
        attempts++
        nextAt = now + backoff(attempts)
        return Verdict.Now
    }

    private fun backoff(attempts: Int): Long {
        val doubled = graceMs shl (attempts - 1).coerceAtMost(MAX_SHIFT)
        return doubled.coerceAtMost(longestMs)
    }

    private companion object {
        const val MAX_SHIFT = 10
    }
}
