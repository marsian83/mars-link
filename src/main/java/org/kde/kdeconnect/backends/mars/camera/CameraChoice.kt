package org.kde.kdeconnect.backends.mars.camera

import java.nio.ByteBuffer
import kotlin.math.abs

object CameraChoice {
    private const val QUARTER = 90
    private const val TURN = 360
    private const val ASPECT_SLACK = 0.01
    private const val NAL_TYPE_MASK = 0x1f
    private const val SPS = 7

    fun size(available: List<Pair<Int, Int>>, width: Int, height: Int): Pair<Int, Int>? {
        if (available.isEmpty()) return null
        if (width to height in available) return width to height
        val area = width.toLong() * height
        val aspect = width.toDouble() / height
        val fitting = available.filter { (w, h) -> w.toLong() * h <= area }
        val sameShape = fitting.filter { (w, h) -> abs(w.toDouble() / h - aspect) < aspect * ASPECT_SLACK }
        return (sameShape.ifEmpty { fitting }).maxByOrNull { (w, h) -> w.toLong() * h }
            ?: available.minBy { (w, h) -> w.toLong() * h }
    }

    fun fpsRange(available: List<Pair<Int, Int>>, fps: Int): Pair<Int, Int>? =
        available.firstOrNull { it.first == fps && it.second == fps }
            ?: available.filter { it.second == fps }.maxByOrNull { it.first }
            ?: available.filter { it.second > fps }.minByOrNull { it.second }
            ?: available.maxByOrNull { it.second }

    fun rotation(sensorDegrees: Int, deviceDegrees: Int, front: Boolean): Int {
        val device = (deviceDegrees + QUARTER / 2) / QUARTER * QUARTER
        val turned = if (front) -device else device
        return ((sensorDegrees + turned) % TURN + TURN) % TURN
    }

    fun startsWithSps(au: ByteBuffer): Boolean {
        val at = au.position()
        val end = au.limit()
        var i = at
        while (i < end && au.get(i).toInt() == 0) i++
        if (i - at < 2 || i >= end - 1 || au.get(i).toInt() != 1) return false
        return au.get(i + 1).toInt() and NAL_TYPE_MASK == SPS
    }
}
