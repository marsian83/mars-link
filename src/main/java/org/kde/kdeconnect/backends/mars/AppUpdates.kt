package org.kde.kdeconnect.backends.mars

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.storage.StorageManager
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.kde.kdeconnect.NetworkPacket
import org.json.JSONArray
import org.json.JSONObject
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect_tp.R
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

enum class UpdateCheck { IDLE, CHECKING, NO_LAPTOP, NO_ANSWER, UP_TO_DATE, DOWNLOADING, WAITING, INSTALLING, FAILED }

object AppUpdates {
    const val CHECK = "mars.update.check"
    const val LATEST = "mars.update.latest"
    private const val APP_VERSION = "appVersion"
    private const val VERSION_CODE = "versionCode"
    private const val ANSWER_WAIT_MS = 10_000L
    private const val TAG = "MarsLink/Update"
    private const val FOLDER = "update"
    private const val SESSION_FILE = "mars-link.apk"
    private const val SPARE_BYTES = 64L * 1024 * 1024
    private const val NOTIFICATION_TAG = "mars-link update"
    private const val NOTIFICATION_ID = 1
    private const val INSTALLED = "com.marslinux.link.UPDATE_INSTALLED"
    private val SHA256_HEX = Regex("[0-9a-f]{64}")
    private const val READ_BLOCK_BYTES = 1024 * 1024

    private class Update(val file: File, val versionCode: Long, val sha256: String)

    private val owned: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val incoming = ConcurrentHashMap<Long, Update>()

    @Volatile
    private var ready: Update? = null

    @Volatile
    private var installing = false

    @Volatile
    private var streaming: Update? = null
    private var started = false

    @Volatile
    private var asked = false
    private val checkState = MutableStateFlow(UpdateCheck.IDLE)
    val checked: StateFlow<UpdateCheck> = checkState

