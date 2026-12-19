package app.netlify.zaynplay.engine

import com.lagradost.cloudstream3.APIHolder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase C library + resume (engine-design.md §5.6, E19–E21).
 *
 * Phase B deferred DataStoreHelper (841 lines, deeply Compose/UI-coupled:
 * @Immutable, MainActivity, R, WatchType, ResultViewModel types). It is
 * NOT vendored here. Instead this class keeps the same durable contract
 * on the same DataStore, with the same bookmark-id derivation upstream
 * uses, so entries survive across details opens:
 *
 * ResultViewModel2.kt:376-379 (reference clone, verified):
 *   url.replace(getApiFromNameNull(apiName)?.mainUrl ?: "", "")
 *      .replace("/", "").hashCode()
 * (Kotlin String.hashCode — the JVM Java hash. The same call in this
 * file therefore produces the same id for the same url + apiName.)
 *
 * Library statuses: watching | plantowatch | completed | added
 * (upstream WatchType names, lower-cased for the bridge; 'added' is
 * the generic long-press "Add to library" status, distinct from the
 * explicit Plan-to-Watch 'plantowatch'). 'onhold' / 'dropped' were
 * removed 2026-12-01 (user decision): no UI writes them any more and
 * STATUSES rejects them, but rows stored with those statuses before
 * the removal still read back through library() and render under All.
 * (v1.0.14 G1) Resume positions are keyed by CONTENT, not by title:
 * progressKey(url, providerName, ep) = bookmarkId(url, providerName)
 * (+ "#ep:<n>" for episodes). Title-keyed storage leaked across
 * same-title movies on different providers (V1.0.4 23-minute leak) and
 * across episodes of a series, which all share the series title. A
 * title-keyed entry is kept only as a one-time legacy fallback: the
 * first content-keyed read migrates it (copy + delete). library()
 * reads progress by the same content key.
 */
class ZaynLibrary(private val store: EngineStore) {

    companion object {
        /** (v2.9.0 F8) Canonical content identity: provider +
         * URL path/query only. The old derivation stripped the
         * provider's mainUrl only when the plugin happened to be
         * LOADED, so the same content hashed to one id loaded
         * and another unloaded (and a mainUrl/host change minted
         * a third) — library/progress rows duplicated or
         * vanished depending on load state. Path identity is
         * stable across load state and host mirrors. */
        fun canonicalContentKey(url: String, apiName: String): String {
            val trimmed = url.trim()
            val path = try {
                val uri = java.net.URI(trimmed)
                if (uri.host != null) {
                    (uri.rawPath ?: "/") +
                        (uri.rawQuery?.let { "?$it" } ?: "")
                } else {
                    trimmed.substringBefore("#")
                }
            } catch (e: Exception) {
                trimmed.substringBefore("#")
            }
            return apiName.trim().lowercase() + "|" +
                path.ifBlank { "/" }
        }

        /** (v2.1.29 E-10) Provider-scoped id, slashes kept: same slug on
         * two providers (or /a/b vs /ab) can no longer collide.
         * (v2.9.0 F8) Now the canonical content key hash. */
        fun bookmarkId(url: String, apiName: String): Int =
            canonicalContentKey(url, apiName).hashCode()

        /** Pre-F8 derivation (mainUrl-dependent), for migration. */
        fun preF8BookmarkId(url: String, apiName: String): Int {
            val mainUrl = APIHolder.getApiFromNameNull(apiName)?.mainUrl ?: ""
            return (apiName.lowercase() + "|" + url.replace(mainUrl, "")).hashCode()
        }

        /** Pre-v2.1.29 derivation, for legacy-row fallback/migration. */
        fun legacyBookmarkId(url: String, apiName: String): Int {
            val mainUrl = APIHolder.getApiFromNameNull(apiName)?.mainUrl ?: ""
            return url.replace(mainUrl, "").replace("/", "").hashCode()
        }

        val STATUSES = setOf("watching", "plantowatch", "completed", "added")
    }

    /** (v2.9.0 F8) One-time-per-process re-key of library and
     * progress rows stored under pre-F8 (mainUrl-dependent) or
     * legacy ids onto the canonical content id, using each
     * row's own url/providerName. Duplicates merge newest-first;
     * tombstones keep their updatedAt so removals still win. */
    @Volatile
    private var identityMigrated = false

