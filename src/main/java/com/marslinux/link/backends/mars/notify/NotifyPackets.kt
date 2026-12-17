package com.marslinux.link.backends.mars.notify

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class NoteAction(val id: String, val label: String)

sealed interface Pressed {
    data class Link(val url: String) : Pressed
    data object Opened : Pressed
    data object Locked : Pressed
    data object OnlyHere : Pressed
}

data class Note(
    val key: String,
    val app: String,
    val appName: String,
    val title: String,
    val text: String,
    val icon: String?,
    val actions: List<NoteAction>,
    val screens: List<NoteAction>,
    val reply: NoteAction?,
    val chat: Boolean,
    val silent: Boolean,
    val clearable: Boolean,
    val opens: Boolean = false,
    val posted: Long = 0,
) {
    val content: Note
        get() = copy(silent = false, posted = 0)
}

object NotifyPackets {
    const val POSTED = "mars.notification"
    const val REMOVED = "mars.notification.removed"
    const val ACTIVE = "mars.notification.active"
    const val ICON = "mars.notification.icon"
    const val REPLIED = "mars.notification.replied"
    const val PRESSED = "mars.notification.pressed"
    const val ACTION = "mars.notification.action"
    const val REPLY = "mars.notification.reply"
    const val DISMISS = "mars.notification.dismiss"
    const val ICON_ASK = "mars.notification.icon.ask"
    const val RESEND = "mars.notification.resend"
    const val MARKER_SHOW = "mars.marker.show"

    const val TAP = "tap"

    val OUTGOING = setOf(POSTED, REMOVED, ACTIVE, ICON, REPLIED, PRESSED, MARKER_SHOW)
    val INCOMING = setOf(ACTION, REPLY, DISMISS, ICON_ASK, RESEND)

    fun posted(note: Note): JsonObject = buildJsonObject {
        put("key", note.key)
        put("app", note.app)
        put("appName", note.appName)
        put("title", note.title)
        put("text", note.text)
        note.icon?.let { put("icon", it) }
        put("actions", buildJsonArray { note.actions.forEach { add(action(it)) } })
        if (note.screens.isNotEmpty()) put("screens", buildJsonArray { note.screens.forEach { add(action(it)) } })
        note.reply?.let { put("reply", action(it)) }
        if (note.opens) put("opens", true)
        put("chat", note.chat)
        put("silent", note.silent)
        put("clearable", note.clearable)
        put("posted", note.posted)
    }

    fun markerShow(): JsonObject = buildJsonObject {}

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

    fun pressed(key: String, action: String, outcome: Pressed): JsonObject = buildJsonObject {
        put("key", key)
        put("action", action)
        when (outcome) {
            is Pressed.Link -> put("url", outcome.url)
            Pressed.Opened -> put("opened", true)
            Pressed.Locked -> put("locked", true)
            Pressed.OnlyHere -> Unit
        }
    }

    private fun action(action: NoteAction): JsonObject = buildJsonObject {
        put("id", action.id)
        put("label", action.label)
    }
}
