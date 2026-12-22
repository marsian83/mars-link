package com.marslinux.link.backends.mars

class NearbyPace(
    private val sureGapMs: Long = 4_000L,
    private val bluetoothGapMs: Long = 60_000L,
    private val sameWifiGapMs: Long = 5 * 60_000L,
) {
    enum class Why(val words: String) {
        CONNECTED("Bluetooth connected"),
        LINK_LOST("link lost"),
        STARTED("app started"),
        JOINED_NETWORK("network joined"),
        WOKE("woke"),
    }

    enum class Sign { BLUETOOTH, SAME_WIFI, NONE }

    private val lastAt = HashMap<String, Long>()

    @Synchronized
    fun due(laptop: String, now: Long, why: Why, sign: Sign): Boolean {
        val gap = when {
            why != Why.WOKE -> sureGapMs
            sign == Sign.BLUETOOTH -> bluetoothGapMs
            sign == Sign.SAME_WIFI -> sameWifiGapMs
            else -> return false
        }
        val last = lastAt[laptop]
        if (last != null && now - last < gap) return false
        lastAt[laptop] = now
        return true
    }

    @Synchronized
    fun keepOnly(laptops: Set<String>) {
        lastAt.keys.retainAll(laptops)
    }
}
