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

    fun encode(
        providerKey: String,
        sections: List<HomeSection>,
        atMs: Long,
        complete: Boolean = true,
        gen: Long = 0L,
    ): String {
        val secs = JSONArray()
        for (sec in sections) {
            val items = JSONArray()
            for (item in sec.items) items.put(itemToJson(item))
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
            .put("complete", complete)
            .put("gen", gen)
            .put("items", sections.sumOf { it.items.size })
            .put("sections", secs)
            .toString()
    }

    /** Decoded (sections, atMs), or null on any mismatch/corruption:
     * a cache for another provider must never paint under this tab. */
    fun decode(json: String?, providerKey: String): Pair<List<HomeSection>, Long>? {
        if (json.isNullOrBlank()) return null
        return try {
            val root = JSONObject(json)
            if (root.str("providerKey", "") != providerKey) return null
            val arr = root.optJSONArray("sections") ?: return null
            val sections = mutableListOf<HomeSection>()
            for (i in 0 until arr.length()) {
                val sec = arr.optJSONObject(i) ?: continue
                val itemsArr = sec.optJSONArray("items") ?: continue
                val items = mutableListOf<HomeItem>()
                for (j in 0 until itemsArr.length()) {
                    val o = itemsArr.optJSONObject(j) ?: continue
                    itemFromJson(o)?.let { items.add(it) }
                }
                if (items.isEmpty()) continue
                sections.add(
                    HomeSection(
                        name = sec.str("name", ""),
                        items = items.distinctBy { it.id },
                        index = sec.optInt("index", -1),
                        occurrence = sec.optInt("occurrence", 0),
                        page = sec.optInt("page", 1),
                        hasNext = sec.optBoolean("hasNext", true),
                    ),
                )
            }
            if (sections.isEmpty()) return null
            sections to root.optLong("at", 0L)
        } catch (e: Exception) {
            null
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
