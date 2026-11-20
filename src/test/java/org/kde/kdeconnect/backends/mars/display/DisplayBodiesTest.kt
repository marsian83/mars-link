package org.kde.kdeconnect.backends.mars.display

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayBodiesTest {
    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    @Test
    fun touchListsEveryFinger() {
        val body = DisplayBodies.touch(listOf(Contact(0, 0.25f, 0.5f, false), Contact(3, 1f, 0f, false)), stylus = false)
        assertEquals(
            json("""{"touch":[{"id":0,"x":0.25,"y":0.5},{"id":3,"x":1.0,"y":0.0}],"tool":"finger"}"""),
            body,
        )
    }

    @Test
    fun allLiftedIsAnEmptyList() {
        assertEquals(json("""{"touch":[],"tool":"finger"}"""), DisplayBodies.touch(emptyList(), stylus = false))
    }

    @Test
    fun penLeavesThePalmOut() {
        val body = DisplayBodies.touch(listOf(Contact(0, 0.5f, 0.5f, false), Contact(1, 0.75f, 0.25f, true)), stylus = true)
        assertEquals(json("""{"touch":[{"id":1,"x":0.75,"y":0.25}],"tool":"stylus"}"""), body)
    }

    @Test
    fun keepsFractionsOnThePicture() {
        val body = DisplayBodies.touch(listOf(Contact(0, -0.25f, 1.5f, false), Contact(1, Float.NaN, 0.5f, false)), stylus = false)
        assertEquals(json("""{"touch":[{"id":0,"x":0.0,"y":1.0},{"id":1,"x":0.0,"y":0.5}],"tool":"finger"}"""), body)
    }

    @Test
    fun cancelIsEmptyAndMarked() {
        assertEquals(json("""{"touch":[],"tool":"finger","cancel":true}"""), DisplayBodies.cancel(stylus = false))
    }

    @Test
    fun pointerAndWheel() {
        assertEquals(json("""{"pointer":{"x":0.5,"y":0.25},"buttons":2}"""), DisplayBodies.pointer(0.5f, 0.25f, 2))
        assertEquals(json("""{"wheel":{"dx":0.0,"dy":-1.0}}"""), DisplayBodies.wheel(0f, -1f))
    }

    @Test
    fun packetWrapsTheBody() {
        val packet = DisplayBodies.packet(DisplayPackets.ACK, DisplayBodies.ack(7, 42), 1234)
        assertEquals(json("""{"id":1234,"type":"mars.display.ack","body":{"stream":7,"frame":42}}"""), packet)
    }
}
