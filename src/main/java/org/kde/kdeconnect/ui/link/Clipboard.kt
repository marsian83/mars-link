package org.kde.kdeconnect.ui.link

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.getSystemService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.backends.mars.Laptop
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.clipboard.ClipboardPlugin
import org.kde.kdeconnect_tp.R

sealed interface Clip {
    data object Empty : Clip
    data object Hidden : Clip
    data class Text(val text: String) : Clip
}

object Clipboard {
    fun read(context: Context): Clip {
        val clip = context.getSystemService<ClipboardManager>()?.primaryClip ?: return Clip.Empty
        if (clip.itemCount == 0) return Clip.Empty
        val text = clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
        if (text.isEmpty()) return Clip.Empty
        val sensitive = clip.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        return if (sensitive) Clip.Hidden else Clip.Text(text)
    }

    fun send(context: Context, laptop: Laptop) {
        val clip = read(context)
        val device = KdeConnect.getInstance().getDevice(laptop.key)
        val plugin = device?.getPlugin<ClipboardPlugin>()
        val message = when {
            clip == Clip.Empty -> context.getString(R.string.link_clipboard_nothing)
            clip !is Clip.Text -> context.getString(R.string.link_clipboard_kept)
            plugin != null -> {
                plugin.propagateClipboard(clip.text)
                context.getString(R.string.link_clipboard_sent, laptop.name)
            }
            device != null && !device.isPluginEnabled(Plugin.getPluginKey(ClipboardPlugin::class.java)) ->
                context.getString(R.string.link_clipboard_off, laptop.name)
            else -> context.getString(R.string.link_unreachable, laptop.name)
        }
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
    }
}

class SendClipboardActivity : ComponentActivity() {
    private var sent = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BackgroundService.Start(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || sent) return
        sent = true
        val app = applicationContext
        lifecycleScope.launch {
            val laptops = withContext(Dispatchers.IO) { runCatching { Laptops.now(app) }.getOrDefault(emptyList()) }
            val target = Laptops.target(app, laptops)
            if (target == null) {
                startActivity(Intent(app, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                Clipboard.send(this@SendClipboardActivity, target)
            }
            finish()
        }
    }
}
