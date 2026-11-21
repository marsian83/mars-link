package org.kde.kdeconnect.backends.mars

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import androidx.core.content.getSystemService
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.helpers.ThreadHelper
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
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
    private const val PICTURE_SOURCE = "picture_source"
    private const val PICTURE_HASH = "picture_hash"
    private const val PICTURE_FILE = "face.jpg"
    private const val LONG_SIDE = 480
    private const val QUALITY = 80
    private const val HASH_BYTES = 8
    private const val RGB = 0xffffff
    private const val PHONE_ASPECT = 9f / 19.5f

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
        preferences(context).getBoolean(SHOW_PICTURE, false) && Environment.isExternalStorageManager()

    fun showPicture(context: Context, show: Boolean) {
        val appContext = context.applicationContext
        preferences(appContext).edit { putBoolean(SHOW_PICTURE, show) }
        ThreadHelper.runOnNewThread { tellAll(appContext) }
    }

    @WorkerThread
    fun tell(context: Context, laptop: Laptop) {
        send(laptop.key, PACKET, body(context))
    }

    @WorkerThread
    fun onAsk(context: Context, laptopKey: String, packet: NetworkPacket) {
        val hash = packet.getStringOrNull("picture") ?: return
        if (preferences(context).getString(PICTURE_HASH, null) != hash) return
        val bytes = runCatching { File(context.filesDir, PICTURE_FILE).readBytes() }.getOrNull() ?: return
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
        val wallpapers = WallpaperManager.getInstance(context)
        val colours = wallpapers.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.let(::colours).orEmpty()
        val picture = if (pictureShown(context)) picture(context, wallpapers, colours) else null
        return buildJsonObject {
            put("colours", JsonArray(colours.map(::JsonPrimitive)))
            picture?.let { put("picture", it) }
        }
    }

    private fun colours(colors: WallpaperColors): List<String> =
        listOfNotNull(colors.primaryColor, colors.secondaryColor, colors.tertiaryColor)
            .map { "#%06x".format(it.toArgb() and RGB) }

    @Synchronized
    private fun picture(context: Context, wallpapers: WallpaperManager, colours: List<String>): String? {
        val preferences = preferences(context)
        val file = File(context.filesDir, PICTURE_FILE)
        val aspect = screenAspect(context)
        val source = "${colours.joinToString(",")}@$LONG_SIDE/$aspect"
        if (preferences.getString(PICTURE_SOURCE, null) == source && file.exists()) {
            return preferences.getString(PICTURE_HASH, null)
        }
        val bytes = runCatching { encoded(wallpapers, aspect) }
            .onFailure { Log.w(TAG, "the wallpaper could not be read", it) }
            .getOrNull() ?: return null
        file.writeBytes(bytes)
        val hash = hash(bytes)
        preferences.edit {
            putString(PICTURE_SOURCE, source)
            putString(PICTURE_HASH, hash)
        }
        return hash
    }

    private fun encoded(wallpapers: WallpaperManager, aspect: Float): ByteArray? {
        val descriptor = wallpapers.getWallpaperFile(WallpaperManager.FLAG_SYSTEM) ?: return null
        val source = ImageDecoder.createSource {
            AssetFileDescriptor(descriptor, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
        }
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            val wider = width.toFloat() / height > aspect
            val cropWidth = if (wider) height * aspect else width.toFloat()
            val cropHeight = if (wider) height.toFloat() else width / aspect
            val scale = min(1f, LONG_SIDE / max(cropWidth, cropHeight))
            val shownWidth = (width * scale).roundToInt()
            val shownHeight = (height * scale).roundToInt()
            val left = ((shownWidth - cropWidth * scale) / 2).roundToInt()
            val top = ((shownHeight - cropHeight * scale) / 2).roundToInt()
            decoder.setTargetSize(shownWidth, shownHeight)
            decoder.crop = Rect(left, top, shownWidth - left, shownHeight - top)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun screenAspect(context: Context): Float {
        val display = context.getSystemService<DisplayManager>()?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return PHONE_ASPECT
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
        val turned = display.rotation == Surface.ROTATION_90 || display.rotation == Surface.ROTATION_270
        val naturalWidth = if (turned) metrics.heightPixels else metrics.widthPixels
        val naturalHeight = if (turned) metrics.widthPixels else metrics.heightPixels
        return if (naturalHeight > 0) naturalWidth.toFloat() / naturalHeight else PHONE_ASPECT
    }

    private fun hash(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).take(HASH_BYTES).joinToString("") { "%02x".format(it) }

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
