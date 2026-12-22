package com.marslinux.link.backends.mars.call

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CallSimsTest {
    private val first = Sim("1", "Alice Mobile")
    private val second = Sim("2", "SIM 2")

    @Test
    fun withNoSimAskedThePhonesDefaultIsUsed() {
        assertEquals(second, CallSims.chosen(SimList(listOf(first, second), default = "2"), asked = null))
    }

    @Test
    fun aPhoneThatAsksEachTimeGetsTheFirstSim() {
        assertEquals(first, CallSims.chosen(SimList(listOf(first, second), default = null), asked = null))
    }

    @Test
    fun anAskedSimIsUsedAndAnUnknownOneIsNone() {
        val sims = SimList(listOf(first, second), default = "1")
        assertEquals(second, CallSims.chosen(sims, asked = "2"))
        assertNull(CallSims.chosen(sims, asked = "9"))
        assertNull(CallSims.chosen(CallSims.NONE, asked = null))
    }

    @Test
    fun theSimsPacketListsEachSimAndTheDefault() {
        val body = CallPackets.sims(SimList(listOf(first, second), default = "2"), needs = null)
        val sims = body["sims"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("1", "2"), sims.map { it["id"]!!.jsonPrimitive.content })
        assertEquals("SIM 2", sims[1]["label"]!!.jsonPrimitive.content)
        assertEquals("2", body["default"]!!.jsonPrimitive.content)
        assertFalse("needs" in body)
        val asking = CallPackets.sims(CallSims.NONE, CallPackets.NEEDS_PHONE_CALLS)
        assertFalse("default" in asking)
        assertEquals("phone_calls", asking["needs"]!!.jsonPrimitive.content)
    }
}
