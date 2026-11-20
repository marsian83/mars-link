package org.kde.kdeconnect.backends.mars

import android.content.Context
import androidx.annotation.WorkerThread
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.DeviceInfo
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.backends.BaseLink
import java.io.IOException

class MarsLink(
    context: Context,
    private val provider: MarsLinkProvider,
    override val deviceInfo: DeviceInfo,
) : BaseLink(context, provider) {

    override val name = "MarsLink"

    override fun disconnect() = provider.drop(this)

    @WorkerThread
    override fun sendPacket(np: NetworkPacket, callback: Device.SendPacketStatusCallback, sendPayloadFromSameThread: Boolean): Boolean {
        if (np.hasPayload()) {
            callback.onFailure(IOException("files and other payloads don't travel over mars-link yet"))
            return false
        }
        val sent = try {
            Core.ask("send", "device" to deviceId, "message" to np.serialize().trimEnd()) == true
        } catch (refused: LinkRefused) {
            callback.onFailure(refused)
            return false
        }
        if (sent) {
            callback.onSuccess()
        } else {
            callback.onFailure(IOException("${deviceInfo.name} is not linked"))
        }
        return sent
    }
}
