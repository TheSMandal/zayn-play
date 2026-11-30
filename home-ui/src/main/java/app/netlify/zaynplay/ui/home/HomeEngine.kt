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
    suspend fun call(method: String, params: JSONObject, requestId: String? = null): JSONObject
}

interface HomeSettings {
    fun getSettingBoolean(key: String, def: Boolean): Boolean
    fun getSettingStringList(key: String, def: List<String>): List<String>
}
