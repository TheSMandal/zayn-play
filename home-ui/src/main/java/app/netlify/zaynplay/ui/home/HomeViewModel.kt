package app.netlify.zaynplay.ui.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * (Phase 1 native Home) Home screen state + data.
 *
 * Calls [ZaynEngine.call] DIRECTLY with the existing engine instance
 * (never a second ZaynEngine). All engine calls run on Dispatchers.IO in
 * [viewModelScope]; composables only collect [uiState]. No network request
 * runs inside a composable. Feed caching: in-memory + disk (v2.1.74),
 * 5-min freshness, a good cached feed is never overwritten by an empty
 * one, and a stale cached feed paints instantly while it refreshes.
 *
 * Feed algorithm (inventory §2.2, `renderProviderProgressive` /
 * `renderProvider` / `renderFeedInto`, HTML :4096-4631): `homeFeedSections`
 * first; `sectionCount <= 1` or a list failure → whole-feed `homeFeed`;
 * otherwise one `homeFeedSection` per section (sequential providers one at
 * a time with `sequentialDelayMs`, parallel providers max 4 concurrent).
 * A provider switch cancels in-flight feed work first. Rail derivation
 * follows `renderFeedInto` exactly: the trending section is the first
 * section whose name matches TRENDING_SECTION_NAMES, else the first 5 feed
 * items labelled "Featured"; hero = first trending/first item;
 * `heroList = [hero] + trending[0..5]` deduped; named sections (erotic
 * filtered while NSFW is off) become dynamic rails and hide the fixed
 * Trending/Series/Movies shells; with no named sections the fixed shells
 * show (Series/Movies classified by type, unknown → movie).
 *
 * (v2.1.74) Disk feed cache (profile + provider key, stale paint +
 * background refresh), partial-section caching, background section
 * retry (never blocks feed-complete), next-provider prefetch after
 * settle, and a feed-settled callback so Browse can prefetch the
 * hero/first-rail details. Background work parks while foreground
 * details/play is noted, and a provider switch supersedes it.
 */

@Immutable
data class HomeItem(
    val id: String,
    val title: String,
    val type: String, // "series" | "movie" (JS typeLabelFor rule, unknown -> movie)
    val poster: String,
    val year: String,
    val rating: Double?,
    val url: String,
    val apiName: String,
    val providerName: String,
    val mainUrl: String,
    /** (v2.1.34) Provider poster headers (Referer etc.) for
     * hotlink-protected poster CDNs; empty for most providers. */
    val posterHeaders: Map<String, String> = emptyMap(),
    /** (v2.1.35) Raw provider type (TvType name: Movie/TvSeries/
     * Anime/Live/NSFW/Video/…) + search quality label (HD/FourK/…),
     * carried for the Home Filter's client-side matching. "" =
     * provider gave none (never invented). */
    val rawType: String = "",
    val quality: String = "",
    /** (v2.1.74) Repository this item's provider came from, carried
     * into Details/play so same-named providers in different repos
     * resolve in the right repo. "" = unknown (library/CW rows). */
    val repoId: String = "",
    /** (v2.1.75) Provider's real icon (repo JSON iconUrl) + plugin
     * name, stamped at parse so Search/Library/Details cards show
     * the approved icon instead of the letter tile. "" = unknown
     * (card resolver then tries the live provider registry). */
    val providerIconUrl: String = "",
    val providerPluginName: String = "",
    /** (v2.2.6) Wide backdrop when already known before Details
     * opens (feed data payload / healed store from an earlier
     * Details visit), so the Details hero starts loading at tap
     * time in parallel with the details fetch instead of only
     * after the reply. "" = unknown, never invented. */
    val backgroundPoster: String = "",
)

@Immutable
data class HomeProvider(
    val key: String, // "<repoId>|<name>"
    val repoId: String,
    val name: String,
    val parent: String, // repo name
    val mainUrl: String,
    val lang: String,
    val healthBad: Boolean,
    /** Plugin display name when this row is a plugin (collapsed
     * multi-API row: name == pluginName until its APIs are known). */
    val pluginName: String = "",
    /** (v2.1.65) Provider's original icon from its repo manifest
     * (SitePlugin.iconUrl), "" when the manifest carries none —
     * Home icon tiles fall back to an auto-fetched brand/site
     * icon, then to the letter tile. */
    val iconUrl: String = "",
)

@Immutable
data class HomeSection(
    val name: String,
    val items: List<HomeItem>,
    /** (v2.1.34) Raw provider mainPage index (-1 = whole-feed
     * section, page via homeFeed) + paging state so rails load
     * more pages as the user scrolls to the end. */
    val index: Int = -1,
    val page: Int = 1,
    val hasNext: Boolean = true,
    val loadingMore: Boolean = false,
    /** Which list this is among the lists sharing the same raw
     * [index] + [name] in one provider reply (a section response
     * can carry several same-named lists). Name alone opened the
     * FIRST same-named section from See All / rail paging,
     * whichever rail was actually tapped. */
    val occurrence: Int = 0,
)

data class CwEntry(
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

/** (v2.1.35) Home Filter selection. Every facet is single-select
 * ("" = All / any); sort defaults to Latest. Encoded into the
 * Browse List destination's sectionName so results reuse the List
 * screen (paging, long-press popup, process-death restore). */
@Immutable
data class HomeFilter(
    val type: String = "", // Movie | Web Series | Video | Anime | Live TV | 18+
    val genre: String = "",
    val year: String = "", // "2026".."2022" | "Older"
    val language: String = "",
    val quality: String = "", // 4K | 1080p | 720p
    val ratingMin: String = "", // "6" | "7" | "8" | "9"
    val sort: String = "Latest", // Latest | Rating | A-Z
) {
    /** True when any real facet is set (sort alone is not a filter). */
    val isActive: Boolean
        get() = type.isNotBlank() || genre.isNotBlank() || year.isNotBlank() ||
            language.isNotBlank() || quality.isNotBlank() || ratingMin.isNotBlank()

    /** Active facet labels for the chips row, in panel order. */
    fun activeLabels(): List<Pair<String, String>> = buildList {
        if (type.isNotBlank()) add("type" to type)
        if (genre.isNotBlank()) add("genre" to genre)
        if (year.isNotBlank()) add("year" to year)
        if (language.isNotBlank()) add("language" to language)
        if (quality.isNotBlank()) add("quality" to quality)
        if (ratingMin.isNotBlank()) add("rating" to "★ $ratingMin+")
    }

    fun without(facet: String): HomeFilter = when (facet) {
        "type" -> copy(type = "")
        "genre" -> copy(genre = "")
        "year" -> copy(year = "")
        "language" -> copy(language = "")
        "quality" -> copy(quality = "")
        "rating" -> copy(ratingMin = "")
        else -> this
    }

    fun encode(): String = listOf(
        "type" to type, "genre" to genre, "year" to year,
        "language" to language, "quality" to quality,
        "rating" to ratingMin, "sort" to sort,
    ).joinToString(";") { "${it.first}=${it.second}" }

    companion object {
        fun decode(s: String): HomeFilter {
            val map = s.split(";").mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
            }.toMap()
            return HomeFilter(
                type = map["type"] ?: "",
                genre = map["genre"] ?: "",
                year = map["year"] ?: "",
                language = map["language"] ?: "",
                quality = map["quality"] ?: "",
                ratingMin = map["rating"] ?: "",
                sort = map["sort"]?.takeIf { it.isNotBlank() } ?: "Latest",
            )
        }
    }
}

/**
 * Exact See All identity, captured from the rail the user tapped.
 *
 * The old shape carried only a kind string ("section|<name>"), so
 * Browse had to re-derive everything: it took whatever provider was
 * selected by then, re-fetched the WHOLE feed, looked the section up
 * by exact name (first match — wrong rail when names repeat), and
 * started paging from a guessed page 1 with no hasNext. A slow or
 * partial whole-feed answer left See All hanging, empty, or showing
 * another provider's section. This payload carries the tapped
 * provider (`repoId|name`), the raw section index/name/occurrence,
 * the page the rail had reached, its real hasNext, and the tapped
 * items themselves so Browse paints instantly and then fetches only
 * that section's next page.
 */
@Immutable
data class SeeAllRequest(
    /** "section" | "trending" | "series" | "movies" | "cw". */
    val kind: String,
    /** Exact provider key `repoId|name` of the painted feed. */
    val providerKey: String,
    val sectionIndex: Int = -1,
    val sectionName: String = "",
    val occurrence: Int = 0,
    /** Last page already represented in [items] (>= 1). */
    val page: Int = 1,
    /** Real per-section hasNext; null = provider has not said yet. */
    val hasNext: Boolean? = null,
    /** Tapped rail items, painted instantly by Browse. */
    val items: List<HomeItem> = emptyList(),
    val title: String = "",
)

/** Navigation out of Compose Home into the other native screens. */
sealed class HomeNav {
    data class Details(val item: HomeItem) : HomeNav()
    data class Play(val item: HomeItem, val resumeSec: Int, val forceExternal: Boolean = false) : HomeNav()
    data class PlayCw(val entry: CwEntry) : HomeNav()
    // (v2.1.33) No CwMenu nav: Home long-press opens the popup ON
    // Home (HomeUiState.lpItem) — it must never navigate away.
    data class SeeAll(val request: SeeAllRequest) : HomeNav()
    /** (v2.1.35) Home Filter results for the SELECTED provider only. */
    data class Filter(val filter: HomeFilter, val providerKey: String) : HomeNav()
    data class Go(val route: String) : HomeNav() // "psearch" | "settings" | "search" | "library" | "downloads" | "home" | "providers" | "updater" | "profile" (v2.1.29)
}

data class HomeUiState(
    val providers: List<HomeProvider> = emptyList(),
    val selectedKey: String? = null,
    /** Provider key the currently painted feed belongs to. A tab tap
     * must never leave another provider's feed painted under the new
     * tab (owner report 2026-12-16: Disney tap kept showing the
     * previous provider until manual refresh). */
    val feedKey: String? = null,
    val providersLoading: Boolean = true,
    val feedLoading: Boolean = false,
    val refreshing: Boolean = false,
    /** Dynamic named-section rails (non-empty ⟹ fixed shells hidden). */
    val dynamicSections: List<HomeSection> = emptyList(),
    /** Fixed-shell rails (only when dynamicSections is empty). */
    val trendingLabel: String = "Featured",
    val trending: List<HomeItem> = emptyList(),
    val series: List<HomeItem> = emptyList(),
    val movies: List<HomeItem> = emptyList(),
    val heroItems: List<HomeItem> = emptyList(),
    val heroIndex: Int = 0,
    val cw: List<CwEntry> = emptyList(),
    val byw: List<HomeItem> = emptyList(),
    val emptyNoProvider: Boolean = false,
    /** Feed error shown as a full error state when nothing is on screen,
     * and as an error banner + Try Again over the stale feed otherwise
     * (v2.1.27 Fix 1 — a failed provider switch must never look like a
     * no-op tap). */
    val feedError: String? = null,
    val showPicker: Boolean = false,
    /** (v2.1.35) Home Filter panel + last applied filter (chips row).
     * Cleared when the provider changes — a filter is scoped to the
     * provider it was applied in, never carried across providers. */
    val showFilter: Boolean = false,
    val appliedFilter: HomeFilter = HomeFilter(),
    /** "url|providerName" keys currently in the library as plan-to-watch. */
    val planToWatchKeys: Set<String> = emptySet(),
    /** "url|providerName" keys in the library under ANY status (long-press menu). */
    val libraryKeys: Set<String> = emptySet(),
    /** (v2.1.33) Home long-press popup, shown ON Home (never navigates
     *  to another page): the item, plus its CW entry when long-pressed
     *  from Continue Watching. Null item = popup hidden. */
    val lpItem: HomeItem? = null,
    val lpCw: CwEntry? = null,
    val resumeEnabled: Boolean = true,
    val rowTrend: Boolean = true,
    val rowCw: Boolean = true,
    val bottomTitles: Boolean = true,
    /** (v2.1.27 Fix 6) "What posters show" (Settings → Look):
     *  which of the year / rating lines a poster card shows. Read
     *  once at init, like bottomTitles. */
    val posterShowYear: Boolean = true,
    val posterShowRating: Boolean = true,
    /** (v2.1.27 Fix 6) "Title max length" (Settings → Playback):
     *  poster titles longer than this are cut with "…". 0 = no cut
     *  (the "0" option). Read once at init, like bottomTitles. */
    val titleMaxChars: Int = 50,
    /** L6: update banner (arm `appUpdateCheck`). */
    val updateAvailable: Boolean = false,
    val updateVersion: String = "",
    /** L13: avatar photo (base64 data URL) or first-letter fallback. */
    val avatarPhoto: String? = null,
    val avatarLetter: String = "Z",
    /** (v2.2.4 owner) Active profile name under the wordmark. */
    val profileName: String = "Zayn",
)

/** (v2.1.27 Fix 6) "Title max length" for poster cards, shared by
 *  :home-ui and :browse-ui (BrowseComponents imports it from here).
 *  `maxChars` <= 0 means no cut (the "0" option); otherwise a longer
 *  title is cut at the limit with "…" — trailing whitespace trimmed
 *  so the ellipsis never follows a space. */
fun limitTitleChars(title: String, maxChars: Int): String {
    if (maxChars <= 0 || title.length <= maxChars) return title
    return title.take(maxChars).trimEnd() + "…"
}

