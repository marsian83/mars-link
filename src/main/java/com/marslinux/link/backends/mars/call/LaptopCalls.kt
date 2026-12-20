package com.marslinux.link.backends.mars.call

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.telecom.TelecomManager
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.content.getSystemService
import com.marslinux.link.NetworkPacket
import com.marslinux.link.backends.mars.LaptopFeed
import com.marslinux.link.backends.mars.notify.LaptopNotifications
import com.marslinux.link.backends.mars.notify.NotificationsListener
import com.marslinux.link.backends.mars.notify.NotifyChoices

object LaptopCalls {
    private const val TAG = "MarsLink/Calls"
    private const val REFUSED_PRESS = "answer"

    private val feed = LaptopFeed(TAG, "mars-link calls", ::sendCurrent)
    private val sent = HashMap<String, CallRecord>()
    private val activeSince = HashMap<String, Long>()
    private var listener: NotificationsListener? = null
    private var dialer: String? = null
    private var dialerRead = false
    private var modeWatch: AudioManager.OnModeChangedListener? = null

    @Volatile
    private var app: Context? = null

    fun start(context: Context) {
        app = context.applicationContext
    }

    fun hasLaptops(): Boolean = feed.laptops.isNotEmpty()

    fun laptopAnswered(laptop: String, incoming: Set<String>?) = feed.work {
        if (incoming?.contains(CallPackets.CALL) != true) {
            leave(laptop)
            return@work
        }
        if (!feed.laptops.add(laptop)) return@work
        val context = app ?: return@work
        when {
            !allowed() -> sendNone(laptop)
            listener == null -> NotificationsListener.rebind(context)
            else -> sendCurrent(laptop)
        }
    }

    fun linkReplaced(laptop: String) = feed.work {
        if (laptop in feed.laptops) sendCurrent(laptop)
    }

    fun linkEnded(laptop: String) = feed.work { leave(laptop) }

    fun turnedOn(on: Boolean) = feed.work {
        if (on) feed.laptops.forEach(::sendCurrent) else forgetAll()
    }

    fun listenerConnected(connected: NotificationsListener) = feed.work {
        listener = connected
        dialerRead = false
        feed.laptops.forEach(::sendCurrent)
    }

    fun listenerGone(gone: NotificationsListener) = feed.work {
        if (listener !== gone) return@work
        listener = null
        forgetAll()
    }

    fun posted(posted: StatusBarNotification, ranking: Ranking?) = feed.work {
        if (feed.laptops.isEmpty() || !allowed() || !CallReader.isCall(posted)) return@work
        watchMode()
        val record = CallReader.read(posted, ranking, audioMode(), dialerPackage())?.let(::stamped)
        if (record == null) {
            unwatchModeIfIdle()
            return@work
        }
        if (sent[record.key] == record) return@work
        sent[record.key] = record
        feed.tellAll(CallPackets.CALL, CallPackets.call(record))
    }

    fun removed(key: String) = feed.work {
        activeSince.remove(key)
        if (sent.remove(key) != null) feed.tellAll(CallPackets.ENDED, CallPackets.ended(key))
        unwatchModeIfIdle()
    }

    fun onPacket(laptop: String, packet: NetworkPacket) = feed.work {
        if (laptop !in feed.laptops || packet.type != CallPackets.PRESS) return@work
        val what = packet.getString("what", "")
        press(laptop, packet.getString("key", ""), what, CallPress.entries.firstOrNull { it.wire == what })
    }

    private fun leave(laptop: String) {
        if (!feed.laptops.remove(laptop)) return
        if (feed.laptops.isEmpty()) {
            sent.clear()
            activeSince.clear()
            unwatchMode()
        }
        LaptopNotifications.callsLaptopLeft()
    }

    private fun allowed(): Boolean = app?.let(NotifyChoices::on) == true

    private fun dialerPackage(): String? {
        if (!dialerRead) {
            dialer = runCatching { app?.getSystemService<TelecomManager>()?.defaultDialerPackage }.getOrNull()
            dialerRead = true
        }
        return dialer
    }

    private fun audioMode(): Int = app?.getSystemService<AudioManager>()?.mode ?: AudioManager.MODE_NORMAL

