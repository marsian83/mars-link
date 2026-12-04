package org.kde.kdeconnect.backends.mars.display

import android.os.Process
import android.util.Log
import com.marslinux.link.LinkCore
import kotlin.concurrent.thread

object FrameReader {
    private const val TAG = "MarsLink/Frames"

    @Volatile
    private var decoder: Decoder? = null
    private var reading = false

    @Synchronized
    fun attach(to: Decoder) {
        decoder = to
        if (reading) return
        reading = true
        thread(name = "mars-link frames", isDaemon = true) { read() }
    }

    fun detach(from: Decoder) {
        if (decoder === from) decoder = null
    }

    private fun read() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
        runCatching {
            while (true) {
                val message = LinkCore.nextFrame() ?: break
                val frame = Frame.parse(message) ?: continue
                decoder?.offer(frame)
            }
        }.onFailure { Log.e(TAG, "reading display frames stopped", it) }
        synchronized(this) { reading = false }
    }
}
