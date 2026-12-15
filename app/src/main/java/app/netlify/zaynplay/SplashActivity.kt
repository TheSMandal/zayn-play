package app.netlify.zaynplay

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.appcompat.app.AppCompatActivity
import app.netlify.zaynplay.engine.ZaynCrashHandler
import app.netlify.zaynplay.engine.ZaynPrefsStore
import org.json.JSONObject
import app.netlify.zaynplay.ui.home.str

/**
 * Splash #13 "Bokeh Nights" (native). Shows on cold start, then opens the
 * app. Tap to skip. This is the only splash; MainActivity opens
 * straight into the native UI.
 */
class SplashActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var opened = false
    private val dotAnimators = mutableListOf<ObjectAnimator>()

    private val openApp = Runnable {
        if (opened) return@Runnable
        opened = true
        // (v2.1.29 P9) Fade the splash out over 200 ms instead of
        // the hard activity cut. The 800 ms timer and tap-skip are
        // unchanged: a tap calls openAppNow() directly (skip means
        // skip), only the timer path fades. Programmatic alpha —
        // a 200 ms window transition would need an anim resource,
        // and the framework fade is not 200 ms.
        val root = findViewById<View>(R.id.splash_root)
        root.animate()
            .alpha(0f)
            .setDuration(200)
            .withEndAction { openAppNow() }
            .start()
    }

    private fun openAppNow() {
        if (isFinishing || isDestroyed) return
        startActivity(Intent(this, MainActivity::class.java))
        // No window animation on top of the alpha fade above.
        overridePendingTransition(0, 0)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // FIX 5: splash follows the APP's theme (System/Dark/Light), not
        // just the system setting — apply the stored choice before
        // super.onCreate so the splash theme/layout resolve the right
        // night/light resources (FOLLOW_SYSTEM when nothing is stored).
        ThemePrefs.applyStoredNightMode(this)
        super.onCreate(savedInstanceState)
        // (v1.0.28 item 8) Fatal-only crash handler: earliest app
        // entry point (also installed from MainActivity.onCreate).
        ZaynCrashHandler.install(this)
        // Same form-factor rule as MainActivity (v2.1.14): TV opens in
        // fixed landscape, tablet follows the sensor through all four
        // orientations, phone stays portrait.
        // (v2.1.24 R-26) Honour the layout setting exactly like
        // MainActivity.formFactor() does: an explicit "phone" / "tablet" /
        // "tv" is the user's word and wins over detection; "auto"
        // (default) keeps the old detection.
        val layout = try {
            val raw = ZaynPrefsStore.get(this).getWrapper("zayn/settings/layout")
            if (raw != null) JSONObject(raw).str("v", "auto") else "auto"
        } catch (e: Exception) {
            "auto"
        }
        val uiMode = (getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType
        val isTv = uiMode == Configuration.UI_MODE_TYPE_TELEVISION
        val isTablet = !isTv && resources.configuration.smallestScreenWidthDp >= 600
        requestedOrientation = when (layout) {
            "tablet" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
            "tv" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            "phone" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> when {
                isTablet -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
                isTv -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
        setContentView(R.layout.activity_splash)
        startDotPulse()
        findViewById<android.view.View>(R.id.splash_root).setOnClickListener {
            if (opened) return@setOnClickListener
            opened = true
            handler.removeCallbacks(openApp)
            openAppNow()
        }
        // (v2.1.24 P0-1) The splash is a fixed 3 s wait on every launch
        // and does no warm-up work in that time — the timer is pure tax.
        // 1.5 s still shows the picked splash; MainActivity starts after.
        // (v2.1.28 Fix 3) 800 ms: the splash still shows in full,
        // but a fixed 1.5 s tax on every cold start read as "the app
        // opens slowly" (owner). Tap still skips instantly.
        handler.postDelayed(openApp, 800)
    }

    /**
     * Loading dots: a clear left-to-right wave — each dot grows AND
     * brightens in turn (scale 1 -> 1.6 -> 1, alpha floor -> peak -> floor
     * over 1.05s, AccelerateDecelerate, infinite, staggered 0 / 160 /
     * 320ms, the HTML dotpulse delays .16s / .32s). The old scale-only
     * 1 -> 1.45 pulse on 7dp dots was a faint shimmer: rendered frame by
     * frame, it is only a 3px size change with brightness never changing.
     * 9dp dots with the brightness wave read at a glance, dark and light.
     * Dots stay red (@color/splash_play), 6dp apart, 26dp below the tagline.
     */
    private fun startDotPulse() {
        // Dot, stagger delay, and (alpha floor, alpha peak): the peak is the
        // dot's XML alpha (.45 / .75 / 1), the floor is ~45% of it, so the
        // brightness wave keeps the dots' light-to-dark order.
        val dots = listOf(
            Triple(findViewById<View>(R.id.splash_dot1), 0L, 0.20f to 0.45f),
            Triple(findViewById<View>(R.id.splash_dot2), 160L, 0.34f to 0.75f),
            Triple(findViewById<View>(R.id.splash_dot3), 320L, 0.45f to 1.0f),
        )
        for ((dot, delay, alpha) in dots) {
            val (floor, peak) = alpha
            for (anim in listOf(
                ObjectAnimator.ofFloat(dot, View.SCALE_X, 1f, 1.6f, 1f),
                ObjectAnimator.ofFloat(dot, View.SCALE_Y, 1f, 1.6f, 1f),
                ObjectAnimator.ofFloat(dot, View.ALPHA, floor, peak, floor),
            )) {
                anim.duration = 1050
                anim.interpolator = AccelerateDecelerateInterpolator()
                anim.repeatCount = ValueAnimator.INFINITE
                anim.startDelay = delay
                anim.start()
                dotAnimators.add(anim)
            }
        }
    }

    override fun onDestroy() {
        findViewById<View>(R.id.splash_root)?.animate()?.cancel()
        dotAnimators.forEach { it.cancel() }
        dotAnimators.clear()
        handler.removeCallbacks(openApp)
        super.onDestroy()
    }
}
