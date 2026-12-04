package org.kde.kdeconnect.backends.mars.notify

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class NoteAction(val id: String, val label: String)

data class Note(
    val key: String,
    val app: String,
    val appName: String,
    val title: String,
    val text: String,
    val icon: String?,
    val actions: List<NoteAction>,
    val reply: NoteAction?,
    val chat: Boolean,
    val silent: Boolean,
    val clearable: Boolean,
) {
    val content: Note
        get() = copy(silent = false)
}

object NotifyPackets {
    const val POSTED = "mars.notification"
    const val REMOVED = "mars.notification.removed"
    const val ACTIVE = "mars.notification.active"
    const val ICON = "mars.notification.icon"
    const val REPLIED = "mars.notification.replied"
    const val ACTION = "mars.notification.action"
    const val REPLY = "mars.notification.reply"
    const val DISMISS = "mars.notification.dismiss"
    const val ICON_ASK = "mars.notification.icon.ask"
    const val RESEND = "mars.notification.resend"

    val OUTGOING = setOf(POSTED, REMOVED, ACTIVE, ICON, REPLIED)
    val INCOMING = setOf(ACTION, REPLY, DISMISS, ICON_ASK, RESEND)

    fun posted(note: Note): JsonObject = buildJsonObject {
        put("key", note.key)
        put("app", note.app)
        put("appName", note.appName)
        put("title", note.title)
        put("text", note.text)
        note.icon?.let { put("icon", it) }
        put("actions", buildJsonArray { note.actions.forEach { add(action(it)) } })
        note.reply?.let { put("reply", action(it)) }
        put("chat", note.chat)
        put("silent", note.silent)
        put("clearable", note.clearable)
    }

    fun removed(key: String): JsonObject = buildJsonObject { put("key", key) }

    fun active(keys: Collection<String>): JsonObject =
        buildJsonObject { put("keys", JsonArray(keys.map(::JsonPrimitive))) }

    fun icon(app: String, hash: String, png: String?): JsonObject = buildJsonObject {
        put("app", app)
        put("icon", hash)
        png?.let { put("png", it) }
    }

    fun replied(key: String, error: String?): JsonObject = buildJsonObject {
        put("key", key)
        error?.let { put("error", it) }
    }

    fun message(type: String, body: JsonObject, now: Long): String = buildJsonObject {
        put("id", now)
        put("type", type)
        put("body", body)
    }.toString()

    private fun action(action: NoteAction): JsonObject = buildJsonObject {
        put("id", action.id)
        put("label", action.label)
    }
}
