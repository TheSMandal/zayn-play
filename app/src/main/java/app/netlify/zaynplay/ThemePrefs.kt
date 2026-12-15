package app.netlify.zaynplay

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * App theme — black-and-white Dark / Light (v2.1.30, owner order
 * 2026-12-16). Settings -> Look offers exactly two modes: Dark
 * (black, the default) and Light (white, the inverse). The choice
 * is the EngineStore `theme` setting ("dark" | "light"), mirrored
 * here for the pre-onCreate read; it rides in the account snapshot
 * like every other setting. Legacy stored "system" (the old
 * default, when the app was forced dark) maps to Dark, so existing
 * users see no surprise flip. applyStoredNightMode() runs before
 * super.onCreate (MainActivity + SplashActivity); changing the
 * setting recreates the activity (AccountViewModel ReloadApp, the
 * layout-pick pattern), so the whole app re-themes at once.
 *
 * Boundary, stated plainly: the system-drawn starting window (the
 * first frame(s) before any app code runs) still resolves against
 * the SYSTEM theme — no app code can change that.
 */
object ThemePrefs {
    private const val PREFS_NAME = "zaynplay"
    private const val KEY_THEME_PREF = "theme_pref"
    private const val KEY_NOTIFICATION_ASKED = "notification_permission_asked"

    /** "light" -> Light; "dark", legacy "system" and anything else -> Dark. */
    fun modeFor(pref: String?): Int =
        if (pref == "light") AppCompatDelegate.MODE_NIGHT_NO
        else AppCompatDelegate.MODE_NIGHT_YES

    /** Apply the stored choice. Call before super.onCreate. */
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
