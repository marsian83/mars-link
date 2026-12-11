package org.kde.kdeconnect.backends.mars

import android.content.Context
import android.net.Network
import android.net.wifi.WifiManager
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.content.getSystemService
import org.json.JSONObject
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.backends.BaseLinkProvider
import org.kde.kdeconnect.backends.mars.camera.Camera
import org.kde.kdeconnect.backends.mars.camera.CameraPackets
import org.kde.kdeconnect.backends.mars.clipboard.ClipPackets
import org.kde.kdeconnect.backends.mars.clipboard.ClipSync
import org.kde.kdeconnect.backends.mars.display.DisplayPackets
import org.kde.kdeconnect.backends.mars.display.DisplayRequests
import org.kde.kdeconnect.backends.mars.info.Info
import org.kde.kdeconnect.backends.mars.info.InfoPackets
import org.kde.kdeconnect.backends.mars.notify.LaptopNotifications
import org.kde.kdeconnect.backends.mars.notify.NotifyPackets
import org.kde.kdeconnect.backends.mars.sound.Sound
import org.kde.kdeconnect.backends.mars.sound.SoundPackets
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect.plugins.PluginFactory
import java.util.concurrent.ConcurrentHashMap

class MarsLinkProvider(context: Context) : BaseLinkProvider() {
    private val context = context.applicationContext
    private val links = ConcurrentHashMap<String, MarsLink>()
    private val cabled = ConcurrentHashMap.newKeySet<String>()
    private val notices = Core.NoticeListener(::onNotice)
    private val beacons = this.context.getSystemService<WifiManager>()
        ?.createMulticastLock("mars-link beacons")
        ?.apply { setReferenceCounted(false) }

    override val name = "MarsLinkProvider"
    override val priority = 100

    override fun onStart() {
        Reach.start(context)
        beacons?.acquire()
        Core.listen(notices)
        Screen.watch(context)
        Face.watch(context)
        LaptopNotifications.start(context)
        ClipSync.onAllowedChange(::tellCapabilities)
        ThreadHelper.runOnNewThread {
            refresh()
            Cable.reopen(context)
        }
    }

    override fun onStop() {
        Core.stopListening(notices)
        ClipSync.onAllowedChange(null)
        Screen.stopWatching()
        Face.stopWatching()
        beacons?.release()
        ThreadHelper.runOnNewThread { links.values.forEach(::drop) }
    }

    override fun onNetworkChange(network: Network?) {
        ThreadHelper.runOnNewThread { Core.networksChanged() }
    }

    fun drop(link: MarsLink) {
        if (links.remove(link.deviceId, link)) {
            Sound.linkEnded(link.deviceId)
            Camera.linkEnded(link.deviceId)
            Info.linkEnded(link.deviceId)
            LaptopNotifications.linkEnded(link.deviceId)
            ClipSync.linkEnded(link.deviceId)
            onConnectionLost(link)
        }
    }

    private fun onNotice(notice: JSONObject) {
        when (notice.getString("kind")) {
            "devicesChanged" -> refresh()
            "linkReplaced" -> LaptopNotifications.linkReplaced(notice.getString("device"))
            "message" -> links[notice.getString("device")]?.let { link ->
                onPacket(link, NetworkPacket.unserialize(notice.getString("message")))
            }
        }
    }