    private fun stamped(record: CallRecord): CallRecord {
        val since = CallRules.since(record.state, activeSince[record.key], System.currentTimeMillis())
        if (since == null) activeSince.remove(record.key) else activeSince[record.key] = since
        return record.copy(since = since)
    }

    private fun watchMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || modeWatch != null) return
        val audio = app?.getSystemService<AudioManager>() ?: return
        val watch = AudioManager.OnModeChangedListener { feed.work(::refreshChanged) }
        modeWatch = watch
        audio.addOnModeChangedListener(feed.worker, watch)
    }

    private fun unwatchMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val watch = modeWatch ?: return
        modeWatch = null
        app?.getSystemService<AudioManager>()?.removeOnModeChangedListener(watch)
    }

    private fun unwatchModeIfIdle() {
        if (sent.isEmpty()) unwatchMode()
    }

    private fun refreshChanged() {
        if (feed.laptops.isEmpty() || !allowed()) return
        current().filter { sent[it.key] != it }.forEach { record ->
            sent[record.key] = record
            feed.tellAll(CallPackets.CALL, CallPackets.call(record))
        }
    }

    private fun current(): List<CallRecord> {
        val listening = listener ?: return emptyList()
        val active = runCatching { listening.activeNotifications.orEmpty() }.getOrElse { return emptyList() }
        val rankings = runCatching { listening.currentRanking }.getOrNull()
        val mode = audioMode()
        val records = active.mapNotNull { posted ->
            val ranking = rankings?.let { map -> Ranking().takeIf { map.getRanking(posted.key, it) } }
            runCatching { CallReader.read(posted, ranking, mode, dialerPackage()) }.getOrNull()?.let(::stamped)
        }
        activeSince.keys.retainAll(records.map(CallRecord::key).toSet())
        return records
    }

    private fun sendCurrent(laptop: String) {
        if (listener == null || !allowed()) return
        watchMode()
        val current = current()
        val gone = sent.keys - current.map(CallRecord::key).toSet()
        gone.forEach { key ->
            sent.remove(key)
            feed.tellAll(CallPackets.ENDED, CallPackets.ended(key))
        }
        current.forEach { record ->
            sent[record.key] = record
            feed.send(laptop, CallPackets.CALL, CallPackets.call(record))
        }
        feed.send(laptop, CallPackets.ACTIVE, CallPackets.active(current.map(CallRecord::key)))
        unwatchModeIfIdle()
    }

    private fun sendNone(laptop: String) = feed.send(laptop, CallPackets.ACTIVE, CallPackets.active(emptyList()))

    private fun forgetAll() {
        sent.clear()
        activeSince.clear()
        unwatchMode()
        feed.laptops.forEach(::sendNone)
    }

    private fun press(laptop: String, key: String, what: String, press: CallPress?) {
        if (what == REFUSED_PRESS) {
            tellPressed(laptop, key, what, done = false, needs = CallPackets.NEEDS_UNSUPPORTED)
            return
        }
        val notification = listener?.let { find(it, key) }?.notification
        val pending = if (press == null || notification == null) null else CallReader.intentToPress(notification, press)
        if (pending == null) {
            tellPressed(laptop, key, what, done = false, needs = null)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && pending.isActivity && !LaptopNotifications.opensHere(laptop)) {
            tellPressed(laptop, key, what, done = false, needs = missing(laptop))
            return
        }
        val done = runCatching { LaptopNotifications.fire(pending, null, null) }
            .onFailure { Log.w(TAG, "a call's button could not be pressed", it) }
            .isSuccess
        tellPressed(laptop, key, what, done, needs = null)
    }

    private fun missing(laptop: String): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && LaptopNotifications.showsMarker(laptop)) {
            CallPackets.NEEDS_OPEN_HERE
        } else {
            CallPackets.NEEDS_UNSUPPORTED
        }

    private fun find(listening: NotificationsListener, key: String): StatusBarNotification? =
        runCatching { listening.getActiveNotifications(arrayOf(key)).orEmpty().firstOrNull() }.getOrNull()

    private fun tellPressed(laptop: String, key: String, what: String, done: Boolean, needs: String?) =
        feed.send(laptop, CallPackets.PRESSED, CallPackets.pressed(key, what, done, needs))
}
