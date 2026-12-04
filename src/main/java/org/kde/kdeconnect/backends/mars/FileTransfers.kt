package org.kde.kdeconnect.backends.mars

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.annotation.WorkerThread
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import org.json.JSONArray
import org.json.JSONObject
import org.kde.kdeconnect.backends.mars.clipboard.ClipPictures
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect_tp.R
import java.util.concurrent.ConcurrentHashMap

object FileTransfers {
    private const val TAG = "MarsLink/Files"
    private const val NOTIFICATION_TAG = "mars-link files"
    private const val FOLDER = "Download/mars-link/"
    private const val SPARE_BYTES = 64L * 1024 * 1024
    private const val SENT_LINGER_MS = 4_000L
    private const val PERCENT = 100
    private const val MOST_TWINS = 10_000
    private const val MOST_EARLY = 64
    private const val EARLY_KEPT_MS = 60_000L
    private const val CANCEL = "com.marslinux.link.CANCEL_TRANSFER"
    private const val EXTRA_TRANSFER = "transfer"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    val PACKETS = setOf("mars.file.offer", "mars.file.answer", "mars.file.ack", "mars.file.cancel")

    private class Job(
        val laptop: String,
        val sending: Boolean,
        val names: List<String>,
        val mimes: List<String>,
        val uris: List<Uri?> = emptyList(),
    ) {
        val saved: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        @Volatile var finished = false
    }

    private class Early(val notice: JSONObject, val at: Long)

    private class Offer(val transfer: Long, val names: List<String>, val mimes: List<String>, val total: Long)

    private val jobs = ConcurrentHashMap<Long, Job>()
    private val endedEarly = ConcurrentHashMap<Long, Early>()
    private val registering = Any()
    private var started = false

    @Synchronized
    fun start(context: Context) {
        if (started) return
        val app = context.applicationContext
        Core.listen { notice -> onNotice(app, notice) }
        started = true
    }

    fun sending(context: Context, transfer: Long, laptop: String, names: List<String>, mimes: List<String>) {
        val job = Job(laptop, sending = true, names = names, mimes = mimes)
        val early = register(transfer, job)
        showProgress(context, transfer, job, 0, 0)
        if (early != null) ThreadHelper.runOnNewThread { ended(context, early) }
    }

    fun failedToSend(context: Context, laptop: String, names: List<String>, mimes: List<String>, reason: String) {
        val what = what(context, names, mimes)
        val notification = builder(context, NotificationHelper.Channels.FILETRANSFER_ERROR)
            .setContentTitle(context.getString(R.string.mars_send_failed, what, laptop))
            .setContentText(reason)
            .setAutoCancel(true)
            .build()
        post(context, System.nanoTime(), notification)
    }

    fun cancel(transfer: Long) {
        ThreadHelper.runOnNewThread {
            runCatching { Core.ask("cancelTransfer", "transfer" to transfer) }
                .onFailure { Log.w(TAG, "cancelling a transfer failed: ${it.javaClass.name}") }
        }
    }

    fun busy() = jobs.isNotEmpty()

    private fun onNotice(context: Context, notice: JSONObject) {
        if (AppUpdates.handles(notice) || ClipPictures.took(context, notice)) return
        when (notice.optString("kind")) {
            "fileOffer" -> ThreadHelper.runOnNewThread { receive(context, notice) }
            "transferProgress" -> progressed(context, notice)
            "fileSaved" -> saved(context, notice)
            "transferEnded" -> ThreadHelper.runOnNewThread { ended(context, notice) }
        }
    }

    private fun register(transfer: Long, job: Job): JSONObject? = synchronized(registering) {
        jobs[transfer] = job
        endedEarly.remove(transfer)?.notice
    }

