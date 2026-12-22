package com.marslinux.link.backends.mars.call

import android.content.Context
import androidx.core.content.edit

object DialerHabits {
    private const val PREFERENCES = "mars_dialers"
    private const val STARTS_AT_PICKUP = "starts_at_pickup"

    fun isStartingAtPickup(context: Context, dialer: String): Boolean = dialer in startingAtPickup(context)

    fun learnStartingAtPickup(context: Context, dialer: String) {
        val known = startingAtPickup(context)
        if (dialer in known) return
        preferences(context).edit { putStringSet(STARTS_AT_PICKUP, known + dialer) }
    }

    private fun startingAtPickup(context: Context): Set<String> =
        preferences(context).getStringSet(STARTS_AT_PICKUP, null).orEmpty()

    private fun preferences(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
