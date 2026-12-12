/*
 * SPDX-FileCopyrightText: 2025 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link

import android.content.Context
import android.util.Log
import androidx.annotation.AnyThread
import androidx.annotation.VisibleForTesting
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import com.marslinux.link.backends.BaseLink
import com.marslinux.link.backends.BaseLink.PacketReceiver
import com.marslinux.link.helpers.TrustedDevices
import com.marslinux.link.plugins.Plugin
import com.marslinux.link.plugins.Plugin.Companion.getPluginKey
import com.marslinux.link.plugins.PluginFactory
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentMap
import java.util.concurrent.CopyOnWriteArrayList

class Device : PacketReceiver {

    fun interface UnpairedListener {
        fun onUnpaired(device: Device)
    }

    val context: Context

    @VisibleForTesting
    val deviceInfo: DeviceInfo

    var isPaired: Boolean
        private set

    private val links = CopyOnWriteArrayList<BaseLink>()
    private var supportedPlugins: Set<String>
    private val loadedPlugins: ConcurrentMap<String, Plugin> = ConcurrentHashMap()
    private var pluginsByIncomingType: Map<String, List<String>> = emptyMap()
    private val unpairedListeners = CopyOnWriteArrayList<UnpairedListener>()

    private val sendChannel = Channel<NetworkPacket>(Channel.UNLIMITED)

    @Volatile
    private var sendCoroutine: Job? = null

    internal constructor(context: Context, deviceId: String) {
        this.context = context
        this.deviceInfo = DeviceInfo.loadFromSettings(context, deviceId)
        this.isPaired = true
        this.supportedPlugins = PluginFactory.availablePlugins
        Log.i(TAG, "Loading trusted device: ${deviceInfo.name}")
    }

    internal constructor(context: Context, link: BaseLink) {
        this.context = context
        this.deviceInfo = link.deviceInfo
        this.isPaired = false
        this.supportedPlugins = PluginFactory.availablePlugins
        Log.i(TAG, "Creating untrusted device: ${deviceInfo.name}")
        addLink(link)
    }

    val name: String
        get() = deviceInfo.name

    val deviceId: String
        get() = deviceInfo.id

    val isReachable: Boolean
        get() = links.isNotEmpty()

    fun addUnpairedListener(listener: UnpairedListener) = unpairedListeners.add(listener)

    fun removeUnpairedListener(listener: UnpairedListener) = unpairedListeners.remove(listener)

    fun unpair() {
        Log.i(TAG, "unpaired, removing from trusted devices list")
        isPaired = false
        TrustedDevices.removeTrustedDevice(context, deviceId)
        reloadPluginsFromSettings()
        unpairedListeners.forEach { it.onUnpaired(this) }
    }

    fun addLink(link: BaseLink) {
        var unsent = emptyList<NetworkPacket>()
        synchronized(sendChannel) {
            if (sendCoroutine == null) {
                unsent = drainSendChannel()
                sendCoroutine = CoroutineScope(Dispatchers.IO).launch {
                    for (np in sendChannel) {
                        sendNow(np)
                    }
                }
            }
        }
        logUnsent(unsent)

        links.add(link)
        links.sortWith { o1, o2 ->
            o2.linkProvider.priority compareTo o1.linkProvider.priority
        }
        link.addPacketReceiver(this)

        val hasChanges = updateDeviceInfo(link.deviceInfo)
        if (hasChanges || links.size == 1) {
            reloadPluginsFromSettings()
        }
    }

    @WorkerThread
    fun removeLink(link: BaseLink) {
        link.removePacketReceiver(this)
        links.remove(link)
        Log.i(TAG, "removeLink: ${link.linkProvider.name} -> $name active links: ${links.size}")
        if (links.isEmpty()) {
            reloadPluginsFromSettings()
            val unsent = synchronized(sendChannel) {
                sendCoroutine?.cancel(CancellationException("Device disconnected"))
                sendCoroutine = null
                drainSendChannel()
            }
            logUnsent(unsent)
        }
    }

    private fun drainSendChannel(): List<NetworkPacket> = buildList {
        while (true) {
            add(sendChannel.tryReceive().getOrNull() ?: break)
        }
    }

    private fun logUnsent(unsent: List<NetworkPacket>) {
        unsent.forEach { Log.w(TAG, "$name disconnected, packet ${it.type} not sent") }
    }

    fun updateDeviceInfo(newDeviceInfo: DeviceInfo): Boolean {
        var hasChanges = false
        if (deviceInfo.name != newDeviceInfo.name || deviceInfo.type != newDeviceInfo.type) {
            hasChanges = true
            deviceInfo.name = newDeviceInfo.name
            deviceInfo.type = newDeviceInfo.type
            if (isPaired) {
                deviceInfo.saveInSettings(context)
            }
        }

        val newIncomingCapabilities = newDeviceInfo.incomingCapabilities
        val newOutgoingCapabilities = newDeviceInfo.outgoingCapabilities
        if (
            !newIncomingCapabilities.isNullOrEmpty() &&
            !newOutgoingCapabilities.isNullOrEmpty() &&
            (
                deviceInfo.incomingCapabilities != newIncomingCapabilities ||
                deviceInfo.outgoingCapabilities != newOutgoingCapabilities
            )
        ) {
            hasChanges = true
            Log.i(TAG, "Updating supported plugins according to new capabilities")
            deviceInfo.outgoingCapabilities = newOutgoingCapabilities
            deviceInfo.incomingCapabilities = newIncomingCapabilities
            supportedPlugins = PluginFactory.pluginsForCapabilities(
                newIncomingCapabilities,
                newOutgoingCapabilities
            )
        }

        return hasChanges
    }

    override fun onPacketReceived(np: NetworkPacket) {
        if (!isPaired) {
            unpair()
            return
        }
        val targetPlugins = pluginsByIncomingType[np.type] ?: emptyList()
        if (targetPlugins.isEmpty()) {
            Log.w(TAG, "Ignoring packet with type ${np.type} because no plugin can handle it")
            np.payload?.close()
            return
        }
        targetPlugins
            .asSequence()
            .mapNotNull { loadedPlugins[it] }
            .forEach { plugin ->
                runCatching { plugin.onPacketReceived(np) }
                    .onFailure { Log.e(TAG, "Exception in ${plugin.pluginKey}'s onPacketReceived()", it) }
            }
    }

    @AnyThread
    fun sendPacket(np: NetworkPacket) {
        if (sendCoroutine == null) {
            Log.w(TAG, "$name disconnected, packet ${np.type} not sent")
            return
        }
        sendChannel.trySend(np)
    }

    @WorkerThread
    private fun sendNow(np: NetworkPacket) {
        if (deviceInfo.incomingCapabilities?.contains(np.type) == false) {
            Log.e(TAG, "Tried to send an unsupported packet type ${np.type} to: $name")
            return
        }
        val sent = links.any { link ->
            try {
                link.sendPacket(np)
            } catch (e: IOException) {
                Log.w(TAG, "Failed to send packet", e)
                false
            }
        }
        if (!sent) {
            Log.e(TAG, "No device link (of ${links.size} available) could send the packet. Packet ${np.type} to $name lost!")
        }
    }

    inline fun <reified T : Plugin> getPlugin(): T? = getPlugin(T::class.java)

    fun <T : Plugin> getPlugin(pluginClass: Class<T>): T? =
        loadedPlugins[getPluginKey(pluginClass)]?.let(pluginClass::cast)

    private fun addPlugin(pluginKey: String): Boolean {
        val plugin = loadedPlugins[pluginKey]
            ?: PluginFactory.instantiatePluginForDevice(context, pluginKey, this)
            ?: return false
        loadedPlugins[pluginKey] = plugin
        try {
            plugin.create()
        } catch (e: Exception) {
            Log.e(TAG, "plugin failed to load $pluginKey", e)
            removePlugin(pluginKey)
            return false
        }
        return true
    }

    private fun removePlugin(pluginKey: String) {
        loadedPlugins.remove(pluginKey)?.let { destroyPlugin(pluginKey, it) }
    }

    private fun destroyPlugin(pluginKey: String, plugin: Plugin) {
        try {
            plugin.destroy()
        } catch (e: Exception) {
            Log.e(TAG, "Exception calling onDestroy for plugin $pluginKey", e)
        }
    }

    fun setPluginEnabled(pluginKey: String, value: Boolean) {
        TrustedDevices.getDeviceSettings(context, deviceId).edit { putBoolean(pluginKey, value) }
        reloadPluginsFromSettings()
    }

    fun isPluginEnabled(pluginKey: String): Boolean {
        val enabledByDefault = PluginFactory.getPluginInfo(pluginKey).isEnabledByDefault
        return TrustedDevices.getDeviceSettings(context, deviceId).getBoolean(pluginKey, enabledByDefault)
    }

    @Synchronized
    @WorkerThread
    fun reloadPluginsFromSettings() {
        Log.i(TAG, "${deviceInfo.name}: reloading plugins")
        val isReachable = this.isReachable
        val newPluginsByIncomingType = mutableMapOf<String, MutableList<String>>()

        (loadedPlugins.keys - supportedPlugins).forEach(::removePlugin)

        supportedPlugins.forEach { pluginKey ->
            val pluginInfo = PluginFactory.getPluginInfo(pluginKey)
            val keptAlive = pluginInfo.keepAliveWhenUnreachable && loadedPlugins.containsKey(pluginKey)
            val wanted = isPaired && (isReachable || keptAlive) && isPluginEnabled(pluginKey)

            if (!wanted) {
                removePlugin(pluginKey)
            } else if (isReachable) {
                if (addPlugin(pluginKey)) {
                    pluginInfo.supportedPacketTypes.forEach { packetType ->
                        newPluginsByIncomingType.getOrPut(packetType) { mutableListOf() }.add(pluginKey)
                    }
                }
            } else {
                loadedPlugins[pluginKey]?.let { destroyPlugin(pluginKey, it) }
            }
        }

        pluginsByIncomingType = newPluginsByIncomingType
    }

    override fun toString(): String {
        return "Device(name=$name, id=$deviceId)"
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Device) return false
        return deviceId == other.deviceId
    }

    override fun hashCode(): Int {
        return deviceId.hashCode()
    }

    private companion object {
        const val TAG = "MarsLink/Device"
    }
}
