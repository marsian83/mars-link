package org.kde.kdeconnect.backends.mars.notify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.kde.kdeconnect.backends.mars.packetText

class NotifyPacketsTest {
    private val note = Note(
        key = "0|org.example.chat|7|null|10123",
        app = "org.example.chat",
        appName = "Chat",
        title = "Alice",
        text = "See you at 5",
        icon = null,
        actions = listOf(NoteAction("0", "Mark as read")),
        reply = null,
        chat = true,
        silent = false,
        clearable = true,
    )

    @Test
    fun aPostedNoteCarriesWhatTheLaptopReads() {
        val body = NotifyPackets.posted(note)
        assertEquals("org.example.chat", body["app"]!!.jsonPrimitive.content)
        assertEquals("Mark as read", body["actions"]!!.jsonArray[0].jsonObject["label"]!!.jsonPrimitive.content)
        assertFalse("icon" in body)
        assertFalse("reply" in body)
    }

    @Test
    fun theMessageIsAWholePacket() {
        val packet = Json.parseToJsonElement(packetText(NotifyPackets.REMOVED, NotifyPackets.removed(note.key), 1)).jsonObject
        assertEquals("mars.notification.removed", packet["type"]!!.jsonPrimitive.content)
        assertEquals(note.key, packet["body"]!!.jsonObject["key"]!!.jsonPrimitive.content)
    }

    @Test
    fun silenceIsNotContent() {
        assertEquals(note.content, note.copy(silent = true, posted = 5).content)
        assertNotEquals(note.content, note.copy(text = "Running late").content)
    }

    @Test
    fun anIconThatCantBeServedIsAnsweredWithoutAPicture() {
        val none = NotifyPackets.icon("org.example.chat", "0123456789abcdef", null)
        assertEquals("0123456789abcdef", none["icon"]!!.jsonPrimitive.content)
        assertFalse("png" in none)
    }
}
