package org.kde.kdeconnect.backends.mars

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentResolver
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.IntentCompat
import androidx.core.content.pm.ShortcutManagerCompat
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect_tp.R

class SendToLaptopActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = sharedFiles(intent)
        if (uris.isEmpty()) {
            Toast.makeText(this, R.string.mars_nothing_to_send, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        BackgroundService.Start(this)
        val chosen = intent.getStringExtra(EXTRA_LAPTOP)
            ?: ShareTargets.laptopOf(intent.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID))
        ThreadHelper.runOnNewThread {
            val laptops = runCatching { Core.laptops() }.getOrDefault(emptyList())
            val linked = laptops.filter(Laptop::linked)
            val target = chosen ?: (linked.singleOrNull() ?: laptops.singleOrNull())?.key
            when {
                target != null -> sendAndFinish(target, uris)
                laptops.isEmpty() -> runOnUiThread {
                    Toast.makeText(this, R.string.mars_none_paired, Toast.LENGTH_SHORT).show()
                    finish()
                }
                else -> runOnUiThread { pick(linked.ifEmpty { laptops }, uris) }
            }
        }
    }

    private fun pick(laptops: List<Laptop>, uris: List<Uri>) {
        AlertDialog.Builder(this, dialogTheme())
            .setTitle(R.string.mars_pick_laptop)
            .setItems(laptops.map(Laptop::name).toTypedArray()) { _, which ->
                ThreadHelper.runOnNewThread { sendAndFinish(laptops[which].key, uris) }
            }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun dialogTheme(): Int {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return if (night) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    }

    private fun sendAndFinish(laptop: String, uris: List<Uri>) {
        try {
            Files.sendNow(applicationContext, laptop, uris)
        } finally {
            runOnUiThread { finish() }
        }
    }

    private fun sharedFiles(intent: Intent): List<Uri> {
        val shared = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        return shared.filter(::sendable)
    }

    private fun sendable(uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        val authority = uri.authority?.substringAfterLast('@') ?: return false
        val owner = runCatching { packageManager.resolveContentProvider(authority, 0)?.packageName }.getOrNull()
        return owner != packageName && !authority.startsWith(packageName)
    }

    companion object {
        const val EXTRA_LAPTOP = "dev.marsian.link.LAPTOP"
    }
}
