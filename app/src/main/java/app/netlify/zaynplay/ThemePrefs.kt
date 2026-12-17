package app.netlify.zaynplay

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * App theme — black-and-white Dark / Light (v2.1.30 B&W; v2.1.39
 * owner: Dark is the DEFAULT and the Settings hub's top-right
 * Dark/Light toggle is the one control — the Look page, its Theme
 * row and the System mode are removed). The choice is the
 * EngineStore `theme` setting ("dark" | "light"), mirrored here
 * for the pre-onCreate read; it rides in the account snapshot
 * like every other setting. Migration: a saved "light" is kept
 * exactly; unset and a legacy saved "system" apply as Dark.
 * applyStoredNightMode() runs before super.onCreate (MainActivity);
 * toggling recreates the activity (AccountViewModel ReloadApp),
 * so the whole app re-themes at once.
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

    /** "light" -> Light; "dark", unset, a legacy "system" and
     *  anything else -> Dark (the default). */
    fun modeFor(pref: String?): Int =
        // (TEST Liquid Glass) Dim Light themes glass6-10 + legacy
        // "light" are light-family; glass1-5 + legacy "dark" dark.
        if (pref == "light" || pref in setOf("glass6", "glass7", "glass8", "glass9", "glass10"))
            AppCompatDelegate.MODE_NIGHT_NO
        else AppCompatDelegate.MODE_NIGHT_YES

    fun storedPref(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME_PREF, null)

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
