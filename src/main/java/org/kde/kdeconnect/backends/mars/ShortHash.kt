package org.kde.kdeconnect.backends.mars

import java.security.MessageDigest

object ShortHash {
    private const val BYTES = 8

    fun of(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).take(BYTES).joinToString("") { "%02x".format(it) }
}
