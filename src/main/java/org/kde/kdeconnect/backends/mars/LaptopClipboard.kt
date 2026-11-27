package org.kde.kdeconnect.backends.mars

import androidx.annotation.WorkerThread
import org.kde.kdeconnect.NetworkPacket

object LaptopClipboard {
    private const val PACKET = "kdeconnect.clipboard"
    val OUTGOING = setOf(PACKET)

    @WorkerThread
    fun copyTo(laptop: String, text: String): Boolean =
        Core.tell(laptop, NetworkPacket(PACKET).apply { this["content"] = text })
}
