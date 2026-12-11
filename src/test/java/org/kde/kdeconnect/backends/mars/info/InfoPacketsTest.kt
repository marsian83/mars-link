package org.kde.kdeconnect.backends.mars.info

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kde.kdeconnect.backends.mars.packetText

class InfoPacketsTest {
    private val snapshot = Snapshot(
        battery = Battery(64, true, 42, 312),
        storage = Storage(12_000_000_000L, 256_000_000_000L),
        model = "SM-X820",
        android = "16",
        playing = null,
    )

    @Test
    fun carriesTheFullBody() {
        val body = InfoPackets.body(snapshot)
        assertEquals(
            setOf("battery", "charging", "fullIn", "batteryTemp", "storageFree", "storageTotal", "model", "android", "playing"),
            body.keys,
        )
        assertEquals("64", body["battery"]!!.jsonPrimitive.content)
        assertEquals("true", body["charging"]!!.jsonPrimitive.content)
        assertEquals("42", body["fullIn"]!!.jsonPrimitive.content)
        assertEquals("312", body["batteryTemp"]!!.jsonPrimitive.content)
        assertEquals("12000000000", body["storageFree"]!!.jsonPrimitive.content)
        assertEquals("256000000000", body["storageTotal"]!!.jsonPrimitive.content)
        assertEquals("SM-X820", body["model"]!!.jsonPrimitive.content)
        assertEquals("16", body["android"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, body["playing"])
    }

    @Test
    fun leavesOutATemperatureAndroidDidNotGive() {
        val body = InfoPackets.body(snapshot.copy(battery = Battery(64, true, 42)))
        assertFalse("batteryTemp" in body.keys)
    }

    @Test
    fun carriesWhatPlays() {
        val body = InfoPackets.body(snapshot.copy(playing = Playing("Song", "Band", false)))
        val playing = body["playing"]!!.jsonObject
        assertEquals("Song", playing["title"]!!.jsonPrimitive.content)
        assertEquals("Band", playing["artist"]!!.jsonPrimitive.content)
        assertEquals("false", playing["playing"]!!.jsonPrimitive.content)
    }

    @Test
    fun wrapsTheBodyInAPacket() {
        val message = Json.parseToJsonElement(packetText(InfoPackets.INFO, InfoPackets.body(snapshot), 7L)).jsonObject
        assertEquals("mars.device.info", message["type"]!!.jsonPrimitive.content)
        assertEquals("7", message["id"]!!.jsonPrimitive.content)
        assertEquals(InfoPackets.body(snapshot), message["body"])
    }

    @Test
    fun readsTheBatteryIntent() {
        assertEquals(Battery(50, false, -1), Battery.from(level = 50, scale = 100, plugged = 0, chargeTimeMs = 600_000L))
        assertEquals(Battery(75, true, 10), Battery.from(level = 150, scale = 200, plugged = 2, chargeTimeMs = 630_000L))
        assertEquals(Battery(100, true, -1), Battery.from(level = 100, scale = 100, plugged = 1, chargeTimeMs = -1L))
        assertEquals(Battery(0, false, -1), Battery.from(level = -1, scale = -1, plugged = 0, chargeTimeMs = -1L))
        assertEquals(
            Battery(50, false, -1, 287),
            Battery.from(level = 50, scale = 100, plugged = 0, chargeTimeMs = -1L, temperature = 287),
        )
    }

    @Test
    fun onlyLevelAndChargingCountAsAChange() {
        val now = Battery(64, true, 42)
        assertFalse(now.sameAs(null))
        assertTrue(now.sameAs(Battery(64, true, 30)))
        assertTrue(now.sameAs(Battery(64, true, 42, 405)))
        assertFalse(now.sameAs(Battery(63, true, 42)))
        assertFalse(now.sameAs(Battery(64, false, -1)))
    }
}
