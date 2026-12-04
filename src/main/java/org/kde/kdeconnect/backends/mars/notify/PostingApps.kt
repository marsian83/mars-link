package org.kde.kdeconnect.backends.mars.notify

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import org.kde.kdeconnect.backends.mars.ShortHash
import java.io.ByteArrayOutputStream

class AppIcon(val hash: String, val png: ByteArray)

object PostingApps {
    private const val ICON_PX = 96
    private const val MOST_KEPT = 48
    private const val LOSSLESS = 100

    private val labels = LruCache<String, String>(MOST_KEPT)
    private val icons = LruCache<String, AppIcon>(MOST_KEPT)

    fun label(context: Context, app: String): String = labels[app] ?: readLabel(context, app).also { labels.put(app, it) }

    fun icon(context: Context, app: String): AppIcon? = icons[app] ?: readIcon(context, app)?.also { icons.put(app, it) }

    private fun readLabel(context: Context, app: String): String =
        runCatching {
            val manager = context.packageManager
            manager.getApplicationLabel(manager.getApplicationInfo(app, 0)).toString()
        }.getOrDefault(app)

    private fun readIcon(context: Context, app: String): AppIcon? =
        runCatching {
            val bitmap = context.packageManager.getApplicationIcon(app).toBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, LOSSLESS, out)
            val png = out.toByteArray()
            AppIcon(ShortHash.of(png), png)
        }.getOrNull()
}
