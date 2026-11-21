package org.kde.kdeconnect.backends.mars.camera

class CameraFlow {
    enum class Access { Granted, NeedsAllow, Denied }

    enum class Effect { Open, Close, Ask, Unask, WatchAvailability, StopWatching }

    var state = CameraPackets.IDLE
        private set

    var owner: String? = null
        private set

    var request: CameraRequest? = null
        private set

    private var open = false

    fun start(from: String, wanted: CameraRequest, access: Access): List<Effect> {
        val changed = from != owner || wanted != request
        owner = from
        request = wanted
        if (open && !changed) return emptyList()
        val close = if (open) listOf(Effect.Close) else emptyList()
        open = false
        return close + tryOpen(access)
    }

    fun stop(from: String): List<Effect> = if (from == owner) end() else emptyList()

    fun accessChanged(access: Access): List<Effect> =
        if (state == CameraPackets.ALLOW && waiting()) tryOpen(access) else emptyList()

    fun available(access: Access): List<Effect> =
        if (state == CameraPackets.BUSY && waiting()) tryOpen(access) else emptyList()

    fun opened(): List<Effect> {
        if (!open) return emptyList()
        state = CameraPackets.STREAMING
        return emptyList()
    }

    fun lost(busy: Boolean): List<Effect> {
        if (!open) return emptyList()
        open = false
        state = if (busy) CameraPackets.BUSY else CameraPackets.DENIED
        return if (busy) listOf(Effect.Close, Effect.WatchAvailability) else listOf(Effect.Close)
    }

    private fun waiting() = request != null && !open

    private fun tryOpen(access: Access): List<Effect> = when (access) {
        Access.Denied -> {
            state = CameraPackets.DENIED
            listOf(Effect.StopWatching, Effect.Unask)
        }
        Access.NeedsAllow -> {
            state = CameraPackets.ALLOW
            listOf(Effect.StopWatching, Effect.Ask)
        }
        Access.Granted -> {
            open = true
            listOf(Effect.StopWatching, Effect.Unask, Effect.Open)
        }
    }

    private fun end(): List<Effect> {
        val close = if (open) listOf(Effect.Close) else emptyList()
        open = false
        owner = null
        request = null
        state = CameraPackets.IDLE
        return close + listOf(Effect.Unask, Effect.StopWatching)
    }
}
