package app.netlify.zaynplay.ui.home

import org.json.JSONObject

/**
 * (Phase-1 Stabilization, Step 1 — `:home-ui` split, seam design (a))
 * The engine surface `HomeViewModel` needs from `:app`, as interfaces
 * implemented by the concrete classes (`ZaynEngine : HomeEngine`,
 * `EngineStore : HomeSettings`). `:home-ui` must not depend on `:app`,
 * so the ViewModel talks only to these two interfaces.
 */
interface HomeEngine {
    // Default lives on the interface: an overriding function may not
    // specify default values (kotlinc: "An overriding function is not
    // allowed to specify default values for its parameters").
    suspend fun call(method: String, params: JSONObject, requestId: String? = null): JSONObject
}

interface HomeSettings {
    fun getSettingBoolean(key: String, def: Boolean): Boolean
    fun getSettingString(key: String, def: String): String
    fun getSettingStringList(key: String, def: List<String>): List<String>
}
