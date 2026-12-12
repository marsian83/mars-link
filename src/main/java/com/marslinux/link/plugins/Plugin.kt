/*
 * SPDX-FileCopyrightText: 2014 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link.plugins

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.EmptySuper
import com.marslinux.link.Device
import com.marslinux.link.NetworkPacket
import com.marslinux.link.helpers.defaultPreferences

abstract class Plugin {
    lateinit var device: Device
        private set
    protected lateinit var context: Context

    lateinit var preferences: SharedPreferences
        private set

    fun setContext(context: Context, device: Device?) {
        this.context = context
        if (device != null) {
            this.device = device
            this.preferences = context.defaultPreferences()
        }
    }

    open val keepAliveWhenUnreachable: Boolean = false

    val pluginKey: String = getPluginKey(this.javaClass)

    open val isEnabledByDefault: Boolean = true

    @EmptySuper
    @Throws(Exception::class)
    open fun onCreate() {}

    @EmptySuper
    open fun onDestroy() {}

    private var isCreated = false

    @Throws(Exception::class)
    internal fun create() {
        if (isCreated) return
        isCreated = true
        onCreate()
    }

    internal fun destroy() {
        if (!isCreated) return
        isCreated = false
        onDestroy()
    }

    @EmptySuper
    open fun onPacketReceived(np: NetworkPacket): Boolean {
        return false
    }

    abstract val supportedPacketTypes: Array<String>

    abstract val outgoingPacketTypes: Array<String>

    companion object {
        fun getPluginKey(p: Class<out Plugin>): String {
            return p.simpleName
        }
    }
}
