/*
 * SPDX-FileCopyrightText: 2026 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link.helpers

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

object JsonHelper {
    @OptIn(ExperimentalSerializationApi::class)
    val json = Json {
        ignoreUnknownKeys = true // when unserializing, do not throw if the JSON has more fields than the @Serializable class
        encodeDefaults = true // when serializing, write fields that contain their default values
        maxNestingDepth = 64 // when unserializing, don't try to decode infinitely deep packets
    }
}
