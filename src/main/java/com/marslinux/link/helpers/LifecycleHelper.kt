/*
 * SPDX-FileCopyrightText: 2020 Erik Duisters <e.duisters1@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link.helpers

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

object LifecycleHelper {
    private var cameForward: () -> Unit = {}

    fun initializeObserver(onForeground: () -> Unit) {
        cameForward = onForeground
        ProcessLifecycleOwner.get().lifecycle.addObserver(foregroundTracker)
    }

    val isInForeground: Boolean
        get() = foregroundTracker.isInForeground

    private val foregroundTracker = object : DefaultLifecycleObserver {
        var isInForeground: Boolean = false
            private set

        override fun onStart(owner: LifecycleOwner) {
            this.isInForeground = true
            cameForward()
        }

        override fun onStop(owner: LifecycleOwner) {
            this.isInForeground = false
        }
    }
}
