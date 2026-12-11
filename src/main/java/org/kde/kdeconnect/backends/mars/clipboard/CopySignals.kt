package org.kde.kdeconnect.backends.mars.clipboard

enum class Happened { Clicked, WindowShown, Announced }

data class Seen(
    val happened: Happened,
    val app: String?,
    val kind: String?,
    val words: List<String>,
)

class CopySignals(
    copyWords: Collection<String>,
    copiedPhrases: Collection<String>,
    systemCopiedWords: Collection<String>,
    private val ownApp: String,
) {
    private val copyWords = copyWords.map(::normal).filter(String::isNotEmpty).toSet()
    private val copiedPhrases = copiedPhrases.map(::normal).filter(String::isNotEmpty).toSet()
    private val systemCopiedWords = systemCopiedWords.map(::normal).filter(String::isNotEmpty).toSet()

    fun isCopy(seen: Seen): Boolean {
        if (seen.app == ownApp) return false
        val words = seen.words.map(::normal)
        return when (seen.happened) {
            Happened.Clicked -> words.any { it in copyWords }
            Happened.WindowShown -> isClipboardOverlay(seen) || saysCopied(seen, words)
            Happened.Announced -> seen.kind.orEmpty().contains(TOAST) && saysCopied(seen, words)
        }
    }

    private fun isClipboardOverlay(seen: Seen) =
        seen.app == SYSTEM_UI && seen.kind.orEmpty().contains(CLIPBOARD, ignoreCase = true)

    private fun saysCopied(seen: Seen, words: List<String>): Boolean {
        if (seen.app == SYSTEM_UI && words.any { it in systemCopiedWords }) return true
        return words.any { said -> copiedPhrases.any { said.contains(it) } }
    }

    companion object {
        const val SYSTEM_UI = "com.android.systemui"
        private const val CLIPBOARD = "clipboard"
        private const val TOAST = "Toast"

        fun normal(words: String): String = words.trim().trimEnd('.', '!', '…').lowercase()
    }
}

class CopyEcho {
    private var quietUntil = 0L
    private var echoed = false

    fun copySeen(seen: Seen) {
        echoed = seen.happened != Happened.Clicked
        quietUntil = 0L
    }

    fun repeatSeen(seen: Seen) {
        if (seen.happened != Happened.Clicked) echoed = true
    }

    fun handled(now: Long) {
        if (!echoed) quietUntil = now + QUIET_MS
    }

    fun swallows(seen: Seen, now: Long): Boolean {
        if (seen.happened == Happened.Clicked || now >= quietUntil) return false
        quietUntil = 0L
        echoed = true
        return true
    }

    companion object {
        const val QUIET_MS = 3_000L
    }
}
