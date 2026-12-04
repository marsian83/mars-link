package org.kde.kdeconnect.backends.mars.notify

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifyRulesTest {
    private val message = Seen(
        ownApp = false,
        ongoing = false,
        groupSummary = false,
        media = false,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
        hasWords = true,
    )

    private fun choice(index: Int, label: String) =
        Choice(index, label, takesText = false, opensScreen = false, suggested = false, firesSomething = true)

    @Test
    fun anOrdinaryMessageTravels() {
        assertTrue(NotifyRules.travels(message))
        assertTrue(NotifyRules.travels(message.copy(importance = NotificationManager.IMPORTANCE_LOW)))
        assertTrue(NotifyRules.travels(message.copy(importance = NotificationManager.IMPORTANCE_UNSPECIFIED)))
    }

    @Test
    fun ongoingSummariesMediaOwnAndMinimalStayHome() {
        listOf(
            message.copy(ownApp = true),
            message.copy(ongoing = true),
            message.copy(groupSummary = true),
            message.copy(media = true),
            message.copy(hasWords = false),
            message.copy(importance = NotificationManager.IMPORTANCE_MIN),
            message.copy(importance = NotificationManager.IMPORTANCE_NONE),
        ).forEach { assertFalse(it.toString(), NotifyRules.travels(it)) }
    }

    @Test
    fun inboxAppsStartOff() {
        listOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "com.Slack", "com.google.android.gm")
            .forEach { assertFalse(it, NotifyRules.onByDefault(it)) }
        assertTrue(NotifyRules.onByDefault("org.example.calendar"))
    }

    @Test
    fun replyIsTheFirstTextActionAndScreensAndSuggestionsAreLeftOut() {
        val picked = NotifyRules.pick(
            listOf(
                choice(0, "Open").copy(opensScreen = true),
                choice(1, "Reply").copy(takesText = true),
                choice(2, "Thanks!").copy(suggested = true),
                choice(3, "Mark as read"),
                choice(4, "Broken").copy(firesSomething = false),
                choice(5, " "),
            ),
        )
        assertEquals(NoteAction("1", "Reply"), picked.reply)
        assertEquals(listOf(NoteAction("3", "Mark as read")), picked.buttons)
    }

    @Test
    fun atMostThreeButtons() {
        val picked = NotifyRules.pick((0..5).map { choice(it, "Action $it") })
        assertEquals(3, picked.buttons.size)
        assertNull(picked.reply)
    }

    @Test
    fun anActionIsFoundByItsIndexWhileTheLabelStillMatchesElseByLabel() {
        val labels = listOf("Archive", "Mark as read")
        assertEquals(1, NotifyRules.matching(labels, 1, "Mark as read"))
        assertEquals(1, NotifyRules.matching(labels, 0, "Mark as read"))
        assertEquals(0, NotifyRules.matching(labels, 7, "Archive"))
        assertNull(NotifyRules.matching(labels, 1, "Delete"))
        assertNull(NotifyRules.matching(labels, 0, ""))
    }

    @Test
    fun labelsAreCutLikeTheLaptopCutsThem() {
        assertEquals("Reply", NotifyRules.label("  Re\u0007ply "))
        assertEquals(60, NotifyRules.label("a".repeat(80)).length)
        assertEquals(60, NotifyRules.label("\uD83D\uDE00".repeat(80)).codePointCount(0, 120))
        assertEquals("", NotifyRules.label(null))
    }
}