    private fun offer(notice: JSONObject): Offer? {
        val transfer = notice.optLong("transfer", 0)
        val files = notice.optJSONArray("files") ?: return null
        if (transfer == 0L || files.length() == 0) return null
        val names = mutableListOf<String>()
        val mimes = mutableListOf<String>()
        var total = 0L
        for (index in 0 until files.length()) {
            val file = files.optJSONObject(index) ?: return null
            val name = file.optString("name").substringAfterLast('/').trim().takeIf { it.isNotEmpty() && it != "." && it != ".." }
                ?: return null
            val size = file.optLong("size", -1)
            if (size < 0) return null
            names.add(name)
            mimes.add(mimeOf(name, file.optString("mime")))
            total += size
        }
        return Offer(transfer, names, mimes, total)
    }

    @WorkerThread
    private fun receive(context: Context, notice: JSONObject) {
        val offer = offer(notice)
        if (offer == null) {
            Log.w(TAG, "a file offer didn't make sense")
            notice.optLong("transfer", 0).takeIf { it != 0L }?.let { transfer ->
                runCatching { Core.ask("refuseFiles", "transfer" to transfer) }
            }
            return
        }
        val transfer = offer.transfer
        val names = offer.names
        val mimes = offer.mimes
        val total = offer.total
        val laptop = laptopName(notice.optString("device"))
        val free = freeBytes(context)
        if (free < total + SPARE_BYTES) {
            Log.i(TAG, "refused ${names.size} files, $total bytes: $free bytes free")
            runCatching { Core.ask("refuseFiles", "transfer" to transfer, "free" to free) }
            noRoom(context, laptop, names, mimes, free, total)
            return
        }
        val uris = mutableListOf<Uri>()
        val fds = mutableListOf<Int>()
        try {
            val taken = takenNames(context).toMutableSet()
            names.forEachIndexed { index, name ->
                val unique = uniqueName(name, taken)
                taken.add(unique)
                val uri = pendingItem(context, unique, mimes[index])
                uris.add(uri)
                val descriptor = context.contentResolver.openFileDescriptor(uri, "w")
                    ?: throw IllegalStateException("no descriptor for a new download")
                fds.add(descriptor.detachFd())
            }
        } catch (failure: Exception) {
            Log.e(TAG, "couldn't make room in Downloads: ${failure.javaClass.name}")
            closeAll(fds)
            deleteAll(context, uris)
            runCatching { Core.ask("refuseFiles", "transfer" to transfer) }
            return
        }
        val job = Job(laptop, sending = false, names = names, mimes = mimes, uris = uris)
        if (register(transfer, job) != null) {
            jobs.remove(transfer, job)
            closeAll(fds)
            deleteAll(context, uris)
            return
        }
        val accepted = try {
            Core.handOver(fds, "acceptFiles", "transfer" to transfer, "fds" to JSONArray(fds)) == true
        } catch (failure: Exception) {
            Log.w(TAG, "the core didn't take the downloads: ${failure.javaClass.name}")
            false
        }
        if (!accepted) {
            jobs.remove(transfer, job)
            deleteAll(context, uris)
            return
        }
        showProgress(context, transfer, job, 0, total)
    }

    private fun closeAll(fds: List<Int>) {
        fds.forEach { runCatching { ParcelFileDescriptor.adoptFd(it).close() } }
    }

    private fun deleteAll(context: Context, uris: List<Uri>) {
        uris.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
    }

    private fun finish(context: Context, uri: Uri) {
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        runCatching { context.contentResolver.update(uri, done, null, null) }
            .onFailure { Log.e(TAG, "couldn't finish a download: ${it.javaClass.name}") }
    }

    private fun progressed(context: Context, notice: JSONObject) {
        val transfer = notice.optLong("transfer", 0)
        val job = jobs[transfer] ?: return
        showProgress(context, transfer, job, notice.optLong("done"), notice.optLong("total"))
    }

    private fun saved(context: Context, notice: JSONObject) {
        val transfer = notice.optLong("transfer", 0)
        val job = jobs[transfer] ?: return
        val index = notice.optInt("index", -1)
        val uri = job.uris.getOrNull(index) ?: return
        if (!job.saved.add(index)) return
        ThreadHelper.runOnNewThread { finish(context, uri) }
    }

