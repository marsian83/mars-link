package com.marslinux.link.backends.mars

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import androidx.core.content.getSystemService
import java.net.Inet4Address
import java.net.InetAddress

object NetworkPlace {
    fun current(context: Context): String? {
        val connectivity = context.getSystemService<ConnectivityManager>() ?: return null
        val network = wifiNetwork(connectivity) ?: connectivity.activeNetwork ?: return null
        return connectivity.getLinkProperties(network)?.let(::describe)
    }

    fun wifi(context: Context): String? {
        val connectivity = context.getSystemService<ConnectivityManager>() ?: return null
        val network = wifiNetwork(connectivity) ?: return null
        return connectivity.getLinkProperties(network)?.let(::describe)
    }

    data class Standing(val addresses: List<String>, val place: String?)

    fun standing(properties: LinkProperties): Standing? =
        properties.linkAddresses
            .filter { it.address is Inet4Address }
            .takeIf { it.isNotEmpty() }
            ?.let { held -> Standing(held.map { "${it.address.hostAddress}/${it.prefixLength}" }, describe(properties)) }

    private fun wifiNetwork(connectivity: ConnectivityManager): Network? {
        @Suppress("DEPRECATION")
        val networks = connectivity.allNetworks.toList()
        return networks.firstOrNull { network ->
            connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    private fun describe(properties: LinkProperties): String? {
        val address = properties.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
        val gateway = properties.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
            ?: return null
        val base = masked(address.address, address.prefixLength)
        return "${base.hostAddress}/${address.prefixLength} via ${gateway.hostAddress}"
    }

    private fun masked(address: InetAddress, prefix: Int): InetAddress {
        val bits = address.address.fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xff) }
        val mask = if (prefix == 0) 0L else (0xffffffffL shl (32 - prefix)) and 0xffffffffL
        val base = bits and mask
        return InetAddress.getByAddress(ByteArray(4) { index -> (base shr (24 - 8 * index)).toByte() })
    }
}
