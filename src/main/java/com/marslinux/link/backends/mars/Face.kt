package com.marslinux.link.backends.mars

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.marslinux.link.NetworkPacket
import com.marslinux.link.helpers.ThreadHelper
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object Face : WallpaperManager.OnColorsChangedListener {
    const val PACKET = "mars.face"
    const val PICTURE = "mars.face.picture"
    const val ASK = "mars.face.ask"
    val OUTGOING = listOf(PACKET, PICTURE)
    val INCOMING = listOf(ASK)

    private const val TAG = "MarsLink/Face"
    private const val PREFERENCES = "mars_face"
    private const val SHOW_PICTURE = "show_picture"
    private const val PICTURE_HASH = "picture_hash"
    private const val PICTURE_FILE = "face.jpg"
    private const val LONG_SIDE = 960
    private const val QUALITY = 85
    private const val RGB = 0xffffff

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

    fun pictureShown(context: Context): Boolean =
        preferences(context).getBoolean(SHOW_PICTURE, false) && file(context).exists()

    @WorkerThread
    fun showPicture(context: Context, picked: Uri): Boolean {
        val bytes = runCatching { encoded(context, picked) }
            .onFailure { Log.w(TAG, "the picked picture could not be read: ${it.javaClass.name}") }
            .getOrNull() ?: return false
        save(context, bytes)
        tellAll(context)
        return true
    }

    @WorkerThread
    fun hidePicture(context: Context) {
        forget(context)
        tellAll(context)
    }

    @WorkerThread
    fun tell(context: Context, laptop: Laptop) {
        send(laptop.key, PACKET, body(context))
    }

    @WorkerThread
    fun onAsk(context: Context, laptopKey: String, packet: NetworkPacket) {
        val hash = packet.getStringOrNull("picture") ?: return
        if (preferences(context).getString(PICTURE_HASH, null) != hash) return
        val bytes = runCatching { file(context).readBytes() }.getOrNull() ?: return
        send(laptopKey, PICTURE, buildJsonObject {
            put("picture", hash)
            put("jpeg", Base64.encodeToString(bytes, Base64.NO_WRAP))
        })
    }

    @WorkerThread
    private fun tellAll(context: Context) {
        val body = body(context)
        Core.laptops().filter(Laptop::linked).forEach { send(it.key, PACKET, body) }
    }

    private fun body(context: Context): JsonObject {
        val colours = WallpaperManager.getInstance(context)
            .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.let(::colours).orEmpty()
        val picture = if (pictureShown(context)) preferences(context).getString(PICTURE_HASH, null) else null
        return buildJsonObject {
            put("colours", JsonArray(colours.map(::JsonPrimitive)))
            picture?.let { put("picture", it) }
        }
    }

    private fun colours(colors: WallpaperColors): List<String> =
        listOfNotNull(colors.primaryColor, colors.secondaryColor, colors.tertiaryColor)
            .map { "#%06x".format(it.toArgb() and RGB) }

    @Synchronized
    private fun save(context: Context, bytes: ByteArray) {
        file(context).writeBytes(bytes)
        preferences(context).edit {
            putString(PICTURE_HASH, ShortHash.of(bytes))
            putBoolean(SHOW_PICTURE, true)
        }
    }

    @Synchronized
    private fun forget(context: Context) {
        preferences(context).edit {
            putBoolean(SHOW_PICTURE, false)
            remove(PICTURE_HASH)
        }
        file(context).delete()
    }

    private fun encoded(context: Context, picked: Uri): ByteArray {
        val source = ImageDecoder.createSource(context.contentResolver, picked)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val scale = min(1f, LONG_SIDE.toFloat() / max(info.size.width, info.size.height))
            decoder.setTargetSize(
                max(1, (info.size.width * scale).roundToInt()),
                max(1, (info.size.height * scale).roundToInt()),
            )
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun file(context: Context) = File(context.filesDir, PICTURE_FILE)

    private fun preferences(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    @WorkerThread
    private fun send(laptopKey: String, type: String, body: JsonObject) {
        val message = buildJsonObject {
            put("id", System.currentTimeMillis())
            put("type", type)
            put("body", body)
        }
        runCatching { Core.ask("send", "device" to laptopKey, "message" to message.toString()) }
    }
}
