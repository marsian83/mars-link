/*
 * SPDX-FileCopyrightText: 2014 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.marslinux.link.backends

import android.net.Network
import androidx.annotation.WorkerThread
import com.marslinux.link.DeviceInfo
import java.util.concurrent.CopyOnWriteArrayList

abstract class BaseLinkProvider {

    interface ConnectionReceiver {
        @WorkerThread
        fun onConnectionReceived(link: BaseLink)

        @WorkerThread
        fun onDeviceInfoUpdated(deviceInfo: DeviceInfo)

        @WorkerThread
        fun onConnectionLost(link: BaseLink)
    }

    private val connectionReceivers = CopyOnWriteArrayList<ConnectionReceiver>()

    fun addConnectionReceiver(cr: ConnectionReceiver) {
        connectionReceivers.add(cr)
    }

    @WorkerThread
    protected open fun onConnectionReceived(link: BaseLink) {
        for (cr in connectionReceivers) {
            cr.onConnectionReceived(link)
        }
    }

    @WorkerThread
    open fun onConnectionLost(link: BaseLink) {
        for (cr in connectionReceivers) {
            cr.onConnectionLost(link)
        }
    }

    @WorkerThread
    protected open fun onDeviceInfoUpdated(deviceInfo: DeviceInfo) {
        for (cr in connectionReceivers) {
            cr.onDeviceInfoUpdated(deviceInfo)
        }
    }

    abstract fun onStart()
    abstract fun onStop()
    abstract fun onNetworkChange(network: Network?)
    abstract val name: String
    abstract val priority: Int
}
