package com.marslinux.link.backends.mars.notify

import android.bluetooth.le.ScanFilter
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.getSystemService

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
object OpenHere {
    private const val TAG = "MarsLink/OpenHere"

    fun granted(context: Context): Boolean =
        context.getSystemService<CompanionDeviceManager>()?.myAssociations?.isNotEmpty() == true

    fun ask(context: Context, presence: String, prompt: (IntentSender) -> Unit, answered: (Boolean) -> Unit) {
        val companions = context.getSystemService<CompanionDeviceManager>() ?: return answered(false)
        val marker = runCatching { ParcelUuid.fromString(presence) }.getOrNull() ?: return answered(false)
        val laptop = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(ScanFilter.Builder().setServiceUuid(marker).build())
            .build()
        val request = AssociationRequest.Builder().addDeviceFilter(laptop).setSingleDevice(true).build()
        companions.associate(request, context.mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) = prompt(intentSender)

            override fun onAssociationCreated(associationInfo: AssociationInfo) = answered(true)

            override fun onFailure(error: CharSequence?) {
                Log.i(TAG, "no companion: $error")
                answered(false)
            }
        })
    }

    fun letGo(context: Context) {
        val companions = context.getSystemService<CompanionDeviceManager>() ?: return
        companions.myAssociations.forEach { companions.disassociate(it.id) }
    }
}