    @WorkerThread
    private fun ended(context: Context, notice: JSONObject) {
        val transfer = notice.optLong("transfer", 0)
        val job = synchronized(registering) {
            jobs.remove(transfer).also { if (it == null) keepEarly(transfer, notice) }
        } ?: return
        AppUpdates.maybeInstall(context)
        val outcome = notice.optString("outcome")
        if (!job.sending) {
            job.uris.forEachIndexed { index, uri ->
                when {
                    uri == null || index in job.saved -> Unit
                    outcome == "done" -> finish(context, uri)
                    else -> runCatching { context.contentResolver.delete(uri, null, null) }
                }
            }
        }
        val hide = outcome == "canceled" && notice.optBoolean("here")
        synchronized(job) {
            job.finished = true
            if (hide) {
                context.getSystemService<NotificationManager>()?.cancel(NOTIFICATION_TAG, id(transfer))
            } else {
                post(context, transfer, ending(context, job, notice))
            }
        }
    }

    private fun keepEarly(transfer: Long, notice: JSONObject) {
        val now = SystemClock.elapsedRealtime()
        endedEarly.values.removeIf { now - it.at > EARLY_KEPT_MS }
        if (endedEarly.size < MOST_EARLY) endedEarly[transfer] = Early(notice, now)
    }

    private fun ending(context: Context, job: Job, notice: JSONObject): Notification {
        val what = what(context, job.names, job.mimes)
        val laptop = job.laptop
        val failed = if (job.sending) {
            context.getString(R.string.mars_send_failed, what, laptop)
        } else {
            context.getString(R.string.mars_receive_failed, what, laptop)
        }
        return when (notice.optString("outcome")) {
            "done" -> if (job.sending) {
                builder(context, NotificationHelper.Channels.FILETRANSFER_UPLOAD)
                    .setContentTitle(context.getString(R.string.mars_sent, what, laptop))
                    .setTimeoutAfter(SENT_LINGER_MS)
                    .setAutoCancel(true)
                    .build()
            } else {
                builder(context, NotificationHelper.Channels.FILETRANSFER_COMPLETE)
                    .setContentTitle(context.getString(R.string.mars_saved, what))
                    .setContentText(context.getString(R.string.mars_from, laptop))
                    .setContentIntent(opening(context, job))
                    .setAutoCancel(true)
                    .build()
            }
            "canceled" -> builder(context, NotificationHelper.Channels.FILETRANSFER_ERROR)
                .setContentTitle(failed)
                .setContentText(context.getString(R.string.mars_canceled_on, laptop))
                .setAutoCancel(true)
                .build()
            "refused" -> builder(context, NotificationHelper.Channels.FILETRANSFER_ERROR)
                .setContentTitle(failed)
                .setContentText(
                    if (notice.has("free")) {
                        context.getString(R.string.mars_no_room_there, laptop, size(context, notice.optLong("free")))
                    } else {
                        context.getString(R.string.mars_declined, laptop)
                    }
                )
                .setAutoCancel(true)
                .build()
            else -> builder(context, NotificationHelper.Channels.FILETRANSFER_ERROR)
                .setContentTitle(failed)
                .setContentText(failure(context, job, notice.optString("reason")))
                .setAutoCancel(true)
                .build()
        }
    }

    private fun failure(context: Context, job: Job, reason: String): String = when (reason) {
        "the link was lost" -> context.getString(R.string.mars_link_lost, job.laptop)
        "the device isn't linked" -> context.getString(R.string.mars_not_linked, job.laptop)
        else -> reason.replaceFirstChar { it.uppercase() }
    }

