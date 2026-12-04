package org.kde.kdeconnect.backends.mars

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentResolver
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.annotation.WorkerThread
import androidx.core.content.IntentCompat
import androidx.core.content.pm.ShortcutManagerCompat
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect_tp.R

class SendToLaptopActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shared = shared(intent)
        if (shared == null) {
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
                target != null -> deliverAndFinish(target, shared)
                laptops.isEmpty() -> runOnUiThread {
                    Toast.makeText(this, R.string.mars_none_paired, Toast.LENGTH_SHORT).show()
                    finish()
                }
                else -> runOnUiThread { pick(linked.ifEmpty { laptops }, shared) }
            }
        }
    }

    private fun pick(laptops: List<Laptop>, shared: Shared) {
        AlertDialog.Builder(this, dialogTheme())
            .setTitle(R.string.mars_pick_laptop)
            .setItems(laptops.map(Laptop::name).toTypedArray()) { _, which ->
                ThreadHelper.runOnNewThread { deliverAndFinish(laptops[which].key, shared) }
            }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun dialogTheme(): Int {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return if (night) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    }

    @WorkerThread
    private fun deliverAndFinish(laptop: String, shared: Shared) {
        try {
            when (shared) {
                is Shared.FileList -> Files.sendNow(applicationContext, laptop, shared.uris)
                is Shared.WebLink -> report(laptop, R.string.mars_link_opened_on) { OpenLink.openOn(laptop, shared.url) }
                is Shared.Text -> report(laptop, R.string.mars_text_copied_to) { LaptopClipboard.copyTo(laptop, shared.text) }
            }
        } finally {
            runOnUiThread { finish() }
        }
    }

    @WorkerThread
    private fun report(laptop: String, @StringRes done: Int, send: () -> Boolean) {
        val sent = runCatching(send).getOrDefault(false)
        val words = getString(if (sent) done else R.string.mars_not_linked, Core.laptopName(laptop))
        runOnUiThread { Toast.makeText(applicationContext, words, Toast.LENGTH_SHORT).show() }
    }

    private fun shared(intent: Intent): Shared? {
        val files = sharedFiles(intent)
        if (files.isNotEmpty()) return Shared.FileList(files)
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf(String::isNotBlank) ?: return null
        return OpenLink.webLinkIn(text)?.let(Shared::WebLink) ?: Shared.Text(text)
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
        const val EXTRA_LAPTOP = "com.marslinux.link.LAPTOP"
    }
}
