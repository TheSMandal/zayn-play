package app.netlify.zaynplay

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * App theme — black-and-white Dark / Light / System (v2.1.30 B&W,
 * System added v2.1.33, owner order 2026-12-16). Settings -> Look
 * offers three modes: Dark (black), Light (white, the inverse) and
 * System (follows the phone: phone Dark -> app Dark, phone Light
 * -> app Light, live). System is the DEFAULT. The choice is the
 * EngineStore `theme` setting ("dark" | "light" | "system"),
 * mirrored here for the pre-onCreate read; it rides in the account
 * snapshot like every other setting. Migration: a saved "dark" or
 * "light" choice is kept exactly; only an unset value defaults to
 * System (a legacy stored "system" now means System for real).
 * applyStoredNightMode() runs before super.onCreate (MainActivity);
 * changing the setting recreates the activity (AccountViewModel
 * ReloadApp, the layout-pick pattern), so the whole app re-themes
 * at once. In System mode a phone Dark/Light flip arrives via
 * onConfigurationChanged (uiMode is handled in-app) and
 * MainActivity recreates so night resources reload too.
 *
 * Boundary, stated plainly: the system-drawn starting window (the
 * first frame(s) before any app code runs) still resolves against
 * the SYSTEM theme — no app code can change that. In System mode
 * that matches the splash; in forced Dark/Light it may differ for
 * those first frames only.
 */
object ThemePrefs {
    private const val PREFS_NAME = "zaynplay"
    private const val KEY_THEME_PREF = "theme_pref"
    private const val KEY_NOTIFICATION_ASKED = "notification_permission_asked"

    /** "dark" -> Dark; "light" -> Light; "system", unset and
     *  anything else -> follow the phone (the default). */
    fun modeFor(pref: String?): Int = when (pref) {
        "dark" -> AppCompatDelegate.MODE_NIGHT_YES
        "light" -> AppCompatDelegate.MODE_NIGHT_NO
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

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
