package com.marslinux.link.backends.mars

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Intent

object LaptopKeyboard {
    const val CHANGED = "android.bluetooth.input.profile.action.CONNECTION_STATE_CHANGED"

    data class Seen(val state: String, val transport: String)

    fun seen(intent: Intent): Seen? = seen(
        now = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, UNTOLD),
        before = intent.getIntExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, UNTOLD),
        transport = intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO),
    )

    fun seen(now: Int, before: Int, transport: Int): Seen? {
        val state = when (now) {
            BluetoothProfile.STATE_CONNECTING -> "connecting"
            BluetoothProfile.STATE_CONNECTED -> "connected"
            BluetoothProfile.STATE_DISCONNECTED -> if (before == BluetoothProfile.STATE_CONNECTING) "failed" else "dropped"
            else -> return null
        }
        val over = when (transport) {
            BluetoothDevice.TRANSPORT_BREDR -> "classic"
            BluetoothDevice.TRANSPORT_LE -> "le"
            else -> ""
        }
        return Seen(state, over)
    }

    private const val UNTOLD = -1
}
