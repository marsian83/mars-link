package com.marslinux.link.backends.mars.notify

import android.service.notification.StatusBarNotification
import com.marslinux.link.backends.mars.Core
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LaptopNotificationsTest {
    private val messages = LinkedBlockingQueue<JsonObject>()

    @After
    fun tearDown() = unmockkAll()

    private fun active(key: String, posted: Long, silent: Boolean = false): StatusBarNotification {
        val shown = mockk<StatusBarNotification>(relaxed = true)
        every { shown.key } returns key
        every { shown.postTime } returns posted
        every { NoteReader.read(any(), shown, any(), any()) } returns Note(
            key = key,
            app = "org.example.chat",
            appName = "Chat",
            title = "Alice",
            text = "hi",
            icon = null,
            actions = emptyList(),
            screens = emptyList(),
            reply = null,
            chat = true,
            silent = silent,
            clearable = true,
            posted = posted,
        )
        return shown
    }

    private fun nextMessage(): Pair<String, JsonObject> {
        val message = checkNotNull(messages.poll(10, TimeUnit.SECONDS)) { "nothing was sent" }
        return message["type"]!!.jsonPrimitive.content to message["body"]!!.jsonObject
    }

    @Test
    fun aLaptopHearsWhatIsActiveThenEachNoteOldestFirstWithOnlyNewsAloud() {
        mockkObject(Core, NoteReader, NotifyChoices)
        every { Core.ask("send", *anyVararg()) } answers {
            val fields = (args[1] as Array<*>).associate { (it as Pair<*, *>).first to it.second }
            messages.add(Json.parseToJsonElement(fields["message"] as String).jsonObject)
            true
        }
        every { NotifyChoices.on(any()) } returns true
        every { NoteReader.endsWithOwnMessage(any()) } returns false
        val now = System.currentTimeMillis()
        val shown = arrayOf(active("new", now), active("old", now - 3_600_000), active("quiet", now - 1_000, silent = true))
        val listener = mockk<NotificationsListener>(relaxed = true)
        every { listener.activeNotifications } returns shown

        LaptopNotifications.laptopAnswered("laptop", setOf(NotifyPackets.POSTED))
        LaptopNotifications.listenerConnected(listener)

        val (first, listed) = nextMessage()
        assertEquals(NotifyPackets.ACTIVE, first)
        assertEquals(setOf("old", "quiet", "new"), listed["keys"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet())
        val notes = List(3) { nextMessage() }
        assertEquals(List(3) { NotifyPackets.POSTED }, notes.map { it.first })
        assertEquals(
            listOf("old" to "true", "quiet" to "true", "new" to "false"),
            notes.map { (_, body) -> body["key"]!!.jsonPrimitive.content to body["silent"]!!.jsonPrimitive.content },
        )
    }
}
