/*
 * SPDX-FileCopyrightText: 2014 Albert Vaca Cintora <albertvaka@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.CallSuper
import androidx.annotation.EmptySuper
import androidx.core.content.ContextCompat
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.helpers.defaultPreferences
import org.kde.kdeconnect_tp.R

/**
 * Plugin instances can be created and discarded without [onCreate] or [onDestroy] ever being called (e.g. if
 * the required permissions are missing, or just to call [onDeviceUnpaired]), so the constructor must not
 * register listeners, start threads or acquire anything else that would need to be released. Do that in
 * [onCreate] instead.
 */
abstract class Plugin {
    lateinit var device: Device
        private set
    protected lateinit var context: Context

    protected val isDeviceInitialized: Boolean
        get() = ::device.isInitialized

    lateinit var preferences: SharedPreferences
        private set

    fun setContext(context: Context, device: Device?) {
        this.context = context

        if (device != null) {
            this.device = device
            this.preferences = sharedPreferencesName?.let { context.getSharedPreferences(it, Context.MODE_PRIVATE) }
                ?: context.defaultPreferences()
        }
    }

    /**
     * Name of the SharedPreferences file selected by [settingsScope],
     * or null to use the app-wide default SharedPreferences.
     */
    val sharedPreferencesName: String?
        get() {
            if (!isDeviceInitialized) {
                throw RuntimeException("You have to call setContext() before you can call getSharedPreferencesName()")
            }
            return when (settingsScope) {
                SettingsScope.APP_WIDE -> null
                SettingsScope.PER_PLUGIN -> "${pluginKey}_preferences"
                SettingsScope.PER_DEVICE -> "${device.deviceId}_${pluginKey}_preferences"
            }
        }

    /**
     * To receive the network packet from the unpaired device, override
     * listenToUnpairedDevices to return true and this method.
     */
    @EmptySuper
    open fun onUnpairedDevicePacketReceived(np: NetworkPacket): Boolean {
        return false
    }

    /**
     * Returns whether this plugin should be loaded or not, to listen to NetworkPackets
     * from the unpaired devices. By default, returns false.
     */
    open val listenToUnpairedDevices: Boolean = false

    /**
     * Returns whether this plugin instance should be kept while a paired device is unreachable,
     * instead of being discarded on disconnection and re-instantiated on reconnection. This allows
     * keeping state and the plugin instance valid across reconnections.
     *
     * Plugins that return true will get [onDestroy] called on disconnection and [onCreate] called
     * again on the same instance on reconnection, so they must not assume a fresh state in
     * [onCreate], and must keep working (eg: not crash if their methods get called) after [onDestroy].
     * By default, returns false.
     */
    open val keepAliveWhenUnreachable: Boolean = false

    /**
     * Return the internal plugin name, that will be used as a
     * unique key to distinguish it.
     * Use the class name as `key`.
     */
    val pluginKey: String = getPluginKey(this.javaClass)

    /**
     * Return the human-readable plugin name. This function can
     * access this.context to provide translated text.
     */
    abstract val displayName: String

    /**
     * Return the human-readable description of this plugin. This
     * function can access this.context to provide translated text.
     */
    abstract val description: String

    /**
     * Return true if this plugin should be enabled on new devices.
     * This function can access this.context and perform compatibility
     * checks with the Android version, but cannot access this.device.
     */
    open val isEnabledByDefault: Boolean = true

    enum class SettingsScope {
        /** Settings are stored in the app-wide default SharedPreferences, shared with other plugins */
        @Deprecated("Use PER_PLUGIN or PER_DEVICE for new plugins")
        APP_WIDE,
        /** Settings are stored in a SharedPreferences file specific to this plugin */
        PER_PLUGIN,
        /** Settings are stored in a SharedPreferences file specific to this plugin and device */
        PER_DEVICE,
    }

    /**
     * Where this plugin's settings are stored.
     */
    open val settingsScope: SettingsScope = SettingsScope.PER_PLUGIN

    @get:CallSuper
    open val isCompatible: Boolean
        /**
         * Returns false when we should avoid loading this Plugin for [device].
         *
         * Called after [setContext] but before [onCreate].
         *
         * By default, this just checks if [minSdk] is smaller or equal than the
         * [SDK version][Build.VERSION.SDK_INT] of this Android device.
         *
         * @return true if it's safe to call [onCreate]
         */
        get() = Build.VERSION.SDK_INT >= minSdk

    /**
     * Initialize the listeners and structures in your plugin. Only called while the device is reachable.
     *
     * If [isCompatible] or [checkRequiredPermissions] returns false, this will *not* be called.
     *
     * If [keepAliveWhenUnreachable] returns true, this gets called again on the same Plugin object on reconnection.
     */
    @EmptySuper
    @Throws(Exception::class)
    open fun onCreate() {}

    /**
     * Finish any ongoing operations, remove listeners... so
     * this object could be garbage collected. Note that this gets
     * called as well if onCreate threw an exception, so your plugin
     * could be not fully initialized.
     */
    @EmptySuper
    open fun onDestroy() {}

    private var isCreated = false

    /**
     * Calls [onCreate] unless it was already called without a matching [destroy]. Used by [Device].
     */
    @Throws(Exception::class)
    internal fun create() {
        if (isCreated) return
        isCreated = true // Before onCreate(), so destroy() calls onDestroy() even if onCreate() throws
        onCreate()
    }

    /**
     * Calls [onDestroy] if [create] was called without a matching destroy. Used by [Device].
     */
    internal fun destroy() {
        if (!isCreated) return
        isCreated = false
        onDestroy()
    }

    /**
     * Called when a plugin receives a packet.
     * By convention, we return true when we have done something in response to the packet or false otherwise,
     * even though that value is unused as of now.
     */
    @EmptySuper
    open fun onPacketReceived(np: NetworkPacket): Boolean {
        return false
    }

    /**
     * Should return the list of NetworkPacket types that this plugin can handle
     */
    abstract val supportedPacketTypes: Array<String>

    /**
     * Should return the list of NetworkPacket types that this plugin can send
     */
    abstract val outgoingPacketTypes: Array<String>

    /**
     * Should return the list of permissions from Manifest.permission.* that, if not present,
     * mean the plugin can't be loaded.
     */
    protected open val requiredPermissions: Array<String> = emptyArray()

    /**
     * Should return the list of permissions from Manifest.permission.* that enable additional
     * functionality in the plugin (without preventing the plugin to load).
     */
    protected open val optionalPermissions: Array<String> = emptyArray()

    // Permission from Manifest.permission.*
    protected fun isPermissionGranted(permission: String): Boolean {
        val result = ContextCompat.checkSelfPermission(context, permission)
        return result == PackageManager.PERMISSION_GRANTED
    }

    protected fun arePermissionsGranted(permissions: Array<String>): Boolean {
        return permissions.all(::isPermissionGranted)
    }

    open fun checkRequiredPermissions(): Boolean {
        return arePermissionsGranted(requiredPermissions)
    }

    open fun checkOptionalPermissions(): Boolean {
        return arePermissionsGranted(optionalPermissions)
    }

    open fun loadPluginWhenRequiredPermissionsMissing(): Boolean = false

    @EmptySuper
    open fun onDeviceUnpaired(context: Context, deviceId: String) {}

    open val minSdk: Int = Build.VERSION_CODES.BASE

    companion object {
        fun getPluginKey(p: Class<out Plugin>): String {
            return p.simpleName
        }
    }
}
