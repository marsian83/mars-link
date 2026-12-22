package com.marslinux.link.backends.mars.call

import java.net.URLDecoder
import java.text.BreakIterator

data class CallSeen(
    val key: String,
    val template: String?,
    val category: String?,
    val callType: Int?,
    val title: String?,
    val personName: String?,
    val personUri: String?,
    val video: Boolean,
    val canDecline: Boolean,
    val canHangUp: Boolean,
    val secret: Boolean,
    val audioMode: Int,
    val packageName: String? = null,
    val callApps: Set<String> = emptySet(),
    val text: String? = null,
    val startedAt: Long? = null,
    val dialers: Set<String> = emptySet(),
    val chronometer: Boolean = true,
)

object CallRules {
    const val STYLE_TEMPLATE = "android.app.Notification\$CallStyle"
    const val CATEGORY_CALL = "call"
    const val TYPE_INCOMING = 1
    const val TYPE_ONGOING = 2
    const val TYPE_SCREENING = 3
    const val MODE_NORMAL = 0
    const val MODE_RINGTONE = 1
    const val MODE_IN_CALL = 2
    const val MODE_IN_COMMUNICATION = 3
    private const val NUMBER_PREFIX = "tel:"
    private val GAPS = Regex("[\\s\\p{Cntrl}]+")
    private val MARKS = Regex("[\u061C\u200E\u200F\u202A-\u202E\u2066-\u2069]+")
    private val CLOCK = Regex("\\d{1,2}:\\d{2}")
    private const val LONGEST_STATUS = 80
    private const val LONGEST_PLACED_NUMBER = 80
    private const val LONGEST_PLACE_KEY = 64
    private const val SAME_NUMBER_DIGITS = 7
    private const val SAME_NUMBER_MOST_DIGITS = 10
    private const val ABROAD = "00"
    private const val TRUNK = "0"
    private const val PAUSES = ",;"
    private val PLACEABLE = Regex("[0-9+*#,;]+")
    const val CALLING_LONGEST_MS = 90_000L

    fun isCall(template: String?, category: String?, callType: Int?): Boolean =
        template == STYLE_TEMPLATE || (category == CATEGORY_CALL && callType != null)

    fun state(callType: Int?, audioMode: Int, started: Boolean = true): CallState? = when (callType) {
        TYPE_INCOMING, TYPE_SCREENING -> CallState.RINGING
        TYPE_ONGOING -> when (audioMode) {
            MODE_RINGTONE -> CallState.RINGING
            MODE_NORMAL -> if (started) CallState.ACTIVE else CallState.RINGING
            else -> CallState.ACTIVE
        }
        else -> when (audioMode) {
            MODE_RINGTONE -> CallState.RINGING
            MODE_IN_CALL, MODE_IN_COMMUNICATION -> CallState.ACTIVE
            else -> null
        }
    }

    fun calling(state: CallState, dialer: Boolean, chronometer: Boolean): CallState =
        if (state == CallState.ACTIVE && dialer && !chronometer) CallState.CALLING else state

    fun connected(known: Boolean, startsAtPickup: Boolean, started: Boolean): Boolean = known || (startsAtPickup && started)

    fun settled(state: CallState, connected: Boolean, callingSince: Long, nowMillis: Long): CallState = when {
        state != CallState.CALLING -> state
        connected -> CallState.ACTIVE
        nowMillis - callingSince >= CALLING_LONGEST_MS -> CallState.ACTIVE
        else -> state
    }

    fun placeable(key: String, number: String): Boolean =
        key.isNotEmpty() && key.length <= LONGEST_PLACE_KEY &&
            number.length <= LONGEST_PLACED_NUMBER && PLACEABLE.matches(number)

    fun sameNumber(placed: String, shown: String?): Boolean {
        val placedDigits = dialedDigits(placed)
        val shownDigits = dialedDigits(shown.orEmpty())
        if (placedDigits.isEmpty() || shownDigits.isEmpty()) return false
        val wanted = withoutTrunk(placed, placedDigits)
        val seen = withoutTrunk(shown.orEmpty(), shownDigits)
        val shorter = minOf(wanted.length, seen.length)
        if (shorter < SAME_NUMBER_DIGITS) return placedDigits == shownDigits
        val digits = minOf(shorter, SAME_NUMBER_MOST_DIGITS)
        return wanted.takeLast(digits) == seen.takeLast(digits)
    }

    private fun withoutTrunk(number: String, dialed: String): String =
        if (number.trimStart().startsWith("+") || dialed.startsWith(ABROAD) || dialed.length <= SAME_NUMBER_DIGITS) {
            dialed
        } else {
            dialed.removePrefix(TRUNK)
        }

    private fun dialedDigits(number: String): String = number.takeWhile { it !in PAUSES }.filter(Char::isDigit)

    fun since(state: CallState, known: Long?, pickedUpAt: Long?, nowMillis: Long): Long? =
        if (state == CallState.ACTIVE) known ?: pickedUpAt?.takeIf { it <= nowMillis } ?: nowMillis else null

    fun number(uri: String?): String? =
        uri?.takeIf { it.startsWith(NUMBER_PREFIX, ignoreCase = true) }
            ?.substring(NUMBER_PREFIX.length)
            ?.let { runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it) }
            ?.filter { Character.getType(it) != Character.FORMAT.toInt() }
            ?.trim()?.takeIf { it.isNotEmpty() }

    fun handsFree(packageName: String?, callApps: Set<String>): Boolean =
        packageName != null && packageName in callApps

    fun name(title: String?, personName: String?): String? =
        title?.takeIf { it.isNotBlank() } ?: personName?.takeIf { it.isNotBlank() }

    fun status(state: CallState, text: String?): String? =
        text?.takeIf { state == CallState.ACTIVE && !CLOCK.containsMatchIn(it) }
            ?.replace(MARKS, "")
            ?.replace(GAPS, " ")
            ?.trim()?.let(::clipped)?.trim()?.takeIf { it.isNotEmpty() }

    private fun clipped(text: String): String {
        val letters = BreakIterator.getCharacterInstance().apply { setText(text) }
        val end = letters.next(LONGEST_STATUS)
        return if (end == BreakIterator.DONE) text else text.substring(0, end)
    }

    fun can(decline: Boolean, hangUp: Boolean): List<CallPress> = buildList {
        if (decline) add(CallPress.DECLINE)
        if (hangUp) add(CallPress.HANG_UP)
    }

    fun record(seen: CallSeen): CallRecord? {
        if (!isCall(seen.template, seen.category, seen.callType)) return null
        val dialer = seen.packageName != null && seen.packageName in seen.dialers
        val shown = state(seen.callType, seen.audioMode, started = seen.startedAt != null) ?: return null
        val state = calling(shown, dialer, seen.chronometer)
        return CallRecord(
            key = seen.key,
            state = state,
            name = if (seen.secret) null else name(seen.title, seen.personName),
            number = if (seen.secret) null else number(seen.personUri),
            video = seen.video,
            since = null,
            handsFree = handsFree(seen.packageName, seen.callApps),
            can = can(seen.canDecline, seen.canHangUp),
            status = if (seen.secret) null else status(shown, seen.text),
            dialer = dialer,
            startedAt = seen.startedAt,
        )
    }
}
