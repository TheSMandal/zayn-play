package app.netlify.zaynplay.ui.browse

import app.netlify.zaynplay.ui.home.CwEntry
import app.netlify.zaynplay.ui.home.HomeItem
import org.json.JSONArray
import org.json.JSONObject
import app.netlify.zaynplay.ui.home.str
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
        /** (v2.1.44) Details long-press "Play in external player":
         * force the external-player leg for THIS play only, whatever
         * the saved player setting says. The setting is untouched. */
        val forceExternal: Boolean = false,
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
        // "section" | "trending" | "series" | "movies" | "cw" |
        // "filter" | "topic|<...>" (legacy "section|<name>" still
        // decodes; see BrowseViewModel legacy handling).
        val kind: String,
        // Exact provider identity repoId|name of the tapped rail.
        val providerKey: String,
        // Raw section index + name + occurrence: the exact rail.
        val sectionIndex: Int = -1,
        val sectionName: String = "",
        val occurrence: Int = 0,
        // Last page the tapped rail had loaded + its hasNext, so
        // pagination continues instead of restarting/skipping.
        val page: Int = 1,
        val hasNext: Boolean? = null,
        // Tapped items for instant paint (never a substitute
        // section's items).
        val items: kotlin.collections.List<HomeItem> = emptyList(),
        val title: String = "",
    ) : BrowseDestination()

    object Library : BrowseDestination()

    fun encode(): JSONObject = when (this) {
        is Search -> JSONObject().put("t", "search")
        is ProviderSearch -> JSONObject().put("t", "psearch")
        is Details -> JSONObject().put("t", "details").put("item", itemToJson(item))
        is List -> {
            // Cap encoded tapped items so a saved-state bundle
            // stays small; if truncation drops later pages'
            // items, reset the encoded page to 1 so pagination
            // refetches (deduped) instead of skipping pages.
            val capped = items.take(MAX_ENCODED_LIST_ITEMS)
            val encodedPage = if (capped.size < items.size && page > 1) 1 else page
            val itemsArr = JSONArray()
            capped.forEach { itemsArr.put(itemToJson(it)) }
            JSONObject().put("t", "list").put("kind", kind)
                .put("providerKey", providerKey).put("sectionIndex", sectionIndex)
                .put("sectionName", sectionName)
                .put("occurrence", occurrence)
                .put("page", encodedPage)
                .put("hasNext", when (hasNext) { true -> 1; false -> 0; null -> -1 })
                .put("items", itemsArr)
                .put("title", title)
        }

        is Library -> JSONObject().put("t", "library")
    }

    companion object {
        const val MAX_ENCODED_LIST_ITEMS = 300

        fun decode(o: JSONObject): BrowseDestination? = when (o.str("t", "")) {
            "search" -> Search
            "psearch" -> ProviderSearch
            "library" -> Library
            "details" -> o.optJSONObject("item")?.let { Details(itemFromJson(it)) }
            "list" -> List(
                kind = o.str("kind", ""),
                providerKey = o.str("providerKey", ""),
                sectionIndex = o.optInt("sectionIndex", -1),
                sectionName = o.str("sectionName", ""),
                occurrence = o.optInt("occurrence", 0),
                page = o.optInt("page", 1).coerceAtLeast(1),
                hasNext = when (o.optInt("hasNext", -1)) {
                    1 -> true
                    0 -> false
                    else -> null
                },
                items = o.optJSONArray("items")?.let { arr ->
                    (0 until minOf(arr.length(), MAX_ENCODED_LIST_ITEMS))
                        .mapNotNull { i ->
                            arr.optJSONObject(i)?.let { itemFromJson(it) }
                        }
                } ?: emptyList(),
                title = o.str("title", ""),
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

fun itemToJson(item: HomeItem): JSONObject {
    val headers = JSONObject()
    for ((k, v) in item.posterHeaders) headers.put(k, v)
    return JSONObject()
        .put("id", item.id).put("title", item.title).put("type", item.type)
        .put("poster", item.poster).put("year", item.year)
        .put("rating", item.rating ?: JSONObject.NULL).put("url", item.url)
        .put("apiName", item.apiName).put("providerName", item.providerName)
        .put("mainUrl", item.mainUrl)
        .put("rawType", item.rawType).put("quality", item.quality)
        // (v2.1.74) Repo identity + poster headers survive process
        // death, so a restored Details still resolves in its repo.
        .put("repoId", item.repoId)
        .put("providerIconUrl", item.providerIconUrl)
        .put("providerPluginName", item.providerPluginName)
        .put("backgroundPoster", item.backgroundPoster)
        .put("posterHeaders", headers)
}

/** (v2.1.34) Literal "null" in restored/provider JSON is absent,
 * never a title/poster/url shown or fetched. */
private fun cleanNullStr(v: String): String =
    if (v.trim().equals("null", ignoreCase = true)) "" else v

fun itemFromJson(o: JSONObject): HomeItem {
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
        id = cleanNullStr(o.str("id", "")),
        title = cleanNullStr(o.str("title", "")),
        type = cleanNullStr(o.str("type", "movie")).ifBlank { "movie" },
        poster = if (o.isNull("poster")) "" else cleanNullStr(o.str("poster", "")),
        year = if (o.isNull("year")) "" else cleanNullStr(o.str("year", "")),
        rating = if (o.isNull("rating")) null else o.optDouble("rating").takeIf { !it.isNaN() },
        url = cleanNullStr(o.str("url", "")),
        apiName = cleanNullStr(o.str("apiName", "")),
        providerName = cleanNullStr(o.str("providerName", "")),
        mainUrl = cleanNullStr(o.str("mainUrl", "")),
        posterHeaders = headers,
        rawType = cleanNullStr(o.str("rawType", "")),
        quality = cleanNullStr(o.str("quality", "")),
        repoId = cleanNullStr(o.str("repoId", "")),
        providerIconUrl = cleanNullStr(o.str("providerIconUrl", "")),
        providerPluginName = cleanNullStr(o.str("providerPluginName", "")),
        backgroundPoster = if (o.isNull("backgroundPoster")) "" else cleanNullStr(o.str("backgroundPoster", "")),
    )
}

/** Healed-titles store bridge (Q4 decision (i)): the store lives in the
 * native EngineStore (`healedTitles` setting, key `prov|url`, max 2000)
 * since Phase 6 (was WebView localStorage `zayn-healed-titles`).
 * MainActivity implements this from the settings snapshot. */
interface HealedTitlesBridge {
    /** Whole store as JSON (`prov|url` → {t, s, ty, p, b, at}; `p`
     * poster added v2.1.96, `b` backdrop added v2.2.6, both
     * absent in older entries), or null. */
    suspend fun readAll(): JSONObject?

    /** Merge one entry (never stores a blank heal over a real value — the
     * merge runs in JS, mirroring saveHealedTitle). Fire-and-forget. */
    fun write(provider: String, url: String, title: String, syn: String, type: String, poster: String = "", backdrop: String = "")
}

data class HealedEntry(val title: String, val syn: String, val type: String, val at: Long, val poster: String = "", val backdrop: String = "")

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
    /** (v2.1.34) Real episode runtime in minutes (engine `runTime`);
     * null = provider gave none, row hides it. Default keeps every
     * other constructor compiling. */
    val runTimeMin: Int? = null,
    /** (v2.1.34) Real air date, epoch ms (engine `date`); null = absent. */
    val dateMs: Long? = null,
) {
    /**
     * (v2.1.43 season fix) Progress/resume identity MUST carry the
     * season: the old "E<n>" key made S4E1 and S1E1 the same content
     * everywhere it was used (resume position, watch state, last-link
     * reuse, failed-URL memory, server stash), so a later season
     * inherited season 1's state. Season-less rows keep "E<n>".
     */
    fun progressKey(): String = when {
        episode == null -> ""
        season != null -> "S${season}E${episode}"
        else -> "E${episode}"
    }

    /** Real air year of THIS episode (UTC), or null when the
     * provider gave no date — never the series' first-season year. */
    fun airYear(): Int? {
        val ms = dateMs ?: return null
        if (ms <= 0) return null
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = ms
        return cal.get(java.util.Calendar.YEAR).takeIf { it in 1900..2100 }
    }
}


/** (v2.1.38) Live download state for one episode (or the movie,
 * key "movie"), matched to the engine row by deterministic id. */
data class EpisodeDownloadState(
    val id: String,
    val status: String, // queued|downloading|paused|done|failed
    val pct: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val error: String = "",
)

/** (v2.1.38) Whole-season queueing progress while episodes are
 * being added one by one (each add resolves that episode's links). */
data class SeasonDownloadUi(
    val active: Boolean,
    val label: String,
    val total: Int,
    val added: Int,
    val skipped: Int,
    val failed: Int,
    val currentLabel: String,
)

/** (v2.1.38) One downloadable server/quality option (movie sheet). */
data class DownloadLinkOption(
    val source: String,
    val quality: Int,
    val qualityLabel: String,
)

data class MovieDownloadSheetUi(
    val loading: Boolean = true,
    val error: String? = null,
    val options: List<DownloadLinkOption> = emptyList(),
    val selectedSource: String = "",
    val selectedQuality: Int = 0,
    val starting: Boolean = false,
    // (v2.8.9) Same sheet for movie / episode / season:
    // kind = "movie" | "episode" | "season"; titleLabel is
    // the episode/season label shown under the title.
    val kind: String = "movie",
    val titleLabel: String = "",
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
    /** (v2.1.34) Real runtime in minutes (engine `duration`, movie or
     * typical episode length); null = absent, meta line hides it. */
    val durationMin: Int? = null,
    /** (v2.1.34) Age/content rating (e.g. "PG-13", "TV-MA"); "" = absent. */
    val contentRating: String = "",
    /** (v2.1.34) Provider says not released yet. */
    val comingSoon: Boolean = false,
    /** (v2.1.34) "Completed" / "Ongoing" (engine `showStatus`); "" = absent. */
    val showStatus: String = "",
    /** (v2.1.34) Preformatted next-airing line (engine `nextAiring`);
     * "" = absent. Formatted in parseDetails so the screen stays dumb. */
    val nextAiringText: String = "",
    /** (v2.1.34) Wide backdrop (engine `backgroundPosterUrl`); "" = use poster. */
    val backgroundPoster: String = "",
    /** (v2.1.34) Title logo image (engine `logoUrl`); "" = absent.
     * Parsed/stored; not rendered yet — PosterImage crops onto an
     * opaque tile, which would mangle a transparent logo. */
    val logoUrl: String = "",
    /** (v2.1.34) Alternate titles: engName + japName + synonyms,
     * deduped and never repeating the main title. Empty = absent. */
    val synonyms: List<String> = emptyList(),
)

/** "2h 15m" / "2h" / "45m" from real minutes; null when absent/invalid. */
fun formatRuntimeMin(minutes: Int?): String? {
    val m = minutes ?: return null
    if (m <= 0) return null
    val h = m / 60
    val rest = m % 60
    return when {
        h > 0 && rest > 0 -> "${h}h ${rest}m"
        h > 0 -> "${h}h"
        else -> "${rest}m"
    }
}

/** "12 Jan 2027" from epoch ms; null when absent or implausible
 * (outside 1950..2100 — a seconds value read as ms lands in 1970). */
fun formatAirDate(ms: Long?): String? {
    val v = ms ?: return null
    if (v < -631_152_000_000L || v > 4_102_444_800_000L) return null
    return try {
        SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(v))
    } catch (e: Exception) {
        null
    }
}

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
    /** (v2.1.75) Real provider icon identity (engine-stamped). */
    val providerIconUrl: String = "",
    val providerPluginName: String = "",
    /** (plugin-auto round) Engine-stamped repo/api identity. */
    val repoId: String = "",
    val apiName: String = "",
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

