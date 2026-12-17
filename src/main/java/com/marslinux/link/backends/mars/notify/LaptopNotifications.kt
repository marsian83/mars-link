package com.marslinux.link.backends.mars.notify

import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import android.util.Base64
import android.util.Log
import androidx.core.content.getSystemService
import kotlinx.serialization.json.JsonObject
import com.marslinux.link.NetworkPacket
import com.marslinux.link.backends.mars.Core
import com.marslinux.link.backends.mars.packetText
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object LaptopNotifications {
    private const val TAG = "MarsLink/Notify"
    private const val REPLY_GONE = "The notification is no longer on the device"
    private const val REPLY_REFUSED = "The app didn't take the reply"
    private const val MOST_SENT = 40
    private const val SEND_AGAIN_SECONDS = 5L
    private const val REST_AFTER_SECONDS = 30L

    private class Sent(val app: String, val content: Note)

    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "mars-link notifications") }
    private val laptops = LinkedHashSet<String>()
    private val showMarker: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val owed = HashSet<String>()
    private val sent = HashMap<String, Sent>()
    private var listener: NotificationsListener? = null

    @Volatile
    private var app: Context? = null

    fun start(context: Context) {
        app = context.applicationContext
    }

    fun laptopAnswered(laptop: String, incoming: Set<String>?) = work {
        if (incoming?.contains(NotifyPackets.MARKER_SHOW) == true) showMarker.add(laptop) else showMarker.remove(laptop)
        if (incoming?.contains(NotifyPackets.POSTED) != true) {
            leave(laptop)
            return@work
        }
        if (!laptops.add(laptop)) return@work
        val context = app ?: return@work
        when {
            !allowed(context) -> sendNone(laptop)
            listener == null -> NotificationsListener.rebind(context)
            else -> sendActive(laptop)
        }
    }

    fun linkReplaced(laptop: String) = work {
        if (laptop in laptops) sendActive(laptop)
    }

    fun linkEnded(laptop: String) = work { leave(laptop) }

    fun showsMarker(laptop: String): Boolean = laptop in showMarker

    fun askToShowMarker(laptop: String) = work {
        if (laptop in showMarker) send(laptop, NotifyPackets.MARKER_SHOW, NotifyPackets.markerShow())
    }

    fun stopOpening(context: Context, laptop: String) {
        NotifyChoices.setOpensFrom(context, laptop, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !NotifyChoices.opensFromAny(context)) {
            runCatching { OpenHere.letGo(context) }.onFailure { Log.w(TAG, "the companion could not be let go", it) }
        }
    }

    private fun leave(laptop: String) {
        showMarker.remove(laptop)
        if (!laptops.remove(laptop) || laptops.isNotEmpty()) return
        worker.schedule({ rest() }, REST_AFTER_SECONDS, TimeUnit.SECONDS)
    }

    private fun rest() {
        if (laptops.isNotEmpty()) return
        listener?.stop()
        sent.clear()
    }

    private fun allowed(context: Context) = NotifyChoices.on(context) && NotificationsListener.granted(context)

    fun turnOn(context: Context, on: Boolean) {
        val app = context.applicationContext
        NotifyChoices.setOn(app, on)
        work {
            if (!on) {
                listener?.stop()
                sent.clear()
                laptops.forEach(::sendNone)
            } else if (laptops.isNotEmpty()) {
                NotificationsListener.rebind(app)
            }
        }
    }

    fun appTurned(context: Context, app: String, on: Boolean) {
        NotifyChoices.setAppOn(context.applicationContext, app, on)
        work {
            if (on) {
                laptops.forEach(::sendActive)
                return@work
            }
            val gone = sent.filterValues { it.app == app }.keys
            gone.forEach { key ->
                sent.remove(key)
                laptops.forEach { send(it, NotifyPackets.REMOVED, NotifyPackets.removed(key)) }
            }
        }
    }

    fun listenerConnected(connected: NotificationsListener) = work {
        if (laptops.isEmpty() || !NotifyChoices.on(connected)) {
            connected.stop()
            return@work
        }
        listener = connected
        laptops.forEach(::sendActive)
    }

    fun listenerGone(gone: NotificationsListener) = work {
        if (listener === gone) listener = null
        if (laptops.isEmpty()) return@work
        if (allowed(gone)) NotificationsListener.rebind(gone.applicationContext) else laptops.forEach(::sendNone)
    }

    fun posted(posted: StatusBarNotification, ranking: Ranking?) = work {
        val context = listener?.takeIf { laptops.isNotEmpty() } ?: return@work
        val before = sent[posted.key]
        val note = NoteReader.read(context, posted, ranking, update = before != null)
        if (note == null) {
            if (sent.remove(posted.key) != null) tellAll(NotifyPackets.REMOVED, NotifyPackets.removed(posted.key))
            return@work
        }
        if (before?.content == note.content) return@work
        sent[note.key] = Sent(note.app, note.content)
        if (before != null && NoteReader.endsWithOwnMessage(posted.notification)) return@work
        tellAll(NotifyPackets.POSTED, NotifyPackets.posted(note))
    }

    fun removed(key: String) = work {
        if (sent.remove(key) != null) tellAll(NotifyPackets.REMOVED, NotifyPackets.removed(key))
    }

    fun onPacket(laptop: String, packet: NetworkPacket) = work {
        if (laptop !in laptops) return@work
        when (packet.type) {
            NotifyPackets.ACTION -> press(
                laptop,
                packet.getString("key", ""),
                packet.getString("action", ""),
                packet.getString("label", ""),
            )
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
        val notes = active.sortedByDescending(StatusBarNotification::getPostTime).mapNotNull { posted ->
            val ranking = rankings?.let { map -> Ranking().takeIf { map.getRanking(posted.key, it) } }
            runCatching {
                NoteReader.read(listening, posted, ranking, update = false)
                    ?.takeUnless { NoteReader.endsWithOwnMessage(posted.notification) }
            }.getOrNull()
        }.take(MOST_SENT)
        sent.keys.retainAll(notes.map(Note::key).toSet())
        notes.forEach { note ->
            sent[note.key] = Sent(note.app, note.content)
            send(laptop, NotifyPackets.POSTED, NotifyPackets.posted(note.copy(silent = true)))
        }
        send(laptop, NotifyPackets.ACTIVE, NotifyPackets.active(notes.map(Note::key)))
    }

    private fun sendNone(laptop: String) = send(laptop, NotifyPackets.ACTIVE, NotifyPackets.active(emptyList()))

    private fun press(laptop: String, key: String, actionId: String, label: String) {
        val pressed = (if (actionId == NotifyPackets.TAP) tapped(key) else action(key, actionId, label)?.actionIntent) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && pressed.isActivity) {
            val staysClosed = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_DENIED)
                .toBundle()
            val read = PendingIntent.OnFinished { _, screen, _, _, _ ->
                work { screenRead(laptop, key, actionId, pressed, NotifyRules.laptopLink(screen?.action, screen?.dataString)) }
            }
            runCatching { pressed.send(listener, 0, null, read, null, null, staysClosed) }.onFailure {
                Log.w(TAG, "a notification's screen could not be read", it)
                tellPressed(laptop, key, actionId, Pressed.OnlyHere)
            }
            return
        }
        runCatching { fire(pressed, null, null) }
            .onFailure { Log.w(TAG, "a notification's action could not be fired", it) }
    }

    private fun screenRead(laptop: String, key: String, actionId: String, pressed: PendingIntent, link: String?) {
        val outcome = when {
            link != null -> Pressed.Link(link)
            !opensHere(laptop) -> Pressed.OnlyHere
            !inUse() -> Pressed.Locked
            else -> runCatching { fire(pressed, null, null) }
                .onFailure { Log.i(TAG, "a notification's screen could not be opened: ${it.javaClass.simpleName}") }
                .fold({ Pressed.Opened }, { Pressed.OnlyHere })
        }
        tellPressed(laptop, key, actionId, outcome)
    }

    private fun opensHere(laptop: String): Boolean {
        val context = app ?: return false
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && laptop in showMarker &&
            NotifyChoices.opensFrom(context, laptop) && OpenHere.granted(context)
    }

    private fun inUse(): Boolean {
        val context = app ?: return false
        val locked = context.getSystemService<KeyguardManager>()?.isDeviceLocked != false
        val awake = context.getSystemService<PowerManager>()?.isInteractive == true
        return awake && !locked
    }

    private fun tellPressed(laptop: String, key: String, actionId: String, outcome: Pressed) =
        send(laptop, NotifyPackets.PRESSED, NotifyPackets.pressed(key, actionId, outcome))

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

    private fun tapped(key: String): PendingIntent? =
        listener?.let { find(it, key) }?.notification?.contentIntent
            ?.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && it.isActivity }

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
        val message = packetText(type, body, System.currentTimeMillis())
        val taken = runCatching { Core.ask("send", "device" to laptop, "message" to message) == true }
            .onFailure { Log.w(TAG, "couldn't send $type") }
            .getOrDefault(false)
        if (!taken) sendAgainLater(laptop)
    }

    private fun sendAgainLater(laptop: String) {
        if (!owed.add(laptop)) return
        val again = Runnable {
            owed.remove(laptop)
            if (laptop in laptops) sendActive(laptop)
        }
        worker.schedule(again, SEND_AGAIN_SECONDS, TimeUnit.SECONDS)
    }

    private fun work(step: () -> Unit) = worker.execute {
        runCatching(step).onFailure { Log.w(TAG, "a notification step failed: ${it.javaClass.name}") }
    }
}
