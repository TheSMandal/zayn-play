package app.netlify.zaynplay.ui.home

import org.json.JSONArray
import org.json.JSONObject

/**
 * Null-safe string read for engine/cloud JSON.
 *
 * Android's framework org.json `optString(key, fallback)` returns the
 * literal string "null" when the value is JSONObject.NULL (the bundled
 * org.json jar's NULL handling is shadowed by the framework class at
 * runtime) — that is how "null" reached episode rows, audio-track
 * labels and other user-visible text (owner report 2026-12-16).
 * [str] returns [fallback] for a missing key or a JSON null, the
 * string itself for a string value, and the same coercion optString
 * applied for numbers/booleans. Every UI module parses engine JSON
 * through this, never bare optString.
 */
fun JSONObject.str(key: String, fallback: String = ""): String {
    if (isNull(key)) return fallback
    val value = opt(key) ?: return fallback
    return if (value is String) value else value.toString()
}

/** JSONArray twin of [JSONObject.str]: JSON null elements read as
 *  [fallback], never the literal "null". */
fun JSONArray.str(index: Int, fallback: String = ""): String {
    if (isNull(index)) return fallback
    val value = opt(index) ?: return fallback
    return if (value is String) value else value.toString()
}
