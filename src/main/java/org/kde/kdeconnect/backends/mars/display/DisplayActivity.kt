package org.kde.kdeconnect.backends.mars.display

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import org.kde.kdeconnect_tp.R

class DisplayActivity : Activity(), SurfaceHolder.Callback, Decoder.Events {
    @Volatile
    var laptop = ""
        private set

    private val main = Handler(Looper.getMainLooper())
    private val giveUp = Runnable { leave() }
    private lateinit var surface: DisplaySurface
    private lateinit var reconnecting: TextView
    private var decoder: Decoder? = null
    private var leaving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent.getStringExtra(DisplayRequests.EXTRA_LAPTOP)
        if (key == null) {
            finish()
            return
        }
        laptop = key
        surface = DisplaySurface(this) { body -> DisplayPackets.send(laptop, DisplayPackets.INPUT, body) }
        surface.holder.addCallback(this)
        reconnecting = reconnectingLabel()
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(reconnecting, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { bottomMargin = dp(LABEL_MARGIN_DP) })
        })
        fillScreen()
        DisplayRequests.opened(this)
        linkChanged(DisplayRequests.linked(laptop))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val key = intent.getStringExtra(DisplayRequests.EXTRA_LAPTOP) ?: return
        if (key != laptop) {
            DisplayPackets.send(laptop, DisplayPackets.ENDED)
            laptop = key
        }
        DisplayRequests.opened(this)
        restart()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        leave()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) leave()
    }

    override fun onDestroy() {
        main.removeCallbacks(giveUp)
        if (::surface.isInitialized) surface.input.stop()
        closeDecoder()
        DisplayRequests.closed(this)
        super.onDestroy()
    }

    fun restart() {
        linkChanged(DisplayRequests.linked(laptop))
        decoder?.askAgain()
    }

    fun linkChanged(linked: Boolean) {
        if (linked) {
            main.removeCallbacks(giveUp)
            reconnecting.visibility = View.GONE
        } else if (reconnecting.visibility != View.VISIBLE) {
            reconnecting.visibility = View.VISIBLE
            main.postDelayed(giveUp, RECONNECT_GRACE_MS)
        }
    }

    fun closeByLaptop() {
        leaving = true
        finish()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        closeDecoder()
        decoder = Decoder(holder.surface, this).also {
            FrameReader.attach(it)
            it.start()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) = closeDecoder()

    override fun shown(stream: Long, frame: Long) = DisplayPackets.ack(laptop, stream, frame)

    override fun wantPicture() = DisplayPackets.send(laptop, DisplayPackets.READY)

    private fun leave() {
        if (leaving) return
        leaving = true
        DisplayPackets.send(laptop, DisplayPackets.ENDED)
        finish()
    }

    private fun closeDecoder() {
        val closing = decoder ?: return
        decoder = null
        FrameReader.detach(closing)
        closing.release()
    }

    private fun fillScreen() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        hideBars()
    }

    private fun hideBars() {
        window.insetsController?.let { controller ->
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsets.Type.systemBars())
        }
    }

    private fun reconnectingLabel() = TextView(this).apply {
        setText(R.string.mars_display_reconnecting)
        setTextColor(Color.argb(LABEL_TEXT_ALPHA, 255, 255, 255))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_TEXT_SP)
        setPadding(dp(LABEL_PAD_X_DP), dp(LABEL_PAD_Y_DP), dp(LABEL_PAD_X_DP), dp(LABEL_PAD_Y_DP))
        background = GradientDrawable().apply {
            setColor(Color.argb(LABEL_BACK_ALPHA, 0, 0, 0))
            cornerRadius = dp(LABEL_RADIUS_DP).toFloat()
        }
        visibility = View.GONE
    }

    private fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        const val RECONNECT_GRACE_MS = 30_000L
        const val LABEL_MARGIN_DP = 24
        const val LABEL_PAD_X_DP = 14
        const val LABEL_PAD_Y_DP = 6
        const val LABEL_RADIUS_DP = 16
        const val LABEL_TEXT_SP = 13f
        const val LABEL_TEXT_ALPHA = 204
        const val LABEL_BACK_ALPHA = 140
    }
}
