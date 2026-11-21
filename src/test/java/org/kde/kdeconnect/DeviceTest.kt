/*
 * SPDX-FileCopyrightText: 2015 Vineet Garg <grg.vineet@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect

import android.app.NotificationManager
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert
import org.junit.Before
import org.junit.Test
import org.kde.kdeconnect.PairingHandler.PairingCallback
import org.kde.kdeconnect.backends.BaseLink
import org.kde.kdeconnect.backends.BaseLinkProvider
import org.kde.kdeconnect.helpers.DeviceHelper
import org.kde.kdeconnect.helpers.TrustedDevices

class DeviceTest {
    private val context: Context = mockk()

    // Creating a paired device before each test case
    @Before
    fun setUp() {
        val deviceId = "testDevice"
        val name = "Test Device"

        // Store device information needed to create a Device object in a future
        val deviceSettings = MockSharedPreference()
        val editor = deviceSettings.edit()
        editor.putString("deviceName", name)
        editor.putString("deviceType", DeviceType.PHONE.toString())
        editor.apply()
        every { context.getSharedPreferences(deviceId, Context.MODE_PRIVATE) } returns deviceSettings

        // Store the device as trusted
        val trustedSettings = MockSharedPreference()
        trustedSettings.edit().putBoolean(deviceId, true).apply()
        every { context.getSharedPreferences("trusted_devices", Context.MODE_PRIVATE) } returns trustedSettings

        // Store an untrusted device
        val untrustedSettings = MockSharedPreference()
        every { context.getSharedPreferences("unpairedTestDevice", Context.MODE_PRIVATE) } returns untrustedSettings

        val defaultSettings = MockSharedPreference()
        every { context.packageName } returns "test"
        every { context.getSharedPreferences("test_preferences", Context.MODE_PRIVATE) } returns defaultSettings

        mockkStatic(ContextCompat::class)
        every { context.getSystemService<NotificationManager>() } returns mockk(relaxed = true)

        mockkStatic(android.util.Log::class)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun testIsValidDeviceId() {
        Assert.assertTrue(DeviceInfo.isValidDeviceId("27456E3C_fE5C_4208_96A7_c0CAEEC5E5A0"))
        Assert.assertTrue(DeviceInfo.isValidDeviceId("27456e3c_fe5c_4208_96a7_c0caeec5e5a0"))
        Assert.assertTrue(DeviceInfo.isValidDeviceId("27456e3cfe5c420896a7c0caeec5e5a0"))
        Assert.assertFalse(DeviceInfo.isValidDeviceId("7456e3cfe5c420896a7c0caeec5e5a0"))
        Assert.assertTrue(DeviceInfo.isValidDeviceId("_27456e3c_fe5c_4208_96a7_c0caeec5e5a0_"))
        Assert.assertTrue(DeviceInfo.isValidDeviceId("z7456e3c_fe5c_4208_96a7_c0caeec5e5a0"))
        Assert.assertFalse(DeviceInfo.isValidDeviceId(""))
        Assert.assertFalse(DeviceInfo.isValidDeviceId("______"))
        Assert.assertFalse(DeviceInfo.isValidDeviceId("____"))
        Assert.assertFalse(DeviceInfo.isValidDeviceId("potato"))
        Assert.assertFalse(DeviceInfo.isValidDeviceId("12345"))
    }

    @Test
    fun testDeviceType() {
        Assert.assertEquals(DeviceType.PHONE, DeviceType.fromString(DeviceType.PHONE.toString()))
        Assert.assertEquals(DeviceType.TABLET, DeviceType.fromString(DeviceType.TABLET.toString()))
        Assert.assertEquals(DeviceType.DESKTOP, DeviceType.fromString(DeviceType.DESKTOP.toString()))
        Assert.assertEquals(DeviceType.LAPTOP, DeviceType.fromString(DeviceType.LAPTOP.toString()))
        Assert.assertEquals(DeviceType.TV, DeviceType.fromString(DeviceType.TV.toString()))
        Assert.assertEquals(DeviceType.DESKTOP, DeviceType.fromString("invalid"))
    }

    // Basic paired device testing
    @Test
    fun testDevice() {
        val device = Device(context, "testDevice")

        Assert.assertEquals(device.deviceId, "testDevice")
        Assert.assertEquals(device.deviceType, DeviceType.PHONE)
        Assert.assertEquals(device.name, "Test Device")
        Assert.assertTrue(device.isPaired)
    }

    @Test
    fun receiverIsRegisteredBeforeInitialPluginLoad() {
        val device = Device(context, "testDevice")
        val events = mutableListOf<String>()
        device.addPluginsChangedListener { events.add("plugins loaded") }

        val link = mockk<BaseLink>()
        every { link.deviceInfo } returns device.deviceInfo
        every { link.addPacketReceiver(any()) } answers {
            events.add("receiver registered")
        }

        device.addLink(link)

        Assert.assertEquals(
            listOf("receiver registered", "plugins loaded"),
            events
        )
    }

    @Test
    fun testPairingDone() {
        val fakeNetworkPacket = NetworkPacket(NetworkPacket.PACKET_TYPE_IDENTITY)
        val deviceId = "unpairedTestDevice"
        fakeNetworkPacket["deviceId"] = deviceId
        fakeNetworkPacket["deviceName"] = "Unpaired Test Device"
        fakeNetworkPacket["protocolVersion"] = DeviceHelper.PROTOCOL_VERSION
        fakeNetworkPacket["deviceType"] = DeviceType.PHONE.toString()
        val deviceInfo = DeviceInfo(
            id = deviceId,
            name = "Unpaired Test Device",
            type = DeviceType.PHONE,
            protocolVersion = DeviceHelper.PROTOCOL_VERSION,
        )

        val linkProvider = mockk<BaseLinkProvider>()
        every { linkProvider.name } returns "TestLinkProvider"
        val link = mockk<BaseLink>()
        every { link.linkProvider } returns linkProvider
        every { link.deviceId } returns deviceId
        every { link.deviceInfo } returns deviceInfo
        every { link.addPacketReceiver(any()) } returns Unit
        val device = Device(context, link)

        Assert.assertNotNull(device)
        Assert.assertEquals(device.deviceId, deviceId)
        Assert.assertEquals(device.name, "Unpaired Test Device")
        Assert.assertEquals(device.deviceType, DeviceType.PHONE)

        device.pairingHandler.pairingDone()

        Assert.assertTrue(device.isPaired)

        Assert.assertTrue(TrustedDevices.isTrustedDevice(context, device.deviceId))

        val settings = TrustedDevices.getDeviceSettings(context, device.deviceId)
        Assert.assertEquals(
            settings.getString("deviceName", "Unknown device"),
            "Unpaired Test Device"
        )
        Assert.assertEquals(settings.getString("deviceType", "tablet"), "phone")

        TrustedDevices.removeTrustedDevice(context, device.deviceId)
    }

    @Test
    fun testUnpair() {
        val pairingCallback = mockk<PairingCallback>(relaxed = true)
        val device = Device(context, "testDevice")
        device.addPairingCallback(pairingCallback)

        device.unpair()

        Assert.assertFalse(device.isPaired)

        Assert.assertFalse(TrustedDevices.isTrustedDevice(context, device.deviceId))

        verify(exactly = 1) { pairingCallback.unpaired(device) }
    }
}
