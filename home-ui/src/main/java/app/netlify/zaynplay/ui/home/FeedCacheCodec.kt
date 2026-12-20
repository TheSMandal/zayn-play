package app.netlify.zaynplay.ui.home

import org.json.JSONArray
import org.json.JSONObject

/**
 * (v2.1.74) Disk home-feed cache codec, shared by Home + Browse so
 * both paint the same stale feed instantly at cold start / tab
 * switch and refresh behind it. The store (EngineStore) keys the
 * file by active profile + provider key; this codec only turns
 * parsed sections into JSON and back. Every field is a real parsed
 * value — nothing is invented on decode (missing = blank/absent,
 * exactly like the feed parser).
 */
object FeedCacheCodec {

    // Retained-size bounds: a hostile/huge catalog must not turn
    // the disk cache (or its decode) into unbounded memory. A
    // truncated encode is honestly marked incomplete so the next
    // visit refreshes behind the paint instead of trusting it.
    const val MAX_SECTIONS = 512
    const val MAX_ITEMS = 20_000

    data class Entry(
        val sections: List<HomeSection>,
        val atMs: Long,
        val complete: Boolean,
        val gen: Long,
    )

    fun encode(
        providerKey: String,
        sections: List<HomeSection>,
        atMs: Long,
        complete: Boolean = true,
        gen: Long = 0L,
    ): String {
        var truncated = sections.size > MAX_SECTIONS
        var itemBudget = MAX_ITEMS
        var writtenItems = 0
        val secs = JSONArray()
        for (sec in sections.take(MAX_SECTIONS)) {
            if (itemBudget <= 0) { truncated = true; break }
            val take = sec.items.take(itemBudget)
            if (take.size < sec.items.size) truncated = true
            itemBudget -= take.size
            writtenItems += take.size
            val items = JSONArray()
            for (item in take) items.put(itemToJson(item))
            secs.put(
                JSONObject()
                    .put("name", sec.name)
                    .put("index", sec.index)
                    .put("occurrence", sec.occurrence)
                    .put("page", sec.page)
                    .put("hasNext", sec.hasNext)
                    .put("items", items),
            )
        }
        return JSONObject()
            .put("v", 1)
            .put("providerKey", providerKey)
            .put("at", atMs)
            // Completeness identity for the store's monotonic
            // write guard: a partial (stale-at) write must never
            // replace a newer complete feed, and a same-load
            // fewer-items write must never replace the fuller
            // retry merge of that same generation.
            .put("complete", complete && !truncated)
            .put("gen", gen)
            .put("items", writtenItems)
            .put("sections", secs)
            .toString()
    }

    /** Decoded entry incl. completeness, or null on mismatch. */
    fun decodeEntry(json: String?, providerKey: String): Entry? {
        if (json.isNullOrBlank()) return null
        return try {
            val root = JSONObject(json)
            if (root.str("providerKey", "") != providerKey) return null
            val arr = root.optJSONArray("sections") ?: return null
            val sections = mutableListOf<HomeSection>()
            var itemBudget = MAX_ITEMS
            for (i in 0 until minOf(arr.length(), MAX_SECTIONS)) {
                if (itemBudget <= 0) break
                val sec = arr.optJSONObject(i) ?: continue
                val itemsArr = sec.optJSONArray("items") ?: continue
                val items = mutableListOf<HomeItem>()
                for (j in 0 until minOf(itemsArr.length(), itemBudget)) {
                    val o = itemsArr.optJSONObject(j) ?: continue
                    itemFromJson(o)?.let { items.add(it) }
                }
                if (items.isEmpty()) continue
                val distinct = items.distinctBy { it.id }
                itemBudget -= distinct.size
                sections.add(
                    HomeSection(
                        name = sec.str("name", ""),
                        items = distinct,
                        index = sec.optInt("index", -1),
                        occurrence = sec.optInt("occurrence", 0),
                        page = sec.optInt("page", 1),
                        hasNext = sec.optBoolean("hasNext", true),
                    ),
                )
            }
            if (sections.isEmpty()) return null
            Entry(
                sections = sections,
                atMs = root.optLong("at", 0L),
                // Legacy files without the flag predate partial
                // marking; their stale-at timestamps still govern.
                complete = root.optBoolean("complete", true),
                gen = root.optLong("gen", 0L),
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Decoded (sections, atMs), or null on any mismatch/corruption:
     * a cache for another provider must never paint under this tab. */
    fun decode(json: String?, providerKey: String): Pair<List<HomeSection>, Long>? =
        decodeEntry(json, providerKey)?.let { it.sections to it.atMs }

    /** Item list codec for navigation payloads (See All tapped
     * items): same real fields as the disk cache, capped by the
     * caller so a saved-state bundle stays small. */
    fun encodeItems(items: List<HomeItem>): String {
        val arr = JSONArray()
        for (item in items) arr.put(itemToJson(item))
        return arr.toString()
    }

    fun decodeItems(json: String?): List<HomeItem> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val out = mutableListOf<HomeItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                itemFromJson(o)?.let { out.add(it) }
            }
            out.distinctBy { it.id }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun itemToJson(item: HomeItem): JSONObject {
        val headers = JSONObject()
        for ((k, v) in item.posterHeaders) headers.put(k, v)
        return JSONObject()
            .put("id", item.id).put("title", item.title).put("type", item.type)
            .put("poster", item.poster).put("year", item.year)
            .put("rating", item.rating ?: JSONObject.NULL)
            .put("url", item.url).put("apiName", item.apiName)
            .put("providerName", item.providerName).put("mainUrl", item.mainUrl)
            .put("posterHeaders", headers)
            .put("rawType", item.rawType).put("quality", item.quality)
            .put("repoId", item.repoId)
            .put("providerIconUrl", item.providerIconUrl)
            .put("providerPluginName", item.providerPluginName)
            .put("backgroundPoster", item.backgroundPoster)
    }

    private fun clean(v: String): String =
        if (v.trim().equals("null", ignoreCase = true)) "" else v

    private fun itemFromJson(o: JSONObject): HomeItem? {
        val url = clean(o.str("url", ""))
        val id = clean(o.str("id", ""))
        if (url.isBlank() && id.isBlank()) return null
        val headers = mutableMapOf<String, String>()
        val h = o.optJSONObject("posterHeaders")
        if (h != null) {
            val keys = h.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = h.optString(k, "")
                if (k.isNotBlank() && v.isNotBlank()) headers[k] = v
            }
        }
        return HomeItem(
            id = id.ifBlank { "${clean(o.str("apiName", ""))}|$url" },
            title = clean(o.str("title", "")),
            type = clean(o.str("type", "movie")).ifBlank { "movie" },
            poster = if (o.isNull("poster")) "" else clean(o.str("poster", "")),
            year = if (o.isNull("year")) "" else clean(o.str("year", "")),
            rating = if (o.isNull("rating")) null
                else o.optDouble("rating").takeIf { !it.isNaN() },
            url = url,
            apiName = clean(o.str("apiName", "")),
            providerName = clean(o.str("providerName", "")),
            mainUrl = clean(o.str("mainUrl", "")),
            posterHeaders = headers,
            rawType = clean(o.str("rawType", "")),
            quality = clean(o.str("quality", "")),
            repoId = clean(o.str("repoId", "")),
            providerIconUrl = clean(o.str("providerIconUrl", "")),
            providerPluginName = clean(o.str("providerPluginName", "")),
            backgroundPoster = if (o.isNull("backgroundPoster")) "" else clean(o.str("backgroundPoster", "")),
        )
    }
}
