package org.kde.kdeconnect.backends.mars.camera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameGateTest {
    private fun FrameGate.pass(frame: Long, keyframe: Boolean, ok: Boolean = true): Boolean {
        if (!admit(keyframe)) return false
        delivered(frame, keyframe, ok)
        return ok
    }

    @Test
    fun sendsEverythingWhileTheLaneTakesIt() {
        val gate = FrameGate()
        assertTrue(gate.pass(0, keyframe = true))
        (1L..100L).forEach { assertTrue(gate.pass(it, keyframe = false)) }
        assertFalse(gate.wantsSync(100))
    }

    @Test
    fun aFullLaneDropsUntilTheNextKeyframe() {
        val gate = FrameGate()
        gate.pass(0, keyframe = true)
        assertFalse(gate.pass(1, keyframe = false, ok = false))
        assertTrue(gate.wantsSync(1))
        assertFalse(gate.admit(keyframe = false))
        assertFalse(gate.admit(keyframe = false))
        assertTrue(gate.pass(4, keyframe = true))
        assertTrue(gate.pass(5, keyframe = false))
        assertFalse(gate.wantsSync(5))
    }

    @Test
    fun spacesSyncRequests() {
        val gate = FrameGate(syncSpacing = 15)
        gate.pass(0, keyframe = false, ok = false)
        assertTrue(gate.wantsSync(0))
        gate.pass(1, keyframe = true, ok = false)
        assertFalse(gate.wantsSync(1))
        assertFalse(gate.wantsSync(14))
        assertTrue(gate.wantsSync(15))
    }

    @Test
    fun aBacklogStopsSendingUntilAcksCatchUp() {
        val gate = FrameGate(maxBacklog = 45)
        gate.acked(0)
        (0L..45L).forEach { assertTrue(gate.pass(it, keyframe = it == 0L)) }
        assertTrue(gate.pass(46, keyframe = false))
        assertFalse(gate.admit(keyframe = false))
        assertFalse(gate.admit(keyframe = true))
        assertFalse(gate.wantsSync(47))
        gate.acked(30)
        assertTrue(gate.wantsSync(48))
        assertFalse(gate.admit(keyframe = false))
        assertTrue(gate.pass(49, keyframe = true))
        assertTrue(gate.pass(50, keyframe = false))
    }

    @Test
    fun noAcksMeansNoBacklogLimit() {
        val gate = FrameGate(maxBacklog = 5)
        (0L..50L).forEach { assertTrue(gate.pass(it, keyframe = it == 0L)) }
    }

    @Test
    fun anOlderAckDoesNotMoveBack() {
        val gate = FrameGate(maxBacklog = 5)
        (0L..10L).forEach { gate.pass(it, keyframe = it == 0L) }
        gate.acked(8)
        gate.acked(2)
        assertTrue(gate.admit(keyframe = false))
    }
}
