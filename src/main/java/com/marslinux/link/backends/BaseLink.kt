/*
 * SPDX-FileCopyrightText: 2014 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.marslinux.link.backends

import android.content.Context
import androidx.annotation.WorkerThread
import com.marslinux.link.DeviceInfo
import com.marslinux.link.NetworkPacket
import java.io.IOException

abstract class BaseLink(
    protected val context: Context,
    val linkProvider: BaseLinkProvider
) {
    fun interface PacketReceiver {
        fun onPacketReceived(np: NetworkPacket)
    }

    private val receivers = mutableListOf<PacketReceiver>()

    abstract val name: String

    abstract val deviceInfo: DeviceInfo

    val deviceId: String
        get() = this.deviceInfo.id

    fun addPacketReceiver(pr: PacketReceiver) {
        receivers.add(pr)
    }

    fun removePacketReceiver(pr: PacketReceiver) {
        receivers.remove(pr)
    }

    fun packetReceived(np: NetworkPacket) {
        for (pr in receivers) {
            pr.onPacketReceived(np)
        }
    }

    open fun disconnect() {
        linkProvider.onConnectionLost(this)
    }

    @WorkerThread
    @Throws(IOException::class)
    abstract fun sendPacket(np: NetworkPacket): Boolean
}
