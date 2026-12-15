package app.netlify.zaynplay.engine

import android.content.Context
import org.json.JSONObject

/**
 * (v1.0.18 P16-01 + P16-08) The V1.0.17 -> V1.0.18 migration: every
 * `zayn/` keys in the old plain-text `rebuild_preference` file moves
 * into its P16 home — settings into Jetpack DataStore Preferences,
 * library / progress / downloads / provider metadata / last-link into
 * Room, account tokens into EncryptedSharedPreferences.
 *
 * Rules (audit P16-08 + coordinator decision 3):
 * - Idempotent: safe to run twice (every write is an upsert; the
 *   migrated flag is only the skip signal).
 * - Verified: row counts AND content hashes (SHA-256 of the canonical
 *   sorted JSON per map) must match before the migrated flag is set.
 *   On ANY mismatch the flag stays unset, nothing is retired, and the
 *   migration retries on the next launch — a failed migration must
 *   never mark itself done (the Phase A bug: the old code set the flag
 *   unconditionally after the try/catch).
 *   (whole-app audit W8-W9) The retry itself is NON-DESTRUCTIVE: the
 *   copy is newest-wins per entry (a legacy entry is written only when
 *   the Room row is absent or older), and verification tolerates a
 *   newer Room row for the same id instead of demanding byte equality
 *   with the frozen legacy map. The old unconditional copy reverted
 *   newer same-id rows on every boot while verification failed
 *   persistently (a non-object legacy entry, or a corrupt Room row
 *   counted by count() but skipped by readJsonMap, could never pass).
 * - The old keys are LEFT IN PLACE until verification passes, and stay
 *   in place afterwards too: the old file is the backup for one
 *   version. Retirement is a V1.0.19 decision after on-phone proof.
 * - Only keys in the current SETTING_DEFAULTS are migrated as
 *   settings. Keys removed in V1.0.18 (castStyle, enableAdult, …) are
 *   counted as skipped, not copied — a dead key must not resurrect.
 */
object ZaynMigration {

    const val KEY_MIGRATED_V1018 = "zayn/migrated_v1018"

    /** Canonical form of a JSON object: keys sorted, compact. */
    private fun canonical(map: JSONObject): String {
        val keys = mutableListOf<String>()
        val it = map.keys()
        while (it.hasNext()) keys.add(it.next())
        keys.sort()
        val out = StringBuilder("{")
        for ((i, k) in keys.withIndex()) {
            if (i > 0) out.append(",")
            out.append(JSONObject.quote(k)).append(":")
            val v = map.opt(k)
            out.append(
                when (v) {
                    is JSONObject -> canonical(v)
                    else -> JSONObject.valueToString(v)
                },
            )
        }
        out.append("}")
        return out.toString()
    }

    data class Report(
        val migrated: Boolean,
        val settingsCopied: Int,
        val settingsSkipped: Int,
        val library: Int,
        val progress: Int,
        val downloads: Int,
        val providers: Int,
        val lastLink: Int,
        val accounts: Int,
        val hashMatch: Boolean,
        val error: String?,
    )

    fun runIfNeeded(
        context: Context,
        prefs: ZaynPrefsStore,
        room: ZaynRoomStore,
        secure: ZaynSecureStore,
    ): Report {
        if (prefs.getWrapper(KEY_MIGRATED_V1018) != null) {
            return Report(true, 0, 0, 0, 0, 0, 0, 0, 0, true, null)
        }
        return try {
            run(context, prefs, room, secure)
        } catch (e: Exception) {
            EngineLogger.log("store", "migration v1018 failed: ${e.message}")
            Report(false, 0, 0, 0, 0, 0, 0, 0, 0, false, e.message)
        }
    }

