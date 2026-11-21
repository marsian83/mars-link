package org.kde.kdeconnect.backends.mars

import android.os.SystemClock

class ScanBudget(private val limit: Int = 4, private val windowMs: Long = 30_000L) {
    private val starts = ArrayDeque<Long>()

    fun waitBefore(now: Long, reserve: Int = 0): Long {
        while (starts.isNotEmpty() && now - starts.first() >= windowMs) starts.removeFirst()
        val room = limit - reserve
        if (starts.size < room) return 0L
        if (room <= 0) return windowMs
        return starts.elementAt(starts.size - room) + windowMs - now
    }

    fun started(now: Long) {
        starts.addLast(now)
        while (starts.size > limit) starts.removeFirst()
    }
}

object ScanGate {
    private val budget = ScanBudget()

    @Synchronized
    fun waitBefore(reserve: Int = 0): Long = budget.waitBefore(SystemClock.elapsedRealtime(), reserve)

    @Synchronized
    fun tryStart(reserve: Int = 0): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (budget.waitBefore(now, reserve) > 0) return false
        budget.started(now)
        return true
    }
}
