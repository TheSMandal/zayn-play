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

    /** (v2.1.74) Disk home-feed cache, keyed by profile + provider
     * key inside the store (EngineStore files, never a setting: a
     * feed must not ride backup/cloud sync). Default = no disk
     * cache, so fakes/other implementers stay source-compatible.
     * Callers treat null as a miss and paint stale + refresh. */
    fun readFeedCache(providerKey: String): String? = null
    fun writeFeedCache(providerKey: String, json: String) {}

    /** Identity of the profile/account the disk feed cache is
     * currently keyed to. Callers capture this WHEN a feed is
     * fetched/cached and pass it back to the captured write, so
     * a profile/account switch between fetch and the async disk
     * write can never file one profile's feed under another. */
    fun feedCacheProfileKey(): String = ""
    fun writeFeedCache(providerKey: String, json: String, profileKey: String) {
        writeFeedCache(providerKey, json)
    }

    /** Synchronously persist the cloud-sync dirty flag (before any
     * debounce/async work), so process death right after a change
     * cannot lose it. Default: unsupported (fakes). */
    fun markCloudSyncDirty(): Boolean = false
}
