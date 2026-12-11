/*
 SPDX-FileCopyrightText: 2021 Art Pinch <leonardo906@mail.ru>
 Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link.plugins.mpris

interface VolumeKeyListener {
    fun onVolumeUp()
    fun onVolumeDown()
}
