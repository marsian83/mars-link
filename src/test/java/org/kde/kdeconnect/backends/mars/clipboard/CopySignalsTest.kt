package org.kde.kdeconnect.backends.mars.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CopySignalsTest {
    private val signals = CopySignals(
        copyWords = listOf("Copy"),
        copiedPhrases = listOf("Copied to clipboard"),
        systemCopiedWords = listOf("Copied.", "Copied"),
        ownApp = "com.marslinux.link",
    )

    @Test
    fun theCopyButtonOfASelectionIsACopy() {
        assertTrue(signals.isCopy(Seen(Happened.Clicked, "org.notes", "android.widget.Button", listOf("Copy"))))
        assertFalse(signals.isCopy(Seen(Happened.Clicked, "org.notes", "android.widget.Button", listOf("Copy link"))))
        assertFalse(signals.isCopy(Seen(Happened.Clicked, "com.marslinux.link", "android.widget.Button", listOf("Copy"))))
    }

    @Test
    fun theSystemsCopiedOverlayAndToastAreCopies() {
        assertTrue(signals.isCopy(Seen(Happened.WindowShown, CopySignals.SYSTEM_UI, "com.android.systemui.clipboardoverlay.ClipboardOverlayView", emptyList())))
        assertTrue(signals.isCopy(Seen(Happened.Announced, "org.notes", "android.widget.Toast\$TN", listOf("Copied to clipboard."))))
        assertFalse(signals.isCopy(Seen(Happened.Announced, "org.chat", "android.app.Notification", listOf("Copied to clipboard"))))
        assertFalse(signals.isCopy(Seen(Happened.WindowShown, CopySignals.SYSTEM_UI, "android.widget.FrameLayout", listOf("Volume"))))
    }

    @Test
    fun theSystemsShortCopiedToastCountsOnlyFromTheSystem() {
        assertTrue(signals.isCopy(Seen(Happened.Announced, CopySignals.SYSTEM_UI, "android.widget.Toast", listOf("Copied."))))
        assertFalse(signals.isCopy(Seen(Happened.Announced, "org.notes", "android.widget.Toast", listOf("Copied."))))
        assertFalse(signals.isCopy(Seen(Happened.Announced, CopySignals.SYSTEM_UI, "android.widget.Toast", listOf("Copied 3 files"))))
    }

    @Test
    fun aCopyFromAWebPageSelectionIsSeenByTheSystemToastAndReadBriefly() {
        val chrome = "com.android.chrome"
        val made = CopySignals.select(null, null, -1, -1, chrome, password = false, now = 1_410L)
        assertNull(made)
        val toolbar = Seen(
            Happened.WindowShown,
            chrome,
            "android.widget.FrameLayout",
            listOf("More options", "Copy", "Select all", "Web search", "Share", "Ask Gemini", "Translate"),
        )
        assertFalse(signals.isCopy(toolbar))
        val collapsed = CopySignals.select(made, null, -1, -1, chrome, password = false, now = 8_645L)
        val toast = Seen(Happened.Announced, CopySignals.SYSTEM_UI, "android.widget.Toast", listOf("Copied."))
        assertTrue(signals.isCopy(toast))
        assertNull(CopySignals.copiedSelection(collapsed, 8_660L, toast))
        assertFalse(CopySignals.mayCollapse(collapsed, toast))
    }

    @Test
    fun aSelectionIsUsedOnlyRightAfterItCollapses() {
        val selected = CopySignals.select(null, "say hello there", 4, 9, "org.notes", password = false, now = 1_000L)
        val click = Seen(Happened.Clicked, "org.notes", null, listOf("Copy"))
        assertNull(CopySignals.copiedSelection(selected, 1_100L, click))
        assertTrue(CopySignals.mayCollapse(selected, click))
        assertFalse(CopySignals.mayCollapse(selected, click.copy(app = "org.other")))
        val collapsed = CopySignals.select(selected, "say hello there", 9, 9, "org.notes", password = false, now = 1_200L)
        assertEquals("hello", CopySignals.copiedSelection(collapsed, 1_300L, click))
        assertFalse(CopySignals.mayCollapse(collapsed, click))
        assertNull(CopySignals.copiedSelection(collapsed, 1_200L + CopySignals.JUST_COLLAPSED_MS + 1, click))
        assertNull(CopySignals.copiedSelection(collapsed, 1_300L, click.copy(app = "org.other")))
    }

    @Test
    fun aPasswordFieldIsNeverKept() {
        val selected = CopySignals.select(null, "hunter2", 0, 7, "org.bank", password = false, now = 1_000L)
        assertNull(CopySignals.select(selected, "•••••••", 0, 7, "org.bank", password = true, now = 1_100L))
    }

    @Test
    fun aLiveSelectionIsNeverTrusted() {
        val selected = CopySignals.select(null, "old words", 0, 3, "org.notes", password = false, now = 0L)
        val overlay = Seen(Happened.WindowShown, CopySignals.SYSTEM_UI, "ClipboardOverlay", emptyList())
        assertNull(CopySignals.copiedSelection(selected, 10L, overlay))
    }

    @Test
    fun theToastOfACopyAlreadySentIsSwallowedOnce() {
        val click = Seen(Happened.Clicked, "org.notes", null, listOf("Copy"))
        val toast = Seen(Happened.Announced, CopySignals.SYSTEM_UI, "android.widget.Toast", listOf("Copied."))
        val echo = CopyEcho()
        echo.copySeen(click)
        echo.handled(1_000L)
        assertFalse(echo.swallows(click, 1_100L))
        assertTrue(echo.swallows(toast, 1_200L))
        assertFalse(echo.swallows(toast, 1_300L))
    }

    @Test
    fun theQuietEndsAfterAWhileOrWhenTheToastCameFirst() {
        val click = Seen(Happened.Clicked, "org.notes", null, listOf("Copy"))
        val toast = Seen(Happened.Announced, CopySignals.SYSTEM_UI, "android.widget.Toast", listOf("Copied."))
        val late = CopyEcho()
        late.copySeen(click)
        late.handled(1_000L)
        assertFalse(late.swallows(toast, 1_000L + CopyEcho.QUIET_MS))
        val early = CopyEcho()
        early.copySeen(click)
        early.repeatSeen(toast)
        early.handled(1_000L)
        assertFalse(early.swallows(toast, 1_500L))
    }
}
