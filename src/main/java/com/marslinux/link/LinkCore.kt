package com.marslinux.link

object LinkCore {
    init {
        System.loadLibrary("marslink")
    }

    @JvmStatic
    external fun start(stateDir: String, name: String)

    @JvmStatic
    external fun nextNotice(): String?

    @JvmStatic
    external fun call(request: String): String

    @JvmStatic
    external fun nextFrame(): ByteArray?

    @JvmStatic
    external fun nextAudio(): ByteArray?

    @JvmStatic
    external fun sendRecord(device: String, record: ByteArray): Boolean
}
