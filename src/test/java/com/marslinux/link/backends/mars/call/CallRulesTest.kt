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
        startedAt = 1L,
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
    fun theNameIsTheTitleThenThePersonElseNone() {
        assertEquals("Alice", CallRules.name("Alice", "Alice A"))
        assertEquals("Alice A", CallRules.name(" ", "Alice A"))
        assertNull(CallRules.name(null, null))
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
        assertEquals(500L, CallRules.since(CallState.ACTIVE, null, null, 500L))
        assertEquals(200L, CallRules.since(CallState.ACTIVE, 200L, 100L, 500L))
        assertEquals(100L, CallRules.since(CallState.ACTIVE, null, 100L, 500L))
        assertEquals(500L, CallRules.since(CallState.ACTIVE, null, 900L, 500L))
        assertNull(CallRules.since(CallState.RINGING, 200L, 100L, 500L))
    }

    @Test
    fun aSecretCallShowsNeitherNameNorNumber() {
        val record = CallRules.record(ongoing.copy(secret = true))!!
        assertNull(record.name)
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

    @Test
    fun aDialerCallIsCallingUntilItsChronometerShows() {
        val dialing = ongoing.copy(dialers = setOf("com.example.dialer"), packageName = "com.example.dialer", chronometer = false)
        assertEquals(CallState.CALLING, CallRules.record(dialing)!!.state)
        assertEquals(CallState.ACTIVE, CallRules.record(dialing.copy(chronometer = true))!!.state)
        assertEquals(CallState.ACTIVE, CallRules.record(dialing.copy(packageName = "com.example.voip"))!!.state)
        val ringing = dialing.copy(callType = CallRules.TYPE_INCOMING)
        assertEquals(CallState.RINGING, CallRules.record(ringing)!!.state)
    }

    @Test
    fun aCallingCallTurnsActiveAfterNinetySecondsOrOnceItWasConnected() {
        val limit = CallRules.CALLING_LONGEST_MS
        assertEquals(CallState.CALLING, CallRules.settled(CallState.CALLING, false, 1_000L, 1_000L))
        assertEquals(CallState.CALLING, CallRules.settled(CallState.CALLING, false, 1_000L, 1_000L + limit - 1))
        assertEquals(CallState.ACTIVE, CallRules.settled(CallState.CALLING, false, 1_000L, 1_000L + limit))
        assertEquals(CallState.ACTIVE, CallRules.settled(CallState.CALLING, true, 1_000L, 1_000L))
        assertEquals(CallState.RINGING, CallRules.settled(CallState.RINGING, false, 0L, limit * 2))
    }

    @Test
    fun aCallOfADialerThatSetsTheStartAtPickupIsConnectedOnceItHasOne() {
        assertFalse(CallRules.connected(known = false, startsAtPickup = true, started = false))
        assertTrue(CallRules.connected(known = false, startsAtPickup = true, started = true))
        assertFalse(CallRules.connected(known = false, startsAtPickup = false, started = true))
        assertTrue(CallRules.connected(known = true, startsAtPickup = false, started = false))
        val dialing = ongoing.copy(dialers = setOf("com.example.dialer"), packageName = "com.example.dialer", chronometer = false)
        assertNull(CallRules.record(dialing.copy(startedAt = null))!!.startedAt)
        assertEquals(700L, CallRules.record(dialing.copy(startedAt = 700L))!!.startedAt)
    }

    @Test
    fun aCallingCallSendsItsStateAndLeavesTheStatusToTheLaptop() {
        val dialing = ongoing.copy(
            dialers = setOf("com.example.dialer"),
            packageName = "com.example.dialer",
            chronometer = false,
            text = "Dialing",
        )
        val body = CallPackets.call(CallRules.record(dialing)!!.copy(placed = "place:1"))
        assertEquals("calling", body["state"]!!.jsonPrimitive.content)
        assertEquals("place:1", body["placed"]!!.jsonPrimitive.content)
        assertEquals("Dialing", body["status"]!!.jsonPrimitive.content)
        assertFalse("placed" in CallPackets.call(CallRules.record(ongoing)!!))
        assertTrue(CallRules.record(dialing)!!.dialer)
        assertFalse(CallRules.record(ongoing)!!.dialer)
    }

    @Test
    fun onlyACleanNumberAndAShortKeyArePlaced() {
        assertTrue(CallRules.placeable("place:1", "+15550100"))
        assertTrue(CallRules.placeable("place:2", "5550100,,123#"))
        assertTrue(CallRules.placeable("place:2", "5550100;42"))
        assertFalse(CallRules.placeable("", "5550100"))
        assertFalse(CallRules.placeable("k".repeat(65), "5550100"))
        assertFalse(CallRules.placeable("place:3", ""))
        assertFalse(CallRules.placeable("place:4", "555 0100"))
        assertFalse(CallRules.placeable("place:5", "5".repeat(81)))
    }

    @Test
    fun aPlacedNumberMatchesByItsLastDigitsUpToTen() {
        assertTrue(CallRules.sameNumber("5550100", "+1 555-0100"))
        assertTrue(CallRules.sameNumber("+15551230100", "(555) 123-0100"))
        assertFalse(CallRules.sameNumber("5550100", "5550199"))
        assertFalse(CallRules.sameNumber("+15551230100", "+15554560100"))
        assertTrue(CallRules.sameNumber("+15551230100", "+445551230100"))
        assertTrue(CallRules.sameNumber("0655501001", "+31655501001"))
        assertTrue(CallRules.sameNumber("+4930555010", "030555010"))
        assertFalse(CallRules.sameNumber("0555010", "555010"))
        assertTrue(CallRules.sameNumber("0100001", "5550100001"))
    }

    @Test
    fun aNumberWithNoDigitsOrAShortOneMatchesOnlyExactly() {
        assertFalse(CallRules.sameNumber("5550100", null))
        assertFalse(CallRules.sameNumber("", "5550100"))
        assertFalse(CallRules.sameNumber("*#", "Bob"))
        assertFalse(CallRules.sameNumber("123", "+1 555 0123"))
        assertTrue(CallRules.sameNumber("123", "123"))
    }

    @Test
    fun onlyTheDialedPartBeforeAPauseIsMatched() {
        assertTrue(CallRules.sameNumber("5550100,,123#", "+1 555-0100"))
        assertTrue(CallRules.sameNumber("5550100;42", "5550100"))
        assertFalse(CallRules.sameNumber(",5550100", "5550100"))
    }
}
