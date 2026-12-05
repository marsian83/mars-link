package org.kde.kdeconnect.backends.mars

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.WorkerThread
import org.json.JSONArray
import org.json.JSONObject
import org.kde.kdeconnect.helpers.ThreadHelper
import java.io.File
import java.io.IOException
import java.util.UUID

object Files {
    private const val TAG = "MarsLink/Files"
    private const val COPIES = "outgoing"
    private const val FALLBACK_NAME = "file"

    private class Opened(val name: String, val size: Long, val mime: String, val fd: Int)

    fun send(context: Context, laptop: String, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val app = context.applicationContext
        ThreadHelper.runOnNewThread { sendNow(app, laptop, uris) }
    }

    @WorkerThread
    fun sendNow(context: Context, laptop: String, uris: List<Uri>) {
        val name = Core.laptopName(laptop)
        val opened = mutableListOf<Opened>()
        try {
            uris.forEach { opened.add(open(context, it)) }
        } catch (failure: Exception) {
            Log.w(TAG, "couldn't read a file to send: ${failure.javaClass.name}")
            opened.forEach { runCatching { ParcelFileDescriptor.adoptFd(it.fd).close() } }
            val names = opened.map(Opened::name) + List(uris.size - opened.size) { FALLBACK_NAME }
            FileTransfers.failedToSend(context, name, names, names.map { "" }, failure.message ?: failure.javaClass.simpleName)
            return
        }
        val names = opened.map(Opened::name)
        val mimes = opened.map(Opened::mime)
        val files = JSONArray(opened.map {
            JSONObject().put("name", it.name).put("size", it.size).put("mime", it.mime).put("fd", it.fd)
        })
        val transfer = try {
            Core.handOver(opened.map(Opened::fd), "sendFiles", "device" to laptop, "files" to files) as? Number
        } catch (refused: LinkRefused) {
            FileTransfers.failedToSend(context, name, names, mimes, refused.message.orEmpty())
            return
        } catch (failure: RuntimeException) {
            Log.w(TAG, "the core didn't take the files: ${failure.javaClass.name}")
            null
        }
        if (transfer == null) {
            FileTransfers.failedToSend(context, name, names, mimes, "")
            return
        }
        FileTransfers.sending(context, transfer.toLong(), name, names, mimes)
    }

    fun describe(context: Context, uris: List<Uri>): Pair<List<String>, List<String>> {
        val resolver = context.contentResolver
        val names = uris.map { displayName(context, it) }
        val mimes = uris.zip(names) { uri, name ->
            FileTransfers.mimeOf(name, runCatching { resolver.getType(uri) }.getOrNull())
        }
        return names to mimes
    }

    private fun open(context: Context, uri: Uri): Opened {
        val resolver = context.contentResolver
        val name = displayName(context, uri)
        val mime = FileTransfers.mimeOf(name, resolver.getType(uri))
        val descriptor = resolver.openFileDescriptor(uri, "r") ?: throw IOException("$name can't be opened")
        if (descriptor.statSize >= 0) {
            return Opened(name, descriptor.statSize, mime, descriptor.detachFd())
        }
        descriptor.close()
        val copy = File(File(context.cacheDir, COPIES).apply { mkdirs() }, UUID.randomUUID().toString())
        try {
            resolver.openInputStream(uri)?.use { input ->
                copy.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IOException("$name can't be read")
            val reopened = ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
            return Opened(name, reopened.statSize, mime, reopened.detachFd())
        } finally {
            copy.delete()
        }
    }

    private fun displayName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { rows ->
                if (rows.moveToFirst()) rows.getString(0) else null
            }
        }.getOrNull()
        return queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: FALLBACK_NAME
    }
}
