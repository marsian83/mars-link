package org.kde.kdeconnect.backends.mars

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.kde.kdeconnect_tp.R

object ShareTargets {
    private const val TAG = "MarsLink/Share"
    private const val PREFIX = "send:"
    const val CATEGORY = "com.marslinux.link.category.SEND_TO_LAPTOP"

    @Volatile
    private var published: Map<String, String>? = null

    fun laptopOf(shortcut: String?): String? = shortcut?.removePrefix(PREFIX)?.takeIf { shortcut.startsWith(PREFIX) }

    fun update(context: Context, laptops: List<Laptop>) {
        val wanted = laptops.associate { it.key to it.name }
        if (wanted == published) return
        published = wanted
        runCatching {
            val stale = ShortcutManagerCompat.getDynamicShortcuts(context)
                .map { it.id }
                .filter { it.startsWith(PREFIX) && laptopOf(it) !in wanted }
            if (stale.isNotEmpty()) ShortcutManagerCompat.removeLongLivedShortcuts(context, stale)
            laptops.forEach { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut(context, it)) }
        }.onFailure { Log.w(TAG, "the share sheet's laptops were not updated", it) }
    }

    private fun shortcut(context: Context, laptop: Laptop): ShortcutInfoCompat {
        val open = Intent(context, SendToLaptopActivity::class.java)
            .setAction(Intent.ACTION_DEFAULT)
            .putExtra(SendToLaptopActivity.EXTRA_LAPTOP, laptop.key)
        return ShortcutInfoCompat.Builder(context, PREFIX + laptop.key)
            .setShortLabel(laptop.name)
            .setLongLabel(context.getString(R.string.mars_send_to, laptop.name))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_device_laptop_shortcut))
            .setIntent(open)
            .setCategories(setOf(CATEGORY))
            .setLongLived(true)
            .build()
    }
}
