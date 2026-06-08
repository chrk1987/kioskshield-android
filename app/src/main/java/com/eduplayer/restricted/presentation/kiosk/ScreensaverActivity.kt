package com.android.kiosk.presentation.kiosk

import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.android.kiosk.R

class ScreensaverActivity : AppCompatActivity() {

    private lateinit var prefs: KioskSettingsPrefs

    private var driftSet: AnimatorSet? = null
    private var ambientAnim: ValueAnimator? = null
    private var hintAnim: ObjectAnimator? = null

    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = KioskSettingsPrefs(this)

        // Keep screen on; also wake and show over lock screen so the screensaver
        // appears even when Samsung's native Dream fired and turned the screen off.
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
        )
        setContentView(R.layout.activity_screensaver)

        // True full-screen — hide status bar and nav bar
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val root     = findViewById<FrameLayout>(R.id.ss_root)
        val content  = findViewById<LinearLayout>(R.id.ss_content)
        val tvDevice  = findViewById<TextView>(R.id.tv_ss_device)
        val tvMessage = findViewById<TextView>(R.id.tv_ss_message)
        val tvAmPm    = findViewById<TextView>(R.id.tv_ss_ampm)
        val tvHint    = findViewById<TextView>(R.id.tv_ss_hint)

        // Device name
        tvDevice.text = prefs.deviceName.ifEmpty { android.os.Build.MODEL }

        // Custom message — only visible in style 1
        if (prefs.screensaverStyle == 1) {
            val msg = prefs.screensaverMessage.trim()
            if (msg.isNotEmpty()) {
                tvMessage.text = msg
                tvMessage.visibility = View.VISIBLE
            }
        }

        // Hide AM/PM text view when device is in 24-hour format
        tvAmPm.visibility = if (DateFormat.is24HourFormat(this)) View.GONE else View.VISIBLE

        // Dismiss on any touch
        root.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                dismissScreensaver()
                true
            } else false
        }

        // Gently pulse the hint text
        startHintPulse(tvHint)

        // Ambient colour cycling for style 2
        if (prefs.screensaverStyle == 2) startAmbient(root)

        // Start drift after the content view has been measured and laid out
        content.viewTreeObserver.addOnGlobalLayoutListener(
            object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    content.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    startDrift(root, content)
                }
            }
        )
    }

    // ─────────────────────────────────────────────────────────────
    // Drift — slowly moves the clock block around the screen
    // ─────────────────────────────────────────────────────────────

    private fun startDrift(parent: View, content: View) {
        val safeW = (parent.width  - content.width ).toFloat().coerceAtLeast(0f)
        val safeH = (parent.height - content.height).toFloat().coerceAtLeast(0f)

        // Randomise starting position
        content.translationX = (Math.random() * safeW).toFloat()
        content.translationY = (Math.random() * safeH).toFloat()

        scheduleDrift(content, safeW, safeH)
    }

    private fun scheduleDrift(content: View, safeW: Float, safeH: Float) {
        val toX = (Math.random() * safeW).toFloat()
        val toY = (Math.random() * safeH).toFloat()

        val animX = ObjectAnimator.ofFloat(content, "translationX", content.translationX, toX)
        val animY = ObjectAnimator.ofFloat(content, "translationY", content.translationY, toY)

        val set = AnimatorSet().apply {
            playTogether(animX, animY)
            duration     = 20_000L      // 20 s per move — very slow drift
            interpolator = LinearInterpolator()
        }
        set.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (!isDestroyed) scheduleDrift(content, safeW, safeH)
            }
        })
        driftSet = set
        set.start()
    }

    // ─────────────────────────────────────────────────────────────
    // Ambient — background colour slowly cycles through dark tones
    // ─────────────────────────────────────────────────────────────

    private fun startAmbient(root: FrameLayout) {
        val anim = ValueAnimator.ofArgb(
            Color.parseColor("#0D1B2A"),   // deep navy
            Color.parseColor("#1A2980"),   // indigo
            Color.parseColor("#0B3D0B"),   // forest
            Color.parseColor("#1A0A2E"),   // deep plum
            Color.parseColor("#1C0A00"),   // ember dark
            Color.parseColor("#003153"),   // ocean
            Color.parseColor("#0D1B2A")    // back to start
        ).apply {
            duration    = 36_000L                 // 36 s full cycle
            repeatCount = ValueAnimator.INFINITE
            repeatMode  = ValueAnimator.RESTART
        }
        anim.addUpdateListener { root.setBackgroundColor(it.animatedValue as Int) }
        ambientAnim = anim
        anim.start()
    }

    // ─────────────────────────────────────────────────────────────
    // Hint pulse — fades "Tap anywhere to wake" in and out
    // ─────────────────────────────────────────────────────────────

    private fun startHintPulse(hint: TextView) {
        val anim = ObjectAnimator.ofFloat(hint, "alpha", 0.6f, 0.05f).apply {
            duration    = 3_000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode  = ValueAnimator.REVERSE
            startDelay  = 2_000L
        }
        hintAnim = anim
        anim.start()
    }

    // ─────────────────────────────────────────────────────────────
    // Dismiss
    // ─────────────────────────────────────────────────────────────

    private fun dismissScreensaver() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, android.R.anim.fade_out)
    }

    override fun onDestroy() {
        super.onDestroy()
        driftSet?.cancel()
        ambientAnim?.cancel()
        hintAnim?.cancel()
        handler.removeCallbacksAndMessages(null)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Back is suppressed — kiosk mode
    }
}
