package com.marslinux.link.backends.mars.notify

import android.app.NotificationManager
import android.content.Intent
import com.marslinux.link.backends.mars.OpenLink
import kotlin.math.abs

data class Seen(
    val ownApp: Boolean,
    val ongoing: Boolean,
    val groupSummary: Boolean,
    val media: Boolean,
    val importance: Int,
    val hasWords: Boolean,
)

data class Choice(
    val index: Int,
    val label: String,
    val takesText: Boolean,
    val opensScreen: Boolean,
    val suggested: Boolean,
    val firesSomething: Boolean,
)

data class Picked(val buttons: List<NoteAction>, val screens: List<NoteAction>, val reply: NoteAction?)

object NotifyRules {
    private const val MOST_SENT = 40
    private const val MOST_BUTTONS = 3
    private const val LONGEST_LABEL = 60
    private const val NEWS_FOR_MS = 60_000L
    private val MAP_SCHEMES = listOf("geo:", "google.navigation:")

    val INBOX_COVERED = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.telegram.messenger.beta",
        "org.thunderdog.challegram",
        "com.Slack",
        "com.google.android.gm",
    )

    fun onByDefault(app: String): Boolean = app !in INBOX_COVERED

    fun travels(seen: Seen): Boolean = when {
        seen.ownApp || seen.ongoing || seen.groupSummary || seen.media -> false
        seen.importance != NotificationManager.IMPORTANCE_UNSPECIFIED &&
            seen.importance < NotificationManager.IMPORTANCE_LOW -> false
        else -> seen.hasWords
    }

    fun quiet(importance: Int): Boolean = importance == NotificationManager.IMPORTANCE_LOW

    fun isNews(posted: Long, now: Long): Boolean = abs(now - posted) <= NEWS_FOR_MS

    fun resent(active: List<Note>, now: Long): List<Note> = active
        .sortedByDescending(Note::posted)
        .take(MOST_SENT)
        .asReversed()
        .map { it.copy(silent = it.silent || !isNews(it.posted, now)) }

    fun pick(choices: List<Choice>, withScreens: Boolean): Picked {
        val usable = choices.filter { it.firesSomething && !it.suggested && it.label.isNotBlank() }
        val reply = usable.firstOrNull { it.takesText }
        val (screens, buttons) = usable
            .filter { !it.takesText && (withScreens || !it.opensScreen) }
            .take(MOST_BUTTONS)
            .partition { it.opensScreen }
        return Picked(buttons.map(::noteAction), screens.map(::noteAction), reply?.let(::noteAction))
    }

    fun laptopLink(action: String?, data: String?): String? =
        data?.takeIf { action == Intent.ACTION_VIEW && (OpenLink.host(it) != null || isMapLink(it)) }

    private fun isMapLink(link: String): Boolean =
        link.length <= OpenLink.LONGEST &&
            link.none { it.isISOControl() } &&
            MAP_SCHEMES.any { link.startsWith(it, ignoreCase = true) }

    private fun noteAction(choice: Choice) = NoteAction(choice.index.toString(), choice.label)

    fun label(title: CharSequence?): String {
        val clean = title?.toString().orEmpty().filter { !it.isISOControl() || it == '\n' }
        val end = if (clean.codePointCount(0, clean.length) > LONGEST_LABEL) clean.offsetByCodePoints(0, LONGEST_LABEL) else clean.length
        return clean.substring(0, end).trim()
    }

    fun matching(labels: List<String>, index: Int?, label: String): Int? {
        if (label.isEmpty()) return null
        if (index != null && labels.getOrNull(index) == label) return index
        return labels.indexOf(label).takeIf { it >= 0 }
    }
}
