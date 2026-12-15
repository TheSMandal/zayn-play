package app.netlify.zaynplay.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Null-safe string read for stored/provider/cloud JSON.
 *
 * Android's framework org.json `optString(key, fallback)` returns the
 * literal string "null" when the value is JSONObject.NULL — engine
 * code reading stored JSON then propagated that "null" string into
 * reply JSON and on to the screen (owner report 2026-12-16). [str]
 * returns [fallback] for a missing key or a JSON null, the string
 * itself for a string value, and the same coercion optString applied
 * for numbers/booleans. Twin of the home-ui helper for the UI layer.
 */
internal fun JSONObject.str(key: String, fallback: String = ""): String {
    if (isNull(key)) return fallback
    val value = opt(key) ?: return fallback
    return if (value is String) value else value.toString()
}

/** JSONArray twin of [JSONObject.str]. */
internal fun JSONArray.str(index: Int, fallback: String = ""): String {
    if (isNull(index)) return fallback
    val value = opt(index) ?: return fallback
    return if (value is String) value else value.toString()
}

/**
 * Nullable twin of [JSONObject.str] for fields that are genuinely
 * optional (e.g. provider health): the string value, or null when the
 * key is missing or JSON null. Never the literal "null".
 */
internal fun JSONObject.strOrNull(key: String): String? {
    if (isNull(key)) return null
    val value = opt(key) ?: return null
    return if (value is String) value else value.toString()
}
