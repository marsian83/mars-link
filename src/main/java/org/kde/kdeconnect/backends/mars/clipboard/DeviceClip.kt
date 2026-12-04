package org.kde.kdeconnect.backends.mars.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.content.getSystemService
import java.io.File

sealed interface Clip {
    data object Empty : Clip
    data object Hidden : Clip
    data class Text(val text: String) : Clip
    data class Picture(val uri: Uri, val mime: String) : Clip
}

object DeviceClip {
    private const val AUTHORITY_SUFFIX = ".fileprovider"

    fun read(context: Context): Clip {
        val clip = runCatching { context.getSystemService<ClipboardManager>()?.primaryClip }.getOrNull() ?: return Clip.Empty
        if (clip.itemCount == 0) return Clip.Empty
        if (clip.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true) return Clip.Hidden
        val item = clip.getItemAt(0)
        item.text?.toString()?.takeIf(String::isNotEmpty)?.let { return Clip.Text(it) }
        item.uri?.let { uri ->
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                ?: clip.description?.takeIf { it.mimeTypeCount > 0 }?.getMimeType(0)
            if (mime != null && mime.startsWith(ClipPackets.IMAGE_PREFIX)) return Clip.Picture(uri, mime)
        }
        val html = item.htmlText?.let { item.coerceToText(context)?.toString() }
        return html?.takeIf(String::isNotEmpty)?.let { Clip.Text(it) } ?: Clip.Empty
    }

    fun setText(context: Context, text: String) {
        context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText(null, text))
    }

    fun setPicture(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
        val manager = context.getSystemService<ClipboardManager>() ?: return
        manager.setPrimaryClip(ClipData.newUri(context.contentResolver, null, uri))
    }
}
