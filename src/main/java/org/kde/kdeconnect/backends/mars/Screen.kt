package org.kde.kdeconnect.backends.mars

import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.RoundedCorner
import android.view.Surface
import androidx.annotation.WorkerThread
import androidx.core.content.getSystemService
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.helpers.ThreadHelper

object Screen : DisplayManager.DisplayListener {
    const val PACKET = "mars.display"
    private const val DEGREES_PER_QUARTER_TURN = 90
    private val CORNERS = intArrayOf(
        RoundedCorner.POSITION_TOP_LEFT,
        RoundedCorner.POSITION_TOP_RIGHT,
        RoundedCorner.POSITION_BOTTOM_RIGHT,
        RoundedCorner.POSITION_BOTTOM_LEFT,
    )

    private var displays: DisplayManager? = null
    private var told: JsonObject? = null

    fun watch(context: Context) {
        val manager = context.getSystemService<DisplayManager>() ?: return
        displays = manager
        manager.registerDisplayListener(this, Handler(Looper.getMainLooper()))
    }

    fun stopWatching() {
        displays?.unregisterDisplayListener(this)
        displays = null
    }

    fun description(context: Context): JsonObject = buildJsonObject {
        put("model", Build.MODEL)
        fields(context.getSystemService<DisplayManager>())?.let { put("screen", it) }
    }

    fun fields(manager: DisplayManager? = displays): JsonObject? {
        val display = manager?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
        val turned = display.rotation == Surface.ROTATION_90 || display.rotation == Surface.ROTATION_270
        return buildJsonObject {
            put("width", metrics.widthPixels)
            put("height", metrics.heightPixels)
            put("rotation", display.rotation * DEGREES_PER_QUARTER_TURN)
            put("density", metrics.densityDpi)
            put("xdpi", if (turned) metrics.ydpi else metrics.xdpi)
            put("ydpi", if (turned) metrics.xdpi else metrics.ydpi)
            corners(display)?.let { put("corners", it) }
            put("cutouts", JsonArray(display.cutout?.boundingRects.orEmpty().map(::bounds)))
            put("folds", JsonArray(emptyList()))
        }
    }

    @WorkerThread
    fun tell(laptop: Laptop) {
        val fields = fields() ?: return
        send(laptop, fields)
    }

    override fun onDisplayChanged(displayId: Int) {
        if (displayId != Display.DEFAULT_DISPLAY) return
        val fields = fields() ?: return
        if (fields == told) return
        told = fields
        ThreadHelper.runOnNewThread {
            Core.laptops().filter(Laptop::linked).forEach { send(it, fields) }
        }
    }

    override fun onDisplayAdded(displayId: Int) = Unit

    override fun onDisplayRemoved(displayId: Int) = Unit

    private fun corners(display: Display): JsonArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val radii = CORNERS.map { display.getRoundedCorner(it)?.radius ?: return null }
        return JsonArray(radii.map(::JsonPrimitive))
    }

    private fun bounds(rect: Rect) = buildJsonObject {
        put("left", rect.left)
        put("top", rect.top)
        put("right", rect.right)
        put("bottom", rect.bottom)
    }

    @WorkerThread
    private fun send(laptop: Laptop, fields: JsonObject) {
        val message = buildJsonObject {
            put("id", System.currentTimeMillis())
            put("type", PACKET)
            put("body", fields)
        }
        runCatching { Core.ask("send", "device" to laptop.key, "message" to message.toString()) }
    }
}
