package org.kde.kdeconnect.backends.mars.display

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.SurfaceView
import kotlinx.serialization.json.JsonObject

@SuppressLint("ViewConstructor")
class DisplaySurface(context: Context, send: (JsonObject) -> Unit) : SurfaceView(context) {
    val input = TouchInput(this, send)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = input.onTouch(event)

    override fun onGenericMotionEvent(event: MotionEvent): Boolean = input.onGeneric(event) || super.onGenericMotionEvent(event)

    override fun onHoverEvent(event: MotionEvent): Boolean = input.onGeneric(event) || super.onHoverEvent(event)
}
