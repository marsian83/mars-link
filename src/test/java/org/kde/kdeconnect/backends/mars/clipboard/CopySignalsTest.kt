package org.kde.kdeconnect.backends.mars.clipboard

import org.junit.Assert.assertFalse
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