    fun migrateIdentityKeys() {
        if (identityMigrated) return
        identityMigrated = true
        try {
            for (mapKey in listOf(EngineStore.KEY_LIBRARY, EngineStore.KEY_PROGRESS)) {
                val map = store.readJsonMap(mapKey)
                val keys = map.keys().asSequence().toList()
                for (k in keys) {
                    val row = map.optJSONObject(k) ?: continue
                    val rowUrl = row.str("url", "")
                    val rowProvider = row.str("providerName", "")
                    if (rowUrl.isBlank() || rowProvider.isBlank()) continue
                    val epSuffix = if (k.contains("#ep:")) {
                        "#ep:" + k.substringAfter("#ep:")
                    } else ""
                    val canonical = bookmarkId(rowUrl, rowProvider)
                        .toString() + epSuffix
                    if (canonical == k) continue
                    // Only re-key rows that really are this
                    // content under an old derivation (or a
                    // collision suffix of one): a foreign row
                    // that merely carries url fields stays put.
                    val oldIds = setOf(
                        preF8BookmarkId(rowUrl, rowProvider).toString(),
                        legacyBookmarkId(rowUrl, rowProvider).toString(),
                        // Unloaded pre-F8 form: mainUrl unknown,
                        // full URL hashed.
                        (rowProvider.lowercase() + "|" + rowUrl)
                            .hashCode().toString(),
                    )
                    val base = k.substringBefore("#ep:")
                    val isOld = base in oldIds ||
                        oldIds.any { base.startsWith("$it-") }
                    if (!isOld) continue
                    val existing = store.mapEntry(mapKey, canonical)
                    if (existing == null ||
                        row.optLong("updatedAt", 0L) >=
                        existing.optLong("updatedAt", 0L)
                    ) {
                        if (mapKey == EngineStore.KEY_LIBRARY) {
                            row.put("id", canonical)
                        }
                        store.putMapEntry(mapKey, canonical, row)
                    }
                    store.removeMapEntry(mapKey, k)
                }
            }
        } catch (e: Exception) {
            EngineLogger.log("library", "identity migration failed ${e.javaClass.simpleName}")
        }
    }

