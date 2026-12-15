package app.netlify.zaynplay.ui.browse

import app.netlify.zaynplay.ui.home.CwEntry
import app.netlify.zaynplay.ui.home.HomeItem
import org.json.JSONArray
import org.json.JSONObject

/**
 * (Phase 2 native Browse) Models + navigation types for the Browse screens.
 *
 * Mirrors the audit (BROWSE-AUDIT.md §13.1): one ViewModel with per-screen
 * state slices, a hand-rolled back stack mirroring ZP_BACK (max 50, one
 * step per Back press, clean pop — the deliberate Q11 deviation from the
 * WebView data-go="home" forward-push quirk), and the same HomeItem model
 * reused from :home-ui (no second item type).
 *
 * Q1 (coordinator decision): there is NO categories/genres screen in the
 * app today, so there is no Categories destination here — List parity +
 * display-only details genre chips IS the whole of genre browsing.
 * Q6: hand-rolled state machine, no navigation-compose.
 * Q12: (Phase 6) superseded — no flag; Browse is always native.
 */

/** Navigation out of Compose Browse into the other native screens. */
sealed class BrowseNav {
    /** Play via the native player starter (MainActivity) — never call `play` directly. */
    data class Play(
        val item: HomeItem,
        val resumeSec: Int,
        val episodeData: String? = null,
        val episodeKey: String = "",
        /** (v2.1.29) Full episode list + index of the played episode,
         * for the player's episodes panel / next-episode (seam:
         * MainActivity consumes both). Empty/-1 for movies and for
         * plays that never opened Details. */
        val episodes: List<EpisodeRow> = emptyList(),
        val episodeIndex: Int = -1,
    ) : BrowseNav()

    data class PlayCw(val entry: CwEntry) : BrowseNav()
    /** Detour routes only: "home" | "settings" | "downloads". Browse routes stay in Compose. */
    data class Go(val route: String) : BrowseNav()
}

/** A Browse destination. Encodable to JSON for process-death restore. */
sealed class BrowseDestination {
    object Search : BrowseDestination()
    object ProviderSearch : BrowseDestination()
    data class Details(val item: HomeItem) : BrowseDestination()
    data class List(
        val kind: String, // "trending" | "series" | "movies" | "cw" | "section|<sectionName>" (v2.1.29: by NAME, never raw index)
        val providerKey: String,
        val sectionIndex: Int = -1,
        val sectionName: String = "",
    ) : BrowseDestination()

    object Library : BrowseDestination()

    fun encode(): JSONObject = when (this) {
        is Search -> JSONObject().put("t", "search")
        is ProviderSearch -> JSONObject().put("t", "psearch")
        is Details -> JSONObject().put("t", "details").put("item", itemToJson(item))
        is List -> JSONObject().put("t", "list").put("kind", kind)
            .put("providerKey", providerKey).put("sectionIndex", sectionIndex)
            .put("sectionName", sectionName)

        is Library -> JSONObject().put("t", "library")
    }

    companion object {
        fun decode(o: JSONObject): BrowseDestination? = when (o.optString("t", "")) {
            "search" -> Search
            "psearch" -> ProviderSearch
            "library" -> Library
            "details" -> o.optJSONObject("item")?.let { Details(itemFromJson(it)) }
            "list" -> List(
                o.optString("kind", ""),
                o.optString("providerKey", ""),
                o.optInt("sectionIndex", -1),
                o.optString("sectionName", ""),
            )

            else -> null
        }

        fun encodeStack(stack: kotlin.collections.List<BrowseDestination>): String {
            val arr = JSONArray()
            stack.forEach { arr.put(it.encode()) }
            return arr.toString()
        }

        fun decodeStack(s: String): kotlin.collections.List<BrowseDestination> {
            return try {
                val arr = JSONArray(s)
                (0 until arr.length()).mapNotNull { decode(arr.optJSONObject(it) ?: return@mapNotNull null) }
            } catch (e: Exception) {
                emptyList()
            }
        }
    }
}

fun itemToJson(item: HomeItem): JSONObject = JSONObject()
    .put("id", item.id).put("title", item.title).put("type", item.type)
    .put("poster", item.poster).put("year", item.year)
    .put("rating", item.rating ?: JSONObject.NULL).put("url", item.url)
    .put("apiName", item.apiName).put("providerName", item.providerName)
    .put("mainUrl", item.mainUrl)

fun itemFromJson(o: JSONObject): HomeItem = HomeItem(
    id = o.optString("id", ""),
    title = o.optString("title", ""),
    type = o.optString("type", "movie"),
    poster = if (o.isNull("poster")) "" else o.optString("poster", ""),
    year = if (o.isNull("year")) "" else o.optString("year", ""),
    rating = if (o.isNull("rating")) null else o.optDouble("rating").takeIf { !it.isNaN() },
    url = o.optString("url", ""),
    apiName = o.optString("apiName", ""),
    providerName = o.optString("providerName", ""),
    mainUrl = o.optString("mainUrl", ""),
)

/** Healed-titles store bridge (Q4 decision (i)): the store lives in the
 * native EngineStore (`healedTitles` setting, key `prov|url`, max 500)
 * since Phase 6 (was WebView localStorage `zayn-healed-titles`).
 * MainActivity implements this from the settings snapshot. */
