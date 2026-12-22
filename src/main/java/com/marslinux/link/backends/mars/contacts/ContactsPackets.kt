package com.marslinux.link.backends.mars.contacts

import android.provider.CallLog
import android.provider.ContactsContract.DeletedContacts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class PhoneNumber(val number: String, val label: String)

data class Person(
    val id: String,
    val name: String,
    val numbers: List<PhoneNumber>,
    val starred: Boolean,
    val picture: String?,
)

data class BookChanges(val full: Boolean, val upto: Long, val people: List<Person>, val gone: List<String>)

enum class CallKind(val wire: String) {
    IN("in"),
    OUT("out"),
    MISSED("missed"),
    REJECTED("rejected"),
    BLOCKED("blocked"),
    VOICEMAIL("voicemail"),
}

data class PastCall(
    val id: String,
    val number: String,
    val name: String?,
    val kind: CallKind,
    val whenMs: Long,
    val seconds: Long,
    val sim: String?,
)

object ContactsPackets {
    const val ASK = "mars.contacts.ask"
    const val CONTACTS = "mars.contacts"
    const val PICTURE_ASK = "mars.contacts.picture.ask"
    const val PICTURE = "mars.contacts.picture"
    const val HISTORY_ASK = "mars.call.history.ask"
    const val HISTORY = "mars.call.history"

    const val NEEDS_CONTACTS = "contacts"
    const val NEEDS_CALL_LOG = "call_log"

    const val PAGE_MOST = 200
    const val HISTORY_MOST = 500

    val INCOMING = setOf(ASK, PICTURE_ASK, HISTORY_ASK)
    val OUTGOING = setOf(CONTACTS, PICTURE, HISTORY)

    fun fullSync(since: Long, nowMs: Long): Boolean = since <= 0 || nowMs - since > DeletedContacts.DAYS_KEPT_MILLISECONDS

    fun contactPages(changes: BookChanges): List<JsonObject> {
        val people = changes.people.chunked(PAGE_MOST)
        val gone = changes.gone.chunked(PAGE_MOST)
        val count = maxOf(1, people.size, gone.size)
        return List(count) { page ->
            buildJsonObject {
                put("full", changes.full && page == 0)
                put("upto", changes.upto)
                put("people", JsonArray(people.getOrElse(page) { emptyList() }.map(::person)))
                put("gone", JsonArray(gone.getOrElse(page) { emptyList() }.map(::JsonPrimitive)))
                put("more", page < count - 1)
            }
        }
    }

    fun contactsRefused(since: Long): JsonObject = buildJsonObject {
        put("full", false)
        put("upto", since)
        put("people", JsonArray(emptyList()))
        put("gone", JsonArray(emptyList()))
        put("more", false)
        put("needs", NEEDS_CONTACTS)
    }

    fun historyPages(calls: List<PastCall>): List<JsonObject> {
        val pages = calls.chunked(PAGE_MOST).ifEmpty { listOf(emptyList()) }
        return pages.mapIndexed { page, rows ->
            buildJsonObject {
                put("full", page == 0)
                put("calls", JsonArray(rows.map(::pastCall)))
                put("more", page < pages.size - 1)
            }
        }
    }

    fun historyRefused(): JsonObject = buildJsonObject {
        put("full", false)
        put("calls", JsonArray(emptyList()))
        put("more", false)
        put("needs", NEEDS_CALL_LOG)
    }

    fun picture(id: String, picture: String, jpeg: String?): JsonObject = buildJsonObject {
        put("id", id)
        put("picture", picture)
        jpeg?.let { put("jpeg", it) }
    }

    fun callKind(type: Int): CallKind? = when (type) {
        CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> CallKind.IN
        CallLog.Calls.OUTGOING_TYPE -> CallKind.OUT
        CallLog.Calls.MISSED_TYPE -> CallKind.MISSED
        CallLog.Calls.REJECTED_TYPE -> CallKind.REJECTED
        CallLog.Calls.BLOCKED_TYPE -> CallKind.BLOCKED
        CallLog.Calls.VOICEMAIL_TYPE -> CallKind.VOICEMAIL
        else -> null
    }

    fun digitsOf(number: String): String = number.filter(Char::isDigit)

    private fun person(person: Person): JsonObject = buildJsonObject {
        put("id", person.id)
        put("name", person.name)
        put("numbers", JsonArray(person.numbers.map { number ->
            buildJsonObject {
                put("number", number.number)
                put("label", number.label)
            }
        }))
        put("starred", person.starred)
        person.picture?.let { put("picture", it) }
    }

    private fun pastCall(call: PastCall): JsonObject = buildJsonObject {
        put("id", call.id)
        put("number", call.number)
        call.name?.let { put("name", it) }
        put("kind", call.kind.wire)
        put("when", call.whenMs)
        put("seconds", call.seconds)
        call.sim?.let { put("sim", it) }
    }
}
