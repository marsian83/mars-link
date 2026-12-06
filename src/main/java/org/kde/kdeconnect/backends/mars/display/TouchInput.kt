package org.kde.kdeconnect.backends.mars.display

import android.view.Choreographer
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import kotlinx.serialization.json.JsonObject

class TouchInput(private val view: View, private val send: (JsonObject) -> Unit) : Choreographer.FrameCallback {
    private val choreographer = Choreographer.getInstance()
    private var pending: JsonObject? = null
    private var movedThisFrame = false
    private var buttons = 0
    private var penOnGlass = false
    private val penAway = Runnable { now(DisplayBodies.penAway()) }

    fun onTouch(event: MotionEvent): Boolean {
        if (isPointer(event)) return onPointer(event)
        val stylus = penIndex(event) != null
        if (stylus) view.removeCallbacks(penAway)
        val lifting = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_POINTER_UP
        penOnGlass = stylus && event.actionMasked != MotionEvent.ACTION_CANCEL &&
            !(lifting && isPen(event.getToolType(event.actionIndex)))
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                now(DisplayBodies.touch(contacts(event), stylus, penTouching(event)))
            MotionEvent.ACTION_MOVE -> move(DisplayBodies.touch(contacts(event), stylus, penTouching(event)))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (pending != null) pending = DisplayBodies.touch(contacts(event), stylus, penTouching(event))
                val left = contacts(event, without = event.actionIndex)
                val lifted = penIndex(event)?.takeIf { it == event.actionIndex }
                val pen = if (lifted != null) penSample(event, lifted, touching = false) else penTouching(event)
                now(DisplayBodies.touch(left, stylus, pen))
                if (lifted != null) view.postDelayed(penAway, PEN_AWAY_AFTER_MS)
            }
            MotionEvent.ACTION_CANCEL -> now(DisplayBodies.cancel(stylus))
            else -> return false
        }
        return true
    }

    fun onGeneric(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            now(DisplayBodies.wheel(event.getAxisValue(MotionEvent.AXIS_HSCROLL), event.getAxisValue(MotionEvent.AXIS_VSCROLL)))
            return true
        }
        if (!event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return false
        return onPointer(event)
    }

    fun stop() {
        view.removeCallbacks(penAway)
        choreographer.removeFrameCallback(this)
        pending = null
        movedThisFrame = false
    }

    override fun doFrame(frameTimeNanos: Long) {
        val held = pending
        pending = null
        if (held == null) {
            movedThisFrame = false
            return
        }
        send(held)
        choreographer.postFrameCallback(this)
    }

    private fun onPointer(event: MotionEvent): Boolean {
        val pen = isPen(event.getToolType(0))
        if (pen) view.removeCallbacks(penAway)
        when (event.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> if (pen && penOnGlass) return true
            MotionEvent.ACTION_HOVER_EXIT -> {
                if (pen) view.postDelayed(penAway, PEN_AWAY_AFTER_MS)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                buttons = 0
                now(if (pen) DisplayBodies.penAway() else DisplayBodies.pointer(x(event, 0), y(event, 0), 0))
                return true
            }
        }
        val sample = if (pen) penSample(event, 0, touching = false) else null
        val body = DisplayBodies.pointer(x(event, 0), y(event, 0), event.buttonState, sample)
        if (event.buttonState == buttons) {
            move(body)
        } else {
            buttons = event.buttonState
            now(body)
        }
        return true
    }

    private fun move(body: JsonObject) {
        if (movedThisFrame) {
            pending = body
            return
        }
        movedThisFrame = true
        send(body)
        choreographer.postFrameCallback(this)
    }

    private fun now(body: JsonObject) {
        pending?.let(send)
        pending = null
        send(body)
    }

    private fun penIndex(event: MotionEvent): Int? =
        (0 until event.pointerCount).firstOrNull { isPen(event.getToolType(it)) }

    private fun penTouching(event: MotionEvent): PenSample? =
        penIndex(event)?.let { penSample(event, it, touching = true) }

    private fun penSample(event: MotionEvent, index: Int, touching: Boolean) = PenSample(
        touching = touching,
        x = x(event, index),
        y = y(event, index),
        pressure = event.getPressure(index),
        tilt = event.getAxisValue(MotionEvent.AXIS_TILT, index),
        orientation = event.getOrientation(index),
        eraser = event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER,
        buttons = event.buttonState,
    )

    private fun contacts(event: MotionEvent, without: Int = -1): List<Contact> =
        (0 until event.pointerCount).filter { it != without }.map { index ->
            Contact(event.getPointerId(index), x(event, index), y(event, index), isPen(event.getToolType(index)))
        }

    private fun x(event: MotionEvent, index: Int) = event.getX(index) / view.width.coerceAtLeast(1)

    private fun y(event: MotionEvent, index: Int) = event.getY(index) / view.height.coerceAtLeast(1)

    private fun isPen(tool: Int) = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER

    private fun isPointer(event: MotionEvent) =
        event.isFromSource(InputDevice.SOURCE_MOUSE) || event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE

    private companion object {
        const val PEN_AWAY_AFTER_MS = 100L
    }
}