    fun library(): JSONObject {
        migrateIdentityKeys()
        val map = store.readJsonMap(EngineStore.KEY_LIBRARY)
        val progress = store.readJsonMap(EngineStore.KEY_PROGRESS)
        // (v1.0.28 D-F16) One episode index map for the whole call
        // (was O(library x progress): every entry scanned every
        // progress key for "#ep:" suffixes). Best = largest posSec,
        // ties break to the higher episode number, same rule as before.
        val episodeBest = HashMap<String, Pair<JSONObject, String>>()
        run {
            val pk = progress.keys()
            while (pk.hasNext()) {
                val k = pk.next()
                val hashIdx = k.lastIndexOf("#ep:")
                if (hashIdx < 0) continue
                val base = k.substring(0, hashIdx)
                val ep = k.substring(hashIdx + 4)
                val cand = progress.optJSONObject(k) ?: continue
                val cur = episodeBest[base]
                if (cur == null) {
                    episodeBest[base] = cand to ep
                } else {
                    // (v2.1.29 E-50) Latest watched wins (updatedAt),
                    // not furthest position.
                    val candAt = cand.optLong("updatedAt", 0L)
                    val curAt = cur.first.optLong("updatedAt", 0L)
                    val candPos = cand.optInt("posSec", 0)
                    val curPos = cur.first.optInt("posSec", 0)
                    // (v2.1.43 season fix) Order by season then
                    // episode ("S4E1" > "S1E9"); legacy "E<n>" is
                    // season-less and sorts as season 0.
                    fun epOrder(k: String): Int {
                        val m = Regex("^S(\\d+)E(\\d+)$").matchEntire(k)
                        if (m != null) {
                            return (m.groupValues[1].toIntOrNull() ?: 0) * 10000 +
                                (m.groupValues[2].toIntOrNull() ?: 0)
                        }
                        return k.removePrefix("E").toIntOrNull() ?: 0
                    }
                    val candNum = epOrder(ep)
                    val curNum = epOrder(cur.second)
                    if (candAt > curAt ||
                        (candAt == curAt && (candPos > curPos || (candPos == curPos && candNum > curNum)))
                    ) {
                        episodeBest[base] = cand to ep
                    }
                }
            }
        }
        val arr = JSONArray()
        val keys = map.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val entry = map.optJSONObject(id) ?: continue
            // (v1.0.16 P11-06) Progress for a series lives under per-episode
            // keys "<base>#ep:<n>", not the series-level key — attach the
            // FURTHEST episode's position (largest posSec; ties break to
            // the higher episode number) plus its episode label, so the
            // Library card and Continue Watching show real series progress.
            // (v1.0.16 P11-08) No bare-title fallback read: the V1.0.14
            // resume leak was removed from progressGet, and library() must
            // not reintroduce it through its own lookup.
            val baseKey = progressKey(entry.str("url", ""), entry.str("providerName", ""), "")
            val legacyBaseKey = legacyProgressKey(entry.str("url", ""), entry.str("providerName", ""), "")
            var best: JSONObject? = progress.optJSONObject(baseKey)
                ?: (if (legacyBaseKey != baseKey) progress.optJSONObject(legacyBaseKey) else null)
            var bestEp = ""
            for (bk in listOf(baseKey, legacyBaseKey).distinct()) {
                if (bk.isBlank()) continue
                episodeBest[bk]?.let { (cand, candEp) ->
                    // (v2.1.29 E-50) Latest updatedAt wins.
                    val candAt = cand.optLong("updatedAt", 0L)
                    val bestAt = best?.optLong("updatedAt", 0L) ?: -1L
                    if (best == null || candAt >= bestAt) {
                        best = cand
                        bestEp = candEp
                    }
                }
            }
            val prog = best
            if (prog != null) {
                entry.put("progressSec", prog.optInt("posSec", 0))
                entry.put("durationSec", prog.optInt("durSec", 0))
                if (bestEp.isNotBlank()) entry.put("progressEp", bestEp)
            }
            arr.put(entry)
        }
        return JSONObject().put("items", arr)
    }

    /**
     * Set (or remove with status "remove") a library entry. The UI calls
     * this from an explicit bookmark action (details / player / search
     * Plan to Watch button), from the playback-end path (completed, by
     * id), and from the play-start auto-add (watching — v1.0.21 ITEM 8
     * REVERSAL of P11-01 "Playing a title never adds it", per Samim
     * 2026-11-28: watched -> Watching, finished -> Completed).
     *
     * Return contract (fix-combined, library-tabs §3): success returns
     * {"status": <clean status>, "id": <effective id actually stored>}.
     * The id is the collision-suffixed "<id>-<hash>" when a bookmark-id
     * collision forced a suffix, otherwise the plain bookmark id. The
     * bridge (ZaynEngine.librarySet) passes this object through to JS
     * unchanged, so JS can store the effective id in LIB_IDS. Failure
     * (blank url / unknown status) returns {"status": null} with no id;
     * remove returns {"status": null, "id": <id actually removed>}.
     */
    fun librarySet(
        url: String,
        providerName: String,
        status: String,
        title: String,
        type: String,
        poster: String,
        year: String = "",
        syn: String = "",
    ): JSONObject {
        migrateIdentityKeys()
        if (url.isBlank()) return JSONObject().put("status", JSONObject.NULL)
        var id = bookmarkId(url, providerName).toString()
        val legacyId = legacyBookmarkId(url, providerName).toString()
        if (status == "remove") {
            val target = resolveStoredId(id) ?: resolveStoredId(legacyId) ?: id
            store.removeMapEntry(EngineStore.KEY_LIBRARY, target)
            if (legacyId != target) store.removeMapEntry(EngineStore.KEY_LIBRARY, legacyId)
            return JSONObject().put("status", JSONObject.NULL).put("id", target)
        }
        val clean = status.lowercase()
        if (clean !in STATUSES) return JSONObject().put("status", JSONObject.NULL)
        // (v1.0.16 P11-04) A 32-bit bookmark id can collide: if a DIFFERENT
        // title already lives under this id, never silently merge/overwrite
        // it — keep both under a suffixed id and log the collision.
        val existing = store.mapEntry(EngineStore.KEY_LIBRARY, id)
        if (existing != null) {
            val existingTitle = existing.str("title", "")
            if (existingTitle.isNotBlank() && title.isNotBlank() && existingTitle != title) {
                EngineLogger.log("library", "bookmarkId collision id=$id existing='$existingTitle' new='$title' — keeping both")
                id = "$id-${(title.hashCode() and 0x7FFFFFFF)}"
            }
        }
        val now = System.currentTimeMillis()
        // (v2.1.29 E-10) Migrate a legacy-id row for this content.
        val legacyRow = if (legacyId != id) store.mapEntry(EngineStore.KEY_LIBRARY, legacyId) else null
        val kept = store.mapEntry(EngineStore.KEY_LIBRARY, id)
            ?: legacyRow?.takeIf {
                it.str("url", "") == url &&
                    it.str("providerName", "").equals(providerName, ignoreCase = true)
            }
        // (v2.1.29 E-16) Blank caller fields never wipe stored data.
        val entry = JSONObject()
            .put("id", id)
            .put("title", title.ifBlank { kept?.str("title", "") ?: "" })
            .put("type", type.ifBlank { kept?.str("type", "") ?: "" })
            .put("poster", poster.ifBlank { kept?.str("poster", "") ?: "" })
            .put("year", year.ifBlank { kept?.str("year", "") ?: "" })
            .put("syn", syn.ifBlank { kept?.str("syn", "") ?: "" })
            .put("status", clean)
            .put("providerName", providerName.ifBlank { kept?.str("providerName", "") ?: "" })
            .put("url", url)
            .put("addedAt", kept?.optLong("addedAt", now) ?: now)
            .put("updatedAt", now)
        store.putMapEntry(EngineStore.KEY_LIBRARY, id, entry)
        if (kept != null && legacyId != id && legacyRow != null &&
            legacyRow.str("url", "") == url
        ) {
            store.removeMapEntry(EngineStore.KEY_LIBRARY, legacyId)
        }
        return JSONObject().put("status", clean).put("id", id)
    }

    /**
     * (fix-combined, library-tabs §3) Resolve the stored library key
     * for a plain bookmark id. Exact match wins; otherwise fall back to
     * a collision-suffixed key "<id>-<hash>" (v1.0.16 P11-04), so a set
     * by plain id reaches a suffixed row instead of silently no-oping.
     * With several suffixed variants the most recently updated wins —
     * a plain id alone cannot disambiguate them. Returns null when no
     * row exists under the plain id or any suffixed variant.
     */
    private fun resolveStoredId(id: String): String? {
        val map = store.readJsonMap(EngineStore.KEY_LIBRARY)
        if (map.has(id)) return id
        val prefix = "$id-"
        var best: String? = null
        var bestUpdated = Long.MIN_VALUE
        val keys = map.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!k.startsWith(prefix)) continue
            val updated = map.optJSONObject(k)?.optLong("updatedAt", 0) ?: 0
            if (best == null || updated >= bestUpdated) {
                best = k
                bestUpdated = updated
            }
        }
        return best
    }

    /** (v0.2.11) C-16: set a library entry's status by bookmark id —
        the playback-end call carries the id only, no URL. A plain id
        also reaches a collision-suffixed row via resolveStoredId
        (fix-combined); the returned "id" is the stored key actually
        written, so JS learns the effective id. */
    fun librarySetById(id: String, status: String): JSONObject {
        if (status.lowercase() == "remove") {
            val target = resolveStoredId(id) ?: id
            store.removeMapEntry(EngineStore.KEY_LIBRARY, target)
            return JSONObject().put("status", JSONObject.NULL).put("id", target)
        }
        val clean = status.lowercase()
        if (clean !in STATUSES) return JSONObject().put("status", JSONObject.NULL)
        val target = resolveStoredId(id)
            ?: return JSONObject().put("status", JSONObject.NULL)
        val entry = store.mapEntry(EngineStore.KEY_LIBRARY, target)
            ?: return JSONObject().put("status", JSONObject.NULL)
        entry.put("status", clean)
        entry.put("updatedAt", System.currentTimeMillis())
        store.putMapEntry(EngineStore.KEY_LIBRARY, target, entry)
        return JSONObject().put("status", clean).put("id", target)
    }

    /**
     * (v1.0.14 G1) Content key for a resume position: the library
     * bookmark id of the page URL + provider, with an episode suffix
     * when the play is one episode of a series (episodes share the
     * series URL/title, so without the suffix they would share one
     * position). Empty url falls back to the legacy title key.
     */
    fun progressKey(url: String, providerName: String, ep: String): String {
        if (url.isBlank()) return ""
        val base = bookmarkId(url, providerName).toString()
        return if (ep.isBlank()) base else "$base#ep:$ep"
    }

    fun legacyProgressKey(url: String, providerName: String, ep: String): String {
        if (url.isBlank()) return ""
        val base = legacyBookmarkId(url, providerName).toString()
        return if (ep.isBlank()) base else "$base#ep:$ep"
    }

    fun progressGet(title: String, url: String = "", providerName: String = "", ep: String = ""): JSONObject {
        migrateIdentityKeys()
        val key = progressKey(url, providerName, ep)
        if (key.isNotBlank()) {
            var prog = store.mapEntry(EngineStore.KEY_PROGRESS, key)
            if (prog == null) {
                // (v2.1.29 E-10) Legacy-id row: adopt + migrate on read.
                val legacyKey = legacyProgressKey(url, providerName, ep)
                if (legacyKey.isNotBlank() && legacyKey != key) {
                    val legacy = store.mapEntry(EngineStore.KEY_PROGRESS, legacyKey)
                    if (legacy != null) {
                        store.putMapEntry(EngineStore.KEY_PROGRESS, key, legacy)
                        store.removeMapEntry(EngineStore.KEY_PROGRESS, legacyKey)
                        prog = legacy
                    }
                }
            }
            if (prog == null) {
                // (v2.1.43 season fix) Legacy season-less "E<n>"
                // progress is adopted by season 1 only — a later
                // season asking for "S4E1" must never receive
                // season 1's position.
                val legacyEp = Regex("^S1E(\\d+)$").matchEntire(ep)
                    ?.let { "E${it.groupValues[1]}" }
                if (legacyEp != null) {
                    val legacyKey = progressKey(url, providerName, legacyEp)
                    val legacy = store.mapEntry(EngineStore.KEY_PROGRESS, legacyKey)
                    if (legacy != null) {
                        store.putMapEntry(EngineStore.KEY_PROGRESS, key, legacy)
                        store.removeMapEntry(EngineStore.KEY_PROGRESS, legacyKey)
                        prog = legacy
                    }
                }
            }
            if (prog == null && title.isNotBlank()) {
                // One-time legacy migration: a title-keyed entry is
                // ambiguous, but it is the only saved position this
                // content has — adopt it under the content key once,
                // then delete the title key so it can never leak again.
                val legacy = store.mapEntry(EngineStore.KEY_PROGRESS, title)
                if (legacy != null) {
                    store.putMapEntry(EngineStore.KEY_PROGRESS, key, legacy)
                    store.removeMapEntry(EngineStore.KEY_PROGRESS, title)
                    prog = legacy
                }
            }
            return JSONObject()
                .put("posSec", prog?.optInt("posSec", 0) ?: 0)
                .put("durSec", prog?.optInt("durSec", 0) ?: 0)
        }
        val prog = store.mapEntry(EngineStore.KEY_PROGRESS, title)
        return JSONObject()
            .put("posSec", prog?.optInt("posSec", 0) ?: 0)
            .put("durSec", prog?.optInt("durSec", 0) ?: 0)
    }

    fun progressSet(
        title: String,
        posSec: Int,
        durSec: Int,
        url: String = "",
        providerName: String = "",
        poster: String = "",
        ep: String = "",
        syn: String = "",
    ): JSONObject {
        if (title.isBlank()) return JSONObject().put("saved", false)
        // (v1.0.14 G1) Store under the content key when the caller sent
        // an identity; title-only callers keep the legacy title key.
        val key = progressKey(url, providerName, ep).ifBlank { title }
        // (v1.0.19 P18-05) Same rule as the UI's saveProgress, except a
        // finished title keeps a completed marker instead of being deleted:
        // posSec = durSec + completed=true, so Watch History still lists
        // it. CW excludes finished rows (JS cwEntries) and both resume
        // paths guard pos >= dur - 30 -> 0 (JS resumePos; E play-link
        // safeStartSec), so Resume can never resurrect. The 500-row cap
        // (ZaynDatabase PROGRESS_CAP) still prunes oldest-first.
        if (posSec <= 10) {
            // (v2.1.29 E-16) Restarting a finished title and pausing
            // early must not erase its completed/history marker.
            val existing = store.mapEntry(EngineStore.KEY_PROGRESS, key)
            if (existing?.optBoolean("completed", false) == true) {
                return JSONObject().put("saved", true)
            }
            // (v2.1.33) Keep a Remove tombstone until a real position
            // (>10s) overwrites it — deleting it here would let a
            // stale cloud snapshot resurrect the removed row.
            if (existing?.optBoolean("deleted", false) == true) {
                return JSONObject().put("saved", true)
            }
            store.removeMapEntry(EngineStore.KEY_PROGRESS, key)
            return JSONObject().put("saved", true)
        }
        if (durSec > 0 && posSec >= durSec - 30) {
            val now = System.currentTimeMillis()
            val kept = store.mapEntry(EngineStore.KEY_PROGRESS, key)
            store.putMapEntry(
                EngineStore.KEY_PROGRESS,
                key,
                JSONObject()
                    .put("posSec", durSec).put("durSec", durSec)
                    .put("title", title).put("url", url)
                    .put("providerName", providerName)
                    .put("poster", poster.ifBlank { kept?.str("poster", "") ?: "" }).put("ep", ep)
                    .put("syn", syn.ifBlank { kept?.str("syn", "") ?: "" })
                    .put("completed", true)
                    .put("addedAt", kept?.optLong("addedAt", now) ?: now)
                    .put("updatedAt", now),
            )
            return JSONObject().put("saved", true)
        }
        // (v1.0.16 P11-07) addedAt/updatedAt so Watch History can list
        // plays with dates without depending on library membership.
        val now = System.currentTimeMillis()
        val kept = store.mapEntry(EngineStore.KEY_PROGRESS, key)
        store.putMapEntry(
            EngineStore.KEY_PROGRESS,
            key,
            JSONObject()
                .put("posSec", posSec).put("durSec", durSec)
                .put("title", title).put("url", url)
                .put("providerName", providerName)
                .put("poster", poster.ifBlank { kept?.str("poster", "") ?: "" }).put("ep", ep)
                .put("syn", syn.ifBlank { kept?.str("syn", "") ?: "" })
                .put("addedAt", kept?.optLong("addedAt", now) ?: now)
                .put("updatedAt", now),
        )
        // (v2.1.29 E-10) Drop the legacy-id twin after migrating.
        val legacyKey = legacyProgressKey(url, providerName, ep)
        if (legacyKey.isNotBlank() && legacyKey != key) {
            store.removeMapEntry(EngineStore.KEY_PROGRESS, legacyKey)
        }
        return JSONObject().put("saved", true)
    }

    /** (v2.1.29) Clear ALL progress/Continue-Watching rows; the library
     * (bookmarks/history statuses) is untouched. Returns rows cleared. */
    fun clearAllProgress(): Int {
        val all = store.readJsonMap(EngineStore.KEY_PROGRESS)
        var n = 0
        val keys = all.keys()
        while (keys.hasNext()) {
            store.removeMapEntry(EngineStore.KEY_PROGRESS, keys.next())
            n++
        }
        return n
    }

    fun progressAll(): JSONObject {
        migrateIdentityKeys()
        val map = store.readJsonMap(EngineStore.KEY_PROGRESS)
        val out = JSONObject()
        val keys = map.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out.put(k, map.optJSONObject(k))
        }
        return out
    }

    fun clearProgress(title: String, url: String = "", providerName: String = "", ep: String = "") {
        // (v1.0.14 G1) Clear the content key AND the legacy title key, so
        // no stale entry can resurrect the position through the fallback.
        // (v2.1.33) The content key keeps a TOMBSTONE row (posSec 0,
        // deleted=true, fresh updatedAt) instead of vanishing: cloud
        // sync merges progress by updatedAt, so a plain delete was
        // resurrected by the next pull of a stale snapshot — Remove
        // from Continue Watching appeared to do nothing. CW/history
        // builders skip posSec<=0 and progressGet reads 0, so the
        // tombstone is invisible everywhere except the merge.
        val key = progressKey(url, providerName, ep)
        if (key.isNotBlank()) {
            store.putMapEntry(
                EngineStore.KEY_PROGRESS,
                key,
                JSONObject()
                    .put("posSec", 0).put("durSec", 0)
                    .put("title", title).put("url", url)
                    .put("providerName", providerName).put("ep", ep)
                    .put("deleted", true)
                    .put("updatedAt", System.currentTimeMillis()),
            )
        }
        // (v2.1.39) Legacy/title keys are TOMBSTONED, never deleted:
        // mergeRowMap accepts an incoming row whose key is absent
        // locally regardless of age, so a plain delete let a stale
        // cloud snapshot resurrect exactly those rows — some
        // Continue Watching cards could not be removed.
        val now = System.currentTimeMillis()
        fun tombstone(k: String) {
            if (k.isBlank()) return
            val kept = store.mapEntry(EngineStore.KEY_PROGRESS, k)
            store.putMapEntry(
                EngineStore.KEY_PROGRESS,
                k,
                JSONObject()
                    .put("posSec", 0).put("durSec", 0)
                    .put("title", title.ifBlank { kept?.str("title", "") ?: "" })
                    .put("url", url.ifBlank { kept?.str("url", "") ?: "" })
                    .put("providerName", providerName.ifBlank { kept?.str("providerName", "") ?: "" })
                    .put("ep", ep.ifBlank { kept?.str("ep", "") ?: "" })
                    .put("deleted", true)
                    .put("updatedAt", now),
            )
        }
        val legacyKey = legacyProgressKey(url, providerName, ep)
        if (legacyKey.isNotBlank() && legacyKey != key) tombstone(legacyKey)
        if (title.isNotBlank() && store.mapEntry(EngineStore.KEY_PROGRESS, title) != null) {
            tombstone(title)
        }
    }

    /**
     * (v2.1.39) Remove EVERY progress row for one Continue Watching
     * content, whatever key/identity variant it was stored under:
     * content key, legacy key, title key, any episode suffix, rows
     * with a blank url (legacy title-keyed rows — the old UI remove
     * refused blank urls outright, so those cards never removed),
     * and provider-name case/blank variants. Each matched row is
     * tombstoned (deleted=true, fresh updatedAt) so cloud/profile
     * sync merges keep the removal instead of resurrecting it.
     * Returns rows tombstoned.
     */
    fun clearProgressContent(title: String, url: String = "", providerName: String = ""): Int {
        migrateIdentityKeys()
        if (title.isBlank() && url.isBlank()) return 0
        val now = System.currentTimeMillis()
        val map = store.readJsonMap(EngineStore.KEY_PROGRESS)
        val bases = mutableSetOf<String>()
        if (url.isNotBlank()) {
            bases.add(bookmarkId(url, providerName).toString())
            bases.add(legacyBookmarkId(url, providerName).toString())
        }
        fun providerMatches(rowProvider: String): Boolean =
            providerName.isBlank() || rowProvider.isBlank() ||
                rowProvider.equals(providerName, ignoreCase = true)
        var n = 0
        val keys = map.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val row = map.optJSONObject(k) ?: continue
            val rowUrl = row.str("url", "")
            val rowTitle = row.str("title", "")
            val rowProvider = row.str("providerName", "")
            val base = k.substringBefore("#ep:")
            val match = when {
                base in bases -> true
                url.isNotBlank() && rowUrl == url && providerMatches(rowProvider) -> true
                rowUrl.isBlank() && title.isNotBlank() && rowTitle == title &&
                    providerMatches(rowProvider) -> true
                k == title && title.isNotBlank() -> true
                else -> false
            }
            if (!match) continue
            store.putMapEntry(
                EngineStore.KEY_PROGRESS,
                k,
                JSONObject()
                    .put("posSec", 0).put("durSec", 0)
                    .put("title", rowTitle.ifBlank { title })
                    .put("url", rowUrl.ifBlank { url })
                    .put("providerName", rowProvider.ifBlank { providerName })
                    .put("ep", row.str("ep", ""))
                    .put("deleted", true)
                    .put("updatedAt", now),
            )
            n++
        }
        // Tombstone the canonical bare keys even when absent, so a
        // stale snapshot row under them loses the merge.
        for (base in bases) {
            if (store.mapEntry(EngineStore.KEY_PROGRESS, base) == null) {
                store.putMapEntry(
                    EngineStore.KEY_PROGRESS,
                    base,
                    JSONObject()
                        .put("posSec", 0).put("durSec", 0)
                        .put("title", title).put("url", url)
                        .put("providerName", providerName).put("ep", "")
                        .put("deleted", true)
                        .put("updatedAt", now),
                )
                n++
            }
        }
        return n
    }
}