interface HealedTitlesBridge {
    /** Whole store as JSON (`prov|url` → {t, s, ty, at}), or null when unreadable. */
    suspend fun readAll(): JSONObject?

    /** Merge one entry (never stores a blank heal over a real value — the
     * merge runs in JS, mirroring saveHealedTitle). Fire-and-forget. */
    fun write(provider: String, url: String, title: String, syn: String, type: String)
}

data class HealedEntry(val title: String, val syn: String, val type: String, val at: Long)

data class CastMember(val name: String, val image: String, val role: String)

data class EpisodeRow(
    val data: String,
    val name: String,
    val season: Int?,
    val episode: Int?,
    val posterUrl: String,
    val score: Double?,
    val description: String,
    val dub: String?,
)

/** Parsed `details` reply for one title. */
data class DetailsData(
    val item: HomeItem,
    val syn: String,
    val cast: List<CastMember>,
    val episodes: List<EpisodeRow>,
    val seasonNames: Map<Int, String>,
    val recommendations: List<HomeItem>,
    val genres: List<String>,
    val trailer: String?,
    val data: String,
    val loading: Boolean,
    val fingerprint: String,
    /** "all" | season number as string | "other". */
    val seasonSel: String = "all",
    /** (v2.1.29 Bug 21) Details fetch failure, shown honestly with a
     * retry — never disguised as "No description/cast/episodes". */
    val error: String? = null,
)

/** One library entry (`library` arm reply + attached progress). */
data class LibraryEntry(
    val id: String,
    val title: String,
    val type: String,
    val poster: String,
    val year: String,
    val syn: String,
    val status: String,
    val providerName: String,
    val url: String,
    val addedAt: Long,
    val updatedAt: Long,
    val progressSec: Int,
    val durationSec: Int,
    val progressEp: String,
)

/** One Watch History row (from progressAll, finished included). */
data class HistoryEntry(
    val base: String,
    val title: String,
    val url: String,
    val providerName: String,
    val poster: String,
    val posSec: Int,
    val durSec: Int,
    val ep: String,
    val updatedAt: Long,
)

// ---- search matcher (JS searchMatch, HTML :7791-7819) ----

/** Lowercase, strip punctuation incl. the Bengali range U+0980–U+09FF. */
fun normSearchWords(s: String): List<String> {
    val cleaned = s.lowercase()
        .map { c -> if (c.isLetterOrDigit() || c in '\u0980'..'\u09ff') c else ' ' }
        .joinToString("")
    return cleaned.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
}

fun searchLev(a: String, b: String): Int {
    if (a == b) return 0
    val m = a.length
    val n = b.length
    if (m == 0) return n
    if (n == 0) return m
    var prev = IntArray(n + 1) { it }
    var cur = IntArray(n + 1)
    for (i in 1..m) {
        cur[0] = i
        for (j in 1..n) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
        }
        val tmp = prev
        prev = cur
        cur = tmp
    }
    return prev[n]
}

/** Whole-query squash substring, else every query word must prefix-match or
 * be within Levenshtein distance 1 (word ≥ 4 chars) / 2 (word ≥ 7) of a title word. */
fun searchMatch(query: String, title: String): Boolean {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return true
    val t = title.lowercase()
    if (t.replace(Regex("\\s+"), "").contains(q.replace(Regex("\\s+"), ""))) return true
    val qWords = normSearchWords(q)
    val tWords = normSearchWords(t)
    if (qWords.isEmpty()) return true
    return qWords.all { qw ->
        tWords.any { tw ->
            tw.startsWith(qw) || (qw.length >= 4 && searchLev(qw, tw) <= 1) ||
                (qw.length >= 7 && searchLev(qw, tw) <= 2)
        }
    }
}

/** JS typeLabelFor (HTML :6967-6972): series/movie mapping, unknown → movie. */
fun mapBrowseType(raw: String): String = when (raw) {
    "series", "movie" -> raw
    "TvSeries", "Anime", "Cartoon", "OVA", "AsianDrama" -> "series"
    "Movie", "AnimeMovie" -> "movie"
    else -> "movie"
}

/**
 * hasRealEpisodes (HTML :4727-4747): REAL episodes iff ≥ 2 episodes, OR any
 * episode carries a season number, an episode number, or a name of its own
 * different from the title. A one-item "episode" list whose single row IS
 * the movie's own title is NOT real episodes.
 */
fun hasRealEpisodes(episodes: List<EpisodeRow>, title: String): Boolean {
    if (episodes.size >= 2) return true
    val ep = episodes.firstOrNull() ?: return false
    if (ep.season != null || ep.episode != null) return true
    return ep.name.isNotBlank() && ep.name != title
}

fun formatMmss(totalSec: Int): String {
    // (v2.1.29 Bug 38) Past one hour: h:mm:ss, never "90:00".
    val s = totalSec % 60
    if (totalSec >= 3600) return "%d:%02d:%02d".format(totalSec / 3600, totalSec % 3600 / 60, s)
    return "%d:%02d".format(totalSec / 60, s)
}

/** "48m left" / "1h 5m left" / "30s left" — the remaining-time pill on the CW long-press card (v2.1.23 Fix 13). */
fun formatRemaining(remainingSec: Int): String {
    if (remainingSec >= 3600) return "${remainingSec / 3600}h ${remainingSec % 3600 / 60}m left"
    if (remainingSec >= 60) return "${remainingSec / 60}m left"
    return "${remainingSec}s left"
}
