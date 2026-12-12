package com.marslinux.link.backends.mars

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
import com.marslinux.link.BackgroundService
import com.marslinux.link.backends.mars.clipboard.ClipPackets
import com.marslinux.link.backends.mars.clipboard.ClipSync
import com.marslinux.link.helpers.ThreadHelper
import com.marslinux.link.R

class SendToLaptopActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shared = shared(intent)
        if (shared == null) {
            Toast.makeText(this, R.string.mars_nothing_to_send, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        BackgroundService.start(this)
        val chosen = intent.getStringExtra(EXTRA_LAPTOP)
            ?: ShareTargets.laptopOf(intent.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID))
        ThreadHelper.runOnNewThread {
            val laptops = runCatching { Core.laptops() }.getOrDefault(emptyList())
            val linked = laptops.filter(Laptop::linked)
            val candidates = linked.ifEmpty { laptops }
            val chosenLaptop = chosen?.let { key -> laptops.firstOrNull { it.key == key } }
            val preview = preview(shared)
            runOnUiThread {
                when {
                    laptops.isEmpty() -> {
                        Toast.makeText(this, R.string.mars_none_paired, Toast.LENGTH_SHORT).show()
                        finish()
                    }
                    chosenLaptop != null -> confirm(chosenLaptop, candidates, shared, preview)
                    candidates.size == 1 -> confirm(candidates.first(), candidates, shared, preview)
                    else -> choose(candidates, shared, preview)
                }
            }
        }
    }

    private fun confirm(laptop: Laptop, others: List<Laptop>, shared: Shared, preview: String) {
        if (isFinishing || isDestroyed) return
        val dialog = AlertDialog.Builder(this, dialogTheme())
            .setTitle(getString(R.string.mars_send_to, laptop.name))
            .setMessage(preview)
            .setPositiveButton(R.string.mars_send) { _, _ ->
                ThreadHelper.runOnNewThread { deliverAndFinish(laptop.key, shared) }
            }
            .setNegativeButton(R.string.mars_cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
        if (others.size > 1) {
            dialog.setNeutralButton(R.string.mars_change_laptop) { _, _ -> choose(others, shared, preview) }
        }
        dialog.show().window?.decorView?.filterTouchesWhenObscured = true
    }

    private fun choose(laptops: List<Laptop>, shared: Shared, preview: String) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this, dialogTheme())
            .setTitle(R.string.mars_pick_laptop)
            .setItems(laptops.map(Laptop::name).toTypedArray()) { _, which ->
                confirm(laptops[which], laptops, shared, preview)
            }
            .setOnCancelListener { finish() }
            .show()
            .window?.decorView?.filterTouchesWhenObscured = true
    }

    @WorkerThread
    private fun preview(shared: Shared): String = displayable(
        when (shared) {
            is Shared.FileList -> filesPreview(shared.uris)
            is Shared.WebLink -> shared.url
            is Shared.Text -> shared.text
        }
    )

    @WorkerThread
    private fun filesPreview(uris: List<Uri>): String {
        val (names, mimes) = Files.describe(applicationContext, uris)
        names.singleOrNull()?.let { return it }
        val shown = names.take(MAX_NAMES_SHOWN)
        val more = names.size - shown.size
        return buildList {
            add(FileTransfers.what(applicationContext, names, mimes))
            addAll(shown)
            if (more > 0) add(resources.getQuantityString(R.plurals.mars_and_more, more, more))
        }.joinToString("\n")
    }

    private fun displayable(text: String): String {
        val visible = text.filter { it == '\n' || (it.category != CharCategory.CONTROL && it.category != CharCategory.FORMAT) }
        if (visible.length <= PREVIEW_CHARS) return visible
        return visible.take(PREVIEW_CHARS).trimEnd() + "\n" + resources.getQuantityString(R.plurals.mars_more_chars, visible.length - PREVIEW_CHARS, visible.length - PREVIEW_CHARS)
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
                is Shared.Text -> sendText(laptop, shared.text)
            }
        } finally {
            runOnUiThread { finish() }
        }
    }

    @WorkerThread
    private fun sendText(laptop: String, text: String) {
        if (ClipSync.speaks(laptop)) {
            report(laptop, R.string.mars_text_copied_to) { Core.tell(laptop, ClipPackets.copy(text, System.currentTimeMillis())) }
            return
        }
        val linked = runCatching { Core.laptops() }.getOrDefault(emptyList()).any { it.key == laptop && it.linked }
        say(laptop, if (linked) R.string.mars_cant_take_copies else R.string.mars_not_linked)
    }

    @WorkerThread
    private fun report(laptop: String, @StringRes done: Int, send: () -> Boolean) {
        val sent = runCatching(send).getOrDefault(false)
        say(laptop, if (sent) done else R.string.mars_not_linked)
    }

    @WorkerThread
    private fun say(laptop: String, @StringRes words: Int) {
        val said = getString(words, Core.laptopName(laptop))
        runOnUiThread { Toast.makeText(applicationContext, said, Toast.LENGTH_SHORT).show() }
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
        private const val PREVIEW_CHARS = 4000
        private const val MAX_NAMES_SHOWN = 20
    }
}
