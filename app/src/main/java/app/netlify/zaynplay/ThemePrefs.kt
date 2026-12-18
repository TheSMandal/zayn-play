package app.netlify.zaynplay

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * App theme — black-and-white Dark / Light / System (v2.1.30 B&W;
 * v2.4.1 owner: the theme follows the PHONE automatically by
 * default — phone Dark -> app Dark, phone White -> app White —
 * and the Settings hub's top-right toggle cycles
 * System -> Dark -> Light -> System; the Look page and its Theme
 * row stay removed). The choice is the EngineStore `theme`
 * setting ("system" | "dark" | "light"), mirrored here for the
 * pre-onCreate read; it rides in the account snapshot like every
 * other setting. Migration: a saved "dark"/"light" is kept
 * exactly (tap the toggle to reach System); unset, a legacy
 * saved "system" and anything unknown follow the phone.
 * applyStoredNightMode() runs before super.onCreate (MainActivity);
 * toggling recreates the activity (AccountViewModel ReloadApp),
 * so the whole app re-themes at once. In System mode a phone
 * Dark/White flip arrives via onConfigurationChanged (uiMode is
 * in the manifest configChanges) and Compose re-themes without a
 * recreate — no splash flash.
 *
 * Boundary, stated plainly: the system-drawn starting window (the
 * first frame(s) before any app code runs) still resolves against
 * the SYSTEM theme — no app code can change that. It may differ
 * from the splash for those first frames only.
 */
object ThemePrefs {
    private const val PREFS_NAME = "zaynplay"
    private const val KEY_THEME_PREF = "theme_pref"
    private const val KEY_NOTIFICATION_ASKED = "notification_permission_asked"

    /** "light" -> Light; "dark" -> Dark; unset, "system" and
     *  anything else -> follow the phone (the default). */
    fun modeFor(pref: String?): Int = when (pref) {
        "light" -> AppCompatDelegate.MODE_NIGHT_NO
        "dark" -> AppCompatDelegate.MODE_NIGHT_YES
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