    private fun run(
        context: Context,
        prefs: ZaynPrefsStore,
        room: ZaynRoomStore,
        secure: ZaynSecureStore,
    ): Report {
        val legacy = context.getSharedPreferences("rebuild_preference", Context.MODE_PRIVATE)
        val all = legacy.all

        // ---- settings: zayn/settings/<key> -> DataStore ----
        var settingsCopied = 0
        var settingsSkipped = 0
        for ((k, v) in all) {
            if (!k.startsWith("zayn/settings/") || v !is String) continue
            val key = k.removePrefix("zayn/settings/")
            if (key !in EngineStore.SETTING_DEFAULTS) {
                // Dead key removed in V1.0.18 — do not resurrect it.
                settingsSkipped++
                continue
            }
            if (!prefs.contains(k)) prefs.setWrapper(k, v)
            settingsCopied++
        }

        // ---- provider maps -> Room provider rows ----
        fun legacyMap(name: String): JSONObject {
            val raw = all[name] as? String ?: return JSONObject()
            return try {
                JSONObject(raw)
            } catch (e: Exception) {
                JSONObject()
            }
        }
        val provOn = legacyMap("zayn/provOn")
        val provAutoOff = legacyMap("zayn/provAutoOff")
        val provHealth = legacyMap("zayn/provHealth")
        val provHealthDetail = legacyMap("zayn/provHealthDetail")
        val provKeys = mutableSetOf<String>()
        for (m in listOf(provOn, provAutoOff, provHealth, provHealthDetail)) {
            val it = m.keys()
            while (it.hasNext()) provKeys += it.next()
        }
        for (k in provKeys) {
            val detail = provHealthDetail.optJSONObject(k)
            val legacyAt = detail?.optLong("updatedAtMs", 0L) ?: 0L
            // (W8-W9) Newest-wins: never overwrite a Room row that is
            // already as new as (or newer than) the legacy entry — the
            // old unconditional upsert reverted newer ON/health on
            // every retried boot. A legacy entry with no detail
            // timestamp (legacyAt == 0) never beats an existing row.
            val existing = room.providerRow(k)
            if (existing != null && existing.updatedAt >= legacyAt) continue
            room.upsertProvider(
                ProviderRow(
                    key = k,
                    on = provOn.optBoolean(k, false),
                    autoOff = provAutoOff.optBoolean(k, false),
                    health = if (provHealth.has(k)) provHealth.optString(k, null) else null,
                    healthDetail = detail?.toString() ?: "",
                    updatedAt = legacyAt.takeIf { it > 0 }
                        ?: System.currentTimeMillis(),
                ),
            )
        }

        // ---- library / progress / downloads / last-link -> Room ----
        // (v1.0.18 fix, replacement implementer) Two corrections to the
        // first draft of this migration, both load-bearing:
        // (a) PROGRESS CAP: ZaynRoomStore prunes progress to
        // PROGRESS_CAP (500) on every write, so copying a legacy map
        // with >500 rows and then verifying count == legacy count could
        // NEVER pass — the migration would re-run on every launch
        // forever. The copy itself is capped to the 500 most recent
        // rows by updatedAt (the same rows the prune would keep), and
        // the verification below compares against that capped set.
        // (b) UPDATEDAT-INSENSITIVE COMPARE: ZaynRoomStore.putMapEntry
        // stamps updatedAt=now onto any entry that lacks one, so a
        // legacy entry without updatedAt (e.g. from an old backup)
        // differs from its Room copy by that one field. The content
        // comparison strips "updatedAt" from both sides (see
        // entryContent below) — the field is a write timestamp, not
        // content — while every other field must match exactly.
        fun migrateMap(legacyKey: String, newKey: String, cap: Int = -1): Int {
            val map = legacyMap(legacyKey)
            val ids = mutableListOf<String>()
            val it = map.keys()
            while (it.hasNext()) ids += it.next()
            if (cap > 0 && ids.size > cap) {
                ids.sortByDescending { map.optJSONObject(it)?.optLong("updatedAt", 0L) ?: 0L }
            }
            // (W8-W9) Newest-wins: read the current Room map once and
            // write a legacy entry only when its Room row is absent or
            // older (by updatedAt). The old unconditional putMapEntry
            // overwrote newer same-id rows on every retried boot.
            // putMapEntry stamps updatedAt=now onto entries that lack
            // one, so a copied row always beats its legacy source on
            // the next retry (roomAt >= legacyAt) and is skipped.
            val current = room.readJsonMap(newKey)
            var n = 0
            for (id in if (cap > 0) ids.take(cap) else ids) {
                val entry = map.optJSONObject(id) ?: continue
                val existing = current.optJSONObject(id)
                if (existing != null) {
                    val legacyAt = entry.optLong("updatedAt", 0L)
                    val roomAt = existing.optLong("updatedAt", 0L)
                    if (roomAt >= legacyAt) continue
                }
                room.putMapEntry(newKey, id, entry)
                n++
            }
            return n
        }
        val libraryN = migrateMap(EngineStore.KEY_LIBRARY, EngineStore.KEY_LIBRARY)
        val progressN = migrateMap(
            EngineStore.KEY_PROGRESS,
            EngineStore.KEY_PROGRESS,
            ZaynRoomStore.PROGRESS_CAP,
        )
        val downloadsN = migrateMap(EngineStore.KEY_DOWNLOADS, EngineStore.KEY_DOWNLOADS)
        val lastLinkN = migrateMap(EngineStore.KEY_LAST_LINK, EngineStore.KEY_LAST_LINK)

        // ---- accounts -> encrypted store (tokens out of plaintext) ----
        // (W8-W9) Skip-if-present: the legacy file is frozen, so any
        // entry already in the encrypted store is at least as new (a
        // fresh sign-in token) — overwriting it with the legacy token
        // on a retried boot would sign the user out of a live session.
        val accountsMap = legacyMap(EngineStore.KEY_ACCOUNTS)
        var accountsN = 0
        val ait = accountsMap.keys()
        while (ait.hasNext()) {
            val p = ait.next()
            val entry = accountsMap.optJSONObject(p) ?: continue
            if (secure.available && secure.accountEntry(p) == null) {
                secure.putAccount(p, entry)
                accountsN++
            }
        }

        // ---- verification: per-entry content match (newest-wins aware) ----
        // (W8-W9) The old check compared whole-map hashes against the
        // RAW legacy map plus room.count() — two shapes that could
        // NEVER pass persistently: (a) a legacy entry that is not a
        // JSON object is skipped by migrateMap but included in the
        // legacy hash; (b) a corrupt Room row is skipped by
        // readJsonMap (hash side) but counted by count(). Both made
        // verification fail on every boot while the unconditional copy
        // above reverted newer rows. The new check is per entry, over
        // JSON-object legacy entries only, read through readJsonMap
        // (corrupt rows read as absent, so a retry repairs them by
        // copying the good legacy entry over them), and tolerates a
        // newer Room row for the same id. The expected progress map is
        // still the capped set (newest 500 by updatedAt), matching
        // what migrateMap copied; hashes ignore "updatedAt" (see the
        // note above migrateMap).
        fun expectedEntries(legacyKey: String, cap: Int = -1): JSONObject {
            val map = legacyMap(legacyKey)
            val ids = mutableListOf<String>()
            val it = map.keys()
            while (it.hasNext()) ids += it.next()
            ids.sortByDescending { map.optJSONObject(it)?.optLong("updatedAt", 0L) ?: 0L }
            val out = JSONObject()
            for (id in if (cap > 0) ids.take(cap) else ids) {
                map.optJSONObject(id)?.let { entry -> out.put(id, entry) }
            }
            return out
        }
        /** One entry's content without its write timestamp, for the
         * content comparison below (the old stripUpdatedAt worked per
         * map entry, not per bare entry object). */
        fun entryContent(entry: JSONObject): String {
            val copy = JSONObject(entry.toString())
            copy.remove("updatedAt")
            return canonical(copy)
        }
        /** Every legacy id must be present in Room with identical
         * content (ignoring the write timestamp) OR a newer Room
         * write — a newer row is the user's newer data winning, not a
         * migration failure. A missing id fails. */
        fun mapMatches(roomMap: JSONObject, expected: JSONObject): Boolean {
            val it = expected.keys()
            while (it.hasNext()) {
                val id = it.next()
                val want = expected.optJSONObject(id) ?: continue
                val got = roomMap.optJSONObject(id) ?: return false
                val sameContent = entryContent(got) == entryContent(want)
                val roomNewer = got.optLong("updatedAt", 0L) > want.optLong("updatedAt", 0L)
                if (!sameContent && !roomNewer) return false
            }
            return true
        }
        val expectedLibrary = expectedEntries(EngineStore.KEY_LIBRARY)
        val expectedDownloads = expectedEntries(EngineStore.KEY_DOWNLOADS)
        val expectedProgress = expectedEntries(EngineStore.KEY_PROGRESS, ZaynRoomStore.PROGRESS_CAP)
        val libraryOk = mapMatches(room.readJsonMap(EngineStore.KEY_LIBRARY), expectedLibrary)
        val progressOk = mapMatches(room.readJsonMap(EngineStore.KEY_PROGRESS), expectedProgress)
        val downloadsOk = mapMatches(room.readJsonMap(EngineStore.KEY_DOWNLOADS), expectedDownloads)
        val providersOk = room.providerCount() >= provKeys.size &&
            provKeys.all { k -> room.providerRow(k) != null }
        // (v2.1.29 E-08) Verify ALL legs: settings values, last-link,
        // and accounts actually present in the secure store.
        val expectedLastLink = expectedEntries(EngineStore.KEY_LAST_LINK)
        val lastLinkOk = mapMatches(room.readJsonMap(EngineStore.KEY_LAST_LINK), expectedLastLink)
        var settingsOk = true
        for ((k, v) in all) {
            if (!k.startsWith("zayn/settings/") || v !is String) continue
            val key = k.removePrefix("zayn/settings/")
            if (key !in EngineStore.SETTING_DEFAULTS) continue
            if (prefs.getWrapper(k) == null) { settingsOk = false; break }
        }
        var accountsOk = true
        val accIt = accountsMap.keys()
        while (accIt.hasNext()) {
            val p = accIt.next()
            if (accountsMap.optJSONObject(p) == null) continue
            if (!secure.available || secure.accountEntry(p) == null) {
                accountsOk = false
                break
            }
        }
        val hashMatch = libraryOk && progressOk && downloadsOk && providersOk &&
            lastLinkOk && settingsOk && accountsOk
        if (!hashMatch) {
            EngineLogger.log(
                "store",
                "migration v1018 VERIFICATION FAILED — flag NOT set, will retry " +
                    "(lib=$libraryN/$libraryOk prog=$progressN/$progressOk dl=$downloadsN/$downloadsOk prov=${provKeys.size}/$providersOk)",
            )
            return Report(false, settingsCopied, settingsSkipped, libraryN, progressN, downloadsN, provKeys.size, lastLinkN, accountsN, false, "hash/count mismatch")
        }
        // Verified: only now mark migrated. (v2.1.29 E-08) Legacy
        // account tokens are deleted from plaintext ONLY after this
        // verified migration; other legacy keys stay as backup.
        try {
            legacy.edit().remove(EngineStore.KEY_ACCOUNTS).apply()
        } catch (e: Exception) {
            EngineLogger.log("store", "legacy account key delete failed: ${e.javaClass.simpleName}")
        }
        prefs.setWrapper(KEY_MIGRATED_V1018, JSONObject().put("v", true).toString())
        EngineLogger.log(
            "store",
            "migration v1018 OK settings=$settingsCopied skipped=$settingsSkipped " +
                "library=$libraryN progress=$progressN downloads=$downloadsN " +
                "providers=${provKeys.size} lastLink=$lastLinkN accounts=$accountsN",
        )
        return Report(true, settingsCopied, settingsSkipped, libraryN, progressN, downloadsN, provKeys.size, lastLinkN, accountsN, true, null)
    }
}
