package com.marslinux.link.ui.link

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.marslinux.link.BackgroundService
import com.marslinux.link.backends.mars.Laptop
import com.marslinux.link.backends.mars.clipboard.Clip
import com.marslinux.link.backends.mars.clipboard.ClipSync
import com.marslinux.link.backends.mars.clipboard.DeviceClip
import com.marslinux.link.R

object Clipboard {
    suspend fun send(context: Context, laptop: Laptop, clip: Clip) {
        val app = context.applicationContext
        val sent = clip !is Clip.Empty && clip !is Clip.Hidden &&
            withContext(Dispatchers.IO) { runCatching { ClipSync.sendNow(app, laptop.key, clip) }.getOrDefault(false) }
        val message = when {
            sent -> app.getString(R.string.link_clipboard_sent, laptop.name)
            clip == Clip.Empty -> app.getString(R.string.link_clipboard_nothing)
            clip == Clip.Hidden -> app.getString(R.string.link_clipboard_kept)
            laptop.linked && !ClipSync.speaks(laptop.key) -> app.getString(R.string.mars_cant_take_copies, laptop.name)
            else -> app.getString(R.string.link_unreachable, laptop.name)
        }
        Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
    }
}

class SendClipboardActivity : ComponentActivity() {
    private var sent = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BackgroundService.start(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || sent) return
        sent = true
        val app = applicationContext
        val clip = DeviceClip.read(this)
        lifecycleScope.launch {
            val laptops = withContext(Dispatchers.IO) { runCatching { Laptops.now(app) }.getOrDefault(emptyList()) }
            val target = Laptops.target(app, laptops)
            if (target == null) {
                startActivity(Intent(app, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                Clipboard.send(app, target, clip)
            }
            finish()
        }
    }
}
