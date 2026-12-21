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
    fun anOngoingCallRingsOnlyInRingtoneMode() {
        assertEquals(CallState.RINGING, CallRules.state(CallRules.TYPE_ONGOING, CallRules.MODE_RINGTONE))
        assertEquals(CallState.ACTIVE, CallRules.state(CallRules.TYPE_ONGOING, CallRules.MODE_IN_CALL))
        assertEquals(CallState.ACTIVE, CallRules.state(CallRules.TYPE_ONGOING, 0))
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
    fun aCallIsCellularOnlyFromTheDialerOrTheSystemCallScreen() {
        val callApps = setOf("com.example.dialer", "com.example.incallui")
        assertTrue(CallRules.cellular("com.example.dialer", callApps))
        assertTrue(CallRules.cellular("com.example.incallui", callApps))
        assertFalse(CallRules.cellular("com.example.chat", callApps))
        assertFalse(CallRules.cellular(null, callApps))
        assertFalse(CallRules.cellular("com.example.chat", emptySet()))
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
        assertEquals(listOf("decline", "hang_up"), CallPress.entries.map { it.wire })
    }

    @Test
    fun aPressNeedingTheAssociationSaysSo() {
        val body = CallPackets.pressed("k", "answer", done = false, needs = CallPackets.NEEDS_OPEN_HERE)
        assertEquals("open_here", body["needs"]!!.jsonPrimitive.content)
        assertFalse("needs" in CallPackets.pressed("k", "answer", done = true, needs = null))
    }
}