// (v2.6.5 perf) Precompiled once: normSearchWords/searchMatch run
// per title per keystroke and per streamed search publish, and
// each call used to compile this Regex again.
private val SEARCH_WHITESPACE_REGEX = Regex("\\s+")

/** Lowercase, strip punctuation incl. the Bengali range U+0980–U+09FF. */
fun normSearchWords(s: String): List<String> {
    val cleaned = buildString(s.length) {
        for (c in s.lowercase()) {
            append(if (c.isLetterOrDigit() || c in '\u0980'..'\u09ff') c else ' ')
        }
    }
    return cleaned.trim().split(SEARCH_WHITESPACE_REGEX).filter { it.isNotEmpty() }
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
    if (t.replace(SEARCH_WHITESPACE_REGEX, "")
            .contains(q.replace(SEARCH_WHITESPACE_REGEX, ""))
    ) return true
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

// ---- search ranking (v2.1.76) ----

/** Normalized phrase: lowercase, punctuation → single spaces
 * (normSearchWords), so "Spider-Man", "spider  man" and
 * "SPIDER MAN!" all compare equal. */
fun normSearchPhrase(s: String): String = normSearchWords(s).joinToString(" ")

/**
 * Relevance tier of one title for one query (lower = better):
 *  0 exact title match (normalized, space/punctuation-squashed,
 *    or the title plus only a trailing year, e.g. "Dune (2021)"
 *    for "dune")
 *  1 title starts with the query
 *  2 query phrase inside the title at a word boundary, whole
 *    ("the dune part" for "dune")
 *  3 query phrase starts at a word boundary inside the title
 *    ("the batman" for "bat", "the dune part" for "dune par")
 *  4 query is a plain substring of the title
 *  5 similar only (searchMatch: per-word prefix / small typo)
 *  6 other (provider-returned but no title relation; blank
 *    titles land here too — never promoted on a guess)
 */
fun searchTitleRank(query: String, title: String): Int {
    val q = normSearchPhrase(query)
    if (q.isEmpty()) return 6
    return searchTitleRankNorm(q, q.replace(" ", ""), query, title)
}

private fun searchTitleRankNorm(
    q: String,
    qSquashed: String,
    rawQuery: String,
    title: String,
): Int {
    val tWords = normSearchWords(title)
    if (tWords.isEmpty()) return 6
    val t = tWords.joinToString(" ")
    val tSquashed = t.replace(" ", "")
    // Trailing-year form: "dune 2021" counts exact for "dune"
    // (providers commonly suffix the year). Only a real 19xx/20xx
    // final word is stripped, and only for the exact tier.
    val last = tWords.last()
    val yearStripped = if (
        tWords.size > 1 && last.length == 4 && last.all { it.isDigit() } &&
        (last.startsWith("19") || last.startsWith("20"))
    ) {
        tWords.dropLast(1).joinToString(" ")
    } else {
        t
    }
    if (t == q || tSquashed == qSquashed || yearStripped == q ||
        yearStripped.replace(" ", "") == qSquashed
    ) {
        return 0
    }
    if (t.startsWith(q) || tSquashed.startsWith(qSquashed)) return 1
    val padded = " $t "
    if (padded.contains(" $q ")) return 2
    if (padded.contains(" $q")) return 3
    if (t.contains(q) || tSquashed.contains(qSquashed)) return 4
    return if (searchMatch(rawQuery, title)) 5 else 6
}

/**
 * (v2.1.76) Order search results by relevance tier first, then
 * provider order, then the order the results arrived in (the
 * provider's own order inside its block). A blank / punctuation-
 * only query returns the list untouched (no ranking to apply).
 * (Step1 S4) [selectedBoostOf] lifts the currently selected
 * provider's copy first INSIDE the exact tier (rank 0) only —
 * an exact title from the provider the user is on beats the
 * same exact title from another provider, while every other
 * tier keeps plain provider order.
 */
fun <T> rankSearchResults(
    items: List<T>,
    query: String,
    titleOf: (T) -> String,
    providerOrderOf: (T) -> Int,
    selectedBoostOf: (T) -> Boolean = { false },
): List<T> {
    val q = normSearchPhrase(query)
    if (q.isEmpty() || items.size < 2) return items
    val qSquashed = q.replace(" ", "")
    // Decorate once: rank / boost / provider order are computed
    // per item, never inside the comparator. Keys are
    // [rank, exactTierBoost, providerOrder, arrivalIndex].
    val decorated = items.mapIndexed { index, item ->
        val rank = searchTitleRankNorm(q, qSquashed, query, titleOf(item))
        item to intArrayOf(
            rank,
            if (rank == 0 && selectedBoostOf(item)) 0 else 1,
            providerOrderOf(item),
            index,
        )
    }
    return decorated
        .sortedWith { a, b ->
            var cmp = 0
            for (i in a.second.indices) {
                cmp = a.second[i].compareTo(b.second[i])
                if (cmp != 0) break
            }
            cmp
        }
        .map { it.first }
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
