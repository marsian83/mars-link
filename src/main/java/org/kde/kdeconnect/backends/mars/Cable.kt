package org.kde.kdeconnect.backends.mars

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.getSystemService
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.helpers.ThreadHelper

object Cable {
    private const val TAG = "MarsLink/Cable"
    private const val MANUFACTURER = "mars"
    private const val MODEL = "link"
    private const val PLUGGED = "mars.cable.plugged"
    private const val USB_STATE = "android.hardware.usb.action.USB_STATE"
    private const val OPEN_TRIES = 3
    private const val RETRY_AFTER_MS = 1_000L

    private const val RETRY_LONGEST_MS = 60_000L

    private class Plug(val at: Long?)

    @Volatile
    private var plug: Plug? = null
    private var inAccessoryMode = false
    private var retryMs = RETRY_AFTER_MS
    private val main = Handler(Looper.getMainLooper())

    private val plugs = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val configured = intent.getBooleanExtra("configured", false)
            val accessory = intent.getBooleanExtra("accessory", false)
            val plugged = configured && !accessory
            val wasPlugged = plug != null
            if (!plugged) plug = null
            if (plugged && !wasPlugged) {
                plug = Plug(if (isInitialStickyBroadcast) null else SystemClock.elapsedRealtime())
                ThreadHelper.runOnNewThread(::tellLaptopsPlugged)
            }
            followAccessory(context.applicationContext, configured && accessory)
        }
    }

    private fun followAccessory(context: Context, present: Boolean) {
        if (present == inAccessoryMode) return
        inAccessoryMode = present
        main.removeCallbacksAndMessages(null)
        retryMs = RETRY_AFTER_MS
        if (present) retryLater(context)
    }

    private fun retryLater(context: Context) {
        main.postDelayed({
            ThreadHelper.runOnNewThread {
                if (runCatching { Core.laptops().none(Laptop::onCable) }.getOrDefault(true)) reopen(context)
            }
            retryMs = (retryMs * 2).coerceAtMost(RETRY_LONGEST_MS)
            retryLater(context)
        }, retryMs)
    }

    fun watchPlugs(context: Context) {
        ContextCompat.registerReceiver(context, plugs, IntentFilter(USB_STATE), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    @Synchronized
    @WorkerThread
    fun open(context: Context, accessory: UsbAccessory) {
        val usb = context.getSystemService<UsbManager>() ?: return
        repeat(OPEN_TRIES) { attempt ->
            if (Core.laptops().any(Laptop::onCable)) return
            if (attempt > 0) {
                if (usb.accessoryList?.contains(accessory) != true) return
                Thread.sleep(RETRY_AFTER_MS)
            }
            if (link(usb, accessory)) return
        }
    }

    private fun link(usb: UsbManager, accessory: UsbAccessory): Boolean {
        val descriptor = usb.openAccessory(accessory)
        if (descriptor == null) {
            Log.w(TAG, "the accessory would not open")
            return false
        }
        val fd = descriptor.detachFd()
        return try {
            val laptop = Core.handOver(listOf(fd), "openCable", "fd" to fd, "laptop" to accessory.serial.orEmpty())
            Log.i(TAG, "linked to $laptop by the cable")
            true
        } catch (refused: LinkRefused) {
            Log.w(TAG, "the cable link failed: ${refused.message}")
            false
        } catch (failure: RuntimeException) {
            Log.w(TAG, "the cable link failed: ${failure.javaClass.name}")
            false
        }
    }

    @WorkerThread
    fun reopen(context: Context) {
        val usb = context.getSystemService<UsbManager>() ?: return
        val accessory = usb.accessoryList?.firstOrNull(::isOurs) ?: return
        if (usb.hasPermission(accessory)) open(context, accessory)
    }

    fun isOurs(accessory: UsbAccessory) = accessory.manufacturer == MANUFACTURER && accessory.model == MODEL

    @WorkerThread
    private fun tellLaptopsPlugged() {
        runCatching { Core.laptops() }.getOrDefault(emptyList()).filter(Laptop::linked).forEach(::tellPlugged)
    }

    @WorkerThread
    fun tellPlugged(laptop: Laptop) {
        val plug = plug ?: return
        val packet = NetworkPacket(PLUGGED)
        if (plug.at == null) packet["earlier"] = true else packet["ago"] = SystemClock.elapsedRealtime() - plug.at
        Core.tell(laptop.key, packet)
    }
}

class CableActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val accessory = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
        BackgroundService.Start(this)
        if (accessory != null && Cable.isOurs(accessory)) {
            val app = applicationContext
            ThreadHelper.runOnNewThread {
                Reach.start(app)
                Cable.open(app, accessory)
            }
        }
        finish()
    }
}
