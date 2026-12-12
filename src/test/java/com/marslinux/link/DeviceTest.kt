/*
 * SPDX-FileCopyrightText: 2015 Vineet Garg <grg.vineet@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link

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
import com.marslinux.link.backends.BaseLink
import com.marslinux.link.backends.BaseLinkProvider

class DeviceTest {
    private val context: Context = mockk()
    private val trustedSettings = MockSharedPreference()

    @Before
    fun setUp() {
        val deviceId = "testDevice"
        val name = "Test Device"

        val deviceSettings = MockSharedPreference()
        val editor = deviceSettings.edit()
        editor.putString("deviceName", name)
        editor.putString("deviceType", DeviceType.PHONE.toString())
        editor.apply()
        every { context.getSharedPreferences(deviceId, Context.MODE_PRIVATE) } returns deviceSettings

        trustedSettings.edit().putBoolean(deviceId, true).apply()
        every { context.getSharedPreferences("trusted_devices", Context.MODE_PRIVATE) } returns trustedSettings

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
    fun testDeviceType() {
        Assert.assertEquals(DeviceType.PHONE, DeviceType.fromString(DeviceType.PHONE.toString()))
        Assert.assertEquals(DeviceType.TABLET, DeviceType.fromString(DeviceType.TABLET.toString()))
        Assert.assertEquals(DeviceType.DESKTOP, DeviceType.fromString(DeviceType.DESKTOP.toString()))
        Assert.assertEquals(DeviceType.LAPTOP, DeviceType.fromString(DeviceType.LAPTOP.toString()))
        Assert.assertEquals(DeviceType.TV, DeviceType.fromString(DeviceType.TV.toString()))
        Assert.assertEquals(DeviceType.DESKTOP, DeviceType.fromString("invalid"))
    }

    @Test
    fun aRememberedDeviceIsPaired() {
        val device = Device(context, "testDevice")

        Assert.assertEquals("testDevice", device.deviceId)
        Assert.assertEquals(DeviceType.PHONE, device.deviceInfo.type)
        Assert.assertEquals("Test Device", device.name)
        Assert.assertTrue(device.isPaired)
    }

    @Test
    fun aDeviceKnownOnlyByItsLinkIsNotPaired() {
        val deviceInfo = DeviceInfo(id = "unpairedTestDevice", name = "Unpaired Test Device", type = DeviceType.PHONE)
        val linkProvider = mockk<BaseLinkProvider>()
        every { linkProvider.name } returns "TestLinkProvider"
        val link = mockk<BaseLink>()
        every { link.linkProvider } returns linkProvider
        every { link.deviceInfo } returns deviceInfo
        every { link.addPacketReceiver(any()) } returns Unit

        val device = Device(context, link)

        Assert.assertEquals("unpairedTestDevice", device.deviceId)
        Assert.assertEquals("Unpaired Test Device", device.name)
        Assert.assertTrue(device.isReachable)
        Assert.assertFalse(device.isPaired)
        verify(exactly = 1) { link.addPacketReceiver(device) }
    }

    @Test
    fun unpairingForgetsTheDeviceAndTellsListenersOnce() {
        val listener = mockk<Device.UnpairedListener>(relaxed = true)
        val device = Device(context, "testDevice")
        device.addUnpairedListener(listener)

        device.unpair()

        Assert.assertFalse(device.isPaired)
        Assert.assertFalse(trustedSettings.getBoolean(device.deviceId, false))
        verify(exactly = 1) { listener.onUnpaired(device) }
    }
}