    private fun opening(context: Context, job: Job): PendingIntent {
        val only = job.uris.singleOrNull()
        val open = if (only != null) {
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(only, job.mimes.single())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return PendingIntent.getActivity(context, job.hashCode(), open, FLAGS)
    }

    private fun showProgress(context: Context, transfer: Long, job: Job, done: Long, total: Long) {
        val what = what(context, job.names, job.mimes)
        val title = if (job.sending) {
            context.getString(R.string.mars_sending, what, job.laptop)
        } else {
            context.getString(R.string.mars_receiving, what, job.laptop)
        }
        val channel = if (job.sending) {
            NotificationHelper.Channels.FILETRANSFER_UPLOAD
        } else {
            NotificationHelper.Channels.FILETRANSFER_DOWNLOAD
        }
        val cancel = Intent(context, TransferCancelReceiver::class.java)
            .setAction(CANCEL)
            .putExtra(EXTRA_TRANSFER, transfer)
        val percent = if (total > 0) (done * PERCENT / total).toInt() else 0
        val notification = builder(context, channel)
            .setContentTitle(title)
            .setContentText(if (total > 0) context.getString(R.string.mars_amount, size(context, done), size(context, total)) else null)
            .setProgress(PERCENT, percent, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, context.getString(R.string.mars_cancel), PendingIntent.getBroadcast(context, id(transfer), cancel, FLAGS))
            .build()
        synchronized(job) {
            if (!job.finished) post(context, transfer, notification)
        }
    }

    private fun noRoom(context: Context, laptop: String, names: List<String>, mimes: List<String>, free: Long, total: Long) {
        val notification = builder(context, NotificationHelper.Channels.FILETRANSFER_ERROR)
            .setContentTitle(context.getString(R.string.mars_receive_failed, what(context, names, mimes), laptop))
            .setContentText(context.getString(R.string.mars_no_room_here, size(context, free), size(context, total)))
            .setAutoCancel(true)
            .build()
        post(context, System.nanoTime(), notification)
    }

    private fun builder(context: Context, channel: String) =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

    private fun post(context: Context, transfer: Long, notification: Notification) {
        context.getSystemService<NotificationManager>()?.notify(NOTIFICATION_TAG, id(transfer), notification)
    }

    private fun id(transfer: Long) = (transfer xor (transfer ushr Int.SIZE_BITS)).toInt()

    private fun size(context: Context, bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    fun what(context: Context, names: List<String>, mimes: List<String>): String {
        names.singleOrNull()?.let { return it }
        val count = names.size
        val plural = when {
            mimes.all { it.startsWith("image/") } -> R.plurals.mars_photos
            mimes.all { it.startsWith("video/") } -> R.plurals.mars_videos
            else -> R.plurals.mars_files
        }
        return context.resources.getQuantityString(plural, count, count)
    }

    fun mimeOf(name: String, offered: String?): String {
        if (!offered.isNullOrEmpty() && offered != "application/octet-stream") return offered
        val extension = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }

    private fun laptopName(key: String): String =
        runCatching { Core.laptops().firstOrNull { it.key == key }?.name }.getOrNull() ?: key.take(8)

    private fun freeBytes(context: Context): Long {
        val storage = context.getSystemService<StorageManager>() ?: return Long.MAX_VALUE
        return runCatching { storage.getAllocatableBytes(StorageManager.UUID_DEFAULT) }.getOrDefault(Long.MAX_VALUE)
    }

    private fun takenNames(context: Context): Set<String> {
        val names = mutableSetOf<String>()
        val columns = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
        val where = "${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, columns, where, arrayOf(FOLDER), null)?.use { rows ->
            while (rows.moveToNext()) rows.getString(0)?.let(names::add)
        }
        return names
    }

    private fun uniqueName(name: String, taken: Set<String>): String {
        if (name !in taken) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 }
        val stem = dot?.let { name.substring(0, it) } ?: name
        val extension = dot?.let { name.substring(it) } ?: ""
        return (2..MOST_TWINS).asSequence()
            .map { "$stem ($it)$extension" }
            .firstOrNull { it !in taken } ?: name
    }

    private fun pendingItem(context: Context, name: String, mime: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore refused a new download")
    }

    class TransferCancelReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != CANCEL) return
            val transfer = intent.getLongExtra(EXTRA_TRANSFER, 0)
            if (transfer != 0L) cancel(transfer)
        }
    }
}
