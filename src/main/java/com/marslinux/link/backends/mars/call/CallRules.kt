package com.marslinux.link.backends.mars.call

import java.net.URLDecoder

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
)

object CallRules {
    const val STYLE_TEMPLATE = "android.app.Notification\$CallStyle"
    const val CATEGORY_CALL = "call"
    const val HIDDEN_NAME = "Call"
    const val TYPE_INCOMING = 1
    const val TYPE_ONGOING = 2
    const val TYPE_SCREENING = 3
    const val MODE_RINGTONE = 1
    const val MODE_IN_CALL = 2
    const val MODE_IN_COMMUNICATION = 3
    private const val NUMBER_PREFIX = "tel:"

    fun isCall(template: String?, category: String?, callType: Int?): Boolean =
        template == STYLE_TEMPLATE || (category == CATEGORY_CALL && callType != null)

    fun state(callType: Int?, audioMode: Int): CallState? = when (callType) {
        TYPE_INCOMING, TYPE_SCREENING -> CallState.RINGING
        TYPE_ONGOING -> if (audioMode == MODE_RINGTONE) CallState.RINGING else CallState.ACTIVE
        else -> when (audioMode) {
            MODE_RINGTONE -> CallState.RINGING
            MODE_IN_CALL, MODE_IN_COMMUNICATION -> CallState.ACTIVE
            else -> null
        }
    }

    fun since(state: CallState, known: Long?, nowMillis: Long): Long? =
        if (state == CallState.ACTIVE) known ?: nowMillis else null

    fun number(uri: String?): String? =
        uri?.takeIf { it.startsWith(NUMBER_PREFIX, ignoreCase = true) }
            ?.substring(NUMBER_PREFIX.length)
            ?.let { runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it) }
            ?.filter { Character.getType(it) != Character.FORMAT.toInt() }
            ?.trim()?.takeIf { it.isNotEmpty() }

    fun cellular(packageName: String?, callApps: Set<String>): Boolean =
        packageName != null && packageName in callApps

    fun name(title: String?, personName: String?): String =
        title?.takeIf { it.isNotBlank() } ?: personName?.takeIf { it.isNotBlank() } ?: HIDDEN_NAME

    fun can(decline: Boolean, hangUp: Boolean): List<CallPress> = buildList {
        if (decline) add(CallPress.DECLINE)
        if (hangUp) add(CallPress.HANG_UP)
    }

    fun record(seen: CallSeen): CallRecord? {
        if (!isCall(seen.template, seen.category, seen.callType)) return null
        val state = state(seen.callType, seen.audioMode) ?: return null
        return CallRecord(
            key = seen.key,
            state = state,
            name = if (seen.secret) HIDDEN_NAME else name(seen.title, seen.personName),
            number = if (seen.secret) null else number(seen.personUri),
            video = seen.video,
            since = null,
            cellular = cellular(seen.packageName, seen.callApps),
            can = can(seen.canDecline, seen.canHangUp),
        )
    }
}
