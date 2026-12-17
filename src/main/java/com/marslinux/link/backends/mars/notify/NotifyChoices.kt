package com.marslinux.link.backends.mars.notify

import android.content.Context
import androidx.core.content.edit
import org.json.JSONObject

data class PostingApp(val packageName: String, val label: String, val on: Boolean)

object NotifyChoices {
    private const val PREFERENCES = "mars_notify"
    private const val ON = "on"
    private const val APPS = "apps"
    private const val APP_PREFIX = "app:"
    private const val OPENS_PREFIX = "opens:"
    private const val MOST_APPS = 300

    private var known: JSONObject? = null

    fun on(context: Context): Boolean = preferences(context).getBoolean(ON, true)

    fun setOn(context: Context, on: Boolean) = preferences(context).edit { putBoolean(ON, on) }

    fun appOn(context: Context, app: String): Boolean =
        preferences(context).getBoolean(APP_PREFIX + app, NotifyRules.onByDefault(app))

    fun setAppOn(context: Context, app: String, on: Boolean) =
        preferences(context).edit { putBoolean(APP_PREFIX + app, on) }

    fun opensFrom(context: Context, laptop: String): Boolean =
        preferences(context).getBoolean(OPENS_PREFIX + laptop, false)

    fun setOpensFrom(context: Context, laptop: String, on: Boolean) =
        preferences(context).edit { if (on) putBoolean(OPENS_PREFIX + laptop, true) else remove(OPENS_PREFIX + laptop) }

    fun opensFromAny(context: Context): Boolean =
        preferences(context).all.any { (name, on) -> name.startsWith(OPENS_PREFIX) && on == true }

    fun apps(context: Context): List<PostingApp> {
        val seen = seen(context)
        return seen.keys().asSequence()
            .map { PostingApp(it, seen.getString(it), appOn(context, it)) }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    @Synchronized
    fun saw(context: Context, app: String, label: String) {
        val seen = known ?: seen(context).also { known = it }
        if (seen.optString(app) == label) return
        if (!seen.has(app) && seen.length() >= MOST_APPS) return
        seen.put(app, label)
        preferences(context).edit { putString(APPS, seen.toString()) }
    }

    private fun seen(context: Context): JSONObject =
        runCatching { JSONObject(preferences(context).getString(APPS, null) ?: "{}") }.getOrElse { JSONObject() }

    private fun preferences(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
