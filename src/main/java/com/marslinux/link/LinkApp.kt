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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.marslinux.link.PairingHandler.PairingCallback
import com.marslinux.link.backends.BaseLink
import com.marslinux.link.backends.mars.Core
import com.marslinux.link.backends.mars.Reach
import com.marslinux.link.backends.BaseLinkProvider.ConnectionReceiver
import com.marslinux.link.helpers.LifecycleHelper
import com.marslinux.link.backends.mars.sound.SoundAccess
import com.marslinux.link.helpers.NotificationHelper
import com.marslinux.link.helpers.ThreadHelper
import com.marslinux.link.helpers.TrustedDevices
import com.marslinux.link.plugins.Plugin
import com.marslinux.link.plugins.PluginFactory
import com.marslinux.link.BuildConfig
import java.util.concurrent.ConcurrentHashMap


/*
 * This class holds all the active devices and makes them accessible from every other class.
 * It also takes care of initializing all classes that need so when the app boots.
 * It provides a ConnectionReceiver that the BackgroundService uses to ping this class every time a new DeviceLink is created.
 */
class LinkApp : Application() {
    fun interface DeviceListChangedCallback {
        fun onDeviceListChanged()
    }

    val devices: ConcurrentHashMap<String, Device> = ConcurrentHashMap()

    private val deviceListChangedCallbacks = ConcurrentHashMap<String, DeviceListChangedCallback>()

    override fun onCreate() {
        super.onCreate()
        _instance = this
        Log.d("MarsLink/App", "onCreate")
        PluginFactory.initPluginInfo(this)
        NotificationHelper.initializeChannels(this)
        LifecycleHelper.initializeObserver()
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
        Log.d("MarsLink/App", "onTerminate")
        super.onTerminate()
    }

    fun addDeviceListChangedCallback(key: String, callback: DeviceListChangedCallback) {
        deviceListChangedCallbacks[key] = callback
    }

    fun removeDeviceListChangedCallback(key: String) {
        deviceListChangedCallbacks.remove(key)
    }

    private fun onDeviceListChanged() {
        Log.i("MainActivity", "Device list changed, notifying ${deviceListChangedCallbacks.size} observers.")
        deviceListChangedCallbacks.values.forEach(DeviceListChangedCallback::onDeviceListChanged)
    }

    fun getDevice(id: String?): Device? {
        if (id == null) {
            return null
        }
        return devices[id]
    }

    inline fun <reified T : Plugin> getDevicePlugin(deviceId: String?): T? = getDevicePlugin(deviceId, T::class.java)

    fun <T : Plugin> getDevicePlugin(deviceId: String?, pluginClass: Class<T>): T? {
        val device = getDevice(deviceId)
        return device?.getPlugin(pluginClass)
    }

    // To be triggered when new permissions are accepted
    fun reloadAllDevicePlugins() {
        CoroutineScope(Dispatchers.IO).launch {
            devices.values.forEach(Device::reloadPluginsFromSettings)
        }
    }

    @WorkerThread
    fun addPairedDevice(info: DeviceInfo) {
        if (devices.containsKey(info.id)) return
        info.saveInSettings(this)
        TrustedDevices.addTrustedDevice(this, info.id)
        val device = Device(applicationContext, info.id)
        devices[info.id] = device
        device.addPairingCallback(devicePairingCallback)
        onDeviceListChanged()
    }

    private fun loadRememberedDevicesFromSettings() {
        // Log.e("BackgroundService", "Loading remembered trusted devices")
        val trustedDevices = TrustedDevices.getAllTrustedDevices(this)
        trustedDevices.asSequence()
            .onEach { Log.d("MarsLink", "Loading device $it") }
            .forEach {
                val device = Device(applicationContext, it)
                devices[it] = device
                device.addPairingCallback(devicePairingCallback)
            }
    }

    private val devicePairingCallback: PairingCallback = object : PairingCallback {
        override fun incomingPairRequest() {
            onDeviceListChanged()
        }

        override fun pairingSuccessful() {
            onDeviceListChanged()
        }

        override fun pairingFailed(error: String) {
            onDeviceListChanged()
        }

        override fun unpaired(device: Device) {
            ThreadHelper.runOnNewThread {
                Reach.start(this@LinkApp)
                Core.ask("forget", "device" to device.deviceId)
            }
            onDeviceListChanged()
            if (!device.isReachable) {
                scheduleForDeletion(device)
            }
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
                device.addPairingCallback(devicePairingCallback)
            }
            onDeviceListChanged()
        }

        @WorkerThread
        override fun onConnectionLost(link: BaseLink) {
            val device = devices[link.deviceId]
            Log.i("MarsLink/onConnectionLost", "removeLink, deviceId: ${link.deviceId}")
            if (device != null) {
                device.removeLink(link)
                if (!device.isReachable && !device.isPaired) {
                    scheduleForDeletion(device)
                }
            } else {
                Log.d("MarsLink/onConnectionLost", "Removing connection to unknown device")
            }
            onDeviceListChanged()
        }

        @WorkerThread
        override fun onDeviceInfoUpdated(deviceInfo: DeviceInfo) {
            val device = devices[deviceInfo.id]
            if (device == null) {
                Log.e("MarsLink", "onDeviceInfoUpdated for an unknown device")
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
        // Note: By this point the `devices` map should be the only reference to `device`, so it
        //       should get garbage collected after removing it here. However, it's easy to leak
        //       references to Device from views, preventing them from being freed. You can use the
        //       debugger to check for alive instances of `Device` after a device is supposed to be
        //       destroyed to make sure we don't have leaks. Note that you might need to trigger
        //       `Runtime.getRuntime().gc()` to actually make them disappear. If we have leaks,
        //       deleting devices from the map is actually counterproductive because each time we
        //       detect the same device, a new Device object will be created (and leaked again).
        Log.i("MarsLink", "Scheduled for deletion: $device, paired: ${device.isPaired}, reachable: ${device.isReachable}")
        ThreadHelper.runOnNewThread {
            try {Thread.sleep(1000)} catch (_: InterruptedException) { }
            if (device.isReachable) {
                Log.i("MarsLink", "Not deleting device since it's reachable again: $device")
                return@runOnNewThread
            }
            if (device.isPaired) {
                Log.i("MarsLink", "Not deleting device since it's still paired: $device")
                return@runOnNewThread
            }
            Log.i("MarsLink", "Deleting unpaired and unreachable device: $device")
            device.removePairingCallback(devicePairingCallback)
            devices.remove(device.deviceId)
        }
    }

    companion object {
        private lateinit var _instance: LinkApp

        fun getInstance(): LinkApp = _instance
    }
}
