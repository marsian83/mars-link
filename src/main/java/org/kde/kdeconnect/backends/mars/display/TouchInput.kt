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

    fun onTouch(event: MotionEvent): Boolean {
        if (isPointer(event)) return onPointer(event)
        val stylus = stylus(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> now(DisplayBodies.touch(contacts(event), stylus))
            MotionEvent.ACTION_MOVE -> move(DisplayBodies.touch(contacts(event), stylus))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (pending != null) pending = DisplayBodies.touch(contacts(event), stylus)
                now(DisplayBodies.touch(contacts(event, without = event.actionIndex), stylus))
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
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_EXIT -> return true
            MotionEvent.ACTION_CANCEL -> {
                buttons = 0
                now(DisplayBodies.pointer(x(event, 0), y(event, 0), 0))
                return true
            }
        }
        val body = DisplayBodies.pointer(x(event, 0), y(event, 0), event.buttonState)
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

    private fun contacts(event: MotionEvent, without: Int = -1): List<Contact> =
        (0 until event.pointerCount).filter { it != without }.map { index ->
            Contact(event.getPointerId(index), x(event, index), y(event, index), isPen(event.getToolType(index)))
        }

    private fun x(event: MotionEvent, index: Int) = event.getX(index) / view.width.coerceAtLeast(1)

    private fun y(event: MotionEvent, index: Int) = event.getY(index) / view.height.coerceAtLeast(1)

    private fun stylus(event: MotionEvent) = (0 until event.pointerCount).any { isPen(event.getToolType(it)) }

    private fun isPen(tool: Int) = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER

    private fun isPointer(event: MotionEvent) =
        event.isFromSource(InputDevice.SOURCE_MOUSE) || event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
}
