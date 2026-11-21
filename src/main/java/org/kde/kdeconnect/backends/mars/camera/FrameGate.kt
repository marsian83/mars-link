package org.kde.kdeconnect.backends.mars.camera

class FrameGate(private val maxBacklog: Long = MAX_BACKLOG, private val syncSpacing: Long = SYNC_SPACING) {
    private var dropping = false
    private var newestSent = -1L
    private var acked: Long? = null
    private var askedAt: Long? = null

    @Synchronized
    fun admit(keyframe: Boolean): Boolean {
        if (backlogged()) {
            dropping = true
            return false
        }
        return keyframe || !dropping
    }

    @Synchronized
    fun delivered(frame: Long, keyframe: Boolean, ok: Boolean) {
        if (!ok) {
            dropping = true
            return
        }
        newestSent = frame
        if (keyframe) dropping = false
    }

    @Synchronized
    fun wantsSync(frame: Long): Boolean {
        if (!dropping || backlogged()) return false
        val last = askedAt
        if (last != null && frame - last < syncSpacing) return false
        askedAt = frame
        return true
    }

    @Synchronized
    fun acked(frame: Long) {
        if (frame < 0) return
        acked = maxOf(acked ?: frame, frame)
    }

    private fun backlogged(): Boolean {
        val seen = acked ?: return false
        return newestSent - seen > maxBacklog
    }

    companion object {
        private const val MAX_BACKLOG = 45L
        private const val SYNC_SPACING = 15L
    }
}
