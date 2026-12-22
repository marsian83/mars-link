package com.marslinux.link.backends.mars.contacts

import android.provider.CallLog
import android.provider.ContactsContract.DeletedContacts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactsPacketsTest {
    private val now = 1_800_000_000_000L

    private fun person(index: Int) = Person(
        id = index.toString(),
        name = listOf("Alice", "Bob", "Charlie")[index % 3],
        numbers = listOf(PhoneNumber("+1 555 010 %04d".format(index), "Mobile")),
        starred = index == 0,
        picture = if (index == 0) "0123456789abcdef" else null,
    )

    private fun JsonObject.flag(name: String) = getValue(name).jsonPrimitive.boolean

    private fun JsonObject.count(name: String) = getValue(name).jsonArray.size

    @Test
    fun sinceZeroIsAFullSync() {
        assertTrue(ContactsPackets.fullSync(0L, now))
    }

    @Test
    fun recentSinceIsIncremental() {
        assertFalse(ContactsPackets.fullSync(now - 60_000L, now))
    }

    @Test
    fun sinceOlderThanTheDeletedLogIsAFullSync() {
        assertFalse(ContactsPackets.fullSync(now - DeletedContacts.DAYS_KEPT_MILLISECONDS, now))
        assertTrue(ContactsPackets.fullSync(now - DeletedContacts.DAYS_KEPT_MILLISECONDS - 1, now))
    }

    @Test
    fun pagesHoldAtMostTwoHundredPeople() {
        val people = List(450) { person(it) }
        val pages = ContactsPackets.contactPages(BookChanges(full = true, upto = now, people = people, gone = emptyList()))
        assertEquals(listOf(200, 200, 50), pages.map { it.count("people") })
        assertEquals(listOf(true, true, false), pages.map { it.flag("more") })
        assertEquals(listOf(true, false, false), pages.map { it.flag("full") })
        assertTrue(pages.all { it.getValue("upto").jsonPrimitive.long == now })
    }

    @Test
    fun nothingNewStillAnswersWithOneLastPage() {
        val pages = ContactsPackets.contactPages(BookChanges(full = false, upto = now, people = emptyList(), gone = emptyList()))
        assertEquals(1, pages.size)
        assertFalse(pages[0].flag("more"))
        assertFalse(pages[0].flag("full"))
        assertEquals(0, pages[0].count("people"))
    }

    @Test
    fun goneIdsArePagedBesideThePeople() {
        val gone = List(250) { "g$it" }
        val pages = ContactsPackets.contactPages(BookChanges(full = false, upto = now, people = listOf(person(1)), gone = gone))
        assertEquals(listOf(1, 0), pages.map { it.count("people") })
        assertEquals(listOf(200, 50), pages.map { it.count("gone") })
        assertEquals("g0", pages[0].getValue("gone").jsonArray[0].jsonPrimitive.content)
        assertEquals(listOf(true, false), pages.map { it.flag("more") })
    }

    @Test
    fun aPersonCarriesNumbersStarAndPicture() {
        val body = ContactsPackets.contactPages(BookChanges(true, now, listOf(person(0)), emptyList()))[0]
        val alice = body.getValue("people").jsonArray[0].jsonObject
        assertEquals("Alice", alice.getValue("name").jsonPrimitive.content)
        assertTrue(alice.flag("starred"))
        assertEquals("0123456789abcdef", alice.getValue("picture").jsonPrimitive.content)
        val number = alice.getValue("numbers").jsonArray[0].jsonObject
        assertEquals("+1 555 010 0000", number.getValue("number").jsonPrimitive.content)
        assertEquals("Mobile", number.getValue("label").jsonPrimitive.content)
        assertNull(ContactsPackets.contactPages(BookChanges(true, now, listOf(person(1)), emptyList()))[0]
            .getValue("people").jsonArray[0].jsonObject["picture"])
    }

    @Test
    fun refusedContactsKeepTheLaptopsSince() {
        val body = ContactsPackets.contactsRefused(now - 5L)
        assertEquals("contacts", body.getValue("needs").jsonPrimitive.content)
        assertEquals(now - 5L, body.getValue("upto").jsonPrimitive.long)
        assertFalse(body.flag("full"))
        assertFalse(body.flag("more"))
    }

    @Test
    fun historyIsSentWholeInPagesThatStartAFullList() {
        val calls = List(ContactsPackets.HISTORY_MOST) { PastCall(it.toString(), "555 0100", "Bob", CallKind.MISSED, now - it, 0L, null) }
        val pages = ContactsPackets.historyPages(calls)
        assertEquals(listOf(200, 200, 100), pages.map { it.count("calls") })
        assertEquals(listOf(true, false, false), pages.map { it.flag("full") })
        assertEquals(listOf(true, true, false), pages.map { it.flag("more") })
    }

    @Test
    fun aPastCallCarriesItsFields() {
        val call = PastCall("7", "555 0123", null, CallKind.OUT, now, 42L, "sim-1")
        val row = ContactsPackets.historyPages(listOf(call))[0].getValue("calls").jsonArray[0].jsonObject
        assertEquals("out", row.getValue("kind").jsonPrimitive.content)
        assertEquals(now, row.getValue("when").jsonPrimitive.long)
        assertEquals(42L, row.getValue("seconds").jsonPrimitive.long)
        assertEquals("sim-1", row.getValue("sim").jsonPrimitive.content)
        assertNull(row["name"])
    }

    @Test
    fun anEmptyHistoryIsOneFullPageSoDeletedCallsLeaveTheLaptop() {
        val pages = ContactsPackets.historyPages(emptyList())
        assertEquals(1, pages.size)
        assertEquals(true, pages[0].flag("full"))
        assertEquals(0, pages[0].count("calls"))
        assertEquals(false, pages[0].flag("more"))
    }

    @Test
    fun refusedHistoryNamesTheCallLog() {
        assertEquals("call_log", ContactsPackets.historyRefused().getValue("needs").jsonPrimitive.content)
    }

    @Test
    fun callTypesMapToKinds() {
        assertEquals(CallKind.IN, ContactsPackets.callKind(CallLog.Calls.INCOMING_TYPE))
        assertEquals(CallKind.IN, ContactsPackets.callKind(CallLog.Calls.ANSWERED_EXTERNALLY_TYPE))
        assertEquals(CallKind.OUT, ContactsPackets.callKind(CallLog.Calls.OUTGOING_TYPE))
        assertEquals(CallKind.MISSED, ContactsPackets.callKind(CallLog.Calls.MISSED_TYPE))
        assertEquals(CallKind.REJECTED, ContactsPackets.callKind(CallLog.Calls.REJECTED_TYPE))
        assertEquals(CallKind.BLOCKED, ContactsPackets.callKind(CallLog.Calls.BLOCKED_TYPE))
        assertEquals(CallKind.VOICEMAIL, ContactsPackets.callKind(CallLog.Calls.VOICEMAIL_TYPE))
        assertNull(ContactsPackets.callKind(-1))
    }

    @Test
    fun numbersWrittenTwoWaysAreTheSame() {
        assertEquals(ContactsPackets.digitsOf("+1 (555) 010-0100"), ContactsPackets.digitsOf("+15550100100"))
    }
}
