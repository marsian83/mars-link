/*
 * SPDX-FileCopyrightText: 2014 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link.plugins

import android.content.Context
import android.util.Log
import com.marslinux.link.Device

object PluginFactory {
    annotation class LoadablePlugin

    private const val TAG = "MarsLink/PluginFactory"

    private var pluginInfo: Map<String, PluginInfo> = mapOf()

    fun initPluginInfo(context: Context) {
        pluginInfo = com.albertvaka.classindexksp.LoadablePlugin
            .asSequence()
            .map { it.java.getDeclaredConstructor().newInstance() as Plugin }
            .onEach { it.setContext(context, null) }
            .associate { Pair(it.pluginKey, PluginInfo(it)) }
        Log.i(TAG, "Loaded ${pluginInfo.size} plugins")
    }

    val availablePlugins: Set<String>
        get() = pluginInfo.keys
    val incomingCapabilities: Set<String>
        get() = pluginInfo.values.flatMap { plugin -> plugin.supportedPacketTypes }.toSet()
    val outgoingCapabilities: Set<String>
        get() = pluginInfo.values.flatMap { plugin -> plugin.outgoingPacketTypes }.toSet()

    fun getPluginInfo(pluginKey: String): PluginInfo =
        pluginInfo[pluginKey] ?: error("no plugin is called $pluginKey")

    fun instantiatePluginForDevice(context: Context, pluginKey: String, device: Device): Plugin? =
        try {
            pluginInfo[pluginKey]?.instantiableClass?.getDeclaredConstructor()?.newInstance()?.apply { setContext(context, device) }
        } catch (e: Exception) {
            Log.e(TAG, "Could not instantiate plugin: $pluginKey", e)
            null
        }

    fun pluginsForCapabilities(incoming: Set<String>, outgoing: Set<String>): Set<String> {
        fun hasCommonCapabilities(info: PluginInfo): Boolean =
            outgoing.any { it in info.supportedPacketTypes } ||
            incoming.any { it in info.outgoingPacketTypes }

        val (used, unused) = pluginInfo.entries.partition { hasCommonCapabilities(it.value) }

        for (pluginId in unused.map { it.key }) {
            Log.d(TAG, "Won't load $pluginId because of unmatched capabilities")
        }

        return used.map { it.key }.toSet()
    }

    class PluginInfo internal constructor(plugin: Plugin) {
        val isEnabledByDefault: Boolean = plugin.isEnabledByDefault
        val keepAliveWhenUnreachable: Boolean = plugin.keepAliveWhenUnreachable
        val supportedPacketTypes: Set<String> = plugin.supportedPacketTypes.toSet()
        val outgoingPacketTypes: Set<String> = plugin.outgoingPacketTypes.toSet()
        val instantiableClass: Class<out Plugin> = plugin.javaClass
    }
}
