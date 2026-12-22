package com.marslinux.link.backends.mars.call

class CallPlaces {
    private class Place(val laptop: String, val number: String, val at: Long) {
        var call: String? = null
    }

    private class Seen(val at: Long, val ringing: Boolean)

    private val places = LinkedHashMap<String, Place>()
    private val firstSeen = HashMap<String, Seen>()

    fun holds(key: String, nowMillis: Long): Boolean {
        prune(nowMillis)
        return key in places
    }

    fun placed(key: String, laptop: String, number: String, nowMillis: Long) {
        prune(nowMillis)
        places.values.removeAll { it.laptop == laptop && it.call == null }
        places[key] = Place(laptop, number, nowMillis)
    }

    fun forget(key: String) {
        places.remove(key)
    }

    fun callEnded(call: String) {
        firstSeen.remove(call)
        places.values.removeAll { it.call == call }
    }

    fun callsLeft(calls: Set<String>) {
        firstSeen.keys.retainAll(calls)
    }

    fun laptopLeft(laptop: String) {
        places.values.removeAll { it.laptop == laptop }
    }

    fun keyFor(record: CallRecord, nowMillis: Long): String? {
        prune(nowMillis)
        places.entries.firstOrNull { it.value.call == record.key }?.let { return it.key }
        val seen = firstSeen.getOrPut(record.key) { Seen(nowMillis, record.state == CallState.RINGING) }
        if (seen.ringing) return null
        val unjoined = places.entries.filter { it.value.call == null }
        val waiting = if (record.number == null) {
            unjoined.singleOrNull()?.takeIf { seen.at >= it.value.at }
        } else {
            unjoined.firstOrNull { CallRules.sameNumber(it.value.number, record.number) }
        } ?: return null
        waiting.value.call = record.key
        return waiting.key
    }

    private fun prune(nowMillis: Long) {
        places.values.removeAll { it.call == null && nowMillis - it.at > MATCH_MS }
    }

    private companion object {
        const val MATCH_MS = 60_000L
    }
}
