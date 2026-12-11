package com.marslinux.link.backends.mars.clipboard

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.annotation.WorkerThread
import org.json.JSONArray
import org.json.JSONObject
import com.marslinux.link.backends.mars.Core
import com.marslinux.link.helpers.ThreadHelper
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object ClipPictures {
    private const val TAG = "MarsLink/ClipPictures"
    private const val CLIPBOARD = "clipboard"

    private class Arriving(val laptop: String, val file: File, val mime: String, val mark: PictureMark, val offeredAt: Long)

    private val ours = ConcurrentHashMap.newKeySet<Long>()
    private val arriving = ConcurrentHashMap<Long, Arriving>()
    private val sending = ConcurrentHashMap<String, Long>()
    private val registering = Any()

    fun took(context: Context, notice: JSONObject): Boolean {
        val transfer = notice.optLong("transfer", 0)
        if (transfer == 0L) return false
        val kind = notice.optString("kind")
        if (kind == "fileOffer") {
            val mark = notice.optJSONObject(CLIPBOARD) ?: return false
            ours.add(transfer)
            val offeredAt = System.currentTimeMillis()
            val app = context.applicationContext
            ThreadHelper.runOnNewThread { receive(app, notice, ClipPackets.readPictureMark(mark), offeredAt) }
            return true
        }
        if (!synchronized(registering) { transfer in ours }) return false
        if (kind == "transferEnded") ended(context.applicationContext, transfer, notice)
        return true
    }

    @WorkerThread
    fun send(laptop: String, picture: Copy.Picture, mark: PictureMark): Boolean {
        if (!picture.file.isFile) return false
        val fd = ParcelFileDescriptor.open(picture.file, ParcelFileDescriptor.MODE_READ_ONLY).detachFd()
        val offered = JSONObject()
            .put("name", "$CLIPBOARD.${picture.file.extension}")
            .put("size", picture.file.length())
            .put("mime", picture.mime)
            .put("fd", fd)
        return synchronized(registering) {
            val transfer = Core.handOver(
                listOf(fd),
                "sendFiles",
                "device" to laptop,
                "files" to JSONArray().put(offered),
                CLIPBOARD to ClipPackets.pictureMark(mark),
            )
            (transfer as? Number)?.toLong()?.let {
                ours.add(it)
                sending[laptop] = it
            }
            transfer is Number
        }
    }

    @WorkerThread
    fun stopSending(laptop: String) {
        val transfer = sending.remove(laptop) ?: return
        runCatching { Core.ask("cancelTransfer", "transfer" to transfer) }
    }

    @WorkerThread
    private fun receive(context: Context, notice: JSONObject, mark: PictureMark, offeredAt: Long) {
        val transfer = notice.optLong("transfer", 0)
        val laptop = notice.optString("device")
        val files = notice.optJSONArray("files")
        val offered = files?.takeIf { it.length() == 1 }?.optJSONObject(0)
        val size = offered?.optLong("size", -1) ?: -1
        val mime = offered?.optString("mime").orEmpty()
        val takes = size in 1..ClipPackets.LARGEST_PICTURE &&
            mime.startsWith(ClipPackets.IMAGE_PREFIX) && ClipSync.wantsPicture(context, laptop, mark, offeredAt)
        if (!takes) {
            runCatching { Core.ask("refuseFiles", "transfer" to transfer) }
            return
        }
        val file = ClipStore.newFile(context, mime)
        val fd = try {
            ParcelFileDescriptor.open(
                file,
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
            ).detachFd()
        } catch (failure: Exception) {
            Log.w(TAG, "no room for a copied picture: ${failure.javaClass.name}")
            runCatching { Core.ask("refuseFiles", "transfer" to transfer) }
            return
        }
        arriving[transfer] = Arriving(laptop, file, mime, mark, offeredAt)
        val accepted = runCatching {
            Core.handOver(listOf(fd), "acceptFiles", "transfer" to transfer, "fds" to JSONArray().put(fd)) == true
        }.getOrDefault(false)
        if (!accepted) {
            arriving.remove(transfer)
            file.delete()
        }
    }

    private fun ended(context: Context, transfer: Long, notice: JSONObject) {
        ours.remove(transfer)
        sending.values.remove(transfer)
        val came = arriving.remove(transfer) ?: return
        if (notice.optString("outcome") == "done") {
            ClipSync.pictureArrived(context, came.laptop, came.file, came.mime, came.mark, came.offeredAt)
        } else {
            came.file.delete()
        }
    }
}
