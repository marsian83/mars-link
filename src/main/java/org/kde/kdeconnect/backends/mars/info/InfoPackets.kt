package org.kde.kdeconnect.backends.mars.info

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class Playing(val title: String, val artist: String, val playing: Boolean)

data class Battery(val level: Int, val charging: Boolean, val fullIn: Int, val tenthsCelsius: Int? = null) {
    fun sameAs(other: Battery?) = other != null && level == other.level && charging == other.charging

    companion object {
        private const val PERCENT = 100
        private const val MS_PER_MINUTE = 60_000L
        const val UNKNOWN = -1
        const val NO_TEMPERATURE = Int.MIN_VALUE

        fun from(level: Int, scale: Int, plugged: Int, chargeTimeMs: Long, temperature: Int = NO_TEMPERATURE): Battery {
            val charging = plugged != 0
            val percent = if (scale > 0 && level >= 0) (level * PERCENT / scale).coerceIn(0, PERCENT) else 0
            val fullIn = if (charging && chargeTimeMs >= 0) (chargeTimeMs / MS_PER_MINUTE).toInt() else UNKNOWN
            val tenthsCelsius = temperature.takeIf { it != NO_TEMPERATURE }
            return Battery(percent, charging, fullIn, tenthsCelsius)
        }
    }
}

data class Storage(val free: Long, val total: Long)

data class Snapshot(
    val battery: Battery,
    val storage: Storage,
    val model: String,
    val android: String,
    val playing: Playing?,
)

object InfoPackets {
    const val INFO = "mars.device.info"
    const val ASK = "mars.device.info.ask"

    val INCOMING = setOf(ASK)
    val OUTGOING = setOf(INFO)

    fun body(snapshot: Snapshot): JsonObject = buildJsonObject {
        put("battery", snapshot.battery.level)
        put("charging", snapshot.battery.charging)
        put("fullIn", snapshot.battery.fullIn)
        snapshot.battery.tenthsCelsius?.let { put("batteryTemp", it) }
        put("storageFree", snapshot.storage.free)
        put("storageTotal", snapshot.storage.total)
        put("model", snapshot.model)
        put("android", snapshot.android)
        val playing = snapshot.playing
        if (playing == null) {
            put("playing", JsonNull)
        } else {
            put("playing", buildJsonObject {
                put("title", playing.title)
                put("artist", playing.artist)
                put("playing", playing.playing)
            })
        }
    }

    fun message(snapshot: Snapshot, id: Long): String = buildJsonObject {
        put("id", id)
        put("type", INFO)
        put("body", body(snapshot))
    }.toString()
}
