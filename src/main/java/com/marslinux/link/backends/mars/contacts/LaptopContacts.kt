package com.marslinux.link.backends.mars.contacts

import android.Manifest
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.util.Base64
import androidx.annotation.WorkerThread
import com.marslinux.link.NetworkPacket
import com.marslinux.link.backends.mars.LaptopFeed
import com.marslinux.link.backends.mars.call.CallAccess
import com.marslinux.link.backends.mars.call.CallAsk
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

object LaptopContacts {
    private const val TAG = "MarsLink/Contacts"
    private const val SETTLE_MS = 2_000L

    private val feed = LaptopFeed(TAG, "mars-link contacts", ::sendAgain)
    private val bookSince = HashMap<String, Long>()
    private val historyLaptops = HashSet<String>()
    private val book = Watch(ContactsContract.Contacts.CONTENT_URI) { bookSince.keys.toList().forEach { sendBook(it, answering = false) } }
    private val history = Watch(CallLog.Calls.CONTENT_URI) { historyLaptops.toList().forEach { sendHistory(it, answering = false) } }

    @Volatile
    private var app: Context? = null

    fun start(context: Context) {
        app = context.applicationContext
    }

    fun onPacket(laptop: String, packet: NetworkPacket) = feed.work {
        when (packet.type) {
            ContactsPackets.ASK -> {
                bookSince[laptop] = packet.getLong("since", 0L)
                feed.laptops.add(laptop)
                sendBook(laptop, answering = true)
                askFor(laptop, CallAsk.CONTACTS)
            }
            ContactsPackets.HISTORY_ASK -> {
                historyLaptops.add(laptop)
                feed.laptops.add(laptop)
                sendHistory(laptop, answering = true)
                askFor(laptop, CallAsk.CALL_LOG)
            }
            ContactsPackets.PICTURE_ASK -> sendPicture(laptop, packet.getString("id", ""), packet.getString("picture", ""))
        }
        follow()
    }

    fun linkEnded(laptop: String) = feed.work {
        bookSince.remove(laptop)
        historyLaptops.remove(laptop)
        feed.laptops.remove(laptop)
        follow()
    }

    fun allowedChanged() = feed.work {
        feed.laptops.toList().forEach(::sendAgain)
        follow()
    }

    private fun sendAgain(laptop: String) {
        if (laptop in bookSince) sendBook(laptop, answering = true)
        if (laptop in historyLaptops) sendHistory(laptop, answering = true)
    }

    @WorkerThread
    private fun sendBook(laptop: String, answering: Boolean) {
        val context = app ?: return
        val since = bookSince[laptop] ?: return
        if (!allowed(context, Manifest.permission.READ_CONTACTS)) {
            if (answering) feed.send(laptop, ContactsPackets.CONTACTS, ContactsPackets.contactsRefused(since))
            return
        }
        val changes = PhoneBook.read(context, since)
        val nothingNew = !changes.full && changes.people.isEmpty() && changes.gone.isEmpty()
        if (nothingNew && !answering) return
        if (sendAll(laptop, ContactsPackets.CONTACTS, ContactsPackets.contactPages(changes))) bookSince[laptop] = changes.upto
    }

    @WorkerThread
    private fun sendHistory(laptop: String, answering: Boolean) {
        val context = app ?: return
        if (laptop !in historyLaptops) return
        if (!allowed(context, Manifest.permission.READ_CALL_LOG)) {
            if (answering) feed.send(laptop, ContactsPackets.HISTORY, ContactsPackets.historyRefused())
            return
        }
        sendAll(laptop, ContactsPackets.HISTORY, ContactsPackets.historyPages(CallHistory.read(context)))
    }

    @WorkerThread
    private fun sendPicture(laptop: String, id: String, picture: String) {
        val context = app ?: return
        val thumbnail = id.toLongOrNull()
            ?.takeIf { allowed(context, Manifest.permission.READ_CONTACTS) }
            ?.let { PhoneBook.thumbnail(context, it) }
            ?.takeIf { it.hash == picture }
        val jpeg = thumbnail?.let { Base64.encodeToString(it.jpeg, Base64.NO_WRAP) }
        feed.send(laptop, ContactsPackets.PICTURE, ContactsPackets.picture(id, picture, jpeg))
    }

    private fun askFor(laptop: String, ask: CallAsk) {
        app?.let { CallAccess.askOnce(it, laptop, ask) }
    }

    private fun sendAll(laptop: String, type: String, pages: List<JsonObject>): Boolean =
        pages.all { feed.send(laptop, type, it) }

    private fun follow() {
        val context = app ?: return
        book.follow(context, bookSince.isNotEmpty() && allowed(context, Manifest.permission.READ_CONTACTS))
        history.follow(context, historyLaptops.isNotEmpty() && allowed(context, Manifest.permission.READ_CALL_LOG))
    }

    private fun allowed(context: Context, permission: String): Boolean = CallAccess.granted(context, permission)

    private class Watch(private val uri: Uri, private val changed: () -> Unit) : ContentObserver(null) {
        private var registered = false
        private var settling: ScheduledFuture<*>? = null

        fun follow(context: Context, wanted: Boolean) {
            if (wanted == registered) return
            if (wanted) {
                context.contentResolver.registerContentObserver(uri, true, this)
            } else {
                context.contentResolver.unregisterContentObserver(this)
                settling?.cancel(false)
                settling = null
            }
            registered = wanted
        }

        override fun onChange(selfChange: Boolean) = feed.work {
            if (!registered) return@work
            settling?.cancel(false)
            settling = feed.worker.schedule({ feed.work(changed) }, SETTLE_MS, TimeUnit.MILLISECONDS)
        }
    }
}