class HomeViewModel(
    private var engine: HomeEngine,
    private val store: HomeSettings,
    var formFactor: String, // "phone" | "tablet" | "tv" — computed once by MainActivity.formFactor()
    var onNavigate: (HomeNav) -> Unit,
    /** (v2.1.23 Fix 11) Healed-titles bridge, wired by MainActivity to the
     *  same EngineStore-backed bridge BrowseViewModel uses (home-ui has no
     *  browse-ui dependency, so the bridge arrives as two lambdas).
     *  Null = no healing (the ViewModel stays constructible without it). */
    val healedRead: (suspend () -> JSONObject?)? = null,
    val healedWrite: ((providerName: String, url: String, title: String, syn: String, type: String, poster: String, backdrop: String) -> Unit)? = null,
) : ViewModel() {

    companion object {
        // (v2.1.85) Hero section-name signals live in
        // FeedLaunchOrder (v2.9.1: shared with launch order).
        private const val HERO_MAX = 8
        // Fresh window stays 5 min (owner dropped showing
        // cached content longer); larger cache is storage
        // capacity only, not a longer stale display.
        // (v2.8.9) 15 min fresh window: paint is stale-while-
        // revalidate at any age; the window only gates the
        // background refresh that competed with title probes.
        private const val FEED_FRESH_MS = 15L * 60L * 1000L
        /** (v2.6.2 MLSBD/CineFreak) NO whole-feed UI cap. The
         *  150 s cap (v2.6.1) was still the binding constraint:
         *  sections run through the 10-permit FeedSectionGate in
         *  waves, so a many-section slow provider needs
         *  waves x per-section budget, and the all-missing
         *  inline retry then had no budget left at all — the
         *  feed died whole while sections were still answering.
         *  Each section call is terminal on its own (engine
         *  150 s dispatch / 120 s getMainPage), sections paint
         *  progressively, a timed-out section is isolated as
         *  missing (retry/background merge), and the inline
         *  all-missing retry gets its own fresh per-section
         *  budgets. Total time is bounded by construction:
         *  waves x section budget, never unbounded. */
        private const val FEED_SECTION_BUDGET_MS = 150_000L
        private val NAME_NORM_REGEX = Regex("[\\s+\\-.]")
        private const val PROVIDER_LOAD_RETRIES = 3
        private const val PROVIDER_LOAD_RETRY_DELAY_MS = 3_000L
    }

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val callCounter = AtomicLong(0)
    private var feedJob: Job? = null
    private var providerJob: Job? = null
    // (v2.1.29 Home flicker) Provider loads race: local + network
    // pairs launch together (return Home, restore, provider_not_found,
    // collapsed-tab watch) with no ordering, so a stale result could
    // land after a newer one and overwrite it — tabs present ->
    // "No provider selected" -> tabs again within seconds (owner
    // video 2026-12-16, 2.1.28). Every load takes a sequence number;
    // applyProviders drops results older than the last applied one,
    // and an empty result never deletes known tabs on first sight
    // (see applyProviders).
    private val providerLoadSeq = AtomicLong(0)
    private val providerAppliedSeq = AtomicLong(0)
    private val providerApplyLock = Any()
    private var emptyConfirmPending = false
    /** Seq of a silent plugin-update provider refresh: its apply
     * must never change the selected tab or reload the feed. */
    private val silentApplySeq = AtomicLong(-1L)
    // (v2.1.29 multi-API tabs) Collapsed-tab watch: while a tab is
    // still a plugin name (its APIs not known/loaded yet), re-read
    // local providers every 5 s (bounded) so the tab row expands to
    // per-API tabs by itself when the load lands — no manual
    // refresh, no restart. Local reads only, no network hammering.
    private var collapsedWatchJob: Job? = null
    private var collapsedWatchTries = 0
    private var collapsedWatchKeys: Set<String> = emptySet()
    /** D7: single-flight BYW library job. */
    private var bywLibraryJob: Job? = null
    private var userSelectedProvider = false
    private var savedProviderKey: String? = null
    /** Removed-from-manifest provider keys the engine reports
     * (providersLocal / repoProviders tombstonedKeys). A
     * remembered selected provider in this set is gone for
     * good — clear it instead of restoring it forever (the
     * v2.1.74 remember-while-absent rule is for a provider
     * still loading / temporarily OFF, not a removed one). */
    @Volatile private var tombstonedProviderKeys: Set<String> = emptySet()
    /** Keys whose provider_not_found already triggered one
     * tab-list refresh. A second provider_not_found for the
     * same key must not refresh again — that was the retry
     * loop: feed fails, tabs reload with the same stale tab,
     * feed fails again. Cleared on feed success, on the key
     * leaving the tab list, and on an explicit user retry. */
    private val providerNotFoundRefreshedFor =
        Collections.synchronizedSet(mutableSetOf<String>())
    /** L11: perfFirstPaint fires once, on the first non-empty paint. */
    private var firstPaintLogged = false
    /** L6: update check fires once per ViewModel lifetime. */
    private var updateCheckDone = false

    /** D1: MainActivity re-points the engine after ViewModel recreation. */
    fun updateEngine(e: HomeEngine) {
        engine = e
    }

    /** Fired on every provider change so MainActivity can persist the saved provider. */
    var onProviderSelected: ((String) -> Unit)? = null

    /** (v2.1.30 provider reorder) Fired after a drag reorder in the
     * Select Provider sheet persists, so MainActivity can schedule
     * the debounced account snapshot push (same wiring as a
     * provider toggle). */
    var onProviderReordered: (() -> Unit)? = null

    /** In-memory feed cache: the ONE shared cache (SharedFeedCache),
     * also read/written by Browse, so a feed fetched here paints
     * Search/List instantly instead of being fetched again whole,
     * and the retained set is bounded once (providers + items),
     * not once per ViewModel. */
    private data class CachedFeed(
        val sections: List<HomeSection>,
        val at: Long,
        val complete: Boolean = true,
        val gen: Long = 0L,
    )

    private fun cachedFeed(key: String): CachedFeed? =
        SharedFeedCache.get(store.feedCacheProfileKey(), key)?.let {
            CachedFeed(it.sections, it.at, it.complete, it.gen)
        }

    // (v2.10.2 stale-load audit) Selection epoch: bumped BEFORE
    // any job cancellation on every provider switch / refresh /
    // profile switch, so a cancelled load's synchronous
    // continuation (paint, loading/error clear, disk paint,
    // loadMore append) can tell it is stale even in the window
    // where selectedKey still shows the old provider, and even
    // after an A -> B -> A switch where selectedKey matches
    // again. Paint/loading/error updates go through
    // updateIfCurrentSelection under selectionLock, serialised
    // against the switch's own state update.
    private val selectionEpoch = AtomicLong(0)
    private val selectionLock = Any()
    private val loadMoreJobs = ConcurrentHashMap<String, Job>()

    private fun isCurrentSelection(key: String, epoch: Long): Boolean =
        epoch == selectionEpoch.get() && _uiState.value.selectedKey == key

    /** Apply [transform] only while [epoch] still owns [key]'s
     * selection; returns whether it painted. */
    private fun updateIfCurrentSelection(
        key: String,
        epoch: Long,
        transform: (HomeUiState) -> HomeUiState,
    ): Boolean = synchronized(selectionLock) {
        if (!isCurrentSelection(key, epoch)) {
            false
        } else {
            _uiState.update { if (it.selectedKey == key) transform(it) else it }
            true
        }
    }

    // (v2.1.74) Feed background machinery: disk-first paint job,
    // next-provider prefetch job, single-flight feed fetches (a
    // prefetch and a tap on the same provider share ONE fetch),
    // per-key generation (a background retry merge must never
    // overwrite a newer load's cache), and retry jobs by key.
    private var diskFeedJob: Job? = null
    private var providerPrefetchJob: Job? = null
    private val feedInFlight = ConcurrentHashMap<String, Deferred<FeedResult>>()
    private val feedInFlightGen = ConcurrentHashMap<String, Long>()
    private val feedRetryJobs = ConcurrentHashMap<String, Job>()

    /** One feed fetch outcome: sections plus whether every
     * non-legit-empty section actually answered. A partial feed
     * must never be cached as fresh/complete — that pinned the
     * missing rails out for the whole fresh window. */
    private data class FeedResult(
        val sections: List<HomeSection>,
        val complete: Boolean,
    )

    /** (v2.1.74) Fired when the selected provider's feed settles
     * (cache paint or network complete) with hero + first-rail
     * items (max 12) so MainActivity can hand them to Browse for
     * background details prefetch. Null = no prefetch. */
    var onFeedSettled: ((List<HomeItem>) -> Unit)? = null

    private fun feedGen(key: String): Long =
        SharedFeedCache.gen(store.feedCacheProfileKey(), key)

    private fun bumpFeedGen(key: String): Long =
        SharedFeedCache.bumpGen(store.feedCacheProfileKey(), key)

    /** Cache a feed in memory + on disk. Empty feeds never replace
     * a good cache. Partial feeds carry a stale timestamp so the
     * next visit still refreshes behind the instant paint, and
     * their disk writes are throttled (one per section arrival
     * would rewrite the file a dozen times per load). */
    private fun cacheFeed(
        key: String,
        sections: List<HomeSection>,
        atMs: Long,
        diskThrottleMs: Long = 0L,
        complete: Boolean = true,
        gen: Long? = null,
        profileKey: String = store.feedCacheProfileKey(),
    ): Boolean {
        // A fetch that spanned a profile/account switch must
        // never file its feed under the new profile (memory or
        // disk): the caller captures the profile at fetch start.
        if (profileKey != store.feedCacheProfileKey()) return false
        // Generation / monotonic / completeness guards and the
        // bounded access-order eviction live in SharedFeedCache,
        // shared with Browse so the two VMs can never cache over
        // each other with different rules.
        val accepted = SharedFeedCache.put(
            profileKey, key, sections, atMs, complete, gen,
        )
        if (!accepted) return false
        if (!SharedFeedCache.claimDiskWrite(profileKey, key, diskThrottleMs)) {
            return true
        }
        // Disk write off the caller's thread; the store
        // serialises writes and re-checks monotonicity, and the
        // captured profileKey pins the file identity.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                store.writeFeedCache(
                    key,
                    FeedCacheCodec.encode(
                        key, sections, atMs, complete, gen ?: feedGen(key),
                    ),
                    profileKey,
                )
            } catch (e: Exception) {
                // Disk cache is best-effort; memory cache stands.
            }
        }
        return true
    }

    /** Adopt a disk feed into memory only if it is not older
     * than what memory already holds for the key. */
    private fun adoptDiskFeed(
        key: String,
        sections: List<HomeSection>,
        atMs: Long,
        complete: Boolean = true,
        profileKey: String = store.feedCacheProfileKey(),
    ): Boolean = SharedFeedCache.adopt(
        profileKey, key, sections, atMs, complete,
    )

    /** Feed settled for [key]: hand hero/first-rail to the details
     * prefetcher and warm the next providers behind this one. */
    private fun onFeedSettledInternal(
        key: String,
        epoch: Long = selectionEpoch.get(),
    ) {
        if (!isCurrentSelection(key, epoch)) return
        val state = _uiState.value
        val rails = state.dynamicSections.take(2).flatMap { it.items }
            .ifEmpty { state.trending }
        // (v2.8.9) Hero + first rail (bounded 9): the rails
        // list was computed then discarded, so first-rail
        // Details taps never got the prefetch.
        val items = (state.heroItems.take(3) + rails.take(6))
            .distinctBy { it.id }.take(9)
        if (items.isNotEmpty()) {
            try { onFeedSettled?.invoke(items) } catch (e: Exception) { }
        }
        scheduleProviderPrefetch(key, epoch)
    }

    /**
     * (v2.6.5 owner decision) Bounded neighbouring-provider
     * pre-load. This supersedes the v2.1.95 background-off rule
     * ONLY within these bounds — it is not a background content
     * download:
     *  - targets are nearest tabs first, then gradually
     *    farther (distance 1..3 each side, max 6, no
     *    wrap-around, ON tabs only, one at a time);
     *  - a target with ANY cached feed (memory or disk) is
     *    skipped — its tap already paints instantly and
     *    refreshes behind, so pre-loading it would be waste;
     *    a disk feed is adopted into memory instead (local
     *    read only, no network);
     *  - at most 4 sections per target (hero-scored
     *    latest/trending rails first, then earliest rails),
     *    fetched one at a time; a whole-feed provider
     *    (sectionCount <= 1) gets its one bounded feed call;
     *    a target that yields nothing rests 10 min
     *    (negative cache);
     *  - starts only after the selected feed settles + 4 s
     *    idle, one target at a time, and aborts the round if
     *    a foreground feed / details / playback is active at
     *    any checkpoint; a provider switch, profile switch,
     *    or any foreground tap (registered background job)
     *    cancels it outright;
     *  - the user's Wi-Fi-only-downloads setting disables it
     *    entirely (home-ui has no connectivity seam, so a
     *    data-caution user gets no background fetch rather
     *    than a guessed network type);
     *  - the partial result caches with a STALE timestamp:
     *    tapping that tab paints hero + first rails instantly
     *    and the full feed refreshes behind the paint, exactly
     *    like a disk-cache paint. No posters, no enrichment,
     *    no details are fetched for a neighbour.
     */
    private var providerPrefetchForKey: String? = null
    // (v2.8.9) Neighbour currently being preloaded; tapping
    // it joins the preload instead of cancelling it.
    @Volatile private var prefetchTargetKey: String? = null
    // Providers whose plugin shows its own human-verify dialog
    // inside getMainPage/load: verify must only ever trigger
    // for the selected provider in foreground, never preload.
    private val ownSolverNames = setOf("MovieLinkBD", "MLSBD")

    /** Cancel the neighbour round and clear its identity, so a
     * stale prefetchTargetKey can never make a later tap think
     * it is joining a preload that no longer exists. */
    private fun cancelProviderPrefetch() {
        providerPrefetchJob?.cancel()
        providerPrefetchJob = null
        providerPrefetchForKey = null
        prefetchTargetKey = null
    }

    private fun scheduleProviderPrefetch(
        selectedKey: String,
        epoch: Long = selectionEpoch.get(),
    ) {
        if (readBoolSetting("wifiOnly", false)) {
            cancelProviderPrefetch()
            return
        }
        // A repeat settle for the same selection (retry merge)
        // must not cancel + restart a round already fetching
        // sections; a different selection supersedes it.
        if (providerPrefetchJob?.isActive == true &&
            providerPrefetchForKey == selectedKey
        ) return
        cancelProviderPrefetch()
        providerPrefetchForKey = selectedKey
        val job = viewModelScope.launch(Dispatchers.IO) {
            TitleEnricher.registerBackgroundJob(coroutineContext[kotlinx.coroutines.Job]!!)
            delay(4_000L) // idle only: selected feed + posters first
            // (repo-fix round) Park, don't abort: a stale-paint
            // background refresh used to kill the whole round
            // at +4 s. Wait for a quiet window (bounded 2 min)
            // while this selection stands; a tap cancels the
            // job outright, so foreground always wins.
            var waitedMs = 0L
            while (prefetchCompeting() && waitedMs < 120_000L) {
                if (!isCurrentSelection(selectedKey, epoch)) return@launch
                delay(1_000L); waitedMs += 1_000L
            }
            if (!isCurrentSelection(selectedKey, epoch)) return@launch
            if (prefetchCompeting()) return@launch
            val providers = _uiState.value.providers
            val idx = providers.indexOfFirst { it.key == selectedKey }
            if (idx < 0 || providers.size < 2) return@launch
            // (repo-fix round, owner smart-preload 22:15)
            // Nearest first, then gradually farther ON tabs
            // (distance 1..3 each side, max 6 targets), one at
            // a time, same checkpoints: any foreground feed/
            // details/playback aborts the round, a tap cancels
            // the job outright. Providers list here is the ON
            // tab list only, so OFF providers never preload.
            val neighbours = (1..3).flatMap { d ->
                listOfNotNull(
                    providers.getOrNull(idx - d),
                    providers.getOrNull(idx + d),
                )
            }.distinctBy { it.key }
                .filter { it.name !in ownSolverNames }
            for (provider in neighbours) {
                // The round belongs to its selection epoch; the
                // one exception is the user tapping the target
                // being preloaded, which joins it (selection
                // moves to the target, epoch moves with it).
                val joinedTarget =
                    _uiState.value.selectedKey == provider.key &&
                        prefetchTargetKey == provider.key
                if (!isCurrentSelection(selectedKey, epoch) &&
                    !joinedTarget
                ) return@launch
                if (prefetchCompeting() &&
                    _uiState.value.selectedKey != provider.key
                ) return@launch
                prefetchTargetKey = provider.key
                try {
                    prefetchNeighbourFeed(provider, selectedKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Silent: the tap path fetches for real and
                    // reports honestly.
                } finally {
                    // Target identity ends with the target,
                    // however it ended (done, failed, cancelled).
                    if (prefetchTargetKey == provider.key) {
                        prefetchTargetKey = null
                    }
                }
            }
        }
        providerPrefetchJob = job
        job.invokeOnCompletion {
            if (providerPrefetchJob === job) {
                providerPrefetchJob = null
                providerPrefetchForKey = null
                prefetchTargetKey = null
            }
        }
    }

    /** Foreground work a neighbour pre-load must never compete
     * with. Checked at every checkpoint; competing = abort the
     * round (the next feed settle reschedules it). */
    private fun prefetchCompeting(): Boolean =
        TitleEnricher.playbackActive ||
            TitleEnricher.isForegroundBusy() ||
            TitleEnricher.isForegroundFeedActive() ||
            feedJob?.isActive == true

    /** One neighbour target, within the bounds documented on
     * [scheduleProviderPrefetch]. */
    // (repo-fix round) Negative cache: a neighbour whose
    // preload produced nothing rests 10 min instead of being
    // re-probed on every settle (dead provider, e.g. a hanging
    // upstream, must not burn the idle budget repeatedly).
    private val prefetchNegativeUntil = ConcurrentHashMap<String, Long>()

    /**
     * (v2.9.4) Neighbour title prefetch: after a neighbour
     * feed caches in idle time, heal its first-screen blank
     * CNC titles through the batch/direct race and persist
     * them, so selecting that provider paints names at
     * once. Bounded 24, background priority, single-flight
     * in the resolver; foreground tap cancels via the
     * registered background job. No Details loads.
     */
    private suspend fun prefetchNeighbourTitles(
        sections: List<HomeSection>,
    ) {
        // Bounded neighbour title work: first-screen cards of the
        // preloaded rails (96 max). Healing EVERY blank of every
        // neighbour multiplied background title traffic by the
        // neighbour count; the selected feed's own bulk pass heals
        // the rest the moment the user actually taps that tab.
        val targets = sections.flatMap { it.items.take(24) }
            .filter { CncTitleResolver.isCheapTitleCard(it) }
            .distinctBy { it.id }
            .take(96)
        if (targets.isEmpty()) return
        CncTitleResolver.bulkTitles(targets, priority = false) { item, t ->
            val healedItem = item.copy(title = t)
            saveHealed(healedItem)
            if (healedItem.apiName.isNotBlank() &&
                healedItem.apiName != healedItem.providerName
            ) {
                saveHealed(healedItem.copy(providerName = healedItem.apiName))
            }
            TitleEnricher.publishHealed(healedItem)
        }
    }

    private suspend fun prefetchNeighbourFeed(
        provider: HomeProvider,
        selectedKey: String,
    ) {
        val profileKey = store.feedCacheProfileKey()
        // Bound the negative cache: expired rests carry no signal.
        if (prefetchNegativeUntil.size > 128) {
            val nowMs = System.currentTimeMillis()
            prefetchNegativeUntil.entries.removeAll { it.value <= nowMs }
            if (prefetchNegativeUntil.size > 128) {
                prefetchNegativeUntil.keys.take(
                    prefetchNegativeUntil.size - 128,
                ).forEach { prefetchNegativeUntil.remove(it) }
            }
        }
        if ((prefetchNegativeUntil[provider.key] ?: 0L) >
            System.currentTimeMillis()
        ) return
        if (cachedFeed(provider.key) != null) return
        if (feedInFlight[provider.key]?.isActive == true) return
        val disk = FeedCacheCodec.decodeEntry(
            try { store.readFeedCache(provider.key) }
            catch (e: Exception) { null },
            provider.key,
        )
        if (disk != null && disk.sections.any { it.items.isNotEmpty() }) {
            // Already paintable on tap: adopt, fetch nothing.
            adoptDiskFeed(provider.key, disk.sections, disk.atMs, disk.complete)
            return
        }
        val params = JSONObject()
            .put("providerName", provider.name).put("repoId", provider.repoId)
        // Background lane: never start while a foreground feed /
        // details / playback owns the budget (null = yield, no
        // negative-cache penalty for the target).
        val listData = try {
            FeedSectionGate.withBackgroundPermit {
                callData("homeFeedSections", params)
            } ?: return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        val sectionCount = listData.optInt("sectionCount", 0)
        // Whole-feed provider: its only call is the full feed.
        // (repo-fix round) Skipping it meant such a neighbour
        // could NEVER switch instantly. Its one bounded call
        // (engine section cap 30 s, items capped per section)
        // is the same work the tap would do; run it in idle,
        // cache stale like a partial, paint instantly on tap.
        if (sectionCount <= 1) {
            if (prefetchCompeting()) return
            try {
                val data = FeedSectionGate.withBackgroundPermit {
                    callData(
                        "homeFeed",
                        JSONObject().put("providerName", provider.name)
                            .put("repoId", provider.repoId).put("page", 1),
                    )
                } ?: return
                verifyFeedProvider(data, provider)
                val arrived = parseFeedSections(data, provider)
                if (arrived.isEmpty() || arrived.all { it.items.isEmpty() }) {
                    prefetchNegativeUntil[provider.key] =
                        System.currentTimeMillis() + 10 * 60_000L
                    return
                }
                val existingItems = cachedFeed(provider.key)
                    ?.sections?.sumOf { it.items.size } ?: 0
                if (arrived.sumOf { it.items.size } > existingItems) {
                    cacheFeed(
                        provider.key, arrived,
                        System.currentTimeMillis() - FEED_FRESH_MS,
                        complete = false, profileKey = profileKey,
                    )
                    prefetchNeighbourTitles(arrived)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                prefetchNegativeUntil[provider.key] =
                    System.currentTimeMillis() + 10 * 60_000L
            }
            return
        }
        val sequential = listData.optBoolean("sequential", false)
        val delayMs = listData.optLong("sequentialDelayMs", 0L)
        // Choose at most 4 sections: hero-scored rails first so
        // the tap paint has a real hero, then earliest rails.
        val named = mutableListOf<Pair<Int, String>>()
        val secsArr = listData.optJSONArray("sections")
        if (secsArr != null) {
            for (i in 0 until secsArr.length()) {
                val o = secsArr.optJSONObject(i) ?: continue
                named.add(o.optInt("index", i) to o.str("name", ""))
            }
        }
        val chosen = if (named.isEmpty()) {
            (0 until minOf(4, sectionCount)).toList()
        } else {
            named.sortedWith(
                compareByDescending<Pair<Int, String>> { heroSectionScore(it.second) }
                    .thenBy { it.first },
            ).take(4).map { it.first }.sorted()
        }
        val arrived = mutableListOf<HomeSection>()
        for ((pos, i) in chosen.withIndex()) {
            // Joined target: the user tapped this neighbour and
            // the preload keeps filling behind the paint; only
            // a switch to a THIRD provider ends it.
            if (_uiState.value.selectedKey != selectedKey &&
                _uiState.value.selectedKey != provider.key
            ) return
            if (prefetchCompeting()) return
            if (feedInFlight[provider.key]?.isActive == true) return
            if (pos > 0 && sequential && delayMs > 0) delay(delayMs)
            try {
                val data = FeedSectionGate.withBackgroundPermit {
                    // withBackgroundPermit already holds this
                    // section's permit; the flight must not queue
                    // for a second one behind the foreground.
                    callData(
                        "homeFeedSection",
                        JSONObject().put("providerName", provider.name)
                            .put("repoId", provider.repoId).put("page", 1)
                            .put("sectionIndex", i),
                        sectionGate = false,
                    )
                } ?: return
                verifyFeedProvider(data, provider)
                arrived.addAll(parseFeedSections(data, provider))
                // (repo-fix round) Cache each arrived section
                // immediately: a tap cancelling preload mid-
                // target used to discard every arrived section
                // and refetch from scratch. Now the tap paints
                // what preload already fetched (stale, refresh
                // behind) — work is never thrown away.
                val existingNow = cachedFeed(provider.key)
                    ?.sections?.sumOf { it.items.size } ?: 0
                if (arrived.sumOf { it.items.size } > existingNow) {
                    cacheFeed(
                        provider.key, ArrayList(arrived),
                        System.currentTimeMillis() - FEED_FRESH_MS,
                        complete = false, profileKey = profileKey,
                    )
                }
            } catch (e: TimeoutCancellationException) {
                if (!currentCoroutineContext().isActive) throw e
                // One slow section: keep what arrived.
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if ((e as? EngineError)?.code == "provider_not_found") return
                // One failing section never kills the pre-load.
            }
        }
        if (arrived.isEmpty() || arrived.all { it.items.isEmpty() }) {
            prefetchNegativeUntil[provider.key] =
                System.currentTimeMillis() + 10 * 60_000L
            return
        }
        // A fuller cache may have landed meanwhile (tap path):
        // a partial pre-load never replaces it.
        val existingItems = cachedFeed(provider.key)
            ?.sections?.sumOf { it.items.size } ?: 0
        if (arrived.sumOf { it.items.size } <= existingItems) return
        cacheFeed(
            provider.key, arrived,
            System.currentTimeMillis() - FEED_FRESH_MS,
            complete = false, profileKey = profileKey,
        )
        prefetchNeighbourTitles(arrived)
    }

    /** Single-flight feed fetch: foreground tap, background
     * refresh and provider prefetch for the same key share one
     * network fetch. The deferred lives in viewModelScope, so a
     * caller cancelling (provider switch) never kills a fetch a
     * prefetcher is also waiting on. */
    private suspend fun fetchFeedShared(
        provider: HomeProvider,
        forceNew: Boolean = false,
    ): Pair<FeedResult, Long> {
        var sharedGen = 0L
        val deferred = synchronized(feedInFlight) {
            val existing = feedInFlight[provider.key]
            if (!forceNew && existing != null && existing.isActive) {
                sharedGen = feedInFlightGen[provider.key] ?: feedGen(provider.key)
                existing
            } else {
                // (v2.4.7 buffering audit) A force load SUPERSEDES
                // the in-flight fetch: cancel it instead of
                // orphaning it. The orphan kept downloading all
                // sections alongside the new fetch (owner log:
                // same provider fetched 2-3x within seconds).
                existing?.cancel()
                val gen = bumpFeedGen(provider.key)
                sharedGen = gen
                feedInFlightGen[provider.key] = gen
                val created = viewModelScope.async(Dispatchers.IO) {
                    // (plugin-auto round) The foreground-feed
                    // token is held by the FOREGROUND caller
                    // (loadFeed), not by this shared fetch: a
                    // background stale-refresh / prefetch joining
                    // or starting the fetch must not park title
                    // enrichment for its whole fan-out.
                    fetchFeed(provider, gen)
                }
                feedInFlight[provider.key] = created
                created.invokeOnCompletion {
                    feedInFlight.remove(provider.key, created)
                    if (feedInFlightGen[provider.key] == gen) {
                        feedInFlightGen.remove(provider.key)
                    }
                }
                created
            }
        }
        return deferred.await() to sharedGen
    }

    // ---- healed titles (v2.1.23 Fix 11) ----
    // Port of the old WebView home's title healing (HTML :12050-12160):
    // blank provider titles are filled from the healed-titles store
    // (key prov|url, max 2000) and, when still blank, enriched per-card
    // via a cheap details call. The store is the SAME one BrowseViewModel
    // uses (EngineStore `healedTitles`); see MIGRATION-PLAN.md §10 — it
    // was deliberately NOT ported in Phase 1, which is why every card
    // showed 'Untitled'. Honest limit: on a FIRST visit the title can
    // never be instant — it arrives only after the enrichment fetch;
    // on repeat visits it is instant from the store.
    private data class HealedEntry(val title: String, val syn: String, val type: String, val at: Long, val poster: String = "", val backdrop: String = "")
    // (v2.1.24 B7) ConcurrentHashMap: written by the healed-store load and
    // by enrichment, read by applyHealed during derivation — all on IO.
    private val healed = ConcurrentHashMap<String, HealedEntry>()
    @Volatile
    private var healedLoaded = false
    private val healedLoadLock = Any()
    // (v2.1.43) Cross-ViewModel healed visibility: the store was
    // read ONCE per VM, so titles Browse healed (or vice versa)
    // stayed invisible here — duplicate probes + "Untitled" on
    // cards the other surface had already healed. Re-read when the
    // last attempt is >30 s old (checked on applyHealed/enqueue);
    // attempt time is stamped synchronously under the lock so a
    // per-item applyHealed storm cannot fan out into many reads.
    @Volatile
    private var healedLoadAttemptAtMs = 0L
    @Volatile
    private var healedLoadInFlight = false

    /**
     * (v2.1.30) Blank-title enrichment queue (see TitleEnrichment.kt).
     * The old pass capped at 32 cards AFTER marking every blank as
     * attempted, so blanks past the cap on a multi-section feed were
     * consumed without ever enriching — Home sat full of "Untitled"
     * (owner report 2026-12-16). The queue takes every blank, dedupes,
     * retries failures with backoff, and is never cancelled by a
     * derive/provider switch. fetchHeal consults the healed store
     * first (covers the store-load race at cold start), then makes
     * the one cheap `details` call per card.
     */
    /** Provider whose cards last took the priority lane. */
    private var lastEnrichProviderKey: String? = null
    private val titleEnricher = TitleEnricher(
        scope = viewModelScope,
        fetchHeal = { item, priority ->
            val fromStore = applyHealed(item)
            if (fromStore.title.isNotBlank() && fromStore.poster.isNotBlank()) {
                fromStore
            } else {
                mergeHeal(fromStore, fetchDetailsHeal(item, priority))
            }
        },
        onHealed = { healedItem ->
            saveHealed(healedItem)
            // Same item may surface under its apiName elsewhere
            // (search/recommendations): persist that key too so the
            // heal hits on every surface.
            if (healedItem.apiName.isNotBlank() && healedItem.apiName != healedItem.providerName) {
                saveHealed(healedItem.copy(providerName = healedItem.apiName))
            }
            applyTitleToState(healedItem)
            TitleEnricher.publishHealed(healedItem)
        },
    )

    init {
        // (v2.9.4) Cross-ViewModel heal bus: a heal proven
        // on the other surface (incl. Details open+back)
        // repaints every duplicate here at once.
        TitleEnricher.addHealListener { healedItem ->
            saveHealed(healedItem)
            if (healedItem.apiName.isNotBlank() &&
                healedItem.apiName != healedItem.providerName
            ) {
                saveHealed(healedItem.copy(providerName = healedItem.apiName))
            }
            applyTitleToState(healedItem)
        }
    }

    /** (v2.1.34) Literal "null" from a provider is absent, never a
     * title (Browse had this guard; Home parse/enrichment did not). */
    private fun cleanNull(v: String): String =
        if (v.trim().equals("null", ignoreCase = true) ||
            v.trim().equals("Untitled", ignoreCase = true)
        ) "" else v

    /** Real title from a `details` reply: title first, then the
     * alternate-name fields the engine now carries. */
    private fun titleFromDetailsJson(d: JSONObject): String {
        for (key in listOf("title", "name", "originalTitle", "engName", "japName", "otherName")) {
            val t = cleanNull(d.str(key, "")).trim()
            if (t.isNotBlank()) return t
        }
        val synonyms = d.optJSONArray("synonyms")
        if (synonyms != null) {
            for (i in 0 until synonyms.length()) {
                val t = cleanNull(synonyms.str(i, "")).trim()
                if (t.isNotBlank()) return t
            }
        }
        return ""
    }

    /** (v2.1.96) One `details` reply -> real title + poster +
     * poster headers (the poster used to be discarded, so a
     * photoless card could never heal). Blank fields stay blank;
     * nothing is invented. Returns [item] unchanged on failure. */
    private suspend fun detailsHealFor(item: HomeItem, providerName: String): HomeItem {
        val d = try {
            val params = JSONObject().put("url", item.url).put("providerName", providerName)
            if (item.repoId.isNotBlank()) params.put("repoId", item.repoId)
            callData("details", params)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return item
        }
        val backdrop = cleanNull(d.str("backgroundPosterUrl", "")).trim()
        val poster = cleanNull(d.str("poster", "")).trim()
            .ifBlank { backdrop }
        val headers = parsePosterHeaders(d)
        return item.copy(
            title = titleFromDetailsJson(d),
            poster = poster,
            backgroundPoster = backdrop.ifBlank { item.backgroundPoster },
            posterHeaders = if (headers.isNotEmpty()) headers else item.posterHeaders,
        )
    }

    private fun mergeHeal(base: HomeItem, healed: HomeItem): HomeItem = base.copy(
        title = if ((base.title.isBlank() || base.title.trim().equals("Untitled", true) || base.title.trim().equals("null", true)) && healed.title.isNotBlank()) healed.title else base.title,
        poster = if (base.poster.isBlank() && healed.poster.isNotBlank()) healed.poster else base.poster,
        backgroundPoster = if (base.backgroundPoster.isBlank() && healed.backgroundPoster.isNotBlank()) healed.backgroundPoster else base.backgroundPoster,
        posterHeaders = if (base.poster.isBlank() && healed.poster.isNotBlank() &&
            healed.posterHeaders.isNotEmpty()
        ) healed.posterHeaders else base.posterHeaders,
    )

    /**
     * (v2.1.34) Enrichment fetch: `details` under the tab/provider
     * name first; when a needed field is still blank and the
     * item's apiName differs (multi-API plugin: tab name ≠ the
     * MainAPI name the engine resolves/loads under), retry ONCE
     * under apiName before giving the queue a blank to retry.
     */
    /** Actually-visible cards reported by rails: promote their
     * blank titles to the visible lane / queue front. */
    private var lastPromoteKey: String = ""
    private var lastPromoteAtMs: Long = 0L

    fun prioritizeVisibleTitles(items: List<HomeItem>) {
        if (items.isEmpty()) return
        // Snapshot flows re-report the same viewport repeatedly;
        // promoting the identical set again rebuilds queue state
        // for nothing. Same set within 500 ms = already promoted.
        val key = items.joinToString(",") { it.id }
        val now = System.currentTimeMillis()
        if (key == lastPromoteKey && now - lastPromoteAtMs < 500L) return
        lastPromoteKey = key
        lastPromoteAtMs = now
        // (plugin-auto round) Real promotion, not a re-enqueue:
        // already-queued/resting viewport cards jump the queue
        // and take the visible lane (see TitleEnrichment).
        titleEnricher.promoteVisible(items)
    }

    /** (plugin-auto round) Plugins updated silently in the
     * background: refresh the provider tabs from local state
     * only — never force a feed reload while the selected
     * provider is unchanged / being read. */
    fun onPluginsUpdatedSilently() {
        loadProvidersLocal(silent = true)
    }

    private suspend fun fetchDetailsHeal(item: HomeItem, priority: Boolean = false): HomeItem {
        // (v2.9.4) CNC blank title, fastest reliable order:
        // worker-batch/direct race first (live-measured
        // ~1.5-3 s for a whole first screen at 32-wide
        // multiplex; Details load() per card at 8-wide was
        // the v2.9.3 bottleneck — Top Movies 0/3 on the
        // owner's phone). The exact Details-page provider
        // load() remains the fallback when the race returns
        // blank, and the queue retries until a real title
        // lands. Non-CNC cards take the exact old path.
        val isCncBlank = item.title.isBlank() &&
            CncTitleResolver.isCheapTitleCard(item)
        if (isCncBlank) {
            val raced = withTimeoutOrNull(9_000L) {
                CncTitleResolver.titleFor(item, priority, force = true)
            } ?: ""
            // (v2.9.5) No Details dependency for CNC titles:
            // a race miss used to hold this cheap-lane slot
            // through 25 s + 10 s Details loads, starving
            // every card behind it (owner: titles only after
            // Details+back). Return blank fast; the queue
            // retries the race in <=3 s until it lands.
            return if (raced.isNotBlank()) item.copy(title = raced) else item
        }
        val first = TitleEnricher.withDetailsPermit(priority) {
            withTimeoutOrNull(25_000L) { detailsHealFor(item, item.providerName) }
        } ?: item
        val merged = mergeHeal(item, first)
        if (merged.title.isNotBlank() && merged.poster.isNotBlank()) return merged
        if (item.apiName.isNotBlank() && item.apiName != item.providerName) {
            val second = TitleEnricher.withDetailsPermit(priority) {
                withTimeoutOrNull(10_000L) { detailsHealFor(item, item.apiName) }
            } ?: item
            return mergeHeal(merged, second)
        }
        return merged
    }

    private fun loadHealedIfNeeded() {
        if (healedRead == null) return
        val now = System.currentTimeMillis()
        // (v2.6.5 perf) Lock-free fast path: applyHealed calls
        // this per card per derive, and the common case (store
        // read <30 s ago) only needs the volatile stamps. The
        // synchronized block below re-checks everything, so a
        // stale race still launches exactly one read.
        if (healedLoadAttemptAtMs != 0L &&
            now - healedLoadAttemptAtMs < 30_000L
        ) return
        synchronized(healedLoadLock) {
            if (healedLoadInFlight) return
            // First load always; after that, re-read only when the
            // last attempt is stale (>30 s) so heals written by
            // Browse become visible here without a restart.
            if (healedLoaded && now - healedLoadAttemptAtMs < 30_000L) return
            if (!healedLoaded && healedLoadAttemptAtMs != 0L &&
                now - healedLoadAttemptAtMs < 30_000L
            ) return
            healedLoadInFlight = true
            healedLoadAttemptAtMs = now
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = healedRead?.invoke()
                if (data == null) {
                    // (v2.1.30) A failed/empty read must not disable
                    // healing for the whole session: healedLoaded
                    // stays as-is and the 30 s attempt throttle
                    // above bounds the retry rate.
                    return@launch
                }
                val keys = data.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val e = data.optJSONObject(k) ?: continue
                    val t = cleanNull(e.str("t", ""))
                    val poster = cleanNull(e.str("p", ""))
                    val backdrop = cleanNull(e.str("b", ""))
                    if (t.isBlank() && poster.isBlank() && backdrop.isBlank()) continue
                    val entry = HealedEntry(t, e.str("s", ""), e.str("ty", ""), e.optLong("at", 0), poster, backdrop)
                    // Merge, never clobber a fresher in-memory heal
                    // with an older stored row (same format as before).
                    val prev = healed[k]
                    if (prev == null || entry.at >= prev.at) healed[k] = entry
                }
                healedLoaded = true
                // (v2.1.30) The store may land after the first feed
                // paint (cold-start race): re-heal what is on screen
                // from the store and queue whatever is still blank.
                // Same on every stale re-read: newly visible heals
                // paint at once, remaining blanks re-queue (the
                // enricher dedupes/cools down what it already did).
                healStateFromStore()
                scheduleEnrichment()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Healing is best-effort; a failed read retries
                // after the 30 s attempt throttle.
            } finally {
                healedLoadInFlight = false
            }
        }
    }

    /** Re-apply store titles to every painted list (no network). */
    private fun healStateFromStore() {
        _uiState.update { s ->
            // (v2.6.5 perf) Reference-preserving (applyTitleToState
            // precedent): a 30 s store re-read that healed nothing
            // on screen used to hand Compose all-new lists and
            // recompose the whole Home.
            fun healList(list: List<HomeItem>): List<HomeItem> {
                var changed = false
                val out = list.map { item ->
                    val healedItem = applyHealed(item)
                    if (healedItem !== item) changed = true
                    healedItem
                }
                return if (changed) out else list
            }
            s.copy(
                heroItems = healList(s.heroItems),
                trending = healList(s.trending),
                series = healList(s.series),
                movies = healList(s.movies),
                dynamicSections = s.dynamicSections.map { sec ->
                    val healedItems = healList(sec.items)
                    if (healedItems === sec.items) sec else sec.copy(items = healedItems)
                },
                byw = healList(s.byw),
                // (v2.1.34) CW-adjacent: the long-press popup item
                // paints from its own copy — heal it too.
                lpItem = s.lpItem?.let { applyHealed(it) },
            )
        }
    }

    /** Fill a blank title/poster (+ type) from the healed store;
     * real values untouched. (v2.1.96) Poster heals too. */
    private fun applyHealed(item: HomeItem): HomeItem {
        loadHealedIfNeeded()
        if (item.title.isNotBlank() && item.poster.isNotBlank() &&
            item.backgroundPoster.isNotBlank()
        ) return item
        // (v2.1.30) The same item can be healed under its provider
        // (tab) name or its apiName depending on the surface that
        // enriched it — check both keys.
        val h = healed["${item.providerName}|${item.url}"]
            ?: if (item.apiName.isNotBlank() && item.apiName != item.providerName) {
                healed["${item.apiName}|${item.url}"]
            } else {
                null
            }
            ?: return item
        return item.copy(
            title = if (item.title.isBlank() && h.title.isNotBlank()) h.title else item.title,
            poster = if (item.poster.isBlank() && h.poster.isNotBlank()) h.poster else item.poster,
            type = if (h.type.isNotBlank()) h.type else item.type,
            backgroundPoster = if (item.backgroundPoster.isBlank() && h.backdrop.isNotBlank()) h.backdrop else item.backgroundPoster,
        )
    }

    /** Save a healed title (never a blank over a real one; max 2000, oldest evicted). */
    private fun saveHealed(item: HomeItem, syn: String = "") {
        if ((item.title.isBlank() && item.poster.isBlank() &&
                item.backgroundPoster.isBlank()) || item.url.isBlank()
        ) return
        val key = "${item.providerName}|${item.url}"
        val existing = healed[key]
        val title = item.title.ifBlank { existing?.title ?: "" }
        val poster = item.poster.ifBlank { existing?.poster ?: "" }
        val backdrop = item.backgroundPoster.ifBlank { existing?.backdrop ?: "" }
        val newSyn = syn.ifBlank { existing?.syn ?: "" }
        if (existing != null && existing.title == title &&
            existing.poster == poster && existing.syn == newSyn &&
            existing.backdrop == backdrop
        ) return
        healed[key] = HealedEntry(title, newSyn, item.type, System.currentTimeMillis(), poster, backdrop)
        // (v2.1.30) 500 evicted healed titles too eagerly once whole
        // feeds enrich (one provider can heal 100+ cards): evicted
        // titles came back as "Untitled" on the next visit. 2000
        // small entries stay cheap in the settings store.
        if (healed.size > 10000) {
            // Batch eviction: scanning for the single oldest on
            // every save past the cap was O(n) per heal. Drop the
            // oldest 512 in one pass; the next 512 saves are O(1).
            healed.entries.sortedBy { it.value.at }
                .take(healed.size - 10000 + 512)
                .forEach { healed.remove(it.key) }
        }
        try { healedWrite?.invoke(item.providerName, item.url, title, newSyn, item.type, poster, backdrop) } catch (e: Exception) { }
    }

    /** Raw progress rows (for hero resume lookup), keyed by content key. */
    // (v2.1.24 B7) Written on Dispatchers.IO, read on the Main thread.
    @Volatile
    private var progressRows: List<JSONObject> = emptyList()

    init {
        // (v2.1.27 Fix 6) posterUI / titleChars are read here, next
        // to bottomTitles: the posterUI multi-select stores the
        // Bengali option strings ("রেটিং", "সাল") and titleChars
        // stores "30" / "50" / "80" / "120" / "0" (0 = no cut).
        val posterUi = try {
            store.getSettingStringList("posterUI", listOf("রেটিং", "সাল"))
        } catch (e: Exception) {
            listOf("রেটিং", "সাল")
        }
        val titleMax = try {
            store.getSettingString("titleChars", "50").toIntOrNull() ?: 50
        } catch (e: Exception) {
            50
        }
        _uiState.update {
            it.copy(
                resumeEnabled = readBoolSetting("resume", true),
                rowTrend = readBoolSetting("rowTrend", true),
                rowCw = readBoolSetting("rowCW", true),
                bottomTitles = readBoolSetting("bottomTitles", true),
                posterShowYear = posterUi.contains("সাল"),
                posterShowRating = posterUi.contains("রেটিং"),
                titleMaxChars = titleMax,
            )
        }
        // L13: avatar photo (base64 data URL, <=20 KB) + first-letter fallback.
        val photo = try { store.getSettingString("profilePhoto", "") } catch (e: Exception) { "" }
        val pname = try { store.getSettingString("profileName", "Zayn") } catch (e: Exception) { "Zayn" }
        _uiState.update {
            it.copy(
                avatarPhoto = photo.ifBlank { null },
                avatarLetter = pname.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "Z",
                profileName = pname.trim().ifBlank { "Zayn" },
            )
        }
        loadProvidersLocal()
        loadProviders()
        loadProgress()
        checkUpdate()
        // (v2.1.23 Fix 11) Start the healed-titles read now so the store
        // is populated by the time the feed parses (providers + sections
        // take seconds to arrive).
        loadHealedIfNeeded()
    }

    // ---- settings (synchronous reads via the EngineStore cache; IO thread only) ----

    private fun readBoolSetting(key: String, def: Boolean): Boolean =
        try { store.getSettingBoolean(key, def) } catch (e: Exception) { def }

    private fun nsfwOn(): Boolean =
        try { store.getSettingStringList("media", emptyList()).contains("NSFW") } catch (e: Exception) { false }

    private fun providerOrder(): List<String> =
        try { store.getSettingStringList("providerOrder", emptyList()) } catch (e: Exception) { emptyList() }

    /** L6: update banner (arm `appUpdateCheck`, `{manual:false}`, 60 s). Best-effort, never surfaces. */
    private fun checkUpdate() {
        if (updateCheckDone) return
        updateCheckDone = true
        viewModelScope.launch(Dispatchers.IO) {
            // (v2.1.80) Never compete with cold-start provider/feed
            // loading for the network: the banner can wait a few
            // seconds, first paint cannot.
            delay(4000)
            try {
                val d = callData("appUpdateCheck", JSONObject().put("manual", false))
                if (d.optBoolean("updateAvailable", false)) {
                    _uiState.update { it.copy(updateAvailable = true, updateVersion = d.str("version", "")) }
                }
            } catch (e: Exception) {
                // No banner is the safe fallback.
            }
        }
    }

    // ---- engine call plumbing ----

    private fun nextRequestId(method: String): String =
        "$method:${System.currentTimeMillis()}:${callCounter.incrementAndGet()}"

    /** Calls the engine and unwraps `{ok, data}`; throws [EngineError] on failure.
     * Deterministic catalog/feed reads join the shared single-flight
     * (SharedEngineCalls): Home, Browse and Providers entering at
     * once used to run the same repos/repoProviders/section calls
     * two-three times over, competing with the selected feed.
     * Mutations, search, details and playback never share. */
    private suspend fun callData(
        method: String,
        params: JSONObject,
        sectionGate: Boolean = true,
    ): JSONObject {
        val shareable = method == "repos" || method == "providersLocal" ||
            method == "repoProviders" || method == "homeFeedSections" ||
            method == "homeFeed" || method == "homeFeedSection"
        val resp = if (shareable) {
            SharedEngineCalls.call(
                key = if (method == "repoProviders") {
                    // Normalised: Providers sends force=false,
                    // Home/Browse omit it — same flight.
                    store.feedCacheProfileKey() + "|repoProviders|" +
                        params.optString("repoId", "")
                } else {
                    store.feedCacheProfileKey() + "|" + method + "|" +
                        params.toString()
                },
                catalog = method == "repos" || method == "repoProviders",
                // The section permit is held by the flight, not
                // by each waiter (see SharedEngineCalls): fan-out
                // callers must NOT wrap this in the gate again.
                // Neighbour prefetch passes sectionGate=false —
                // withBackgroundPermit already holds its permit.
                section = sectionGate && method == "homeFeedSection",
                // Execution budget per arm, each above the
                // engine dispatch cap for that arm (repoProviders
                // 120 s, homeFeed 60/180 s, homeFeedSection
                // 45/165 s) so a slow-but-legit provider is cut
                // by the engine first; the local arms and
                // homeFeedSections have no engine cap, so the
                // flight budget is their only bound.
                timeoutMs = when (method) {
                    "repos", "providersLocal" -> 30_000L
                    "repoProviders" -> 135_000L
                    "homeFeedSection", "homeFeedSections" -> 180_000L
                    else -> SharedEngineCalls.DEFAULT_TIMEOUT_MS
                },
            ) { engine.call(method, params, nextRequestId(method)) }
        } else {
            engine.call(method, params, nextRequestId(method))
        }
        if (!resp.optBoolean("ok", false)) {
            throw EngineError(resp.str("code", "engine_error"), resp.str("message", "Engine error"))
        }
        val data = resp.optJSONObject("data") ?: JSONObject()
        // homeFeedSections nests its own error inside `data` (ok(errJson)).
        if (data.has("ok") && !data.optBoolean("ok", true)) {
            throw EngineError(data.str("code", "engine_error"), data.str("message", "Engine error"))
        }
        return data
    }

    class EngineError(val code: String, message: String) : Exception(message)

    // ---- providers ----

    /**
     * (v2.1.25 Fix 2) Local-first provider load: serve tabs from the
     * disk snapshot + live Room ON state (providersLocal arm — no
     * network) so tabs paint at cold start without waiting on a
     * manifest fetch. The network loadProviders() still runs after
     * this and replaces the list with the fresh fetch when it lands;
     * if the network list already arrived first, the local list is
     * skipped so a stale snapshot never overwrites fresh data. When
     * there is no snapshot yet (first launch) this is a no-op and the
     * network path is the only source, as before.
     */
    private fun loadProvidersLocal(silent: Boolean = false) {
        val seq = providerLoadSeq.incrementAndGet()
        if (silent) silentApplySeq.set(seq)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("providersLocal", JSONObject().put("nsfw", nsfwOn()))
                val rememberedBefore = savedProviderKey
                noteTombstonedKeys(data)
                // Engine healed savedProvider (removed selected
                // -> first remaining ON): adopt it when our
                // remembered key was the removed one.
                val engineSaved = data.str("savedProvider", "")
                if (rememberedBefore != null &&
                    rememberedBefore in tombstonedProviderKeys
                ) {
                    savedProviderKey = engineSaved.takeIf {
                        it.isNotBlank() && it !in tombstonedProviderKeys
                    }
                }
                val providers = parseLocalProviders(data)
                // (v2.1.28 Fix 1) Local ON state is live Room state,
                // fresher than any in-flight manifest fetch: apply it
                // even when tabs already show (a provider just turned
                // ON/OFF in Providers must appear/disappear on return
                // instantly, not after a network fetch — or never,
                // when that fetch fails). An empty local list is
                // authoritative too (ON pairs drive it; degraded rows
                // cover ON providers with no snapshot).
                applyProviders(providers, seq)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No local list: the network load is the fallback.
            }
        }
    }

    /** Record engine-reported tombstoned keys and clear a
     * remembered selected provider that is among them. */
    private fun noteTombstonedKeys(data: JSONObject) {
        val arr = data.optJSONArray("tombstonedKeys") ?: return
        val keys = (0 until arr.length()).map { arr.str(it) }
            .filter { it.isNotBlank() }.toSet()
        if (keys.isEmpty()) return
        tombstonedProviderKeys = tombstonedProviderKeys + keys
        if (savedProviderKey in tombstonedProviderKeys) {
            savedProviderKey = null
        }
    }

    /** Parse the providersLocal arm reply (same row shape as repoProviders, plus key/parent). */
    private fun parseLocalProviders(data: JSONObject): List<HomeProvider> {
        val rows = data.optJSONArray("providers") ?: return emptyList()
        val out = mutableListOf<HomeProvider>()
        for (j in 0 until rows.length()) {
            val r = rows.optJSONObject(j) ?: continue
            val name = r.str("name", "")
            if (name.isBlank()) continue
            out.add(
                HomeProvider(
                    key = r.str("key", "${r.str("repoId", "")}|$name"),
                    repoId = r.str("repoId", ""),
                    name = name,
                    parent = r.str("parent", ""),
                    mainUrl = r.str("mainUrl", ""),
                    lang = r.str("lang", ""),
                    healthBad = r.str("health", "") == "bad",
                    pluginName = r.str("pluginName", ""),
                    iconUrl = r.str("iconUrl", ""),
                ),
            )
        }
        // (v2.1.68) Same order as fetchProviders: stored providerOrder
        // first; unordered keep manifest (repo JSON) order — the
        // stable sort preserves providersLocal's row order.
        // (v2.1.29 Bug 1) De-dupe by key: duplicate Lazy keys crash.
        val orderIndex = providerOrder().withIndex().associate { (i, k) -> k to i }
        return out.distinctBy { it.key }.sortedWith(
            compareBy<HomeProvider> { orderIndex[it.key] ?: Int.MAX_VALUE }
        )
    }

    /** (v2.1.25 Fix 2) Empty-state retry: re-run the network provider load. */
    fun retryProviders() {
        loadProvidersLocal()
        loadProviders(force = true)
    }

    fun loadProviders(force: Boolean = false) {
        val seq = providerLoadSeq.incrementAndGet()
        providerJob?.cancel()
        // (v2.1.28 Fix 3) Known tabs stay painted: loading only
        // when no provider list is known yet (returning Home used
        // to flash the loading state over known tabs).
        _uiState.update { it.copy(providersLoading = it.providers.isEmpty()) }
        providerJob = viewModelScope.launch(Dispatchers.IO) {
            var attempt = 0
            while (true) {
                try {
                    val fetched = fetchProviders()
                    // (v2.1.28 Fix 1) Partial failure must not delete
                    // tabs: a repo whose manifest fetch failed keeps
                    // its previous (local/network) tabs until a fetch
                    // for THAT repo answers. The old shape replaced
                    // the whole list, so one repo timing out made its
                    // ON providers vanish from Home ("does not come
                    // to my home page" / "turns off by itself").
                    // Remembered selected provider removed from
                    // a manifest that just answered (or
                    // tombstoned): clear the memory so the
                    // fallback tab stands, instead of restoring
                    // the gone provider on every later load.
                    // Rename-equivalent presence keeps it (the
                    // applyProviders rename follow handles it).
                    savedProviderKey?.let { saved ->
                        val savedRepo = saved.substringBefore("|", "")
                        val savedName = saved.substringAfter("|", "")
                        val absent = saved in tombstonedProviderKeys ||
                            (savedRepo in fetched.succeededRepoIds &&
                                saved !in fetched.presentKeys &&
                                fetched.presentKeys.none { present ->
                                    present.substringBefore("|", "") == savedRepo &&
                                        providerNameEquivalent(
                                            present.substringAfter("|", ""),
                                            savedName,
                                        )
                                })
                        if (absent) savedProviderKey = null
                    }
                    val kept = _uiState.value.providers.filter {
                        it.repoId in fetched.allRepoIds && it.repoId !in fetched.succeededRepoIds
                    }
                    val orderIndex = providerOrder().withIndex().associate { (i, k) -> k to i }
                    val fetchedKeys = fetched.providers.mapTo(HashSet()) { it.key }
                    val merged = (fetched.providers + kept.filter { k ->
                        k.key !in fetchedKeys
                    }).sortedWith(
                        compareBy<HomeProvider> { orderIndex[it.key] ?: Int.MAX_VALUE }
                                )
                    applyProviders(merged, seq)
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    attempt++
                    if (attempt > PROVIDER_LOAD_RETRIES) {
                        // (v2.1.29 Home flicker) A stale load must not
                        // touch loading/empty state a newer load owns.
                        if (seq >= providerAppliedSeq.get()) {
                            _uiState.update { it.copy(providersLoading = false, emptyNoProvider = it.providers.isEmpty()) }
                        }
                        return@launch
                    }
                    delay(PROVIDER_LOAD_RETRY_DELAY_MS)
                }
            }
        }
    }

    /** `repos` + one `repoProviders` per repo (max 4 in flight, repo order). */
    private data class FetchedProviders(
        val providers: List<HomeProvider>,
        val succeededRepoIds: Set<String>,
        val allRepoIds: Set<String>,
        /** Every provider key (name + pluginName forms) the
         * succeeded manifests still list, ON or OFF. A
         * remembered selected key from a succeeded repo that
         * is absent here was removed from the manifest. */
        val presentKeys: Set<String> = emptySet(),
    )

    private suspend fun fetchProviders(): FetchedProviders {
        val reposData = callData("repos", JSONObject())
        val repos = reposData.optJSONArray("repos")
            ?: return FetchedProviders(emptyList(), emptySet(), emptySet())
        val nsfw = nsfwOn()
        val out = mutableListOf<HomeProvider>()
        // (v2.1.25 Fix 2) Repos whose manifest fetch answered (even
        // with zero ON providers). A repo that answered is a
        // legitimate empty list; only when EVERY repo failed is the
        // whole load a failure (see the throw below).
        val succeeded = Collections.synchronizedSet(mutableSetOf<String>())
        val presentKeys = Collections.synchronizedSet(mutableSetOf<String>())
        coroutineScope {
            // Catalog concurrency is the SHARED budget in
            // SharedEngineCalls (8 across Home/Browse/Providers),
            // not a per-VM semaphore stacking on top of theirs.
            val jobs: List<Deferred<List<HomeProvider>>> = (0 until repos.length()).mapNotNull { i ->
                val repo = repos.optJSONObject(i) ?: return@mapNotNull null
                val repoId = repo.str("id", "")
                val repoName = repo.str("name", "")
                async {
                    run {
                        try {
                            val data = callData("repoProviders", JSONObject().put("repoId", repoId))
                            succeeded.add(repoId)
                            noteTombstonedKeys(data)
                            val rows = data.optJSONArray("providers") ?: return@run emptyList<HomeProvider>()
                            for (j in 0 until rows.length()) {
                                val r = rows.optJSONObject(j) ?: continue
                                r.str("name", "").takeIf { it.isNotBlank() }
                                    ?.let { presentKeys += "$repoId|$it" }
                                r.str("pluginName", "").takeIf { it.isNotBlank() }
                                    ?.let { presentKeys += "$repoId|$it" }
                            }
                            val list = mutableListOf<HomeProvider>()
                            for (j in 0 until rows.length()) {
                                val r = rows.optJSONObject(j) ?: continue
                                if (!r.optBoolean("on", false)) continue
                                if (r.optBoolean("autoOff", false)) continue
                                if (r.optBoolean("noApi", false)) continue
                                val typesArr = r.optJSONArray("types")
                                val types = (0 until (typesArr?.length() ?: 0)).map { k ->
                                    typesArr!!.str(k, "")
                                }
                                // NSFW-only providers stay hidden while NSFW is off (HTML :11000).
                                if (types.isNotEmpty() && !nsfw && types.all { it == "NSFW" }) continue
                                val name = r.str("name", "")
                                if (name.isBlank()) continue
                                list.add(
                                    HomeProvider(
                                        key = "$repoId|$name",
                                        repoId = repoId,
                                        name = name,
                                        parent = repoName,
                                        mainUrl = r.str("mainUrl", ""),
                                        lang = r.str("lang", ""),
                                        healthBad = r.str("health", "") == "bad",
                                        pluginName = r.str("pluginName", ""),
                                        iconUrl = r.str("iconUrl", ""),
                                    ),
                                )
                            }
                            list
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            emptyList()
                        }
                    }
                }
            }
            // Repo order preserved: await in order.
            for (job in jobs) {
                out.addAll(job.await())
            }
        }
        // (v2.1.25 Fix 2) Total failure must reach the retry loop:
        // per-repo failures were swallowed to emptyList, so a dead
        // network at cold start looked like "no providers" and never
        // retried — applyProviders([]) set emptyNoProvider with no
        // automatic re-trigger. If every repo failed AND at least one
        // repo exists, throw so loadProviders retries (3×3 s) and the
        // empty state offers Try Again. A repo that answered — even
        // with zero ON providers — is a legitimate empty list, never
        // a retry.
        if (repos.length() > 0 && succeeded.isEmpty()) {
            throw EngineError("providers_unavailable", "Could not reach any repository")
        }
        // (v2.1.68) Order: stored providerOrder first; unordered keep
        // manifest (repo JSON) order — rows arrive in plugins.json
        // order with inner APIs grouped, and the stable sort
        // preserves it. No A-Z: default = the repo's own order.
        // (v2.1.29 Bug 1) De-dupe by key: duplicate Lazy keys crash.
        val order = providerOrder()
        // (v2.6.5 perf) First-index map, not indexOf inside the
        // comparator (O(providers) per comparison). First wins,
        // exactly like indexOf.
        val orderIndex = HashMap<String, Int>()
        order.forEachIndexed { i, k -> if (k !in orderIndex) orderIndex[k] = i }
        val sorted = out.distinctBy { it.key }.sortedWith(
            compareBy<HomeProvider> { orderIndex[it.key] ?: Int.MAX_VALUE }
        )
        val allRepoIds = (0 until repos.length()).mapNotNull {
            repos.optJSONObject(it)?.str("id", "")?.takeIf { id -> id.isNotBlank() }
        }.toSet()
        return FetchedProviders(
            sorted, succeeded.toSet(), allRepoIds, presentKeys.toSet(),
        )
    }

    /** Name equivalence for a renamed tab (plugin name -> API name,
     * e.g. MLSBDProvider -> Mlsbd): normalised, trailing "Provider"
     * stripped — same rule the engine matcher uses. */
    private fun providerNameEquivalent(a: String, b: String): Boolean {
        fun norm(x: String): String {
            var t = x.lowercase().replace(NAME_NORM_REGEX, "")
            if (t.endsWith("provider")) t = t.dropLast("provider".length)
            return t
        }
        return norm(a) == norm(b)
    }


    /**
     * (v2.1.73 owner order rule) SonyLIV is an outer provider while
     * Hotstar/JioHotstar is an inner provider of another plugin, so
     * repository JSON order alone cannot place SonyLIV right after
     * Hotstar. This name-only ordering rule (the provider itself is
     * NOT bundled in the app — it only exists if the owner adds a
     * repository that contains it) moves every SonyLIV tab to
     * immediately after the Hotstar/JioHotstar tab. Every other
     * provider keeps its existing relative order, so the owner's
     * drag arrangement and the Default (repository) order are both
     * respected for all other providers. If either provider is
     * absent/OFF, the list is returned unchanged.
     */
    private fun applySonyLivAfterHotstar(providers: List<HomeProvider>): List<HomeProvider> {
        fun norm(x: String): String {
            var t = x.lowercase().replace(NAME_NORM_REGEX, "")
            if (t.endsWith("provider")) t = t.dropLast("provider".length)
            return t
        }
        fun isSony(p: HomeProvider): Boolean =
            norm(p.name) == "sonyliv" || norm(p.pluginName) == "sonyliv"
        fun isHotstar(p: HomeProvider): Boolean =
            norm(p.name) == "hotstar" || norm(p.name) == "jiohotstar"
        val sony = providers.filter { isSony(it) }
        if (sony.isEmpty() || providers.none { isHotstar(it) }) return providers
        val rest = providers.filterNot { isSony(it) }.toMutableList()
        val hotstarIndex = rest.indexOfFirst { isHotstar(it) }
        rest.addAll(hotstarIndex + 1, sony)
        return rest
    }

    private fun applyProviders(providersIn: List<HomeProvider>, seq: Long) {
        synchronized(providerApplyLock) {
        // (v2.1.29 Home flicker) A load that started before the last
        // applied one is stale (pre-restore / pre-toggle / pre-expansion
        // state): dropping it stops tabs -> empty -> tabs flipping when
        // the local+network pair lands out of order.
        if (seq < providerAppliedSeq.get()) return
        val silentRefresh = seq == silentApplySeq.get()
        // (v2.1.29 Bug 1) De-dupe by key at the apply choke point.
        val providers = applySonyLivAfterHotstar(providersIn.distinctBy { it.key })
        val current = _uiState.value
        // (v2.1.29 Home flicker) An empty result must not delete known
        // tabs on first sight: the local and network reads can
        // legitimately disagree for one cycle (manifest row gone /
        // autoOff / noApi filtering on one path only), and applying
        // that empty flipped Home between the tab row + feed error and
        // "No provider selected" seconds apart (owner video). Keep the
        // known tabs and confirm with one fresh local read (live ON
        // state); only a second consecutive empty — the user really
        // turned everything OFF / removed the repo — applies empty.
        if (providers.isEmpty() && current.providers.isNotEmpty()) {
            providerAppliedSeq.set(seq)
            if (!emptyConfirmPending) {
                emptyConfirmPending = true
                _uiState.update { it.copy(providersLoading = false, emptyNoProvider = false) }
                loadProvidersLocal(silent = silentRefresh)
                return
            }
            emptyConfirmPending = false
        } else if (providers.isNotEmpty()) {
            emptyConfirmPending = false
        }
        providerAppliedSeq.set(seq)
        // A tombstoned remembered provider is removed, not
        // temporarily absent: forget it before selection so
        // the first remaining tab stands.
        if (savedProviderKey in tombstonedProviderKeys) {
            savedProviderKey = null
        }
        // provider_not_found refresh budget: keys that left
        // the tab list earn a fresh one-refresh budget if the
        // provider ever returns; keys still tabbed keep theirs.
        val tabKeys = providers.map { it.key }.toSet()
        providerNotFoundRefreshedFor.retainAll(tabKeys)
        // (v2.1.28 Fix 1) A selected tab that renamed itself (plugin
        // name expanded to API names after load) must follow the
        // rename, not fall back to the first provider — that jump
        // read as "the provider changed / turned off by itself".
        fun renamedKey(oldKey: String?): String? {
            if (oldKey == null) return null
            val repoId = oldKey.substringBefore("|", "")
            val name = oldKey.substringAfter("|", "")
            if (repoId.isBlank() || name.isBlank()) return null
            return providers.firstOrNull {
                it.repoId == repoId && providerNameEquivalent(it.name, name)
            }?.key
        }
        // (v2.1.74) A saved key that is absent right now (provider
        // still loading / temporarily OFF in this list) is REMEMBERED
        // in savedProviderKey and restored the moment it returns —
        // the fallback below is display-only and never overwrites it.
        val renamedSaved = renamedKey(savedProviderKey)
        val selected = when {
            // Silent plugin-update refresh: tabs may refresh, but
            // the selected tab/feed the user is reading never
            // changes underneath them.
            silentRefresh && current.selectedKey != null -> current.selectedKey
            savedProviderKey != null && providers.any { it.key == savedProviderKey } -> savedProviderKey
            current.selectedKey != null && providers.any { it.key == current.selectedKey } -> current.selectedKey
            else -> renamedKey(current.selectedKey) ?: renamedSaved
                ?: providers.firstOrNull()?.key
        }
        _uiState.update {
            it.copy(
                providers = providers,
                providersLoading = false,
                emptyNoProvider = providers.isEmpty(),
                selectedKey = selected,
            )
        }
        if (!silentRefresh && selected != null && selected != current.selectedKey) {
            // (v2.1.24 B2) Force: applyProviders already wrote the new key
            // into state above, so the same-tab guard in selectProvider
            // would see selectedKey == key and drop the new provider's feed.
            selectProvider(selected, userInitiated = false, force = true)
        }
        // (v2.1.74) Fallback selection NEVER persists: the old shape
        // saved whatever applyProviders fell back to (first tab /
        // renamed current), so a saved provider that was merely
        // absent for one load was permanently replaced. The ONE
        // persist here is the saved provider returning under its
        // renamed key (plugin name -> API name, Bug 31): that is
        // the same saved identity, so its key updates in memory
        // first, then on disk via the callback.
        if (!silentRefresh && selected != null && renamedSaved != null &&
            selected == renamedSaved && savedProviderKey != selected
        ) {
            savedProviderKey = selected
            onProviderSelected?.invoke(selected)
        }
        watchCollapsedTabs(providers)
        }
    }

    /** (v2.1.29 multi-API tabs) See collapsedWatchJob. A collapsed
     * tab is name == pluginName with no per-API siblings painted
     * for that plugin yet. Stops as soon as tabs expand (or after
     * ~2 min, the load job's own budget). */
    private fun watchCollapsedTabs(providers: List<HomeProvider>) {
        // One pass: a plugin is expanded when any sibling row
        // carries a different API name (was an O(n²) none-scan).
        val expandedPlugins = HashSet<String>()
        for (p in providers) {
            if (p.pluginName.isNotBlank() && p.name != p.pluginName) {
                expandedPlugins.add(p.pluginName)
            }
        }
        val collapsedKeys = providers.filter { p ->
            p.pluginName.isNotBlank() && p.name == p.pluginName &&
                p.pluginName !in expandedPlugins
        }.map { it.key }.toSet()
        if (collapsedKeys.isEmpty()) {
            collapsedWatchTries = 0
            collapsedWatchKeys = emptySet()
            collapsedWatchJob?.cancel()
            collapsedWatchJob = null
            return
        }
        // A genuinely new collapsed tab gets a fresh watch budget;
        // the same unexpandable tab (single-API plugin whose API
        // shares the plugin name) is not re-polled forever.
        if (collapsedKeys != collapsedWatchKeys) {
            collapsedWatchKeys = collapsedKeys
            collapsedWatchTries = 0
        }
        if (collapsedWatchJob?.isActive == true) return
        collapsedWatchJob = viewModelScope.launch(Dispatchers.IO) {
            while (collapsedWatchTries < 24) {
                delay(5_000L)
                collapsedWatchTries++
                loadProvidersLocal()
                // applyProviders re-enters watchCollapsedTabs; if
                // tabs expanded it cancels this job. Also refresh
                // the manifest list occasionally so a first-ever
                // load's per-API rows land even without a snapshot.
                if (collapsedWatchTries % 4 == 0) loadProviders(force = true)
            }
        }
    }

    /** D6: once-only page-ready reload. */
    private var pageReadyReloadDone = false

    /** Called by MainActivity once the native UI is ready (first-sight flips may have landed). */
    fun onPageReady() {
        if (pageReadyReloadDone) return
        pageReadyReloadDone = true
        loadProviders(force = true)
    }

    /** Saved provider from the native store (`savedProvider` setting), read by MainActivity.
     * D5: `allowOverride` is true only for the restore path (MainActivity reads the
     * saved key after process death) — a user's explicit Compose choice wins otherwise. */
    fun applySavedProvider(key: String?, allowOverride: Boolean = false) {
        if (key.isNullOrBlank()) return
        // A tombstoned saved key must never be remembered again
        // (stale MainActivity memory / process-death bundle).
        if (key in tombstonedProviderKeys) {
            if (savedProviderKey == key) savedProviderKey = null
            return
        }
        val state = _uiState.value
        // (v2.1.74) A stale saved read must not fight an explicit
        // user choice: without allowOverride (restore only), a
        // different key is ignored entirely — not even remembered,
        // or the next applyProviders would resurrect it over the
        // user's tab. With no user choice yet, the key is
        // remembered even while absent and restored on return.
        if (userSelectedProvider && !allowOverride && state.selectedKey != key) return
        savedProviderKey = key
        if (allowOverride) userSelectedProvider = false
        if (state.providers.any { it.key == key } && state.selectedKey != key) {
            selectProvider(key, userInitiated = false)
        }
    }

    // ---- feed ----

    fun selectProvider(key: String, userInitiated: Boolean = true, force: Boolean = false) {
        if (userInitiated) {
            // Explicit tap: this tab earns one fresh
            // provider_not_found refresh again.
            providerNotFoundRefreshedFor.remove(key)
            userSelectedProvider = true
            // (v2.1.74) In-memory first: the saved key is updated
            // synchronously here, before the async disk write the
            // callback schedules, so a showHome re-read can never
            // resurrect the previous provider.
            savedProviderKey = key
        }
        val state = _uiState.value
        // (v2.1.23 Fix 12 refinement) Same-tab tap while its feed is
        // already loading must NOT cancel + restart the load: that
        // discarded the partial sections and restarted a slow fetch. A
        // failed load still retries on tap — then feedLoading is false,
        // so it falls through to loadFeed as before.
        // (v2.1.24 B2) The guard only applies to a genuine same-tab tap:
        // when the key actually changed (force, e.g. from applyProviders),
        // the new provider's feed must load even though the old feed is
        // still on screen.
        // (v2.1.27 Fix 1) The guard must ALSO let a failed tab through:
        // after a failed switch selectedKey is already the failed
        // provider while heroItems are still the PREVIOUS provider's
        // stale content, so the old guard swallowed every re-tap on
        // that tab forever — the user could never retry it by tapping.
        // A present feedError means "this tab has something to retry".
        // (v2.1.29 Disney tap) The guard must also let a STALE cached
        // feed refresh on re-tap: it used to return before the cache
        // check, so a stale (or wrong) painted feed never refreshed
        // on tap and only pull-to-refresh — which removes the cache
        // and foreground-loads — ever switched the content.
        if (!force && state.selectedKey == key && state.feedError == null && (state.heroItems.isNotEmpty() || state.feedLoading)) {
            val cachedSame = cachedFeed(key)
            if (!state.feedLoading && cachedSame != null &&
                System.currentTimeMillis() - cachedSame.at >= FEED_FRESH_MS
            ) {
                loadFeed(key, force = false, background = true)
            }
            return
        }
        // Epoch FIRST, before any cancellation: a cancelled
        // load's continuation must already see itself stale
        // while selectedKey still shows the old provider.
        val epoch = selectionEpoch.incrementAndGet()
        feedJob?.cancel()
        diskFeedJob?.cancel()
        loadMoreJobs.values.forEach { it.cancel() }
        loadMoreJobs.clear()
        // (v2.8.9) Tapping the neighbour being preloaded
        // joins it (its arrived sections already paint from
        // cache; the preload keeps filling behind) instead
        // of cancelling the work the tap needs.
        if (prefetchTargetKey != key) cancelProviderPrefetch()
        // (v2.4.7 buffering audit) Switching provider cancels the
        // OTHER providers' section fetches + retries too. The
        // shared deferreds are deliberately detached from feedJob,
        // so cancelling feedJob alone left A and B downloading to
        // completion (up to the 60 s cap) alongside C, competing
        // with resolve/playback. Caches are kept: returning to a
        // tab still paints instantly.
        feedInFlight.entries.filter { entry ->
            entry.key != key &&
                _uiState.value.providers.firstOrNull { it.key == entry.key }?.name !in ownSolverNames
        }.forEach { it.value.cancel() }
        prefetchNegativeUntil.remove(key)
        feedRetryJobs.entries.filter { it.key != key }.forEach { it.value.cancel() }
        val cached = cachedFeed(key)
        synchronized(selectionLock) { _uiState.update {
            it.copy(
                selectedKey = key,
                feedError = null,
                heroIndex = 0,
                // (v2.1.29 Disney tap) No cached feed for THIS provider
                // and the painted feed belongs to another one: clear
                // it so this provider's own skeleton shows. Keeping
                // the previous provider's content painted under the
                // new tab (with no loading indicator) read as "the
                // tap did not switch" — worst on the first tap after
                // turning a provider ON, while its plugin downloads.
                // With a cache, its own stale feed paints instantly
                // below, as before. Continue Watching is
                // provider-independent and stays.
                dynamicSections = if (cached == null && it.feedKey != key) emptyList() else it.dynamicSections,
                trending = if (cached == null && it.feedKey != key) emptyList() else it.trending,
                series = if (cached == null && it.feedKey != key) emptyList() else it.series,
                movies = if (cached == null && it.feedKey != key) emptyList() else it.movies,
                heroItems = if (cached == null && it.feedKey != key) emptyList() else it.heroItems,
                byw = if (cached == null && it.feedKey != key) emptyList() else it.byw,
                feedLoading = if (cached == null) true else it.feedLoading,
                refreshing = false,
                showPicker = false,
                // (v2.1.35) Filter is provider-scoped: switching
                // provider clears it (never silently re-applied to
                // a different provider's catalogue).
                showFilter = false,
                appliedFilter = if (it.selectedKey != key) HomeFilter() else it.appliedFilter,
            )
        } }
        // (v2.1.74) Only an explicit user selection persists. A
        // fallback/restore selection (userInitiated=false) paints
        // its feed but never writes savedProvider.
        if (userInitiated && state.selectedKey != key) onProviderSelected?.invoke(key)
        if (cached != null) {
            // (v2.1.28 Fix 1) Cache-first tab switch: a known feed
            // paints instantly at ANY age; a stale one refreshes in
            // the background instead of holding the previous
            // provider's feed (or a skeleton) until the network
            // answers. Fresh (<5 min) skips the refresh, as before.
            deriveFromSections(cached.sections, key, epoch = epoch)
            onFeedSettledInternal(key, epoch)
            if (System.currentTimeMillis() - cached.at < FEED_FRESH_MS) return
            loadFeed(key, force = false, background = true, epoch = epoch)
            return
        }
        // (v2.1.74) Disk-first: a previous session's feed for this
        // profile + provider paints stale instantly and refreshes
        // behind it, instead of a cold skeleton. No disk feed (or
        // a corrupt/other-provider file) falls through to the
        // foreground network load exactly as before.
        val profileKey = store.feedCacheProfileKey()
        diskFeedJob = viewModelScope.launch(Dispatchers.IO) {
            val disk = FeedCacheCodec.decodeEntry(
                try { store.readFeedCache(key) } catch (e: Exception) { null },
                key,
            )
            // Disk continuation guard: epoch (not just the key,
            // so A -> B -> A cannot resurrect this read), plus
            // the profile identity captured at selection time.
            if (!isCurrentSelection(key, epoch)) return@launch
            if (profileKey != store.feedCacheProfileKey()) return@launch
            if (disk != null && disk.sections.any { it.items.isNotEmpty() }) {
                adoptDiskFeed(key, disk.sections, disk.atMs, disk.complete)
                deriveFromSections(disk.sections, key, epoch = epoch)
                onFeedSettledInternal(key, epoch)
                // A partial disk feed is stale however new its
                // timestamp looks: refresh behind the paint.
                if (disk.complete &&
                    System.currentTimeMillis() - disk.atMs < FEED_FRESH_MS
                ) {
                    updateIfCurrentSelection(key, epoch) {
                        it.copy(feedLoading = false, refreshing = false)
                    }
                    return@launch
                }
                loadFeed(key, force = false, background = true, epoch = epoch)
                return@launch
            }
            loadFeed(key, force = false, epoch = epoch)
        }
    }

    fun refreshFeed() {
        val key = _uiState.value.selectedKey ?: return
        // Epoch first: the superseded load/disk/loadMore
        // continuations must not paint or clear this refresh.
        val epoch = selectionEpoch.incrementAndGet()
        diskFeedJob?.cancel()
        loadMoreJobs.values.forEach { it.cancel() }
        loadMoreJobs.clear()
        // A user refresh supersedes any background retry merge for
        // the old load and any in-flight shared fetch result.
        bumpFeedGen(key)
        feedRetryJobs[key]?.cancel()
        SharedFeedCache.remove(store.feedCacheProfileKey(), key)
        // (v2.1.30) A user refresh also retries resting blank titles
        // at once instead of waiting out the enrichment rest window.
        titleEnricher.clearAttempts()
        updateIfCurrentSelection(key, epoch) { it.copy(refreshing = true) }
        loadFeed(key, force = true, epoch = epoch)
    }

    fun retryFeed() {
        val key = _uiState.value.selectedKey ?: return
        providerNotFoundRefreshedFor.remove(key)
        // (v2.4.7 buffering audit) Try Again while a load is
        // already running joins it; forcing a second fan-out
        // was one of the duplicate-fetch paths in the log.
        val running = feedInFlight[key]?.isActive == true
        if (running) {
            loadFeed(key, force = false)
        } else {
            val epoch = selectionEpoch.incrementAndGet()
            diskFeedJob?.cancel()
            loadMoreJobs.values.forEach { it.cancel() }
            loadMoreJobs.clear()
            loadFeed(key, force = true, epoch = epoch)
        }
    }

    private fun loadFeed(
        key: String,
        force: Boolean,
        background: Boolean = false,
        epoch: Long = selectionEpoch.get(),
        interruptedRetry: Boolean = false,
    ) {
        val profileKey = store.feedCacheProfileKey()
        feedJob?.cancel()
        val job = viewModelScope.launch(Dispatchers.IO) {
            val provider = _uiState.value.providers.firstOrNull { it.key == key } ?: run {
                // Vanished key (removed provider): clear the
                // remembered selection and fall back to the
                // first remaining tab instead of erroring on a
                // provider that no longer exists — retrying it
                // was the provider_not_found loop. No remaining
                // tab = honest error (v2.1.27 Fix 1).
                if (!isCurrentSelection(key, epoch)) return@launch
                if (savedProviderKey == key) savedProviderKey = null
                val fallback = _uiState.value.providers.firstOrNull()
                if (fallback != null) {
                    selectProvider(fallback.key, userInitiated = false, force = true)
                } else {
                    updateIfCurrentSelection(key, epoch) {
                        it.copy(feedLoading = false, refreshing = false, feedError = feedErrorText("provider_not_found", null))
                    }
                }
                return@launch
            }
            // (v2.4.7 buffering audit) A background stale-refresh
            // parks for the WHOLE play before it starts fetching
            // (same rule as the section retry since v2.3.7): the
            // main section loads never checked playback, so a
            // refresh triggered around Play ran a 10-wide fan-out
            // against segment download. Foreground taps proceed
            // (user intent, not playing). Parking sits outside
            // the 60 s whole-feed cap, so a long video cannot
            // turn the parked refresh into a timeout banner.
            if (background) {
                while (TitleEnricher.playbackActive) delay(400L)
            }
            // Parked/background loads re-check ownership before
            // fetching: a switch during the park must not start
            // a fan-out for the provider the user left, nor set
            // loading on the new provider's screen.
            if (!isCurrentSelection(key, epoch)) return@launch
            // Queue ownership follows the selected inner API
            // before the fan-out starts.
            titleEnricher.onProviderSwitched(provider.name)
            updateIfCurrentSelection(key, epoch) {
                it.copy(feedLoading = true, feedError = null)
            }
            try {
                // (v2.6.2) No whole-feed cap: per-section
                // terminal budgets + progressive paint.
                // (v2.1.74) A user refresh forces a NEW fetch instead of
                // joining a prefetch that started before the refresh.
                // Every feed fan-out (foreground, background
                // stale-refresh, prefetch join) holds the feed
                // token: non-visible title probes park and the
                // one-wide visible lane yields to sections and
                // posters. The plugin-auto round exempted
                // background refreshes and posters stopped
                // arriving on the owner's phone.
                val feedToken = TitleEnricher.beginForegroundFeed()
                val (feedResult, gen) = try {
                    fetchFeedShared(provider, forceNew = force)
                } finally {
                    TitleEnricher.endForegroundFeed(feedToken)
                }
                val sections = feedResult.sections
                // (v2.1.25 Fix 6e) Sections that all arrive empty are
                // the same "no content" as no sections at all — without
                // this the screen painted tabs + dock over nothing
                // instead of the error + Try Again.
                if (sections.isEmpty() || sections.all { it.items.isEmpty() }) throw EngineError("no_content", "No content found")
                // (v2.1.74) Cache (memory + disk) even if the user
                // switched away mid-fetch: returning to this tab
                // then paints instantly. Painting itself stays
                // guarded to the selected provider below.
                // Partial feed (some rails still missing): paint
                // it now, but cache it INCOMPLETE with a stale
                // timestamp so the next visit refreshes behind
                // the paint. Caching it fresh/complete pinned
                // the missing rails out for the whole fresh
                // window — and See All then read the partial
                // cache as the whole section.
                cacheFeed(
                    key, sections,
                    if (feedResult.complete) {
                        System.currentTimeMillis()
                    } else {
                        System.currentTimeMillis() - FEED_FRESH_MS
                    },
                    complete = feedResult.complete,
                    gen = gen, profileKey = profileKey,
                )
                providerNotFoundRefreshedFor.remove(key)
                if (!isCurrentSelection(key, epoch)) return@launch
                deriveFromSections(sections, key, epoch = epoch)
                loadLibraryMembership()
                updateIfCurrentSelection(key, epoch) {
                    it.copy(feedLoading = false, refreshing = false)
                }
                onFeedSettledInternal(key, epoch)
            } catch (e: TimeoutCancellationException) {
                // (v2.1.23 Fix 12) TimeoutCancellationException IS a
                // CancellationException, so it must be caught FIRST —
                // rethrowing it would leave feedLoading=true and the
                // skeleton spinning forever. Route it to the same error
                // path as any other feed failure (error + Try Again).
                // (v2.1.27 Fix 1) The error is set ALWAYS now: the old
                // `if (hadContent) null` swallowed it whenever the
                // previous provider's feed was still on screen, so a
                // failed switch looked like a no-op tap. The screen
                // shows the error + Try Again over the stale feed.
                val message = feedErrorText("timeout", null)
                updateIfCurrentSelection(key, epoch) {
                    it.copy(
                        feedLoading = false,
                        refreshing = false,
                        // (v2.1.29 Disney tap) Background refresh
                        // failure is honest too: silently keeping a
                        // stale feed with no banner and a same-tab
                        // guard that swallows re-taps left the tap
                        // permanently stuck on old content; only
                        // pull-to-refresh recovered. Banner + Try
                        // Again over the stale feed, like foreground.
                        // Never banner a tab the user already left.
                        feedError = if (it.selectedKey == key) message else it.feedError,
                    )
                }
            } catch (e: CancellationException) {
                // Only the still-owning job may clear refreshing:
                // a superseded job (switch/refresh) clearing it
                // hid the new load's indicator.
                if (isCurrentSelection(key, epoch) &&
                    feedJob === currentCoroutineContext()[Job]
                ) {
                    updateIfCurrentSelection(key, epoch) {
                        it.copy(refreshing = false)
                    }
                }
                throw e
            } catch (e: FlightInterruptedException) {
                // The shared flight was ended from outside this
                // load — cancelAll from a Browse profile switch /
                // account restore, or an engine-internal cancel —
                // while this selection is still current. This is
                // NOT our own cancellation (that is the branch
                // above): the old shape surfaced it as a plain
                // CancellationException, feedLoading stayed true,
                // no error was set, and the same-tab guard
                // swallowed every re-tap forever. Retry once
                // automatically (the restored identity is already
                // in the store); a flight TIMEOUT does not retry
                // blindly — it falls to the honest banner below.
                if (e !is FlightTimeoutException && !interruptedRetry &&
                    isCurrentSelection(key, epoch) &&
                    feedJob === currentCoroutineContext()[Job]
                ) {
                    loadFeed(
                        key, force = false, background = background,
                        epoch = epoch, interruptedRetry = true,
                    )
                    return@launch
                }
                updateIfCurrentSelection(key, epoch) {
                    it.copy(
                        feedLoading = false,
                        refreshing = false,
                        feedError = if (it.selectedKey == key) {
                            feedErrorText(
                                if (e is FlightTimeoutException) {
                                    "timeout"
                                } else {
                                    "engine_error"
                                },
                                e.message,
                            )
                        } else {
                            it.feedError
                        },
                    )
                }
            } catch (e: Exception) {
                val code = (e as? EngineError)?.code ?: "engine_error"
                val message = feedErrorText(code, e.message)
                updateIfCurrentSelection(key, epoch) {
                    it.copy(
                        feedLoading = false,
                        refreshing = false,
                        // (v2.1.29 Disney tap) Honest banner for
                        // background failures too — see timeout branch.
                        feedError = if (it.selectedKey == key) message else it.feedError,
                    )
                }
                // (v2.1.28 Fix 1) A plugin-name tab expands to per-API
                // rows inside the engine on this failure; refresh the
                // tab list (local first) so the real tabs appear
                // instead of the same tab failing on every tap.
                // ONCE per key: a second provider_not_found after
                // that refresh means the provider is gone (or its
                // plugin cannot load) — refreshing again re-tabs
                // the same stale key and loops feed -> refresh ->
                // feed. Clear the remembered selection and fall
                // back to the first remaining tab; the tab itself
                // stays listed (ON state is the user's), and an
                // explicit tap/Try Again earns a fresh refresh.
                if (code == "provider_not_found") {
                    if (providerNotFoundRefreshedFor.add(key)) {
                        loadProvidersLocal()
                        loadProviders(force = true)
                    } else if (isCurrentSelection(key, epoch)) {
                        if (savedProviderKey == key) {
                            savedProviderKey = null
                        }
                        val fallback = _uiState.value.providers
                            .firstOrNull { it.key != key }
                        if (fallback != null) {
                            selectProvider(
                                fallback.key,
                                userInitiated = false, force = true,
                            )
                        }
                    }
                }
            }
        }
        feedJob = job
    }

    private fun feedErrorText(code: String, message: String?): String = when (code) {
        "no_content" -> "No content found — the provider returned nothing. Try again."
        "provider_not_found" -> "Provider not found."
        "network_error" -> "Could not load the home feed."
        "engine_not_ready" -> "Engine not ready — try again."
        "timeout" -> "Timed out — the provider is taking too long."
        else -> message?.takeIf { it.isNotBlank() } ?: "Content did not load."
    }

    /** (v2.1.29 Disney tap) A feed reply must belong to the tapped
     * provider: the engine stamps the resolved API's real name in
     * `provider.name`. A mismatch (wrong sibling API of a multi-API
     * plugin resolved while it was still loading) must never paint
     * or cache under this tab's key — that poisoned cache then
     * showed the previous provider's content on every tap. */
    private fun verifyFeedProvider(data: JSONObject, provider: HomeProvider) {
        val replyName = data.optJSONObject("provider")?.str("name", "") ?: ""
        if (replyName.isNotBlank() && !providerNameEquivalent(replyName, provider.name)) {
            throw EngineError("provider_mismatch", "Content did not load.")
        }
    }

    /** Home-feed fetch: section list first, then per-section or whole-feed (Disney rule). */
    private suspend fun fetchFeed(provider: HomeProvider, gen: Long): FeedResult {
        // (v2.1.27 Fix 1) repoId rides along (the tab key is
        // "repoId|name"): without it the engine's on-demand stored-.cs3
        // load was dead for every Home feed (ensureProviderPluginLoaded
        // returns false on a blank repoId), so any provider whose plugin
        // was not loaded at tap time failed with provider_not_found.
        val params = JSONObject().put("providerName", provider.name).put("repoId", provider.repoId)
        val listData = try {
            callData("homeFeedSections", params)
        } catch (e: CancellationException) {
            // (v2.1.23 Fix 12) A timeout must never be misread as
            // "no sections" — rethrow so loadFeed's timeout path runs.
            throw e
        } catch (e: Exception) {
            null
        }
        val sectionCount = listData?.optInt("sectionCount", 0) ?: 0
        if (listData == null || sectionCount <= 1) {
            val data = callData("homeFeed", JSONObject().put("providerName", provider.name).put("repoId", provider.repoId).put("page", 1))
            verifyFeedProvider(data, provider)
            // One authoritative whole-feed reply: complete as
            // returned (empty still throws no_content upstream).
            return FeedResult(parseFeedSections(data, provider), complete = true)
        }
        val sequential = listData.optBoolean("sequential", false)
        val delayMs = listData.optLong("sequentialDelayMs", 0L)
        // (v2.1.34) A section response can carry SEVERAL lists
        // (categories); the old single-value map kept only the
        // last list per index and silently dropped the rest.
        val byIndex = mutableMapOf<Int, List<HomeSection>>()
        // (v2.6.1) Sections the engine answered no_content for:
        // the provider returned successfully with zero items for
        // that rail. Retrying those as errors re-burns the host
        // for a legitimately empty category; only real failures
        // (network/timeout/mismatch) get the one retry below.
        val legitEmpty = mutableSetOf<Int>()
        // (v2.6.5 perf) Monotonic partial-paint guard (see
        // publishPartialSections): paints now run OUTSIDE the
        // byIndex lock, so a smaller snapshot must never paint
        // over a larger one that landed first.
        val partialState = PartialPublishState(store.feedCacheProfileKey())
        if (sequential) {
            for (i in 0 until sectionCount) {
                if (i > 0 && delayMs > 0) delay(delayMs)
                try {
                    val data = callData(
                        "homeFeedSection",
                        JSONObject().put("providerName", provider.name).put("repoId", provider.repoId).put("page", 1).put("sectionIndex", i),
                    )
                    verifyFeedProvider(data, provider)
                    byIndex[i] = parseFeedSections(data, provider)
                    publishPartialSections(byIndex, sectionCount, provider, partialState, gen)
                } catch (e: TimeoutCancellationException) {
                    // (v2.6.2) A section's own engine timeout is
                    // a missing section (retry/background
                    // merge), never a dead feed; only a real
                    // outer cancellation propagates.
                    if (!currentCoroutineContext().isActive) throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if ((e as? EngineError)?.code == "no_content") {
                        synchronized(legitEmpty) { legitEmpty.add(i) }
                    }
                    // One failing section never kills the feed (per-section isolation).
                }
            }
        } else {
            // Own-solver providers: one section first, alone, so
            // base-resolve + human verify happen once and populate
            // plugin cookies/state before the remaining sections
            // fan out (18 simultaneous first entries queued on the
            // plugin verify mutex and burned their caps waiting).
            var fanOutFrom = 0
            if (provider.name in ownSolverNames && sectionCount > 1) {
                fanOutFrom = 1
                try {
                    val data = callData(
                        "homeFeedSection",
                        JSONObject().put("providerName", provider.name).put("repoId", provider.repoId).put("page", 1).put("sectionIndex", 0),
                    )
                    verifyFeedProvider(data, provider)
                    byIndex[0] = parseFeedSections(data, provider)
                    publishPartialSections(byIndex, sectionCount, provider, partialState, gen)
                } catch (e: TimeoutCancellationException) {
                    if (!currentCoroutineContext().isActive) throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if ((e as? EngineError)?.code == "no_content") {
                        synchronized(legitEmpty) { legitEmpty.add(0) }
                    }
                }
            }
            coroutineScope {
                // (v2.4.7) One global section budget, Home + Browse —
                // held by each section FLIGHT inside SharedEngineCalls,
                // never by the waiters here: duplicate Home+Browse
                // waiters on one section used to each hold a permit
                // awaiting the same flight and starve distinct rails.
                // (v2.9.1 speed) Launch hero/first rails first
                // (FeedLaunchOrder): index-order launch left a
                // trending rail past index 10 waiting for a
                // gate permit behind lower rails, so the hero
                // painted last. Display/merge order stays
                // canonical index order via byIndex; sequential
                // and own-solver paths above are untouched.
                val jobs = FeedLaunchOrder.launchOrder(
                    FeedLaunchOrder.namesByIndex(listData),
                    fanOutFrom,
                    sectionCount,
                ).map { i ->
                    async {
                        try {
                            val data = callData(
                                "homeFeedSection",
                                JSONObject().put("providerName", provider.name).put("repoId", provider.repoId).put("page", 1).put("sectionIndex", i),
                            )
                            verifyFeedProvider(data, provider)
                            val secs = parseFeedSections(data, provider)
                            // (v2.1.29 optimization) Paint on
                            // completion, not in index order: a
                            // slow section 0 no longer blocks
                            // already-arrived sections.
                            // (v2.6.5 perf) Snapshot under the
                            // lock, paint outside it: the old
                            // shape ran the whole derive
                            // (heal map + hero + enrichment
                            // enqueue over every arrived card)
                            // inside synchronized(byIndex),
                            // serialising every other section
                            // completion behind one paint.
                            val snapshot = synchronized(byIndex) {
                                byIndex[i] = secs
                                HashMap(byIndex)
                            }
                            publishPartialSections(
                                snapshot, sectionCount, provider,
                                partialState, gen,
                            )
                            i to secs
                        } catch (e: TimeoutCancellationException) {
                            // (v2.6.2) Section timeout =
                            // missing section, not dead feed.
                            if (!currentCoroutineContext().isActive) throw e
                            i to emptyList<HomeSection>()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if ((e as? EngineError)?.code == "no_content") {
                                synchronized(legitEmpty) { legitEmpty.add(i) }
                            }
                            i to emptyList<HomeSection>()
                        }
                    }
                }
                for (job in jobs) { job.await() }
            }
        }
        // (v2.1.74) One retry for sections that failed or came back
        // empty — in the BACKGROUND. The old shape held feed-complete
        // (and the loading state) hostage to the slowest failed
        // section's second attempt; now the first pass completes the
        // feed, and the retry merges its sections into cache + paint
        // when they land (generation-guarded, foreground-parked).
        // (v2.6.1) Legit-empty (no_content) sections are excluded
        // from the retry when other sections landed; when EVERY
        // section is missing the inline retry stays as the
        // foreground hope (a whole-feed empty can be a transient
        // block page, and there is no feed to complete without it).
        val allMissing = (0 until sectionCount).filter { i ->
            byIndex[i].isNullOrEmpty() || byIndex[i]!!.all { it.items.isEmpty() }
        }
        val missing = if (allMissing.size < sectionCount) {
            allMissing.filter { it !in legitEmpty }
        } else {
            allMissing
        }
        if (missing.isNotEmpty() && missing.size < sectionCount) {
            launchFeedRetry(
                provider, HashMap(byIndex), missing, sectionCount,
                sequential, delayMs, gen, HashSet(legitEmpty),
            )
        } else if (missing.isNotEmpty()) {
            // Every section failed: there is no feed to complete,
            // so the retry is the foreground hope (error + Try
            // Again otherwise) and runs inline as before.
            retrySections(provider, byIndex, missing, sequential, delayMs, gen)
        }
        val sections = (0 until sectionCount).flatMap { byIndex[it] ?: emptyList() }
        // Complete only when every non-legit-empty section
        // answered. Sections still missing (background retry
        // pending or failed) make this a partial feed: it paints
        // now but must not fresh-cache (see loadFeed).
        val stillMissing = (0 until sectionCount).any { i ->
            i !in legitEmpty &&
                (byIndex[i].isNullOrEmpty() ||
                    byIndex[i]!!.all { it.items.isEmpty() })
        }
        return FeedResult(sections, complete = !stillMissing)
    }

    /** Coalescing state for one feed's progressive paints.
     * Every section arrival used to re-derive the whole feed
     * (heal map + hero + enrichment enqueue over every arrived
     * card): quadratic over arrivals on a large catalog. The
     * first partial still paints instantly; later arrivals
     * coalesce to one paint per 120 ms / 48 new items, with a
     * flush timer so a suppressed snapshot still paints even
     * when the next section is slow. The final derive always
     * paints in loadFeed. */
    private class PartialPublishState(val profileKey: String) {
        val seenItems = AtomicInteger(0)
        val publishedItems = AtomicInteger(0)
        val lastPublishAtMs = AtomicLong(0)
        val latest = java.util.concurrent.atomic.AtomicReference<Map<Int, List<HomeSection>>?>(null)
        val flushJob = java.util.concurrent.atomic.AtomicReference<Job?>(null)
    }

    /** Progressive paint: publish arrived sections in canonical index order.
     * (v2.1.74) Partial sections are also CACHED (memory + disk,
     * stale timestamp): if the app dies or the user switches away
     * mid-load, the arrived rails paint instantly next time and
     * refresh behind. A partial never replaces a fuller cache. */
    private fun publishPartialSections(
        byIndex: Map<Int, List<HomeSection>>,
        sectionCount: Int,
        provider: HomeProvider,
        state: PartialPublishState,
        gen: Long,
        force: Boolean = false,
    ) {
        if (state.profileKey != store.feedCacheProfileKey()) return
        val arrived = (0 until sectionCount).flatMap { byIndex[it] ?: emptyList() }
        if (arrived.isEmpty()) return
        val arrivedItems = arrived.sumOf { it.items.size }
        // Snapshots are nested (insertions only), so an equal
        // count differs only by empty sections; a smaller count
        // is strictly older and must not repaint/cache over the
        // larger paint that already landed.
        while (true) {
            val prev = state.seenItems.get()
            if (arrivedItems < prev) return
            if (state.seenItems.compareAndSet(prev, arrivedItems)) break
        }
        val now = System.currentTimeMillis()
        val due = force || state.lastPublishAtMs.get() == 0L ||
            now - state.lastPublishAtMs.get() >= 120L ||
            arrivedItems - state.publishedItems.get() >= 48
        if (!due) {
            state.latest.set(HashMap(byIndex))
            if (state.flushJob.get()?.isActive != true) {
                val job = viewModelScope.launch(Dispatchers.IO) {
                    delay(150L)
                    val snap = state.latest.getAndSet(null) ?: return@launch
                    publishPartialSections(
                        snap, sectionCount, provider, state, gen,
                        force = true,
                    )
                }
                if (!state.flushJob.compareAndSet(state.flushJob.get(), job)) {
                    job.cancel()
                }
            }
            return
        }
        state.latest.set(null)
        state.lastPublishAtMs.set(now)
        state.publishedItems.set(arrivedItems)
        // cacheFeed re-checks gen/completeness atomically; the
        // paint below is epoch-guarded inside derive.
        cacheFeed(
            provider.key, arrived,
            System.currentTimeMillis() - FEED_FRESH_MS,
            diskThrottleMs = 2_000L,
            complete = false, gen = gen, profileKey = state.profileKey,
        )
        deriveFromSections(arrived, provider.key, partial = true)
    }

    /** (v2.1.74) Background retry of failed/empty sections (see
     * fetchFeed). Parks while foreground details/play is noted,
     * merges only while its load generation still owns the key,
     * and repaints only if this provider is still selected. */
    private fun launchFeedRetry(
        provider: HomeProvider,
        byIndexIn: Map<Int, List<HomeSection>>,
        missing: List<Int>,
        sectionCount: Int,
        sequential: Boolean,
        delayMs: Long,
        gen: Long,
        legitEmpty: Set<Int> = emptySet(),
    ) {
        feedRetryJobs[provider.key]?.cancel()
        val byIndex = HashMap(byIndexIn)
        val profileKey = store.feedCacheProfileKey()
        val job = viewModelScope.launch(Dispatchers.IO) {
            // (v2.3.7 buffering audit) Park for the WHOLE play:
            // the old 60s cap let this retry wake ~45s into a
            // video and fire provider fetches against segment
            // download. The 60s cap now applies only to the
            // non-playback foreground gate.
            var parkedMs = 0L
            while (TitleEnricher.isForegroundBusy() &&
                (TitleEnricher.playbackActive || parkedMs < 60_000L)
            ) {
                delay(400L)
                parkedMs += 400L
            }
            // Retry-before-fetch guard: parked retries whose
            // load was superseded (refresh bumped the gen) or
            // whose profile changed must not fetch at all.
            if (feedGen(provider.key) != gen) return@launch
            if (profileKey != store.feedCacheProfileKey()) return@launch
            // (repo-fix round) Background retry must NOT hold
            // the foreground-feed token: the feed already
            // painted usable content, and holding it parked ALL
            // title healing behind a missing rail for up to a
            // full section budget (poster yes, name minutes
            // late). Retry still parks behind details/play
            // above; enrichment now drains alongside it.
            retrySections(provider, byIndex, missing, sequential, delayMs, gen)
            if (feedGen(provider.key) != gen) return@launch
            val merged = (0 until sectionCount).flatMap { byIndex[it] ?: emptyList() }
            if (merged.isEmpty() || merged.all { it.items.isEmpty() }) return@launch
            // Still missing rails after the retry: the merge
            // paints, but caches partial/stale — never fresh.
            val stillMissing = (0 until sectionCount).any { i ->
                i !in legitEmpty &&
                    (byIndex[i].isNullOrEmpty() ||
                        byIndex[i]!!.all { it.items.isEmpty() })
            }
            cacheFeed(
                provider.key, merged,
                if (stillMissing) {
                    System.currentTimeMillis() - FEED_FRESH_MS
                } else {
                    System.currentTimeMillis()
                },
                complete = !stillMissing,
                gen = gen, profileKey = profileKey,
            )
            if (_uiState.value.selectedKey == provider.key) {
                val epoch = selectionEpoch.get()
                deriveFromSections(merged, provider.key, epoch = epoch)
                onFeedSettledInternal(provider.key, epoch)
            }
        }
        feedRetryJobs[provider.key] = job
        job.invokeOnCompletion {
            if (feedRetryJobs[provider.key] === job) {
                feedRetryJobs.remove(provider.key)
            }
        }
    }

    /** One retry attempt per missing section, into [byIndex]. */
    private suspend fun retrySections(
        provider: HomeProvider,
        byIndex: MutableMap<Int, List<HomeSection>>,
        missing: List<Int>,
        sequential: Boolean,
        delayMs: Long,
        gen: Long? = null,
    ) {
        suspend fun retrySection(i: Int) {
            // Before-fetch gen check per section: a superseded
            // load's retry must not start new section fetches.
            if (gen != null && feedGen(provider.key) != gen) return
            try {
                val data = callData(
                    "homeFeedSection",
                    JSONObject().put("providerName", provider.name)
                        .put("repoId", provider.repoId).put("page", 1)
                        .put("sectionIndex", i),
                )
                verifyFeedProvider(data, provider)
                val secs = parseFeedSections(data, provider)
                if (secs.any { it.items.isNotEmpty() }) {
                    synchronized(byIndex) { byIndex[i] = secs }
                }
            } catch (e: TimeoutCancellationException) {
                // (v2.6.2) Retry section timeout: absent this
                // load, never kills the feed/retry.
                if (!currentCoroutineContext().isActive) throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Still failing: category stays absent this load;
                // next refresh retries. Never kills the feed.
            }
        }
        if (sequential) {
            for (i in missing) {
                if (delayMs > 0) delay(delayMs)
                retrySection(i)
            }
        } else {
            coroutineScope {
                // Section permits are held by the retry flights
                // themselves (SharedEngineCalls), not by waiters.
                missing.map { i ->
                    async { retrySection(i) }
                }.forEach { it.await() }
            }
        }
    }

    private fun parseFeedSections(data: JSONObject, provider: HomeProvider): List<HomeSection> {
        val arr = data.optJSONArray("sections") ?: return emptyList()
        val out = mutableListOf<HomeSection>()
        // Exact rail identity: occurrence among lists sharing the
        // same raw index + name in THIS reply. A direct section
        // call can return several same-named lists; See All must
        // reopen the tapped one, not the first name match.
        val occurrenceCounts = HashMap<String, Int>()
        for (i in 0 until arr.length()) {
            val sec = arr.optJSONObject(i) ?: continue
            val name = sec.str("name", "")
            val itemsArr = sec.optJSONArray("items") ?: continue
            val items = mutableListOf<HomeItem>()
            for (j in 0 until itemsArr.length()) {
                parseItem(itemsArr.optJSONObject(j), provider)?.let { items.add(it) }
            }
            val rawIndex = sec.optInt("sectionIndex", -1)
            val occKey = "$rawIndex\u0001$name"
            val occurrence = occurrenceCounts.getOrDefault(occKey, 0)
            occurrenceCounts[occKey] = occurrence + 1
            // (v2.1.29 Bug 1) One id per section — duplicate Lazy keys crash.
            out.add(
                HomeSection(
                    name, items.distinctBy { it.id },
                    index = rawIndex,
                    occurrence = occurrence,
                    hasNext = sec.optBoolean("hasNext", true),
                ),
            )
        }
        return out
    }


    /** (v2.1.34) Provider poster headers object -> map (empty when absent). */
    private fun parsePosterHeaders(o: JSONObject): Map<String, String> {
        val h = o.optJSONObject("posterHeaders") ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        val keys = h.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = h.optString(k, "")
            if (k.isNotBlank() && v.isNotBlank()) out[k] = v
        }
        return out
    }

    private fun parseItem(o: JSONObject?, provider: HomeProvider): HomeItem? {
        if (o == null) return null
        val url = o.str("url", "")
        val apiName = o.str("apiName", provider.name)
        val id = o.str("id", "").ifBlank { "$apiName|$url" }
        val rawType = if (o.isNull("type")) "" else o.str("type", "")
        // (v2.1.34) cleanNull + alternate-name fallback (Browse
        // parity): a literal "null" title is blank (so the healed
        // store / enrichment can fill it), and a real name carried
        // in name/originalTitle/engName/otherName is used at parse
        // instead of waiting for a per-card details load.
        val title = listOf("title", "name", "originalTitle", "engName", "otherName")
            .firstNotNullOfOrNull { cleanNull(o.str(it, "")).trim().takeIf { t -> t.isNotBlank() } }
            ?: ""
        // (v2.1.23 Fix 11) Fill blank titles from the healed store at parse.
        return applyHealed(HomeItem(
            id = id,
            title = title,
            type = mapType(rawType),
            poster = if (o.isNull("poster")) "" else cleanNull(o.str("poster", "")),
            year = if (o.isNull("year")) "" else cleanNull(o.str("year", "")),
            rating = if (o.isNull("rating")) null else o.optDouble("rating").takeIf { !it.isNaN() },
            url = url,
            apiName = apiName,
            providerName = provider.name,
            mainUrl = provider.mainUrl,
            posterHeaders = parsePosterHeaders(o),
            rawType = cleanNull(rawType),
            quality = if (o.isNull("quality")) "" else cleanNull(o.str("quality", "")),
            repoId = provider.repoId,
            providerIconUrl = provider.iconUrl,
            providerPluginName = provider.pluginName,
            backgroundPoster = if (o.isNull("backgroundPoster")) "" else cleanNull(o.str("backgroundPoster", "")),
        ))
    }

    /** JS typeLabelFor (HTML :6963): series/movie mapping, unknown → movie. */
    private fun mapType(raw: String): String = when (raw) {
        "series", "movie" -> raw
        "TvSeries", "Anime", "Cartoon", "OVA", "AsianDrama" -> "series"
        "Movie", "AnimeMovie" -> "movie"
        else -> "movie"
    }

    /** (v2.1.85) Score a section name as a latest/trending rail.
     * 0 = neither. (v2.9.1 speed) One shared definition in
     * FeedLaunchOrder (hero build + feed launch order + Browse
     * launch order all score identically); this delegates. */
    private fun heroSectionScore(name: String): Int =
        FeedLaunchOrder.heroScore(name)

    /** Latest/trending sections of this provider, best first,
     * provider order preserved within a score. Erotic sections are
     * excluded while NSFW is off, same as the rails. */
    private fun rankedHeroSections(
        sections: List<HomeSection>,
        nsfw: Boolean,
    ): List<HomeSection> =
        sections.withIndex()
            .filter { (_, sec) ->
                sec.items.isNotEmpty() &&
                    !(sec.name.contains("erotic", ignoreCase = true) && !nsfw)
            }
            .map { (idx, sec) -> Triple(heroSectionScore(sec.name), idx, sec) }
            .filter { it.first > 0 }
            .sortedWith(compareByDescending<Triple<Int, Int, HomeSection>> { it.first }
                .thenBy { it.second })
            .map { it.third }

    /**
     * (v2.1.85) Build the hero from the provider's real
     * latest/trending sections: round-robin across those sections
     * (so "Latest Movies" and "Latest Web Series" both appear
     * instead of one rail filling the whole hero), provider order
     * kept inside each section, items with a real poster + title
     * first, deduped by id and by url. If the provider has no
     * latest/trending section, fall back to its first feed items
     * the same way. Nothing is invented: every hero item is a real
     * item the provider returned for the selected provider.
     */
    private fun buildHeroItems(
        sections: List<HomeSection>,
        nsfw: Boolean,
        rankedIn: List<HomeSection>? = null,
    ): List<HomeItem> {
        val ranked = rankedIn ?: rankedHeroSections(sections, nsfw)
        val sources = ranked.ifEmpty {
            sections.filter {
                it.items.isNotEmpty() &&
                    !(it.name.contains("erotic", ignoreCase = true) && !nsfw)
            }
        }
        if (sources.isEmpty()) return emptyList()
        // (v2.1.96) Titled+poster items fill the hero FIRST across
        // every source section; blank-title/photoless items only
        // fill leftover slots when nothing better exists (the hero
        // is never emptied and the feed itself is untouched).
        fun isGood(item: HomeItem): Boolean =
            item.poster.isNotBlank() &&
                !item.poster.trim().equals("null", ignoreCase = true) &&
                item.title.isNotBlank() &&
                !item.title.trim().equals("Untitled", ignoreCase = true) &&
                !item.title.trim().equals("null", ignoreCase = true)
        // Per-section queues: poster+title items first (stable —
        // provider order inside each group is the release order).
        val queues = sources.map { sec ->
            // Hero picks at most HERO_MAX: scanning/partitioning a
            // whole multi-thousand-item rail per derive (and per
            // partial paint) bought nothing. First 256 per source
            // is far beyond any dedupe/good-first need.
            val items = sec.items.take(256).distinctBy { it.id }
            // (v2.6.5 perf) partition, not filter + `!in good`:
            // the old rest filter was a linear list-contains per
            // item (O(n^2) per section, per partial paint).
            // Partition keeps provider order inside each group,
            // exactly as the two filters did.
            val (good, rest) = items.partition { isGood(it) }
            good + rest
        }
        val queuePos = IntArray(queues.size)
        val picked = mutableListOf<HomeItem>()
        val seenIds = mutableSetOf<String>()
        val seenUrls = mutableSetOf<String>()
        // Two passes over the same queues/positions: pass 1 takes
        // only good items (skipping rest in place), pass 2 fills
        // any remaining slots with whatever is left.
        for (goodOnly in listOf(true, false)) {
            var progressed = true
            while (picked.size < HERO_MAX && progressed) {
                progressed = false
                for (qi in queues.indices) {
                    if (picked.size >= HERO_MAX) break
                    val q = queues[qi]
                    var pos = queuePos[qi]
                    while (pos < q.size) {
                        val item = q[pos]
                        if (goodOnly && !isGood(item)) {
                            pos++
                            continue
                        }
                        pos++
                        progressed = true
                        if (item.id in seenIds) continue
                        if (item.url.isNotBlank() && item.url in seenUrls) continue
                        seenIds += item.id
                        if (item.url.isNotBlank()) seenUrls += item.url
                        picked += item
                        break
                    }
                    queuePos[qi] = pos
                }
            }
            if (picked.size >= HERO_MAX) break
            // Pass 2 rescans from the top for the skipped rest;
            // seenIds/seenUrls keep duplicates out.
            queuePos.fill(0)
        }
        // Movies AND web series: if the round-robin landed on one
        // type only but the source sections hold the other type,
        // swap the last slot for the first such real item.
        if (picked.size >= 2) {
            val types = picked.map { it.type }.toSet()
            if (types.size == 1) {
                val wanted = if (types.first() == "series") "movie" else "series"
                val swap = sources.asSequence()
                .flatMap { it.items.take(128).asSequence() }
                    .firstOrNull {
                        it.type == wanted && it.id !in seenIds &&
                            it.poster.isNotBlank() && it.title.isNotBlank()
                    }
                if (swap != null) picked[picked.lastIndex] = swap
            }
        }
        return picked
    }

    /** Derives rails + hero from sections, exactly like renderFeedInto. */
    private fun deriveFromSections(
        sections: List<HomeSection>,
        providerKey: String,
        partial: Boolean = false,
        epoch: Long = selectionEpoch.get(),
    ) {
        // (v2.1.23 Fix 12 refinement) Never paint a feed for a provider
        // the user has already left: a cancelled feed job can still run
        // its synchronous paint stretch after fetchFeed returns, and
        // without this guard it would paint the OLD provider's feed over
        // the newly selected one — or leave it there if the new load fails.
        if (!isCurrentSelection(providerKey, epoch)) return
        // (v2.1.23 Fix 11) Re-apply healed titles at derive time so a
        // later partial publish never wipes a title enriched earlier
        // (the old WebView applied the heal at render, same idea).
        val provider = _uiState.value.providers.firstOrNull { it.key == providerKey }
        // (v2.6.5 perf) Reference-preserving: a section whose
        // items needed no heal/repo stamp is reused as-is, so a
        // partial/final re-derive does not hand Compose all-new
        // section/item lists for rails that did not change.
        val sections = sections.map { s ->
            var changed = false
            val items = s.items.map { item ->
                val healedItem = applyHealed(item)
                val out = if (healedItem.repoId.isBlank() && provider != null) {
                    healedItem.copy(repoId = provider.repoId)
                } else {
                    healedItem
                }
                if (out !== item) changed = true
                out
            }
            if (changed) s.copy(items = items) else s
        }
        val nsfw = nsfwOn()
        val named = sections.filter { it.name.isNotBlank() }
        // Whole-feed flat list only when a consumer needs it
        // (fixed shells / trending fallback): building it on
        // every partial derive was O(feed) per section arrival.
        val flat: List<HomeItem> by lazy { sections.flatMap { it.items } }
        // (v2.1.85) Hero = the selected provider's latest/trending
        // releases, movies and web series (owner ask 2026-12-18).
        // Real provider data only: items come from the provider's
        // own latest/trending sections when it has them.
        // (v2.6.5 perf) Rank hero sections ONCE per derive:
        // buildHeroItems and the trending rail each re-ran the
        // scoring/sort over every section before.
        val ranked = rankedHeroSections(sections, nsfw)
        val heroItems = buildHeroItems(sections, nsfw, ranked)
        // Trending rail (fixed shells only): best latest/trending
        // section, else first 5 feed items ("Featured").
        val trendSec = ranked.firstOrNull()
        val trendingItems = (trendSec?.items ?: flat.take(5)).distinctBy { it.id }
        val trendingLabel = trendSec?.name ?: "Featured"
        // Dynamic rails: every named section (erotic filtered while NSFW off).
        // (v2.1.25 Fix 6e) A named section with zero items rendered its
        // rail title over an empty rail — the fixed shells, CW and BYW
        // are all isNotEmpty-guarded, dynamic sections were not. Drop
        // empty sections so no empty container ever paints. (Partial
        // publishes re-derive, so a section that fills in later
        // reappears on its own.)
        val dynamic = named.filter { it.items.isNotEmpty() && !(it.name.contains("erotic", ignoreCase = true) && !nsfw) }
        val showFixed = dynamic.isEmpty()
        val series = if (showFixed) flat.filter { it.type == "series" }.distinctBy { it.id } else emptyList()
        val movies = if (showFixed) flat.filter { it.type == "movie" }.distinctBy { it.id } else emptyList()
        // Final paint is epoch-serialised: derivation above is
        // long enough for a switch to land mid-compute, and the
        // old unconditional update then painted the previous
        // provider over the new selection (clearing its error
        // and loading state too).
        val painted = updateIfCurrentSelection(providerKey, epoch) {
            it.copy(
                // (v2.1.29 Disney tap) Record whose feed is painted.
                feedKey = providerKey,
                dynamicSections = dynamic,
                trendingLabel = trendingLabel,
                trending = if (showFixed) trendingItems else emptyList(),
                series = series,
                movies = movies,
                heroItems = heroItems,
                // D3: partial (progressive) paints keep the user's hero
                // position. (v2.1.29 Bug 23) Clamp it: a shorter new
                // hero list left the index out of range (blank hero).
                heroIndex = if (partial) {
                    it.heroIndex.coerceIn(0, maxOf(0, heroItems.size - 1))
                } else {
                    0
                },
                feedLoading = if (partial) it.feedLoading else false,
                refreshing = if (partial && (dynamic.isNotEmpty() || heroItems.isNotEmpty())) {
                    false
                } else {
                    it.refreshing
                },
                feedError = null,
            )
        }
        if (!painted) return
        // L11: perfFirstPaint — once, on the first non-empty paint (arm HTML:4202).
        if (!firstPaintLogged && heroItems.isNotEmpty()) {
            firstPaintLogged = true
            viewModelScope.launch(Dispatchers.IO) {
                try { callData("perfFirstPaint", JSONObject()) } catch (e: Exception) { }
            }
        }
        // (v2.1.29 optimization) BYW only on the final derive:
        // per-partial runs launched/cancelled a library call on every
        // section arrival.
        if (!partial) {
            deriveByw()
        }
        // (v2.1.30) Enrichment queues on EVERY derive, partials
        // included: the queue dedupes by id and is never cancelled,
        // so titles start filling as sections paint and no blank is
        // ever consumed without being attempted (the old final-only
        // 32-card pass left most of a multi-section feed "Untitled").
        scheduleEnrichment(partial = partial)
    }

    /**
     * (v2.1.30) Queue EVERY blank title on screen for enrichment, in
     * paint-priority order (hero, rails, sections, BYW). The queue
     * (TitleEnrichment.kt) dedupes, bounds concurrency, retries
     * failures, and persists heals — replacing the old 32-card pass
     * that consumed all blanks and enriched only the first 32.
     */
    // CNC bulk targets already racing: a re-derive (partial
    // paint, heal repaint, store re-read) must not relaunch the
    // whole blank set into the resolver again.
    private val bulkInFlightIds = Collections.synchronizedSet(HashSet<String>())

    private fun scheduleEnrichment(partial: Boolean = false) {
        // Enqueue is a re-read trigger: if Browse healed titles
        // since our last store read (>30 s), pull them in before
        // queueing probes for blanks that may already be healed.
        // (Async: fetchHeal re-checks the store at attempt time,
        // and the re-read's healStateFromStore repaints.)
        loadHealedIfNeeded()
        val state = _uiState.value
        // (repo-fix round) Visible-first: hero + first cards of
        // every rail heal before off-screen rail tails (the old
        // whole-rail order spent the queue on horizontally
        // off-screen cards while later visible rails waited).
        // Blank-title before blank-poster-only within the
        // visible tier: the name is what the owner sees missing.
        val visible = state.heroItems + state.trending.take(6) +
            state.dynamicSections.take(32).flatMap { it.items.take(6) }
        // Partial paints queue only the visible tier; the whole
        // rest tier queues once on the final derive. Rebuilding
        // + re-enqueueing every card on every section arrival
        // was quadratic over a large catalog.
        val rest = if (partial) {
            emptyList()
        } else {
            state.trending.drop(6) + state.series + state.movies +
                state.dynamicSections.flatMap { it.items.drop(6) } + state.byw
        }
        // (plugin-auto round) Priority lane = hero + FIRST rail
        // only (explicit keys), not first-6 of every rail: on a
        // CNC feed that was 100+ "priority" cards and the names
        // on screen waited behind off-screen rails. Queue ORDER
        // still leads with every rail's first cards; the actual
        // viewport promotes itself via promoteVisible on scroll.
        // A provider switch clears the old provider's stale
        // priority marks first.
        if (state.selectedKey != lastEnrichProviderKey) {
            lastEnrichProviderKey = state.selectedKey
            // Inner-API switch: previous provider's queued
            // blanks drop instead of starving this screen.
            val switchedName = (state.heroItems + state.trending)
                .firstOrNull()?.providerName
                ?: state.providers.firstOrNull { it.key == state.selectedKey }?.name
            if (!switchedName.isNullOrBlank()) {
                titleEnricher.onProviderSwitched(switchedName)
            } else {
                titleEnricher.clearPriority()
            }
        }
        // (v2.9.4) First-screen priority = hero + first 3
        // of EVERY rail (phone-visible width), bounded 24.
        // Hero+first-rail-only left lower visible rails
        // (owner screenshot: Top Movies 0/3) behind the
        // whole background queue.
        val firstScreen = visible
            .filter { it.title.isBlank() }.distinctBy { it.id }.take(96)
        // (v2.9.5) Title-first whole-feed bulk: every blank
        // CNC card races at once and paints as titles land;
        // the queue below is only the retry backstop.
        val bulkTargets = (visible + rest)
            .filter { CncTitleResolver.isCheapTitleCard(it) }
            .distinctBy { it.id }
            .filter { bulkInFlightIds.add(it.id) }
        if (bulkTargets.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    CncTitleResolver.bulkTitles(bulkTargets, priority = true) { item, t ->
                        val healedItem = item.copy(title = t)
                        saveHealed(healedItem)
                        if (healedItem.apiName.isNotBlank() &&
                            healedItem.apiName != healedItem.providerName
                        ) {
                            saveHealed(healedItem.copy(providerName = healedItem.apiName))
                        }
                        applyTitleToState(healedItem)
                        TitleEnricher.publishHealed(healedItem)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                } finally {
                    bulkTargets.forEach { bulkInFlightIds.remove(it.id) }
                }
            }
        }
        titleEnricher.enqueue(
            visible.sortedBy { if (it.title.isBlank()) 0 else 1 } + rest,
            priorityItems = firstScreen,
        )
    }

    /**
     * (v2.1.34) Same item, possibly under a different id form: the
     * feed id is "apiName|url", a search/recommendation copy can
     * carry "providerName|url" (or the reverse), so id-only matching
     * left those copies "Untitled" after a heal. Match by id, or by
     * url + provider/api name cross-match. Url alone never matches:
     * the same url string from two providers is two titles.
     */
    private fun sameItem(a: HomeItem, b: HomeItem): Boolean {
        if (a.id.isNotBlank() && a.id == b.id) return true
        if (a.url.isBlank() || a.url != b.url) return false
        val aNames = listOf(a.providerName, a.apiName).filter { it.isNotBlank() }
        val bNames = listOf(b.providerName, b.apiName).filter { it.isNotBlank() }
        return aNames.any { it in bNames }
    }

    // Heal batching: hundreds of CNC titles land in a burst and
    // each one used to scan every painted list + publish state
    // (whole-Home recomposition per title). Heals now collect
    // for up to 50 ms / 32 titles and apply in ONE indexed scan.
    private val healBatchLock = Any()
    private val pendingHeals = LinkedHashMap<String, HomeItem>()
    private var healFlushJob: Job? = null

    /** Fill one item's title in every list that shows it (title only —
     * a stale candidate copy must never overwrite fresher fields). */
    private fun applyTitleToState(item: HomeItem) {
        val flushNow: List<HomeItem>?
        synchronized(healBatchLock) {
            pendingHeals[item.id + "\u0001" + item.url] = item
            if (pendingHeals.size >= 32) {
                flushNow = pendingHeals.values.toList()
                pendingHeals.clear()
                healFlushJob?.cancel()
                healFlushJob = null
            } else {
                flushNow = null
                if (healFlushJob?.isActive != true) {
                    healFlushJob = viewModelScope.launch(Dispatchers.IO) {
                        delay(50L)
                        val batch = synchronized(healBatchLock) {
                            val out = pendingHeals.values.toList()
                            pendingHeals.clear()
                            healFlushJob = null
                            out
                        }
                        if (batch.isNotEmpty()) applyTitlesToState(batch)
                    }
                }
            }
        }
        if (flushNow != null) applyTitlesToState(flushNow)
    }

    private fun applyTitlesToState(healedItems: List<HomeItem>) {
        if (healedItems.isEmpty()) return
        val byId = HashMap<String, HomeItem>()
        val byUrl = HashMap<String, MutableList<HomeItem>>()
        for (h in healedItems) {
            if (h.id.isNotBlank()) byId[h.id] = h
            if (h.url.isNotBlank()) byUrl.getOrPut(h.url) { mutableListOf() }.add(h)
        }
        fun healFor(item: HomeItem): HomeItem? {
            byId[item.id]?.let { if (sameItem(item, it)) return it }
            val candidates = byUrl[item.url] ?: return null
            return candidates.firstOrNull { sameItem(item, it) }
        }
        _uiState.update { s ->
            // Reference-preserving: a list/section with no healed
            // copy is returned as-is, so Compose only recomposes
            // rails that actually gained a title/poster.
            fun healList(list: List<HomeItem>): List<HomeItem> {
                var changed = false
                val out = list.map { item ->
                    val h = healFor(item)
                    if (h == null) {
                        item
                    } else {
                        val merged = mergeHeal(item, h)
                        if (merged !== item && merged != item) changed = true
                        merged
                    }
                }
                return if (changed) out else list
            }
            s.copy(
                heroItems = healList(s.heroItems),
                trending = healList(s.trending),
                series = healList(s.series),
                movies = healList(s.movies),
                dynamicSections = s.dynamicSections.map { sec ->
                    val healed = healList(sec.items)
                    if (healed === sec.items) sec else sec.copy(items = healed)
                },
                byw = healList(s.byw),
                cw = if (s.cw.none { row ->
                        (row.title.isBlank() || row.poster.isBlank()) &&
                            row.url.isNotBlank() &&
                            byUrl[row.url]?.any { h ->
                                row.providerName == h.providerName ||
                                    row.providerName == h.apiName
                            } == true
                    }
                ) {
                    s.cw
                } else {
                    s.cw.map { row ->
                        val h = byUrl[row.url]?.firstOrNull {
                            row.providerName == it.providerName ||
                                row.providerName == it.apiName
                        }
                        if (h == null) {
                            row
                        } else {
                            row.copy(
                                title = if (row.title.isBlank() && h.title.isNotBlank()) h.title else row.title,
                                poster = if (row.poster.isBlank() && h.poster.isNotBlank()) h.poster else row.poster,
                            )
                        }
                    }
                },
                lpItem = s.lpItem?.let { item ->
                    healFor(item)?.let { mergeHeal(item, it) } ?: item
                },
            )
        }
    }

    // ---- Continue Watching + Because You Watched ----

    fun loadProgress() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("progressAll", JSONObject())
                val rows = mutableListOf<JSONObject>()
                val keys = data.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    data.optJSONObject(k)?.let { rows.add(it) }
                }
                progressRows = rows
                val cw = buildCw(rows)
                _uiState.update { it.copy(cw = cw) }
                deriveByw()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // CW is best-effort: a failed progress read hides the rail, never the feed.
            }
        }
    }

    /** JS cwEntries (HTML :10660): furthest episode wins, most-recent first. */
    private fun buildCw(rows: List<JSONObject>): List<CwEntry> {
        data class Group(
            var title: String, var url: String, var providerName: String, var poster: String,
            var posSec: Int, var durSec: Int, var ep: String, var updatedAt: Long,
        )
        val groups = linkedMapOf<String, Group>()
        for (p in rows) {
            // (v2.1.34) A stored literal "null" title is blank.
            val title = cleanNull(p.str("title", ""))
            if (title.isBlank()) continue
            val pos = p.optInt("posSec", 0)
            if (pos <= 0) continue
            if (p.optBoolean("completed", false)) continue
            val dur = p.optInt("durSec", 0)
            if (dur > 0 && pos >= dur - 30) continue
            // (v2.1.29 Bug 29) Group by url+providerName: the same
            // url from two providers is two titles, never one card.
            val urlPart = p.str("url", "").ifBlank { title }
            val base = "$urlPart|${p.str("providerName", "")}"
            val g = groups.getOrPut(base) {
                Group(title, p.str("url", ""), p.str("providerName", ""), p.str("poster", ""), 0, 0, "", 0)
            }
            if (pos > g.posSec) {
                g.posSec = pos
                g.durSec = dur
                g.ep = p.str("ep", "")
                if (p.str("poster", "").isNotBlank()) g.poster = p.str("poster", "")
            } else if (g.poster.isBlank()) {
                g.poster = p.str("poster", "")
            }
            g.updatedAt = maxOf(g.updatedAt, p.optLong("updatedAt", 0))
            if (g.title.isBlank()) g.title = title
        }
        return groups.entries
            .sortedByDescending { it.value.updatedAt }
            .map { (base, g) ->
                CwEntry(
                    base = base,
                    title = g.title,
                    url = g.url,
                    providerName = g.providerName,
                    poster = g.poster,
                    posSec = g.posSec,
                    durSec = g.durSec,
                    ep = g.ep,
                    updatedAt = g.updatedAt,
                )
            }
    }

    /** JS buildBYW (HTML :10730): same provider + type as the most recent CW title. */
    private fun deriveByw() {
        val state = _uiState.value
        val flat = (state.dynamicSections.flatMap { it.items } + state.trending + state.series + state.movies)
            .distinctBy { it.id }
        if (flat.isEmpty()) return
        val cw = state.cw
        var signal: Triple<String, String, String>? = null // (provider, type, title)
        val firstCw = cw.firstOrNull()
        if (firstCw != null) {
            val feedMatch = flat.firstOrNull { it.title == firstCw.title && it.providerName == firstCw.providerName }
            signal = Triple(firstCw.providerName, feedMatch?.type ?: "movie", firstCw.title)
        }
        if (signal == null) {
            // Library fallback (standalone BYW call): first library item with type + provider.
            // D7: single-flight — a fresh derive cancels the previous library job.
            bywLibraryJob?.cancel()
            bywLibraryJob = viewModelScope.launch(Dispatchers.IO) {
                try {
                    val data = callData("library", JSONObject())
                    val items = data.optJSONArray("items")
                    if (items != null) {
                        for (i in 0 until items.length()) {
                            val o = items.optJSONObject(i) ?: continue
                            val prov = o.str("providerName", "")
                            val type = o.str("type", "")
                            val title = o.str("title", "")
                            if (prov.isNotBlank() && type.isNotBlank()) {
                                deriveBywWith(Triple(prov, mapType(type), title))
                                return@launch
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                }
            }
            return
        }
        deriveBywWith(signal)
    }

    private fun deriveBywWith(signal: Triple<String, String, String>) {
        val state = _uiState.value
        val flat = (state.dynamicSections.flatMap { it.items } + state.trending + state.series + state.movies)
            .distinctBy { it.id }
        val watched = state.cw.map { it.title }.toSet()
        val byw = flat.filter { it.providerName == signal.first && it.type == signal.second && it.title !in watched }
            .take(10)
        _uiState.update { it.copy(byw = byw) }
        // (v2.1.30) BYW can land after the derive that queued
        // enrichment (async library signal): queue its blanks too.
        titleEnricher.enqueue(byw)
    }

    /** Resume position for a hero item from the progress rows (title + provider match). */
    fun resumeSecFor(item: HomeItem): Int {
        if (!_uiState.value.resumeEnabled) return 0
        var best = 0
        for (p in progressRows) {
            val title = p.str("title", "")
            if (title.isBlank() || title != item.title) continue
            if (p.str("providerName", "").isNotBlank() && p.str("providerName", "") != item.providerName) continue
            val pos = p.optInt("posSec", 0)
            val dur = p.optInt("durSec", 0)
            if (pos > 0 && !(dur > 0 && pos >= dur - 30)) best = maxOf(best, pos)
        }
        return best
    }

    // ---- hero ----

    fun setHeroIndex(i: Int) {
        val size = _uiState.value.heroItems.size
        if (size == 0) return
        _uiState.update { it.copy(heroIndex = ((i % size) + size) % size) }
    }

    fun heroNext() = setHeroIndex(_uiState.value.heroIndex + 1)
    fun heroPrev() = setHeroIndex(_uiState.value.heroIndex - 1)

    // ---- library (Plan to Watch) ----

    private fun loadLibraryMembership() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("library", JSONObject())
                val items = data.optJSONArray("items") ?: return@launch
                val keys = mutableSetOf<String>()
                val allKeys = mutableSetOf<String>()
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    val k = "${o.str("url", "")}|${o.str("providerName", "")}"
                    allKeys.add(k)
                    if (o.str("status", "") == "plantowatch") {
                        keys.add(k)
                    }
                }
                _uiState.update { it.copy(planToWatchKeys = keys, libraryKeys = allKeys) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
    }

    // (v2.1.24 B8) Keys with a Plan-to-Watch toggle in flight: a rapid
    // second tap on the same item is ignored until the first completes, so
    // two taps cannot read the same pre-toggle state and invert each other.
    private val planToggleInFlight = Collections.synchronizedSet(mutableSetOf<String>())

    fun togglePlanToWatch(item: HomeItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val key = "${item.url}|${item.providerName}"
            if (!planToggleInFlight.add(key)) return@launch
            try {
                val adding = key !in _uiState.value.planToWatchKeys
                _uiState.update {
                    it.copy(
                        planToWatchKeys = if (adding) it.planToWatchKeys + key else it.planToWatchKeys - key,
                    )
                }
                try {
                    callData(
                        "librarySet",
                        JSONObject()
                            .put("url", item.url)
                            .put("providerName", item.providerName)
                            .put("status", if (adding) "plantowatch" else "remove")
                            .put("title", item.title)
                            .put("type", item.type)
                            .put("poster", item.poster)
                            .put("year", item.year),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Revert the optimistic toggle on failure.
                    _uiState.update {
                        it.copy(
                            planToWatchKeys = if (adding) it.planToWatchKeys - key else it.planToWatchKeys + key,
                        )
                    }
                }
            } finally {
                planToggleInFlight.remove(key)
            }
        }
    }

    fun isPlanToWatch(item: HomeItem): Boolean =
        "${item.url}|${item.providerName}" in _uiState.value.planToWatchKeys

    // ---- (v2.1.33) Home long-press popup: opens ON Home, every
    // option is a real action (same engine arms as the Browse menu).
    // Previously CW long-press navigated to the full CW list page and
    // content cards had no long-press at all (owner report). ----

    fun showItemMenu(item: HomeItem) {
        loadLibraryMembership()
        // If this title is in Continue Watching, the popup gets the
        // CW options too (Play / Start from beginning / Remove).
        val cw = _uiState.value.cw.firstOrNull {
            it.url == item.url && it.providerName == item.providerName
        }
        _uiState.update { it.copy(lpItem = item, lpCw = cw) }
    }

    fun showCwMenu(entry: CwEntry) {
        loadLibraryMembership()
        val item = HomeItem(
            id = "cw-${entry.base}", title = entry.title,
            type = if (entry.ep.isNotBlank()) "series" else "movie",
            poster = entry.poster, year = "", rating = null, url = entry.url,
            apiName = entry.providerName, providerName = entry.providerName, mainUrl = "",
        )
        _uiState.update { it.copy(lpItem = item, lpCw = entry) }
    }

    fun dismissItemMenu() {
        _uiState.update { it.copy(lpItem = null, lpCw = null) }
    }

    fun lpInLibrary(item: HomeItem): Boolean =
        "${item.url}|${item.providerName}" in _uiState.value.libraryKeys

    /** Popup: Go to details. */
    fun lpDetails(item: HomeItem) {
        dismissItemMenu()
        openDetails(item)
    }

    /** Popup: Play (CW entry resumes; plain item resumes via progress). */
    fun lpPlay(item: HomeItem, cw: CwEntry?) {
        // Foreground priority: enrichment parks while play loads.
        TitleEnricher.noteForegroundActivity()
        dismissItemMenu()
        if (cw != null) playCw(cw) else onNavigate(HomeNav.Play(item, resumeSecFor(item)))
    }

    /** (v2.2.4) Popup: Play in external player (was missing on
     * Home content long-press; only Details had it). */
    fun lpPlayExternal(item: HomeItem, cw: CwEntry?) {
        TitleEnricher.noteForegroundActivity()
        dismissItemMenu()
        onNavigate(HomeNav.Play(item, if (cw != null) cw.posSec else resumeSecFor(item), forceExternal = true))
    }

    /** Popup: Start from beginning — clears progress first, then plays at 0. */
    fun lpPlayFromBeginning(item: HomeItem, cw: CwEntry) {
        TitleEnricher.noteForegroundActivity()
        dismissItemMenu()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                clearProgressRows(cw.title, cw.url, cw.providerName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
            _uiState.update { s -> s.copy(cw = s.cw.filterNot { it.base == cw.base }) }
            onNavigate(HomeNav.Play(item, 0))
        }
    }

    /** Popup: Mark as watched — library completed + progress rows
     *  completed (or cleared when no duration is known). */
    fun lpMarkWatched(item: HomeItem) {
        dismissItemMenu()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                callData(
                    "librarySet",
                    JSONObject().put("url", item.url).put("providerName", item.providerName)
                        .put("status", "completed").put("title", item.title)
                        .put("type", item.type).put("poster", item.poster).put("year", item.year),
                )
                val rows = progressRows.filter {
                    it.str("url", "") == item.url && it.str("providerName", "") == item.providerName
                }
                for (row in rows) {
                    val pos = row.optInt("posSec", 0)
                    val dur = row.optInt("durSec", 0)
                    if (pos <= 0) continue
                    if (dur > 0) {
                        callData(
                            "progressSet",
                            JSONObject().put("title", item.title).put("posSec", dur).put("durSec", dur)
                                .put("url", item.url).put("providerName", item.providerName)
                                .put("ep", row.str("ep", "")),
                        )
                    } else {
                        callData(
                            "clearProgress",
                            JSONObject().put("title", item.title).put("url", item.url)
                                .put("providerName", item.providerName).put("ep", row.str("ep", "")),
                        )
                    }
                }
                loadLibraryMembership()
                loadProgress()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
    }

    /** Popup: Add to library / Remove from library (any status → remove). */
    fun lpLibraryToggle(item: HomeItem) {
        dismissItemMenu()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val inLib = lpInLibrary(item)
                callData(
                    "librarySet",
                    JSONObject().put("url", item.url).put("providerName", item.providerName)
                        .put("status", if (inLib) "remove" else "plantowatch")
                        .put("title", item.title).put("type", item.type)
                        .put("poster", item.poster).put("year", item.year),
                )
                loadLibraryMembership()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
    }

    /** Popup: Remove from Continue Watching — deletes every progress
     *  row and drops the card from the Home rail immediately. */
    fun lpRemoveCw(cw: CwEntry) {
        dismissItemMenu()
        // (v2.1.39) Blank-url legacy rows remove by title+provider.
        if (cw.url.isBlank() && cw.title.isBlank()) return
        // Immediate UI removal; the engine clear follows on IO.
        _uiState.update { s -> s.copy(cw = s.cw.filterNot { it.base == cw.base }) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                clearProgressRows(cw.title, cw.url, cw.providerName)
                loadProgress()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadProgress()
            }
        }
    }

    /** (v2.1.39) Clear every progress row for this content under
     *  every key/identity variant via the engine (tombstoned). */
    private suspend fun clearProgressRows(title: String, url: String, providerName: String) {
        if (url.isBlank() && title.isBlank()) return
        callData(
            "clearProgressContent",
            JSONObject().put("title", title).put("url", url)
                .put("providerName", providerName),
        )
        progressRows = progressRows.filterNot {
            (url.isNotBlank() && it.str("url", "") == url) ||
                (it.str("url", "").isBlank() && it.str("title", "") == title)
        }
    }

    /** (v2.1.34) Rail paging: scrolling a category rail to its end
     * loads the provider's next page for THAT section and appends
     * (dedupe by id). Stops honestly when the provider says no next
     * page or a page adds nothing new. Whole-feed sections
     * (index -1) page via homeFeed filtered by section name. */
    private val railPaging = mutableSetOf<String>()

    fun loadMoreRail(section: HomeSection) {
        val state = _uiState.value
        // The painted rail's provider owns the page, not whatever
        // selection a race left behind.
        val ownerKey = state.feedKey ?: state.selectedKey ?: return
        val provider = state.providers.firstOrNull { it.key == ownerKey } ?: return
        val epoch = selectionEpoch.get()
        val guardKey = "${provider.key}|${section.index}|${section.occurrence}|${section.name}"
        synchronized(loadMoreJobs) {
            if (loadMoreJobs[guardKey]?.isActive == true) return
        }
        val job = viewModelScope.launch(Dispatchers.IO) {
            try {
                var cur = _uiState.value.dynamicSections
                    .firstOrNull {
                        it.index == section.index && it.name == section.name &&
                            it.occurrence == section.occurrence
                    } ?: return@launch
                if (!cur.hasNext || cur.loadingMore) return@launch
                if (!isCurrentSelection(provider.key, epoch)) return@launch
                updateIfCurrentSelection(provider.key, epoch) { st ->
                    st.copy(dynamicSections = st.dynamicSections.map {
                        if (it.index == cur.index && it.name == cur.name &&
                            it.occurrence == cur.occurrence && it.page == cur.page
                        ) it.copy(loadingMore = true) else it
                    })
                }
                // Bounded zero-new probing: a page of pure
                // duplicates advances to the next page (max 2
                // probes per scroll) instead of killing the rail;
                // after that the rail honestly stops.
                var zeroNewProbes = 0
                var appendedAny = false
                while (true) {
                    val nextPage = cur.page + 1
                    val data = if (cur.index >= 0) {
                        callData(
                            "homeFeedSection",
                            JSONObject().put("providerName", provider.name).put("repoId", provider.repoId)
                                .put("page", nextPage).put("sectionIndex", cur.index),
                        )
                    } else {
                        callData(
                            "homeFeed",
                            JSONObject().put("providerName", provider.name).put("repoId", provider.repoId)
                                .put("page", nextPage),
                        )
                    }
                    verifyFeedProvider(data, provider)
                    val candidates = parseFeedSections(data, provider).filter { cand ->
                        (cand.index < 0 || cur.index < 0 || cand.index == cur.index) &&
                            cand.name == cur.name
                    }
                    val selected = candidates.firstOrNull {
                        it.occurrence == cur.occurrence
                    } ?: candidates.singleOrNull()
                    if (selected == null) {
                        // Section absent/mismatched on this page:
                        // honest stop, never append a sibling rail.
                        updateIfCurrentSelection(provider.key, epoch) { st ->
                            st.copy(dynamicSections = st.dynamicSections.map {
                                if (it.index == cur.index && it.name == cur.name &&
                                    it.occurrence == cur.occurrence
                                ) it.copy(loadingMore = false, hasNext = false) else it
                            })
                        }
                        break
                    }
                    val topHasNext = if (data.has("hasNext")) {
                        data.optBoolean("hasNext", true)
                    } else {
                        true
                    }
                    val sectionHasNext = selected.hasNext && topHasNext
                    var appended = false
                    var mergedSection: HomeSection? = null
                    updateIfCurrentSelection(provider.key, epoch) { st ->
                        st.copy(dynamicSections = st.dynamicSections.map {
                            if (it.index == cur.index && it.name == cur.name &&
                                it.occurrence == cur.occurrence &&
                                it.page == cur.page
                            ) {
                                val curIds = it.items.mapTo(HashSet()) { item -> item.id }
                                val curUrls = it.items.mapNotNullTo(HashSet()) {
                                    item -> item.url.takeIf { u -> u.isNotBlank() }
                                }
                                val newItems = selected.items
                                    .distinctBy { item -> item.id }
                                    .filter { item ->
                                        item.id !in curIds &&
                                            (item.url.isBlank() || item.url !in curUrls)
                                    }
                                appended = newItems.isNotEmpty()
                                val merged = it.copy(
                                    items = it.items + newItems,
                                    page = nextPage,
                                    hasNext = sectionHasNext,
                                    loadingMore = false,
                                )
                                mergedSection = merged
                                merged
                            } else {
                                it
                            }
                        })
                    }
                    val merged = mergedSection ?: break
                    if (appended) {
                        appendedAny = true
                        break
                    }
                    zeroNewProbes++
                    if (!sectionHasNext || zeroNewProbes >= 2) {
                        updateIfCurrentSelection(provider.key, epoch) { st ->
                            st.copy(dynamicSections = st.dynamicSections.map {
                                if (it.index == cur.index && it.name == cur.name &&
                                    it.occurrence == cur.occurrence &&
                                    it.page == merged.page
                                ) it.copy(hasNext = false, loadingMore = false) else it
                            })
                        }
                        break
                    }
                    cur = merged
                }
                if (appendedAny && isCurrentSelection(provider.key, epoch)) {
                    scheduleEnrichment()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Honest stop for this scroll; a later scroll retries
                // (loadingMore cleared, hasNext kept unless no_content).
                // Epoch-guarded: a stale failure must not clear
                // the new provider's same-named rail state.
                val noMore = (e as? EngineError)?.code == "no_content"
                updateIfCurrentSelection(provider.key, epoch) { st ->
                    st.copy(dynamicSections = st.dynamicSections.map {
                        if (it.index == section.index && it.name == section.name &&
                            it.occurrence == section.occurrence
                        ) {
                            it.copy(loadingMore = false, hasNext = it.hasNext && !noMore)
                        } else {
                            it
                        }
                    })
                }
            } finally {
                val selfJob = currentCoroutineContext()[Job]
                synchronized(loadMoreJobs) {
                    if (loadMoreJobs[guardKey] === selfJob) {
                        loadMoreJobs.remove(guardKey)
                    }
                }
                synchronized(railPaging) { railPaging.remove(guardKey) }
            }
        }
        synchronized(loadMoreJobs) { loadMoreJobs[guardKey] = job }
        synchronized(railPaging) { railPaging.add(guardKey) }
    }

    // ---- navigation (out to MainActivity) ----

    fun openDetails(item: HomeItem) {
        // Browse details-open re-notes with an owner token and
        // clears on settle; this covers the tap-to-open gap.
        TitleEnricher.noteForegroundActivity()
        onNavigate(HomeNav.Details(item))
    }

    fun playHero(item: HomeItem) {
        TitleEnricher.noteForegroundActivity()
        onNavigate(HomeNav.Play(item, resumeSecFor(item)))
    }

    fun playCw(entry: CwEntry) {
        TitleEnricher.noteForegroundActivity()
        onNavigate(HomeNav.PlayCw(entry))
    }
    fun openSearch() = onNavigate(HomeNav.Go("psearch"))
    fun openSettings() = onNavigate(HomeNav.Go("settings"))
    // (v2.1.29 Bug 34 seams) Labelled entry points go to their real
    // destinations (MainActivity handles these routes).
    fun openProviders() = onNavigate(HomeNav.Go("providers"))
    fun openUpdater() = onNavigate(HomeNav.Go("updater"))
    fun openProfile() = onNavigate(HomeNav.Go("profile"))
    fun openDock(route: String) = onNavigate(HomeNav.Go(route))
    /**
     * See All carries the EXACT tapped rail identity: provider
     * key (repoId|name of the painted feed), raw section index,
     * name, occurrence, page, hasNext and the tapped items for
     * instant paint. The old shape passed only the section name;
     * MainActivity substituted the currently-selected provider
     * and index -1, and Browse opened the first same-named
     * section of a possibly different provider.
     */
    fun openSeeAllSection(section: HomeSection) {
        val state = _uiState.value
        val providerKey = state.feedKey ?: state.selectedKey ?: return
        onNavigate(
            HomeNav.SeeAll(
                SeeAllRequest(
                    kind = "section",
                    providerKey = providerKey,
                    sectionIndex = section.index,
                    sectionName = section.name,
                    occurrence = section.occurrence,
                    page = section.page,
                    hasNext = section.hasNext,
                    items = section.items,
                    title = section.name,
                ),
            ),
        )
    }

    fun openSeeAllFixed(kind: String, items: List<HomeItem>, title: String) {
        val state = _uiState.value
        val providerKey = state.feedKey ?: state.selectedKey ?: return
        onNavigate(
            HomeNav.SeeAll(
                SeeAllRequest(
                    kind = kind,
                    providerKey = providerKey,
                    sectionIndex = -1,
                    sectionName = "",
                    occurrence = 0,
                    page = 1,
                    hasNext = null,
                    items = items,
                    title = title,
                ),
            ),
        )
    }

    fun openSeeAllCw() {
        val state = _uiState.value
        onNavigate(
            HomeNav.SeeAll(
                SeeAllRequest(
                    kind = "cw",
                    providerKey = state.feedKey ?: state.selectedKey ?: "",
                    sectionIndex = -1,
                    sectionName = "",
                    occurrence = 0,
                    page = 1,
                    hasNext = false,
                    items = emptyList(),
                    title = ZaynI18n.t("Continue Watching"),
                ),
            ),
        )
    }

    fun setPickerVisible(visible: Boolean) {
        _uiState.update { it.copy(showPicker = visible) }
    }

    // ---- (v2.1.35) Home Filter ----
    fun setFilterVisible(visible: Boolean) {
        _uiState.update { it.copy(showFilter = visible) }
    }

    /** Show results: remember the filter (chips row) and open the
     * results list for the SELECTED provider only. */
    fun applyFilter(filter: HomeFilter) {
        val key = _uiState.value.selectedKey ?: return
        _uiState.update { it.copy(showFilter = false, appliedFilter = filter) }
        onNavigate(HomeNav.Filter(filter, key))
    }

    /** Chips-row ✕: drop one facet (stays on Home). */
    fun clearFilterFacet(facet: String) {
        _uiState.update { it.copy(appliedFilter = it.appliedFilter.without(facet)) }
    }

    fun clearFilter() {
        _uiState.update { it.copy(appliedFilter = HomeFilter()) }
    }

    /**
     * (v2.1.30 provider reorder) The owner dragged providers into
     * his own order in the Select Provider sheet. [visibleKeys] is
     * the sheet's new sequence (the ON providers he sees, per-API
     * rows included). The persisted `providerOrder` is the full
     * key list (OFF / other-repo keys included), so the visible
     * keys take the visible slots of the existing order — hidden
     * keys keep their relative places, exactly the Providers
     * moveProvider merge — and any visible key not yet in the
     * stored order appends in sheet sequence. Home tabs + sheet
     * repaint in the new order at once (optimistic), the write
     * goes through the settingsSet arm (which stamps
     * providerOrderAt), and the account push is scheduled like a
     * toggle. Selected provider and feed are untouched.
     */
    fun reorderProviders(visibleKeysIn: List<String>) {
        val current = _uiState.value.providers
        val byKey = current.associateBy { it.key }
        // (v2.1.73) Drag order is respected for every provider; the
        // SonyLIV-after-Hotstar rule is re-applied to the dragged
        // sequence so the pair can be moved together but never split.
        val visibleKeys = applySonyLivAfterHotstar(
            visibleKeysIn.mapNotNull { k -> byKey[k] }
        ).map { it.key }
        if (visibleKeys.size != current.size ||
            visibleKeys.toSet() != current.map { it.key }.toSet() ||
            visibleKeys == current.map { it.key }
        ) return
        _uiState.update { it.copy(providers = visibleKeys.mapNotNull { k -> byKey[k] }) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val visible = visibleKeys.toSet()
                val out = mutableListOf<String>()
                var vi = 0
                for (k in providerOrder()) {
                    if (k in visible) out.add(visibleKeys[vi++]) else out.add(k)
                }
                while (vi < visibleKeys.size) out.add(visibleKeys[vi++])
                callData(
                    "settingsSet",
                    JSONObject()
                        .put("key", "providerOrder")
                        .put("value", JSONArray(out)),
                )
                onProviderReordered?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // (F12) Write failed: roll the optimistic order
                // back (only if nothing newer replaced it) and
                // never schedule the account push for an order
                // that was not saved.
                _uiState.update { state ->
                    if (state.providers.map { it.key } == visibleKeys) {
                        state.copy(providers = current)
                    } else state
                }
            }
        }
    }

    /**
     * (v2.1.68 default order) Owner asked how to undo his own
     * arrangement: there was no reset. Clears the stored
     * providerOrder (settingsSet stamps providerOrderAt, so the
     * empty order is the newest decision and account sync pushes
     * it like a reorder — other devices take the default too,
     * and a stale pull cannot resurrect the old arrangement).
     * Providers then fall back to manifest (repo JSON) order on
     * the reload below. Selected provider/feed untouched.
     */
    fun resetProviderOrder() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                callData(
                    "settingsSet",
                    JSONObject()
                        .put("key", "providerOrder")
                        .put("value", JSONArray()),
                )
                onProviderReordered?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Reload still runs: it re-reads whatever order is
                // actually stored, so the sheet never lies.
            }
            loadProvidersLocal()
            loadProviders(force = true)
        }
    }

    /** (v2.1.28 Fix 3) Display settings + avatar were read once at
     * init: changing Trending/CW row, poster year/rating, title
     * length, resume, or the profile name/photo in Settings did
     * nothing on Home until an app restart. Re-read on return —
     * synchronous cache reads, instant, no network. */
    private fun refreshDisplaySettings() {
        val posterUi = try {
            store.getSettingStringList("posterUI", listOf("রেটিং", "সাল"))
        } catch (e: Exception) {
            listOf("রেটিং", "সাল")
        }
        val titleMax = try {
            store.getSettingString("titleChars", "50").toIntOrNull() ?: 50
        } catch (e: Exception) {
            50
        }
        val photo = try { store.getSettingString("profilePhoto", "") } catch (e: Exception) { "" }
        val pname = try { store.getSettingString("profileName", "Zayn") } catch (e: Exception) { "Zayn" }
        _uiState.update {
            it.copy(
                resumeEnabled = readBoolSetting("resume", true),
                rowTrend = readBoolSetting("rowTrend", true),
                rowCw = readBoolSetting("rowCW", true),
                bottomTitles = readBoolSetting("bottomTitles", true),
                posterShowYear = posterUi.contains("সাল"),
                posterShowRating = posterUi.contains("রেটিং"),
                titleMaxChars = titleMax,
                avatarPhoto = photo.ifBlank { null },
                avatarLetter = pname.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "Z",
                profileName = pname.trim().ifBlank { "Zayn" },
            )
        }
    }

    /** Called when returning to Home — refresh providers (first-sight flips) + progress. */
    /** (profile isolation fix) Profile switched: the old profile's
     * tabs/feed/CW must never paint under the new profile — clear
     * first (a zero-provider profile is a real empty state, not a
     * flicker to confirm away), then reload from live ON state. */
    fun onProfileSwitched() {
        // Epoch first, before cancelling anything (see
        // selectionEpoch): old-profile continuations must
        // already read as stale.
        selectionEpoch.incrementAndGet()
        loadMoreJobs.values.forEach { it.cancel() }
        loadMoreJobs.clear()
        synchronized(railPaging) { railPaging.clear() }
        // (v2.2.0) Cancel every pre-switch job + title queue.
        feedJob?.cancel(); providerJob?.cancel()
        bywLibraryJob?.cancel(); collapsedWatchJob?.cancel()
        titleEnricher.clearPending()
        emptyConfirmPending = false
        savedProviderKey = null
        providerNotFoundRefreshedFor.clear()
        userSelectedProvider = false
        diskFeedJob?.cancel()
        cancelProviderPrefetch()
        feedRetryJobs.values.forEach { it.cancel() }
        feedRetryJobs.clear()
        feedInFlight.values.forEach { it.cancel() }
        feedInFlight.clear()
        feedInFlightGen.clear()
        // Invalidate every in-flight cache write's generation:
        // a fetch spanning the switch must not cache the old
        // profile's feed into the cleared memory cache.
        // (v2.1.44 profile isolation) In-memory feed/progress
        // caches are profile data too: a cached feed of the old
        // profile's provider must never paint (or seed search
        // titles) under the new profile.
        SharedFeedCache.clearAll()
        SharedEngineCalls.cancelAll()
        progressRows = emptyList()
        _uiState.update {
            it.copy(
                providers = emptyList(), selectedKey = null, feedKey = null,
                providersLoading = true, emptyNoProvider = false,
                dynamicSections = emptyList(), trending = emptyList(),
                series = emptyList(), movies = emptyList(),
                heroItems = emptyList(), cw = emptyList(), byw = emptyList(),
                // A load killed by the switch must not leave the
                // skeleton/refreshing flags set under the new
                // profile (nothing would ever clear them if the
                // new profile has no provider to load).
                feedLoading = false, refreshing = false, feedError = null,
                appliedFilter = HomeFilter(), showFilter = false,
            )
        }
        onReturnedToHome()
    }

    fun onReturnedToHome() {
        refreshDisplaySettings()
        // (v2.1.28 Fix 1) Instant tabs from live local ON state
        // first; the manifest refresh follows in the background.
        loadProvidersLocal()
        loadProviders(force = true)
        loadProgress()
        // (repo-fix round) Returning Home reschedules neighbour
        // preload: a Details tap cancelled the round and
        // nothing restarted it until the next switch/settle.
        _uiState.value.selectedKey?.let { scheduleProviderPrefetch(it) }
    }

    override fun onCleared() {
        selectionEpoch.incrementAndGet()
        feedJob?.cancel()
        providerJob?.cancel()
        bywLibraryJob?.cancel()
        diskFeedJob?.cancel()
        cancelProviderPrefetch()
        loadMoreJobs.values.forEach { it.cancel() }
        loadMoreJobs.clear()
        feedRetryJobs.values.forEach { it.cancel() }
        super.onCleared()
    }
}
