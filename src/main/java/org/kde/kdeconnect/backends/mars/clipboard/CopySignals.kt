package org.kde.kdeconnect.backends.mars.clipboard

enum class Happened { Clicked, WindowShown, Announced }

data class Seen(
    val happened: Happened,
    val app: String?,
    val kind: String?,
    val words: List<String>,
)

data class Selection(val text: CharSequence, val start: Int, val end: Int, val app: String?, val collapsedAt: Long? = null) {
    fun selected(): String = text.subSequence(start, end).toString()
}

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
        const val JUST_COLLAPSED_MS = 2_000L

        fun normal(words: String): String = words.trim().trimEnd('.', '!', '…').lowercase()

        fun select(before: Selection?, text: CharSequence?, from: Int, to: Int, app: String?, password: Boolean, now: Long): Selection? {
            if (password) return null
            val start = minOf(from, to)
            val end = maxOf(from, to)
            if (text != null && start >= 0 && end <= text.length && start < end) return Selection(text, start, end, app)
            if (before != null && before.app == app && before.collapsedAt == null) return before.copy(collapsedAt = now)
            return before
        }

        fun copiedSelection(selection: Selection?, now: Long, signal: Seen): String? {
            val chosen = selection ?: return null
            if (signal.happened == Happened.Clicked && signal.app != chosen.app) return null
            val collapsed = chosen.collapsedAt ?: return null
            return if (now - collapsed <= JUST_COLLAPSED_MS) chosen.selected() else null
        }

        fun mayCollapse(selection: Selection?, signal: Seen): Boolean {
            val chosen = selection ?: return false
            return chosen.collapsedAt == null && (signal.happened != Happened.Clicked || signal.app == chosen.app)
        }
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
