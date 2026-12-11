package com.marslinux.link.backends.mars

import android.content.Context
import androidx.annotation.WorkerThread
import com.marslinux.link.Device
import com.marslinux.link.DeviceInfo
import com.marslinux.link.NetworkPacket
import com.marslinux.link.backends.BaseLink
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
            Core.tell(deviceId, np)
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
