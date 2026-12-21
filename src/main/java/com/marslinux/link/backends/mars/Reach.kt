package com.marslinux.link.backends.mars

import android.content.Context
import android.os.Process
import androidx.annotation.WorkerThread
import com.marslinux.link.backends.mars.camera.Camera
import com.marslinux.link.backends.mars.sound.Sound

object Reach {
    const val LOOK_MS = 20_000L

    private var started = false

    @Synchronized
    fun start(context: Context) {
        if (started) return
        val app = context.applicationContext
        LinkLog.start(app)
        LinkLog.add("app", "process started (${Process.myPid()})")
        Core.start(app)
        FileTransfers.start(app)
        AppUpdates.start(app)
        DirectGroup.start(app)
        Cable.watchPlugs(app)
        BluetoothHid.start(app)
        Nearby.start(app)
        Sound.start(app)
        Camera.start(app)
        started = true
    }

    @WorkerThread
    fun lookNow(context: Context, laptop: Laptop) {
        start(context)
        LinkLog.add("app", "looking again")
        Core.lookNow()
        Presence.lookNow()
        DirectGroup.lookNow(laptop)
        Cable.reopen(context.applicationContext)
    }
}
