package com.marslinux.link.backends.mars

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaptopKeyboardTest {
    @Test
    fun aConnectionThatEndsWhileConnectingFailedOverItsTransport() {
        val seen = LaptopKeyboard.seen(
            now = BluetoothProfile.STATE_DISCONNECTED,
            before = BluetoothProfile.STATE_CONNECTING,
            transport = BluetoothDevice.TRANSPORT_BREDR,
        )
        assertEquals(LaptopKeyboard.Seen("failed", "classic"), seen)
    }

    @Test
    fun aConnectionThatEndsAfterItWasUpDropped() {
        val seen = LaptopKeyboard.seen(
            now = BluetoothProfile.STATE_DISCONNECTED,
            before = BluetoothProfile.STATE_CONNECTED,
            transport = BluetoothDevice.TRANSPORT_LE,
        )
        assertEquals(LaptopKeyboard.Seen("dropped", "le"), seen)
    }

    @Test
    fun anOlderAndroidTellsNoTransport() {
        val seen = LaptopKeyboard.seen(
            now = BluetoothProfile.STATE_CONNECTED,
            before = BluetoothProfile.STATE_CONNECTING,
            transport = BluetoothDevice.TRANSPORT_AUTO,
        )
        assertEquals(LaptopKeyboard.Seen("connected", ""), seen)
    }

    @Test
    fun disconnectingIsNotNews() {
        assertNull(
            LaptopKeyboard.seen(
                now = BluetoothProfile.STATE_DISCONNECTING,
                before = BluetoothProfile.STATE_CONNECTED,
                transport = BluetoothDevice.TRANSPORT_LE,
            ),
        )
    }
}
