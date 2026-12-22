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
import android.net.LinkProperties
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
import com.marslinux.link.backends.mars.NetworkPlace
import com.marslinux.link.backends.mars.sound.SoundAccess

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

    private fun onNetworkChange() {
        if (!initialized) {
            Log.d(TAG, "ignoring onNetworkChange called before the service is initialized")
            return
        }
        Log.d(TAG, "onNetworkChange")
        for (linkProvider in linkProviders) {
            linkProvider.onNetworkChange()
        }
    }

    fun addConnectionListener(connectionReceiver: ConnectionReceiver) {
        for (linkProvider in linkProviders) {
            linkProvider.addConnectionReceiver(connectionReceiver)
        }
    }

    @MainThread
    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "onCreate")
        this.applicationInstance = LinkApp.getInstance()
        instance = this

        LinkApp.getInstance().addDeviceListChangedCallback("BackgroundService", this::updateForegroundNotification)

        val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
        screenOnReceiver = StartReceiver().also {
            registerReceiver(it, filter)
        }

        registerLinkProviders()
        addConnectionListener(applicationInstance.connectionListener)
        for (linkProvider in linkProviders) {
            linkProvider.onStart()
        }
        initialized = true
        watchNetworks()
    }

    private fun watchNetworks() {
        networkCallback = object : NetworkCallback() {
            private val standings = mutableMapOf<Network, NetworkPlace.Standing>()

            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                val standing = NetworkPlace.standing(properties)
                val before = if (standing == null) standings.remove(network) else standings.put(network, standing)
                when (standing) {
                    before -> Unit
                    null -> onNetworkChange()
                    else -> linkProviders.forEach(BaseLinkProvider::onNetworkJoined)
                }
            }

            override fun onLost(network: Network) {
                standings.remove(network)
                onNetworkChange()
            }
        }.also {
            getSystemService<ConnectivityManager>()
                ?.registerNetworkCallback(createNonCellularNetworkRequestBuilder().build(), it)
        }
    }

    private fun createForegroundNotification(): Notification = LinkNotification.build(this)

    override fun onDestroy() {
        Log.d(TAG, "onDestroy")
        initialized = false
        networkCallback?.let { getSystemService<ConnectivityManager>()?.unregisterNetworkCallback(it) }
        networkCallback = null
        for (linkProvider in linkProviders) {
            linkProvider.onStop()
        }
        LinkApp.getInstance().removeDeviceListChangedCallback("BackgroundService")
        screenOnReceiver?.let { unregisterReceiver(it) }
        screenOnReceiver = null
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
            Log.w(TAG, "No while-in-use access for the microphone or camera type", e)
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
            Log.w(TAG, "Couldn't startForeground: ${e.javaClass.name}")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent != null && intent.getBooleanExtra("refresh", false)) {
            onNetworkChange()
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
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Couldn't start BackgroundService", e)
                false
            }
        }

        fun startWhileVisible(context: Context): Boolean =
            startService(context, Intent(context, BackgroundService::class.java))

        fun start(context: Context) {
            Log.d(TAG, "start")
            val intent = Intent(context, BackgroundService::class.java)
            startService(context, intent)
        }

        fun forceRefreshConnections(context: Context) {
            Log.d(TAG, "forceRefreshConnections")
            val service = instance
            if (initialized && service != null) {
                service.onNetworkChange()
                return
            }
            val intent = Intent(context, BackgroundService::class.java)
            intent.putExtra("refresh", true)
            startService(context, intent)
        }
    }
}
