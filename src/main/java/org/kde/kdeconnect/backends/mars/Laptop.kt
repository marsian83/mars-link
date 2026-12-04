package org.kde.kdeconnect.backends.mars

import org.json.JSONObject
import org.kde.kdeconnect.DeviceInfo
import org.kde.kdeconnect.DeviceType
import org.kde.kdeconnect.helpers.DeviceHelper

data class Group(val name: String, val passphrase: String) {
    companion object {
        fun from(row: JSONObject) = Group(row.getString("name"), row.getString("passphrase"))
    }
}

data class Laptop(
    val key: String,
    val name: String,
    val via: String?,
    val presence: String,
    val group: Group?,
) {
    val linked: Boolean
        get() = via != null

    val onNetwork: Boolean
        get() = via == VIA_NETWORK

    val onCable: Boolean
        get() = via == VIA_CABLE

    val onBluetooth: Boolean
        get() = via == VIA_BLUETOOTH

    fun deviceInfo() = DeviceInfo(
        id = key,
        name = name,
        type = DeviceType.LAPTOP,
        protocolVersion = DeviceHelper.PROTOCOL_VERSION,
    )

    companion object {
        private const val VIA_NETWORK = "network"
        private const val VIA_CABLE = "cable"
        private const val VIA_BLUETOOTH = "bluetooth"

        fun from(row: JSONObject) = Laptop(
            key = row.getString("key"),
            name = row.getString("name"),
            via = if (row.isNull("via")) null else row.getString("via"),
            presence = row.getString("presence"),
            group = row.optJSONObject("directGroup")?.let(Group::from),
        )
    }
}
