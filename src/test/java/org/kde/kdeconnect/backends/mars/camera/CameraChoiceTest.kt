package org.kde.kdeconnect.backends.mars.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraChoiceTest {
    @Test
    fun takesTheAskedSize() {
        assertEquals(1920 to 1080, CameraChoice.size(listOf(4000 to 3000, 1920 to 1080, 1280 to 720), 1920, 1080))
    }

    @Test
    fun fallsBackToTheLargestOfTheSameShape() {
        assertEquals(1280 to 720, CameraChoice.size(listOf(4000 to 3000, 1440 to 1080, 1280 to 720, 640 to 360), 1920, 1080))
    }

    @Test
    fun takesAnotherShapeWhenNoneMatches() {
        assertEquals(1440 to 1080, CameraChoice.size(listOf(4000 to 3000, 1440 to 1080, 640 to 480), 1920, 1080))
    }

    @Test
    fun takesTheSmallestWhenAllAreLarger() {
        assertEquals(2560 to 1440, CameraChoice.size(listOf(3840 to 2160, 2560 to 1440), 1920, 1080))
        assertNull(CameraChoice.size(emptyList(), 1920, 1080))
    }

    @Test
    fun prefersAFixedFrameRate() {
        assertEquals(30 to 30, CameraChoice.fpsRange(listOf(15 to 30, 30 to 30, 7 to 60), 30))
        assertEquals(24 to 30, CameraChoice.fpsRange(listOf(15 to 30, 24 to 30, 60 to 60), 30))
        assertEquals(7 to 60, CameraChoice.fpsRange(listOf(15 to 24, 7 to 60, 120 to 120), 30))
        assertEquals(15 to 24, CameraChoice.fpsRange(listOf(15 to 24, 10 to 20), 30))
    }

    @Test
    fun turnsTheBackCameraWithTheDevice() {
        assertEquals(90, CameraChoice.rotation(90, 0, front = false))
        assertEquals(180, CameraChoice.rotation(90, 90, front = false))
        assertEquals(0, CameraChoice.rotation(90, 270, front = false))
        assertEquals(90, CameraChoice.rotation(90, 359, front = false))
        assertEquals(90, CameraChoice.rotation(90, 30, front = false))
    }

    @Test
    fun turnsTheFrontCameraTheOtherWay() {
        assertEquals(270, CameraChoice.rotation(270, 0, front = true))
        assertEquals(180, CameraChoice.rotation(270, 90, front = true))
        assertEquals(0, CameraChoice.rotation(270, 270, front = true))
    }
}
