/*
 * SPDX-FileCopyrightText: 2025 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.marslinux.link.helpers

import android.os.Looper
import android.util.Log
import com.marslinux.link.BuildConfig
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

object ThreadHelper {

    private val executor: ExecutorService = Executors.newCachedThreadPool()

    fun runOnNewThread(command: Runnable) = executor.execute {
        try {
            command.run()
        } catch (failure: Exception) {
            Log.e("ThreadHelper", "a background task failed: ${failure.javaClass.name} at ${failure.stackTrace.firstOrNull()}")
        }
    }

    fun assertMainThread() {
        if (BuildConfig.DEBUG) {
            if (Thread.currentThread() == Looper.getMainLooper().thread) {
                Log.w("ThreadHelper", "This function must be called from the Main thread.", Exception("assertMainThread"))
            }
        }
    }

    fun assertNotMainThread() {
        if (BuildConfig.DEBUG) {
            if (Thread.currentThread() != Looper.getMainLooper().thread) {
                Log.w("ThreadHelper", "This function must NOT be called from the Main thread.", Exception("assertNotMainThread"))
            }
        }
    }
}
