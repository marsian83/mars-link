package com.marslinux.link.backends.mars.call

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.content.getSystemService
import com.marslinux.link.NetworkPacket
import com.marslinux.link.backends.mars.LaptopFeed
import com.marslinux.link.backends.mars.notify.LaptopNotifications
import com.marslinux.link.backends.mars.notify.NotificationsListener
import com.marslinux.link.backends.mars.notify.NotifyChoices
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.TimeUnit

object LaptopCalls {
    private const val TAG = "MarsLink/Calls"
    private val CALL_UNDER_WAY = setOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_CALL_SCREENING)

    private val feed = LaptopFeed(TAG, "mars-link calls", ::sendAll)
    private val sent = HashMap<String, CallRecord>()
    private val activeSince = HashMap<String, Long>()
    private val callingSince = HashMap<String, Long>()
    private val connected = HashSet<String>()
    private val places = CallPlaces()
    private var simsSent: SimList? = null
    private var simsWatch: SimWatch? = null
    private var listener: NotificationsListener? = null
    private var callApps: Set<String>? = null
    private var dialers: Set<String>? = null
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
        watchSims(context)
        sendSims(laptop)
        when {
            !allowed() -> sendNone(laptop)
            listener == null -> NotificationsListener.rebind(context)
            else -> sendCurrent(laptop)
        }
    }

    fun linkReplaced(laptop: String) = feed.work {
        if (laptop in feed.laptops) sendAll(laptop)
    }

    fun allowedChanged() = feed.work {
        val context = app ?: return@work
        if (feed.laptops.isEmpty()) return@work
        watchSims(context)
        feed.laptops.forEach(::sendSims)
    }

    fun linkEnded(laptop: String) = feed.work { leave(laptop) }

    fun turnedOn(on: Boolean) = feed.work {
        if (on) feed.laptops.forEach(::sendCurrent) else forgetAll()
    }

    fun listenerConnected(connected: NotificationsListener) = feed.work {
        listener = connected
        callApps = null
        dialers = null
        feed.laptops.forEach(::sendCurrent)
    }

    fun listenerGone(gone: NotificationsListener) = feed.work {
        if (listener !== gone) return@work
        listener = null
        connected.clear()
        forgetAll()
    }

    fun posted(posted: StatusBarNotification, ranking: Ranking?) = feed.work {
        if (feed.laptops.isEmpty() || !allowed() || !CallReader.isCall(posted)) return@work
        watchMode()
        val record = read(posted, ranking, audioMode())
        if (record == null) {
            restIfIdle()
            return@work
        }
        if (sent[record.key] == record) return@work
        sent[record.key] = record
        feed.tellAll(CallPackets.CALL, CallPackets.call(record))
    }

    fun removed(key: String) = feed.work {
        activeSince.remove(key)
        callingSince.remove(key)
        connected.remove(key)
        places.callEnded(key)
        if (sent.remove(key) != null) feed.tellAll(CallPackets.ENDED, CallPackets.ended(key))
        restIfIdle()
    }

    fun onPacket(laptop: String, packet: NetworkPacket) = feed.work {
        if (laptop !in feed.laptops) return@work
        when (packet.type) {
            CallPackets.PRESS -> {
                val what = packet.getString("what", "")
                press(laptop, packet.getString("key", ""), what, CallPress.entries.firstOrNull { it.wire == what })
            }
            CallPackets.PLACE -> place(laptop, packet.getString("key", ""), packet.getString("number", ""), packet.getStringOrNull("sim"))
        }
    }

    private fun leave(laptop: String) {
        if (!feed.laptops.remove(laptop)) return
        places.laptopLeft(laptop)
        if (feed.laptops.isEmpty()) {
            sent.clear()
            activeSince.clear()
            callingSince.clear()
            unwatchSims()
            restIfIdle()
        }
        LaptopNotifications.callsLaptopLeft()
    }

    private fun allowed(): Boolean = app?.let(NotifyChoices::on) == true

    private fun phoneCallApps(): Set<String> =
        callApps ?: app?.let(PhoneCallApps::of).orEmpty().also { callApps = it }

    private fun phoneDialers(): Set<String> =
        dialers ?: app?.let(PhoneCallApps::dialers).orEmpty().also { dialers = it }

    private fun audioMode(): Int = app?.getSystemService<AudioManager>()?.mode ?: AudioManager.MODE_NORMAL

    private fun read(posted: StatusBarNotification, ranking: Ranking?, mode: Int): CallRecord? {
        val record = CallReader.read(posted, ranking, mode, phoneCallApps(), phoneDialers()) ?: return null
        return stamped(record, posted.packageName)
    }

    private fun stamped(record: CallRecord, dialer: String): CallRecord {
        val now = System.currentTimeMillis()
        val state = settled(record, dialer)
        if (state != CallState.CALLING) connected.add(record.key)
        val since = CallRules.since(state, activeSince[record.key], record.startedAt.takeIf { startsAtPickup(dialer) }, now)
        if (since == null) activeSince.remove(record.key) else activeSince[record.key] = since
        val timed = record.copy(state = state, since = since)
        return timed.copy(placed = if (record.dialer) places.keyFor(timed, now) else null)
    }

    private fun startsAtPickup(dialer: String): Boolean = app?.let { DialerHabits.isStartingAtPickup(it, dialer) } == true

    private fun settled(record: CallRecord, dialer: String): CallState {
        if (record.state != CallState.CALLING) return record.state
        val clock = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
        val started = callingSince.getOrPut(record.key) {
            feed.worker.schedule({ feed.work(::refreshChanged) }, CallRules.CALLING_LONGEST_MS, TimeUnit.MILLISECONDS)
            clock
        }
        val context = app
        if (record.startedAt == null && context != null) DialerHabits.learnStartingAtPickup(context, dialer)
        val answered = CallRules.connected(record.key in connected, startsAtPickup(dialer), record.startedAt != null)
        return CallRules.settled(record.state, answered, started, clock)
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

    private fun restIfIdle() {
        if (sent.isNotEmpty()) return
        unwatchMode()
        callApps = null
        dialers = null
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
            runCatching { read(posted, ranking, mode) }.getOrNull()
        }
        val keys = records.map(CallRecord::key).toSet()
        activeSince.keys.retainAll(keys)
        callingSince.keys.retainAll(keys)
        connected.retainAll(keys)
        places.callsLeft(keys)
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
        restIfIdle()
    }

    private fun sendAll(laptop: String) {
        sendSims(laptop)
        sendCurrent(laptop)
    }

    private fun sendNone(laptop: String) = feed.send(laptop, CallPackets.ACTIVE, CallPackets.active(emptyList()))

    private fun forgetAll() {
        sent.clear()
        activeSince.clear()
        callingSince.clear()
        restIfIdle()
        feed.laptops.forEach(::sendNone)
    }

    private fun press(laptop: String, key: String, what: String, press: CallPress?) {
        if (places.holds(key, System.currentTimeMillis())) {
            endPlaced(laptop, key, what, press)
            return
        }
        val posted = listener?.let { find(it, key) }
        if (press == null || posted == null) {
            tellPressed(laptop, key, what, done = false, needs = null)
            return
        }
        if (posted.packageName in phoneDialers()) {
            pressOnPhone(laptop, key, what, press)
            return
        }
        if (press == CallPress.ANSWER) {
            tellPressed(laptop, key, what, done = false, needs = CallPackets.NEEDS_UNSUPPORTED)
            return
        }
        val notification = posted.notification
        val button = CallReader.intentToPress(notification, press)
        val pending = button?.takeUnless { it == notification.contentIntent }
        if (pending == null) {
            tellPressed(laptop, key, what, done = false, needs = button?.let { CallPackets.NEEDS_UNSUPPORTED })
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && pending.isActivity && !LaptopNotifications.opensHere(laptop)) {
            tellPressed(laptop, key, what, done = false, needs = missing(laptop))
            return
        }
        val done = runCatching { LaptopNotifications.fire(pending, null, null) }
            .onFailure { Log.w(TAG, "a call's button could not be pressed", it) }
            .isSuccess
        Log.i(TAG, "pressed $what on a call for the laptop: done $done")
        tellPressed(laptop, key, what, done, needs = null)
    }

    private fun pressOnPhone(laptop: String, key: String, what: String, press: CallPress) {
        val context = app
        if (context == null) {
            tellPressed(laptop, key, what, done = false, needs = null)
            return
        }
        if (!CallAccess.mayPress(context)) {
            CallAccess.ask(context, laptop, CallAsk.PHONE_CALLS)
            tellPressed(laptop, key, what, done = false, needs = CallPackets.NEEDS_PHONE_CALLS)
            return
        }
        if (press != CallPress.HANG_UP && audioMode() in CALL_UNDER_WAY) {
            tellPressed(laptop, key, what, done = false, needs = CallPackets.NEEDS_UNSUPPORTED)
            return
        }
        val done = if (press == CallPress.ANSWER) CallAccess.answer(context) else CallAccess.endCall(context)
        Log.i(TAG, "pressed $what on the phone call for the laptop through Telecom: done $done")
        tellPressed(laptop, key, what, done, needs = null)
    }

    private fun place(laptop: String, key: String, number: String, sim: String?) {
        val context = app
        if (context == null || !CallRules.placeable(key, number)) {
            tellPlaced(laptop, key, done = false, needs = null)
            return
        }
        if (!allowed()) {
            tellPlaced(laptop, key, done = false, needs = CallPackets.NEEDS_CALLS_OFF)
            return
        }
        if (!CallAccess.mayPlace(context)) {
            CallAccess.ask(context, laptop, CallAsk.PHONE_CALLS)
            tellPlaced(laptop, key, done = false, needs = CallPackets.NEEDS_PHONE_CALLS)
            return
        }
        val accounts = CallAccess.accounts(context)
        val chosen = CallSims.chosen(CallAccess.sims(context, accounts), sim)
        val account = chosen?.let { wanted -> accounts.firstOrNull { it.id == wanted.id } }
        if (account == null) {
            tellPlaced(laptop, key, done = false, needs = CallPackets.NEEDS_CHOOSE_SIM)
            return
        }
        val done = CallAccess.place(context, number, account)
        if (done) places.placed(key, laptop, number, System.currentTimeMillis())
        Log.i(TAG, "placed a phone call for the laptop: done $done")
        tellPlaced(laptop, key, done, needs = null)
    }

    private fun endPlaced(laptop: String, key: String, what: String, press: CallPress?) {
        val context = app
        if (press != CallPress.HANG_UP || context == null) {
            tellPressed(laptop, key, what, done = false, needs = null)
            return
        }
        if (!CallAccess.mayPress(context)) {
            CallAccess.ask(context, laptop, CallAsk.PHONE_CALLS)
            tellPressed(laptop, key, what, done = false, needs = CallPackets.NEEDS_PHONE_CALLS)
            return
        }
        places.forget(key)
        val done = CallAccess.endCall(context)
        Log.i(TAG, "ended the phone call placed for the laptop: done $done")
        tellPressed(laptop, key, what, done, needs = null)
    }

    private fun watchSims(context: Context) {
        val watch = simsWatch ?: SimWatch(context, feed.worker) { feed.work(::simsChanged) }.also { simsWatch = it }
        watch.start()
    }

    private fun unwatchSims() {
        val watch = simsWatch ?: return
        simsWatch = null
        simsSent = null
        watch.stop()
    }

    private fun sendSims(laptop: String) {
        val context = app ?: return
        val sims = CallAccess.sims(context, CallAccess.accounts(context))
        simsSent = sims
        feed.send(laptop, CallPackets.SIMS, simsPacket(context, sims))
        if (allowed()) CallAccess.askOnce(context, laptop, CallAsk.PHONE_CALLS)
    }

    private fun simsChanged() {
        val context = app ?: return
        val sims = CallAccess.sims(context, CallAccess.accounts(context))
        if (sims == simsSent) return
        simsSent = sims
        feed.tellAll(CallPackets.SIMS, simsPacket(context, sims))
    }

    private fun simsPacket(context: Context, sims: SimList): JsonObject =
        CallPackets.sims(sims, CallPackets.NEEDS_PHONE_CALLS.takeUnless { CallAccess.allowed(context, CallAsk.PHONE_CALLS) })

    private fun missing(laptop: String): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && LaptopNotifications.showsMarker(laptop)) {
            CallPackets.NEEDS_OPEN_HERE
        } else {
            CallPackets.NEEDS_UNSUPPORTED
        }

    private fun find(listening: NotificationsListener, key: String): StatusBarNotification? =
        runCatching { listening.getActiveNotifications(arrayOf(key)).orEmpty().firstOrNull() }.getOrNull()

    private fun tellPlaced(laptop: String, key: String, done: Boolean, needs: String?) =
        feed.send(laptop, CallPackets.PLACED, CallPackets.placed(key, done, needs))

    private fun tellPressed(laptop: String, key: String, what: String, done: Boolean, needs: String?) =
        feed.send(laptop, CallPackets.PRESSED, CallPackets.pressed(key, what, done, needs))
}
