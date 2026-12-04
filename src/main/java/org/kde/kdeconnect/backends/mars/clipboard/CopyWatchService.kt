package org.kde.kdeconnect.backends.mars.clipboard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.PixelFormat
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.getSystemService
import org.kde.kdeconnect.BackgroundService

class CopyWatchService : AccessibilityService() {
    private lateinit var signals: CopySignals
    private var signalsLocales: LocaleList? = null
    private var selection: Selection? = null
    private var lastCopyAt = 0L
    private val echo = CopyEcho()
    private var peeking: View? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        readSignals()
        ClipSync.onWantedChange(this::listenWhileWanted)
        listenWhileWanted()
        BackgroundService.instance?.updateForegroundNotification()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.locales != signalsLocales) readSignals()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stopWatching()
        BackgroundService.instance?.updateForegroundNotification()
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!ClipSync.wanted) {
            selection = null
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            val text = event.text.firstOrNull()
            selection = CopySignals.select(selection, text, event.fromIndex, event.toIndex, event.packageName?.toString(), event.isPassword, now)
            return
        }
        if (ClipSync.justSetHere()) return
        val seen = seen(event) ?: return
        if (!signals.isCopy(seen) || echo.swallows(seen, now)) return
        if (now - lastCopyAt < SAME_COPY_MS) {
            echo.repeatSeen(seen)
            return
        }
        lastCopyAt = now
        echo.copySeen(seen)
        Log.d(TAG, "a copy, seen as ${seen.happened}")
        decide(seen, settled = false)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        stopWatching()
        super.onDestroy()
    }

    private fun decide(seen: Seen, settled: Boolean) {
        if (!ClipSync.wanted) return
        val now = SystemClock.elapsedRealtime()
        val selected = CopySignals.copiedSelection(selection, now, seen)
        if (selected != null) {
            selection = null
            echo.handled(now)
            ClipSync.copiedHere(this, Clip.Text(selected))
            return
        }
        if (!settled && CopySignals.mayCollapse(selection, seen)) {
            main.postDelayed({ decide(seen, settled = true) }, COLLAPSE_WAIT_MS)
            return
        }
        selection = null
        echo.handled(now)
        peek()
    }

    private fun listenWhileWanted() {
        val info = serviceInfo ?: return
        val types = if (ClipSync.wanted) COPY_EVENTS else NO_EVENTS
        if (info.eventTypes == types) return
        info.eventTypes = types
        serviceInfo = info
        if (types == NO_EVENTS) {
            selection = null
            unpeek()
        }
    }

    private fun stopWatching() {
        ClipSync.onWantedChange(null)
        main.removeCallbacksAndMessages(null)
        unpeek()
    }

    private fun seen(event: AccessibilityEvent): Seen? {
        val happened = when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> Happened.Clicked
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> Happened.WindowShown
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> Happened.Announced
            else -> return null
        }
        val words = event.text.map(CharSequence::toString) + listOfNotNull(event.contentDescription?.toString())
        return Seen(happened, event.packageName?.toString(), event.className?.toString(), words)
    }

    private fun peek() {
        if (peeking != null || !ClipSync.wanted) return
        val windows = getSystemService<WindowManager>() ?: return
        val view = object : View(this) {
            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                if (!hasWindowFocus) return
                val clip = try {
                    DeviceClip.read(context)
                } finally {
                    unpeek()
                }
                ClipSync.copiedHere(context, clip)
            }
        }
        val layout = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            PixelFormat.TRANSPARENT,
        )
        runCatching { windows.addView(view, layout) }.onFailure {
            Log.w(TAG, "couldn't look at the clipboard: ${it.javaClass.name}")
            return
        }
        peeking = view
        main.postDelayed({ if (peeking === view) unpeek() }, PEEK_MS)
    }

    private fun unpeek() {
        val view = peeking ?: return
        peeking = null
        runCatching { getSystemService<WindowManager>()?.removeView(view) }
    }

    private fun readSignals() {
        val framework = Resources.getSystem()
        val systemUi = runCatching { packageManager.getResourcesForApplication(CopySignals.SYSTEM_UI) }.getOrNull()
        signals = CopySignals(
            copyWords = listOf(framework.getString(android.R.string.copy)),
            copiedPhrases = listOfNotNull(named(framework, FRAMEWORK_COPIED, FRAMEWORK)),
            systemCopiedWords = systemUi?.let { resources -> SYSTEM_UI_COPIED.mapNotNull { named(resources, it, CopySignals.SYSTEM_UI) } }.orEmpty(),
            ownApp = packageName,
        )
        signalsLocales = resources.configuration.locales
    }

    private fun named(resources: Resources, name: String, owner: String): String? {
        val id = resources.getIdentifier(name, "string", owner)
        return if (id == 0) null else runCatching { resources.getString(id) }.getOrNull()
    }

    private companion object {
        const val TAG = "MarsLink/CopyWatch"
        const val SAME_COPY_MS = 600L
        const val COLLAPSE_WAIT_MS = 300L
        const val PEEK_MS = 500L
        const val NO_EVENTS = 0
        const val COPY_EVENTS = AccessibilityEvent.TYPE_VIEW_CLICKED or
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
        const val FRAMEWORK = "android"
        const val FRAMEWORK_COPIED = "text_copied"
        val SYSTEM_UI_COPIED = listOf("clipboard_copied_toast", "clipboard_overlay_text_copied")
    }
}