    @Synchronized
    fun start(context: Context) {
        if (started) return
        val app = context.applicationContext
        Core.listen { notice -> onNotice(app, notice) }
        val screenOff = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) maybeInstall(app)
            }
        }
        ContextCompat.registerReceiver(app, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        ThreadHelper.runOnNewThread { pickUpLeftovers(app) }
        started = true
    }

    fun versionCode(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    fun handles(notice: JSONObject): Boolean {
        if (notice.optString("kind") == "fileOffer") return notice.optJSONObject("app") != null
        return notice.has("transfer") && notice.optLong("transfer") in owned
    }

    @WorkerThread
    fun check(context: Context) {
        val app = context.applicationContext
        if (checkState.value in setOf(UpdateCheck.CHECKING, UpdateCheck.DOWNLOADING, UpdateCheck.INSTALLING)) return
        asked = true
        if (ready != null) {
            maybeInstall(app)
            return
        }
        val laptops = runCatching { Core.laptops() }.getOrDefault(emptyList()).filter(Laptop::linked)
        if (laptops.isEmpty()) {
            settle(UpdateCheck.NO_LAPTOP)
            return
        }
        checkState.value = UpdateCheck.CHECKING
        val packet = NetworkPacket(CHECK).apply { this[APP_VERSION] = versionCode(app) }.serialize().trimEnd()
        laptops.forEach { laptop -> runCatching { Core.ask("send", "device" to laptop.key, "message" to packet) } }
        Thread.sleep(ANSWER_WAIT_MS)
        if (checkState.compareAndSet(UpdateCheck.CHECKING, UpdateCheck.NO_ANSWER)) asked = false
    }

    fun onLatest(context: Context, packet: NetworkPacket) {
        if (checkState.value != UpdateCheck.CHECKING) return
        val newer = packet.getLong(VERSION_CODE, 0) > versionCode(context)
        if (newer) {
            checkState.compareAndSet(UpdateCheck.CHECKING, UpdateCheck.DOWNLOADING)
        } else if (checkState.compareAndSet(UpdateCheck.CHECKING, UpdateCheck.UP_TO_DATE)) {
            asked = false
        }
    }

    private fun settle(state: UpdateCheck) {
        if (!asked) return
        asked = false
        checkState.value = state
    }

    fun maybeInstall(context: Context) {
        synchronized(this) {
            val update = ready ?: return
            if (installing) return
            if (!asked && context.getSystemService<PowerManager>()?.isInteractive != false) return
            if (FileTransfers.busy()) {
                if (asked) checkState.value = UpdateCheck.WAITING
                return
            }
            if (asked) checkState.value = UpdateCheck.INSTALLING
            installing = true
            streaming = update
            ThreadHelper.runOnNewThread { install(context.applicationContext, update) }
        }
    }

    private fun onNotice(context: Context, notice: JSONObject) {
        when (notice.optString("kind")) {
            "fileOffer" -> notice.optJSONObject("app")?.let { app ->
                ThreadHelper.runOnNewThread { receive(context, notice, app) }
            }
            "transferEnded" -> {
                val transfer = notice.optLong("transfer", 0)
                owned.remove(transfer)
                incoming.remove(transfer)?.let { update ->
                    val outcome = notice.optString("outcome")
                    ThreadHelper.runOnNewThread { arrived(context, update, outcome) }
                }
            }
        }
    }

    @WorkerThread
    private fun receive(context: Context, notice: JSONObject, app: JSONObject) {
        val transfer = notice.optLong("transfer", 0)
        if (transfer == 0L) return
        owned.add(transfer)
        val files = notice.optJSONArray("files")
        val versionCode = app.optLong("versionCode", 0)
        val sha256 = app.optString("sha256").lowercase()
        val size = files?.optJSONObject(0)?.optLong("size", -1) ?: -1
        val newer = versionCode > maxOf(versionCode(context), ready?.versionCode ?: 0L)
        if (files?.length() != 1 || size < 0 || !SHA256_HEX.matches(sha256) || !newer) {
            Log.i(TAG, "declined update $versionCode")
            runCatching { Core.ask("refuseFiles", "transfer" to transfer) }
            if (newer) settle(UpdateCheck.FAILED)
            return
        }
        val folder = File(context.filesDir, FOLDER).apply { mkdirs() }
        val free = freeBytes(context, folder)
        if (free < size + SPARE_BYTES) {
            Log.i(TAG, "no room for update $versionCode: $free bytes free")
            runCatching { Core.ask("refuseFiles", "transfer" to transfer, "free" to free) }
            settle(UpdateCheck.FAILED)
            return
        }
        val target = File(folder, "$versionCode-$sha256.apk")
        val mode = ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        val fd = try {
            ParcelFileDescriptor.open(target, mode).detachFd()
        } catch (failure: IOException) {
            Log.w(TAG, "couldn't make room for update $versionCode: ${failure.javaClass.name}")
            runCatching { Core.ask("refuseFiles", "transfer" to transfer) }
            settle(UpdateCheck.FAILED)
            return
        }
        incoming[transfer] = Update(target, versionCode, sha256)
        val accepted = try {
            Core.handOver(listOf(fd), "acceptFiles", "transfer" to transfer, "fds" to JSONArray(listOf(fd))) == true
        } catch (failure: Exception) {
            Log.w(TAG, "the core didn't take update $versionCode: ${failure.javaClass.name}")
            false
        }
        if (!accepted) {
            incoming.remove(transfer)
            target.delete()
            settle(UpdateCheck.FAILED)
            return
        }
        if (asked) checkState.value = UpdateCheck.DOWNLOADING
        Log.i(TAG, "receiving update $versionCode, $size bytes")
    }

    @WorkerThread
    private fun arrived(context: Context, update: Update, outcome: String) {
        if (outcome != "done") {
            Log.i(TAG, "update ${update.versionCode} didn't arrive: $outcome")
            update.file.delete()
            settle(UpdateCheck.FAILED)
            return
        }
        if (sha256(update.file) != update.sha256) {
            Log.w(TAG, "update ${update.versionCode} doesn't match its hash; dropped")
            update.file.delete()
            settle(UpdateCheck.FAILED)
            return
        }
        if (!genuine(context, update)) {
            Log.w(TAG, "update ${update.versionCode} isn't a mars-link of ours with that version; dropped")
            update.file.delete()
            settle(UpdateCheck.FAILED)
            return
        }
        keep(update)
        Log.i(TAG, "update ${update.versionCode} is ready")
        maybeInstall(context)
    }

    @Synchronized
    private fun keep(update: Update) {
        val older = ready
        if (older != null && older.versionCode >= update.versionCode) {
            update.file.delete()
            return
        }
        if (older != null && older !== streaming) older.file.delete()
        ready = update
    }

    @Synchronized
    private fun drop() {
        ready?.takeIf { it !== streaming }?.file?.delete()
        ready = null
        installing = false
    }

    @Synchronized
    private fun streamed(update: Update) {
        streaming = null
        if (ready !== update) update.file.delete()
    }

    private fun genuine(context: Context, update: Update): Boolean {
        val manager = context.packageManager
        val theirs = runCatching {
            manager.getPackageArchiveInfo(update.file.path, PackageManager.GET_SIGNING_CERTIFICATES)
        }.getOrNull() ?: return false
        val ours = runCatching {
            manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }.getOrNull() ?: return false
        if (theirs.packageName != context.packageName || theirs.longVersionCode != update.versionCode) return false
        val theirSigning = theirs.signingInfo ?: return false
        val ourSigners = ours.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        if (ourSigners.isEmpty()) return false
        val theirSigners = theirSigning.apkContentsSigners?.toSet().orEmpty()
        val rotatedFromOurs = theirSigning.hasPastSigningCertificates() &&
            theirSigning.signingCertificateHistory.orEmpty().toSet().containsAll(ourSigners)
        return theirSigners == ourSigners || rotatedFromOurs
    }

    @WorkerThread
    private fun pickUpLeftovers(context: Context) {
        val mine = versionCode(context)
        File(context.filesDir, FOLDER).listFiles().orEmpty().forEach { file ->
            val (code, sha256) = file.nameWithoutExtension.split('-', limit = 2).let { it.firstOrNull()?.toLongOrNull() to it.getOrNull(1) }
            val update = if (code == null || sha256 == null || code <= mine) null else Update(file, code, sha256)
            if (update == null || sha256(file) != update.sha256 || !genuine(context, update)) {
                file.delete()
            } else {
                keep(update)
            }
        }
        if (ready != null) maybeInstall(context)
    }

    @WorkerThread
    private fun install(context: Context, update: Update) {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(update.file.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_OTHER)
            }
        }
        val installer = context.packageManager.packageInstaller
        var session: Int? = null
        try {
            val opened = installer.createSession(params)
            session = opened
            installer.openSession(opened).use { open ->
                update.file.inputStream().use { input ->
                    open.openWrite(SESSION_FILE, 0, update.file.length()).use { out ->
                        input.copyTo(out)
                        open.fsync(out)
                    }
                }
                val result = Intent(context, InstallResultReceiver::class.java).setAction(INSTALLED)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                open.commit(PendingIntent.getBroadcast(context, opened, result, flags).intentSender)
            }
            session = null
            Log.i(TAG, "installing update ${update.versionCode}")
        } catch (failure: Exception) {
            Log.e(TAG, "couldn't start installing update ${update.versionCode}: ${failure.javaClass.name}")
            session?.let { runCatching { installer.abandonSession(it) } }
            installing = false
            settle(UpdateCheck.FAILED)
        } finally {
            streamed(update)
        }
    }

    private fun askToConfirm(context: Context, confirm: Intent) {
        if (asked) {
            val shown = runCatching { context.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            if (shown) return
        }
        val update = ready
        val name = update?.let { context.packageManager.getPackageArchiveInfo(it.file.path, 0)?.versionName }
        val open = PendingIntent.getActivity(
            context,
            0,
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, NotificationHelper.Channels.DEFAULT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.mars_update_ready))
            .setContentText(name?.let { context.getString(R.string.mars_update_tap, it) })
            .setContentIntent(open)
            .setAutoCancel(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        context.getSystemService<NotificationManager>()?.notify(NOTIFICATION_TAG, NOTIFICATION_ID, notification)
    }

    private fun freeBytes(context: Context, folder: File): Long {
        val storage = context.getSystemService<StorageManager>() ?: return folder.usableSpace
        return runCatching { storage.getAllocatableBytes(storage.getUuidForPath(folder)) }.getOrDefault(folder.usableSpace)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val block = ByteArray(READ_BLOCK_BYTES)
            while (true) {
                val read = input.read(block)
                if (read < 0) break
                digest.update(block, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    class InstallResultReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != INSTALLED) return
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    Log.i(TAG, "Android wants the update confirmed")
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { askToConfirm(context, it) }
                }
                PackageInstaller.STATUS_SUCCESS -> Log.i(TAG, "updated")
                PackageInstaller.STATUS_FAILURE_ABORTED -> {
                    Log.i(TAG, "the update was declined; asking again after a restart")
                    settle(UpdateCheck.IDLE)
                }
                else -> {
                    Log.w(TAG, "the update didn't install: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    drop()
                    settle(UpdateCheck.FAILED)
                }
            }
        }
    }
}
