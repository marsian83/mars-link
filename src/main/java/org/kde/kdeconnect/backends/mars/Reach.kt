package org.kde.kdeconnect.backends.mars

import android.content.Context
import android.os.Process
import org.kde.kdeconnect.backends.mars.camera.Camera
import org.kde.kdeconnect.backends.mars.sound.Sound

object Reach {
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
        Sound.start(app)
        Camera.start(app)
        started = true
    }
}
