package com.marslinux.link.backends.mars.call

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class CallState(val wire: String) { RINGING("ringing"), ACTIVE("active") }

enum class CallPress(val wire: String) { ANSWER("answer"), DECLINE("decline"), HANG_UP("hang_up") }

data class CallRecord(
    val key: String,
    val state: CallState,
    val name: String,
    val number: String?,
    val video: Boolean,
    val since: Long?,
    val handsFree: Boolean,
    val can: List<CallPress>,
    val status: String? = null,
)

object CallPackets {
    const val CALL = "mars.call"
    const val ENDED = "mars.call.ended"
    const val ACTIVE = "mars.call.active"
    const val PRESSED = "mars.call.pressed"
    const val PRESS = "mars.call.press"

    const val NEEDS_OPEN_HERE = "open_here"
    const val NEEDS_UNSUPPORTED = "unsupported"
    const val NEEDS_PHONE_CALLS = "phone_calls"

    val OUTGOING = setOf(CALL, ENDED, ACTIVE, PRESSED)
    val INCOMING = setOf(PRESS)

    fun call(record: CallRecord): JsonObject = buildJsonObject {
        put("key", record.key)
        put("state", record.state.wire)
        put("name", record.name)
        record.number?.let { put("number", it) }
        put("video", record.video)
        record.since?.let { put("since", it) }
        if (record.handsFree) put("hands_free", true)
        put("can", JsonArray(record.can.map { JsonPrimitive(it.wire) }))
        record.status?.let { put("status", it) }
    }

    fun ended(key: String): JsonObject = buildJsonObject { put("key", key) }

    fun active(keys: Collection<String>): JsonObject =
        buildJsonObject { put("keys", JsonArray(keys.map(::JsonPrimitive))) }

    fun pressed(key: String, what: String, done: Boolean, needs: String?): JsonObject = buildJsonObject {
        put("key", key)
        put("what", what)
        put("done", done)
        needs?.let { put("needs", it) }
    }
}
