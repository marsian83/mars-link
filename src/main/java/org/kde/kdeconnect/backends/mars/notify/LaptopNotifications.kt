package org.kde.kdeconnect.backends.mars.notify

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import android.util.Base64
import android.util.Log
import kotlinx.serialization.json.JsonObject
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.backends.mars.Core
import java.util.concurrent.Executors

object LaptopNotifications {
    private const val TAG = "MarsLink/Notify"
    private const val REPLY_GONE = "The notification is no longer on the device"
    private const val REPLY_REFUSED = "The app didn't take the reply"

    private class Sent(val app: String, val content: Note)

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "mars-link notifications") }
    private val laptops = LinkedHashSet<String>()
    private val sent = HashMap<String, Sent>()
    private var listener: NotificationsListener? = null

    fun start(context: Context) {
        if (NotifyChoices.on(context)) NotificationsListener.rebind(context.applicationContext)
    }

    fun laptopAnswered(laptop: String, incoming: Set<String>?) = worker.execute {
        if (incoming?.contains(NotifyPackets.POSTED) != true) {
            laptops.remove(laptop)
            return@execute
        }
        if (laptops.add(laptop)) sendActive(laptop)
    }

    fun linkEnded(laptop: String) = worker.execute { laptops.remove(laptop) }

    fun turnOn(context: Context, on: Boolean) {
        val app = context.applicationContext
        NotifyChoices.setOn(app, on)
        if (on) {
            NotificationsListener.rebind(app)
            return
        }
        worker.execute {
            listener?.stop()
            sent.clear()
            laptops.forEach { send(it, NotifyPackets.ACTIVE, NotifyPackets.active(emptyList())) }
        }
    }

    fun appTurned(context: Context, app: String, on: Boolean) {
        NotifyChoices.setAppOn(context.applicationContext, app, on)
        worker.execute {
            if (on) {
                laptops.forEach(::sendActive)
                return@execute
            }
            val gone = sent.filterValues { it.app == app }.keys
            gone.forEach { key ->
                sent.remove(key)
                laptops.forEach { send(it, NotifyPackets.REMOVED, NotifyPackets.removed(key)) }
            }
        }
    }

    fun listenerConnected(connected: NotificationsListener) = worker.execute {
        listener = connected
        laptops.forEach(::sendActive)
    }

    fun listenerGone(gone: NotificationsListener) = worker.execute {
        if (listener === gone) listener = null
    }

    fun posted(posted: StatusBarNotification, ranking: Ranking?) = worker.execute {
        val context = listener ?: return@execute
        val before = sent[posted.key]
        val note = NoteReader.read(context, posted, ranking, update = before != null)
        if (note == null) {
            if (sent.remove(posted.key) != null) tellAll(NotifyPackets.REMOVED, NotifyPackets.removed(posted.key))
            return@execute
        }
        if (before?.content == note.content) return@execute
        sent[note.key] = Sent(note.app, note.content)
        if (before != null && NoteReader.endsWithOwnMessage(posted.notification)) return@execute
        tellAll(NotifyPackets.POSTED, NotifyPackets.posted(note))
    }

    fun removed(key: String) = worker.execute {
        if (sent.remove(key) != null) tellAll(NotifyPackets.REMOVED, NotifyPackets.removed(key))
    }

    fun onPacket(laptop: String, packet: NetworkPacket) = worker.execute {
        if (laptop !in laptops) return@execute
        when (packet.type) {
            NotifyPackets.ACTION -> press(packet.getString("key", ""), packet.getString("action", ""), packet.getString("label", ""))
            NotifyPackets.REPLY -> reply(
                laptop,
                packet.getString("key", ""),
                packet.getString("action", ""),
                packet.getString("label", ""),
                packet.getString("text", ""),
            )
            NotifyPackets.DISMISS -> dismiss(packet.getString("key", ""))
            NotifyPackets.ICON_ASK -> sendIcon(laptop, packet.getString("app", ""), packet.getString("icon", ""))
            NotifyPackets.RESEND -> sendActive(laptop)
        }
    }

    private fun sendActive(laptop: String) {
        val listening = listener ?: return
        val active = runCatching { listening.activeNotifications.orEmpty() }.getOrElse { return }
        val rankings = runCatching { listening.currentRanking }.getOrNull()
        val notes = active.mapNotNull { posted ->
            val ranking = rankings?.let { map -> Ranking().takeIf { map.getRanking(posted.key, it) } }
            NoteReader.read(listening, posted, ranking, update = false)
        }
        sent.keys.retainAll(notes.map(Note::key).toSet())
        notes.forEach { note ->
            sent[note.key] = Sent(note.app, note.content)
            send(laptop, NotifyPackets.POSTED, NotifyPackets.posted(note.copy(silent = true)))
        }
        send(laptop, NotifyPackets.ACTIVE, NotifyPackets.active(notes.map(Note::key)))
    }

    private fun press(key: String, actionId: String, label: String) {
        val action = action(key, actionId, label) ?: return
        runCatching { fire(action.actionIntent, null, null) }
            .onFailure { Log.w(TAG, "a notification's action could not be fired", it) }
    }

    private fun reply(laptop: String, key: String, actionId: String, label: String, text: String) {
        val listening = listener
        val action = action(key, actionId, label)
        val input = action?.remoteInputs.orEmpty().firstOrNull { it.allowFreeFormInput }
        if (listening == null || action == null || input == null || text.isBlank()) {
            replied(laptop, key, REPLY_GONE)
            return
        }
        val filled = Intent()
        RemoteInput.addResultsToIntent(action.remoteInputs, filled, Bundle().apply { putCharSequence(input.resultKey, text) })
        RemoteInput.setResultsSource(filled, RemoteInput.SOURCE_FREE_FORM_INPUT)
        val delivered = runCatching { fire(action.actionIntent, listening, filled) }
            .onFailure { Log.w(TAG, "a reply could not be delivered", it) }
            .isSuccess
        replied(laptop, key, if (delivered) null else REPLY_REFUSED)
    }

    private fun replied(laptop: String, key: String, error: String?) =
        send(laptop, NotifyPackets.REPLIED, NotifyPackets.replied(key, error))

    private fun fire(intent: PendingIntent, context: Context?, filled: Intent?) {
        val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
        } else {
            null
        }
        intent.send(context, 0, filled, null, null, null, options)
    }

    private fun dismiss(key: String) {
        val listening = listener ?: return
        val posted = find(listening, key) ?: return
        if (posted.isClearable) runCatching { listening.cancelNotification(key) }
    }

    private fun sendIcon(laptop: String, app: String, hash: String) {
        val png = listener?.let { PostingApps.icon(it, app) }?.takeIf { it.hash == hash }?.png
        send(laptop, NotifyPackets.ICON, NotifyPackets.icon(app, hash, png?.let { Base64.encodeToString(it, Base64.NO_WRAP) }))
    }

    private fun action(key: String, actionId: String, label: String): Notification.Action? {
        val listening = listener ?: return null
        val notification = find(listening, key)?.notification ?: return null
        val index = NotifyRules.matching(NoteReader.actionLabels(notification), actionId.toIntOrNull(), label) ?: return null
        return notification.actions?.getOrNull(index)?.takeIf { it.actionIntent != null }
    }

    private fun find(listening: NotificationsListener, key: String): StatusBarNotification? =
        runCatching { listening.getActiveNotifications(arrayOf(key)).orEmpty().firstOrNull() }.getOrNull()

    private fun tellAll(type: String, body: JsonObject) = laptops.forEach { send(it, type, body) }

    private fun send(laptop: String, type: String, body: JsonObject) {
        runCatching { Core.ask("send", "device" to laptop, "message" to NotifyPackets.message(type, body, System.currentTimeMillis())) }
            .onFailure { Log.w(TAG, "couldn't send $type") }
    }
}
