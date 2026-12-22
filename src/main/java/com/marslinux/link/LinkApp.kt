/*
 * SPDX-FileCopyrightText: 2023 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link

import android.app.Application
import android.os.Build
import android.os.StrictMode
import android.os.StrictMode.ThreadPolicy
import android.os.StrictMode.VmPolicy
import android.util.Log
import androidx.annotation.WorkerThread
import com.marslinux.link.backends.BaseLink
import com.marslinux.link.backends.mars.Core
import com.marslinux.link.backends.mars.Reach
import com.marslinux.link.backends.BaseLinkProvider.ConnectionReceiver
import com.marslinux.link.helpers.LifecycleHelper
import com.marslinux.link.backends.mars.call.CallAccess
import com.marslinux.link.backends.mars.sound.SoundAccess
import com.marslinux.link.helpers.NotificationHelper
import com.marslinux.link.helpers.ThreadHelper
import com.marslinux.link.helpers.TrustedDevices
import com.marslinux.link.plugins.PluginFactory
import java.util.concurrent.ConcurrentHashMap

class LinkApp : Application() {
    fun interface DeviceListChangedCallback {
        fun onDeviceListChanged()
    }

    val devices: ConcurrentHashMap<String, Device> = ConcurrentHashMap()

    private val deviceListChangedCallbacks = ConcurrentHashMap<String, DeviceListChangedCallback>()

    override fun onCreate() {
        super.onCreate()
        _instance = this
        Log.d(TAG, "onCreate")
        PluginFactory.initPluginInfo(this)
        NotificationHelper.initializeChannels(this)
        CallAccess.start(this)
        LifecycleHelper.initializeObserver { CallAccess.recheck(this) }
        SoundAccess.watchActivities(this)
        loadRememberedDevicesFromSettings()

        if (BuildConfig.DEBUG && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vmPolicyBuilder = VmPolicy.Builder(StrictMode.getVmPolicy())
                .detectActivityLeaks()
                .detectLeakedClosableObjects()
                .detectLeakedRegistrationObjects()
                .detectFileUriExposure()
                .detectContentUriWithoutPermission()
                .detectCredentialProtectedWhileLocked()
                .detectIncorrectContextUse()
                .detectUnsafeIntentLaunch()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                vmPolicyBuilder.detectBlockedBackgroundActivityLaunch()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
                vmPolicyBuilder.detectImplicitUriPermissionGrant()
            }
            val threadPolicyBuilder = ThreadPolicy.Builder(StrictMode.getThreadPolicy())
                .detectUnbufferedIo()
                .detectResourceMismatches()
            StrictMode.setVmPolicy(vmPolicyBuilder.penaltyLog().build())
            StrictMode.setThreadPolicy(threadPolicyBuilder.penaltyLog().build())
        }
    }

    override fun onTerminate() {
        Log.d(TAG, "onTerminate")
        super.onTerminate()
    }

    fun addDeviceListChangedCallback(key: String, callback: DeviceListChangedCallback) {
        deviceListChangedCallbacks[key] = callback
    }

    fun removeDeviceListChangedCallback(key: String) {
        deviceListChangedCallbacks.remove(key)
    }

    private fun onDeviceListChanged() {
        Log.i(TAG, "Device list changed, notifying ${deviceListChangedCallbacks.size} observers.")
        deviceListChangedCallbacks.values.forEach(DeviceListChangedCallback::onDeviceListChanged)
    }

    fun getDevice(id: String?): Device? {
        if (id == null) {
            return null
        }
        return devices[id]
    }

    @WorkerThread
    fun addPairedDevice(info: DeviceInfo) {
        if (devices.containsKey(info.id)) return
        info.saveInSettings(this)
        TrustedDevices.addTrustedDevice(this, info.id)
        val device = Device(applicationContext, info.id)
        devices[info.id] = device
        device.addUnpairedListener(forgetUnpaired)
        onDeviceListChanged()
    }

    private fun loadRememberedDevicesFromSettings() {
        val trustedDevices = TrustedDevices.getAllTrustedDevices(this)
        trustedDevices.asSequence()
            .onEach { Log.d(TAG, "Loading device $it") }
            .forEach {
                val device = Device(applicationContext, it)
                devices[it] = device
                device.addUnpairedListener(forgetUnpaired)
            }
    }

    private val forgetUnpaired = Device.UnpairedListener { device ->
        ThreadHelper.runOnNewThread {
            Reach.start(this@LinkApp)
            Core.ask("forget", "device" to device.deviceId)
        }
        onDeviceListChanged()
        if (!device.isReachable) {
            scheduleForDeletion(device)
        }
    }

    val connectionListener: ConnectionReceiver = object : ConnectionReceiver {
        @WorkerThread
        override fun onConnectionReceived(link: BaseLink) {
            var device = devices[link.deviceId]
            if (device != null) {
                device.addLink(link)
            } else {
                device = Device(this@LinkApp, link)
                devices[link.deviceId] = device
                device.addUnpairedListener(forgetUnpaired)
            }
            onDeviceListChanged()
        }

        @WorkerThread
        override fun onConnectionLost(link: BaseLink) {
            val device = devices[link.deviceId]
            Log.i(TAG, "removeLink, deviceId: ${link.deviceId}")
            if (device != null) {
                device.removeLink(link)
                if (!device.isReachable && !device.isPaired) {
                    scheduleForDeletion(device)
                }
            } else {
                Log.d(TAG, "Removing connection to unknown device")
            }
            onDeviceListChanged()
        }

        @WorkerThread
        override fun onDeviceInfoUpdated(deviceInfo: DeviceInfo) {
            val device = devices[deviceInfo.id]
            if (device == null) {
                Log.e(TAG, "onDeviceInfoUpdated for an unknown device")
                return
            }
            val hasChanges = device.updateDeviceInfo(deviceInfo)
            if (hasChanges) {
                device.reloadPluginsFromSettings()
                onDeviceListChanged()
            }
        }
    }

    fun scheduleForDeletion(device: Device) {
        Log.i(TAG, "Scheduled for deletion: $device, paired: ${device.isPaired}, reachable: ${device.isReachable}")
        ThreadHelper.runOnNewThread {
            Thread.sleep(DELETION_GRACE_MS)
            if (device.isReachable) {
                Log.i(TAG, "Not deleting device since it's reachable again: $device")
                return@runOnNewThread
            }
            if (device.isPaired) {
                Log.i(TAG, "Not deleting device since it's still paired: $device")
                return@runOnNewThread
            }
            Log.i(TAG, "Deleting unpaired and unreachable device: $device")
            device.removeUnpairedListener(forgetUnpaired)
            devices.remove(device.deviceId)
        }
    }

    companion object {
        private const val TAG = "MarsLink/App"
        private const val DELETION_GRACE_MS = 1_000L
        private lateinit var _instance: LinkApp

        fun getInstance(): LinkApp = _instance
    }
}
