/*
 * SPDX-FileCopyrightText: 2014 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.ConnectivityManager.NetworkCallback
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import com.marslinux.link.backends.BaseLinkProvider
import com.marslinux.link.backends.BaseLinkProvider.ConnectionReceiver
import com.marslinux.link.backends.mars.LinkNotification
import com.marslinux.link.backends.mars.MarsLinkProvider
import com.marslinux.link.backends.mars.sound.SoundAccess

/**
 * This class (still) does 3 things:
 * - Keeps the app running by creating a foreground notification.
 * - Holds references to the active LinkProviders, but doesn't handle the DeviceLink those create (the LinkApp class does that).
 * - Listens for network connectivity changes and tells the LinkProviders to re-check for devices.
 * It can be started by the StartReceiver on some events or when the MainActivity is launched.
 */
class BackgroundService : Service() {
    private lateinit var applicationInstance: LinkApp

    private val linkProviders = mutableListOf<BaseLinkProvider>()

    private var screenOnReceiver: StartReceiver? = null
    private var networkCallback: NetworkCallback? = null

    @Synchronized
    fun updateForegroundNotification() {
        getSystemService<NotificationManager>()?.notify(FOREGROUND_NOTIFICATION_ID, createForegroundNotification())
    }

    private fun registerLinkProviders() {
        linkProviders.add(MarsLinkProvider(this))
    }

    private fun onNetworkChange(network: Network?) {
        if (!initialized) {
            Log.d(TAG, "ignoring onNetworkChange called before the service is initialized")
            return
        }
        Log.d(TAG, "onNetworkChange")
        for (linkProvider in linkProviders) {
            linkProvider.onNetworkChange(network)
        }
    }

    fun addConnectionListener(connectionReceiver: ConnectionReceiver) {
        for (linkProvider in linkProviders) {
            linkProvider.addConnectionReceiver(connectionReceiver)
        }
    }

    fun removeConnectionListener(connectionReceiver: ConnectionReceiver) {
        for (linkProvider in linkProviders) {
            linkProvider.removeConnectionReceiver(connectionReceiver)
        }
    }

    /** This will called only once, even if we launch the service intent several times */
    @MainThread
    override fun onCreate() {
        super.onCreate()
        Log.d("MarsLink/BgService", "onCreate")
        this.applicationInstance = LinkApp.getInstance()
        instance = this

        LinkApp.getInstance().addDeviceListChangedCallback("BackgroundService", this::updateForegroundNotification)

        // Register screen on listener
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
        screenOnReceiver = StartReceiver().also {
            registerReceiver(it, filter)
        }

        // Watch for changes on all network connections except cellular networks
        val networkRequestBuilder = createNonCellularNetworkRequestBuilder()
        val connectivityManager = this.getSystemService<ConnectivityManager>()
        networkCallback = object : NetworkCallback() {

            // All callbacks run on a dedicated thread that isn't the main thread

            private val availableNetworks = mutableSetOf<Network>()

            override fun onAvailable(network: Network) {
                Log.i("BackgroundService", "Valid network available")
                synchronized(availableNetworks) {
                    availableNetworks.add(network)
                }
                onNetworkChange(network)
            }

            override fun onLost(network: Network) {
                Log.i("BackgroundService", "Valid network lost")
                synchronized(availableNetworks) {
                    availableNetworks.remove(network)
                }
                onNetworkChange(null)
            }
        }.also {
            connectivityManager?.registerNetworkCallback(networkRequestBuilder.build(), it)
        }

        registerLinkProviders()
        addConnectionListener(applicationInstance.connectionListener) // Link Providers need to be already registered
        for (linkProvider in linkProviders) {
            linkProvider.onStart()
        }
        initialized = true
    }

    private fun createForegroundNotification(): Notification = LinkNotification.build(this)

    override fun onDestroy() {
        Log.d("MarsLink/BgService", "onDestroy")
        initialized = false
        for (linkProvider in linkProviders) {
            linkProvider.onStop()
        }
        LinkApp.getInstance().removeDeviceListChangedCallback("BackgroundService")
        screenOnReceiver?.let { unregisterReceiver(it) }
        screenOnReceiver = null
        networkCallback?.let { getSystemService<ConnectivityManager>()?.unregisterNetworkCallback(it) }
        networkCallback = null
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = null

    @Synchronized
    fun refreshForeground(): Boolean {
        return try {
            startForeground(FOREGROUND_NOTIFICATION_ID, createForegroundNotification(), SoundAccess.foregroundTypes(this))
            true
        } catch (e: SecurityException) {
            Log.w("BackgroundService", "No while-in-use access for the microphone or camera type", e)
            SoundAccess.lostWhileInUse()
            false
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand")
        try {
            if (!refreshForeground()) {
                startForeground(FOREGROUND_NOTIFICATION_ID, createForegroundNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            }
        } catch (e: RuntimeException) {
            Log.w("BackgroundService", "Couldn't startForeground: ${e.javaClass.name}")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent != null && intent.getBooleanExtra("refresh", false)) {
            onNetworkChange(null)
        }
        return START_STICKY
    }

    companion object {
        private const val TAG = "MarsLink/BackgroundService"

        private const val FOREGROUND_NOTIFICATION_ID = 1

        var instance: BackgroundService? = null
            private set

        private var initialized = false

        private fun createNonCellularNetworkRequestBuilder(): NetworkRequest.Builder {
            return NetworkRequest.Builder().apply {
                // NetworkRequest.Builder requires NET_CAPABILITY_NOT_VPN by default.
                // Remove it so this request can match VPN networks as well.
                removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                addTransportType(NetworkCapabilities.TRANSPORT_BLUETOOTH)
                addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
                addTransportType(NetworkCapabilities.TRANSPORT_LOWPAN)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    addTransportType(NetworkCapabilities.TRANSPORT_USB)
                }
            }
        }

        private fun startService(context: Context, intent: Intent): Boolean {
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: IllegalStateException) { // To catch ForegroundServiceStartNotAllowedException
                Log.w(TAG, "Couldn't start BackgroundService", e)
                false
            }
        }

        fun startWhileVisible(context: Context): Boolean =
            startService(context, Intent(context, BackgroundService::class.java))

        fun Start(context: Context) {
            Log.d(TAG, "Start")
            val intent = Intent(context, BackgroundService::class.java)
            startService(context, intent)
        }

        fun ForceRefreshConnections(context: Context) {
            Log.d(TAG, "ForceRefreshConnections")
            val service = instance
            if (initialized && service != null) {
                service.onNetworkChange(null)
                return
            }
            val intent = Intent(context, BackgroundService::class.java)
            intent.putExtra("refresh", true)
            startService(context, intent)
        }
    }
}
