package org.kde.kdeconnect.backends.mars.clipboard

import org.json.JSONObject
import org.kde.kdeconnect.NetworkPacket

data class TextArrival(val text: String, val timestamp: Long, val connect: Boolean, val sentByHand: Boolean)

data class PictureMark(val timestamp: Long, val connect: Boolean)

object ClipPackets {
    const val COPY = "mars.clipboard"
    const val CONNECT = "mars.clipboard.connect"
    const val SENT_TEXT = "mars.text"
    val INCOMING = setOf(COPY, CONNECT, SENT_TEXT)
    val OUTGOING = setOf(COPY, CONNECT)

    const val LONGEST_TEXT = 1 shl 20
    const val LARGEST_PICTURE = 16L shl 20
    const val UNKNOWN_TIME = 0L
    const val IMAGE_PREFIX = "image/"

    private const val TEXT = "text"
    private const val TIMESTAMP = "timestamp"
    private const val CONNECT_FIELD = "connect"
    private const val MOST_BYTES_PER_CHAR = 3

    fun accepted(copies: Boolean): Set<String> = if (copies) INCOMING else setOf(SENT_TEXT)

    fun copy(text: String, timestamp: Long) = NetworkPacket(COPY).apply {
        this[TEXT] = text
        this[TIMESTAMP] = timestamp
    }

    fun connect(text: String, timestamp: Long) = NetworkPacket(CONNECT).apply {
        this[TEXT] = text
        this[TIMESTAMP] = timestamp
    }

    fun read(packet: NetworkPacket): TextArrival? {
        val text = packet.getStringOrNull(TEXT)?.takeIf { it.isNotEmpty() && fits(it) } ?: return null
        return TextArrival(
            text = text,
            timestamp = packet.getLong(TIMESTAMP, UNKNOWN_TIME),
            connect = packet.type == CONNECT,
            sentByHand = packet.type == SENT_TEXT,
        )
    }

    fun pictureMark(mark: PictureMark): JSONObject =
        JSONObject().put(TIMESTAMP, mark.timestamp).put(CONNECT_FIELD, mark.connect)

    fun readPictureMark(mark: JSONObject) = PictureMark(
        timestamp = mark.optLong(TIMESTAMP, UNKNOWN_TIME),
        connect = mark.optBoolean(CONNECT_FIELD, false),
    )

    fun fits(text: String): Boolean =
        text.length <= LONGEST_TEXT / MOST_BYTES_PER_CHAR || text.toByteArray(Charsets.UTF_8).size <= LONGEST_TEXT

    fun copiedAt(timestamp: Long, offeredAt: Long): Long = if (timestamp == UNKNOWN_TIME) offeredAt else timestamp

    fun newer(timestamp: Long, connect: Boolean, changedAt: Long): Boolean =
        !connect || (timestamp != UNKNOWN_TIME && timestamp > changedAt)
}
