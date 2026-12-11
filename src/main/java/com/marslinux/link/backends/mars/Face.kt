package com.marslinux.link.backends.mars

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.WorkerThread
import com.marslinux.link.helpers.ThreadHelper
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object Face : WallpaperManager.OnColorsChangedListener {
    const val PACKET = "mars.face"
    val OUTGOING = listOf(PACKET)

    private const val RGB = 0xffffff
    private val SYSTEM_PALETTE = listOf(
        android.R.color.system_accent1_500,
        android.R.color.system_accent2_500,
        android.R.color.system_accent3_300,
    )

    private var app: Context? = null

    fun watch(context: Context) {
        val appContext = context.applicationContext
        app = appContext
        WallpaperManager.getInstance(appContext).addOnColorsChangedListener(this, Handler(Looper.getMainLooper()))
    }

    fun stopWatching() {
        val appContext = app ?: return
        WallpaperManager.getInstance(appContext).removeOnColorsChangedListener(this)
        app = null
    }

    override fun onColorsChanged(colors: WallpaperColors?, which: Int) {
        if (which and WallpaperManager.FLAG_SYSTEM == 0) return
        val appContext = app ?: return
        ThreadHelper.runOnNewThread { tellAll(appContext) }
    }

    @WorkerThread
    fun tell(context: Context, laptop: Laptop) {
        send(laptop.key, body(context))
    }

    @WorkerThread
    private fun tellAll(context: Context) {
        val body = body(context)
        Core.laptops().filter(Laptop::linked).forEach { send(it.key, body) }
    }

    private fun body(context: Context): JsonObject = buildJsonObject {
        put("colours", JsonArray(colours(context).map(::JsonPrimitive)))
    }

    private fun colours(context: Context): List<String> {
        val fromWallpaper = WallpaperManager.getInstance(context)
            .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            ?.let { listOfNotNull(it.primaryColor, it.secondaryColor, it.tertiaryColor) }
            ?.map { it.toArgb() }
            .orEmpty()
        val argb = fromWallpaper.ifEmpty { systemPalette(context) }
        return argb.map { "#%06x".format(it and RGB) }
    }

    private fun systemPalette(context: Context): List<Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) SYSTEM_PALETTE.map(context::getColor) else emptyList()

    @WorkerThread
    private fun send(laptopKey: String, body: JsonObject) {
        val message = buildJsonObject {
            put("id", System.currentTimeMillis())
            put("type", PACKET)
            put("body", body)
        }
        runCatching { Core.ask("send", "device" to laptopKey, "message" to message.toString()) }
    }
}
