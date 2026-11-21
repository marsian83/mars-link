package org.kde.kdeconnect.backends.mars.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kde.kdeconnect.backends.mars.camera.CameraFlow.Access
import org.kde.kdeconnect.backends.mars.camera.CameraFlow.Effect

class CameraFlowTest {
    private val back = CameraRequest(CameraPackets.BACK, 1920, 1080, 30)
    private val front = back.copy(lens = CameraPackets.FRONT)

    @Test
    fun streamsOnceTheCameraOpens() {
        val flow = CameraFlow()
        assertEquals(listOf(Effect.StopWatching, Effect.Unask, Effect.Open), flow.start("a", back, Access.Granted))
        assertEquals(CameraPackets.IDLE, flow.state)
        flow.opened()
        assertEquals(CameraPackets.STREAMING, flow.state)
    }

    @Test
    fun aRepeatedStartChangesNothing() {
        val flow = CameraFlow()
        flow.start("a", back, Access.Granted)
        flow.opened()
        assertEquals(emptyList<Effect>(), flow.start("a", back, Access.Granted))
    }

    @Test
    fun anotherLensReopens() {
        val flow = CameraFlow()
        flow.start("a", back, Access.Granted)
        flow.opened()
        assertEquals(listOf(Effect.Close, Effect.StopWatching, Effect.Unask, Effect.Open), flow.start("a", front, Access.Granted))
        assertEquals(front, flow.request)
    }

    @Test
    fun stopClosesAndForgets() {
        val flow = CameraFlow()
        flow.start("a", back, Access.Granted)
        flow.opened()
        assertEquals(listOf(Effect.Close, Effect.Unask, Effect.StopWatching), flow.stop("a"))
        assertEquals(CameraPackets.IDLE, flow.state)
        assertNull(flow.owner)
        assertNull(flow.request)
    }

    @Test
    fun onlyTheOwnerStops() {
        val flow = CameraFlow()
        flow.start("a", back, Access.Granted)
        flow.opened()
        assertEquals(emptyList<Effect>(), flow.stop("b"))
        assertEquals(CameraPackets.STREAMING, flow.state)
    }

    @Test
    fun waitsForAllowThenOpens() {
        val flow = CameraFlow()
        assertEquals(listOf(Effect.StopWatching, Effect.Ask), flow.start("a", back, Access.NeedsAllow))
        assertEquals(CameraPackets.ALLOW, flow.state)
        assertTrue(Effect.Open in flow.accessChanged(Access.Granted))
        flow.opened()
        assertEquals(CameraPackets.STREAMING, flow.state)
    }

    @Test
    fun accessArrivingWhenNothingWaitsDoesNothing() {
        val flow = CameraFlow()
        assertEquals(emptyList<Effect>(), flow.accessChanged(Access.Granted))
        flow.start("a", back, Access.Granted)
        flow.opened()
        assertEquals(emptyList<Effect>(), flow.accessChanged(Access.Granted))
    }

    @Test
    fun noPermissionIsDenied() {
        val flow = CameraFlow()
        assertEquals(listOf(Effect.StopWatching, Effect.Unask), flow.start("a", back, Access.Denied))
        assertEquals(CameraPackets.DENIED, flow.state)
    }

    @Test
    fun anotherAppTakingTheCameraIsBusyUntilItIsFree() {
        val flow = CameraFlow()
        flow.start("a", back, Access.Granted)
        flow.opened()
        assertEquals(listOf(Effect.Close, Effect.WatchAvailability), flow.lost(busy = true))
        assertEquals(CameraPackets.BUSY, flow.state)
        assertEquals(emptyList<Effect>(), flow.lost(busy = true))
        assertTrue(Effect.Open in flow.available(Access.Granted))
        flow.opened()
        assertEquals(CameraPackets.STREAMING, flow.state)
    }

    @Test
    fun aBusyCameraFreedAfterStopStaysClosed() {
        val flow = CameraFlow()
        flow.start("a", back, Access.Granted)
        flow.lost(busy = true)
        flow.stop("a")
        assertEquals(emptyList<Effect>(), flow.available(Access.Granted))
        assertEquals(CameraPackets.IDLE, flow.state)
    }

    @Test
    fun aLateOpenAfterStopIsIgnored() {
        val flow = CameraFlow()
        flow.start("a", back, Access.Granted)
        flow.stop("a")
        flow.opened()
        assertEquals(CameraPackets.IDLE, flow.state)
    }

    @Test
    fun aStartWhileBusyTriesAgain() {
        val flow = CameraFlow()
        flow.start("a", back, Access.Granted)
        flow.lost(busy = true)
        assertTrue(Effect.Open in flow.start("a", back, Access.Granted))
    }
}
