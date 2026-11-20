package org.kde.kdeconnect.ui.link

import android.content.Context
import android.provider.Settings
import android.os.Build
import androidx.annotation.WorkerThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.backends.mars.Core
import org.kde.kdeconnect.backends.mars.Laptop
import org.kde.kdeconnect.backends.mars.Reach
import org.kde.kdeconnect.helpers.TrustedDevices
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory

object Laptops {
    private const val PREFS = "mars-link-app"
    private const val TARGET = "target"
    private const val PAIRED_AT = "pairedAt:"

    @WorkerThread
    fun now(context: Context): List<Laptop> {
        Reach.start(context.applicationContext)
        return Core.laptops()
    }

    fun changes(context: Context): Flow<List<Laptop>> = callbackFlow {
        val listener = Core.NoticeListener { notice ->
            if (notice.optString("kind") == "devicesChanged") trySend(Unit)
        }
        Reach.start(context.applicationContext)
        Core.listen(listener)
        trySend(Unit)
        awaitClose { Core.stopListening(listener) }
    }.conflate().mapNotNull { runCatching { now(context) }.getOrNull() }.flowOn(Dispatchers.IO)

    fun target(context: Context, laptops: List<Laptop>): Laptop? {
        val chosen = prefs(context).getString(TARGET, null)
        return laptops.firstOrNull { it.key == chosen } ?: laptops.firstOrNull(Laptop::linked) ?: laptops.firstOrNull()
    }

    fun choose(context: Context, laptop: Laptop) = prefs(context).edit { putString(TARGET, laptop.key) }

    fun rememberPaired(context: Context, key: String) =
        prefs(context).edit { putLong(PAIRED_AT + key, System.currentTimeMillis()) }

    fun pairedAt(context: Context, key: String): Long? =
        prefs(context).getLong(PAIRED_AT + key, 0L).takeIf { it > 0L }

    fun forget(context: Context, key: String) = prefs(context).edit { remove(PAIRED_AT + key) }

    fun can(context: Context, key: String, plugin: Class<out Plugin>): Boolean {
        val pluginKey = Plugin.getPluginKey(plugin)
        KdeConnect.getInstance().getDevice(key)?.let { return it.isPluginEnabled(pluginKey) }
        val byDefault = PluginFactory.getPluginInfo(pluginKey).isEnabledByDefault
        return TrustedDevices.getDeviceSettings(context, key).getBoolean(pluginKey, byDefault)
    }

    fun allow(context: Context, key: String, plugin: Class<out Plugin>, allowed: Boolean) {
        val pluginKey = Plugin.getPluginKey(plugin)
        val device = KdeConnect.getInstance().getDevice(key)
        if (device != null) {
            device.setPluginEnabled(pluginKey, allowed)
        } else {
            TrustedDevices.getDeviceSettings(context, key).edit { putBoolean(pluginKey, allowed) }
        }
    }

    fun thisDevice(context: Context): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

@Composable
fun rememberLaptops(): List<Laptop>? {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var laptops by remember { mutableStateOf<List<Laptop>?>(null) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            Laptops.changes(context).collect { laptops = it }
        }
    }
    return laptops
}