    private fun onPacket(link: MarsLink, packet: NetworkPacket) {
        if (packet.type in BluetoothHid.INCOMING) {
            ThreadHelper.runOnNewThread { BluetoothHid.onPacket(link.deviceId, packet) }
            return
        }
        if (packet.type in Face.INCOMING) {
            ThreadHelper.runOnNewThread { Face.onAsk(context, link.deviceId, packet) }
            return
        }
        if (packet.type == AppUpdates.LATEST) {
            AppUpdates.onLatest(context, packet)
            return
        }
        if (packet.type in DisplayPackets.INCOMING) {
            DisplayRequests.onPacket(context, link.deviceId, packet.type)
            return
        }
        if (packet.type in SoundPackets.INCOMING) {
            Sound.onPacket(link.deviceId, packet)
            return
        }
        if (packet.type in CameraPackets.INCOMING) {
            Camera.onPacket(link.deviceId, packet)
            return
        }
        if (packet.type in InfoPackets.INCOMING) {
            Info.onPacket(link.deviceId, packet)
            return
        }
        if (packet.type in NotifyPackets.INCOMING) {
            LaptopNotifications.onPacket(link.deviceId, packet)
            return
        }
        if (packet.type in ClipPackets.INCOMING) {
            ClipSync.onPacket(context, link.deviceId, link.deviceInfo.name, packet)
            return
        }
        if (packet.type in OpenLink.INCOMING) {
            OpenLink.onPacket(context, link.deviceInfo.name, link.deviceId, packet)
            return
        }
        if (packet.type != CAPABILITIES) {
            link.packetReceived(packet)
            return
        }
        LaptopNotifications.laptopAnswered(link.deviceId, packet.getStringSet(INCOMING))
        ClipSync.capabilitiesTold(context, link.deviceId, packet.getStringSet(INCOMING))
        onDeviceInfoUpdated(
            link.deviceInfo.copy(
                incomingCapabilities = packet.getStringSet(INCOMING),
                outgoingCapabilities = packet.getStringSet(OUTGOING),
            )
        )
    }

    private fun tellCapabilities(laptop: String) {
        val packet = NetworkPacket(CAPABILITIES)
        packet[INCOMING] = PluginFactory.incomingCapabilities + FileTransfers.PACKETS + DisplayPackets.INCOMING +
            BluetoothHid.INCOMING + SoundPackets.INCOMING + CameraPackets.INCOMING + InfoPackets.INCOMING + Face.INCOMING + OpenLink.INCOMING +
            NotifyPackets.INCOMING + ClipPackets.accepted(ClipSync.allowed(context, laptop)) + AppUpdates.LATEST
        packet[OUTGOING] = PluginFactory.outgoingCapabilities + Screen.PACKET + FileTransfers.PACKETS +
            DisplayPackets.OUTGOING + BluetoothHid.OUTGOING + SoundPackets.OUTGOING + CameraPackets.OUTGOING + InfoPackets.OUTGOING + Face.OUTGOING +
            OpenLink.OUTGOING + ClipPackets.OUTGOING + NotifyPackets.OUTGOING + AppUpdates.CHECK
        packet[APP_VERSION] = AppUpdates.versionCode(context)
        Core.tell(laptop, packet)
    }

    @Synchronized
    @WorkerThread
    private fun refresh() {
        val laptops = Core.laptops()
        val app = KdeConnect.getInstance()
        LinkNotification.laptopsChanged(laptops)
        DisplayRequests.laptopsChanged(laptops)
        ShareTargets.update(context, laptops)
        laptops.forEach { laptop ->
            app.addPairedDevice(laptop.deviceInfo())
            followLink(laptop)
            followCable(laptop)
        }
        val paired = laptops.map(Laptop::key).toSet()
        links.values.filter { it.deviceId !in paired }.forEach(::drop)
        app.devices.values.filter { it.deviceId !in paired && it.isPaired }.forEach(Device::unpair)
        Presence.watch(context, laptops)
    }

    private fun followLink(laptop: Laptop) {
        val link = links[laptop.key]
        if (laptop.linked && link == null) {
            val opened = MarsLink(context, this, laptop.deviceInfo())
            links[laptop.key] = opened
            Log.i(TAG, "${laptop.name} linked by ${laptop.via}")
            onConnectionReceived(opened)
            tellCapabilities(laptop.key)
            Cable.tellPlugged(laptop)
            Screen.tell(laptop)
            Face.tell(context, laptop)
            Sound.linkOpened(laptop)
            Camera.linkOpened(laptop)
            Info.linkOpened(context, laptop)
            LinkLog.linkOpened(laptop.key)
        } else if (!laptop.linked && link != null) {
            Log.i(TAG, "${laptop.name} unlinked")
            drop(link)
        }
    }

    private fun followCable(laptop: Laptop) {
        if (laptop.onCable) {
            cabled.add(laptop.key)
        } else if (cabled.remove(laptop.key)) {
            ThreadHelper.runOnNewThread { Cable.reopen(context) }
        }
    }

    companion object {
        private const val TAG = "MarsLink/Provider"
        private const val CAPABILITIES = "mars.capabilities"
        private const val INCOMING = "incomingCapabilities"
        private const val OUTGOING = "outgoingCapabilities"
        private const val APP_VERSION = "appVersion"
    }
}
