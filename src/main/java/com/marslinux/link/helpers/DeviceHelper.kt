package com.marslinux.link.helpers

import android.content.res.Configuration
import android.content.res.Resources

object DeviceHelper {
    const val PROTOCOL_VERSION = 8

    val isTv: Boolean by lazy {
        val uiMode = Resources.getSystem().configuration.uiMode
        (uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
    }
}
