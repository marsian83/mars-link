package org.kde.kdeconnect.backends.mars.display

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class Contact(val id: Int, val x: Float, val y: Float, val stylus: Boolean)

data class PenSample(
    val touching: Boolean,
    val x: Float = 0f,
    val y: Float = 0f,
    val pressure: Float = 0f,
    val tilt: Float = 0f,
    val orientation: Float = 0f,
    val eraser: Boolean = false,
    val buttons: Int = 0,
)

object DisplayBodies {
    private const val FINGER = "finger"
    private const val STYLUS = "stylus"

    val EMPTY = JsonObject(emptyMap())
    private val AWAY = buildJsonObject { put("near", false) }

    fun touch(contacts: List<Contact>, stylus: Boolean, pen: PenSample? = null): JsonObject = buildJsonObject {
        val shown = if (stylus) contacts.filter(Contact::stylus) else contacts
        put("touch", JsonArray(shown.map(::contact)))
        put("tool", if (stylus) STYLUS else FINGER)
        pen?.let { put("pen", penJson(it)) }
    }

    fun cancel(stylus: Boolean): JsonObject = buildJsonObject {
        put("touch", JsonArray(emptyList()))
        put("tool", if (stylus) STYLUS else FINGER)
        put("cancel", true)
        if (stylus) put("pen", AWAY)
    }

    fun pointer(x: Float, y: Float, buttons: Int, pen: PenSample? = null): JsonObject = buildJsonObject {
        put("pointer", buildJsonObject {
            put("x", fraction(x))
            put("y", fraction(y))
        })
        put("buttons", buttons)
        pen?.let { put("pen", penJson(it)) }
    }

    fun penAway(): JsonObject = buildJsonObject {
        put("pen", AWAY)
    }

    fun wheel(dx: Float, dy: Float): JsonObject = buildJsonObject {
        put("wheel", buildJsonObject {
            put("dx", dx)
            put("dy", dy)
        })
    }

    fun ack(stream: Long, frame: Long): JsonObject = buildJsonObject {
        put("stream", stream)
        put("frame", frame)
    }

    fun packet(type: String, body: JsonObject, id: Long): JsonObject = buildJsonObject {
        put("id", id)
        put("type", type)
        put("body", body)
    }

    private fun penJson(sample: PenSample) = buildJsonObject {
        put("near", true)
        put("touching", sample.touching)
        put("x", fraction(sample.x))
        put("y", fraction(sample.y))
        put("pressure", finite(sample.pressure))
        put("tilt", finite(sample.tilt))
        put("orientation", finite(sample.orientation))
        put("eraser", sample.eraser)
        put("buttons", sample.buttons)
    }

    private fun finite(value: Float): Float = if (value.isFinite()) value else 0f

    private fun contact(contact: Contact) = buildJsonObject {
        put("id", contact.id)
        put("x", fraction(contact.x))
        put("y", fraction(contact.y))
    }

    private fun fraction(value: Float): Float = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
}
