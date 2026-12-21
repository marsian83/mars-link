package com.marslinux.link.backends.mars.call

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRulesTest {
    private val ongoing = CallSeen(
        key = "0|com.example.dialer|1|null|10000",
        template = CallRules.STYLE_TEMPLATE,
        category = "call",
        callType = CallRules.TYPE_ONGOING,
        title = "Alice",
        personName = "Alice A",
        personUri = "tel:+15550100",
        video = false,
        canDecline = false,
        canHangUp = true,
        secret = false,
        audioMode = CallRules.MODE_IN_CALL,
    )

    @Test
    fun anIncomingOrScreenedCallRingsWhateverTheMode() {
        assertEquals(CallState.RINGING, CallRules.state(CallRules.TYPE_INCOMING, CallRules.MODE_IN_CALL))
        assertEquals(CallState.RINGING, CallRules.state(CallRules.TYPE_SCREENING, 0))
    }

    @Test
    fun anOngoingCallRingsInRingtoneModeOrSilentlyBeforeItStarts() {
        assertEquals(CallState.RINGING, CallRules.state(CallRules.TYPE_ONGOING, CallRules.MODE_RINGTONE))
        assertEquals(CallState.ACTIVE, CallRules.state(CallRules.TYPE_ONGOING, CallRules.MODE_IN_CALL))
        assertEquals(CallState.ACTIVE, CallRules.state(CallRules.TYPE_ONGOING, 0))
        assertEquals(CallState.RINGING, CallRules.state(CallRules.TYPE_ONGOING, CallRules.MODE_NORMAL, started = false))
        assertEquals(CallState.ACTIVE, CallRules.state(CallRules.TYPE_ONGOING, CallRules.MODE_IN_CALL, started = false))
    }

    @Test
    fun withNoCallTypeTheModeDecides() {
        assertEquals(CallState.RINGING, CallRules.state(null, CallRules.MODE_RINGTONE))
        assertEquals(CallState.ACTIVE, CallRules.state(null, CallRules.MODE_IN_COMMUNICATION))
        assertNull(CallRules.state(null, 0))
        assertNull(CallRules.state(9, 0))
    }

    @Test
    fun aCallIsKnownByItsTemplateOrByCategoryWithACallType() {
        assertTrue(CallRules.isCall(CallRules.STYLE_TEMPLATE, null, null))
        assertTrue(CallRules.isCall(null, "call", 2))
        assertFalse(CallRules.isCall(null, "call", null))
        assertFalse(CallRules.isCall("android.app.Notification\$MessagingStyle", "msg", null))
    }

    @Test
    fun theNumberComesFromATelAddressOnly() {
        assertEquals("+15550100", CallRules.number("tel:+15550100"))
        assertEquals("+15550100", CallRules.number("TEL:+15550100"))
        assertNull(CallRules.number("content://contacts/people/3"))
        assertEquals("+91 98765 43210", CallRules.number("tel:%2B91%2098765%2043210"))
        assertEquals("+15550100", CallRules.number("tel:\u202A+15550100\u202C"))
        assertNull(CallRules.number("tel:"))
        assertNull(CallRules.number(null))
    }

    @Test
    fun theNameIsTheTitleThenThePersonThenCall() {
        assertEquals("Alice", CallRules.name("Alice", "Alice A"))
        assertEquals("Alice A", CallRules.name(" ", "Alice A"))
        assertEquals("Call", CallRules.name(null, null))
    }

    @Test
    fun aCallGoesOverHandsFreeOnlyFromAnAppThePhonesCallSystemKnows() {
        val callApps = setOf("com.example.dialer", "com.example.incallui", "com.example.voip")
        assertTrue(CallRules.handsFree("com.example.dialer", callApps))
        assertTrue(CallRules.handsFree("com.example.incallui", callApps))
        assertTrue(CallRules.handsFree("com.example.voip", callApps))
        assertFalse(CallRules.handsFree("com.example.chat", callApps))
        assertFalse(CallRules.handsFree(null, callApps))
        assertFalse(CallRules.handsFree("com.example.chat", emptySet()))
    }

    @Test
    fun canListsOnlyTheIntentsThereAre() {
        assertEquals(listOf(CallPress.DECLINE), CallRules.can(true, false))
        assertEquals(listOf(CallPress.HANG_UP), CallRules.can(false, true))
        assertEquals(emptyList<CallPress>(), CallRules.can(false, false))
    }

    @Test
    fun theStartIsKeptOnceActiveAndNeverWhileRinging() {
        assertEquals(500L, CallRules.since(CallState.ACTIVE, null, 500L))
        assertEquals(200L, CallRules.since(CallState.ACTIVE, 200L, 500L))
        assertNull(CallRules.since(CallState.RINGING, 200L, 500L))
    }

    @Test
    fun aSecretCallShowsNeitherNameNorNumber() {
        val record = CallRules.record(ongoing.copy(secret = true))!!
        assertEquals("Call", record.name)
        assertNull(record.number)
    }

    @Test
    fun aNotificationThatIsNoCallGivesNoRecord() {
        assertNull(CallRules.record(ongoing.copy(template = null, category = "msg")))
    }

    @Test
    fun theActivePacketListsEveryLiveKey() {
        val keys = CallPackets.active(listOf("a", "b"))["keys"]!!.jsonArray
        assertEquals(listOf("a", "b"), keys.map { it.jsonPrimitive.content })
    }

    @Test
    fun theCallPacketCarriesWhatTheLaptopReads() {
        val body = CallPackets.call(CallRules.record(ongoing)!!)
        assertEquals("active", body["state"]!!.jsonPrimitive.content)
        assertEquals("+15550100", body["number"]!!.jsonPrimitive.content)
        assertEquals("hang_up", body["can"]!!.jsonArray[0].jsonPrimitive.content)
        assertFalse(Json.parseToJsonElement(body.toString()).jsonObject.containsKey("answer"))
        assertEquals(listOf("answer", "decline", "hang_up"), CallPress.entries.map { it.wire })
        assertFalse(CallPress.ANSWER in CallRules.can(decline = true, hangUp = true))
    }

    @Test
    fun aPressNeedingTheAssociationSaysSo() {
        val body = CallPackets.pressed("k", "answer", done = false, needs = CallPackets.NEEDS_OPEN_HERE)
        assertEquals("open_here", body["needs"]!!.jsonPrimitive.content)
        assertFalse("needs" in CallPackets.pressed("k", "answer", done = true, needs = null))
    }

    @Test
    fun whatThePhoneSaysAboutAnActiveCallIsSentAsItsStatus() {
        val voicemail = CallRules.record(ongoing.copy(text = " Direct voicemail\n"))!!
        assertEquals("Direct voicemail", voicemail.status)
        assertEquals("Direct voicemail", CallPackets.call(voicemail)["status"]!!.jsonPrimitive.content)
        val plain = CallRules.record(ongoing)!!
        assertNull(plain.status)
        assertFalse("status" in CallPackets.call(plain))
        assertNull(CallRules.record(ongoing.copy(text = "Direct voicemail", secret = true))!!.status)
        val ringing = ongoing.copy(text = "Incoming call", audioMode = CallRules.MODE_RINGTONE)
        assertNull(CallRules.record(ringing)!!.status)
        assertEquals(80, CallRules.status(CallState.ACTIVE, "x".repeat(200))!!.length)
        assertEquals("On hold 2 calls", CallRules.status(CallState.ACTIVE, "On hold\n2\u0007 calls"))
    }

    @Test
    fun aStatusCarriesNoRunningClockNoDirectionMarksAndNoHalfLetter() {
        assertNull(CallRules.status(CallState.ACTIVE, "Connected 00:42"))
        assertNull(CallRules.status(CallState.ACTIVE, "1:02:03"))
        assertEquals("On hold", CallRules.status(CallState.ACTIVE, "\u202EOn\u2066 hold\u2069"))
        val faces = "\uD83D\uDE00".repeat(100)
        val clipped = CallRules.status(CallState.ACTIVE, faces)!!
        assertEquals(80, clipped.codePointCount(0, clipped.length))
        assertEquals(160, clipped.length)
        val joined = "\u0645\u06CC\u200C\u0634\u0648\u062F"
        assertEquals(joined, CallRules.status(CallState.ACTIVE, joined))
        assertEquals("e\u0301".repeat(80), CallRules.status(CallState.ACTIVE, "e\u0301".repeat(100)))
    }
}
