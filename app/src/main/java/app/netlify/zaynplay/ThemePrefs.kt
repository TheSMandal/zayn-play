package app.netlify.zaynplay

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * App theme — FIXED to dark (v2.1.23 Fix 16: no theme modes).
 *
 * The app is ALWAYS Smoky Noir dark — that is the one and only mode.
 * There is no System / Dark / Light choice anywhere in Settings, and
 * the stored `theme` value (EngineStore) can no longer change the
 * rendered theme: modeFor() returns MODE_NIGHT_YES for every input,
 * so applyStoredNightMode() (MainActivity + SplashActivity, before
 * super.onCreate) always forces dark, whatever the phone's system mode
 * or the stored value says. store() is kept only so the inert stored
 * value still round-trips; it affects nothing.
 *
 * Boundary, stated plainly: the system-drawn starting window (the first
 * frame(s) before any app code runs) still resolves against the SYSTEM
 * theme — no app code can change that. What this fixes is the 3-second
 * splash itself and everything after it.
 */
object ThemePrefs {
    private const val PREFS_NAME = "zaynplay"
    private const val KEY_THEME_PREF = "theme_pref"
    private const val KEY_NOTIFICATION_ASKED = "notification_permission_asked"

    /** (Fix 16) Always dark — the stored/system choice is ignored. */
    fun modeFor(pref: String?): Int = AppCompatDelegate.MODE_NIGHT_YES

    /** Apply the stored choice (Fix 16: always dark). Call before super.onCreate. */
    fun applyStoredNightMode(context: Context) {
        val pref = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME_PREF, null)
        AppCompatDelegate.setDefaultNightMode(modeFor(pref))
    }

    fun store(context: Context, pref: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_THEME_PREF, pref).apply()
    }

    /** (v2.1.29) POST_NOTIFICATIONS was already requested once —
     *  MainActivity asks a single time after login/Home entry and
     *  never nags again, whatever the answer was. */
    fun notificationPermissionAsked(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_NOTIFICATION_ASKED, false)

    fun markNotificationPermissionAsked(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_NOTIFICATION_ASKED, true).apply()
    }
}
