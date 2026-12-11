package com.marslinux.link.backends.mars.clipboard

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.annotation.WorkerThread
import com.marslinux.link.backends.mars.hex
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

sealed interface Copy {
    val key: String

    data class Words(val text: String) : Copy {
        override val key = "text:" + ClipStore.hash(text.toByteArray(Charsets.UTF_8))
    }

    data class Picture(val file: File, val mime: String, override val key: String) : Copy
}

object ClipStore {
    private const val FOLDER = "clipboard"
    private const val KEPT = 4
    private const val BUFFER = 64 * 1024
    private const val PICTURE_KEY = "picture:"

    fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).asList().hex()

    fun newFile(context: Context, mime: String): File {
        val folder = File(context.cacheDir, FOLDER).apply { mkdirs() }
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
        return File(folder, "${System.currentTimeMillis()}-${System.nanoTime()}.$extension")
    }

    @WorkerThread
    fun keep(context: Context, uri: Uri, mime: String): Copy.Picture? {
        val file = newFile(context, mime)
        val key = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input -> copyBounded(input, file) }
        }.getOrNull()
        if (key == null) {
            file.delete()
            return null
        }
        prune(context)
        return Copy.Picture(file, mime, key)
    }

    @WorkerThread
    fun picture(context: Context, file: File, mime: String): Copy.Picture? {
        val key = runCatching { file.inputStream().use { keyOf(it) } }.getOrNull() ?: return null
        prune(context)
        return Copy.Picture(file, mime, key)
    }

    private fun copyBounded(input: InputStream, file: File): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        file.outputStream().use { output ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > ClipPackets.LARGEST_PICTURE) return null
                digest.update(buffer, 0, read)
                output.write(buffer, 0, read)
            }
        }
        return if (total == 0L) null else PICTURE_KEY + digest.digest().asList().hex()
    }

    private fun keyOf(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return PICTURE_KEY + digest.digest().asList().hex()
    }

    private fun prune(context: Context) {
        val files = File(context.cacheDir, FOLDER).listFiles() ?: return
        files.sortedByDescending(File::lastModified).drop(KEPT).forEach(File::delete)
    }
}
