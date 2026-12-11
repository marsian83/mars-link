package com.marslinux.link.backends.mars

import android.net.Uri

sealed interface Shared {
    data class FileList(val uris: List<Uri>) : Shared

    data class WebLink(val url: String) : Shared

    data class Text(val text: String) : Shared
}
