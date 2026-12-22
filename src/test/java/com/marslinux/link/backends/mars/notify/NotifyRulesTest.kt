package com.marslinux.link.backends.mars.notify

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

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

    private val mixedChoices = listOf(
        choice(0, "Open").copy(opensScreen = true),
        choice(1, "Reply").copy(takesText = true),
        choice(2, "Thanks!").copy(suggested = true),
        choice(3, "Mark as read"),
        choice(4, "Broken").copy(firesSomething = false),
        choice(5, " "),
    )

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
    fun aNotificationIsNewsForAMinute() {
        val posted = 1_797_859_827_040
        assertTrue(NotifyRules.isNews(posted, now = posted))
        assertTrue(NotifyRules.isNews(posted, now = posted + 60_000))
        assertFalse(NotifyRules.isNews(posted, now = posted + 60_001))
    }

    @Test
    fun aNotificationFromBeforeTheClockWasSetBackIsNoNews() {
        val posted = 1_797_859_827_040
        assertTrue(NotifyRules.isNews(posted, now = posted - 60_000))
        assertFalse(NotifyRules.isNews(posted, now = posted - 60_001))
    }

    private fun note(key: String, posted: Long, silent: Boolean = false) = Note(
        key = key,
        app = "org.example.chat",
        appName = "Chat",
        title = "Alice",
        text = "hi",
        icon = null,
        actions = emptyList(),
        screens = emptyList(),
        reply = null,
        chat = true,
        silent = silent,
        clearable = true,
        posted = posted,
    )

    @Test
    fun resentNotificationsGoOldestFirstAndOnlyNewsPopsUp() {
        val now = 1_797_859_827_040
        val active = listOf(note("new", now - 1_000), note("old", now - 120_000), note("quiet", now, silent = true))
        val resent = NotifyRules.resent(active, now)
        assertEquals(listOf("old" to true, "new" to false, "quiet" to true), resent.map { it.key to it.silent })
    }

    @Test
    fun onlyTheNewestFortyAreResent() {
        val now = 1_797_859_827_040
        val active = (1..41L).map { note("$it", now - it) }.shuffled(Random(1))
        assertEquals((40 downTo 1).map(Int::toString), NotifyRules.resent(active, now).map(Note::key))
        assertEquals(emptyList<Note>(), NotifyRules.resent(emptyList(), now))
    }

    @Test
    fun inboxAppsStartOff() {
        listOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "com.Slack", "com.google.android.gm")
            .forEach { assertFalse(it, NotifyRules.onByDefault(it)) }
        assertTrue(NotifyRules.onByDefault("org.example.calendar"))
    }

    @Test
    fun replyIsTheFirstTextActionAndScreensAndSuggestionsAreLeftOut() {
        val picked = NotifyRules.pick(mixedChoices, withScreens = false)
        assertEquals(NoteAction("1", "Reply"), picked.reply)
        assertEquals(listOf(NoteAction("3", "Mark as read")), picked.buttons)
        assertTrue(picked.screens.isEmpty())
    }

    @Test
    fun whereAScreenCanBeReadItsButtonTravelsApartFromTheOthers() {
        val picked = NotifyRules.pick(mixedChoices, withScreens = true)
        assertEquals(NoteAction("1", "Reply"), picked.reply)
        assertEquals(listOf(NoteAction("3", "Mark as read")), picked.buttons)
        assertEquals(listOf(NoteAction("0", "Open")), picked.screens)
    }

    @Test
    fun atMostThreeButtons() {
        val picked = NotifyRules.pick((0..5).map { choice(it, "Action $it") }, withScreens = false)
        assertEquals(3, picked.buttons.size)
        assertNull(picked.reply)
    }

    @Test
    fun screensCountTowardsTheThreeButtons() {
        val choices = (0..5).map { choice(it, "Action $it").copy(opensScreen = it % 2 == 0) }
        val picked = NotifyRules.pick(choices, withScreens = true)
        assertEquals(listOf("0", "2"), picked.screens.map(NoteAction::id))
        assertEquals(listOf("1"), picked.buttons.map(NoteAction::id))
    }

    @Test
    fun aWebAddressOrAMapLinkToViewIsWhatTheLaptopCanOpen() {
        val view = "android.intent.action.VIEW"
        assertEquals("https://example.org/a?b=c#d", NotifyRules.laptopLink(view, "https://example.org/a?b=c#d"))
        assertEquals("http://example.org", NotifyRules.laptopLink(view, "http://example.org"))
        assertEquals("geo:28.61,77.20?q=Somewhere", NotifyRules.laptopLink(view, "geo:28.61,77.20?q=Somewhere"))
        assertEquals("geo:0,0?q=12 High Street", NotifyRules.laptopLink(view, "geo:0,0?q=12 High Street"))
        assertEquals("google.navigation:q=Somewhere&mode=w", NotifyRules.laptopLink(view, "google.navigation:q=Somewhere&mode=w"))
        assertNull(NotifyRules.laptopLink(view, "geo:0,0?q=a\nb"))
        assertNull(NotifyRules.laptopLink(view, "geo:0,0?q=" + "a".repeat(9000)))
        assertNull(NotifyRules.laptopLink(view, "content://org.example/notes/7"))
        assertNull(NotifyRules.laptopLink(view, "https://"))
        assertNull(NotifyRules.laptopLink(view, null))
        assertNull(NotifyRules.laptopLink(null, "https://example.org"))
        assertNull(NotifyRules.laptopLink("org.example.TRACK", "https://example.org/track"))
        assertNull(NotifyRules.laptopLink("org.example.TRACK", "geo:28.61,77.20"))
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
