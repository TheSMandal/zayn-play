package app.netlify.zaynplay.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * (v2.9.6) Strict 11-language UI.
 *
 * Every user-visible string routes through [t] with its English
 * source (and Bengali where the call site already had one).
 * The selected language comes from the `appLang` setting;
 * [setLanguage] is called on boot and on every language change
 * (and re-synced from the store by the ViewModels' isBengali()
 * reads, so a restored/synced language applies too).
 *
 * Translations live in [ZaynI18nTable] — one row per English
 * source string, columns in [LANGS] order (Bengali first, then
 * Hindi, Marathi, Telugu, Tamil, Gujarati, Urdu, Kannada,
 * Odia, Malayalam). System fonts render every script; no font
 * is bundled. App name, provider names and content titles are
 * never passed through here and stay as they are.
 *
 * Placeholders: call sites pass `%s` templates plus args so a
 * translated template keeps the same values in its own word
 * order. A missing row falls back to English — the coverage
 * checks (scripts/i18n-checks.js) fail the build if any
 * inventoried UI string lacks a row in any language.
 */
object ZaynI18n {
    val LANGS = listOf(
        "English", "Bengali", "Hindi", "Marathi", "Telugu", "Tamil",
        "Gujarati", "Urdu", "Kannada", "Odia", "Malayalam",
    )

    var langIndex: Int by androidx.compose.runtime.mutableStateOf(0)
        private set

    val isBengali: Boolean get() = langIndex == 1
    val isRtl: Boolean get() = LANGS[langIndex] == "Urdu"

    fun setLanguage(name: String) {
        val idx = when (name.trim()) {
            "বাংলা" -> 1
            "हिन्दी", "हिंदी" -> 2
            "मराठी" -> 3
            "తెలుగు" -> 4
            "தமிழ்" -> 5
            "ગુજરાતી" -> 6
            "اردو" -> 7
            "ಕನ್ನಡ" -> 8
            "ଓଡ଼ିଆ" -> 9
            "മലയാളം" -> 10
            else -> LANGS.indexOfFirst { it.equals(name.trim(), ignoreCase = true) }
        }
        if (idx >= 0 && idx != langIndex) langIndex = idx
    }

    /** Translate [en] (optionally with its known [bn]) into the
     * selected language. Templates keep $name placeholders;
     * [args] supplies name to value, so each language keeps
     * its own word order. */
    fun t(en: String, bn: String? = null, vararg args: Pair<String, Any?>): String {
        val idx = langIndex
        val template = when {
            idx == 0 -> en
            idx == 1 -> bn ?: ZaynI18nTable.ROWS[en]?.getOrNull(0) ?: en
            else -> ZaynI18nTable.ROWS[en]?.getOrNull(idx - 1) ?: en
        }
        if (args.isEmpty()) return template
        var out = template
        for ((name, value) in args) {
            out = out.replace("$$name", value.toString())
        }
        return out
    }
}

/** Urdu RTL wrapper for every Compose host; other languages stay LTR.
 *  Reads [ZaynI18n.langIndex] (snapshot state), so a language switch
 *  recomposes the whole host in the new language immediately. */
@androidx.compose.runtime.Composable
fun ZaynDirection(content: @androidx.compose.runtime.Composable () -> Unit) {
    val dir = if (ZaynI18n.isRtl) androidx.compose.ui.unit.LayoutDirection.Rtl
        else androidx.compose.ui.unit.LayoutDirection.Ltr
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalLayoutDirection provides dir,
    ) { content() }
}
