package org.kde.kdeconnect.backends.mars.display

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class Contact(val id: Int, val x: Float, val y: Float, val stylus: Boolean)

object DisplayBodies {
    private const val FINGER = "finger"
    private const val STYLUS = "stylus"

    val EMPTY = JsonObject(emptyMap())

    fun touch(contacts: List<Contact>, stylus: Boolean): JsonObject = buildJsonObject {
        val shown = if (stylus) contacts.filter(Contact::stylus) else contacts
        put("touch", JsonArray(shown.map(::contact)))
        put("tool", if (stylus) STYLUS else FINGER)
    }

    fun cancel(stylus: Boolean): JsonObject = buildJsonObject {
        put("touch", JsonArray(emptyList()))
        put("tool", if (stylus) STYLUS else FINGER)
        put("cancel", true)
    }

    fun pointer(x: Float, y: Float, buttons: Int): JsonObject = buildJsonObject {
        put("pointer", buildJsonObject {
            put("x", fraction(x))
            put("y", fraction(y))
        })
        put("buttons", buttons)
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

    private fun contact(contact: Contact) = buildJsonObject {
        put("id", contact.id)
        put("x", fraction(contact.x))
        put("y", fraction(contact.y))
    }

    private fun fraction(value: Float): Float = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
}
