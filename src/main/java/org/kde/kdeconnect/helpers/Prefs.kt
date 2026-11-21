package org.kde.kdeconnect.helpers

import android.content.Context
import android.content.SharedPreferences

fun Context.defaultPreferences(): SharedPreferences =
    getSharedPreferences("${packageName}_preferences", Context.MODE_PRIVATE)
