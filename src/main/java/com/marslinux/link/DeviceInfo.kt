/*
 * SPDX-FileCopyrightText: 2023 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.marslinux.link

import android.content.Context
import androidx.core.content.edit
import com.marslinux.link.helpers.TrustedDevices

data class DeviceInfo(
    val id: String,
    var name: String,
    var type: DeviceType,
    var incomingCapabilities: Set<String>? = null,
    var outgoingCapabilities: Set<String>? = null,
) {
    fun saveInSettings(context: Context) {
        TrustedDevices.getDeviceSettings(context, id).edit {
            putString("deviceName", name)
            putString("deviceType", type.toString())
        }
    }

    companion object {
        fun loadFromSettings(context: Context, deviceId: String) =
            with(TrustedDevices.getDeviceSettings(context, deviceId)) {
                DeviceInfo(
                    id = deviceId,
                    name = getString("deviceName", null) ?: "unknown",
                    type = DeviceType.fromString(getString("deviceType", null) ?: "desktop"),
                )
            }
    }
}

enum class DeviceType {
    PHONE, TABLET, DESKTOP, LAPTOP, TV;

    override fun toString() =
        when (this) {
            TABLET -> "tablet"
            PHONE -> "phone"
            TV -> "tv"
            LAPTOP -> "laptop"
            else -> "desktop"
        }

    companion object {
        fun fromString(s: String) =
            when (s) {
                "phone" -> PHONE
                "tablet" -> TABLET
                "tv" -> TV
                "laptop" -> LAPTOP
                else -> DESKTOP
            }
    }
}
