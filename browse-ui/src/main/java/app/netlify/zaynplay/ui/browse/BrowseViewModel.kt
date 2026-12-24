package app.netlify.zaynplay.ui.browse

import app.netlify.zaynplay.ui.home.ZaynI18n

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.netlify.zaynplay.ui.home.CncTitleResolver
import app.netlify.zaynplay.ui.home.CwEntry
import app.netlify.zaynplay.ui.home.FeedCacheCodec
import app.netlify.zaynplay.ui.home.FeedLaunchOrder
import app.netlify.zaynplay.ui.home.FeedSectionGate
import app.netlify.zaynplay.ui.home.HomeEngine
import app.netlify.zaynplay.ui.home.HomeFilter
import app.netlify.zaynplay.ui.home.HomeItem
import app.netlify.zaynplay.ui.home.HomeProvider
import app.netlify.zaynplay.ui.home.HomeSection
import app.netlify.zaynplay.ui.home.HomeSettings
import app.netlify.zaynplay.ui.home.TitleEnricher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import app.netlify.zaynplay.ui.home.str

/**
 * (Phase 2 native Browse) One ViewModel with per-screen state slices,
 * mirroring HomeViewModel's single-VM shape (audit §13.1).
 *
 * Engine arms used: repos, repoProviders, homeFeedSections, homeFeed,
 * homeFeedSection, search, details, warmLinks, links, library, librarySet,
 * progressAll, progressGet, progressSet, clearProgress. Play goes ONLY via
 * BrowseNav.Play → MainActivity → the native player starter
 * (audit §8); the `play` arm is never called from here.
 *
 * Q4 decisions: (i) healed titles bridged through [HealedTitlesBridge]
 * (reads + writes; native store since Phase 6); (A) per-ViewModel
 * engine loads — List page 1 comes from a homeFeed call when shell slices
 * are absent. (v2.1.74) Home hero/first-rail details prefetch into
 * detailsCache in the background. Double-fetch rule (§9.5):
 * Browse Details is the only details opener — this VM never calls
 * `details` AND the seam for the same open.
 */

data class SearchUiState(
    val query: String = "",
    val results: List<HomeItem> = emptyList(),
    val loading: Boolean = false,
    val status: String? = null,
    val noResult: Boolean = false,
    /** (v2.1.75) Popular Searches = real popular TITLES from
     * provider feeds (trending sections first), never provider
     * names. Chip tap searches that title. */
    val popular: List<String> = emptyList(),
    /** (v2.1.37) Search-tab Filter — GLOBAL scope only (all ON
     * providers, exhaustive). Provider scope never uses it: Home
     * top search / provider search stay selected-provider only. */
    val filter: HomeFilter = HomeFilter(),
    val showFilter: Boolean = false,
    /** True while the all-provider catalogue scan is still running
     * (results stream in; not exhausted until every provider done). */
    val filterScanning: Boolean = false,
    val filterDoneProviders: Int = 0,
    val filterTotalProviders: Int = 0,
)

data class ListUiState(
    val kind: String = "",
    val providerKey: String = "",
    val sectionIndex: Int = -1,
    val sectionName: String = "",
    val occurrence: Int = 0,
    /** Exact page a manual Retry must refetch (page 1 included). */
    val failedPage: Int? = null,
    val pageOneRefreshing: Boolean = false,
    val title: String = "",
    val items: List<HomeItem> = emptyList(),
    val page: Int = 1,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val exhausted: Boolean = false,
    val endReason: String = "",
    val hasNext: Boolean? = null,
    val error: String? = null,
    /** True once a per-section page attempt failed with invalid_input and we fell back to whole-feed. */
    val sectionFallbackWhole: Boolean = false,
)

data class LibraryUiState(
    val entries: List<LibraryEntry> = emptyList(),
    // (v2.1.23 Fix 14) Default is "watching" — the "All" filter was
    // removed (only Watching / Plan to Watch / Completed remain).
    val filter: String = "watching",
    val history: List<HistoryEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

data class BrowseUiState(
    val providers: List<HomeProvider> = emptyList(),
    val selectedKey: String? = null,
    val providersLoading: Boolean = true,
    val backStack: List<BrowseDestination> = emptyList(),
    val search: SearchUiState = SearchUiState(),
    val psearch: SearchUiState = SearchUiState(),
    val details: DetailsData? = null,
    val detailsLoading: Boolean = false,
    // (v2.2.7) Bumped when progress rows land: resume/watch
    // state reads the non-observable progressRows list, so
    // without this a Details page revealed before the rows
    // arrived kept "Play" instead of "Continue" until some
    // unrelated state change recomposed it.
    val progressTick: Int = 0,
    val list: ListUiState? = null,
    val library: LibraryUiState = LibraryUiState(),
    val toast: String? = null,
    val bottomTitles: Boolean = true,
    /** (v2.1.27 Fix 6) "What posters show" (Settings → Look) +
     *  "Title max length" (Settings → Playback) — same as
     *  HomeUiState; read once at init, like bottomTitles. */
    val posterShowYear: Boolean = true,
    val posterShowRating: Boolean = true,
    val titleMaxChars: Int = 50,
    val resumeEnabled: Boolean = true,
    /** (v2.1.23 Fix 13) Host-level Continue Watching menu, opened from a Home CW long-press (MainActivity). Null = hidden. */
    val cwMenu: CwEntry? = null,
    /** (v2.1.29) Recent searches (`searchHistory` setting, newest
     * first, cap 10) — recorded on result tap only. */
    val searchHistory: List<String> = emptyList(),
    /** (v2.1.38) Per-episode (+ "movie") live download states on
     * Details, keyed by episodeDownloadKey. */
    val episodeDownloads: Map<String, EpisodeDownloadState> = emptyMap(),
    val seasonDownload: SeasonDownloadUi? = null,
    val movieDownloadSheet: MovieDownloadSheetUi? = null,
)

class BrowseViewModel(
    private var engine: HomeEngine,
    private val store: HomeSettings,
    var formFactor: String,
    var onNavigate: (BrowseNav) -> Unit,
) : ViewModel() {

    companion object {
        private val TRENDING_NAMES = setOf(
            "trending", "trending now", "popular", "most popular", "top 10", "top10",
        )
        // Fresh window stays 5 min (Home twin; owner dropped
        // showing cached content longer).
        // (v2.8.9) 15 min fresh window: paint is stale-while-
        // revalidate at any age; the window only gates the
        // background refresh that competed with title probes.
        private const val FEED_FRESH_MS = 15L * 60L * 1000L
        // (v2.6.2 MLSBD/CineFreak) NO whole-feed cap (Home
        // twin): the 150 s cap bound gate waves + the
        // all-missing inline retry into one budget and killed
        // slow many-section feeds whole. Per-section engine
        // budgets are terminal, sections cache progressively,
        // a timed-out section is missing (retry), and the
        // inline retry gets fresh per-section budgets.
        private const val FEED_SECTION_BUDGET_MS = 150_000L
        private const val SEARCH_DEBOUNCE_MS = 150L
        // (v2.1.34) Safety bounds only — the old 10-page/500-item
        // caps stopped categories mid-content (owner report).
        // Real stop = provider hasNext=false / zero-new page.
        private const val MAX_LIST_PAGES = 200
        private const val MAX_LIST_ITEMS = 10000
        private const val MAX_BACK_STACK = 50
        // (v2.6.5) 800 -> 1600 known titles kept for instant
        // local search paint.
        private const val TITLES_MAX = 1600
        // (v2.1.30) 2000: whole-feed enrichment heals 100+ cards per
        // provider; 500 evicted heals back to "Untitled" on revisit.
        private const val HEALED_MAX = 10000
        // (v2.1.23 Fix 14) "all" removed — only the three real lists.
        private val LIB_FILTERS = listOf("watching", "plantowatch", "completed")
        // (v2.1.42 filter-speed) Precompiled once: provenYear used
        // to compile two Regexes per call, and the sort comparators
        // called it per comparison — thousands of regex compiles
        // on every streamed filter batch.
        private val YEAR_REGEX = Regex("""(?:19|20)\d{2}""")
        private val TITLE_YEAR_REGEX = Regex("""[\(\[]((?:19|20)\d{2})[\)\]]""")
    }

    private val _uiState = MutableStateFlow(BrowseUiState())
    val uiState: StateFlow<BrowseUiState> = _uiState.asStateFlow()

    private val callCounter = AtomicLong(0)
    private var providerJob: Job? = null
    private var feedJob: Job? = null
    private var searchJob: Job? = null
    private var psearchJob: Job? = null
    // (v2.1.37) Search-tab all-provider filter scan job + token.
    private var searchFilterJob: Job? = null
    // (v2.1.24 P2-20) The 300 ms debounce wait lives in its own job: the
    // old code stored it in searchJob/psearchJob, and runSearch then
    // cancelled that same job from inside itself — it worked only because
    // the real work was a sibling job. Separate fields, no self-cancel.
    private var searchDebounceJob: Job? = null
    private var psearchDebounceJob: Job? = null
    // (v2.1.75 search speed) Per-provider search cache +
    // single-flight + one shared concurrency bound. Proven old
    // causes: bottom Search made ONE engine call whose fan-out
    // awaited EVERY provider (120 s) plus a retry pass (to
    // ~145 s) before returning anything, so the fastest
    // provider's results painted only after the slowest; there
    // was no result cache at all (the engine read-dedup key
    // contains a unique requestId, so it can never hit), so
    // retyping/backspacing re-ran the whole fan-out; and the
    // provider-scope call omitted repoId. Now each provider is
    // searched independently and streams in as it answers,
    // successes cache for 5 minutes (paint up to 10, refreshed
    // behind), identical in-flight searches join one call, and
    // at most 8 provider searches run at once across Search /
    // filter sources / topic prefetch (the old fan-out bound).
    private data class ProviderSearchResult(
        val items: List<HomeItem>, val hasNext: Boolean, val ok: Boolean,
    )
    private val searchCache =
        ConcurrentHashMap<String, Pair<Long, ProviderSearchResult>>()
    private val searchInFlight =
        ConcurrentHashMap<String, Deferred<ProviderSearchResult>>()
    // (v2.6.5 perf) Which scope (providerScope true/false) created a
    // search fetch, so a superseding query can cancel the fetches it
    // does not join. Untagged fetches (filter sources / topic
    // prefetch) are never cancelled by a search keystroke.
    private val searchFetchTags =
        ConcurrentHashMap<String, Pair<Boolean, Deferred<ProviderSearchResult>>>()
    private val searchSemaphore = Semaphore(8)

    /** (v2.6.5 perf) Cancel same-scope search fetches the new query
     * does not join: they used to run to their 120 s deadline holding
     * searchSemaphore permits, so the CURRENT query queued behind a
     * stale one the user had already typed past. Fetches the new
     * query joins (same provider+query+page key) keep running and
     * are shared via the single-flight map as before. */
    private fun cancelSupersededSearchFetches(
        providerScope: Boolean,
        joinKeys: Set<String>,
    ) {
        val stale = synchronized(searchInFlight) {
            val out = mutableListOf<Deferred<ProviderSearchResult>>()
            val it = searchFetchTags.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.value.first == providerScope && e.key !in joinKeys) {
                    out.add(e.value.second)
                    searchInFlight.remove(e.key, e.value.second)
                    it.remove()
                }
            }
            out
        }
        stale.forEach { it.cancel() }
    }
    private var topicPrefetchJob: Job? = null
    private var detailsJob: Job? = null
    private var detailsGateJob: Job? = null
    // (v2.2.9 owner order: Details FIRST, then server) The CNC
    // mirror warm is armed when details data settles but only
    // FIRED after DetailsScreen reports the page revealed
    // (hero + thumbs painted together) plus a short settle, so
    // server search never competes with the page loading.
    private var pendingWarm: DetailsData? = null
    private var warmScheduleJob: Job? = null
    private var warmFireJob: Job? = null
    private var warmFireItemId: String? = null
    @Volatile private var revealedDetailsId: String? = null
    // (v2.1.29 Bug 30) Per-item in-flight guards (Home's twin pattern):
    // a rapid second Plan-to-Watch / Download tap is ignored until the
    // first completes, so taps cannot invert each other / double-start.
    // (v2.1.29) Search-history writes in flight: a store re-read
    // during one must not resurrect cleared / drop recorded chips.
    @Volatile
    private var searchHistoryWritesPending = 0
    private val planToggleInFlight = Collections.synchronizedSet(mutableSetOf<String>())
    private val downloadInFlight = Collections.synchronizedSet(mutableSetOf<String>())
    private var detailsDownloadPollJob: Job? = null
    private var seasonDownloadJob: Job? = null
    private var movieSheetJob: Job? = null
    private var listJob: Job? = null
    private var libraryJob: Job? = null
    // (v2.1.24 B4) Atomic: incremented and read from Dispatchers.IO jobs —
    // a plain Long read-modify-write could let two overlapping searches
    // share a token and let the stale query's results paint.
    private val searchToken = AtomicLong(0)
    private val psearchToken = AtomicLong(0)
    private val searchFilterToken = AtomicLong(0)
    private val listToken = AtomicLong(0)

    /** MainActivity sets this (native healed-titles store); null = healing unavailable. */
    var healedBridge: HealedTitlesBridge? = null

    /** Fired after a search-history Settings write lands:
     * MainActivity schedules the coalesced account push (the
     * store already marked dirty synchronously). Search history
     * used to never sync until an unrelated trigger. */
    var onSettingsChanged: (() -> Unit)? = null
    @Volatile
    private var healedLoaded = false
    private val healedLoadLock = Any()
    // (v2.1.43) Cross-ViewModel healed visibility (Home twin): the
    // store was read ONCE per VM, so titles Home healed stayed
    // invisible here — duplicate probes + "Untitled". Re-read when
    // the last attempt is >30 s old (applyHealed/enqueue check);
    // attempt stamped synchronously so per-item calls can't fan out.
    @Volatile
    private var healedLoadAttemptAtMs = 0L
    @Volatile
    private var healedLoadInFlight = false
    // (v2.1.24 B7) ConcurrentHashMap: read by applyHealed during derivation,
    // written by the healed-store load — both on Dispatchers.IO.
    private val healed = ConcurrentHashMap<String, HealedEntry>()

    // (v2.1.30) Blank-title enrichment queue, shared with Home
    // (TitleEnrichment.kt). Some providers (e.g. CNC Verse/Disney
    // recommendations) return SearchResponses with a blank name but a
    // real poster/url; Home has enriched those per-card since v2.1.23
    // Fix 11, Browse never did — More Like This / search / list cards
    // sat on "Untitled" forever unless the title was already in the
    // healed store. The queue takes every blank (no 32-card cap —
    // that cap consumed all blanks and enriched only the first 32,
    // leaving Home full of "Untitled", owner report 2026-12-16),
    // dedupes, and retries failures with backoff.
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

    /** In-memory title store (JS TITLES equivalent), fed by feeds + search results. */
    // (v2.1.24 B7) Synchronized map: insertion order matters (oldest
    // evicted first), so it stays a LinkedHashMap behind a synchronized
    // wrapper; iteration sites synchronise on it (see registerItems /
    // localTitlesFor).
    private val titles = Collections.synchronizedMap(LinkedHashMap<String, HomeItem>())

    /** In-memory feed cache: provider key → parsed sections + fetch time. */
    private data class CachedFeed(
        val sections: List<HomeSection>,
        val at: Long,
        val complete: Boolean = true,
        val gen: Long = 0L,
    )
    private val feedCacheLock = Any()
    private val feedKeyGen = ConcurrentHashMap<String, AtomicLong>()
    private fun feedGen(key: String): Long =
        feedKeyGen.getOrPut(key) { AtomicLong(0) }.get()
    private fun bumpFeedGen(key: String): Long =
        feedKeyGen.getOrPut(key) { AtomicLong(0) }.incrementAndGet()
    // (v2.1.24 B7/R-21) ConcurrentHashMap, capped at 32 entries (oldest
    // evicted on insert — see ensureFeed).
    private val feedMem = ConcurrentHashMap<String, CachedFeed>()
    // (v2.6.5 perf) Partial-feed disk writes throttled (Home
    // twin): Browse re-encoded + rewrote the whole feed file
    // on EVERY section arrival.
    private val lastDiskWriteAt = ConcurrentHashMap<String, Long>()

    /** Raw progress rows (for resume + CW + history). */
    // (v2.1.24 B7) Written on Dispatchers.IO, read on the Main thread.
    @Volatile
    private var progressRows: List<JSONObject> = emptyList()
    @Volatile
    private var progressLoaded = false
    // (v2.1.24 B7) Single-flight for the progress load: two concurrent
    // callers must not both fetch progressAll.
    private val progressMutex = Mutex()

    /** Details cache by item id (re-open re-renders from cache).
     * (v2.1.28 Fix 3) Timestamped + capped: the old cache was
     * unbounded and never refreshed, so new episodes never appeared
     * until an app restart. Only a FRESH (<10 min) entry paints on
     * re-open; a stale entry never paints its old content — the
     * tapped card's known title/meta/poster paint instantly and
     * the details fetch fresh (owner order). */
    // (v2.1.24 B7) ConcurrentHashMap: read and written from IO jobs.
    private val detailsCache = ConcurrentHashMap<String, DetailsData>()
    private val detailsCacheAt = ConcurrentHashMap<String, Long>()

    // (v2.1.74) Single-flight details fetches: a background prefetch
    // and the user's tap on the same card share ONE provider load
    // instead of racing two identical `details` calls.
    private val detailsInFlight = ConcurrentHashMap<String, Deferred<JSONObject>>()
    private var detailsPrefetchJob: Job? = null
    private var feedRetryJob: Job? = null

    // (v2.4.7 buffering audit) Single-flight feed fetches, same
    // shape as Home: Browse had NO guard, so entering Search/List
    // while Home (or a second ensureFeed) was loading the same
    // provider ran a second full section fan-out.
    private val feedInFlight = ConcurrentHashMap<String, Deferred<List<HomeSection>>>()
    private val feedInFlightGen = ConcurrentHashMap<String, Long>()

    /** (Step1 S9) Details identity key: repoId+apiName+url
     * (providerName when apiName is blank). The old item.id
     * key let the same id/url from another repo serve the
     * other provider's synopsis/episodes from cache, and
     * share one in-flight fetch. Blank url (cannot fetch)
     * falls back to the id form. */
    private fun detailsKey(item: HomeItem): String =
        if (item.url.isBlank()) {
            "id\u0000" + item.repoId + "\u0000" + item.id
        } else {
            item.repoId + "\u0000" +
                item.apiName.ifBlank { item.providerName } +
                "\u0000" + item.url
        }

    /** Cached details for this exact item: identity-key hit,
     * else a sameItem scan (id-form variants of the same
     * title; sameItem is repo-guarded). Returns the cache
     * key too, for the age lookup. */
    private fun cachedDetailsFor(item: HomeItem): Pair<String, DetailsData>? {
        val key = detailsKey(item)
        detailsCache[key]?.let { return key to it }
        return detailsCache.entries.firstOrNull { sameItem(it.value.item, item) }
            ?.let { it.key to it.value }
    }

    /** Shared details fetch (see detailsInFlight). Throws on
     * engine error/timeout exactly like the direct call did. */
    private suspend fun fetchDetailsShared(item: HomeItem): JSONObject {
        val key = detailsKey(item)
        val deferred = synchronized(detailsInFlight) {
            val existing = detailsInFlight[key]
            if (existing != null && existing.isActive) {
                existing
            } else {
                val created = viewModelScope.async(Dispatchers.IO) {
                    // (repo-fix round, owner 22:15) Bounded
                    // Details: known title/poster/meta already
                    // paint instantly; the full load must settle
                    // or fail honestly with Retry inside ~40 s,
                    // never spin 2-3 minutes. Engine load() is
                    // capped at 35 s (APIRepository), dispatch
                    // at 45 s.
                    withTimeoutOrNull(if (item.providerName == "MovieLinkBD" || item.providerName == "MLSBD" || item.apiName == "MovieLinkBD" || item.apiName == "MLSBD") 160_000L else 40_000L) {
                        val params = JSONObject()
                            .put("url", item.url)
                            .put("providerName", item.providerName)
                        if (item.repoId.isNotBlank()) params.put("repoId", item.repoId)
                        callData("details", params)
                    } ?: throw EngineError("details_timeout", "Details timed out")
                }
                detailsInFlight[key] = created
                created.invokeOnCompletion { detailsInFlight.remove(key, created) }
                created
            }
        }
        return deferred.await()
    }

    /** (v2.1.74) Background details prefetch for Home hero +
     * first-rail cards (max 12, concurrency 3): parks while a
     * foreground details/play is noted, skips fresh cache entries,
     * and a new batch supersedes the old. Failures are silent —
     * the tap path fetches for real and reports honestly. */
    fun prefetchDetails(items: List<HomeItem>) {
        // (v2.8.9) Revived bounded: hero + first-rail details
        // prefetch (the v2.1.95 dead return made every Details
        // tap pay the full fetch). One at a time, parks behind
        // foreground feed/details/play, registered background
        // job so any tap cancels it. No posters/enrichment.
        val targets = items.filter { it.url.isNotBlank() }.distinctBy { it.id }.take(9)
        if (targets.isEmpty()) return
        detailsPrefetchJob?.cancel()
        detailsPrefetchJob = viewModelScope.launch(Dispatchers.IO) {
            TitleEnricher.registerBackgroundJob(coroutineContext[kotlinx.coroutines.Job]!!)
            val sem = Semaphore(1) // (v2.1.90) one at a time, never compete with foreground
            coroutineScope {
                targets.map { item ->
                    async {
                        sem.withPermit {
                            try {
                                val cached = cachedDetailsFor(item)
                                val cachedAt = cached?.let {
                                    detailsCacheAt[it.first]
                                } ?: 0L
                                if (cached != null &&
                                    System.currentTimeMillis() - cachedAt < 10 * 60_000L
                                ) {
                                    return@withPermit
                                }
                                var parkedMs = 0L
                                while (parkedMs < 60_000L &&
                                    (TitleEnricher.foregroundBusyUntilMs >
                                        System.currentTimeMillis() ||
                                        TitleEnricher.isForegroundFeedActive() ||
                                        TitleEnricher.playbackActive)
                                ) {
                                    delay(400L)
                                    parkedMs += 400L
                                }
                                if (TitleEnricher.foregroundBusyUntilMs >
                                    System.currentTimeMillis() ||
                                    TitleEnricher.isForegroundFeedActive() ||
                                    TitleEnricher.playbackActive
                                ) return@withPermit // never fall through into foreground
                                val data = fetchDetailsShared(item)
                                val parsed = parseDetails(
                                    applyHealed(item), data,
                                )
                                cacheDetails(item, parsed)
                                // (v2.9.4) Prefetch-proven title
                                // heals the originating card too.
                                if (parsed.item.title.isNotBlank()) {
                                    saveHealed(parsed.item, parsed.syn)
                                    applyTitleToState(parsed.item)
                                    TitleEnricher.publishHealed(parsed.item)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // Silent: tap path is the honest one.
                            }
                        }
                    }
                }.forEach { it.await() }
            }
        }
    }

    /** Insert into detailsCache under the tapped item's
     * identity key (S9), with the 64-entry cap. */
    private fun cacheDetails(item: HomeItem, parsed: DetailsData) {
        val key = detailsKey(item)
        detailsCache[key] = parsed
        detailsCacheAt[key] = System.currentTimeMillis()
        while (detailsCache.size > 64) {
            val oldest = detailsCacheAt.entries.minByOrNull { it.value }?.key ?: break
            detailsCache.remove(oldest)
            detailsCacheAt.remove(oldest)
        }
    }

    private var savedProviderKey: String? = null

    fun updateEngine(e: HomeEngine) {
        engine = e
    }

    init {
        // (v2.1.27 Fix 6) posterUI / titleChars, same read as
        // HomeViewModel init: posterUI stores the Bengali option
        // strings ("রেটিং", "সাল"), titleChars stores "30" / "50" /
        // "80" / "120" / "0" (0 = no cut).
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
                bottomTitles = readBoolSetting("bottomTitles", true),
                posterShowYear = posterUi.contains("সাল"),
                posterShowRating = posterUi.contains("রেটিং"),
                titleMaxChars = titleMax,
            )
        }
        loadProvidersLocal()
        // (v2.1.28 Fix 3) Network provider refresh defers to first
        // Search entry (onDestinationEntered): at cold start it
        // duplicated Home's manifest fetches and competed with the
        // first feed. Local ON state above is authoritative for
        // tabs/attribution until then.
    }

    /** (v2.1.28 Fix 3) Display settings were read once at init, so a
     * Settings change (poster year/rating, title length, resume,
     * titles under posters) did nothing until an app restart.
     * Re-read on every destination entry — synchronous cache reads,
     * no network, instant. */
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
        _uiState.update {
            it.copy(
                resumeEnabled = readBoolSetting("resume", true),
                bottomTitles = readBoolSetting("bottomTitles", true),
                posterShowYear = posterUi.contains("সাল"),
                posterShowRating = posterUi.contains("রেটিং"),
                titleMaxChars = titleMax,
            )
        }
    }

    private fun readBoolSetting(key: String, def: Boolean): Boolean =
        try { store.getSettingBoolean(key, def) } catch (e: Exception) { def }

    /** (v2.1.23 Fix 19) Selected language is Bengali: appLang is stored
     * under its English name ("Bengali", APP_LANGS_11), but a "বাংলা"
     * value can also arrive (e.g. a cloud-sync restore that bypassed
     * the validator) — accept both. Live store read, so a language
     * change in Settings applies the next time a Browse screen composes.
     * Other languages fall back to English (see BrowseStrings). */
    fun isBengali(): Boolean =
        try {
            val lang = store.getSettingString("appLang", "English")
            ZaynI18n.setLanguage(lang)
            lang in setOf("Bengali", "বাংলা")
        } catch (e: Exception) {
            false
        }

    private fun nsfwOn(): Boolean =
        try { store.getSettingStringList("media", emptyList()).contains("NSFW") } catch (e: Exception) { false }

    private fun providerOrder(): List<String> =
        try { store.getSettingStringList("providerOrder", emptyList()) } catch (e: Exception) { emptyList() }

    // ---- engine plumbing (copied from HomeViewModel, incl. nested-error check) ----

    private fun nextRequestId(method: String): String =
        "$method:${System.currentTimeMillis()}:${callCounter.incrementAndGet()}"

    private suspend fun callData(method: String, params: JSONObject): JSONObject {
        val resp = engine.call(method, params, nextRequestId(method))
        if (!resp.optBoolean("ok", false)) {
            throw EngineError(resp.str("code", "engine_error"), resp.str("message", "Engine error"))
        }
        val data = resp.optJSONObject("data") ?: JSONObject()
        if (data.has("ok") && !data.optBoolean("ok", true)) {
            throw EngineError(data.str("code", "engine_error"), data.str("message", "Engine error"))
        }
        return data
    }

    class EngineError(val code: String, message: String) : Exception(message)

    // ---- providers (same fetch as HomeViewModel) ----

    /** (v2.1.28 Fix 3) Local-first providers (providersLocal arm —
     * disk snapshot + live Room ON state, no network), the same
     * pattern Home got in Fix 1/2. Browse previously waited on a
     * manifest fetch per repo at init and NEVER refreshed after:
     * a provider turned ON after launch never appeared for
     * provider-scoped search, and a slow manifest left Search /
     * Library with an empty provider list. Local paints instantly;
     * the network loadProviders() refresh follows. Also re-run on
     * Search/Library entry so toggles reflect immediately. */
    /** (v2.7.6 instant apply) Admin change landed in the store
     * while the app is open: re-read display settings + the local
     * ON provider list at once, navigation/search untouched. */
    fun refreshFromStore() {
        refreshDisplaySettings()
        loadProvidersLocal()
    }

    fun loadProvidersLocal() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("providersLocal", JSONObject().put("nsfw", nsfwOn()))
                val rows = data.optJSONArray("providers") ?: return@launch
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
                            // (v2.1.75) Keep the real icon identity:
                            // Browse dropped iconUrl/pluginName here
                            // (Home kept them), so every Search /
                            // Library / Details card fell back to
                            // the letter tile (e.g. Castle TV "C").
                            pluginName = r.str("pluginName", ""),
                            iconUrl = r.str("iconUrl", ""),
                        ),
                    )
                }
                val order = providerOrder()
                applyProviders(
                    out.sortedWith(
                        compareBy<HomeProvider> { order.indexOf(it.key).let { idx -> if (idx == -1) Int.MAX_VALUE else idx } }
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No local list: the network load is the fallback.
            }
        }
    }

    fun loadProviders() {
        providerJob?.cancel()
        providerJob = viewModelScope.launch(Dispatchers.IO) {
            var attempt = 0
            while (true) {
                try {
                    val (providers, succeededRepoIds, allRepoIds) = fetchProviders()
                    // (v2.1.28 Fix 3) Partial failure must not delete
                    // providers (same bug Home Fix 1 fixed): a repo
                    // whose manifest fetch failed keeps its previous
                    // (local) providers until a fetch for THAT repo
                    // answers. A repo that answered — even with zero
                    // ON providers — is authoritative.
                    val kept = _uiState.value.providers.filter {
                        it.repoId in allRepoIds && it.repoId !in succeededRepoIds
                    }
                    val orderIndex = providerOrder().withIndex().associate { (i, k) -> k to i }
                    val merged = (providers + kept.filter { k ->
                        providers.none { it.key == k.key }
                    }).sortedWith(
                        compareBy<HomeProvider> { orderIndex[it.key] ?: Int.MAX_VALUE }
                    )
                    // Only merge when something is known: an empty
                    // fetch over an empty state stays empty (retry
                    // loop handles total failure via fetchProviders).
                    applyProviders(if (merged.isEmpty()) providers else merged)
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    attempt++
                    if (attempt > 3) {
                        _uiState.update { it.copy(providersLoading = false) }
                        return@launch
                    }
                    delay(6_000L) // (v2.1.90) idle only
                }
            }
        }
    }

    private suspend fun fetchProviders(): Triple<List<HomeProvider>, Set<String>, Set<String>> {
        val reposData = callData("repos", JSONObject())
        val repos = reposData.optJSONArray("repos")
            ?: return Triple(emptyList(), emptySet(), emptySet())
        val nsfw = nsfwOn()
        val out = mutableListOf<HomeProvider>()
        val succeeded = Collections.synchronizedSet(mutableSetOf<String>())
        coroutineScope {
            val sem = Semaphore(8)
            val jobs: List<Deferred<List<HomeProvider>>> = (0 until repos.length()).mapNotNull { i ->
                val repo = repos.optJSONObject(i) ?: return@mapNotNull null
                val repoId = repo.str("id", "")
                val repoName = repo.str("name", "")
                async {
                    sem.withPermit {
                        try {
                            val data = callData("repoProviders", JSONObject().put("repoId", repoId))
                            succeeded.add(repoId)
                            val rows = data.optJSONArray("providers") ?: return@withPermit emptyList<HomeProvider>()
                            val list = mutableListOf<HomeProvider>()
                            for (j in 0 until rows.length()) {
                                val r = rows.optJSONObject(j) ?: continue
                                if (!r.optBoolean("on", false)) continue
                                if (r.optBoolean("autoOff", false)) continue
                                if (r.optBoolean("noApi", false)) continue
                                val types = (0 until (r.optJSONArray("types")?.length() ?: 0)).map { k ->
                                    r.optJSONArray("types")!!.str(k, "")
                                }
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
                                        // (v2.1.75) See loadProvidersLocal.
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
            for (job in jobs) out.addAll(job.await())
        }
        // Total failure reaches the retry loop (same as Home): every
        // repo failed + at least one repo exists = throw, never a
        // silent empty list.
        if (repos.length() > 0 && succeeded.isEmpty()) {
            throw EngineError("providers_unavailable", "Could not reach any repository")
        }
        val order = providerOrder()
        val sorted = out.sortedWith(
            compareBy<HomeProvider> { order.indexOf(it.key).let { idx -> if (idx == -1) Int.MAX_VALUE else idx } }
        )
        val allRepoIds = (0 until repos.length()).mapNotNull {
            repos.optJSONObject(it)?.str("id", "")?.takeIf { id -> id.isNotBlank() }
        }.toSet()
        return Triple(sorted, succeeded.toSet(), allRepoIds)
    }

    private fun applyProviders(providersIn: List<HomeProvider>) {
        // (v2.1.29 Bug 1) De-dupe by key at parse/apply: duplicate
        // keys crash LazyRow/LazyColumn composition outright.
        val providers = providersIn.distinctBy { it.key }
        val current = _uiState.value
        val selected = when {
            savedProviderKey != null && providers.any { it.key == savedProviderKey } -> savedProviderKey
            current.selectedKey != null && providers.any { it.key == current.selectedKey } -> current.selectedKey
            else -> providers.firstOrNull()?.key
        }
        val selectionChanged = selected != current.selectedKey
        _uiState.update {
            it.copy(
                providers = providers,
                providersLoading = false,
                selectedKey = selected,
            )
        }
        if (selectionChanged) onSelectedProviderChanged()
        refreshPopularTitles()
    }

    /** (v2.1.75) Popular Searches from real feed titles: the
     * selected provider's trending/popular section first, then
     * its other sections, then other providers' cached feeds and
     * the title store. Provider names are explicitly excluded —
     * the old chips were literally the first 4 provider names.
     * No titles known yet = chips stay empty until a feed lands
     * (ensureLocalTitles re-runs this), never invented titles. */
    private fun refreshPopularTitles() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val state = _uiState.value
                val providerNames = state.providers
                    .flatMap { listOf(it.name, it.pluginName) }
                    .filter { it.isNotBlank() }
                    .map { it.lowercase() }.toSet()
                fun realTitle(t: String): Boolean {
                    val v = t.trim()
                    return v.length >= 2 &&
                        !v.equals("null", ignoreCase = true) &&
                        !v.equals("Untitled", ignoreCase = true) &&
                        v.lowercase() !in providerNames
                }
                fun titlesFrom(sections: List<HomeSection>): List<String> {
                    val trending = sections.filter {
                        it.name.trim().lowercase() in TRENDING_NAMES
                    }
                    val ordered = trending + sections.filter { it !in trending }
                    val seen = mutableSetOf<String>()
                    val out = mutableListOf<String>()
                    for (sec in ordered) {
                        for (item in sec.items) {
                            val t = item.title.trim()
                            if (realTitle(t) && seen.add(t.lowercase())) out.add(t)
                        }
                    }
                    return out
                }
                val selected = selectedProvider()
                val selectedSections = selected?.let { prov ->
                    feedMem[prov.key]?.sections
                        ?: FeedCacheCodec.decode(
                            try { store.readFeedCache(prov.key) }
                            catch (e: Exception) { null },
                            prov.key,
                        )?.first
                }.orEmpty()
                val selectedTitles = titlesFrom(selectedSections)
                val seenGlobal = mutableSetOf<String>()
                val globalTitles = mutableListOf<String>()
                fun addTitles(list: List<String>) {
                    for (t in list) {
                        if (seenGlobal.add(t.lowercase())) globalTitles.add(t)
                    }
                }
                addTitles(selectedTitles)
                for ((key, feed) in feedMem) {
                    if (key == selected?.key) continue
                    addTitles(titlesFrom(feed.sections))
                    if (globalTitles.size >= 24) break
                }
                if (globalTitles.size < 12) {
                    val stored = synchronized(titles) { titles.values.toList() }
                    addTitles(stored.map { it.title.trim() }.filter { realTitle(it) })
                }
                val global = globalTitles.take(12)
                val scoped = selectedTitles.take(12).ifEmpty { global }
                if (global.isEmpty() && scoped.isEmpty()) return@launch
                _uiState.update {
                    it.copy(
                        search = if (global.isEmpty()) it.search
                            else it.search.copy(popular = global),
                        psearch = if (scoped.isEmpty()) it.psearch
                            else it.psearch.copy(popular = scoped),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Chips are decoration over real data; a failed
                // derivation keeps whatever was already shown.
            }
        }
    }

    /** Saved provider from the native store (`savedProvider` setting), via MainActivity.
     * (v2.1.74) An absent key is remembered in savedProviderKey and
     * restored by applyProviders when it returns; the fallback
     * first-provider selection here never persists anywhere. */
    fun applySavedProvider(key: String?, allowOverride: Boolean = false) {
        if (key.isNullOrBlank()) return
        savedProviderKey = key
        val state = _uiState.value
        if (state.providers.any { it.key == key } && state.selectedKey != key) {
            _uiState.update { it.copy(selectedKey = key) }
            onSelectedProviderChanged()
        }
    }

    /** Selected provider changed under Browse (Home tab tap
     * synced by MainActivity, saved-provider restore, or a
     * provider-list apply): provider-scoped work for the
     * PREVIOUS provider must not paint or keep competing.
     * psearch is cancelled and its results cleared (query
     * kept; re-entry re-runs it against the new provider),
     * the details prefetch batch and any armed/fired warm
     * for the old selection are cancelled. */
    private fun onSelectedProviderChanged() {
        psearchDebounceJob?.cancel()
        psearchJob?.cancel()
        psearchToken.incrementAndGet()
        detailsPrefetchJob?.cancel()
        feedRetryJob?.cancel()
        cancelPendingWarm()
        _uiState.update {
            it.copy(
                psearch = it.psearch.copy(
                    results = emptyList(),
                    loading = false,
                    status = null,
                    noResult = false,
                    popular = emptyList(),
                ),
            )
        }
        refreshPopularTitles()
    }

    fun selectedProvider(): HomeProvider? =
        _uiState.value.providers.firstOrNull { it.key == _uiState.value.selectedKey }

    // ---- feed (same algorithm as HomeViewModel) ----

    /** Loads the provider feed; returns parsed sections.
     * (v2.1.28 Fix 3) Stale-while-revalidate, same as Home (Fix 1):
     * a known feed paints INSTANTLY at any age and refreshes in the
     * background ([onRefreshed] repaints the caller when fresh
     * sections land; a failed refresh keeps the stale feed silently).
     * The old fresh-only cache held List/Search on a skeleton until
     * the network answered whenever the cache was over 5 minutes. */
    private suspend fun ensureFeed(
        provider: HomeProvider,
        onRefreshed: ((List<HomeSection>) -> Unit)? = null,
    ): List<HomeSection> {
        val profileKey = store.feedCacheProfileKey()
        var cached = feedMem[provider.key]
        if (cached == null) {
            // (v2.1.74) Disk feed (profile + provider key, shared
            // with Home): stale paints instantly, refresh behind.
            val disk = FeedCacheCodec.decode(
                try { store.readFeedCache(provider.key) } catch (e: Exception) { null },
                provider.key,
            )
            if (disk != null && disk.first.any { it.items.isNotEmpty() } &&
                profileKey == store.feedCacheProfileKey()
            ) {
                val diskFeed = CachedFeed(disk.first, disk.second)
                cached = synchronized(feedCacheLock) {
                    val existing = feedMem[provider.key]
                    if (existing == null || existing.at <= disk.second) {
                        feedMem[provider.key] = diskFeed
                        diskFeed
                    } else {
                        existing
                    }
                }
                registerItems(diskFeed.sections.flatMap { it.items })
            }
        }
        if (cached != null) {
            if (System.currentTimeMillis() - cached.at >= FEED_FRESH_MS) {
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        // (v2.4.7 buffering audit) Background
                        // refresh parks for the whole play.
                        while (TitleEnricher.playbackActive) delay(400L)
                        // Parked refresh whose profile changed
                        // must not fetch/cache the old profile.
                        if (profileKey != store.feedCacheProfileKey()) {
                            return@launch
                        }
                        // Background stale-refresh holds the
                        // feed token too (poster regression):
                        // title probes yield to section/poster
                        // traffic behind the stale paint.
                        val fresh = fetchFeedShared(provider, onRefreshed, foreground = true)
                        if (fresh.isNotEmpty()) onRefreshed?.invoke(fresh)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Silent over cache: the stale feed stays.
                    }
                }
            }
            return cached.sections
        }
        return fetchFeedShared(provider, onRefreshed)
    }

    /** (v2.4.7 buffering audit) Join a running fetch for the
     * same provider key instead of starting a duplicate fan-out. */
    private suspend fun fetchFeedShared(
        provider: HomeProvider,
        onRefreshed: ((List<HomeSection>) -> Unit)? = null,
        foreground: Boolean = true,
    ): List<HomeSection> {
        val deferred = synchronized(feedInFlight) {
            val existing = feedInFlight[provider.key]
            if (existing != null && existing.isActive) {
                existing
            } else {
                val gen = bumpFeedGen(provider.key)
                feedInFlightGen[provider.key] = gen
                val created = viewModelScope.async(Dispatchers.IO) {
                    fetchAndCacheFeed(provider, onRefreshed, foreground, gen)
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
        return deferred.await()
    }

    /** Memory + disk feed cache insert (empty never replaces
     * good). Gen/completeness/monotonic/profile guards mirror
     * Home: a superseded or partial or old-profile write must
     * never replace a newer complete feed. */
    private fun cacheFeed(
        key: String,
        sections: List<HomeSection>,
        atMs: Long,
        diskThrottleMs: Long = 0L,
        complete: Boolean = true,
        gen: Long? = null,
        profileKey: String = store.feedCacheProfileKey(),
    ): Boolean {
        if (sections.isEmpty() || sections.all { it.items.isEmpty() }) return false
        if (profileKey != store.feedCacheProfileKey()) return false
        val newItems = sections.sumOf { it.items.size }
        synchronized(feedCacheLock) {
            if (gen != null && gen != feedGen(key)) return false
            val existing = feedMem[key]
            if (existing != null) {
                val existingItems = existing.sections.sumOf { it.items.size }
                if (existing.at > atMs) return false
                if (!complete && existing.complete && existing.at >= atMs) return false
                if (!complete && newItems <= existingItems) return false
                if (complete && existing.complete && gen != null &&
                    existing.gen == gen && existingItems > newItems
                ) return false
            }
            feedMem[key] = CachedFeed(
                sections, atMs, complete, gen ?: feedGen(key),
            )
            // (v2.6.5) 32 -> 64 providers kept in memory (Home twin).
            while (feedMem.size > 64) {
                val oldest = feedMem.entries.minByOrNull { it.value.at }?.key ?: break
                if (oldest == key) break
                feedMem.remove(oldest)
            }
            val now = System.currentTimeMillis()
            val last = lastDiskWriteAt[key] ?: 0L
            if (diskThrottleMs > 0L && now - last < diskThrottleMs) return true
            lastDiskWriteAt[key] = now
        }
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
            }
        }
        return true
    }

    private suspend fun fetchAndCacheFeed(
        provider: HomeProvider,
        onRefreshed: ((List<HomeSection>) -> Unit)? = null,
        foreground: Boolean = true,
        gen: Long = feedGen(provider.key),
    ): List<HomeSection> {
        val profileKey = store.feedCacheProfileKey()
        // (v2.6.2) No whole-feed cap (see FEED_SECTION_BUDGET_MS);
        // enrichment parks for a FOREGROUND feed fetch only — a
        // background stale-refresh holds no token (plugin-auto
        // round), so visible names keep healing behind it.
        val feedToken = if (foreground) TitleEnricher.beginForegroundFeed() else 0L
        val sections = try {
            fetchFeed(provider, onRefreshed, gen, profileKey)
        } finally {
            if (feedToken != 0L) TitleEnricher.endForegroundFeed(feedToken)
        }
        if (sections.isNotEmpty()) {
            cacheFeed(
                provider.key, sections, System.currentTimeMillis(),
                gen = gen, profileKey = profileKey,
            )
            registerItems(sections.flatMap { it.items })
        }
        return sections
    }

    private suspend fun fetchFeed(
        provider: HomeProvider,
        onRefreshed: ((List<HomeSection>) -> Unit)? = null,
        gen: Long = feedGen(provider.key),
        profileKey: String = store.feedCacheProfileKey(),
    ): List<HomeSection> {
        // (v2.1.27 Fix 1) repoId rides along (the tab key is
        // "repoId|name") — same dead-rescue as Home's fetchFeed: without
        // it the engine's on-demand stored-.cs3 load never runs.
        val params = JSONObject().put("providerName", provider.name).put("repoId", provider.repoId)
        val listData = try {
            callData("homeFeedSections", params)
        } catch (e: CancellationException) {
            // (v2.1.24 B3) Cancellation is not a missing-sections signal:
            // rethrow it like Home's fetchFeed does, instead of swallowing
            // it and starting a fresh homeFeed call for a cancelled job.
            throw e
        } catch (e: Exception) {
            null
        }
        val sectionCount = listData?.optInt("sectionCount", 0) ?: 0
        if (listData == null || sectionCount <= 1) {
            return parseFeedSections(
                callData("homeFeed", JSONObject().put("providerName", provider.name).put("repoId", provider.repoId).put("page", 1)),
                provider,
            )
        }
        val sequential = listData.optBoolean("sequential", false)
        val delayMs = listData.optLong("sequentialDelayMs", 0L)
        // (v2.1.34) A section response can carry SEVERAL lists
        // (categories); the old single-value map kept only the
        // last list per index and silently dropped the rest.
        val byIndex = mutableMapOf<Int, List<HomeSection>>()
        // (v2.6.1) Legit-empty (no_content) sections: provider
        // answered successfully with zero items — not retried as
        // errors when other sections landed (Home twin).
        val legitEmpty = mutableSetOf<Int>()
        if (sequential) {
            for (i in 0 until sectionCount) {
                if (i > 0 && delayMs > 0) delay(delayMs)
                try {
                    val data = callData(
                        "homeFeedSection",
                        JSONObject().put("providerName", provider.name).put("repoId", provider.repoId).put("page", 1).put("sectionIndex", i),
                    )
                    byIndex[i] = parseFeedSections(data, provider)
                } catch (e: TimeoutCancellationException) {
                    // (v2.6.2) Section timeout = missing section.
                    if (!currentCoroutineContext().isActive) throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if ((e as? EngineError)?.code == "no_content") {
                        synchronized(legitEmpty) { legitEmpty.add(i) }
                    }
                }
            }
        } else {
            coroutineScope {
                val sem = FeedSectionGate.semaphore // (v2.4.7) one global section budget, Home + Browse
                // (v2.9.1 speed) Hero/first rails launch first
                // (Home twin, FeedLaunchOrder); merge/display
                // stays canonical index order via byIndex and
                // the sequential path above is untouched.
                val jobs = FeedLaunchOrder.launchOrder(
                    FeedLaunchOrder.namesByIndex(listData),
                    0,
                    sectionCount,
                ).map { i ->
                    async {
                        sem.withPermit {
                            try {
                                val data = callData(
                                    "homeFeedSection",
                                    JSONObject().put("providerName", provider.name).put("repoId", provider.repoId).put("page", 1)
                                        .put("sectionIndex", i),
                                )
                                val secs = parseFeedSections(data, provider)
                                // (v2.1.74) Cache partial sections as
                                // they land (stale timestamp), so a
                                // cancelled/slow load still leaves a
                                // paintable feed for List/Similar.
                                // (v2.6.5 perf) Snapshot under the
                                // lock; arrived/cache work outside
                                // it, disk write throttled. The
                                // fuller-cache guard below keeps a
                                // smaller late snapshot from
                                // replacing a larger cached partial.
                                val snapshot = synchronized(byIndex) {
                                    byIndex[i] = secs
                                    HashMap(byIndex)
                                }
                                val arrived = (0 until sectionCount)
                                    .flatMap { snapshot[it] ?: emptyList() }
                                cacheFeed(
                                    provider.key, arrived,
                                    System.currentTimeMillis() - FEED_FRESH_MS,
                                    diskThrottleMs = 2_000L,
                                    complete = false, gen = gen,
                                    profileKey = profileKey,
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
                }
                for (job in jobs) {
                    val (i, secs) = job.await()
                    byIndex[i] = secs
                }
            }
        }
        // (v2.1.74) One retry for failed/empty sections, in the
        // BACKGROUND (Home twin): first pass completes the feed,
        // the retry merges into cache and repaints via onRefreshed
        // when it lands. Inline only when every section failed —
        // then there is no feed to complete without it.
        val allMissing = (0 until sectionCount).filter { i ->
            byIndex[i].isNullOrEmpty() || byIndex[i]!!.all { it.items.isEmpty() }
        }
        // (v2.6.1) Exclude legit-empty from the retry unless the
        // whole feed is missing (then it is the foreground hope).
        val missing = if (allMissing.size < sectionCount) {
            allMissing.filter { it !in legitEmpty }
        } else {
            allMissing
        }
        suspend fun retrySections(
            target: MutableMap<Int, List<HomeSection>>,
        ) {
            suspend fun retrySection(i: Int) {
                try {
                    val data = callData(
                        "homeFeedSection",
                        JSONObject().put("providerName", provider.name)
                            .put("repoId", provider.repoId).put("page", 1)
                            .put("sectionIndex", i),
                    )
                    val secs = parseFeedSections(data, provider)
                    if (secs.any { it.items.isNotEmpty() }) {
                        synchronized(target) { target[i] = secs }
                    }
                } catch (e: TimeoutCancellationException) {
                    // (v2.6.2) Retry timeout: absent, never fatal.
                    if (!currentCoroutineContext().isActive) throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Still failing: absent this load, next
                    // refresh retries. Never kills the feed.
                }
            }
            if (sequential) {
                for (i in missing) {
                    if (delayMs > 0) delay(delayMs)
                    retrySection(i)
                }
            } else if (missing.isNotEmpty()) {
                coroutineScope {
                    val sem = FeedSectionGate.semaphore
                    missing.map { i ->
                        async { sem.withPermit { retrySection(i) } }
                    }.forEach { it.await() }
                }
            }
        }
        if (missing.isNotEmpty() && missing.size < sectionCount) {
            val snapshot = HashMap(byIndex)
            feedRetryJob?.cancel()
            feedRetryJob = viewModelScope.launch(Dispatchers.IO) {
                // (v2.3.7 buffering audit) Same as Home: park
                // for the whole play, never wake mid-video.
                var parkedMs = 0L
                while (TitleEnricher.isForegroundBusy() &&
                    (TitleEnricher.playbackActive || parkedMs < 60_000L)
                ) {
                    delay(400L)
                    parkedMs += 400L
                }
                // Retry-before-fetch guard (mirrors Home): a
                // superseded load / changed profile fetches
                // nothing.
                if (feedGen(provider.key) != gen) return@launch
                if (profileKey != store.feedCacheProfileKey()) return@launch
                // Background missing-section retry must not park
                // visible title healing (mirrors Home).
                retrySections(snapshot)
                val merged = (0 until sectionCount)
                    .flatMap { snapshot[it] ?: emptyList() }
                if (merged.any { it.items.isNotEmpty() } &&
                    feedGen(provider.key) == gen &&
                    profileKey == store.feedCacheProfileKey()
                ) {
                    cacheFeed(
                        provider.key, merged, System.currentTimeMillis(),
                        gen = gen, profileKey = profileKey,
                    )
                    registerItems(merged.flatMap { it.items })
                    onRefreshed?.invoke(merged)
                }
            }
        } else if (missing.isNotEmpty()) {
            retrySections(byIndex)
        }
        return (0 until sectionCount).flatMap { byIndex[it] ?: emptyList() }
    }

    private fun parseFeedSections(data: JSONObject, provider: HomeProvider): List<HomeSection> {
        val arr = data.optJSONArray("sections") ?: return emptyList()
        val out = mutableListOf<HomeSection>()
        // Exact rail identity (Home twin): occurrence among
        // lists sharing raw index + name in this reply.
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

    /** (v2.1.75) Icon identity from the live ON-provider registry
     * ("" pair when unknown). (Step1 H1) Repo-scoped: the item's
     * own provider row is the identity, and a same-named row in
     * another repo must never supply its icon/plugin. Exact
     * api-name row in the same repo first (collapsed plugin ->
     * its inner), then the provider row itself, then a unique
     * same-repo plugin match. Blank repo (legacy/synthetic):
     * name-only only when unique. */
    private fun registryIcon(provider: HomeProvider, apiName: String): Pair<String, String> {
        val all = _uiState.value.providers
        val pool = if (provider.repoId.isNotBlank()) {
            all.filter { it.repoId == provider.repoId }
        } else {
            all
        }
        fun uniqueOrNull(rows: List<HomeProvider>): HomeProvider? =
            if (provider.repoId.isNotBlank()) rows.firstOrNull()
            else rows.singleOrNull()
        val p = uniqueOrNull(pool.filter { it.name == apiName })
            ?: uniqueOrNull(pool.filter { it.name == provider.name })
            ?: pool.filter {
                it.pluginName.isNotBlank() &&
                    (it.pluginName == provider.name || it.pluginName == apiName)
            }.singleOrNull()
            ?: return "" to ""
        return p.iconUrl to p.pluginName
    }

    fun parseItem(o: JSONObject?, provider: HomeProvider): HomeItem? {
        if (o == null) return null
        val url = o.str("url", "")
        val apiName = o.str("apiName", provider.name)
        val id = o.str("id", "").ifBlank { "$apiName|$url" }
        val rawType = if (o.isNull("type")) "" else o.str("type", "")
        // (v2.1.34) Alternate-name fallback: a real name carried in
        // name/originalTitle/engName/otherName is used at parse
        // instead of waiting for a per-card details load; literal
        // "null" reads as blank so healing/enrichment can fill it.
        val title = listOf("title", "name", "originalTitle", "engName", "otherName")
            .firstNotNullOfOrNull { cleanNull(o.str(it, "")).trim().takeIf { t -> t.isNotBlank() } }
            ?: ""
        // (v2.6.5 perf) Registry identity resolved ONCE: the old
        // shape ran the linear registry scan twice per card
        // (icon + plugin) whenever either field was blank.
        val stampedIcon = cleanNull(o.str("providerIconUrl", ""))
            .ifBlank { provider.iconUrl }
        val stampedPlugin = cleanNull(o.str("providerPluginName", ""))
            .ifBlank { provider.pluginName }
        val registry = if (stampedIcon.isBlank() || stampedPlugin.isBlank()) {
            registryIcon(provider, apiName)
        } else {
            "" to ""
        }
        val item = HomeItem(
            id = id,
            title = title,
            type = mapBrowseType(rawType),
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
            // (v2.1.75) Real icon identity on every parsed item:
            // engine stamp (search/library/downloads) first, then
            // the provider row, then the live registry by name —
            // a synthetic provider (search fallback) has no icon.
            providerIconUrl = stampedIcon.ifBlank { registry.first },
            providerPluginName = stampedPlugin.ifBlank { registry.second },
            backgroundPoster = if (o.isNull("backgroundPoster")) "" else cleanNull(o.str("backgroundPoster", "")),
        )
        return applyHealed(item)
    }

    // ---- healed titles (Q4(i): bridged localStorage store) ----

    private fun loadHealedIfNeeded() {
        // (v2.1.30) Only latch once the bridge is actually wired: the
        // old shape set healedLoaded=true before checking the bridge,
        // so a first applyHealed before MainActivity wired it disabled
        // store healing for the whole ViewModel lifetime. Returning
        // before the attempt stamp keeps that property.
        val bridge = healedBridge ?: return
        val now = System.currentTimeMillis()
        // (v2.6.5 perf) Lock-free fast path (Home twin):
        // applyHealed calls this per card; the synchronized
        // block re-checks, so one read still launches at most.
        if (healedLoadAttemptAtMs != 0L &&
            now - healedLoadAttemptAtMs < 30_000L
        ) return
        synchronized(healedLoadLock) {
            if (healedLoadInFlight) return
            // First load always; after that re-read only when stale
            // (>30 s) so Home's heals become visible here.
            if (healedLoadAttemptAtMs != 0L &&
                now - healedLoadAttemptAtMs < 30_000L
            ) return
            healedLoadInFlight = true
            healedLoadAttemptAtMs = now
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val all = bridge.readAll()
                if (all == null) {
                    // Failed read: healedLoaded unchanged, retry
                    // bounded by the 30 s attempt throttle.
                    return@launch
                }
                val keys = all.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = all.optJSONObject(k) ?: continue
                    // A stored literal "Untitled" is not a heal.
                    if (cleanNull(v.str("t", "")).isBlank() &&
                        v.str("s", "").isBlank() && v.str("ty", "").isBlank() &&
                        cleanNull(v.str("p", "")).isBlank() &&
                        cleanNull(v.str("b", "")).isBlank()
                    ) continue
                    val entry = HealedEntry(
                        cleanNull(v.str("t", "")),
                        v.str("s", ""),
                        v.str("ty", ""),
                        v.optLong("at", 0),
                        cleanNull(v.str("p", "")),
                        cleanNull(v.str("b", "")),
                    )
                    // Merge (same store format): never clobber a
                    // fresher in-memory heal with an older row.
                    val prev = healed[k]
                    if (prev == null || entry.at >= prev.at) healed[k] = entry
                }
                healedLoaded = true
                if (healed.size > HEALED_MAX) {
                    healed.entries.sortedBy { it.value.at }.take(healed.size - HEALED_MAX)
                        .forEach { healed.remove(it.key) }
                }
                // (v2.1.38) Store landed after first paint (cold
                // start): re-heal what is on screen and queue the
                // rest — Browse never did this, so cards painted
                // before the store loaded sat on "Untitled" until
                // a details fetch happened to succeed. Home parity.
                // Same on stale re-reads: new heals paint at once.
                healStateFromStore()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Failed read retries after the 30 s throttle.
            } finally {
                healedLoadInFlight = false
            }
        }
    }

    /** Re-apply store titles to every painted Browse surface, then
     * queue whatever is still blank for enrichment. */
    private fun healStateFromStore() {
        val s = _uiState.value
        // (v2.6.5 perf) Reference-preserving heal + reuse: the
        // old shape healed every list TWICE (once for the
        // enrichment candidates, again inside update) and
        // re-ranked both search grids on every 30 s store
        // re-read even when nothing on screen healed. A list
        // that is still the same object reuses its precomputed
        // heal; a changed list re-heals from current state.
        fun healList(list: List<HomeItem>): List<HomeItem> {
            var changed = false
            val out = list.map { item ->
                val healedItem = applyHealed(item)
                if (healedItem !== item) changed = true
                healedItem
            }
            return if (changed) out else list
        }
        val search = healList(s.search.results)
        val psearch = healList(s.psearch.results)
        val listItems = s.list?.let { healList(it.items) }
        val recs = s.details?.let { healList(it.recommendations) }
        _uiState.update { cur ->
            val healedSearch = if (cur.search.results === s.search.results) {
                search
            } else {
                healList(cur.search.results)
            }
            val healedPsearch = if (cur.psearch.results === s.psearch.results) {
                psearch
            } else {
                healList(cur.psearch.results)
            }
            cur.copy(
                // (v2.1.76) Healed titles re-rank (exact first).
                search = cur.search.copy(
                    results = if (healedSearch === cur.search.results) {
                        cur.search.results
                    } else {
                        rerankSearchResults(cur.search, healedSearch, false)
                    },
                ),
                psearch = cur.psearch.copy(
                    results = if (healedPsearch === cur.psearch.results) {
                        cur.psearch.results
                    } else {
                        rerankSearchResults(cur.psearch, healedPsearch, true)
                    },
                ),
                list = cur.list?.copy(
                    items = if (cur.list.items === s.list?.items && listItems != null) {
                        listItems
                    } else {
                        healList(cur.list.items)
                    },
                ),
                details = cur.details?.copy(
                    item = applyHealed(cur.details.item),
                    recommendations = if (
                        cur.details.recommendations === s.details?.recommendations &&
                        recs != null
                    ) {
                        recs
                    } else {
                        healList(cur.details.recommendations)
                    },
                ),
                library = cur.library.copy(
                    entries = cur.library.entries.map { e ->
                        if (e.title.isBlank() || e.poster.isBlank()) {
                            val h = healed["${e.providerName}|${e.url}"]
                            if (h != null) e.copy(
                                title = if (e.title.isBlank() && h.title.isNotBlank()) h.title else e.title,
                                poster = if (e.poster.isBlank() && h.poster.isNotBlank()) h.poster else e.poster,
                            ) else e
                        } else e
                    },
                    history = cur.library.history.map { e ->
                        if (e.title.isBlank() || e.poster.isBlank()) {
                            val h = healed["${e.providerName}|${e.url}"]
                            if (h != null) e.copy(
                                title = if (e.title.isBlank() && h.title.isNotBlank()) h.title else e.title,
                                poster = if (e.poster.isBlank() && h.poster.isNotBlank()) h.poster else e.poster,
                            ) else e
                        } else e
                    },
                ),
            )
        }
        scheduleTitleEnrichment(
            search + psearch + (listItems ?: emptyList()) + (recs ?: emptyList()) +
                listOfNotNull(s.details?.item),
        )
    }

    /** Fills a blank title/synopsis from the healed store; applies a persisted type correction.
     * (v2.1.75) Also cross-heals from a real title already known
     * for the same url+provider (title store / details cache):
     * one surface often knows the title another surface's copy
     * lacks, and that copy sat on "Untitled" until a full
     * details enrichment round-trip. Real known values only. */
    fun applyHealed(item: HomeItem): HomeItem {
        if ((item.title.isBlank() || item.poster.isBlank()) && item.url.isNotBlank()) {
            val known = synchronized(titles) {
                titles.values.firstOrNull {
                    (it.title.isNotBlank() || it.poster.isNotBlank()) && it.url == item.url &&
                        (it.providerName == item.providerName ||
                            it.apiName == item.providerName ||
                            it.providerName == item.apiName)
                }
            } ?: detailsCache.values.firstOrNull {
                (it.item.title.isNotBlank() || it.item.poster.isNotBlank()) &&
                    it.item.url == item.url &&
                    (it.item.providerName == item.providerName ||
                        it.item.apiName == item.providerName)
            }?.item
            if (known != null) {
                val filled = mergeHeal(item, known)
                if (filled.title != item.title || filled.poster != item.poster) {
                    return applyHealed(filled)
                }
            }
        }
        loadHealedIfNeeded()
        // (v2.1.30) Check the apiName key too: the same item can be
        // healed under either name depending on the surface.
        val h = healed["${item.providerName}|${item.url}"]
            ?: if (item.apiName.isNotBlank() && item.apiName != item.providerName) {
                healed["${item.apiName}|${item.url}"]
            } else {
                null
            }
            ?: return item
        var out = item
        if (out.title.isBlank() && h.title.isNotBlank()) out = out.copy(title = h.title)
        if (out.poster.isBlank() && h.poster.isNotBlank()) out = out.copy(poster = h.poster)
        if (out.backgroundPoster.isBlank() && h.backdrop.isNotBlank()) out = out.copy(backgroundPoster = h.backdrop)
        if (h.type.isNotBlank() && (h.type == "series" || h.type == "movie")) out = out.copy(type = h.type)
        return out
    }

    fun healedSyn(item: HomeItem): String {
        // (details speed) Same apiName cross-check applyHealed
        // does: a synopsis healed under the apiName key was
        // missed here, so the instant paint had no synopsis
        // even though the store held the real one.
        loadHealedIfNeeded()
        val h = healed["${item.providerName}|${item.url}"]
            ?: if (item.apiName.isNotBlank() && item.apiName != item.providerName) {
                healed["${item.apiName}|${item.url}"]
            } else {
                null
            }
            ?: return ""
        return h.syn
    }

    /** Persists a heal (never stores a blank over a real value — the JS merge enforces it too). */
    fun saveHealed(item: HomeItem, syn: String = "", type: String = "") {
        val key = "${item.providerName}|${item.url}"
        val prev = healed[key]
        val title = item.title.ifBlank { prev?.title ?: "" }
        val newSyn = syn.ifBlank { prev?.syn ?: "" }
        val newType = type.ifBlank { prev?.type ?: "" }
        val poster = item.poster.ifBlank { prev?.poster ?: "" }
        val backdrop = item.backgroundPoster.ifBlank { prev?.backdrop ?: "" }
        if (title.isBlank() && newSyn.isBlank() && newType.isBlank() &&
            poster.isBlank() && backdrop.isBlank()
        ) return
        if (prev != null && prev.title == title && prev.syn == newSyn &&
            prev.type == newType && prev.poster == poster &&
            prev.backdrop == backdrop
        ) return
        healed[key] = HealedEntry(title, newSyn, newType, System.currentTimeMillis(), poster, backdrop)
        if (healed.size > HEALED_MAX) {
            healed.entries.sortedBy { it.value.at }.take(healed.size - HEALED_MAX)
                .forEach { healed.remove(it.key) }
        }
        try {
            healedBridge?.write(item.providerName, item.url, title, newSyn, newType, poster, backdrop)
        } catch (e: Exception) {
        }
    }

    /**
     * (v2.1.30) Queue every blank card for enrichment (shared queue,
     * see TitleEnrichment.kt): one cheap `details` call per blank,
     * global concurrency 4 shared with Home, failures retried with
     * backoff, no per-pass cap.
     * The real title is saved to the healed store and applied to
     * every Browse surface showing the item. A card whose provider
     * genuinely supplies no name stays blank ("Untitled" is then
     * honest) — never invented.
     */
    /** (CNC audit) Actually-visible Browse cards promote to
     * the queue front on scroll, like Home rails. */
    fun prioritizeVisibleTitles(items: List<HomeItem>) {
        if (items.isEmpty()) return
        titleEnricher.promoteVisible(items)
    }

    private fun scheduleTitleEnrichment(candidates: List<HomeItem>) {
        // Enqueue re-read trigger (stale >30 s): pull in heals the
        // other VM wrote before probing blanks. Async — fetchHeal
        // re-checks the store at attempt time, and the re-read's
        // healStateFromStore repaints what it healed.
        loadHealedIfNeeded()
        // (plugin-auto round) Priority = bounded first
        // screenful only. The old first-24 priority stole the
        // visible lane from Home's on-screen cards whenever a
        // Browse list/search derived in the background.
        val priority = candidates.filter { it.title.isBlank() }.take(48)
        // (v2.9.5) Whole-list bulk titles first (see Home).
        val bulkTargets = candidates
            .filter { CncTitleResolver.isCheapTitleCard(it) }
            .distinctBy { it.id }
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
                }
            }
        }
        titleEnricher.enqueue(candidates, priorityItems = priority)
        // (v2.8.9) Browse promotion: first-screen blanks jump
        // the queue front like Home's viewport cards instead
        // of waiting behind Home's whole feed queue.
        if (priority.isNotEmpty()) titleEnricher.promoteVisible(priority)
    }

    /**
     * (v2.1.34) Same item, possibly under a different id form: the
     * feed id is "apiName|url", a search/recommendation/library copy
     * can carry "providerName|url" (or the reverse), so id-only
     * matching left those copies "Untitled" after a heal. Match by
     * id, or by url + provider/api name cross-match. Url alone
     * never matches: the same url string from two providers is two
     * titles.
     */
    private fun sameItem(a: HomeItem, b: HomeItem): Boolean {
        // (Step1 S9) Repo identity first: the same id/url/name
        // in two repos is two titles (Blast "Netflix" vs CNC
        // inner "Netflix"), never one heal/cache entry.
        if (a.repoId.isNotBlank() && b.repoId.isNotBlank() &&
            a.repoId != b.repoId
        ) return false
        val aNames = listOf(a.providerName, a.apiName).filter { it.isNotBlank() }
        val bNames = listOf(b.providerName, b.apiName).filter { it.isNotBlank() }
        val nameOverlap = aNames.any { it in bNames }
        if (a.id.isNotBlank() && a.id == b.id) {
            // Id alone is not identity (numeric/url ids collide
            // across providers): names must overlap, or one
            // side must carry no name to contradict it.
            return nameOverlap || aNames.isEmpty() || bNames.isEmpty()
        }
        if (a.url.isBlank() || a.url != b.url) return false
        return nameOverlap
    }

    /** Replace one item's title on every Browse surface that shows it. */
    private fun applyTitleToState(item: HomeItem) {
        synchronized(titles) {
            // (v2.1.34) Every id form of the item in the title
            // store, not only titles[item.id].
            for ((k, cur) in titles.entries.toList()) {
                if ((cur.title.isBlank() || cur.poster.isBlank()) && sameItem(cur, item)) {
                    titles[k] = mergeHeal(cur, item)
                }
            }
        }
        for ((k, v) in detailsCache) {
            val healedItem = if (sameItem(v.item, item) &&
                (v.item.title.isBlank() || v.item.poster.isBlank())
            ) {
                mergeHeal(v.item, item)
            } else {
                v.item
            }
            // (v2.1.38 perf) Reference-preserving, as in Home: an
            // unchanged recommendations list stays the same object
            // instead of a fresh equal copy per heal.
            val healedRecs = if (v.recommendations.none {
                    sameItem(it, item) && (it.title.isBlank() || it.poster.isBlank())
                }
            ) {
                v.recommendations
            } else {
                v.recommendations.map {
                    if (sameItem(it, item)) mergeHeal(it, item) else it
                }
            }
            if (healedItem !== v.item || healedRecs !== v.recommendations) {
                detailsCache[k] = v.copy(item = healedItem, recommendations = healedRecs)
            }
        }
        _uiState.update { s ->
            fun healList(list: List<HomeItem>): List<HomeItem> {
                if (list.none {
                        sameItem(it, item) &&
                            ((it.title.isBlank() && item.title.isNotBlank()) ||
                                (it.poster.isBlank() && item.poster.isNotBlank()))
                    }
                ) return list
                return list.map { if (sameItem(it, item)) mergeHeal(it, item) else it }
            }
            // Library/history rows carry only providerName, which
            // may hold either name form of the healed item.
            fun providerMatches(providerName: String) =
                providerName.isNotBlank() &&
                    (providerName == item.providerName || providerName == item.apiName)
            val det = s.details
            // (v2.6.5 perf) Re-rank only a grid this heal actually
            // changed (healList is reference-preserving): every
            // heal used to re-sort BOTH search grids even when
            // the healed card was on neither.
            val healedSearch = healList(s.search.results)
            val healedPsearch = healList(s.psearch.results)
            s.copy(
                // (v2.1.76) Healed titles re-rank (exact first).
                search = s.search.copy(
                    results = if (healedSearch === s.search.results) {
                        s.search.results
                    } else {
                        rerankSearchResults(s.search, healedSearch, false)
                    },
                ),
                psearch = s.psearch.copy(
                    results = if (healedPsearch === s.psearch.results) {
                        s.psearch.results
                    } else {
                        rerankSearchResults(s.psearch, healedPsearch, true)
                    },
                ),
                list = s.list?.let { it.copy(items = healList(it.items)) },
                details = det?.copy(
                    item = if (sameItem(det.item, item)) {
                        mergeHeal(det.item, item)
                    } else {
                        det.item
                    },
                    recommendations = healList(det.recommendations),
                ),
                library = s.library.copy(
                    entries = if (s.library.entries.none {
                            (it.title.isBlank() || it.poster.isBlank()) &&
                                it.url.isNotBlank() && it.url == item.url &&
                                providerMatches(it.providerName)
                        }
                    ) {
                        s.library.entries
                    } else {
                        s.library.entries.map {
                            if (it.url.isNotBlank() && it.url == item.url &&
                                providerMatches(it.providerName)
                            ) {
                                it.copy(
                                    title = if (it.title.isBlank() && item.title.isNotBlank()) item.title else it.title,
                                    poster = if (it.poster.isBlank() && item.poster.isNotBlank()) item.poster else it.poster,
                                )
                            } else {
                                it
                            }
                        }
                    },
                    history = if (s.library.history.none {
                            (it.title.isBlank() || it.poster.isBlank()) &&
                                it.url.isNotBlank() && it.url == item.url &&
                                providerMatches(it.providerName)
                        }
                    ) {
                        s.library.history
                    } else {
                        s.library.history.map {
                            if (it.url.isNotBlank() && it.url == item.url &&
                                providerMatches(it.providerName)
                            ) {
                                it.copy(
                                    title = if (it.title.isBlank() && item.title.isNotBlank()) item.title else it.title,
                                    poster = if (it.poster.isBlank() && item.poster.isNotBlank()) item.poster else it.poster,
                                )
                            } else {
                                it
                            }
                        }
                    },
                ),
            )
        }
    }

    // ---- title store ----

    private fun registerItems(items: List<HomeItem>) {
        // (v2.1.24 B7) Iterate and evict under the map lock: the map is a
        // synchronized LinkedHashMap, and iteration is only safe inside
        // synchronized(titles).
        synchronized(titles) {
            for (item in items) {
                if (item.id.isBlank()) continue
                val healedItem = applyHealed(item)
                titles[healedItem.id] = healedItem
                if (titles.size > TITLES_MAX) {
                    val oldest = titles.keys.firstOrNull { it != _uiState.value.details?.item?.id }
                    if (oldest != null) titles.remove(oldest)
                }
            }
        }
    }

    private fun localTitlesFor(providerKey: String?): List<HomeItem> {
        val provider = _uiState.value.providers.firstOrNull { it.key == providerKey }
        // (v2.1.24 B7) Filter under the map lock (see registerItems).
        return synchronized(titles) {
            titles.values.filter { provider == null || it.providerName == provider.name }
        }
    }

    // ---- navigation (hand-rolled back stack, max 50, clean pop) ----

    val currentDestination: BrowseDestination?
        get() = _uiState.value.backStack.lastOrNull()

    fun navigateTo(dest: BrowseDestination) {
        // (v2.1.29 Bug 16) Same-destination guard: a double-tap must
        // not stack a duplicate (nor re-enter/reload the same page).
        if (_uiState.value.backStack.lastOrNull() == dest) return
        // Leaving Details (or switching title) cancels its warm.
        val leaving = _uiState.value.backStack.lastOrNull()
        if (leaving is BrowseDestination.Details &&
            (dest !is BrowseDestination.Details || dest.item.id != leaving.item.id)
        ) {
            cancelPendingWarm()
        }
        _uiState.update { state ->
            val stack = (state.backStack + dest).takeLast(MAX_BACK_STACK)
            state.copy(backStack = stack)
        }
        onDestinationEntered(dest)
    }

    /** (v2.1.29 Bug 16) Dock / cross-link root-switch: pop back to
     * the destination if it is already in the stack (preserving its
     * state, e.g. the search query), otherwise reset to it as root.
     * Back from a dock root goes Home — it never unwinds dock
     * history (Search->Library->Search->Library...). */
    fun switchRoot(dest: BrowseDestination) {
        if (dest !is BrowseDestination.Details) {
            detailsGateJob?.cancel()
            cancelPendingWarm()
        }
        val stack = _uiState.value.backStack
        if (stack.lastOrNull() == dest) return
        val idx = stack.lastIndexOf(dest)
        if (idx >= 0) {
            _uiState.update { it.copy(backStack = it.backStack.take(idx + 1)) }
            onDestinationEntered(dest)
        } else {
            navigateAsRoot(dest)
        }
    }

    /**
     * (v2.1.26 Fix 8) Cross-module entry: opening a Browse destination
     * from Home (or another module) RESETS the stack to just that
     * destination. navigateTo() appends, so a stale destination left
     * from an earlier visit (e.g. Search from the dock) stayed under
     * the new page and Back popped to it instead of Home. Within-Browse
     * pushes (Search/Library/List/Details -> Details) still use
     * navigateTo() so Back returns to the real parent.
     */
    fun navigateAsRoot(dest: BrowseDestination) {
        if (dest !is BrowseDestination.Details) cancelPendingWarm()
        _uiState.update { it.copy(backStack = listOf(dest)) }
        onDestinationEntered(dest)
    }

    private fun onDestinationEntered(dest: BrowseDestination) {
        refreshDisplaySettings()
        // (v2.1.29 Bug 13) Library membership must be fresh on
        // Details/Search/List entry — the Plan-to-Watch button and
        // long-press menus read library.entries, which previously
        // only loaded on the Library page itself (stale button lied).
        when (dest) {
            is BrowseDestination.Search -> {
                loadProvidersLocal(); loadProviders(); ensureLocalTitles()
                loadLibrary(); refreshSearchHistory()
            }
            is BrowseDestination.ProviderSearch -> {
                loadProvidersLocal(); loadProviders(); ensureLocalTitles()
                loadLibrary(); refreshSearchHistory()
                // Provider changed while away cleared the old
                // provider's results (query kept): re-run it
                // against the CURRENT provider.
                val ps = _uiState.value.psearch
                if (ps.query.isNotBlank() && ps.results.isEmpty() && !ps.loading) {
                    runSearch(ps.query, providerScope = true)
                }
            }
            is BrowseDestination.Details -> { openDetailsData(dest.item); loadLibrary() }
            is BrowseDestination.List -> { loadLibrary(); openListData(dest) }
            is BrowseDestination.Library -> loadLibrary()
        }
    }

    /** (v2.9.5) Player exit restores the exact stack captured when
     * playback started, without re-entering/reloading its top page.
     * This prevents a stale Search root that changed underneath the
     * player from becoming the Back destination. */
    fun restorePlayerReturnStack(stack: List<BrowseDestination>) {
        if (stack.isEmpty() || _uiState.value.backStack == stack) return
        _uiState.update { it.copy(backStack = stack.takeLast(MAX_BACK_STACK)) }
    }

    /** Pops one step; returns false when already at the root (caller exits). */
    fun popBack(): Boolean {
        val stack = _uiState.value.backStack
        if (stack.size <= 1) return false
        _uiState.update { it.copy(backStack = it.backStack.dropLast(1)) }
        val now = _uiState.value.backStack.lastOrNull()
        if (now !is BrowseDestination.Details) {
            detailsGateJob?.cancel()
            cancelPendingWarm()
            revealedDetailsId = null
        }
        if (now is BrowseDestination.Details) {
            // (v2.1.29 Bug 12) Cache miss (evicted / process-death
            // restore) must RELOAD this title — the old shape kept
            // showing the popped title's details under this page.
            // A stale (>10 min) cached copy is not repainted
            // either (owner order): openDetailsData paints the
            // known card data instantly and fetches fresh.
            val cachedEntry = cachedDetailsFor(now.item)
            val cached = cachedEntry?.second?.takeIf {
                now.item.url.isBlank() ||
                    System.currentTimeMillis() -
                    (detailsCacheAt[cachedEntry.first] ?: 0L) < 10 * 60_000L
            }
            if (cached != null) {
                _uiState.update { s -> s.copy(details = cached) }
            } else {
                openDetailsData(now.item)
            }
            loadLibrary()
        }
        if (now is BrowseDestination.Library) loadLibrary()
        if (now is BrowseDestination.Search || now is BrowseDestination.ProviderSearch) {
            loadLibrary(); refreshSearchHistory()
        }
        if (now is BrowseDestination.List) loadLibrary()
        return true
    }

    /** Restores a saved stack (process death); re-opens the top destination's data. */
    fun restoreStack(stack: List<BrowseDestination>) {
        if (stack.isEmpty()) return
        _uiState.update { it.copy(backStack = stack.takeLast(MAX_BACK_STACK)) }
        when (val top = stack.last()) {
            is BrowseDestination.Search -> { ensureLocalTitles(); loadLibrary(); refreshSearchHistory() }
            is BrowseDestination.ProviderSearch -> { ensureLocalTitles(); loadLibrary(); refreshSearchHistory() }
            is BrowseDestination.Details -> { openDetailsData(top.item); loadLibrary() }
            is BrowseDestination.List -> { loadLibrary(); openListData(top) }
            is BrowseDestination.Library -> loadLibrary()
        }
    }

    fun showToast(msg: String) {
        _uiState.update { it.copy(toast = msg) }
    }

    fun consumeToast() {
        _uiState.update { it.copy(toast = null) }
    }

    fun goHome() = onNavigate(BrowseNav.Go("home"))
    fun goSettings() = onNavigate(BrowseNav.Go("settings"))
    fun goDownloads() = onNavigate(BrowseNav.Go("downloads"))

    /**
     * (v2.1.44 profile isolation) Profile switched: Browse had NO
     * switch handling (Home did), so the previous profile's
     * in-memory title pool, feeds, details/filter caches, search
     * results, provider list, library and progress all survived
     * in this ViewModel — global search merged the local pool
     * from BOTH profiles and the filter scan walked the stale
     * provider list (owner: two profiles, different repos, search
     * searched both). Clear everything profile-scoped, cancel
     * in-flight profile work, bump every token so a late reply
     * from the old profile can never paint, then reload from the
     * new profile's live state. Downloads are device-level and
     * deliberately untouched.
     */
    fun onProfileSwitched() {
        titleEnricher.clearPending()
        searchDebounceJob?.cancel()
        psearchDebounceJob?.cancel()
        searchJob?.cancel()
        psearchJob?.cancel()
        searchFilterJob?.cancel()
        detailsJob?.cancel()
        cancelPendingWarm()
        revealedDetailsId = null
        detailsPrefetchJob?.cancel()
        feedRetryJob?.cancel()
        feedInFlight.values.forEach { it.cancel() }
        feedInFlight.clear()
        feedInFlightGen.clear()
        feedKeyGen.values.forEach { it.incrementAndGet() }
        detailsInFlight.values.forEach { it.cancel() }
        detailsInFlight.clear()
        detailsGateJob?.cancel()
        listJob?.cancel()
        feedJob?.cancel()
        providerJob?.cancel()
        libraryJob?.cancel()
        searchToken.incrementAndGet()
        psearchToken.incrementAndGet()
        searchFilterToken.incrementAndGet()
        listToken.incrementAndGet()
        synchronized(titles) { titles.clear() }
        feedMem.clear()
        detailsCache.clear()
        detailsCacheAt.clear()
        filterMetaCache.clear()
        filterListCache.clear()
        globalFilterCache.clear()
        // (v2.1.75) Search/section caches + topic prefetch are
        // profile-scoped like everything above.
        searchCache.clear()
        searchInFlight.values.forEach { it.cancel() }
        searchInFlight.clear()
        sectionMetaCache.clear()
        topicPrefetchJob?.cancel()
        progressRows = emptyList()
        progressLoaded = false
        savedProviderKey = null
        planToggleInFlight.clear()
        _uiState.update {
            it.copy(
                providers = emptyList(),
                selectedKey = null,
                providersLoading = true,
                backStack = listOf(BrowseDestination.Search),
                search = SearchUiState(),
                psearch = SearchUiState(),
                details = null,
                detailsLoading = false,
                list = null,
                library = LibraryUiState(),
                cwMenu = null,
                searchHistory = emptyList(),
                episodeDownloads = emptyMap(),
                seasonDownload = null,
                movieDownloadSheet = null,
            )
        }
        loadProvidersLocal()
        loadProviders()
        loadLibrary()
        refreshSearchHistory()
    }

    /**
     * (v2.9.6) A quiet account-sync pull / restore landed while
     * the user may be scrolling any Browse page. Refresh the
     * account-scoped data WITHOUT touching navigation: the old
     * path reused onProfileSwitched(), whose backStack reset to
     * Search made Details/List/Library/ProviderSearch jump to
     * Search whenever a changed snapshot arrived (the watcher
     * pulls once a minute). The visible page, its stack, query
     * and already-painted Details/List stay exactly where they
     * are; stale search work/caches are dropped and an active
     * search re-runs against the restored provider set.
     */
    fun onAccountStateRestored() {
        val top = _uiState.value.backStack.lastOrNull()
        searchDebounceJob?.cancel()
        psearchDebounceJob?.cancel()
        searchJob?.cancel()
        psearchJob?.cancel()
        searchFilterJob?.cancel()
        searchToken.incrementAndGet()
        psearchToken.incrementAndGet()
        searchFilterToken.incrementAndGet()
        synchronized(titles) { titles.clear() }
        feedMem.clear()
        detailsCache.clear()
        detailsCacheAt.clear()
        filterMetaCache.clear()
        filterListCache.clear()
        globalFilterCache.clear()
        searchCache.clear()
        searchInFlight.values.forEach { it.cancel() }
        searchInFlight.clear()
        sectionMetaCache.clear()
        topicPrefetchJob?.cancel()
        detailsPrefetchJob?.cancel()
        feedRetryJob?.cancel()
        cancelPendingWarm()
        feedKeyGen.values.forEach { it.incrementAndGet() }
        progressLoaded = false
        refreshDisplaySettings()
        loadProvidersLocal()
        loadProviders()
        loadLibrary()
        refreshSearchHistory()
        when (top) {
            is BrowseDestination.Search -> {
                val search = _uiState.value.search
                if (search.filter.isActive) {
                    runGlobalFilterSearch(search.query, search.filter)
                } else if (search.query.isNotBlank()) {
                    runSearch(search.query, providerScope = false)
                }
            }
            is BrowseDestination.ProviderSearch -> {
                val query = _uiState.value.psearch.query
                if (query.isNotBlank()) runSearch(query, providerScope = true)
            }
            else -> Unit
        }
    }


    // ---- search (global + provider; 300 ms dual debounce, token guards) ----

    fun onSearchQueryChanged(query: String, providerScope: Boolean) {
        if (providerScope) {
            _uiState.update { it.copy(psearch = it.psearch.copy(query = query)) }
        } else {
            _uiState.update { it.copy(search = it.search.copy(query = query)) }
        }
        // (v2.1.75) Instant paint on the keystroke itself: known
        // local titles + cached provider results used to wait out
        // the debounce AND the whole engine fan-out. The debounced
        // search still runs and merges fresh results behind this.
        // An active Search filter owns the global grid — never
        // paint over its streaming scan.
        val filterOwnsGrid = !providerScope && _uiState.value.search.filter.isActive
        if (!filterOwnsGrid) {
            if (query.isBlank()) {
                // Clearing restores instantly; no debounce wait.
                if (providerScope) {
                    psearchDebounceJob?.cancel(); psearchJob?.cancel()
                    psearchToken.incrementAndGet()
                } else {
                    searchDebounceJob?.cancel(); searchJob?.cancel()
                    searchFilterJob?.cancel(); searchToken.incrementAndGet()
                }
                val local = applyLocalSearch("", providerScope)
                _uiState.update {
                    if (providerScope) it.copy(psearch = it.psearch.copy(results = local, status = null, noResult = false, loading = false))
                    else it.copy(search = it.search.copy(results = local, status = null, noResult = false, loading = false))
                }
                return
            }
            val local = applyLocalSearch(query, providerScope)
            val cached = cachedSearchItems(query, providerScope)
            if (local.isNotEmpty() || cached.isNotEmpty()) {
                val merged = mergeSearchResults(local, cached, query, providerScope)
                _uiState.update {
                    if (providerScope) it.copy(psearch = it.psearch.copy(results = merged, noResult = false, loading = true))
                    else it.copy(search = it.search.copy(results = merged, noResult = false, loading = true))
                }
            }
        }
        val job = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            // (v2.1.37) Global scope + active filter: exhaustive
            // all-provider scan (text + facets combine). Provider
            // scope is untouched (selected provider only).
            val f = _uiState.value.search.filter
            if (!providerScope && f.isActive) runGlobalFilterSearch(query, f)
            else runSearch(query, providerScope)
        }
        // (v2.1.24 P2-20) Debounce job in its own field (see declaration).
        // The previous real search is cancelled here too — the old code
        // cancelled it as a side effect of reusing the same field.
        if (providerScope) {
            psearchDebounceJob?.cancel()
            psearchDebounceJob = job
            psearchJob?.cancel()
        } else {
            searchDebounceJob?.cancel()
            searchDebounceJob = job
            searchJob?.cancel()
            searchFilterJob?.cancel()
        }
    }

    /** Local grid = the title store (feed titles + previously searched titles). */
    private fun applyLocalSearch(query: String, providerScope: Boolean): List<HomeItem> {
        // (v2.1.29 Bug 3) Provider scope with NO selected provider:
        // empty local pool. The old shape passed a null key into
        // localTitlesFor, which returns ALL titles — provider search
        // silently became global. Scoping itself is untouched.
        if (providerScope && selectedProvider() == null) return emptyList()
        val providerKey = if (providerScope) _uiState.value.selectedKey else null
        val pool = localTitlesFor(providerKey)
        if (query.isBlank()) return pool
        return pool.filter { searchMatch(query, "${it.title} ${it.providerName}") }
    }

    private fun ensureLocalTitles() {
        // (v2.1.75) Popular titles derive from feeds/title store
        // on every Search entry, even when titles already exist.
        refreshPopularTitles()
        val provider = selectedProvider() ?: return
        if (titles.isNotEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ensureFeed(provider)
                val state = _uiState.value
                refreshSearchGrids(state.search.query, state.psearch.query)
                refreshPopularTitles()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
    }

    private fun refreshSearchGrids(globalQ: String, psearchQ: String) {
        val globalLocal = applyLocalSearch(globalQ, false)
        val pLocal = applyLocalSearch(psearchQ, true)
        // (v2.1.29 Bug 3) No selected provider -> provider-scope grid
        // stays empty; never merge stale engine results back in.
        val pNoProvider = selectedProvider() == null
        _uiState.update {
            it.copy(
                // (v2.1.37) Active Search filter owns the global
                // grid (streaming scan) — local merge must not
                // overwrite/reorder its results.
                search = if (it.search.filter.isActive) it.search
                else it.search.copy(results = mergeSearchResults(globalLocal, it.search.results, globalQ, false)),
                psearch = it.psearch.copy(
                    results = if (pNoProvider) emptyList()
                    else mergeSearchResults(pLocal, it.psearch.results, psearchQ, true),
                ),
            )
        }
    }

    /**
     * Merges engine results (never smart-match filtered) with
     * smart-match-filtered local titles.
     *
     * (v2.1.76) The merged list is relevance-ranked for BOTH
     * scopes (Home provider search and bottom global search go
     * through this one merge, including the instant local/cached
     * paint and every streamed provider publish): exact title
     * first, then starts-with, then contains (word-boundary
     * before substring), then similar/other — see
     * rankSearchResults. Within one tier, provider order (the
     * user's provider order, i.e. the provider blocks as before)
     * decides, then the order results arrived in. Dedupe still
     * keeps the engine copy of a title over the local copy.
     */
    /** (Step1 S4) Search dedupe identity: repoId+provider+id.
     * Engine ids are not repo-scoped (numeric/url ids collide
     * across providers), so id-only dedupe silently dropped
     * the same title from another provider. First copy wins
     * (callers pass engine before local, so the engine copy is
     * kept). Grid keys are item.id, so a surviving cross-
     * provider id collision is uniquified to its dedupe key,
     * exactly like the filter path. */
    private fun dedupeSearchItems(items: List<HomeItem>): List<HomeItem> {
        val seen = mutableSetOf<String>()
        val usedIds = mutableSetOf<String>()
        val out = mutableListOf<HomeItem>()
        for (item in items) {
            val provider = item.providerName.ifBlank { item.apiName }
            val key = item.repoId + "\u0000" + provider + "\u0000" +
                item.id.ifBlank { item.url }
            if (!seen.add(key)) continue
            if (usedIds.add(item.id)) {
                out.add(item)
            } else {
                var uniqueId = key
                var suffix = 2
                while (!usedIds.add(uniqueId)) {
                    uniqueId = key + "\u0000" + suffix++
                }
                out.add(item.copy(id = uniqueId))
            }
        }
        return out
    }

    /** (Step1 S4) Exact-tier boost: the selected provider's
     * own copy of an exact title ranks before other providers'
     * copies of it. Identity is repo-scoped when both sides
     * carry a repo; name forms (provider/api) both count. */
    private fun selectedSearchBoostOf(): (HomeItem) -> Boolean {
        val selected = selectedProvider() ?: return { false }
        return { item ->
            (item.repoId.isBlank() || selected.repoId.isBlank() ||
                item.repoId == selected.repoId) &&
                (item.providerName == selected.name ||
                    item.apiName == selected.name)
        }
    }

    private fun mergeSearchResults(local: List<HomeItem>, engine: List<HomeItem>, query: String, providerScope: Boolean): List<HomeItem> {
        val deduped = dedupeSearchItems(engine + local)
        if (query.isBlank()) return deduped
        return rankSearchResults(
            deduped, query, { it.title }, searchProviderOrderOf(),
            selectedSearchBoostOf(),
        )
    }

    /** Provider-order lookup for ranking: index into the current
     * provider registry (already in the user's provider order).
     * Identity is repo-scoped first (parseItem stamps repoId +
     * providerName from the provider row), then by api/plugin
     * name, then name-only for rows with no repo identity
     * (library/local copies, synthetic legacy providers). An
     * unknown provider sorts after every known one, keeping its
     * arrival order among unknowns. */
    private fun searchProviderOrderOf(): (HomeItem) -> Int {
        val providers = _uiState.value.providers
        // (v2.6.5 perf) First-index maps built ONCE per merge:
        // the old shape allocated four tier lambdas per item and
        // linear-scanned the provider list per tier, on every
        // streamed search publish. Tier rules are unchanged:
        // repo+name, then repo+(api/plugin), then name, then
        // api/plugin; first provider in the tier wins (maps
        // keep the first index, min-of-candidates = indexOfFirst
        // for the multi-name tiers).
        val repoName = HashMap<String, Int>()
        val repoPlugin = HashMap<String, Int>()
        val nameOnly = HashMap<String, Int>()
        val pluginOnly = HashMap<String, Int>()
        providers.forEachIndexed { idx, p ->
            val rn = p.repoId + "\u0000" + p.name
            if (rn !in repoName) repoName[rn] = idx
            if (p.pluginName.isNotBlank()) {
                val rp = p.repoId + "\u0000" + p.pluginName
                if (rp !in repoPlugin) repoPlugin[rp] = idx
                if (p.pluginName !in pluginOnly) pluginOnly[p.pluginName] = idx
            }
            if (p.name.isNotBlank() && p.name !in nameOnly) {
                nameOnly[p.name] = idx
            }
        }
        fun minHit(vararg hits: Int?): Int? = hits.filterNotNull().minOrNull()
        return { item ->
            var order: Int? = null
            if (item.repoId.isNotBlank()) {
                order = repoName[item.repoId + "\u0000" + item.providerName]
                if (order == null) {
                    order = minHit(
                        repoName[item.repoId + "\u0000" + item.apiName],
                        repoPlugin[item.repoId + "\u0000" + item.providerName],
                        repoPlugin[item.repoId + "\u0000" + item.apiName],
                        repoPlugin[item.repoId + "\u0000" + item.providerPluginName],
                    )
                }
            }
            if (order == null) order = nameOnly[item.providerName]
            if (order == null) {
                order = minHit(
                    nameOnly[item.apiName],
                    pluginOnly[item.providerName],
                    pluginOnly[item.apiName],
                    pluginOnly[item.providerPluginName],
                )
            }
            order ?: Int.MAX_VALUE
        }
    }

    /** (v2.1.76) Re-rank an already-painted search grid after a
     * blank title heals to its real title, so a healed exact
     * match takes its ranked place instead of staying where the
     * blank card sat. An active Search filter owns the global
     * grid's sort (Rating / A-Z / Latest) — never re-ranked. */
    private fun rerankSearchResults(
        state: SearchUiState,
        results: List<HomeItem>,
        providerScope: Boolean,
    ): List<HomeItem> {
        if (!providerScope && state.filter.isActive) return results
        return rankSearchResults(
            results, state.query, { it.title }, searchProviderOrderOf(),
            selectedSearchBoostOf(),
        )
    }

    /** (v2.9.1 speed) Foreground search token wrapper: bottom
     * Search, provider Search and the global filter scan hold
     * a TitleEnricher search token for their whole run, so
     * title probes / prefetch / plugin-auto park instead of
     * competing with the fan-out. The finally clears only
     * this run's token — end, cancel (blank query, profile
     * switch, onCleared) and supersede (a newer query's job
     * replacing this one) all clear owner-safely, and a stale
     * run finishing after its replacement began can never
     * lift the replacement's gate. */
    private suspend fun withSearchForeground(
        block: suspend () -> Unit,
    ) {
        val token = TitleEnricher.beginForegroundSearch()
        try {
            block()
        } finally {
            TitleEnricher.endForegroundSearch(token)
        }
    }

    private fun runSearch(query: String, providerScope: Boolean) {
        // (v2.1.24 P2-20) No self-cancel any more: the debounce job already
        // fired, and the real work gets its own field.
        if (providerScope) {
            psearchJob = viewModelScope.launch(Dispatchers.IO) {
                withSearchForeground { runSearchInner(query, true) }
            }
        } else {
            searchJob = viewModelScope.launch(Dispatchers.IO) {
                withSearchForeground { runSearchInner(query, false) }
            }
        }
    }

    /** (v2.1.75) Cached results for instant paint (up to 10 min
     * old; the debounced search refreshes behind the paint). */
    private fun cachedSearchItems(query: String, providerScope: Boolean): List<HomeItem> {
        val q = query.trim().lowercase()
        if (q.isBlank()) return emptyList()
        val providers = if (providerScope) {
            listOfNotNull(selectedProvider())
        } else {
            _uiState.value.providers
        }
        val now = System.currentTimeMillis()
        val out = mutableListOf<HomeItem>()
        for (provider in providers) {
            val hit = searchCache[searchCacheKey(provider, query, 1)] ?: continue
            if (now - hit.first < 600_000L) out.addAll(hit.second.items)
        }
        return dedupeSearchItems(out)
    }

    private fun searchCacheKey(provider: HomeProvider, query: String, page: Int): String =
        provider.key + "|" + page + "|" + query.trim().lowercase()

    /** (v2.1.75) One provider's search: cache-first (5 min),
     * single-flight, shared 8-way bound, repo-scoped. Successes
     * (including a real empty) cache; failures never do. The
     * shared fetch runs in viewModelScope; (v2.6.5) a superseding
     * query cancels same-scope fetches it does not join instead of
     * letting them hold semaphore permits to the 120 s deadline —
     * joined fetches still land in the cache as before. */
    private suspend fun fetchProviderSearch(
        provider: HomeProvider,
        query: String,
        page: Int = 1,
        forceFresh: Boolean = false,
        deadlineMs: Long = 120_000L,
        // (v2.6.5) Non-null only from runSearchInner: tags a CREATED
        // fetch with its search scope for supersede-cancellation.
        // Joining an untagged (filter/topic) fetch never tags it.
        searchScope: Boolean? = null,
    ): ProviderSearchResult {
        val key = searchCacheKey(provider, query, page)
        if (!forceFresh) {
            searchCache[key]?.let { (at, result) ->
                if (System.currentTimeMillis() - at < 300_000L) return result
            }
        }
        val deferred = synchronized(searchInFlight) {
            val existing = searchInFlight[key]
            if (existing != null && existing.isActive) {
                existing
            } else {
                val created = viewModelScope.async(Dispatchers.IO) {
                    searchSemaphore.withPermit {
                        try {
                            val params = JSONObject().put("query", query)
                                .put("page", page)
                                .put("providerName", provider.name)
                            if (provider.repoId.isNotBlank()) {
                                params.put("repoId", provider.repoId)
                            }
                            val data = withTimeoutOrNull(deadlineMs) {
                                callData("search", params)
                            } ?: return@withPermit ProviderSearchResult(
                                emptyList(), false, ok = false,
                            )
                            val items = mutableListOf<HomeItem>()
                            val arr = data.optJSONArray("results")
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val o = arr.optJSONObject(i) ?: continue
                                    val prov = selectedProviderFor(o, provider)
                                        ?: provider
                                    parseItem(o, prov)?.let { items.add(it) }
                                }
                            }
                            val result = ProviderSearchResult(
                                dedupeSearchItems(items),
                                data.optBoolean("hasNext", false),
                                ok = true,
                            )
                            // (v2.6.5) 240 -> 480 provider-query
                            // results kept.
                            if (searchCache.size > 480) {
                                searchCache.entries.minByOrNull { it.value.first }
                                    ?.let { searchCache.remove(it.key) }
                            }
                            searchCache[key] = System.currentTimeMillis() to result
                            registerItems(result.items)
                            result
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            ProviderSearchResult(emptyList(), false, ok = false)
                        }
                    }
                }
                searchInFlight[key] = created
                if (searchScope != null) {
                    searchFetchTags[key] = searchScope to created
                }
                created.invokeOnCompletion {
                    searchInFlight.remove(key, created)
                    if (searchFetchTags[key]?.second === created) {
                        searchFetchTags.remove(key)
                    }
                }
                created
            }
        }
        return deferred.await()
    }

    private suspend fun runSearchInner(query: String, providerScope: Boolean) {
        // (v2.1.24 B4) Atomic increment: two overlapping searches must never
        // share a token.
        val tok = if (providerScope) psearchToken.incrementAndGet() else searchToken.incrementAndGet()
        val provider = selectedProvider()
        val providerKeyAtStart = _uiState.value.selectedKey
        // (v2.6.5 perf) Free the semaphore from the superseded query
        // before this one starts joining/creating its fetches.
        val joinKeys = if (query.isBlank()) {
            emptySet()
        } else {
            val targets = if (providerScope) {
                listOfNotNull(provider)
            } else {
                _uiState.value.providers
            }
            targets.map { searchCacheKey(it, query, 1) }.toSet()
        }
        cancelSupersededSearchFetches(providerScope, joinKeys)
        // (v2.1.29 Bug 3) Provider scope with no selected provider:
        // NO engine call (the old shape omitted providerName and the
        // engine ran the GLOBAL fan-out into the psearch slice).
        // Honest status + empty results. Scoping split untouched.
        if (providerScope && provider == null) {
            _uiState.update {
                it.copy(
                    psearch = it.psearch.copy(
                        results = emptyList(), loading = false, noResult = false,
                        status = if (query.isBlank()) null
                        else BrowseStrings.noProviderSelected(isBengali()),
                    ),
                )
            }
            return
        }
        // Empty query restores instantly, status cleared (HTML :7839-7862).
        if (query.isBlank()) {
            val local = applyLocalSearch("", providerScope)
            _uiState.update {
                if (providerScope) it.copy(psearch = it.psearch.copy(results = local, status = null, noResult = false, loading = false))
                else it.copy(search = it.search.copy(results = local, status = null, noResult = false, loading = false))
            }
            return
        }
        fun stillCurrent(): Boolean {
            val curTok = if (providerScope) psearchToken.get() else searchToken.get()
            if (tok != curTok) return false
            val curState = _uiState.value
            val curQuery = if (providerScope) curState.psearch.query else curState.search.query
            if (curQuery != query) return false
            if (providerScope && _uiState.value.selectedKey != providerKeyAtStart) return false
            return true
        }
        val local = applyLocalSearch(query, providerScope)
        // Paint local + cached while providers answer (no spinner
        // over the grid); each provider then streams in.
        val cachedPaint = cachedSearchItems(query, providerScope)
        _uiState.update {
            val merged = mergeSearchResults(local, cachedPaint, query, providerScope)
            if (providerScope) it.copy(psearch = it.psearch.copy(results = merged, loading = true, noResult = merged.isEmpty()))
            else it.copy(search = it.search.copy(results = merged, loading = true, noResult = merged.isEmpty()))
        }
        if (providerScope) {
            // Home provider search: selected provider ONLY, now
            // repo-scoped + cached (was: no repoId, no cache, one
            // up-to-150 s wait with only local titles painted).
            val result = try {
                // (v2.6.1) Provider-scope search gets the engine
                // budget (upstream search 120 s), not 60 s.
                fetchProviderSearch(provider!!, query, deadlineMs = 120_000L, searchScope = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ProviderSearchResult(emptyList(), false, ok = false)
            }
            if (!stillCurrent()) return
            if (!result.ok) {
                _uiState.update {
                    it.copy(psearch = it.psearch.copy(
                        loading = false,
                        status = BrowseStrings.searchTimeout(isBengali()),
                        noResult = false,
                    ))
                }
                return
            }
            val merged = mergeSearchResults(local, result.items, query, true)
            _uiState.update {
                it.copy(psearch = it.psearch.copy(
                    results = merged, loading = false, status = null,
                    noResult = merged.isEmpty(),
                ))
            }
            scheduleTitleEnrichment(merged)
            return
        }
        // Bottom Search: ALL ON providers, streaming. The UI
        // provider list is the ON registry (same source the
        // Search filter scans); if it has not loaded yet, fall
        // back to the engine's own fan-out rather than searching
        // nobody.
        val providers = _uiState.value.providers
        if (providers.isEmpty()) {
            runSearchLegacy(query, providerScope, tok, provider, providerKeyAtStart, local)
            return
        }
        // (v2.1.76) Each publish re-ranks (exact title first);
        // within one relevance tier the provider blocks keep
        // provider order, so a faster provider landing first
        // never jumps ahead of an earlier provider's equal match.
        val byProvider = ConcurrentHashMap<String, List<HomeItem>>()
        val failures = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val doneCount = java.util.concurrent.atomic.AtomicInteger(0)
        fun publish(finished: Boolean) {
            if (!stillCurrent()) return
            val engineItems = dedupeSearchItems(
                providers.flatMap { byProvider[it.key] ?: emptyList() },
            )
            val merged = mergeSearchResults(local, engineItems, query, false)
            val status = when {
                !finished -> BrowseStrings.scanningProviders(
                    doneCount.get(), providers.size, isBengali(),
                )
                failures.isEmpty() -> null
                failures.size >= providers.size && engineItems.isEmpty() ->
                    BrowseStrings.searchTimeout(isBengali())
                engineItems.isNotEmpty() ->
                    BrowseStrings.partialPrefix(isBengali()) +
                        BrowseStrings.failuresText(failures.toList())
                else -> BrowseStrings.failuresText(failures.toList())
            }
            _uiState.update {
                if (!stillCurrent()) it else it.copy(
                    search = it.search.copy(
                        results = merged,
                        loading = !finished,
                        status = status,
                        noResult = finished && merged.isEmpty() && status == null,
                    ),
                )
            }
            if (engineItems.isNotEmpty()) scheduleTitleEnrichment(engineItems)
        }
        suspend fun pass(
            targets: List<HomeProvider>,
            forceFresh: Boolean,
            deadlineMs: Long,
        ): List<HomeProvider> {
            val failed = Collections.synchronizedList(mutableListOf<HomeProvider>())
            coroutineScope {
                targets.map { prov ->
                    async {
                        val result = try {
                            fetchProviderSearch(
                                prov, query,
                                forceFresh = forceFresh, deadlineMs = deadlineMs,
                                searchScope = false,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            ProviderSearchResult(emptyList(), false, ok = false)
                        }
                        if (result.ok) {
                            byProvider[prov.key] = result.items
                            // A retry success clears its failure row.
                            synchronized(failures) {
                                failures.removeAll { it.first == prov.name }
                            }
                        } else {
                            failed.add(prov)
                            synchronized(failures) {
                                if (failures.none { it.first == prov.name }) {
                                    failures.add(prov.name to "failed")
                                }
                            }
                        }
                        if (!forceFresh) doneCount.incrementAndGet()
                        publish(finished = false)
                    }
                }.forEach { it.await() }
            }
            return failed.toList()
        }
        try {
            // (v2.6.1) One pass at the engine budget (upstream
            // search 120 s per provider), results streaming in as
            // each provider lands. The old 35 s pass + 60 s
            // force-fresh retry cancelled slow-but-valid searches
            // and then restarted them from zero, burning the host
            // twice for one query; a single uninterrupted pass is
            // both faster to a real answer and half the traffic.
            pass(providers, forceFresh = false, deadlineMs = 120_000L)
            publish(finished = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (stillCurrent()) publish(finished = true)
        }
    }

    /** Legacy single-call search, kept only for the cold-start
     * window where the UI ON-provider registry has not loaded
     * yet (the engine fan-out knows ON state from Room). */
    private suspend fun runSearchLegacy(
        query: String,
        providerScope: Boolean,
        tok: Long,
        provider: HomeProvider?,
        providerKeyAtStart: String?,
        local: List<HomeItem>,
    ) {
        try {
            val params = JSONObject().put("query", query).put("page", 1)
            if (providerScope && provider != null) params.put("providerName", provider.name)
            val data = callData("search", params)
            // Token guard + input guard + currentProvider !== key guard (HTML :7525-7554).
            val curTok = if (providerScope) psearchToken.get() else searchToken.get()
            if (tok != curTok) return
            val curState = _uiState.value
            val curQuery = if (providerScope) curState.psearch.query else curState.search.query
            if (curQuery != query) return
            if (providerScope && _uiState.value.selectedKey != providerKeyAtStart) return
            val engineItems = mutableListOf<HomeItem>()
            val arr = data.optJSONArray("results")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    // (v2.1.29 Bug 4) Attribution: provider scope keeps
                    // the selected-provider attribution; GLOBAL scope
                    // must never label a result with the selected tab
                    // provider — fall back to the result's own identity
                    // (providerFromSearchResult, the v2.1.25 fix).
                    val prov = if (providerScope) {
                        selectedProviderFor(o, provider)
                    } else {
                        // (Step1 H1) Legacy global: the result
                        // carries no repoId, so a name-only
                        // registry match counts only when it is
                        // UNIQUE — a same-named provider in
                        // another repo must never steal the
                        // result. Ambiguous = the result's own
                        // synthetic identity (honest, repo-less).
                        _uiState.value.providers.filter {
                            it.name == o.str("apiName", "")
                        }.singleOrNull() ?: providerFromSearchResult(o)
                    }
                    val item = parseItem(o, prov ?: continue) ?: continue
                    // (v2.1.26 Fix 6) NO name-membership drop here any
                    // more. The old check (`item.apiName !in
                    // providerNames -> continue`) silently dropped real
                    // results whenever the UI providers list was stale
                    // or incomplete — and that list is fetched exactly
                    // once, at ViewModel init (loadProviders), from the
                    // live manifest, never refreshed: any provider
                    // turned ON after launch, any repo whose manifest
                    // fetch failed, and any collapsed plugin-name row
                    // ("Netmirror") whose engine results carry MainAPI
                    // names ("Netflix") were all dropped by it, even
                    // though the engine fan-out had searched them and
                    // returned results. The engine is the authority on
                    // ON state: its fan-out targets live Room ON rows
                    // only, so every result here is from an ON provider
                    // by construction, and the v2.1.11 OFF-drop intent
                    // needs no UI re-filter.
                    engineItems.add(item)
                }
            }
            // (v2.1.29 Bug 1) Duplicate ids from the fan-out would
            // crash the grid's Lazy keys.
            val dedupedEngine = dedupeSearchItems(engineItems)
            registerItems(dedupedEngine)
            val merged = mergeSearchResults(local, dedupedEngine, query, providerScope)
            val partial = data.optBoolean("partial", false)
            val failures = mutableListOf<Pair<String, String>>()
            val failArr = data.optJSONArray("failures")
            if (failArr != null) {
                for (i in 0 until failArr.length()) {
                    val o = failArr.optJSONObject(i) ?: continue
                    failures.add(o.str("provider", "") to o.str("reason", ""))
                }
            }
            val status = searchStatusText(data, partial, failures)
            _uiState.update {
                if (providerScope) {
                    it.copy(
                        psearch = it.psearch.copy(
                            results = merged, loading = false, status = status,
                            noResult = merged.isEmpty() && status == null,
                        ),
                    )
                } else {
                    it.copy(
                        search = it.search.copy(
                            results = merged, loading = false, status = status,
                            noResult = merged.isEmpty() && status == null,
                        ),
                    )
                }
            }
            // (v2.1.30) Blank-title search cards enrich to real names.
            scheduleTitleEnrichment(merged)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Timeout / transport failure surfaces as the timeout status, never as "nothing found".
            val curTok = if (providerScope) psearchToken.get() else searchToken.get()
            if (tok != curTok) return
            _uiState.update {
                if (providerScope) it.copy(psearch = it.psearch.copy(loading = false, status = BrowseStrings.searchTimeout(isBengali())))
                else it.copy(search = it.search.copy(loading = false, status = BrowseStrings.searchTimeout(isBengali())))
            }
        }
    }

    /** (Step1 H1) Attribution for a per-provider search
     * result: the SEARCHED provider is the identity. A
     * different registry row (the result's inner API row) is
     * accepted only from the SAME repo — a same-named
     * provider in another repo (Blast "Netflix" vs CNC inner
     * "Netflix") must never re-attribute the card, its icon
     * or its Details/play target. Repo-less fallback: name
     * match only when unique. */
    private fun selectedProviderFor(o: JSONObject, fallback: HomeProvider?): HomeProvider? {
        val apiName = o.str("apiName", "")
        if (apiName.isBlank()) return fallback
        val candidates = _uiState.value.providers.filter { it.name == apiName }
        if (fallback == null) return candidates.singleOrNull()
        if (fallback.repoId.isBlank()) {
            return candidates.singleOrNull() ?: fallback
        }
        return candidates.firstOrNull { it.repoId == fallback.repoId }
            ?: fallback
    }

    /**
     * (v2.1.25 FIX 6a) Synthetic provider built from the engine result
     * itself, so global search never drops results just because the UI
     * providers list is empty or stale (FIX-2 cold start). Same shape as
     * the parseDetails fallback in this file: key = name = the result's
     * apiName, empty repoId/parent/lang, no mainUrl (the search result
     * carries no proven mainUrl field — parseItem only reads apiName from
     * it). The name is what the search grid shows (ProviderRow reads
     * item.providerName, which parseItem sets from this provider's name)
     * and what details/play params send back (item.apiName /
     * item.providerName). Returns null when the result carries no provider
     * identity at all — such a row cannot be attributed and is still
     * skipped. Only called for global search; provider-scoped search keeps
     * the selected-tab attribution in selectedProviderFor.
     */
    private fun providerFromSearchResult(o: JSONObject): HomeProvider? {
        val apiName = o.str("apiName", "").ifBlank { o.str("providerName", "") }
        if (apiName.isBlank()) return null
        return HomeProvider(apiName, "", apiName, "", "", "", false)
    }

    /** Honest partial states (v1.0.17 P14-05): never show a timeout as "nothing found". */
    private fun searchStatusText(data: JSONObject, partial: Boolean, failures: List<Pair<String, String>>): String? {
        val perArr = data.optJSONArray("perProvider")
        val notAttempted = mutableListOf<String>()
        if (perArr != null) {
            for (i in 0 until perArr.length()) {
                val o = perArr.optJSONObject(i) ?: continue
                if (o.str("status", "") == "not_attempted") notAttempted.add(o.str("provider", ""))
            }
        }
        val parts = mutableListOf<String>()
        if (notAttempted.isNotEmpty()) {
            parts.add(BrowseStrings.notAttempted(notAttempted.size, notAttempted.joinToString(", "), isBengali()))
        }
        val other = failures.filter { it.second != "not_attempted" }
        if (other.isNotEmpty()) parts.add(BrowseStrings.failuresText(other))
        if (parts.isEmpty()) return null
        val text = parts.joinToString("; ")
        return if (partial) BrowseStrings.partialPrefix(isBengali()) + text else text
    }

    fun openPopularSearch(name: String) {
        onSearchQueryChanged(name, providerScope = false)
        navigateTo(BrowseDestination.Search)
    }

    // ---- (v2.1.37) Search-tab Filter: ALL ON providers ----
    // Same panel/options as Home Filter, but the scan is exhaustive
    // across EVERY ON provider's entire catalogue (not 5-7 hits):
    // each provider is walked section by section + its search,
    // paging until truly exhausted, results streaming in as they
    // are found. Home Filter stays selected-provider only; provider
    // search is untouched. Dedupe keeps per-provider entries (the
    // same title from two providers is two real results, each card
    // shows its provider). Priority: latest first, then match
    // quality (proven genre/year/text over unknown).

    fun setSearchFilterVisible(visible: Boolean) {
        _uiState.update { it.copy(search = it.search.copy(showFilter = visible)) }
    }

    fun applySearchFilter(filter: HomeFilter) {
        _uiState.update {
            it.copy(search = it.search.copy(filter = filter, showFilter = false))
        }
        val q = _uiState.value.search.query
        searchJob?.cancel()
        searchFilterJob?.cancel()
        if (filter.isActive) runGlobalFilterSearch(q, filter)
        else runSearch(q, providerScope = false)
    }

    fun clearSearchFilterFacet(facet: String) {
        applySearchFilter(_uiState.value.search.filter.without(facet))
    }

    fun clearSearchFilter() = applySearchFilter(HomeFilter())

    private fun sortGlobalFiltered(
        filter: HomeFilter,
        items: List<HomeItem>,
        scores: Map<String, Int>,
    ): List<HomeItem> {
        // (v2.1.40) Proven selected-year tier first, always.
        // (v2.1.42 filter-speed) Decorate once: tier/year/score
        // were recomputed inside the comparator (regex year parse
        // per comparison) on every streamed batch, under the
        // publish mutex that serialises all providers.
        val decorated = items.map {
            Triple(
                it,
                if (yearVerdict(filter, it, null) == true) 1 else 0,
                provenYear(it.year, it.title) ?: 0,
            )
        }
        val sorted = when (filter.sort) {
            "Rating" -> decorated.sortedWith(
                compareByDescending<Triple<HomeItem, Int, Int>> { it.second }
                    .thenByDescending { it.first.rating ?: -1.0 }
                    .thenByDescending { scores[it.first.id] ?: 0 },
            )
            "A-Z" -> decorated.sortedWith(
                compareByDescending<Triple<HomeItem, Int, Int>> { it.second }
                    .thenBy { it.first.title.lowercase() }
                    .thenByDescending { scores[it.first.id] ?: 0 },
            )
            // Latest first (real year; unknown year last, never
            // faked), then match quality, then rating.
            else -> decorated.sortedWith(
                compareByDescending<Triple<HomeItem, Int, Int>> { it.second }
                    .thenByDescending { it.third }
                    .thenByDescending { scores[it.first.id] ?: 0 }
                    .thenByDescending { it.first.rating ?: -1.0 },
            )
        }
        return sorted.map { it.first }
    }

    private fun runGlobalFilterSearch(query: String, filter: HomeFilter) {
        searchFilterJob = viewModelScope.launch(Dispatchers.IO) {
            withSearchForeground {
                runGlobalFilterSearchInner(query, filter)
            }
        }
    }

    private suspend fun runGlobalFilterSearchInner(query: String, filter: HomeFilter) {
        val tok = searchFilterToken.incrementAndGet()
        val providers = _uiState.value.providers
        if (providers.isEmpty()) {
            _uiState.update {
                it.copy(
                    search = it.search.copy(
                        results = emptyList(), loading = false,
                        filterScanning = false, noResult = false,
                        status = BrowseStrings.noProviderSelected(isBengali()),
                    ),
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                search = it.search.copy(
                    results = emptyList(), loading = true, status = null,
                    noResult = false, filterScanning = true,
                    filterDoneProviders = 0,
                    filterTotalProviders = providers.size,
                ),
            )
        }
        val key = "global|" + query.trim().lowercase() + "|" + filter.encode()
        val seenKeys = Collections.synchronizedSet(mutableSetOf<String>())
        val usedIds = Collections.synchronizedSet(mutableSetOf<String>())
        val scores = ConcurrentHashMap<String, Int>()
        val all = Collections.synchronizedList(mutableListOf<HomeItem>())
        val publishMutex = Mutex()
        var doneProviders = 0

        suspend fun publish(finished: Boolean) {
            if (tok != searchFilterToken.get()) return
            val snapshot = synchronized(all) { all.toList() }
            val sorted = sortGlobalFiltered(filter, snapshot, scores)
            if (finished && sorted.isNotEmpty()) {
                if (globalFilterCache.size > 12) {
                    globalFilterCache.keys.firstOrNull { it != key }
                        ?.let { globalFilterCache.remove(it) }
                }
                globalFilterCache[key] = System.currentTimeMillis() to
                    sorted.take(2000).map { item ->
                        CachedGlobalEntry(
                            dedupeKey = if (
                                item.id.startsWith(item.providerName + "|")
                            ) item.id else item.providerName + "|" + item.id,
                            item = item,
                            score = scores[item.id] ?: 0,
                        )
                    }
            }
            val done = synchronized(seenKeys) { doneProviders }
            _uiState.update {
                if (tok != searchFilterToken.get()) it else it.copy(
                    search = it.search.copy(
                        results = sorted,
                        loading = !finished,
                        filterScanning = !finished,
                        filterDoneProviders = done,
                        filterTotalProviders = providers.size,
                        noResult = finished && sorted.isEmpty(),
                        status = if (finished) {
                            if (sorted.isEmpty()) BrowseStrings.filterNone(isBengali())
                            else BrowseStrings.filterDone(sorted.size, isBengali())
                        } else {
                            BrowseStrings.scanningProviders(done, providers.size, isBengali())
                        },
                    ),
                )
            }
        }

        // (v2.1.42 filter-speed) Instant repaint from the
        // 10-minute cache; the all-provider scan still runs and
        // merges fresh finds behind the cached paint.
        val cachedGlobal = globalFilterCache[key]
            ?.takeIf { System.currentTimeMillis() - it.first < 600_000L }
            ?.second.orEmpty()
        if (cachedGlobal.isNotEmpty()) {
            for (entry in cachedGlobal) {
                seenKeys.add(entry.dedupeKey)
                usedIds.add(entry.item.id)
                scores[entry.item.id] = entry.score
                synchronized(all) { all.add(entry.item) }
            }
            registerItems(cachedGlobal.map { it.item })
            publishMutex.withLock { publish(finished = false) }
        }
        // (v2.1.75) Instant local paint: known titles that
        // provably match, before any provider scan answers.
        val localGlobal = localGlobalFilterMatches(filter, query)
        if (localGlobal.isNotEmpty()) {
            val freshLocal = mutableListOf<HomeItem>()
            for ((item, score) in localGlobal) {
                val dk = item.providerName + "|" + item.id.ifBlank { item.url }
                if (!seenKeys.add(dk)) continue
                val unique = if (usedIds.add(item.id)) item
                    else item.copy(id = dk).also { usedIds.add(it.id) }
                scores[unique.id] = score
                freshLocal.add(unique)
            }
            if (freshLocal.isNotEmpty()) {
                synchronized(all) { all.addAll(freshLocal) }
                registerItems(freshLocal)
                publishMutex.withLock { publish(finished = false) }
            }
        }

        try {
            coroutineScope {
                // Bounded fan-out: 5 providers scan at once; inside a
                // provider its sequential delay is respected by
                // fetchFilterSourcePage, exactly like Home Filter.
                val sem = Semaphore(8) // (v2.1.43 perf) more providers scan at once
                val jobs = providers.map { provider ->
                    async {
                        sem.withPermit {
                            val scan = FilterScan(key + "|" + provider.key)
                            var guard = 0
                            while (!scan.done && guard++ < 10000) {
                                if (tok != searchFilterToken.get()) break
                                if (synchronized(all) { all.size } >= MAX_LIST_ITEMS) break
                                val batch = try {
                                    pullFilterMatches(
                                        filter, provider, scan,
                                        query = query, target = 30, maxSourcePages = 12,
                                        // 8 providers x 2 sources: the
                                        // all-provider scan stays bounded
                                        // while no provider crawls
                                        // section-by-section.
                                        sourceParallelism = 2,
                                        // (v2.1.38 perf) Publish each
                                        // source page at once; the
                                        // returned batch dedupes below.
                                        onBatch = { part ->
                                            val freshPart = mutableListOf<HomeItem>()
                                            for ((item, score) in part) {
                                                val dk = item.providerName + "|" +
                                                    item.id.ifBlank { item.url }
                                                if (!seenKeys.add(dk)) continue
                                                val unique = if (usedIds.add(item.id)) item
                                                    else item.copy(id = dk).also { usedIds.add(it.id) }
                                                scores[unique.id] = score
                                                freshPart.add(unique)
                                            }
                                            if (freshPart.isNotEmpty()) {
                                                synchronized(all) { all.addAll(freshPart) }
                                                registerItems(freshPart)
                                                scheduleTitleEnrichment(freshPart)
                                                publishMutex.withLock { publish(finished = false) }
                                            }
                                        },
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    // One provider failing never kills
                                    // the all-provider scan.
                                    break
                                }
                                if (batch.isEmpty()) {
                                    if (scan.done) break else continue
                                }
                                val fresh = mutableListOf<HomeItem>()
                                for ((item, score) in batch) {
                                    // Per-provider entries kept: dedupe
                                    // is provider+id, not title.
                                    val dk = item.providerName + "|" +
                                        item.id.ifBlank { item.url }
                                    if (!seenKeys.add(dk)) continue
                                    // Grid keys are item.id: make a
                                    // cross-provider id collision unique
                                    // without losing the entry.
                                    val unique = if (usedIds.add(item.id)) item
                                        else item.copy(id = dk).also { usedIds.add(it.id) }
                                    scores[unique.id] = score
                                    fresh.add(unique)
                                }
                                if (fresh.isNotEmpty()) {
                                    synchronized(all) { all.addAll(fresh) }
                                    registerItems(fresh)
                                    scheduleTitleEnrichment(fresh)
                                    publishMutex.withLock { publish(finished = false) }
                                }
                            }
                            synchronized(seenKeys) { doneProviders++ }
                            publishMutex.withLock { publish(finished = false) }
                        }
                    }
                }
                }
            if (tok == searchFilterToken.get()) publish(finished = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (tok == searchFilterToken.get()) publish(finished = true)
        }
    }

    // ---- recent searches (v2.1.29; `searchHistory` setting) ----

    /** Reads the stored history (JSONArray of strings via the store's
     * list read — same shape as providerOrder). Newest first. */
    fun refreshSearchHistory() {
        if (searchHistoryWritesPending > 0) return
        val stored = try {
            store.getSettingStringList("searchHistory", emptyList())
        } catch (e: Exception) {
            emptyList()
        }
        val seen = mutableSetOf<String>()
        val clean = stored.map { it.trim() }
            .filter { it.isNotBlank() && seen.add(it.lowercase()) }
            .take(10)
        _uiState.update { it.copy(searchHistory = clean) }
    }

    private fun persistSearchHistory(list: List<String>, previous: List<String>) {
        searchHistoryWritesPending++
        viewModelScope.launch(Dispatchers.IO) {
            try {
                callData(
                    "settingsSet",
                    JSONObject().put("key", "searchHistory").put("value", JSONArray(list)),
                )
                if (list != previous) onSettingsChanged?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Honest revert: the chips must not claim a save that failed.
                _uiState.update { it.copy(searchHistory = previous) }
            } finally {
                searchHistoryWritesPending--
            }
        }
    }

    /** Record ONLY on a search-result tap (never keystrokes, never a
     * popular/recent chip tap). Cap 10, case-insensitive dedupe,
     * newest first. Query text only — result scoping is untouched. */
    fun recordRecentSearch(query: String) {
        val q = query.trim()
        if (q.isBlank()) return
        val previous = _uiState.value.searchHistory
        val next = (listOf(q) + previous.filter { !it.equals(q, ignoreCase = true) }).take(10)
        if (next == previous) return
        _uiState.update { it.copy(searchHistory = next) }
        persistSearchHistory(next, previous)
    }

    fun clearRecentSearches() {
        val previous = _uiState.value.searchHistory
        if (previous.isEmpty()) return
        _uiState.update { it.copy(searchHistory = emptyList()) }
        persistSearchHistory(emptyList(), previous)
    }

    /** (v2.1.34) Details-page topic browsing: genre / cast / year /
     * alternate title tap opens a matching-content page from the
     * provider the details came from (selected-provider scope only,
     * like Home top search — never the global fan-out). Reuses the
     * List destination/screen; kind carries the topic type and
     * sectionName the query, so Back returns to Details. */
    fun openGenreSearch(genre: String) = openTopicList("genre", genre)

    fun openCastSearch(name: String) = openTopicList("cast", name)

    fun openYearSearch(year: String) = openTopicList("year", year)

    fun openAltTitleSearch(title: String) = openTopicList("title", title)

    private fun detailsProvider(): HomeProvider? {
        val item = _uiState.value.details?.item
        if (item != null) {
            // Exact registry provider only: fabricating a
            // provider from the item's apiName reintroduced
            // filtered inners into topic/type lists, and falling
            // back to the selected provider scanned the wrong
            // catalogue. No exact match = no list.
            // (Step1 S13) Tiered exactness: repoId+apiName,
            // then repoId+providerName, then a pluginName
            // match ONLY when it names a unique inner (the old
            // first-match scanned a sibling inner's catalogue
            // for genre/cast taps). Blank repoId: name matches
            // only when unique across repos.
            val all = _uiState.value.providers
            if (item.repoId.isNotBlank()) {
                val pool = all.filter { it.repoId == item.repoId }
                return pool.firstOrNull { it.name == item.apiName }
                    ?: pool.firstOrNull { it.name == item.providerName }
                    ?: pool.filter {
                        it.pluginName.isNotBlank() &&
                            (it.pluginName == item.providerName ||
                                it.pluginName == item.apiName)
                    }.singleOrNull()
            }
            return all.filter { it.name == item.apiName }.singleOrNull()
                ?: all.filter { it.name == item.providerName }.singleOrNull()
                ?: all.filter {
                    it.pluginName.isNotBlank() &&
                        (it.pluginName == item.providerName ||
                            it.pluginName == item.apiName)
                }.singleOrNull()
        }
        return selectedProvider()
    }

    private fun openTopicList(kind: String, query: String) {
        val q = query.trim()
        if (q.isBlank() || q.equals("null", ignoreCase = true)) return
        val provider = detailsProvider() ?: return
        navigateTo(
            BrowseDestination.List(kind = kind, providerKey = provider.key, sectionName = q),
        )
    }

    /** Type badge tap: this provider's Movies / Series list. */
    fun openTypeList(type: String) {
        val provider = detailsProvider() ?: return
        val kind = if (type.equals("series", ignoreCase = true)) "series" else "movies"
        navigateTo(BrowseDestination.List(kind = kind, providerKey = provider.key))
    }

    /** Provider row tap: this provider's featured content list. */
    fun openProviderList() {
        val provider = detailsProvider() ?: return
        navigateTo(BrowseDestination.List(kind = "trending", providerKey = provider.key))
    }

    // ---- details (movie + series in one screen) ----

    /** (v2.1.74) Details link prefetch: resolve the Play target's
     * links in the engine's background slot (TTL ~2.5 min, consumed
     * on play) while the user reads the page. Target = the episode
     * Play actually plays (resume episode, else first visible),
     * never a guessed episode. Fire-and-forget. */
    /** (v2.2.9) Arm the mirror warm; it fires only after the
     * Details page has revealed (see onDetailsRevealed). */
    private fun armWarmLinkPrefetch(parsed: DetailsData) {
        pendingWarm = parsed
        tryScheduleWarm()
    }

    /** DetailsScreen reveal signal (page painted together). */
    fun onDetailsRevealed(itemId: String) {
        revealedDetailsId = itemId
        tryScheduleWarm()
    }

    private fun tryScheduleWarm() {
        val pending = pendingWarm ?: return
        if (revealedDetailsId != pending.item.id) return
        val cur = _uiState.value.details ?: return
        if (cur.item.id != pending.item.id || cur.loading || cur.error != null) return
        warmScheduleJob?.cancel()
        warmScheduleJob = viewModelScope.launch {
            // Let the revealed frame + cast/provider images get
            // a head start; the user is reading, warm loses
            // nothing by starting half a second later.
            delay(50L)
            val still = pendingWarm ?: return@launch
            if (still.item.id != pending.item.id) return@launch
            val top = _uiState.value.backStack.lastOrNull()
            if (top !is BrowseDestination.Details || top.item.id != pending.item.id) {
                return@launch
            }
            val now = _uiState.value.details ?: return@launch
            if (now.item.id != pending.item.id || now.loading || now.error != null) {
                return@launch
            }
            pendingWarm = null
            fireWarmLinkPrefetch(still)
        }
    }

    private fun cancelPendingWarm() {
        warmScheduleJob?.cancel()
        warmScheduleJob = null
        pendingWarm = null
        // A warm already fired into the engine is cancelled
        // there too (queued newest + active slot). Play uses
        // cancelScheduledWarm instead: its fired warm is the
        // play's own slot.
        if (warmFireJob?.isActive == true || warmFireItemId != null) {
            warmFireJob?.cancel()
            warmFireJob = null
            warmFireItemId = null
            viewModelScope.launch(Dispatchers.IO) {
                try { callData("warmLinksCancel", JSONObject()) }
                catch (e: Exception) { }
            }
        }
    }

    private fun cancelScheduledWarm() {
        warmScheduleJob?.cancel()
        warmScheduleJob = null
        pendingWarm = null
    }

    private fun fireWarmLinkPrefetch(parsed: DetailsData) {
        warmFireJob?.cancel()
        warmFireItemId = parsed.item.id
        // (v2.2.8) CNC first-play fix: ONLY mirror providers
        // (CNC Verse inner) warm, once per process, links
        // discarded. All other providers keep the v2.1.95
        // background-off rule exactly. The engine re-checks
        // isMirrorParams before doing anything. (v2.2.9) Fired
        // only after the Details page revealed.
        warmFireJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                loadProgressRows()
                val target = playTargetEpisode(parsed)?.first
                val warmData = when {
                    parsed.item.type == "series" -> target?.data ?: ""
                    else -> parsed.episodes.firstOrNull()?.data?.ifBlank { null }
                        ?: parsed.data
                }
                if (warmData.isBlank()) return@launch
                val params = JSONObject()
                    .put("providerName", parsed.item.providerName)
                    .put("data", warmData)
                    .put("episodeData", warmData)
                    .put("url", parsed.item.url)
                    .put("title", parsed.item.title)
                    .put("type", parsed.item.type)
                // Repo identity: the item's own repoId, else
                // the matching provider row's — never a bare
                // name that another repo's same-named provider
                // could claim in the engine slot.
                val repoId = parsed.item.repoId.ifBlank {
                    _uiState.value.providers.firstOrNull {
                        it.name == parsed.item.providerName ||
                            it.name == parsed.item.apiName ||
                            it.pluginName == parsed.item.providerName
                    }?.repoId ?: ""
                }
                if (repoId.isNotBlank()) {
                    params.put("repoId", repoId)
                }
                target?.progressKey()?.takeIf { it.isNotBlank() }?.let {
                    params.put("ep", it)
                }
                // Exit/switch during loadProgressRows: this
                // title is no longer the open Details page.
                val top = _uiState.value.backStack.lastOrNull()
                if (top !is BrowseDestination.Details ||
                    top.item.id != parsed.item.id ||
                    _uiState.value.details?.item?.id != parsed.item.id
                ) {
                    return@launch
                }
                callData("warmLinks", params)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Prefetch only; play resolves for real.
            }
        }
    }

    private fun openDetailsData(item: HomeItem) {
        // (v2.2.9) A new title supersedes any armed warm.
        cancelPendingWarm()
        // Foreground Details supersedes the background details
        // prefetch batch (the tapped card's shared fetch, if
        // any, is a viewModelScope deferred and survives).
        detailsPrefetchJob?.cancel()
        if (revealedDetailsId != item.id) revealedDetailsId = null
        // Foreground priority: title enrichment + background
        // prefetch park while this details fetch (or the play that
        // follows) is in flight. Cleared on settle below
        // (owner-token checked, so a superseded fetch cannot lift
        // a newer open's gate).
        val fgToken = TitleEnricher.noteForegroundActivity()
        // (v2.1.93) Details heartbeat: 45 s one-shot expired while
        // reading, resuming titleProbe flood. Renew while this
        // title stays open; lapses after leaving.
        detailsGateJob?.cancel()
        detailsGateJob = viewModelScope.launch {
            while (true) {
                delay(20_000L)
                if (_uiState.value.details?.item?.id != item.id) break
                if (_uiState.value.backStack.lastOrNull() !is BrowseDestination.Details) break
                TitleEnricher.renewForegroundActivity()
            }
        }
        // (details speed) Fresh-cache paint across id forms: the
        // same title opened from Search/Library can carry the
        // providerName|url id while the cache holds apiName|url
        // (or reverse) — id-only lookup missed and refetched
        // the whole details. sameItem is the proven url+name
        // cross-match; the shown copy is rekeyed to this
        // destination's id so reveal/warm/progress all agree,
        // and seeded under it for the next direct hit.
        // A STALE (>10 min, or unknown-age) entry is NOT painted:
        // old cached synopsis/episodes/backdrop must not show
        // (owner order). It falls through to the instant paint
        // from the tapped card's known title/meta/poster below
        // while the details fetch fresh. A blank-url item cannot
        // fetch, so its cached copy is the only data and paints
        // at any age.
        val cachedEntry = cachedDetailsFor(item)
        val cachedRaw = cachedEntry?.second
        val cachedAgeMs = System.currentTimeMillis() -
            (cachedEntry?.let { detailsCacheAt[it.first] } ?: 0L)
        if (cachedRaw != null &&
            (cachedAgeMs < 10 * 60_000L || item.url.isBlank())
        ) {
            val cached = cachedRaw.withPreselectedSeason().let { c ->
                if (c.item.id != item.id) c.copy(item = c.item.copy(id = item.id)) else c
            }
            // No rekey copy: the entry stays under its identity
            // key; the painted copy above already carries this
            // destination's id for reveal/warm agreement.
            // (v2.9.4) Cached Details title must still heal
            // the originating card + duplicates; the old
            // early return never published it, so Back
            // showed the blank card forever.
            if (cached.item.title.isNotBlank()) {
                saveHealed(cached.item, cached.syn)
                if (cached.item.apiName.isNotBlank() &&
                    cached.item.apiName != cached.item.providerName
                ) {
                    saveHealed(
                        cached.item.copy(providerName = cached.item.apiName),
                        cached.syn,
                    )
                }
                applyTitleToState(cached.item)
                TitleEnricher.publishHealed(cached.item)
            }
            _uiState.update { it.copy(details = cached, detailsLoading = false) }
            viewModelScope.launch(Dispatchers.IO) { loadProgressRows() }
            prefetchTopicSearches(cached)
            // (v2.2.9) Details first: the server warm arms now
            // but still fires only after reveal.
            armWarmLinkPrefetch(cached)
            // (v2.1.92) Keep gate while on details: clearing here
            // resumed titleProbe flood against link prefetch.
            return
        }
        // Shimmer state from the feed item until the reveal gate
        // opens (DetailsScreen): loading=true until the parsed
        // details + similar row are published together below.
        val healedItem = applyHealed(item)
        val initial = DetailsData(
            item = healedItem,
            syn = healedSyn(healedItem),
            cast = emptyList(),
            episodes = emptyList(),
            seasonNames = emptyMap(),
            recommendations = emptyList(),
            genres = emptyList(),
            trailer = null,
            data = "",
            loading = healedItem.url.isNotBlank(),
            // (v2.2.6) Backdrop already known (feed/healed store):
            // hero loads from the first frame, in parallel with
            // the details fetch — not only after the reply.
            backgroundPoster = healedItem.backgroundPoster,
            fingerprint = fingerprintFor(
                healedItem, "", emptyList(), emptyList(), null,
                healedItem.url.isNotBlank(),
            ),
        )
        _uiState.update { it.copy(details = initial, detailsLoading = healedItem.url.isNotBlank()) }
        if (healedItem.url.isBlank()) {
            TitleEnricher.clearForegroundActivity(fgToken)
            return
        }
        detailsJob?.cancel()
        detailsJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                // Shared with any background prefetch of this card;
                // 45 s bound inside fetchDetailsShared.
                val data = fetchDetailsShared(healedItem)
                val parsedRaw = parseDetails(healedItem, data)
                // (v2.9.5) Proven title heals even if user
                // backed out during load — never discard it.
                if (parsedRaw.item.title.isNotBlank()) {
                    saveHealed(parsedRaw.item, parsedRaw.syn)
                    if (parsedRaw.item.apiName.isNotBlank() &&
                        parsedRaw.item.apiName != parsedRaw.item.providerName
                    ) {
                        saveHealed(
                            parsedRaw.item.copy(providerName = parsedRaw.item.apiName),
                            parsedRaw.syn,
                        )
                    }
                    applyTitleToState(parsedRaw.item)
                    TitleEnricher.publishHealed(parsedRaw.item)
                }
                if (_uiState.value.details?.item?.id != healedItem.id) return@launch
                // (v2.2.7) Season is preselected BEFORE publish
                // (parseDetails); only a real user/cached choice
                // (never the initial "all") overrides it, so the
                // episode list never reshuffles after reveal.
                val curSel = _uiState.value.details?.seasonSel
                val parsed = if (curSel != null && curSel != "all") {
                    parsedRaw.copy(seasonSel = curSel)
                } else {
                    parsedRaw
                }
                cacheDetails(healedItem, parsed)
                // (v2.8.9) Heal from Details success: a real
                // title/poster this open just proved is saved
                // to the healed store + painted on every card
                // surface, so the feed card never stays blank
                // after the user has seen its name here.
                if (parsed.item.title.isNotBlank()) {
                    saveHealed(parsed.item, parsed.syn)
                    if (parsed.item.apiName.isNotBlank() &&
                        parsed.item.apiName != parsed.item.providerName
                    ) {
                        saveHealed(
                            parsed.item.copy(providerName = parsed.item.apiName),
                            parsed.syn,
                        )
                    }
                    applyTitleToState(parsed.item)
                    TitleEnricher.publishHealed(parsed.item)
                }
                _uiState.update { it.copy(details = parsed, detailsLoading = false) }
                armWarmLinkPrefetch(parsed)
                prefetchTopicSearches(parsed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Honest error state + retry — never a fake
                // "No description / No cast / No episodes".
                if (_uiState.value.details?.item?.id == healedItem.id) {
                    _uiState.update {
                        it.copy(
                            details = initial.copy(
                                loading = false,
                                error = BrowseStrings.detailsLoadFailed(isBengali()),
                            ),
                            detailsLoading = false,
                        )
                    }
                }
            } finally {
                // (v2.1.92) Keep gate through details reading +
                // link prefetch; 45 s expiry or play note owns it.
            }
        }
        viewModelScope.launch(Dispatchers.IO) { loadProgressRows() }
    }

    /** (v2.1.29 Bug 21) Details error retry: drop the cached copy
     * and re-run the real fetch for the open title. */
    fun retryDetails() {
        val item = _uiState.value.details?.item ?: return
        titleEnricher.clearAttempts()
        val key = detailsKey(item)
        detailsCache.remove(key)
        detailsCacheAt.remove(key)
        // Id-form variants of the same title go too, so the
        // retry really refetches instead of repainting cache.
        for (k in detailsCache.keys.toList()) {
            val v = detailsCache[k] ?: continue
            if (sameItem(v.item, item)) {
                detailsCache.remove(k)
                detailsCacheAt.remove(k)
            }
        }
        openDetailsData(item)
    }

    private fun fingerprintFor(
        item: HomeItem, syn: String, cast: List<CastMember>, episodes: List<EpisodeRow>,
        trailer: String?, loading: Boolean,
        // (v2.1.34) Metadata tail (duration/rating/status/next-airing/
        // backdrop/synonyms/episode runtime+date) so a metadata-only
        // refresh is not fingerprint-skipped away.
        meta: String = "",
    ): String = listOf(
        item.title, syn, item.rating?.toString() ?: "", item.year, item.type.uppercase(),
        item.poster, item.mainUrl, if (trailer != null) "1" else "0",
        cast.size.toString(), episodes.size.toString(), loading.toString(),
        meta,
    ).joinToString("|")

    /** (v2.1.30) Literal "null" string in provider data is absent,
     * never displayed (owner Details screenshot: "null" under every
     * episode title). JSON null is already handled by str(); this
     * covers the word itself arriving as a string value. */
    private fun cleanNull(v: String): String =
        if (v.trim().equals("null", ignoreCase = true) ||
            v.trim().equals("Untitled", ignoreCase = true)
        ) "" else v

    /** (v2.1.34) Clean string field: JSON null / literal "null" / blank
     * all read as "" (= absent, hidden in UI). */
    private fun cleanField(d: JSONObject, key: String): String =
        if (d.isNull(key)) "" else cleanNull(d.str(key, "")).trim()

    /** (v2.1.34) Runtime minutes. Engine convention is minutes; a value
     * past a day can only be seconds from a sloppy provider, so it is
     * converted rather than shown as a fake 40-hour runtime. */
    private fun runtimeMin(d: JSONObject, key: String): Int? {
        if (d.isNull(key)) return null
        val v = d.optInt(key, 0)
        if (v <= 0) return null
        return if (v > 1440) (v / 60).takeIf { it > 0 } else v
    }

    /** (v2.1.34) Epoch-ms date. Episode `date` is ms (addDate), while
     * nextAiring `unixTime` is seconds — accept either by magnitude. */
    private fun epochMs(v: Long): Long? {
        if (v <= 0L) return null
        val ms = if (v < 100_000_000_000L) v * 1000L else v
        return ms.takeIf { formatAirDate(it) != null }
    }

    private fun parseDetails(
        base: HomeItem,
        d: JSONObject,
    ): DetailsData {
        // (v2.1.96) "More Like This" removed (owner order, faster
        // Details): recommendations are no longer parsed, enriched
        // or shown. DetailsData.recommendations stays as an
        // always-empty field so heal paths need no churn.
        var item = base
        val plot = cleanNull(d.str("plot", ""))
        val rating = if (d.isNull("rating")) base.rating else d.optDouble("rating").takeIf { !it.isNaN() }
        val year = if (d.isNull("year")) base.year else cleanNull(d.str("year", base.year))
        var title = cleanNull(base.title)
        if (title.isBlank()) title = titleFromDetailsJson(d)
        // (v2.1.34) Details poster is real metadata too: fill a blank
        // feed poster from it (never overwrite a real feed poster).
        val poster = item.poster.ifBlank { cleanField(d, "poster") }
        // (v2.1.43) Merge posterHeaders from the reply: parseDetails
        // discarded them, so a hotlink-protected details poster
        // (Referer-gated CDN) painted blank even though the engine
        // sent the headers. Reply headers win per-key; feed headers
        // the reply omits are kept.
        val replyHeaders = parsePosterHeaders(d)
        val posterHeaders = if (replyHeaders.isEmpty()) item.posterHeaders
            else item.posterHeaders + replyHeaders
        item = item.copy(
            title = title, rating = rating, year = year, poster = poster,
            posterHeaders = posterHeaders,
        )
        val episodes = mutableListOf<EpisodeRow>()
        val epArr = d.optJSONArray("episodes")
        if (epArr != null) {
            for (i in 0 until epArr.length()) {
                val e = epArr.optJSONObject(i) ?: continue
                episodes.add(
                    EpisodeRow(
                        data = e.str("data", ""),
                        name = cleanNull(e.str("name", "")),
                        season = if (e.isNull("season")) null else e.optInt("season"),
                        episode = if (e.isNull("episode")) null else e.optInt("episode"),
                        posterUrl = e.str("posterUrl", ""),
                        score = if (e.isNull("score")) null else e.optDouble("score").takeIf { !it.isNaN() },
                        description = cleanNull(e.str("description", "")),
                        dub = cleanField(e, "dub").ifBlank { null },
                        // (v2.1.34) Real per-episode runtime + air date,
                        // previously dropped here.
                        runTimeMin = runtimeMin(e, "runTime"),
                        dateMs = if (e.isNull("date")) null else epochMs(e.optLong("date", 0L)),
                    ),
                )
            }
        }
        val seasonNames = mutableMapOf<Int, String>()
        val snArr = d.optJSONArray("seasonNames")
        if (snArr != null) {
            for (i in 0 until snArr.length()) {
                val s = snArr.optJSONObject(i) ?: continue
                seasonNames[s.optInt("season", 0)] = cleanNull(s.str("name", ""))
            }
        }
        // Type correction (v2.1.12): truth = the details episode list.
        var correctedType = item.type
        if (item.type == "series" && episodes.size == 1 && !hasRealEpisodes(episodes, item.title)) {
            correctedType = "movie"
        } else if (item.type == "movie" && hasRealEpisodes(episodes, item.title)) {
            correctedType = "series"
        }
        if (correctedType != item.type) item = item.copy(type = correctedType)
        val cast = mutableListOf<CastMember>()
        val castArr = d.optJSONArray("cast")
        if (castArr != null) {
            for (i in 0 until castArr.length()) {
                val c = castArr.optJSONObject(i) ?: continue
                val name = cleanNull(c.str("name", ""))
                if (name.isBlank()) continue
                // (v2.1.23 Fix 8) JSON null is NOT the fallback for
                // optString on Android: the framework org.json returns
                // the literal "null" for JSONObject.NULL (the bundled
                // org.json:json jar's NULL check is shadowed by the
                // framework class at runtime). Guard like score /
                // trailer in this file, so a null image/role becomes "".
                cast.add(
                    CastMember(
                        name,
                        cleanField(c, "image"),
                        cleanField(c, "role"),
                    ),
                )
            }
        }
        val genres = mutableListOf<String>()
        val tagArr = d.optJSONArray("tags")
        if (tagArr != null) {
            for (i in 0 until tagArr.length()) {
                val g = cleanNull(tagArr.str(i, "")).trim()
                if (g.isNotBlank() && genres.none { it.equals(g, ignoreCase = true) }) genres.add(g)
            }
        }
        val trailer = cleanField(d, "trailer").ifBlank { null }
        val data = if (d.isNull("data")) "" else d.str("data", "")
        // (v2.1.34) Full real metadata. Every field is optional in the
        // engine reply: absent/blank/"null" stays absent and the
        // screen hides it — nothing is invented.
        val durationMin = runtimeMin(d, "duration")
        val contentRating = cleanField(d, "contentRating")
        val comingSoon = if (d.isNull("comingSoon")) false
            else d.optBoolean("comingSoon", false) ||
                cleanField(d, "comingSoon").equals("true", ignoreCase = true)
        // String ("Completed") or, defensively, an object {name|status}
        // — never the object's JSON text.
        val showStatusObj = d.optJSONObject("showStatus")
        val showStatusRaw = if (showStatusObj != null) {
            cleanField(showStatusObj, "name").ifBlank { cleanField(showStatusObj, "status") }
        } else {
            cleanField(d, "showStatus")
        }
        val showStatus = when (showStatusRaw.lowercase()) {
            "completed", "complete", "finished" -> "Completed"
            "ongoing", "airing", "returning" -> "Ongoing"
            else -> showStatusRaw
        }
        val backgroundPoster = cleanField(d, "backgroundPosterUrl")
            .ifBlank { cleanField(d, "backgroundPoster") }
            .ifBlank { base.backgroundPoster }
        if (backgroundPoster.isNotBlank() && item.backgroundPoster != backgroundPoster) {
            item = item.copy(backgroundPoster = backgroundPoster)
        }
        val logoUrl = cleanField(d, "logoUrl")
        val synonyms = mutableListOf<String>()
        fun addSynonym(v: String) {
            val t = v.trim()
            if (t.isBlank() || t.equals("null", ignoreCase = true)) return
            if (t.equals(item.title, ignoreCase = true)) return
            if (synonyms.none { it.equals(t, ignoreCase = true) }) synonyms.add(t)
        }
        addSynonym(cleanField(d, "engName"))
        addSynonym(cleanField(d, "japName"))
        val synArr = d.optJSONArray("synonyms")
        if (synArr != null) {
            for (i in 0 until synArr.length()) addSynonym(cleanNull(synArr.str(i, "")))
        }
        // Next airing: {episode, season, unixTime} (seconds). Show
        // only the parts that are real.
        var nextAiringText = ""
        val na = d.optJSONObject("nextAiring")
        if (na != null) {
            val naEp = if (na.isNull("episode")) null else na.optInt("episode").takeIf { it > 0 }
            val naSeason = if (na.isNull("season")) null else na.optInt("season").takeIf { it > 0 }
            val naMs = epochMs(
                when {
                    !na.isNull("unixTime") -> na.optLong("unixTime", 0L)
                    !na.isNull("unixTimeMs") -> na.optLong("unixTimeMs", 0L)
                    !na.isNull("time") -> na.optLong("time", 0L)
                    else -> 0L
                },
            )
            val se = listOfNotNull(
                naSeason?.let { "S$it" },
                naEp?.let { "E$it" },
            ).joinToString(" ")
            val dateText = formatAirDate(naMs)
            nextAiringText = when {
                se.isNotBlank() && dateText != null -> "Next episode: $se • $dateText"
                se.isNotBlank() -> "Next episode: $se"
                dateText != null -> "Next episode • $dateText"
                else -> ""
            }
        }
        // Persist the heal + type correction (native healed-titles store).
        saveHealed(item, plot, correctedType)
        if (correctedType != base.type || title != base.title) {
            titles[item.id] = item
        }
        val meta = listOf(
            durationMin?.toString() ?: "", contentRating, comingSoon.toString(),
            showStatus, nextAiringText, backgroundPoster, logoUrl,
            synonyms.joinToString(","), genres.joinToString(","),
            episodes.sumOf { it.runTimeMin ?: 0 }.toString(),
            episodes.count { it.dateMs != null }.toString(),
            episodes.count { it.score != null }.toString(),
        ).joinToString("|")
        val fp = fingerprintFor(item, plot, cast, episodes, trailer, false, meta)
        return DetailsData(
            item = item, syn = plot, cast = cast, episodes = episodes,
            // (v2.2.7) First real season selected in the parsed
            // data itself — the old post-publish effect flipped
            // "all" -> Season 1 after the page was already up,
            // reshuffling the episode list under the user.
            seasonSel = preselectedSeason(correctedType, episodes),
            seasonNames = seasonNames, recommendations = emptyList(), genres = genres,
            trailer = trailer, data = data, loading = false, fingerprint = fp,
            durationMin = durationMin,
            contentRating = contentRating,
            comingSoon = comingSoon,
            showStatus = showStatus,
            nextAiringText = nextAiringText,
            backgroundPoster = backgroundPoster,
            logoUrl = logoUrl,
            synonyms = synonyms,
        )
    }

    /** (v2.2.7) First real season for a series, else "all". */
    private fun preselectedSeason(type: String, episodes: List<EpisodeRow>): String =
        if (type == "series" && episodes.isNotEmpty()) {
            episodes.mapNotNull { it.season }.minOrNull()?.toString() ?: "other"
        } else {
            "all"
        }

    /** (v2.2.7) Apply the preselect to a cached copy that still
     *  carries the initial "all" (cached before this build in the
     *  same process); a real cached choice is preserved. */
    private fun DetailsData.withPreselectedSeason(): DetailsData =
        if (seasonSel == "all") {
            copy(seasonSel = preselectedSeason(item.type, episodes))
        } else {
            this
        }

    fun setDetailsSeason(sel: String) {
        val cur = _uiState.value.details ?: return
        _uiState.update { it.copy(details = cur.copy(seasonSel = sel)) }
    }

    /** Episodes visible for the current season filter. */
    fun episodesForSeason(details: DetailsData): List<EpisodeRow> {
        val sel = details.seasonSel
        if (sel == "all") return details.episodes
        if (sel == "other") return details.episodes.filter { it.season == null }
        val n = sel.toIntOrNull() ?: return details.episodes
        return details.episodes.filter { it.season == n }
    }

    /** Seasons present in the episode list (sorted numeric) + whether null-season rows exist. */
    fun seasonOptions(details: DetailsData): List<String> {
        val seasons = details.episodes.mapNotNull { it.season }.distinct().sorted()
        val opts = mutableListOf<String>()
        opts.add("all")
        seasons.forEach { opts.add(it.toString()) }
        if (details.episodes.any { it.season == null }) opts.add("other")
        return opts
    }

    /** Trailer → synthetic title via the native Play path (progress never pollutes the real title). */
    fun playTrailer() {
        TitleEnricher.noteForegroundActivity()
        val details = _uiState.value.details ?: return
        val trailer = details.trailer ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData(
                    "links",
                    JSONObject().put("url", trailer).put("providerName", details.item.providerName)
                        .put("title", details.item.title),
                )
                val links = data.optJSONArray("links")
                if (links == null || links.length() == 0) {
                    showToast(BrowseStrings.TRAILER_FAILED)
                    return@launch
                }
                val synthetic = HomeItem(
                    id = "trailer-${details.item.id}",
                    title = ZaynI18n.t("Trailer — \$arg0", null, "arg0" to details.item.title),
                    type = "movie",
                    poster = details.item.poster,
                    year = details.item.year,
                    rating = null,
                    url = trailer,
                    apiName = details.item.apiName,
                    providerName = details.item.providerName,
                    mainUrl = details.item.mainUrl,
                )
                onNavigate(BrowseNav.Play(synthetic, 0))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(BrowseStrings.TRAILER_FAILED)
            }
        }
    }

    /** (v2.1.29 Bug 12) The episode the Details Play button LABELS —
     * and therefore the episode Play must play: the resume episode
     * when one has real progress, else the first episode of the
     * VISIBLE season. Returns the row + its index in the full list
     * (the BrowseNav.Play episodes seam). Null for movies / no list. */
    fun playTargetEpisode(details: DetailsData): Pair<EpisodeRow, Int>? {
        if (details.item.type != "series" || details.episodes.isEmpty()) return null
        val item = details.item
        // Resume episode: newest progress row for this title with a
        // real, unfinished position and an episode key.
        var resumeEpNum: Int? = null
        var resumeSeason: Int? = null
        var resumeAt = -1L
        for (p in progressRows) {
            // (Step1 S1) Shared identity matcher: a blank-url
            // row no longer matches any title from the same
            // provider, and repo/api (when present) must agree.
            if (!progressRowMatches(p, item)) continue
            val ep = p.str("ep", "")
            // (v2.1.43 season fix) "S<season>E<n>" is the key now;
            // legacy "E<n>" rows carry no season (season stays null
            // and the visible-season preference below applies).
            val seMatch = Regex("^S(\\d+)E(\\d+)$").matchEntire(ep)
            val num = seMatch?.groupValues?.get(2)?.toIntOrNull()
                ?: ep.removePrefix("E").toIntOrNull() ?: continue
            if (seMatch == null && !ep.startsWith("E")) continue
            val seasonNum = seMatch?.groupValues?.get(1)?.toIntOrNull()
            val pos = p.optInt("posSec", 0)
            val dur = p.optInt("durSec", 0)
            if (pos <= 10) continue
            if (dur > 0 && pos >= dur - 30) continue
            val at = p.optLong("updatedAt", 0)
            if (at >= resumeAt) {
                resumeAt = at
                resumeEpNum = num
                resumeSeason = seasonNum
            }
        }
        val visible = episodesForSeason(details)
        if (resumeEpNum != null) {
            // (v2.1.43 season fix) A season-keyed resume row names
            // its exact episode — never another season's same-number
            // row. Legacy season-less rows keep the visible-season
            // preference.
            val target = if (resumeSeason != null) {
                details.episodes.firstOrNull {
                    it.season == resumeSeason && it.episode == resumeEpNum
                }
            } else {
                visible.firstOrNull { it.episode == resumeEpNum }
                    ?: details.episodes.firstOrNull { it.episode == resumeEpNum }
            }
            if (target != null) return target to details.episodes.indexOf(target)
        }
        val first = visible.firstOrNull() ?: details.episodes.first()
        return first to details.episodes.indexOf(first)
    }

    /** Details Play: plays exactly the labelled episode (Bug 12) and
     * passes the full episode list + index through the seam. */
    /** (details speed) Instant paint makes Play/Download
     * tappable while a series' details still load; queue the
     * tap until the real episode list lands instead of
     * playing/downloading with no episode data (movie Play
     * needs no queue — the engine loads the page itself,
     * cache/in-flight shared with the details fetch). */
    private var pendingDetailsActionJob: Job? = null
    private fun queueAfterDetailsLoad(itemId: String, action: () -> Unit) {
        pendingDetailsActionJob?.cancel()
        pendingDetailsActionJob = viewModelScope.launch {
            var waitedMs = 0L
            while (waitedMs < 120_000L) {
                val cur = _uiState.value.details
                if (cur == null || cur.item.id != itemId) return@launch
                if (!cur.loading) {
                    if (cur.error == null) action()
                    return@launch
                }
                delay(100L)
                waitedMs += 100L
            }
        }
    }

    fun playDetails(forceExternal: Boolean = false, fromBeginning: Boolean = false) {
        val loadingDetails = _uiState.value.details
        if (loadingDetails != null && loadingDetails.loading &&
            loadingDetails.item.type == "series"
        ) {
            queueAfterDetailsLoad(loadingDetails.item.id) {
                playDetails(forceExternal, fromBeginning)
            }
            return
        }
        // (v2.2.9) Play supersedes a scheduled warm; a warm
        // already fired is joined/consumed by the engine.
        cancelScheduledWarm()
        // Foreground priority: enrichment parks while links load.
        TitleEnricher.noteForegroundActivity()
        val details = _uiState.value.details ?: return
        val item = details.item
        val target = playTargetEpisode(details)
        if (target != null) {
            val (ep, index) = target
            val epKey = ep.progressKey()
            onNavigate(
                BrowseNav.Play(
                    item,
                    if (fromBeginning) 0 else resumeSecFor(item, epKey),
                    ep.data.ifBlank { null }, epKey,
                    episodes = details.episodes, episodeIndex = index,
                    forceExternal = forceExternal,
                ),
            )
        } else {
            onNavigate(
                BrowseNav.Play(
                    item,
                    if (fromBeginning) 0 else resumeSecFor(item, ""),
                    // (v2.1.55 Castle no_links) Movie Play dropped the
                    // details dataUrl the engine had just produced, so
                    // play re-loaded the page (cache-served) to get
                    // the same data back — source=fresh in the log.
                    // Pass the real data through like episodes do;
                    // a series with no episode rows keeps null (its
                    // details.data is the series page URL, not an
                    // episode's loadLinks input).
                    episodeData = if (item.type == "series") null
                        else details.episodes.firstOrNull()?.data?.ifBlank { null }
                            ?: details.data.ifBlank { null },
                    forceExternal = forceExternal,
                ),
            )
        }
    }

    // ---- (v2.1.38) Episode / season / movie downloads ----
    // Owner order 2026-12-16: every episode/part individually
    // downloadable, whole season in one tap, and movie download with
    // clear server/quality choice + progress/state. Engine queue
    // already existed (MAX_CONCURRENT=2, queued rows pumped oldest
    // first); what was missing was per-episode entry points, season
    // queueing, and any state on Details (the old Download button
    // silently queued only the FIRST episode).

    fun episodeDownloadKey(ep: EpisodeRow): String =
        "${ep.season ?: -1}|${ep.episode ?: -1}|${ep.data.hashCode()}"

    private fun episodeSeLabel(ep: EpisodeRow): String {
        val se = listOfNotNull(ep.season?.let { "S$it" }, ep.episode?.let { "E$it" })
            .joinToString(" ")
        return se.ifBlank { ep.name.ifBlank { "Episode" } }
    }

    private fun episodeDownloadTitle(item: HomeItem, ep: EpisodeRow): String =
        "${item.title} ${episodeSeLabel(ep)}".trim()

    /** Same deterministic id the engine derives in downloadStart
     * (SHA-256 of title|url|episodeData, first 16 hex, "dl-" prefix),
     * so Details can match its episodes to engine download rows. */
    private fun downloadIdFor(title: String, url: String, episodeData: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$title|$url|$episodeData".toByteArray(Charsets.UTF_8))
        return "dl-" + digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    /** Refresh per-episode/movie states from the engine `downloads`
     * arm. Legacy first-episode rows (pre-v2.1.38 title-only id) are
     * matched too, so an old download still shows on its episode. */
    private suspend fun refreshDetailsDownloads() {
        val details = _uiState.value.details ?: return
        val item = details.item
        val data = try {
            callData("downloads", JSONObject())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        val rows = HashMap<String, JSONObject>()
        val arr = data.optJSONArray("items") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            rows[o.str("id", "")] = o
        }
        fun stateOf(id: String): EpisodeDownloadState? {
            val o = rows[id] ?: return null
            return EpisodeDownloadState(
                id = id,
                status = o.str("status", ""),
                pct = o.optInt("progressPct", o.optInt("pct", 0)),
                downloadedBytes = o.optLong("downloadedBytes", 0L),
                totalBytes = o.optLong("totalBytes", -1L),
                error = o.str("errorDetail", "").ifBlank { o.str("error", "") },
            )
        }
        val map = HashMap<String, EpisodeDownloadState>()
        stateOf(downloadIdFor(item.title, item.url, ""))?.let { map["movie"] = it }
        details.episodes.forEachIndexed { index, ep ->
            val id = downloadIdFor(episodeDownloadTitle(item, ep), item.url, ep.data)
            var st = stateOf(id)
            if (st == null && index == 0) {
                st = stateOf(downloadIdFor(item.title, item.url, ep.data))
            }
            if (st != null) map[episodeDownloadKey(ep)] = st
        }
        // Only publish when Details still shows the same title.
        if (_uiState.value.details?.item?.url == item.url) {
            _uiState.update { it.copy(episodeDownloads = map) }
        }
    }

    /** Poll download states while Details is visible and anything is
     * active (2 s, same cadence as the Downloads screen). */
    fun startDetailsDownloadPolling() {
        detailsDownloadPollJob?.cancel()
        detailsDownloadPollJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                refreshDetailsDownloads()
                val st = _uiState.value
                val active = st.episodeDownloads.values.any {
                    it.status == "downloading" || it.status == "queued"
                } || st.seasonDownload?.active == true
                if (!active) break
                delay(2_000L)
            }
        }
    }

    fun stopDetailsDownloadPolling() {
        detailsDownloadPollJob?.cancel()
        detailsDownloadPollJob = null
    }

    /** Queue ONE episode. Returns true when queued/resumed/already
     * present, false on a real failure (season loop counts those). */
    private suspend fun queueEpisodeDownload(
        details: DetailsData,
        ep: EpisodeRow,
        toast: Boolean,
        server: String = "",
        qualityLabel: String = "",
    ): Boolean {
        val item = details.item
        val key = episodeDownloadKey(ep)
        val existing = _uiState.value.episodeDownloads[key]
        when (existing?.status) {
            "done" -> {
                if (toast) showToast(BrowseStrings.dlAlready(isBengali()))
                return true
            }
            "downloading", "queued" -> return true
            "paused" -> {
                return try {
                    callData(
                        "downloadControl",
                        JSONObject().put("id", existing.id).put("action", "resume"),
                    )
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
            }
        }
        val dlKey = "${item.url}|${item.providerName}|$key"
        if (!downloadInFlight.add(dlKey)) return true
        // Instant honest queued paint on tap; refresh replaces
        // it with the real row, failure removes it below.
        val optimisticId = downloadIdFor(episodeDownloadTitle(item, ep), item.url, ep.data)
        _uiState.update { st ->
            if (st.details?.item?.url != item.url) st
            else st.copy(
                episodeDownloads = st.episodeDownloads + (key to EpisodeDownloadState(
                    id = optimisticId, status = "queued", pct = 0,
                    downloadedBytes = 0L, totalBytes = -1L,
                )),
            )
        }
        return try {
            val params = JSONObject()
                .put("title", episodeDownloadTitle(item, ep))
                .put("groupTitle", item.title)
                .put("url", item.url)
                .put("type", "series")
                .put("providerName", item.providerName)
                .put("poster", ep.posterUrl.ifBlank { item.poster })
                .put("episodeData", ep.data)
                .put("episodeName", ep.name)
            if (item.repoId.isNotBlank()) params.put("repoId", item.repoId)
            // (v2.8.9) Chosen server/quality from the sheet.
            if (server.isNotBlank()) params.put("server", server)
            if (qualityLabel.isNotBlank() && qualityLabel != "Auto") {
                params.put("quality", qualityLabel)
            }
            ep.season?.let { params.put("season", it) }
            ep.episode?.let { params.put("episode", it) }
            callData("downloadStart", params)
            if (toast) {
                showToast(
                    ZaynI18n.t("\$arg0 queued for download", "\$arg0 ডাউনলোডে যোগ হয়েছে", "arg0" to (episodeSeLabel(ep))),
                )
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.update { st ->
                val cur = st.episodeDownloads[key]
                if (cur?.id == optimisticId && cur.status == "queued") {
                    st.copy(episodeDownloads = st.episodeDownloads - key)
                } else st
            }
            if (toast) {
                showToast(e.message?.ifBlank { null } ?: BrowseStrings.DOWNLOAD_FAILED)
            }
            false
        } finally {
            downloadInFlight.remove(dlKey)
        }
    }

    /** Per-episode download button: server + quality sheet
     * (v2.8.9; was a silent direct queue at the setting's
     * quality). Done/active/paused keep their direct paths. */
    fun downloadEpisode(ep: EpisodeRow) {
        val details = _uiState.value.details ?: return
        val existing = _uiState.value.episodeDownloads[episodeDownloadKey(ep)]
        when (existing?.status) {
            "done" -> {
                showToast(BrowseStrings.dlAlready(isBengali()))
                return
            }
            "downloading", "queued" -> {
                showToast(
                    ZaynI18n.t("Already downloading — see Downloads", "ডাউনলোড চলছে — Downloads-এ দেখুন"),
                )
                return
            }
            "paused" -> {
                viewModelScope.launch(Dispatchers.IO) {
                    queueEpisodeDownload(details, ep, toast = true)
                    startDetailsDownloadPolling()
                }
                return
            }
        }
        openDownloadSheet(kind = "episode", ep = ep)
    }

    /** Pause/resume/cancel/retry one episode from its row. */
    fun controlEpisodeDownload(ep: EpisodeRow, action: String) {
        val st = _uiState.value.episodeDownloads[episodeDownloadKey(ep)] ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                callData(
                    "downloadControl",
                    JSONObject().put("id", st.id).put("action", action),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(BrowseStrings.DOWNLOAD_FAILED)
            }
            startDetailsDownloadPolling()
        }
    }

    /** Whole visible season in one tap: episodes are queued in
     * order (E1, E2, …); the engine downloads 2 at a time and the
     * rest wait visibly in queue. Already done/active episodes are
     * skipped, paused ones resumed, failed ones retried. Adding can
     * be cancelled — episodes already queued stay queued. */
    fun downloadSeason() {
        val details = _uiState.value.details ?: return
        if (seasonDownloadJob?.isActive == true) return
        val episodes = episodesForSeason(details)
        if (episodes.isEmpty()) return
        // (v2.8.9) Quality sheet first (options from the
        // season's first episode; the chosen quality applies
        // to every episode, server stays per-episode best).
        openDownloadSheet(kind = "season", ep = episodes.first())
    }

    private fun runSeasonDownload(qualityLabel: String) {
        val details = _uiState.value.details ?: return
        if (seasonDownloadJob?.isActive == true) return
        val episodes = episodesForSeason(details)
        if (episodes.isEmpty()) return
        val label = when (details.seasonSel) {
            "all" -> BrowseStrings.ALL_SEASONS
            "other" -> BrowseStrings.OTHER_EPISODES
            else -> BrowseStrings.seasonLabel(details.seasonSel.toIntOrNull() ?: 1)
        }
        seasonDownloadJob = viewModelScope.launch(Dispatchers.IO) {
            refreshDetailsDownloads()
            var added = 0
            var skipped = 0
            var failed = 0
            _uiState.update {
                it.copy(
                    seasonDownload = SeasonDownloadUi(
                        active = true, label = label, total = episodes.size,
                        added = 0, skipped = 0, failed = 0, currentLabel = "",
                    ),
                )
            }
            startDetailsDownloadPolling()
            try {
                for (ep in episodes) {
                    val before = _uiState.value.episodeDownloads[episodeDownloadKey(ep)]?.status
                    _uiState.update { st ->
                        st.copy(
                            seasonDownload = st.seasonDownload?.copy(
                                currentLabel = episodeSeLabel(ep),
                                added = added, skipped = skipped, failed = failed,
                            ),
                        )
                    }
                    val ok = queueEpisodeDownload(
                        details, ep, toast = false,
                        qualityLabel = qualityLabel,
                    )
                    when {
                        !ok -> failed++
                        before == "done" || before == "downloading" || before == "queued" -> skipped++
                        else -> added++
                    }
                    refreshDetailsDownloads()
                }
                showToast(BrowseStrings.seasonQueued(added, failed, isBengali()))
            } catch (e: CancellationException) {
                showToast(
                    ZaynI18n.t("Stopped adding — queued episodes will still download", "যোগ করা থামানো হয়েছে — যোগ হওয়াগুলো ডাউনলোড হবে"),
                )
                throw e
            } finally {
                _uiState.update { st ->
                    st.copy(
                        seasonDownload = st.seasonDownload?.copy(
                            active = false, added = added,
                            skipped = skipped, failed = failed, currentLabel = "",
                        ),
                    )
                }
                startDetailsDownloadPolling()
            }
        }
    }

    fun cancelSeasonDownload() {
        seasonDownloadJob?.cancel()
    }

    // ---- movie download: server + quality choice sheet ----

    private var sheetEpisode: EpisodeRow? = null

    fun openMovieDownloadSheet() {
        val details = _uiState.value.details ?: return
        val existing = _uiState.value.episodeDownloads["movie"]
        if (existing?.status == "done") {
            showToast(BrowseStrings.dlAlready(isBengali()))
            return
        }
        if (existing?.status == "downloading" || existing?.status == "queued") {
            showToast(
                ZaynI18n.t("Already downloading — see Downloads", "ডাউনলোড চলছে — Downloads-এ দেখুন"),
            )
            return
        }
        openDownloadSheet(kind = "movie", ep = null)
    }

    /** (v2.8.9) One server+quality sheet for movie, episode
     * and season. Episode/season options resolve that
     * episode's real links (incl. HLS variant heights). */
    private fun openDownloadSheet(kind: String, ep: EpisodeRow?) {
        val details = _uiState.value.details ?: return
        val item = details.item
        sheetEpisode = ep
        val label = when (kind) {
            "episode" -> ep?.let { episodeSeLabel(it) } ?: ""
            "season" -> when (details.seasonSel) {
                "all" -> BrowseStrings.ALL_SEASONS
                "other" -> BrowseStrings.OTHER_EPISODES
                else -> BrowseStrings.seasonLabel(
                    details.seasonSel.toIntOrNull() ?: 1,
                )
            }
            else -> ""
        }
        _uiState.update {
            it.copy(
                movieDownloadSheet = MovieDownloadSheetUi(
                    loading = true, kind = kind, titleLabel = label,
                ),
            )
        }
        movieSheetJob?.cancel()
        movieSheetJob = viewModelScope.launch(Dispatchers.IO) {
            // Stream usable options as servers arrive: poll the
            // engine snapshot while the full collection runs, so
            // the sheet is usable at once instead of after the
            // whole loadLinks + grace. Selection is preserved.
            val poller = launch {
                while (true) {
                    delay(400L)
                    val partial = try {
                        callData(
                            "linksPartial",
                            JSONObject()
                                .put("url", item.url)
                                .put("providerName", item.providerName)
                                .put("title", item.title)
                                .apply {
                                    if (ep != null && ep.data.isNotBlank()) {
                                        put("episodeData", ep.data)
                                    }
                                },
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    } ?: continue
                    val opts = parseDownloadOptions(partial, item.providerName)
                    if (opts.isEmpty()) continue
                    _uiState.update { st ->
                        val sheet = st.movieDownloadSheet ?: return@update st
                        if (!sheet.loading || sheet.starting) return@update st
                        val keepSource = sheet.selectedSource
                            .takeIf { src -> opts.any { it.source == src } }
                            ?: opts.first().source
                        val keepQuality = sheet.selectedQuality
                            .takeIf { q -> q > 0 && opts.any { it.source == keepSource && it.quality == q } }
                            ?: opts.filter { it.source == keepSource }.maxOf { it.quality }
                        st.copy(
                            movieDownloadSheet = sheet.copy(
                                options = opts,
                                selectedSource = keepSource,
                                selectedQuality = keepQuality,
                            ),
                        )
                    }
                }
            }
            try {
                val params = JSONObject()
                    .put("url", item.url)
                    .put("providerName", item.providerName)
                    .put("title", item.title)
                    .put("streamOptions", true)
                // Known Details data: skip the duplicate provider
                // load() the engine otherwise repeats.
                if (details.data.isNotBlank()) params.put("data", details.data)
                if (ep != null && ep.data.isNotBlank()) {
                    params.put("episodeData", ep.data)
                }
                if (item.repoId.isNotBlank()) params.put("repoId", item.repoId)
                val data = callData("links", params)
                val options = parseDownloadOptions(data, item.providerName)
                if (options.isEmpty()) {
                    _uiState.update { st ->
                        val cur = st.movieDownloadSheet
                        if (cur == null || cur.starting) st
                        else st.copy(
                            movieDownloadSheet = MovieDownloadSheetUi(
                                loading = false,
                                error = BrowseStrings.dlNoLinks(isBengali()),
                                kind = cur.kind, titleLabel = cur.titleLabel,
                            ),
                        )
                    }
                    return@launch
                }
                _uiState.update { st ->
                    val sheet = st.movieDownloadSheet
                    if (sheet == null || sheet.starting) return@update st
                    val keepSource = sheet?.selectedSource
                        ?.takeIf { src -> options.any { it.source == src } }
                        ?: options.first().source
                    val keepQuality = sheet?.selectedQuality
                        ?.takeIf { q -> q > 0 && options.any { it.source == keepSource && it.quality == q } }
                        ?: options.filter { it.source == keepSource }.maxOf { it.quality }
                    st.copy(
                        movieDownloadSheet = MovieDownloadSheetUi(
                            loading = false, options = options,
                            selectedSource = keepSource,
                            selectedQuality = keepQuality,
                            kind = sheet?.kind ?: "movie",
                            titleLabel = sheet?.titleLabel ?: "",
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { st ->
                    val cur = st.movieDownloadSheet
                    if (cur == null || cur.starting) st
                    else st.copy(
                        movieDownloadSheet = MovieDownloadSheetUi(
                            loading = false,
                            error = e.message?.ifBlank { null }
                                ?: BrowseStrings.dlNoLinks(isBengali()),
                            kind = cur.kind, titleLabel = cur.titleLabel,
                        ),
                    )
                }
            } finally {
                poller.cancel()
            }
        }
    }

    private fun parseDownloadOptions(
        data: JSONObject,
        fallbackSource: String,
    ): List<DownloadLinkOption> {
        val arr = data.optJSONArray("links") ?: JSONArray()
        val options = mutableListOf<DownloadLinkOption>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val type = o.str("type", "")
            // Same honest refusals as downloadStart.
            if (type == "TORRENT" || type == "MAGNET" || type == "DASH") continue
            val source = o.str("source", "").ifBlank { fallbackSource }
            val quality = o.optInt("quality", 0)
            val label = o.str("qualityLabel", "")
                .ifBlank { if (quality > 0) "${quality}p" else "Auto" }
            val opt = DownloadLinkOption(source, quality, label)
            if (opt !in options) options.add(opt)
        }
        return options
    }

    fun selectMovieDownloadSource(source: String) {
        _uiState.update { st ->
            val sheet = st.movieDownloadSheet ?: return@update st
            val best = sheet.options.filter { it.source == source }
                .maxOfOrNull { it.quality } ?: 0
            st.copy(
                movieDownloadSheet = sheet.copy(
                    selectedSource = source, selectedQuality = best,
                ),
            )
        }
    }

    fun selectMovieDownloadQuality(quality: Int) {
        _uiState.update { st ->
            val sheet = st.movieDownloadSheet ?: return@update st
            st.copy(movieDownloadSheet = sheet.copy(selectedQuality = quality))
        }
    }

    /** Retry from the sheet error state, same kind/episode. */
    fun retryDownloadSheet() {
        val sheet = _uiState.value.movieDownloadSheet ?: return
        openDownloadSheet(kind = sheet.kind, ep = sheetEpisode)
    }

    fun closeMovieDownloadSheet() {
        movieSheetJob?.cancel()
        _uiState.update { it.copy(movieDownloadSheet = null) }
    }

    fun confirmMovieDownload() {
        val details = _uiState.value.details ?: return
        val sheet = _uiState.value.movieDownloadSheet ?: return
        if (sheet.starting) return
        // (v2.8.9) Episode/season confirm from the same sheet.
        if (sheet.kind == "episode" || sheet.kind == "season") {
            val qualityLabel = sheet.options.firstOrNull {
                it.source == sheet.selectedSource &&
                    it.quality == sheet.selectedQuality
            }?.qualityLabel ?: ""
            val ep = sheetEpisode
            _uiState.update { it.copy(movieDownloadSheet = null) }
            movieSheetJob?.cancel()
            if (sheet.kind == "season") {
                runSeasonDownload(qualityLabel)
            } else if (ep != null) {
                viewModelScope.launch(Dispatchers.IO) {
                    queueEpisodeDownload(
                        details, ep, toast = true,
                        server = sheet.selectedSource,
                        qualityLabel = qualityLabel,
                    )
                    startDetailsDownloadPolling()
                }
            }
            return
        }
        val item = details.item
        _uiState.update {
            it.copy(movieDownloadSheet = sheet.copy(starting = true))
        }
        movieSheetJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val qualityLabel = sheet.options.firstOrNull {
                    it.source == sheet.selectedSource && it.quality == sheet.selectedQuality
                }?.qualityLabel ?: ""
                val params = JSONObject()
                    .put("title", item.title)
                    .put("groupTitle", item.title)
                    .put("url", item.url)
                    .put("type", item.type)
                    .put("providerName", item.providerName)
                    .put("poster", item.poster)
                    .put("server", sheet.selectedSource)
                if (details.data.isNotBlank()) params.put("data", details.data)
                if (item.repoId.isNotBlank()) params.put("repoId", item.repoId)
                if (qualityLabel.isNotBlank() && qualityLabel != "Auto") {
                    params.put("quality", qualityLabel)
                }
                callData("downloadStart", params)
                _uiState.update { it.copy(movieDownloadSheet = null) }
                showToast(BrowseStrings.DOWNLOAD_STARTED)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { st ->
                    st.copy(
                        movieDownloadSheet = st.movieDownloadSheet?.copy(
                            starting = false,
                            error = e.message?.ifBlank { null }
                                ?: BrowseStrings.DOWNLOAD_FAILED,
                        ),
                    )
                }
            }
            startDetailsDownloadPolling()
        }
    }

    /** Details Download button: series = whole visible season,
     * movie = server/quality sheet. (Was: silently first episode.) */
    fun downloadDetails() {
        val details = _uiState.value.details ?: return
        if (details.loading && details.item.type == "series") {
            queueAfterDetailsLoad(details.item.id) { downloadDetails() }
            return
        }
        if (details.item.type == "series" && details.episodes.isNotEmpty()) {
            downloadSeason()
        } else {
            openMovieDownloadSheet()
        }
    }

    fun playEpisode(
        ep: EpisodeRow,
        forceExternal: Boolean = false,
        fromBeginning: Boolean = false,
    ) {
        cancelPendingWarm()
        TitleEnricher.noteForegroundActivity()
        val details = _uiState.value.details ?: return
        val epKey = ep.progressKey()
        onNavigate(
            BrowseNav.Play(
                details.item,
                if (fromBeginning) 0 else resumeSecFor(details.item, epKey),
                ep.data.ifBlank { null }, epKey,
                episodes = details.episodes,
                episodeIndex = details.episodes.indexOf(ep),
                forceExternal = forceExternal,
            ),
        )
    }

    /** (v2.1.44) Episodes of one season option ("2" / "other"),
     * in list order — the season long-press menu's target set. */
    fun episodesForSeasonOpt(details: DetailsData, opt: String): List<EpisodeRow> =
        when (opt) {
            "all" -> details.episodes
            "other" -> details.episodes.filter { it.season == null }
            else -> details.episodes.filter { it.season == opt.toIntOrNull() }
        }

    /** (v2.1.44) Download a named season from its long-press
     * menu: select it first (downloadSeason reads seasonSel),
     * then run the existing whole-season queue. */
    fun downloadSeasonOpt(opt: String) {
        setDetailsSeason(opt)
        downloadSeason()
    }

    /** (v2.1.44) Mark ONE episode watched: a completed progress
     * row under its exact S<s>E<n> key. Duration comes from the
     * existing progress row, else the provider's real episode
     * runtime — never invented; with neither, say so honestly
     * instead of writing a fake duration. */
    fun markEpisodeWatched(ep: EpisodeRow) {
        val details = _uiState.value.details ?: return
        val item = details.item
        val epKey = ep.progressKey()
        if (epKey.isBlank()) {
            showToast(ZaynI18n.t("Could not mark as watched"))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                loadProgressRows()
                val dur = progressRows.firstOrNull {
                    it.str("ep", "") == epKey &&
                        (it.str("url", "").isBlank() || item.url.isBlank() ||
                            it.str("url", "") == item.url) &&
                        (it.str("providerName", "").isBlank() ||
                            it.str("providerName", "") == item.providerName)
                }?.optInt("durSec", 0)?.takeIf { it > 0 }
                    ?: ep.runTimeMin?.takeIf { it > 0 }?.times(60)
                if (dur == null) {
                    showToast(
                        ZaynI18n.t("Episode length unknown — cannot mark watched", "এই এপিসোডের সময় জানা নেই — দেখা হয়েছে বলা যাচ্ছে না"),
                    )
                    return@launch
                }
                callData(
                    "progressSet",
                    JSONObject().put("title", item.title).put("posSec", dur).put("durSec", dur)
                        .put("url", item.url).put("providerName", item.providerName)
                        .put("ep", epKey),
                )
                progressLoaded = false
                loadProgressRows()
                showToast(BrowseStrings.markedWatched(isBengali()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(ZaynI18n.t("Could not mark as watched"))
            }
        }
    }

    /** (v2.1.44) Mark every episode of a season watched, same
     * real-duration rule per episode; episodes with no known
     * length are skipped and counted in the toast, never faked. */
    fun markSeasonWatched(opt: String) {
        val details = _uiState.value.details ?: return
        val item = details.item
        val episodes = episodesForSeasonOpt(details, opt)
        if (episodes.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                loadProgressRows()
                var marked = 0
                var skipped = 0
                for (ep in episodes) {
                    val epKey = ep.progressKey()
                    if (epKey.isBlank()) { skipped++; continue }
                    val dur = progressRows.firstOrNull {
                        it.str("ep", "") == epKey &&
                            (it.str("url", "").isBlank() || item.url.isBlank() ||
                                it.str("url", "") == item.url) &&
                            (it.str("providerName", "").isBlank() ||
                                it.str("providerName", "") == item.providerName)
                    }?.optInt("durSec", 0)?.takeIf { it > 0 }
                        ?: ep.runTimeMin?.takeIf { it > 0 }?.times(60)
                    if (dur == null) { skipped++; continue }
                    callData(
                        "progressSet",
                        JSONObject().put("title", item.title).put("posSec", dur).put("durSec", dur)
                            .put("url", item.url).put("providerName", item.providerName)
                            .put("ep", epKey),
                    )
                    marked++
                }
                progressLoaded = false
                loadProgressRows()
                showToast(
                    ZaynI18n.t("\$marked episodes marked watched", "\$marked এপিসোড দেখা হয়েছে", "marked" to (marked)) +
                            if (skipped > 0) ZaynI18n.t(" • \$skipped skipped (length unknown)", " • \$skipped বাদ (সময় জানা নেই)", "skipped" to (skipped)) else "",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(ZaynI18n.t("Could not mark as watched"))
            }
        }
    }

    fun playItem(item: HomeItem, forceExternal: Boolean = false) {
        TitleEnricher.noteForegroundActivity()
        onNavigate(BrowseNav.Play(item, resumeSecFor(item, ""), forceExternal = forceExternal))
    }

    fun playCw(entry: CwEntry) {
        TitleEnricher.noteForegroundActivity()
        onNavigate(BrowseNav.PlayCw(entry))
    }

    fun playHistory(entry: HistoryEntry, forceExternal: Boolean = false) {
        TitleEnricher.noteForegroundActivity()
        val item = HomeItem(
            id = "cw-${entry.base}",
            title = entry.title,
            type = if (entry.ep.isNotBlank()) "series" else "movie",
            poster = entry.poster,
            year = "",
            rating = null,
            url = entry.url,
            apiName = entry.providerName,
            providerName = entry.providerName,
            mainUrl = "",
        )
        onNavigate(BrowseNav.Play(item, resumeSecFor(item, entry.ep), forceExternal = forceExternal))
    }

    /** Plan-to-Watch toggle — toggleLibrary semantics (HTML :5212-5243):
     * plantowatch → remove; any other status → plantowatch; absent → create plantowatch. */
    fun togglePlanToWatch(item: HomeItem) {
        // (v2.1.29 Bug 30) In-flight guard, Home's twin pattern.
        val toggleKey = "${item.url}|${item.providerName}"
        if (!planToggleInFlight.add(toggleKey)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val entry = _uiState.value.library.entries.firstOrNull {
                    it.url == item.url && it.providerName == item.providerName
                } ?: findLibraryEntry(item)
                if (entry != null) {
                    if (entry.status == "plantowatch") {
                        callData("librarySet", JSONObject().put("id", entry.id).put("status", "remove"))
                        showToast(BrowseStrings.libraryRemoved(isBengali()))
                    } else {
                        // (Step1 S10) Watching/Completed is never
                        // demoted to Plan to Watch by this tap.
                        showToast(
                            ZaynI18n.t(
                                "Already in your Library",
                                "ইতিমধ্যে Library-তে আছে",
                            ),
                        )
                    }
                } else {
                    val data = callData(
                        "librarySet",
                        JSONObject().put("url", item.url).put("providerName", item.providerName)
                            .put("status", "plantowatch").put("title", item.title)
                            .put("type", item.type).put("poster", item.poster)
                            .put("year", item.year).put("syn", _uiState.value.details?.syn ?: ""),
                    )
                    if (data.str("status", "").isBlank()) {
                        showToast(BrowseStrings.libraryAddFailed(isBengali()))
                        return@launch
                    }
                    showToast(BrowseStrings.libraryAdded(isBengali()))
                }
                loadLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(BrowseStrings.libraryAddFailed(isBengali()))
            } finally {
                planToggleInFlight.remove(toggleKey)
            }
        }
    }

    fun isPlanToWatch(item: HomeItem): Boolean =
        _uiState.value.library.entries.any {
            it.url == item.url && it.providerName == item.providerName && it.status == "plantowatch"
        }

    private suspend fun findLibraryEntry(item: HomeItem): LibraryEntry? {
        return try {
            val data = callData("library", JSONObject())
            parseLibrary(data).firstOrNull { it.url == item.url && it.providerName == item.providerName }
        } catch (e: Exception) {
            null
        }
    }

    // ---- list (Movies/Series fixed + whole/section paging) ----

    /** Section name carried by a See-All kind ("section|<name>"),
     * falling back to the destination's sectionName field. */
    private fun sectionNameFor(dest: BrowseDestination.List): String =
        if (dest.kind.startsWith("section|")) dest.kind.removePrefix("section|")
        else dest.sectionName

    /** Normalised list kind: legacy "section|<name>" and legacy
     * numeric kinds are the exact-section kind now. */
    private fun listKindFor(dest: BrowseDestination.List): String = when {
        dest.kind.startsWith("section|") -> "section"
        dest.kind.toIntOrNull() != null -> "section"
        else -> dest.kind
    }

    /** Full identity of an open list. Every async list write
     * checks it (plus the list token): kind + exact provider key
     * + raw section index + name + occurrence. The old identity
     * (kind+provider+name) let same-named rails overwrite each
     * other and a late page append into the wrong rail. */
    private data class ListIdentity(
        val kind: String,
        val providerKey: String,
        val sectionIndex: Int,
        val sectionName: String,
        val occurrence: Int,
    )

    private fun identityOf(dest: BrowseDestination.List): ListIdentity =
        ListIdentity(
            kind = listKindFor(dest),
            providerKey = dest.providerKey,
            sectionIndex = dest.kind.toIntOrNull() ?: dest.sectionIndex,
            sectionName = sectionNameFor(dest),
            occurrence = dest.occurrence,
        )

    private fun identityOf(state: ListUiState): ListIdentity =
        ListIdentity(
            state.kind, state.providerKey, state.sectionIndex,
            state.sectionName, state.occurrence,
        )

    private fun listIdentityMatches(
        list: ListUiState?, identity: ListIdentity,
    ): Boolean = list != null && identityOf(list) == identity

    private fun isTopicKind(kind: String): Boolean =
        kind == "genre" || kind == "cast" || kind == "year" || kind == "title"

    /** Select the exact section from a reply: raw index (when
     * stamped) + name + occurrence. A direct section reply with
     * exactly one candidate is that section even if its label
     * changed — the raw index is the identity. Multiple
     * candidates with no exact match = null (honest mismatch,
     * never append a sibling rail). */
    private fun selectExactSection(
        sections: List<HomeSection>,
        sectionIndex: Int,
        sectionName: String,
        occurrence: Int,
    ): HomeSection? {
        val candidates = sections.filter { sec ->
            (sectionIndex < 0 || sec.index < 0 || sec.index == sectionIndex) &&
                (sectionName.isBlank() || sec.name == sectionName)
        }
        candidates.firstOrNull { it.occurrence == occurrence }
            ?.let { return it }
        // (Step1 S14) Single-candidate acceptance only when
        // the raw index matches EXACTLY (or no index was
        // carried, where the name is the identity): an
        // unstamped/wrong-index lone section from a
        // misbehaving reply is not the tapped rail.
        val single = candidates.singleOrNull() ?: return null
        return if (sectionIndex < 0 || single.index == sectionIndex) {
            single
        } else {
            null
        }
    }

    /** Feed-derived items for a list with no tapped items
     * (legacy restore / topic type lists): exact section
     * selection, never first-name-match. */
    private fun listItemsFor(
        dest: BrowseDestination.List,
        sections: List<HomeSection>,
    ): List<HomeItem> {
        val kind = listKindFor(dest)
        return when (kind) {
            "series", "movies" -> sections.flatMap { it.items }
                .filter { it.type == if (kind == "series") "series" else "movie" }
                .distinctBy { it.id }
            "trending" -> {
                // (Step1 S3) Carried section identity wins;
                // the name scan is only the legacy/no-identity
                // derivation. No section = the Featured
                // fallback slice, page 1 only (paging stops
                // honestly in fetchListPage instead of
                // flattening every rail).
                val exact = if (dest.sectionIndex >= 0 ||
                    dest.sectionName.isNotBlank()
                ) {
                    selectExactSection(
                        sections, dest.sectionIndex,
                        dest.sectionName, dest.occurrence,
                    )
                } else {
                    null
                }
                val named = sections.filter { it.name.isNotBlank() }
                val trendSec = exact ?: named.firstOrNull {
                    TRENDING_NAMES.contains(it.name.trim().lowercase())
                }
                (trendSec?.items ?: sections.flatMap { it.items })
                    .distinctBy { it.id }
            }
            else -> selectExactSection(
                sections,
                dest.kind.toIntOrNull() ?: dest.sectionIndex,
                sectionNameFor(dest),
                dest.occurrence,
            )?.items?.distinctBy { it.id } ?: emptyList()
        }
    }

    /**
     * Exact provider resolution — NO substitution. The old shape
     * fell back name-match -> fabricated provider -> selected
     * provider, so See All could open under a different provider
     * (or a filtered inner) than the tapped rail. Now: registry
     * exact key, then providersLocal exact key, then a catalog
     * refresh exact key (merged into the registry without
     * stealing selection). A legacy name-only key resolves only
     * when exactly one provider carries that name. Anything else
     * is an honest "Provider not available" with page-1 retry.
     * Provider rows come only from the engine catalog arms, so
     * centrally filtered inners can never re-enter here.
     */
    private suspend fun resolveListProviderExact(
        providerKey: String,
    ): HomeProvider? {
        if (providerKey.isBlank()) return null
        _uiState.value.providers.firstOrNull { it.key == providerKey }
            ?.let { return it }
        // Local ON state (no network): the registry may simply
        // not have loaded yet on a cold See All entry.
        val localRows = try {
            val data = callData(
                "providersLocal", JSONObject().put("nsfw", nsfwOn()),
            )
            parseLocalProviderRows(data)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        localRows.firstOrNull { it.key == providerKey }?.let { exact ->
            mergeRegistryRows(localRows)
            return exact
        }
        // Catalog refresh, merged with the same partial-failure
        // keep rule as loadProviders; selection is preserved by
        // applyProviders unless the exact provider is the saved
        // one MainActivity synced.
        val fetched = try {
            fetchProviders()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (fetched != null) {
            val (providers, succeededRepoIds, allRepoIds) = fetched
            val kept = _uiState.value.providers.filter {
                it.repoId in allRepoIds && it.repoId !in succeededRepoIds
            }
            val orderIndex = providerOrder().withIndex()
                .associate { (i, k) -> k to i }
            val fetchedKeys = providers.mapTo(HashSet()) { it.key }
            val merged = (providers + kept.filter { it.key !in fetchedKeys })
                .sortedWith(
                    compareBy<HomeProvider> { orderIndex[it.key] ?: Int.MAX_VALUE },
                )
            if (merged.isNotEmpty()) applyProviders(merged)
            providers.firstOrNull { it.key == providerKey }?.let { return it }
            _uiState.value.providers.firstOrNull { it.key == providerKey }
                ?.let { return it }
        }
        // Legacy name-only key: unique name/plugin-name only.
        if (!providerKey.contains("|")) {
            val matches = (_uiState.value.providers + localRows)
                .distinctBy { it.key }
                .filter { it.name == providerKey || it.pluginName == providerKey }
            if (matches.size == 1) return matches.single()
        }
        return null
    }

    /** Parse providersLocal rows (shared by load + exact resolve). */
    private fun parseLocalProviderRows(data: JSONObject): List<HomeProvider> {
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
        return out
    }

    /** Merge refreshed rows into the registry, preserving the
     * current selection/order rules (applyProviders owns both). */
    private fun mergeRegistryRows(rows: List<HomeProvider>) {
        if (rows.isEmpty()) return
        val orderIndex = providerOrder().withIndex()
            .associate { (i, k) -> k to i }
        val rowKeys = rows.mapTo(HashSet()) { it.key }
        val kept = _uiState.value.providers.filter { it.key !in rowKeys }
        val merged = (rows + kept).sortedWith(
            compareBy<HomeProvider> { orderIndex[it.key] ?: Int.MAX_VALUE },
        )
        applyProviders(merged)
    }

    /** (v2.1.34, exhaustive v2.1.37) One topic page from the
     * details provider only. PROVEN old causes of "only some":
     * genre stopped at the FIRST category section whose name
     * matched (break) and never scanned the rest of the catalogue;
     * with no matching section, and for cast/year/title always, it
     * was provider-search hits only; paging followed that single
     * source's hasNext and the 200-page cap. Now every topic runs
     * the exhaustive filter scan over the provider's ENTIRE
     * catalogue (all sections, genre-matching first, + provider
     * search as an extra source, paging until truly exhausted,
     * include-unknown for genre/year; a proven other
     * year is excluded and proven selected-year titles rank first). Cast/title include only
     * proven matches (details cast/synonyms enrichment, or engine
     * search hits) — unknown cast never floods the list. */
    private suspend fun fetchTopicPage(
        dest: BrowseDestination.List,
        provider: HomeProvider,
        page: Int,
        knownSectionIndex: Int,
        onBatch: (suspend (List<HomeItem>) -> Unit)? = null,
    ): Triple<List<HomeItem>, Boolean, Int> {
        val q = dest.sectionName.trim()
        val filter = when (dest.kind) {
            "genre" -> HomeFilter(genre = q)
            // Normalize "2025-01-01"-style years to the plain year.
            "year" -> HomeFilter(year = provenYear(q, "")?.toString() ?: q)
            else -> HomeFilter()
        }
        // Search source terms: genre/year via filter facets;
        // cast/title search the name itself (text-proven hits).
        val query = if (dest.kind == "cast" || dest.kind == "title") q else ""
        val key = "topic|" + dest.providerKey + "|" + dest.kind + "|" + q
        val scan = if (page <= 1) {
            FilterScan(key).also { filterScans[key] = it }
        } else {
            filterScans.getOrPut(key) { FilterScan(key) }
        }
        val collected = pullFilterMatches(
            filter, provider, scan, query = query,
            topicKind = dest.kind, topicQuery = q,
            onBatch = onBatch?.let { cb -> { batch -> cb(batch.map { it.first }) } },
        ).map { it.first }
        val sorted = sortFiltered(filter, collected.distinctBy { it.id })
        return Triple(sorted, !scan.done, -1)
    }

    // ---- (v2.1.35) Home Filter results ----
    // (v2.1.37 owner fix) EXHAUSTIVE within the selected provider:
    // the old source was ONE genre section (first name match) or
    // provider-search hits only, and year/rating/quality dropped
    // every item missing that metadata — so most matching content
    // never appeared. Now the scan walks the provider's ENTIRE
    // catalogue: every category section (genre-matching sections
    // first), then provider search as an extra source, paging each
    // source until it is truly exhausted. A facet only excludes an
    // item when the provider's real metadata DISPROVES it: missing
    // year/rating/genre is first enriched from `details` (bounded,
    // cached); still-unknown stays included for genre/rating
    // (never invented, never silently dropped). Year follows the
    // same rule since v2.4.1: proven other year out, unknown in
    // the lower tier, proven selected year ranked first.
    // Type stays strict for Video/Anime/Live/18+
    // (identity facets; unknown raw type is not evidence).

    private fun filterTypeMatches(filter: HomeFilter, item: HomeItem): Boolean {
        if (filter.type.isBlank()) return true
        val raw = item.rawType
        return when (filter.type) {
            "Movie" -> raw in setOf("Movie", "AnimeMovie", "Torrent", "Documentary") ||
                (raw.isBlank() && item.type == "movie")
            "Web Series" -> raw in setOf("TvSeries", "AsianDrama", "Cartoon") ||
                (raw.isBlank() && item.type == "series")
            "Video" -> raw in setOf("Video", "Others", "CustomMedia", "Music")
            "Anime" -> raw in setOf("Anime", "OVA", "AnimeMovie")
            "Live TV" -> raw == "Live"
            "18+" -> raw == "NSFW"
            else -> true
        }
    }

    /** (v2.1.40 year-filter fix) Proven release year of an item:
     * the year field first (first real 19xx/20xx group, so
     * "2025-01-01" reads 2025), else a bracketed year in the
     * title — many providers list "Title (2025)" with a blank
     * year field, and those items used to slip into a 2026
     * filter as "unknown year" and paint before real 2026
     * content. Null = genuinely unknown, never invented. */
    private fun provenYear(yearText: String, title: String): Int? =
        YEAR_REGEX.find(yearText)?.value?.toIntOrNull()
            ?: TITLE_YEAR_REGEX.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()

    private fun itemYear(item: HomeItem, meta: FilterMeta?): Int? =
        provenYear(meta?.year?.takeIf { it.isNotBlank() } ?: item.year, item.title)

    /** Year verdict: true = proven exact match ("Older" =
     * proven 2021 or earlier), false = proven other year,
     * null = unknown. */
    private fun yearVerdict(filter: HomeFilter, item: HomeItem, meta: FilterMeta?): Boolean? {
        if (filter.year.isBlank()) return true
        val y = itemYear(item, meta) ?: return null
        return if (filter.year == "Older") y <= 2021
        else y == filter.year.toIntOrNull()
    }

    /** (v2.4.1 filter-empty fix) Genre names as providers really
     * spell them. The panel chip is "Sci-Fi" but provider details
     * tags say "Science Fiction" — the old plain contains() check
     * read that as a PROVEN mismatch and dropped every enriched
     * Sci-Fi title (same family: Sport/Sports, Suspense/Thriller,
     * Animation/Cartoon). Compare on normalised text (lowercase,
     * alphanumerics only, so "Sci-Fi & Fantasy" -> "scififantasy")
     * against the chip's alias set. A genre with NO alias evidence
     * in the tags (e.g. tags are categories/languages like
     * "Movies"/"Hindi", carrying no known genre word at all) is
     * unknown, never a disproof. */
    private fun normFacet(s: String): String =
        s.lowercase().filter { it.isLetterOrDigit() }

    private val genreAliases: Map<String, Set<String>> = mapOf(
        "action" to setOf("action"),
        "adventure" to setOf("adventure"),
        "animation" to setOf("animation", "animated", "cartoon", "anime"),
        "biography" to setOf("biography", "biographical", "biopic"),
        "comedy" to setOf("comedy", "comic"),
        "crime" to setOf("crime", "gangster", "mafia"),
        "documentary" to setOf("documentary", "docuseries"),
        "drama" to setOf("drama"),
        "family" to setOf("family", "kids", "children"),
        "fantasy" to setOf("fantasy"),
        "history" to setOf("history", "historical", "period"),
        "horror" to setOf("horror", "scary"),
        // "International" is not a genre providers tag; it can
        // never be disproven from tags, so it never empties.
        "international" to emptySet(),
        "music" to setOf("music", "musical"),
        "mystery" to setOf("mystery"),
        "romance" to setOf("romance", "romantic", "love"),
        "scifi" to setOf("scifi", "sciencefiction", "sci-fi"),
        "sport" to setOf("sport", "sports"),
        "suspense" to setOf("suspense", "thriller"),
        "thriller" to setOf("thriller", "suspense"),
        "war" to setOf("war", "military"),
        "western" to setOf("western"),
    ).mapValues { (_, v) -> v.map { normFacet(it) }.toSet() }

    private val knownGenreWords: Set<String> =
        genreAliases.values.flatten().toSet() + genreAliases.keys

    /** True when [text] (a tag or a section name) names [genre].
     * Word-window match, never raw substring: "Award" must not
     * prove War and "Satisfaction" must not prove Action, while
     * "Science Fiction", "Sci-Fi" and "Thriller Movies" must. */
    private fun facetAliasMatches(alias: String, text: String): Boolean {
        if (alias.isBlank()) return false
        val words = text.lowercase().split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() }
        for (i in words.indices) {
            var joined = ""
            for (j in i until minOf(words.size, i + 3)) {
                joined += words[j]
                if (joined == alias || joined == alias + "s") return true
                if (joined.length > alias.length + 1) break
            }
        }
        return false
    }

    private fun genreTextMatches(genre: String, text: String): Boolean {
        val aliases = genreAliases[normFacet(genre)] ?: setOf(normFacet(genre))
        return aliases.any { facetAliasMatches(it, text) }
    }

    private fun tagsProveGenre(genre: String, tags: List<String>): Boolean =
        tags.any { genreTextMatches(genre, it) }

    /** Tags carry at least one recognisable genre word, so the
     * absence of the selected genre is real evidence. */
    private fun tagsCarryGenre(tags: List<String>): Boolean =
        tags.any { tag -> knownGenreWords.any { facetAliasMatches(it, tag) } }

    private val knownLanguages = listOf(
        "Hindi", "Bengali", "English", "Tamil", "Telugu", "Malayalam",
        "Kannada", "Punjabi", "Korean", "Japanese", "Urdu", "Marathi",
        "Gujarati", "Odia", "Assamese", "Bhojpuri", "Chinese", "Spanish",
        "French", "German", "Russian", "Arabic", "Turkish", "Thai",
        "Indonesian", "Vietnamese", "Portuguese", "Italian", "Persian",
    )

    /** Known-metadata verdict: false only on a proven mismatch.
     * [genreProven] = item came from a genre-matching section. */
    private fun filterKnownMismatch(
        filter: HomeFilter,
        item: HomeItem,
        genreProven: Boolean,
        enriched: FilterMeta?,
    ): Boolean {
        if (!filterTypeMatches(filter, item)) return true
        if (filter.genre.isNotBlank() && !genreProven) {
            val tags = enriched?.tags
            // (v2.4.1) Only a tag list that actually carries genre
            // words can disprove the genre (alias-aware); category
            // or language tags prove nothing either way.
            if (!tags.isNullOrEmpty() && tagsCarryGenre(tags) &&
                !tagsProveGenre(filter.genre, tags)
            ) return true
        }
        if (filter.language.isNotBlank()) {
            // (v2.4.1) Language was never checked at all — it only
            // polluted the provider-search phrase (below). Disprove
            // only when the details tags explicitly list language(s)
            // and the selected one is not among them; no language
            // evidence = unknown = included, never invented.
            val tags = enriched?.tags.orEmpty()
            val listed = knownLanguages.filter { lang ->
                tags.any { it.trim().equals(lang, true) }
            }
            if (listed.isNotEmpty() &&
                listed.none { it.equals(filter.language, true) }
            ) return true
        }
        if (yearVerdict(filter, item, enriched) == false) return true
        if (filter.ratingMin.isNotBlank()) {
            val min = filter.ratingMin.toDoubleOrNull()
            val r = enriched?.rating ?: item.rating
            if (min != null && r != null && r < min) return true
        }
        if (filter.quality.isNotBlank() && item.quality.isNotBlank()) {
            val ok = when (filter.quality) {
                "4K" -> item.quality in setOf("FourK", "UHD")
                "1080p" -> item.quality in setOf("HD", "HQ", "BlueRay", "WebRip", "HDR", "SDR")
                "720p" -> item.quality in setOf("SD", "DVD", "HD", "HQ", "WebRip")
                else -> true
            }
            if (!ok) return true
        }
        return false
    }

    /** True when a facet needs details enrichment to be proven. */
    private fun filterNeedsMeta(filter: HomeFilter, item: HomeItem, genreProven: Boolean): Boolean {
        if (item.url.isBlank()) return false
        if (filter.genre.isNotBlank() && !genreProven) return true
        if (filter.year.isNotBlank() && itemYear(item, null) == null) return true
        if (filter.ratingMin.isNotBlank() && item.rating == null) return true
        if (filter.language.isNotBlank()) return true
        return false
    }

    private data class FilterMeta(
        val year: String, val rating: Double?, val tags: List<String>,
        val cast: List<String> = emptyList(), val synonyms: List<String> = emptyList(),
    )

    /** (v2.1.40) Proven selected-year items always rank before
     * anything else, whatever Sort is chosen; the chosen sort
     * orders within that tier. */
    private fun sortFiltered(filter: HomeFilter, items: List<HomeItem>): List<HomeItem> {
        // (v2.1.42 filter-speed) Decorate once, as in
        // sortGlobalFiltered — no per-comparison year parsing.
        val decorated = items.map {
            Triple(
                it,
                if (yearVerdict(filter, it, null) == true) 1 else 0,
                provenYear(it.year, it.title) ?: 0,
            )
        }
        val sorted = when (filter.sort) {
            "Rating" -> decorated.sortedWith(
                compareByDescending<Triple<HomeItem, Int, Int>> { it.second }
                    .thenByDescending { it.first.rating ?: -1.0 },
            )
            "A-Z" -> decorated.sortedWith(
                compareByDescending<Triple<HomeItem, Int, Int>> { it.second }
                    .thenBy { it.first.title.lowercase() },
            )
            else -> decorated.sortedWith(
                compareByDescending<Triple<HomeItem, Int, Int>> { it.second }
                    .thenByDescending { it.third }
                    .thenByDescending { it.first.rating ?: -1.0 },
            )
        }
        return sorted.map { it.first }
    }

    /** One catalogue source: a section (index>=0), the whole feed
     * (index=-2) or provider search (index=-3). */
    private class FilterSource(
        val index: Int,
        val genreProven: Boolean,
        /** Search source with a text query: engine already matched
         * the title, so the client text check is skipped. */
        val textProven: Boolean = false,
        /** (v2.4.1) This source's OWN provider-search term. Facets
         * used to be AND-joined into one title search
         * ("Sci-Fi Hindi 2026"), which providers answer with
         * nothing; each facet now searches separately and the
         * client facet checks combine the real hits. */
        val searchQuery: String = "",
    ) {
        var page = 1
        var done = false
        var emptyStreak = 0
        var timeouts = 0
        var failures = 0
    }

    private class FilterScan(val key: String) {
        var sources: MutableList<FilterSource>? = null
        var sequential = false
        var delayMs = 0L
        var scans = 0
        val seen = mutableSetOf<String>()
        val done: Boolean get() = sources?.all { it.done } == true
    }

    private val filterScans = ConcurrentHashMap<String, FilterScan>()

    // (v2.1.42 filter-speed) Details meta (year/rating/tags/cast)
    // shared across scans: it used to live per-scan, so every
    // genre/filter re-click re-ran the same details enrichment
    // (up to the 3 s page deadline) for items already proven
    // minutes earlier. Successes only — a failed lookup stays
    // retryable on the next scan, never poisoned. Keyed by
    // provider + url so providers can never cross-contaminate.
    private val filterMetaCache = ConcurrentHashMap<String, FilterMeta>()

    private fun filterMetaKey(item: HomeItem): String =
        item.providerName + "|" + item.url.ifBlank { item.id }

    private fun filterMetaOf(item: HomeItem): FilterMeta? =
        filterMetaCache[filterMetaKey(item)]
            // (v2.1.75) A title whose Details were already opened
            // (or prefetched) has proven genre/cast/year/rating —
            // seed from there instead of re-fetching details
            // during a cast/genre/filter scan.
            ?: cachedDetailsFor(item)?.second?.let { d ->
                FilterMeta(
                    year = d.item.year, rating = d.item.rating,
                    tags = d.genres, cast = d.cast.map { it.name },
                    synonyms = d.synonyms,
                ).also { filterMetaCache[filterMetaKey(item)] = it }
            }

    // (v2.1.75) Section-list cache: buildFilterSources blocked
    // first paint on a homeFeedSections round-trip (up to its
    // 8 s bound, incl. on-demand plugin load) on EVERY
    // filter/genre/cast open, even seconds after the last one.
    private data class SectionMeta(
        val atMs: Long, val sequential: Boolean, val delayMs: Long,
        val sections: List<Pair<Int, String>>,
    )
    private val sectionMetaCache = ConcurrentHashMap<String, SectionMeta>()

    // (v2.1.42 filter-speed) Instant repaint caches (10 min):
    // re-opening the same genre/filter/search-filter used to
    // blank to "Loading..." and rescan from zero. Cached results
    // paint immediately; the exhaustive scan still runs behind
    // and merges fresh finds in (dedupe by id), exactly like the
    // details cache's instant paint + background refresh.
    private val filterListCache =
        ConcurrentHashMap<String, Pair<Long, List<HomeItem>>>()
    private data class CachedGlobalEntry(
        val dedupeKey: String, val item: HomeItem, val score: Int,
    )
    private val globalFilterCache =
        ConcurrentHashMap<String, Pair<Long, List<CachedGlobalEntry>>>()

    private suspend fun buildFilterSources(
        filter: HomeFilter,
        provider: HomeProvider,
        scan: FilterScan,
        query: String = "",
    ): MutableList<FilterSource> {
        val sources = mutableListOf<FilterSource>()
        try {
            val cachedMeta = sectionMetaCache[provider.key]
                ?.takeIf { System.currentTimeMillis() - it.atMs < 600_000L }
            val meta = cachedMeta ?: run {
                val params = JSONObject().put("providerName", provider.name)
                if (provider.repoId.isNotBlank()) params.put("repoId", provider.repoId)
                val data = withTimeoutOrNull(8_000) { callData("homeFeedSections", params) }
                    ?: throw EngineError("timeout", "Section list timed out")
                val secs = mutableListOf<Pair<Int, String>>()
                val arr = data.optJSONArray("sections")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val sec = arr.optJSONObject(i) ?: continue
                        secs.add(sec.optInt("index", i) to sec.str("name", "").trim())
                    }
                }
                SectionMeta(
                    System.currentTimeMillis(),
                    data.optBoolean("sequential", false),
                    data.optLong("sequentialDelayMs", 0L),
                    secs,
                ).also { sectionMetaCache[provider.key] = it }
            }
            scan.sequential = meta.sequential
            scan.delayMs = meta.delayMs
            val matching = mutableListOf<FilterSource>()
            val rest = mutableListOf<FilterSource>()
            for ((idx, name) in meta.sections) {
                val isGenre = filter.genre.isNotBlank() && name.isNotBlank() &&
                    genreTextMatches(filter.genre, name)
                // A section NAMED for the selected year/language/
                // type is also proven-order first (still scanned
                // fully either way — order only).
                val namedFacet = listOf(filter.year, filter.language, filter.type)
                    .any { it.isNotBlank() && name.contains(it, true) }
                if (isGenre) matching.add(FilterSource(idx, true))
                else if (namedFacet) matching.add(FilterSource(idx, false))
                else rest.add(FilterSource(idx, false))
            }
            // (v2.1.38 filter-speed) Genre/named sections first,
            // then provider search (inserted below at the front of
            // `rest`), then the remaining catalogue. Search used
            // to be LAST, so first paint waited on every section.
            sources.addAll(matching)
            sources.addAll(rest)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No section list: whole-feed source below covers it.
        }
        if (sources.isEmpty()) sources.add(FilterSource(-2, false))
        // Provider search as EXTRA sources (never the only ones):
        // they reach titles the sections may not list.
        // With a text query the search source searches the TEXT
        // only (facets are matched client-side over the whole
        // catalogue); facet terms would narrow engine hits wrongly.
        // (v2.4.1 filter-empty fix) Without a text query each facet
        // gets its OWN search source — the old shape AND-joined
        // them into one title search ("Sci-Fi Hindi 2026"), a
        // phrase no provider title matches, so the fastest source
        // always came back empty. Genre first (strongest signal),
        // then language, then year/type; bounded to 3 sources and
        // every hit still passes the client facet checks.
        val terms = if (query.isNotBlank()) listOf(query.trim()) else buildList {
            if (filter.genre.isNotBlank()) add(filter.genre)
            if (filter.language.isNotBlank()) add(filter.language)
            if (filter.year.isNotBlank() && filter.year != "Older") add(filter.year)
            when (filter.type) {
                "Anime" -> add("anime")
                "Live TV" -> add("live")
                "Video" -> add("video")
                "18+" -> add("18+")
            }
            if (filter.quality.isNotBlank()) add(filter.quality)
        }.distinct().take(3)
        if (terms.isNotEmpty()) {
            // Search right after genre-proven sections: its hits
            // are fast + proven, so first results paint in
            // seconds while the catalogue scan appends behind.
            val at = sources.indexOfFirst { !it.genreProven }
            val searchSources = terms.map {
                FilterSource(-3, false, textProven = query.isNotBlank(), searchQuery = it)
            }
            if (at < 0) sources.addAll(searchSources)
            else sources.addAll(at, searchSources)
        }
        return sources
    }

    /** One raw page from one source. Returns items + hasNext. */
    private suspend fun fetchFilterSourcePage(
        scan: FilterScan,
        source: FilterSource,
        provider: HomeProvider,
    ): Pair<List<HomeItem>, Boolean> {
        if (scan.sequential && scan.delayMs > 0 && scan.scans > 0) delay(scan.delayMs)
        return when {
            source.index >= 0 -> {
                val data = callData(
                    "homeFeedSection",
                    JSONObject().put("providerName", provider.name)
                        .put("repoId", provider.repoId)
                        .put("page", source.page).put("sectionIndex", source.index),
                )
                val items = parseFeedSections(data, provider)
                    .flatMap { it.items }.distinctBy { it.id }
                items to data.optBoolean("hasNext", false)
            }
            source.index == -2 -> {
                val params = JSONObject().put("providerName", provider.name)
                    .put("page", source.page)
                if (provider.repoId.isNotBlank()) params.put("repoId", provider.repoId)
                val data = callData("homeFeed", params)
                val items = parseFeedSections(data, provider)
                    .flatMap { it.items }.distinctBy { it.id }
                items to data.optBoolean("hasNext", false)
            }
            else -> {
                // (v2.1.75) Cached/single-flight provider search:
                // a cast/genre prefetched from Details (or a
                // repeat filter) paints its search hits instantly
                // instead of re-searching the provider.
                val result = fetchProviderSearch(
                    provider, source.searchQuery, page = source.page,
                )
                if (!result.ok) throw EngineError("search_failed", "Search failed")
                result.items to result.hasNext
            }
        }
    }

    /** Bounded details enrichment (year/rating/tags), cached
     * across scans in filterMetaCache (successes only). */
    private suspend fun enrichFilterMeta(items: List<HomeItem>, deadlineMs: Long = 3_000) {
        // (v2.4.1) The filter scan IS the foreground work the user
        // is waiting on: the 45 s details/play foreground timer
        // must not starve its proof (it silently dropped every
        // year-filter candidate). Playback still parks it whole.
        if (TitleEnricher.playbackActive) return
        val todo = items.filter { it.url.isNotBlank() && filterMetaOf(it) == null }
        if (todo.isEmpty()) return
        if (filterMetaCache.size > 6000) filterMetaCache.clear()
        // (v2.1.38 instant) deadlineMs was accepted but never
        // enforced: every details call was awaited (engine cap
        // 150 s), so one slow provider held the first genre/cast
        // batch for minutes. Enforce it: unfinished items stay
        // include-unknown (genre/year) exactly as before.
        withTimeoutOrNull(deadlineMs) {
        coroutineScope {
            val sem = Semaphore(12) // (v2.1.75) wider details fan-out
            val jobs = todo.map { item ->
                async {
                    sem.withPermit {
                        try {
                            val dParams = JSONObject().put("url", item.url)
                                .put("providerName", item.providerName)
                            // (v2.1.75) Repo-scope like every other
                            // details call (was missing here).
                            if (item.repoId.isNotBlank()) {
                                dParams.put("repoId", item.repoId)
                            }
                            val d = callData("details", dParams)
                            val tags = mutableListOf<String>()
                            val tagArr = d.optJSONArray("tags")
                            if (tagArr != null) {
                                for (i in 0 until tagArr.length()) {
                                    val g = cleanNull(tagArr.str(i, "")).trim()
                                    if (g.isNotBlank()) tags.add(g)
                                }
                            }
                            val castNames = mutableListOf<String>()
                            val castArr = d.optJSONArray("cast")
                            if (castArr != null) {
                                for (i in 0 until castArr.length()) {
                                    val c = castArr.optJSONObject(i) ?: continue
                                    val n = cleanNull(c.str("name", "")).trim()
                                    if (n.isNotBlank()) castNames.add(n)
                                }
                            }
                            val syns = mutableListOf<String>()
                            val synArr = d.optJSONArray("synonyms")
                            if (synArr != null) {
                                for (i in 0 until synArr.length()) {
                                    val t = cleanNull(synArr.str(i, "")).trim()
                                    if (t.isNotBlank()) syns.add(t)
                                }
                            }
                            filterMetaCache[filterMetaKey(item)] = FilterMeta(
                                year = if (d.isNull("year")) item.year
                                    else cleanNull(d.str("year", item.year)),
                                rating = if (d.isNull("rating")) item.rating
                                    else d.optDouble("rating").takeIf { !it.isNaN() } ?: item.rating,
                                tags = tags,
                                cast = castNames,
                                synonyms = syns,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // (v2.1.75) Failures are NOT cached:
                            // the old shape stored empty meta, so
                            // one failed details call permanently
                            // excluded the item from year/cast
                            // proof for the whole session (the
                            // cache comment always said successes
                            // only). Unknown stays unknown here;
                            // the next scan may retry.
                        }
                    }
                }
            }
            jobs.forEach { it.await() }
        }
        }
    }

    /** Match-quality score (owner priority: latest first, then how
     * well the content/year truly matches). Proven facet = high,
     * unknown (included honestly) = low, never invented. */
    private fun filterMatchScore(
        filter: HomeFilter,
        item: HomeItem,
        genreProven: Boolean,
        meta: FilterMeta?,
        query: String,
        textProven: Boolean,
    ): Int {
        var score = 0
        if (filter.genre.isNotBlank()) {
            val tags = meta?.tags ?: emptyList()
            if (genreProven || tagsProveGenre(filter.genre, tags)) score += 3
        }
        if (filter.language.isNotBlank() &&
            meta?.tags?.any { it.trim().equals(filter.language, true) } == true
        ) score += 2
        if (yearVerdict(filter, item, meta) == true && filter.year.isNotBlank()) score += 6
        if (filter.ratingMin.isNotBlank() && (meta?.rating ?: item.rating) != null) score += 1
        if (filter.quality.isNotBlank() && item.quality.isNotBlank()) score += 1
        if (filter.type.isNotBlank() && item.rawType.isNotBlank()) score += 1
        if (query.isNotBlank()) {
            score += when {
                item.title.contains(query.trim(), true) -> 3
                searchMatch(query, item.title) -> 2
                textProven -> 1
                else -> 0
            }
        }
        return score
    }

    /** (v2.1.75) Instant local matches for a filter/topic open:
     * titles already known (memory/disk feed + title store) that
     * PROVABLY match, painted before the exhaustive scan's first
     * network page. Same inclusion rules as the scan (known
     * mismatch out, year exact, cast only when proven) — the scan
     * still runs behind and merges fresh finds, deduped by id. */
    private fun localFilterMatches(
        filter: HomeFilter,
        provider: HomeProvider,
        query: String = "",
        topicKind: String = "",
        topicQuery: String = "",
    ): List<HomeItem> {
        val sections = feedMem[provider.key]?.sections
            ?: FeedCacheCodec.decode(
                try { store.readFeedCache(provider.key) } catch (e: Exception) { null },
                provider.key,
            )?.first.orEmpty()
        val provenById = HashMap<String, Boolean>()
        val pool = LinkedHashMap<String, HomeItem>()
        for (sec in sections) {
            val genreProven = filter.genre.isNotBlank() && sec.name.isNotBlank() &&
                genreTextMatches(filter.genre, sec.name)
            for (item in sec.items) {
                if (pool.putIfAbsent(item.id, item) == null || genreProven) {
                    provenById[item.id] = genreProven || provenById[item.id] == true
                }
            }
        }
        for (item in localTitlesFor(provider.key)) pool.putIfAbsent(item.id, item)
        val out = pool.values.filter { item ->
            val genreProven = provenById[item.id] == true
            val meta = filterMetaOf(item)
            when {
                filterKnownMismatch(filter, item, genreProven, meta) -> false
                // (v2.4.1) Proven other year is out (known-mismatch
                // above); unknown year paints in the lower tier,
                // exactly like the scan — never a guaranteed-empty
                // list when the catalogue has matching titles.
                topicKind == "cast" -> meta?.cast?.any {
                    it.contains(topicQuery, true) || topicQuery.contains(it, true)
                } == true
                topicKind == "title" -> searchMatch(topicQuery, item.title) ||
                    meta?.synonyms?.any { searchMatch(topicQuery, it) } == true
                query.isNotBlank() -> searchMatch(query, item.title)
                // Genre/rating unknowns are included by the scan;
                // locally only paint what is already proven or
                // needs no proof, so the first paint never shows
                // a title the scan would later drop as disproven.
                filter.genre.isNotBlank() && !genreProven &&
                    meta?.tags?.let { tagsProveGenre(filter.genre, it) } != true -> false
                else -> true
            }
        }
        return sortFiltered(filter, out)
    }

    /** (v2.1.75) Instant local matches for the Search-tab filter
     * (all providers' known titles), same rules as above. */
    private fun localGlobalFilterMatches(
        filter: HomeFilter,
        query: String,
    ): List<Pair<HomeItem, Int>> {
        val pool = LinkedHashMap<String, HomeItem>()
        for (feed in feedMem.values) {
            for (sec in feed.sections) {
                for (item in sec.items) pool.putIfAbsent(item.id, item)
            }
        }
        for (item in localTitlesFor(null)) pool.putIfAbsent(item.id, item)
        return pool.values.mapNotNull { item ->
            val meta = filterMetaOf(item)
            when {
                filterKnownMismatch(filter, item, false, meta) -> null
                query.isNotBlank() && !searchMatch(query, item.title) -> null
                filter.genre.isNotBlank() &&
                    meta?.tags?.let { tagsProveGenre(filter.genre, it) } != true -> null
                else -> item to filterMatchScore(filter, item, false, meta, query, false)
            }
        }
    }

    /** (v2.1.75) Details-page topic prefetch: while the user
     * reads Details, warm the provider search behind the first
     * genre chip and the first two cast names (the exact search
     * source a genre/cast tap scans first), so the tap paints
     * proven hits instantly from the search cache while the
     * exhaustive catalogue scan merges behind. Bounded (max 3
     * searches, sequential, delayed past the link prefetch,
     * parked while foreground work is noted, superseded by the
     * next Details open) so it never competes with Play. Also
     * seeds this title's proven meta for cast/genre scans. */
    private fun prefetchTopicSearches(parsed: DetailsData) {
        // (v2.1.96) In-memory filter-meta seed only: it helps a
        // genre/cast tap prove matches instantly. The background
        // topic-search network prefetch stays OFF (v2.1.95 owner
        // order) — its dead body is removed, nothing downloads.
        filterMetaCache[filterMetaKey(parsed.item)] = FilterMeta(
            year = parsed.item.year, rating = parsed.item.rating,
            tags = parsed.genres, cast = parsed.cast.map { it.name },
            synonyms = parsed.synonyms,
        )
        topicPrefetchJob?.cancel()
    }

    /** Pull matches from one provider's exhaustive scan until
     * [target] matches, the work budget, or the whole catalogue is
     * exhausted. Returns items with match scores. Shared by the
     * Home Filter (selected provider), the Search-tab Filter
     * (every ON provider) and Details genre/cast/year topics.
     *
     * (v2.1.75) Proven old slowness: sources were fetched ONE
     * page at a time (`firstOrNull { !done }`), each up to its
     * 10/20 s deadline, and details enrichment (up to 3 s, cast
     * 12 s) blocked the next fetch — a 20-section provider
     * crawled section-by-section. Now up to [sourceParallelism]
     * source pages fetch at once (a sequential provider keeps
     * its exact sequential+delay contract, parallelism 1), and
     * enrichment runs as a pipeline behind the fetching instead
     * of gating it. Inclusion rules are unchanged. */
    private suspend fun pullFilterMatches(
        filter: HomeFilter,
        provider: HomeProvider,
        scan: FilterScan,
        query: String = "",
        target: Int = 40,
        maxSourcePages: Int = 16,
        topicKind: String = "",
        topicQuery: String = "",
        sourceParallelism: Int = 4,
        // (v2.1.38 perf) Streaming: each source page's new matches
        // publish immediately instead of waiting for the whole
        // pull (40 matches / 16 pages / 80 details calls) — owner
        // screenshot: Drama page stuck on "Loading..." for ages.
        onBatch: (suspend (List<Pair<HomeItem, Int>>) -> Unit)? = null,
    ): List<Pair<HomeItem, Int>> {
        if (scan.sources == null) {
            scan.sources = buildFilterSources(filter, provider, scan, query)
        }
        val sources = scan.sources!!
        val collected = Collections.synchronizedList(mutableListOf<Pair<HomeItem, Int>>())
        var sourcePages = 0
        // Unknown-year items rank below proven ones, so year
        // proof still gets the bigger budget.
        // (v2.4.1) Budgets widened: the old 80/240 caps starved
        // proof on the first pages, and un-proven candidates were
        // dropped + marked seen, so later pages never recovered
        // them. Unknowns are included in the lower tier now, and
        // proof still gets a real chance to rank/exclude honestly.
        var metaBudget = if (topicKind == "cast" || topicKind == "title") {
            Int.MAX_VALUE
        } else if (filter.year.isNotBlank() || filter.language.isNotBlank()) {
            960
        } else {
            320
        }
        // Enrichment pipeline: at most 3 batches proving in the
        // background while fetching continues (backpressure).
        val enrichJobs = mutableListOf<Deferred<Unit>>()
        suspend fun emitBatch(
            source: FilterSource,
            list: List<HomeItem>,
        ) {
            val fresh = mutableListOf<Pair<HomeItem, Int>>()
            for (item in list) {
                val meta = filterMetaOf(item)
                if (filterKnownMismatch(filter, item, source.genreProven, meta)) continue
                // (v2.4.1 filter-empty fix) Year: a PROVEN other
                // year is excluded by filterKnownMismatch above;
                // an UNKNOWN year is included in the lower tier
                // (sortFiltered/sortGlobalFiltered rank proven
                // selected-year titles first, so the v2.1.40
                // complaint — other years painting above the
                // selected year — cannot recur). The v2.1.40
                // exact-only drop AND-combined with the enrichment
                // caps: candidates past the per-page cap, past the
                // budget, past the 3 s deadline, or behind the
                // foreground gate were dropped un-proven and marked
                // seen, so Movie + genre + year + language scans
                // routinely ended "0 items" over catalogues full
                // of matching titles. Same include-unknown rule
                // as genre/rating; nothing is invented.
                if (topicKind == "cast" && !source.textProven) {
                    val cast = meta?.cast ?: emptyList()
                    val hit = cast.any {
                        it.contains(topicQuery, true) || topicQuery.contains(it, true)
                    }
                    if (!hit) continue
                }
                if (topicKind == "title" && !source.textProven) {
                    val syns = meta?.synonyms ?: emptyList()
                    val hit = searchMatch(topicQuery, item.title) ||
                        syns.any { searchMatch(topicQuery, it) }
                    if (!hit) continue
                }
                // Fill real enriched/proven year/rating onto the card.
                val proven = itemYear(item, meta)
                val filled = if (meta != null && (meta.year.isNotBlank() || meta.rating != null)) {
                    item.copy(
                        year = meta.year.ifBlank { proven?.toString() ?: item.year },
                        rating = meta.rating ?: item.rating,
                    )
                } else if (item.year.isBlank() && proven != null) {
                    item.copy(year = proven.toString())
                } else item
                fresh.add(
                    filled to filterMatchScore(
                        filter, filled, source.genreProven, meta, query, source.textProven,
                    ),
                )
            }
            if (fresh.isNotEmpty()) {
                synchronized(collected) { collected.addAll(fresh) }
                onBatch?.invoke(fresh)
            }
        }
        try {
            coroutineScope {
                while (!scan.done && collected.size < target &&
                    (sourcePages < maxSourcePages ||
                        (collected.isEmpty() && sourcePages < maxSourcePages * 3))
                ) {
                    val parallelism = if (scan.sequential) 1
                        else sourceParallelism.coerceIn(1, 6)
                    val batchSources = sources.filter { !it.done }.take(parallelism)
                    if (batchSources.isEmpty()) break
                    // Fetch the batch's pages at once. A slow source
                    // is rotated to the END and retried after faster
                    // sources paint; after 2 timeouts it is given up
                    // (its page only — completeness for the rest is
                    // preserved). (v2.1.38 per-page deadline kept.)
                    val fetchedList = batchSources.map { source ->
                        async {
                            try {
                                Triple(
                                    source,
                                    // (v2.4.1) 25 s even while empty:
                                    // the 10 s empty-list cap killed
                                    // slow genre sections and the
                                    // provider search (its own
                                    // deadline is 35 s) before they
                                    // could answer — two timeouts
                                    // marked the source done forever.
                                    withTimeoutOrNull(25_000) {
                                        fetchFilterSourcePage(scan, source, provider)
                                    },
                                    false,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Triple(source, null, true)
                            }
                        }
                    }.map { it.await() }
                    // Process serially: scan.seen / page advance /
                    // rotation stay single-threaded and exact.
                    val pageWork = mutableListOf<
                        Triple<FilterSource, List<HomeItem>, List<HomeItem>>>()
                    for ((source, fetched, failed) in fetchedList) {
                        scan.scans++
                        sourcePages++
                        if (failed) {
                            // One failing source must not kill the
                            // scan — but (v2.4.1) one transient
                            // failure must not kill the SOURCE
                            // either: rotate it to the end and retry
                            // once; a second failure ends it.
                            source.failures++
                            if (source.failures >= 2 ||
                                sources.count { !it.done } <= 1
                            ) {
                                source.done = true
                            } else {
                                sources.remove(source); sources.add(source)
                            }
                            continue
                        }
                        if (fetched == null) {
                            source.timeouts++
                            if (source.timeouts >= 3 ||
                                sources.count { !it.done } <= 1
                            ) {
                                source.done = true
                            } else {
                                sources.remove(source); sources.add(source)
                            }
                            continue
                        }
                        val (raw, hasNext) = fetched
                        // Advance / finish this source. An empty page
                        // with hasNext (provider filtering) no longer
                        // ends the scan.
                        if (!hasNext) source.done = true else source.page++
                        if (raw.isEmpty()) {
                            source.emptyStreak++
                            if (source.emptyStreak >= 3) source.done = true
                            continue
                        }
                        source.emptyStreak = 0
                        val freshItems = raw.filter { item ->
                            val k = item.id.ifBlank { item.url }
                            k.isNotBlank() && scan.seen.add(k)
                        }
                        // Text + facets combine: catalogue items must
                        // match the text (smart match); engine search
                        // hits are proven.
                        val textOk = when {
                            // Cast: title text proves nothing — every
                            // catalogue item goes to cast enrichment;
                            // only proven cast matches (or engine
                            // search hits) are included.
                            topicKind == "cast" -> freshItems
                            query.isBlank() || source.textProven -> freshItems
                            // Alternate title: synonyms enrich below,
                            // so keep title matches now and synonym
                            // matches after meta.
                            topicKind == "title" -> freshItems
                            else -> freshItems.filter { searchMatch(query, it.title) }
                        }
                        // Cheap known-mismatch pass first, then enrich
                        // the survivors that still need proof (bounded
                        // per page; un-enriched unknowns are included,
                        // not dropped).
                        val candidates = textOk.filter {
                            !filterKnownMismatch(
                                filter, it, source.genreProven, filterMetaOf(it),
                            )
                        }
                        val pageMetaCap = if (topicKind == "cast" || topicKind == "title") {
                            metaBudget
                        } else if (filter.year.isNotBlank() ||
                            filter.language.isNotBlank()
                        ) {
                            minOf(metaBudget, 48)
                        } else {
                            minOf(metaBudget, 32)
                        }
                        // Cast/title search hits are already proven by
                        // the engine search — they never needed
                        // cast/synonym enrichment.
                        val needMeta = candidates.filter {
                            (((topicKind == "cast" || topicKind == "title") &&
                                !source.textProven) ||
                                filterNeedsMeta(filter, it, source.genreProven)) &&
                                filterMetaOf(it) == null
                        }.take(pageMetaCap)
                        if (needMeta.isNotEmpty()) metaBudget -= needMeta.size
                        pageWork.add(Triple(source, candidates, needMeta))
                    }
                    // Publish already-proven / no-meta-needed items
                    // BEFORE enrichment (v2.1.42), then prove the
                    // rest in the pipeline while the next batch
                    // fetches. Inclusion rules identical.
                    for ((source, candidates, needMeta) in pageWork) {
                        val needIds = needMeta.map { it.id }.toSet()
                        emitBatch(source, candidates.filter { it.id !in needIds })
                    }
                    val toEnrich = pageWork.flatMap { it.third }
                    if (toEnrich.isNotEmpty()) {
                        val work = pageWork.filter { it.third.isNotEmpty() }
                        enrichJobs.add(async {
                            enrichFilterMeta(
                                toEnrich,
                                deadlineMs = if (topicKind == "cast" || topicKind == "title") {
                                    12_000
                                } else {
                                    // (v2.4.1) 3 s starved proof:
                                    // up to 48 details calls cannot
                                    // finish in 3 s on a slow
                                    // provider. 6 s, pipelined
                                    // behind fetching as before.
                                    6_000
                                },
                            )
                            for ((source, _, needMeta) in work) {
                                emitBatch(source, needMeta)
                            }
                        })
                        // Backpressure: never let proof lag unboundedly
                        // behind fetching.
                        while (enrichJobs.count { it.isActive } >= 3) {
                            enrichJobs.firstOrNull { it.isActive }?.await()
                        }
                    }
                }
                // The pull returns only when every pipelined proof
                // has emitted — callers' hasNext/done stays honest.
                enrichJobs.forEach { it.await() }
            }
        } catch (e: CancellationException) {
            enrichJobs.forEach { it.cancel() }
            throw e
        }
        return synchronized(collected) { collected.toList() }
    }

    /** One UI page of the exhaustive Home Filter scan. hasNext
     * stays true until every source is done. */
    private suspend fun fetchFilterPage(
        dest: BrowseDestination.List,
        provider: HomeProvider,
        startPage: Int,
        knownSectionIndex: Int,
        onBatch: (suspend (List<HomeItem>) -> Unit)? = null,
    ): FilterPageResult {
        val filter = HomeFilter.decode(dest.sectionName)
        val key = dest.providerKey + "|" + dest.sectionName
        val scan = if (startPage <= 1) {
            FilterScan(key).also { filterScans[key] = it }
        } else {
            filterScans.getOrPut(key) { FilterScan(key) }
        }
        val collected = pullFilterMatches(
            filter, provider, scan,
            onBatch = onBatch?.let { cb -> { batch -> cb(batch.map { it.first }) } },
        ).map { it.first }
        return FilterPageResult(
            items = sortFiltered(filter, collected.distinctBy { it.id }),
            hasNext = !scan.done,
            sectionIndex = -1,
            lastPage = scan.scans.coerceAtLeast(1),
        )
    }

    private data class FilterPageResult(
        val items: List<HomeItem>,
        val hasNext: Boolean,
        val sectionIndex: Int,
        val lastPage: Int,
    )

    // Per-open-generation seen set: the old single global set
    // was mutated by stale list jobs into the next list.
    @Volatile
    private var listSeenSet: MutableSet<String> =
        Collections.synchronizedSet(mutableSetOf())

    private fun seenKeysOf(item: HomeItem): List<String> = buildList {
        if (item.id.isNotBlank()) add("id|" + item.id)
        if (item.url.isNotBlank()) {
            add(
                "url|" + item.repoId + "|" +
                    item.apiName.ifBlank { item.providerName } + "|" + item.url,
            )
        }
    }

    private fun markSeen(seen: MutableSet<String>, item: HomeItem): Boolean {
        val keys = seenKeysOf(item)
        if (keys.any { it in seen }) return false
        seen.addAll(keys)
        return true
    }

    private data class SectionPageResult(
        val items: List<HomeItem>,
        val hasNext: Boolean,
        val usedWholeFallback: Boolean,
        val sectionFound: Boolean,
    )

    /**
     * One exact page fetch. Section kind: direct homeFeedSection
     * by raw index (whole-feed only when index is -1 or the
     * section call answers invalid_input), selecting the exact
     * name+occurrence candidate and ITS hasNext. Fixed/trending
     * kinds page the whole feed and derive their slice, so
     * Series/Movies See All paginates instead of stopping at
     * the first feed slice. no_content = honest empty page.
     */
    private suspend fun fetchListPage(
        provider: HomeProvider,
        identity: ListIdentity,
        page: Int,
        fallbackWhole: Boolean,
    ): SectionPageResult {
        var usedWhole = fallbackWhole || identity.sectionIndex < 0 ||
            identity.kind != "section"
        val data: JSONObject = try {
            if (!usedWhole) {
                try {
                    callData(
                        "homeFeedSection",
                        JSONObject().put("providerName", provider.name)
                            .put("repoId", provider.repoId)
                            .put("page", page)
                            .put("sectionIndex", identity.sectionIndex),
                    )
                } catch (e: EngineError) {
                    if (e.code != "invalid_input") throw e
                    usedWhole = true
                    callData(
                        "homeFeed",
                        JSONObject().put("providerName", provider.name)
                            .put("repoId", provider.repoId)
                            .put("page", page),
                    )
                }
            } else {
                callData(
                    "homeFeed",
                    JSONObject().put("providerName", provider.name)
                        .put("repoId", provider.repoId)
                        .put("page", page),
                )
            }
        } catch (e: EngineError) {
            if (e.code == "no_content") {
                return SectionPageResult(
                    emptyList(), hasNext = false,
                    usedWholeFallback = usedWhole, sectionFound = true,
                )
            }
            throw e
        }
        val sections = parseFeedSections(data, provider)
        val topHasNext = if (data.has("hasNext")) {
            data.optBoolean("hasNext", true)
        } else {
            null
        }
        return when (identity.kind) {
            "section" -> {
                val selected = selectExactSection(
                    sections, identity.sectionIndex,
                    identity.sectionName, identity.occurrence,
                )
                if (selected == null) {
                    SectionPageResult(
                        emptyList(), hasNext = false,
                        usedWholeFallback = usedWhole, sectionFound = false,
                    )
                } else {
                    SectionPageResult(
                        selected.items.distinctBy { it.id },
                        hasNext = selected.hasNext && topHasNext != false,
                        usedWholeFallback = usedWhole, sectionFound = true,
                    )
                }
            }
            "series", "movies" -> SectionPageResult(
                sections.flatMap { it.items }
                    .filter {
                        it.type == if (identity.kind == "series") "series" else "movie"
                    }
                    .distinctBy { it.id },
                hasNext = topHasNext ?: sections.any { it.hasNext },
                usedWholeFallback = true, sectionFound = true,
            )
            "trending" -> {
                // (Step1 S3) Trending pages its OWN section
                // (carried identity, else the trending-named
                // section) — never all sections flattened,
                // which appended unrelated rails from page 2.
                // No such section (Featured fallback): honest
                // end, no sibling content.
                val selected = if (identity.sectionIndex >= 0 ||
                    identity.sectionName.isNotBlank()
                ) {
                    selectExactSection(
                        sections, identity.sectionIndex,
                        identity.sectionName, identity.occurrence,
                    )
                } else {
                    sections.firstOrNull {
                        it.name.trim().lowercase() in TRENDING_NAMES
                    }
                }
                if (selected == null) {
                    SectionPageResult(
                        emptyList(), hasNext = false,
                        usedWholeFallback = true, sectionFound = false,
                    )
                } else {
                    SectionPageResult(
                        selected.items.distinctBy { it.id },
                        hasNext = selected.hasNext && topHasNext != false,
                        usedWholeFallback = true, sectionFound = true,
                    )
                }
            }
            else -> SectionPageResult(
                sections.flatMap { it.items }.distinctBy { it.id },
                hasNext = topHasNext ?: sections.any { it.hasNext },
                usedWholeFallback = true, sectionFound = true,
            )
        }
    }

    private fun openListData(dest: BrowseDestination.List) {
        listJob?.cancel()
        val tok = listToken.incrementAndGet()
        val identity = identityOf(dest)
        val secName = identity.sectionName
        val tapped = dest.items.distinctBy { it.id }
        val seen = Collections.synchronizedSet(mutableSetOf<String>())
        tapped.forEach { markSeen(seen, it) }
        listSeenSet = seen
        // Instant paint of the EXACT tapped items, before any
        // provider resolution or network.
        _uiState.update {
            it.copy(
                list = ListUiState(
                    kind = identity.kind,
                    providerKey = dest.providerKey,
                    sectionIndex = identity.sectionIndex,
                    sectionName = secName,
                    occurrence = identity.occurrence,
                    title = dest.title.ifBlank { listTitleFor(dest) },
                    items = tapped,
                    page = dest.page.coerceAtLeast(1),
                    loading = tapped.isEmpty(),
                    exhausted = dest.hasNext == false && tapped.isNotEmpty(),
                    endReason = if (dest.hasNext == false) "done" else "",
                    hasNext = dest.hasNext,
                ),
            )
        }
        if (tapped.isNotEmpty()) {
            registerItems(tapped.take(384))
            scheduleTitleEnrichment(tapped.take(384))
        }
        listJob = viewModelScope.launch(Dispatchers.IO) {
            fun stillCurrent(): Boolean =
                tok == listToken.get() &&
                    listIdentityMatches(_uiState.value.list, identity)
            try {
                if (identity.kind == "cw") {
                    progressLoaded = false
                    loadProgressRows()
                    if (!stillCurrent()) return@launch
                    val items = buildCwItems()
                    val cwSeen = Collections.synchronizedSet(mutableSetOf<String>())
                    items.forEach { markSeen(cwSeen, it) }
                    listSeenSet = cwSeen
                    _uiState.update {
                        if (!listIdentityMatches(it.list, identity)) it else it.copy(
                            list = it.list?.copy(
                                items = items, page = 1, loading = false,
                                exhausted = true, endReason = "done",
                                hasNext = false, error = null, failedPage = null,
                            ),
                        )
                    }
                    scheduleTitleEnrichment(items.take(384))
                    return@launch
                }
                val provider = resolveListProviderExact(dest.providerKey)
                if (provider == null) {
                    if (stillCurrent()) {
                        _uiState.update {
                            it.copy(
                                list = it.list?.copy(
                                    loading = false,
                                    error = "Provider not available",
                                    failedPage = 1,
                                ),
                            )
                        }
                    }
                    return@launch
                }
                if (identity.kind == "filter" || isTopicKind(identity.kind)) {
                    openFilterTopicList(dest, identity, provider, seen, tok)
                    return@launch
                }
                // Section / trending / series / movies.
                if (tapped.isNotEmpty()) {
                    if (identity.kind == "section" && dest.page <= 1 &&
                        dest.hasNext != false
                    ) {
                        // Refresh ONLY this section's page 1 behind
                        // the instant paint (never whole-feed).
                        _uiState.update {
                            if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                list = it.list?.copy(pageOneRefreshing = true),
                            )
                        }
                        try {
                            val result = fetchListPage(
                                provider, identity, 1, fallbackWhole = false,
                            )
                            if (!stillCurrent()) return@launch
                            if (!result.sectionFound) {
                                _uiState.update {
                                    if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                        list = it.list?.copy(
                                            loading = false, pageOneRefreshing = false,
                                            error = "Section not available",
                                            failedPage = 1,
                                        ),
                                    )
                                }
                                return@launch
                            }
                            val merged = if (result.items.isEmpty()) {
                                tapped
                            } else {
                                val tappedById = tapped.associateBy { it.id }
                                val tappedByUrl = tapped
                                    .filter { it.url.isNotBlank() }
                                    .associateBy { it.url }
                                result.items.map { fresh ->
                                    val old = tappedById[fresh.id]
                                        ?: tappedByUrl[fresh.url]
                                    if (old == null) fresh else mergeHeal(fresh, old)
                                }
                            }
                            val newSeen =
                                Collections.synchronizedSet(mutableSetOf<String>())
                            merged.forEach { markSeen(newSeen, it) }
                            listSeenSet = newSeen
                            registerItems(merged.take(384))
                            scheduleTitleEnrichment(merged.take(384))
                            _uiState.update {
                                if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                    list = it.list?.copy(
                                        items = merged, page = 1, loading = false,
                                        pageOneRefreshing = false,
                                        hasNext = result.hasNext,
                                        exhausted = !result.hasNext ||
                                            result.items.isEmpty(),
                                        endReason = if (!result.hasNext ||
                                            result.items.isEmpty()
                                        ) "done" else "",
                                        error = null, failedPage = null,
                                        sectionFallbackWhole = result.usedWholeFallback,
                                    ),
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (!stillCurrent()) return@launch
                            _uiState.update {
                                if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                    list = it.list?.copy(
                                        loading = false, pageOneRefreshing = false,
                                        error = e.message ?: "Could not load list",
                                        failedPage = 1,
                                    ),
                                )
                            }
                        }
                    } else if (identity.kind in setOf(
                            "trending", "series", "movies",
                        ) && dest.page <= 1 && dest.hasNext != false
                    ) {
                        // (Step1 S3) Fixed kinds merge a fresh
                        // page-1 slice behind the tapped paint:
                        // the tapped slice alone never showed
                        // page-1 items beyond it, then page 2
                        // appended on top. Fresh order first
                        // (heal-merged with the tapped copy),
                        // tapped-only extras kept after. A
                        // failed/empty refresh keeps the tapped
                        // paint silently — never an error over
                        // real content.
                        _uiState.update {
                            if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                list = it.list?.copy(pageOneRefreshing = true),
                            )
                        }
                        try {
                            val result = fetchListPage(
                                provider, identity, 1, fallbackWhole = true,
                            )
                            if (!stillCurrent()) return@launch
                            if (!result.sectionFound || result.items.isEmpty()) {
                                _uiState.update {
                                    if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                        list = it.list?.copy(
                                            loading = false,
                                            pageOneRefreshing = false,
                                            hasNext = if (result.sectionFound) {
                                                it.list?.hasNext
                                            } else {
                                                false
                                            },
                                            exhausted = !result.sectionFound,
                                            endReason = if (result.sectionFound) {
                                                it.list?.endReason ?: ""
                                            } else {
                                                "done"
                                            },
                                            error = null, failedPage = null,
                                        ),
                                    )
                                }
                                return@launch
                            }
                            val tappedById = tapped.associateBy { it.id }
                            val tappedByUrl = tapped
                                .filter { it.url.isNotBlank() }
                                .associateBy { it.url }
                            val freshIds = result.items.map { it.id }.toSet()
                            val freshUrls = result.items
                                .map { it.url }.filter { it.isNotBlank() }.toSet()
                            val merged = (
                                result.items.map { fresh ->
                                    val old = tappedById[fresh.id]
                                        ?: tappedByUrl[fresh.url]
                                    if (old == null) fresh else mergeHeal(fresh, old)
                                } + tapped.filter {
                                    it.id !in freshIds &&
                                        (it.url.isBlank() || it.url !in freshUrls)
                                }
                                ).distinctBy { it.id }
                            val newSeen =
                                Collections.synchronizedSet(mutableSetOf<String>())
                            merged.forEach { markSeen(newSeen, it) }
                            listSeenSet = newSeen
                            registerItems(merged.take(384))
                            scheduleTitleEnrichment(merged.take(384))
                            _uiState.update {
                                if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                    list = it.list?.copy(
                                        items = merged, page = 1, loading = false,
                                        pageOneRefreshing = false,
                                        hasNext = result.hasNext,
                                        exhausted = !result.hasNext,
                                        endReason = if (!result.hasNext) {
                                            "done"
                                        } else {
                                            ""
                                        },
                                        error = null, failedPage = null,
                                        sectionFallbackWhole = result.usedWholeFallback,
                                    ),
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (!stillCurrent()) return@launch
                            _uiState.update {
                                if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                    list = it.list?.copy(
                                        loading = false,
                                        pageOneRefreshing = false,
                                        error = null, failedPage = null,
                                    ),
                                )
                            }
                        }
                    } else {
                        // Tapped page >1 / hasNext=false: continue
                        // from the tapped page, no page-1 refetch
                        // that would skip or repeat.
                        _uiState.update {
                            if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                list = it.list?.copy(
                                    loading = false, error = null, failedPage = null,
                                ),
                            )
                        }
                    }
                    return@launch
                }
                // No tapped items (legacy restore / type list):
                // section fetches its exact page 1 directly;
                // fixed/trending derive from the feed, then page
                // the whole feed from page 2.
                if (identity.kind == "section") {
                    val result = fetchListPage(
                        provider, identity, 1, fallbackWhole = false,
                    )
                    if (!stillCurrent()) return@launch
                    if (!result.sectionFound) {
                        _uiState.update {
                            if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                list = it.list?.copy(
                                    loading = false,
                                    error = "Section not available",
                                    failedPage = 1,
                                ),
                            )
                        }
                        return@launch
                    }
                    result.items.forEach { markSeen(seen, it) }
                    registerItems(result.items.take(384))
                    scheduleTitleEnrichment(result.items.take(384))
                    _uiState.update {
                        if (!listIdentityMatches(it.list, identity)) it else it.copy(
                            list = it.list?.copy(
                                items = result.items, page = 1, loading = false,
                                hasNext = result.hasNext,
                                exhausted = !result.hasNext,
                                endReason = if (!result.hasNext) "done" else "",
                                error = null, failedPage = null,
                                sectionFallbackWhole = result.usedWholeFallback,
                            ),
                        )
                    }
                    return@launch
                }
                val sections = ensureFeed(provider)
                if (!stillCurrent()) return@launch
                val items = listItemsFor(dest, sections)
                items.forEach { markSeen(seen, it) }
                registerItems(items.take(384))
                scheduleTitleEnrichment(items.take(384))
                _uiState.update {
                    if (!listIdentityMatches(it.list, identity)) it else it.copy(
                        list = it.list?.copy(
                            items = items, page = 1, loading = false,
                            hasNext = items.isNotEmpty(),
                            exhausted = items.isEmpty(),
                            endReason = if (items.isEmpty()) "done" else "",
                            error = if (items.isEmpty()) {
                                "No content found"
                            } else {
                                null
                            },
                            failedPage = if (items.isEmpty()) 1 else null,
                        ),
                    )
                }
            } catch (e: TimeoutCancellationException) {
                if (stillCurrent()) {
                    _uiState.update {
                        it.copy(
                            list = it.list?.copy(
                                loading = false, pageOneRefreshing = false,
                                error = "Timed out — try again", failedPage = 1,
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (stillCurrent()) {
                    _uiState.update {
                        it.copy(
                            list = it.list?.copy(
                                loading = false, pageOneRefreshing = false,
                                error = e.message ?: "Could not load list",
                                failedPage = 1,
                            ),
                        )
                    }
                }
            }
        }
    }

    /** Filter/topic exhaustive scan open (unchanged behaviour,
     * exact identity + per-generation seen set). */
    private suspend fun openFilterTopicList(
        dest: BrowseDestination.List,
        identity: ListIdentity,
        provider: HomeProvider,
        seen: MutableSet<String>,
        tok: Long,
    ) {
        val secName = identity.sectionName
        fun stillCurrent(): Boolean =
            tok == listToken.get() &&
                listIdentityMatches(_uiState.value.list, identity)
        val listFilter = when (identity.kind) {
            "filter" -> HomeFilter.decode(dest.sectionName)
            "year" -> HomeFilter(
                year = provenYear(dest.sectionName, "")?.toString()
                    ?: dest.sectionName.trim(),
            )
            "genre" -> HomeFilter(genre = dest.sectionName.trim())
            else -> null
        }
        val listCacheKey = identity.kind + "|" + dest.providerKey + "|" + secName
        val cachedList = filterListCache[listCacheKey]
            ?.takeIf { System.currentTimeMillis() - it.first < 600_000L }
            ?.second.orEmpty()
        if (cachedList.isNotEmpty() && stillCurrent()) {
            registerItems(cachedList.take(384))
            cachedList.forEach { markSeen(seen, it) }
            scheduleTitleEnrichment(cachedList.take(384))
            _uiState.update {
                if (!listIdentityMatches(it.list, identity)) it else it.copy(
                    list = it.list?.copy(
                        items = cachedList, loading = false, hasNext = true,
                    ),
                )
            }
        }
        suspend fun publishBatch(batch: List<HomeItem>) {
            if (!stillCurrent() || batch.isEmpty()) return
            val freshBatch = batch.filter { markSeen(seen, it) }
            if (freshBatch.isEmpty()) return
            registerItems(freshBatch.take(384))
            scheduleTitleEnrichment(freshBatch.take(384))
            var mergedForCache: List<HomeItem>? = null
            _uiState.update {
                val now = it.list
                if (!listIdentityMatches(now, identity) || now == null) {
                    it
                } else {
                    val merged = (if (listFilter != null) {
                        sortFiltered(listFilter, now.items + freshBatch)
                    } else {
                        now.items + freshBatch
                    }).take(MAX_LIST_ITEMS)
                    mergedForCache = merged
                    it.copy(
                        list = now.copy(
                            items = merged, loading = false, hasNext = true,
                        ),
                    )
                }
            }
            mergedForCache?.let { merged ->
                if (filterListCache.size > 24) {
                    filterListCache.keys.firstOrNull { it != listCacheKey }
                        ?.let { filterListCache.remove(it) }
                }
                filterListCache[listCacheKey] =
                    System.currentTimeMillis() to merged.take(2000)
            }
        }
        run {
            val localFilter = when (identity.kind) {
                "filter" -> HomeFilter.decode(dest.sectionName)
                "genre" -> HomeFilter(genre = dest.sectionName.trim())
                "year" -> HomeFilter(
                    year = provenYear(dest.sectionName, "")?.toString()
                        ?: dest.sectionName.trim(),
                )
                else -> HomeFilter()
            }
            val localQuery = if (identity.kind == "cast" || identity.kind == "title") {
                dest.sectionName.trim()
            } else {
                ""
            }
            val localMatches = localFilterMatches(
                localFilter, provider,
                query = localQuery,
                topicKind = if (isTopicKind(identity.kind)) identity.kind else "",
                topicQuery = dest.sectionName.trim(),
            )
            if (localMatches.isNotEmpty()) publishBatch(localMatches)
        }
        var page = 1
        var hasNext = true
        var guard = 0
        while (hasNext && stillCurrent() && guard++ < 10000) {
            if ((_uiState.value.list?.items?.size ?: 0) >= MAX_LIST_ITEMS) break
            if (page > 1) {
                _uiState.update {
                    if (listIdentityMatches(it.list, identity)) {
                        it.copy(list = it.list?.copy(loadingMore = true))
                    } else {
                        it
                    }
                }
            }
            hasNext = if (identity.kind == "filter") {
                val result = fetchFilterPage(dest, provider, page, -1) { batch ->
                    publishBatch(
                        sortFiltered(HomeFilter.decode(dest.sectionName), batch),
                    )
                }
                publishBatch(result.items)
                result.hasNext
            } else {
                val (items, next, _) = fetchTopicPage(dest, provider, page, -1) { batch ->
                    publishBatch(batch)
                }
                publishBatch(items)
                next
            }
            page++
        }
        if (!stillCurrent()) return
        _uiState.update {
            val now = it.list
            if (!listIdentityMatches(now, identity) || now == null) {
                it
            } else {
                it.copy(
                    list = now.copy(
                        page = page - 1, loading = false, loadingMore = false,
                        exhausted = !hasNext || now.items.size >= MAX_LIST_ITEMS,
                        endReason = if (!hasNext) "done" else "",
                        hasNext = hasNext, error = null, failedPage = null,
                    ),
                )
            }
        }
    }

    private fun listTitleFor(dest: BrowseDestination.List): String = when {
        dest.kind == "filter" -> {
            val labels = HomeFilter.decode(dest.sectionName).activeLabels().map { it.second }
            if (labels.isEmpty()) "Filter" else labels.joinToString(" • ")
        }
        isTopicKind(dest.kind) -> dest.sectionName
        dest.kind == "series" -> BrowseStrings.SERIES
        dest.kind == "movies" -> BrowseStrings.MOVIES
        dest.kind == "cw" -> BrowseStrings.CONTINUE_WATCHING
        dest.kind == "trending" -> dest.title.ifBlank { BrowseStrings.FEATURED }
        else -> sectionNameFor(dest).ifBlank { BrowseStrings.FEATURED }
    }

    /** Manual footer Retry: refetches the exact failed page
     * (page 1 included). The scroll sentinel uses the
     * non-manual path and never auto-retries an error. */
    fun retryListPage() = loadNextListPage(manualRetry = true)

    fun loadNextListPage(manualRetry: Boolean = false) {
        val state = _uiState.value.list ?: return
        if (state.loading || state.loadingMore || state.pageOneRefreshing) return
        if (state.kind == "cw") return
        if (state.error != null && !manualRetry) return
        if (state.exhausted && state.failedPage == null) return
        val identity = identityOf(state)
        val targetPage = state.failedPage ?: (state.page + 1)
        if (targetPage > MAX_LIST_PAGES &&
            state.kind != "filter" && !isTopicKind(state.kind)
        ) {
            _uiState.update {
                if (listIdentityMatches(it.list, identity)) {
                    it.copy(
                        list = it.list?.copy(
                            exhausted = true, endReason = "cap-pages",
                            error = null, failedPage = null,
                        ),
                    )
                } else {
                    it
                }
            }
            return
        }
        // Page-1 retry reopens with the painted items as the
        // tapped set: exact section refresh / provider resolve
        // runs again, never page 2.
        if (targetPage <= 1 && state.kind != "filter" &&
            !isTopicKind(state.kind)
        ) {
            openListData(
                BrowseDestination.List(
                    kind = state.kind,
                    providerKey = state.providerKey,
                    sectionIndex = state.sectionIndex,
                    sectionName = state.sectionName,
                    occurrence = state.occurrence,
                    page = 1,
                    hasNext = state.hasNext,
                    items = state.items,
                    title = state.title,
                ),
            )
            return
        }
        val seen = listSeenSet
        val tok = listToken.incrementAndGet()
        listJob?.cancel()
        listJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                if (listIdentityMatches(it.list, identity)) {
                    it.copy(list = it.list?.copy(loadingMore = true, error = null))
                } else {
                    it
                }
            }
            fun stillCurrent(): Boolean =
                tok == listToken.get() &&
                    listIdentityMatches(_uiState.value.list, identity)
            try {
                val provider = resolveListProviderExact(state.providerKey)
                    ?: throw EngineError(
                        "provider_not_available", "Provider not available",
                    )
                if (isTopicKind(state.kind) || state.kind == "filter") {
                    loadNextFilterTopicPage(
                        state, identity, provider, seen, targetPage, tok,
                    )
                    return@launch
                }
                var page = targetPage
                var zeroNewProbes = 0
                while (true) {
                    val result = fetchListPage(
                        provider, identity, page, state.sectionFallbackWhole,
                    )
                    if (!stillCurrent()) return@launch
                    if (!result.sectionFound) {
                        // Section absent past page 1 = end of the
                        // exact section, never a sibling append.
                        _uiState.update {
                            if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                list = it.list?.copy(
                                    loadingMore = false, exhausted = true,
                                    endReason = "done", hasNext = false,
                                    error = null, failedPage = null,
                                ),
                            )
                        }
                        return@launch
                    }
                    val fresh = result.items.filter { markSeen(seen, it) }
                    registerItems(fresh.take(384))
                    if (fresh.isNotEmpty()) {
                        scheduleTitleEnrichment(fresh.take(384))
                    }
                    var mergedSize = 0
                    _uiState.update {
                        val now = it.list
                        if (!listIdentityMatches(now, identity) || now == null) {
                            it
                        } else {
                            val merged = (now.items + fresh)
                                .take(MAX_LIST_ITEMS)
                            mergedSize = merged.size
                            it.copy(
                                list = now.copy(
                                    items = merged, page = page,
                                    loadingMore = false,
                                    hasNext = result.hasNext,
                                    exhausted = !result.hasNext ||
                                        merged.size >= MAX_LIST_ITEMS ||
                                        page >= MAX_LIST_PAGES,
                                    endReason = when {
                                        merged.size >= MAX_LIST_ITEMS -> "cap-items"
                                        !result.hasNext -> "done"
                                        page >= MAX_LIST_PAGES -> "cap-pages"
                                        else -> ""
                                    },
                                    error = null, failedPage = null,
                                    sectionFallbackWhole = result.usedWholeFallback,
                                ),
                            )
                        }
                    }
                    if (fresh.isNotEmpty()) return@launch
                    // Bounded zero-new probing: advance past
                    // duplicate-only pages (max 2 probes), then
                    // honestly exhaust instead of looping.
                    zeroNewProbes++
                    if (!result.hasNext || zeroNewProbes >= 2 ||
                        page >= MAX_LIST_PAGES || mergedSize >= MAX_LIST_ITEMS
                    ) {
                        _uiState.update {
                            if (!listIdentityMatches(it.list, identity)) it else it.copy(
                                list = it.list?.copy(
                                    loadingMore = false, exhausted = true,
                                    endReason = if (result.hasNext) {
                                        "zero-new"
                                    } else {
                                        "done"
                                    },
                                    hasNext = result.hasNext,
                                ),
                            )
                        }
                        return@launch
                    }
                    page++
                    _uiState.update {
                        if (listIdentityMatches(it.list, identity)) {
                            it.copy(list = it.list?.copy(loadingMore = true))
                        } else {
                            it
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!stillCurrent()) return@launch
                val code = (e as? EngineError)?.code ?: ""
                if (code == "no_content") {
                    _uiState.update {
                        if (listIdentityMatches(it.list, identity)) {
                            it.copy(
                                list = it.list?.copy(
                                    loadingMore = false, exhausted = true,
                                    endReason = "done", hasNext = false,
                                    error = null, failedPage = null,
                                ),
                            )
                        } else {
                            it
                        }
                    }
                } else {
                    _uiState.update {
                        if (listIdentityMatches(it.list, identity)) {
                            it.copy(
                                list = it.list?.copy(
                                    loadingMore = false,
                                    error = e.message ?: "Could not load more",
                                    failedPage = targetPage,
                                ),
                            )
                        } else {
                            it
                        }
                    }
                    showToast(ZaynI18n.t("Could not load more — try again"))
                }
            }
        }
    }

    private suspend fun loadNextFilterTopicPage(
        state: ListUiState,
        identity: ListIdentity,
        provider: HomeProvider,
        seen: MutableSet<String>,
        targetPage: Int,
        tok: Long,
    ) {
        fun stillCurrent(): Boolean =
            tok == listToken.get() &&
                listIdentityMatches(_uiState.value.list, identity)
        try {
            val dest = BrowseDestination.List(
                kind = state.kind, providerKey = state.providerKey,
                sectionIndex = state.sectionIndex,
                sectionName = state.sectionName,
                occurrence = state.occurrence,
            )
            val moreFilter = when (state.kind) {
                "filter" -> HomeFilter.decode(state.sectionName)
                "year" -> HomeFilter(
                    year = provenYear(state.sectionName, "")?.toString()
                        ?: state.sectionName.trim(),
                )
                "genre" -> HomeFilter(genre = state.sectionName.trim())
                else -> null
            }
            suspend fun publishMore(batch: List<HomeItem>) {
                if (!stillCurrent() || batch.isEmpty()) return
                val fresh = batch.filter { markSeen(seen, it) }
                if (fresh.isEmpty()) return
                registerItems(fresh.take(384))
                scheduleTitleEnrichment(fresh.take(384))
                _uiState.update {
                    val now = it.list
                    if (!listIdentityMatches(now, identity) || now == null) {
                        it
                    } else {
                        val merged = (now.items + fresh).take(MAX_LIST_ITEMS)
                        it.copy(
                            list = now.copy(
                                items = (if (moreFilter != null) {
                                    sortFiltered(moreFilter, merged)
                                } else {
                                    merged
                                }).take(MAX_LIST_ITEMS),
                                loading = false, hasNext = true,
                            ),
                        )
                    }
                }
            }
            val pageItems: List<HomeItem>
            val hasNext: Boolean
            var consumedPage = targetPage
            if (state.kind == "filter") {
                val result = fetchFilterPage(
                    dest, provider, targetPage, state.sectionIndex,
                ) { batch -> publishMore(batch) }
                pageItems = result.items
                hasNext = result.hasNext
                consumedPage = result.lastPage
            } else {
                val triple = fetchTopicPage(
                    dest, provider, targetPage, state.sectionIndex,
                ) { batch -> publishMore(batch) }
                pageItems = triple.first
                hasNext = triple.second
            }
            if (!stillCurrent()) return
            val newItems = pageItems.filter { markSeen(seen, it) }
            registerItems(newItems.take(384))
            if (newItems.isNotEmpty()) {
                scheduleTitleEnrichment(newItems.take(384))
            }
            _uiState.update {
                val now = it.list
                if (!listIdentityMatches(now, identity) || now == null) {
                    it
                } else {
                    val mergedRaw = (now.items + newItems).take(MAX_LIST_ITEMS)
                    val merged = if (moreFilter != null) {
                        sortFiltered(moreFilter, mergedRaw)
                    } else {
                        mergedRaw
                    }
                    it.copy(
                        list = now.copy(
                            items = merged, page = consumedPage,
                            loadingMore = false, hasNext = hasNext,
                            exhausted = !hasNext ||
                                merged.size >= MAX_LIST_ITEMS,
                            endReason = if (!hasNext) "done" else "",
                            error = null, failedPage = null,
                        ),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!stillCurrent()) return
            val code = (e as? EngineError)?.code ?: ""
            _uiState.update {
                if (listIdentityMatches(it.list, identity)) {
                    it.copy(
                        list = it.list?.copy(
                            loadingMore = false,
                            exhausted = code == "no_content",
                            endReason = if (code == "no_content") "done" else "",
                            error = if (code == "no_content") {
                                null
                            } else {
                                e.message ?: "Could not load more"
                            },
                            failedPage = if (code == "no_content") {
                                null
                            } else {
                                targetPage
                            },
                        ),
                    )
                } else {
                    it
                }
            }
            if (code != "no_content") {
                showToast(ZaynI18n.t("Could not load more — try again"))
            }
        }
    }

    fun cancelListLoad() {
        listJob?.cancel()
    }

    // ---- library / watchlist ----

    fun loadLibrary() {
        libraryJob?.cancel()
        libraryJob = viewModelScope.launch(Dispatchers.IO) {
            // (v2.1.28 Fix 3) Known library paints instantly: the
            // loading state only shows when nothing is known yet.
            // Progress is re-read every entry — the progressLoaded
            // gate froze history/CW at the first load all process.
            _uiState.update {
                it.copy(
                    library = it.library.copy(
                        loading = it.library.entries.isEmpty() && it.library.history.isEmpty(),
                        error = null,
                    ),
                )
            }
            try {
                // (v2.1.38 perf) Library + progress are independent
                // local Room reads; they ran strictly one after the
                // other on every Search/Details/List/Library entry.
                // Fetch both at once (progressLoaded reset first, so
                // the progress re-read rule above is unchanged).
                progressLoaded = false
                val (data, _) = coroutineScope {
                    val libraryDeferred = async { callData("library", JSONObject()) }
                    val progressDeferred = async { loadProgressRows() }
                    libraryDeferred.await() to progressDeferred.await()
                }
                // (v2.1.30) Stored rows saved while the provider title
                // was blank heal from the store, then enrich if still
                // blank — Library/History never sit on "Untitled".
                val entries = parseLibrary(data).map { e ->
                    if (e.title.isBlank()) {
                        val h = healed["${e.providerName}|${e.url}"]
                        if (h != null && h.title.isNotBlank()) e.copy(title = h.title) else e
                    } else {
                        e
                    }
                }
                val history = buildHistory().map { e ->
                    if (e.title.isBlank()) {
                        val h = healed["${e.providerName}|${e.url}"]
                        if (h != null && h.title.isNotBlank()) e.copy(title = h.title) else e
                    } else {
                        e
                    }
                }
                _uiState.update {
                    it.copy(library = it.library.copy(entries = entries, history = history, loading = false))
                }
                scheduleTitleEnrichment(
                    (entries.filter { it.title.isBlank() || it.poster.isBlank() }.map {
                        HomeItem(
                            it.id, it.title, it.type, it.poster, it.year, null, it.url,
                            it.apiName.ifBlank { it.providerName }, it.providerName, "",
                            repoId = it.repoId,
                        )
                    } + history.filter { it.title.isBlank() || it.poster.isBlank() }.map {
                        HomeItem(it.base, it.title, "movie", it.poster, "", null, it.url, it.providerName, it.providerName, "")
                    }),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(library = it.library.copy(loading = false, error = e.message ?: "Could not load library")) }
            }
        }
    }

    private fun parseLibrary(data: JSONObject): List<LibraryEntry> {
        val arr = data.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<LibraryEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                LibraryEntry(
                    // (v2.1.29 Bug 1) Fallback id url|provider: two
                    // rows missing id used to share key "" and crash.
                    id = o.str("id", "").ifBlank {
                        "${o.str("url", "")}|${o.str("providerName", "")}"
                    },
                    title = cleanNull(o.str("title", "")),
                    type = o.str("type", "movie"),
                    poster = o.str("poster", ""),
                    year = o.str("year", ""),
                    syn = o.str("syn", ""),
                    status = o.str("status", ""),
                    providerName = o.str("providerName", ""),
                    url = o.str("url", ""),
                    addedAt = o.optLong("addedAt", 0),
                    updatedAt = o.optLong("updatedAt", 0),
                    progressSec = o.optInt("progressSec", 0),
                    durationSec = o.optInt("durationSec", 0),
                    progressEp = o.str("progressEp", ""),
                    providerIconUrl = cleanNull(o.str("providerIconUrl", "")),
                    providerPluginName = cleanNull(o.str("providerPluginName", "")),
                    // (plugin-auto round) Engine-stamped identity
                    // so blank Library titles enrich against the
                    // RIGHT repo/api instead of a blank repoId.
                    repoId = cleanNull(o.str("repoId", "")),
                    apiName = cleanNull(o.str("apiName", "")),
                ),
            )
        }
        return out.distinctBy { it.id }
    }

    fun setLibraryFilter(filter: String) {
        if (filter !in LIB_FILTERS) return
        _uiState.update { it.copy(library = it.library.copy(filter = filter)) }
    }

    /** (v2.1.23 Fix 13) Host-level CW menu (Home long-press via MainActivity). */
    fun showCwMenu(entry: CwEntry) {
        _uiState.update { it.copy(cwMenu = entry) }
    }

    fun dismissCwMenu() {
        _uiState.update { it.copy(cwMenu = null) }
    }

    fun filteredLibraryEntries(): List<LibraryEntry> {
        val filter = _uiState.value.library.filter
        return _uiState.value.library.entries.filter { filter == "all" || it.status == filter }
    }

    /** Long-press menu membership toggle — deliberately different from togglePlanToWatch:
     * in library under ANY status → REMOVE entirely; not in library → add as plantowatch. */
    fun toggleLibraryMembership(entry: LibraryEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                callData("librarySet", JSONObject().put("id", entry.id).put("status", "remove"))
                showToast(BrowseStrings.libraryRemoved(isBengali()))
                loadLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(BrowseStrings.libraryAddFailed(isBengali()))
            }
        }
    }

    fun addToLibraryAsPlanToWatch(item: HomeItem) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // (Step1 S10) Stale-menu guard: already in the
                // library under any status = no demotion to
                // Plan to Watch.
                val existing = _uiState.value.library.entries.firstOrNull {
                    it.url == item.url && it.providerName == item.providerName
                } ?: findLibraryEntry(item)
                if (existing != null) {
                    showToast(
                        ZaynI18n.t(
                            "Already in your Library",
                            "ইতিমধ্যে Library-তে আছে",
                        ),
                    )
                    loadLibrary()
                    return@launch
                }
                val data = callData(
                    "librarySet",
                    JSONObject().put("url", item.url).put("providerName", item.providerName)
                        .put("status", "plantowatch").put("title", item.title)
                        .put("type", item.type).put("poster", item.poster).put("year", item.year),
                )
                if (data.str("status", "").isBlank()) {
                    showToast(BrowseStrings.libraryAddFailed(isBengali()))
                    return@launch
                }
                showToast(BrowseStrings.libraryAdded(isBengali()))
                loadLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(BrowseStrings.libraryAddFailed(isBengali()))
            }
        }
    }

    /** Mark as watched: library → completed + completed progress markers (or row delete
     * when no duration is known — a fabricated duration is forbidden, HTML :11599-11632). */
    fun markWatched(entry: LibraryEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                callData("librarySet", JSONObject().put("id", entry.id).put("status", "completed"))
                loadProgressRows()
                val rows = rowsForUrl(entry.url, entry.providerName)
                for (row in rows) {
                    val pos = row.optInt("posSec", 0)
                    val dur = row.optInt("durSec", 0)
                    if (pos <= 0) continue
                    if (dur > 0) {
                        callData(
                            "progressSet",
                            JSONObject().put("title", entry.title).put("posSec", dur).put("durSec", dur)
                                .put("url", entry.url).put("providerName", entry.providerName)
                                .put("ep", row.str("ep", "")),
                        )
                    } else {
                        callData(
                            "clearProgress",
                            JSONObject().put("title", entry.title).put("url", entry.url)
                                .put("providerName", entry.providerName).put("ep", row.str("ep", "")),
                        )
                    }
                }
                loadLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(ZaynI18n.t("Could not mark as watched"))
            }
        }
    }

    /** (v2.1.29 Bug 10) Mark-as-watched from a non-library surface:
     * creates a completed library entry when none exists (existing
     * librarySet arm) instead of the old silent no-op. */
    fun markWatchedItem(item: HomeItem) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val existing = _uiState.value.library.entries.firstOrNull {
                    it.url == item.url && it.providerName == item.providerName
                } ?: findLibraryEntry(item)
                if (existing != null) {
                    markWatched(existing)
                    return@launch
                }
                val data = callData(
                    "librarySet",
                    JSONObject().put("url", item.url).put("providerName", item.providerName)
                        .put("status", "completed").put("title", item.title)
                        .put("type", item.type).put("poster", item.poster)
                        .put("year", item.year)
                        .put("syn", _uiState.value.details?.takeIf { it.item.id == item.id }?.syn ?: ""),
                )
                if (data.str("status", "").isBlank()) {
                    showToast(ZaynI18n.t("Could not mark as watched"))
                    return@launch
                }
                // Same progress completion as markWatched(entry).
                loadProgressRows()
                for (row in rowsForUrl(item.url, item.providerName)) {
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
                showToast(BrowseStrings.markedWatched(isBengali()))
                loadLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(ZaynI18n.t("Could not mark as watched"))
            }
        }
    }

    /** Remove from Continue Watching: deletes EVERY progress row for the item.
     * Library is deliberately untouched (coordinator decision, HTML :11643-11652). */
    fun removeFromContinueWatching(entry: HistoryEntry) {
        // (v2.1.39) Blank-url legacy rows remove by title+provider
        // in the engine; only a fully blank identity is refused.
        if (entry.url.isBlank() && entry.title.isBlank()) {
            showToast(ZaynI18n.t("Could not remove"))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Engine clears every key/identity variant and
                // tombstones them so sync cannot resurrect the card.
                callData(
                    "clearProgressContent",
                    JSONObject().put("title", entry.title).put("url", entry.url)
                        .put("providerName", entry.providerName),
                )
                // (v2.1.33) The removed card must vanish NOW: drop it
                // from the open CW list and the progress cache (the
                // list was never refreshed after Remove, so the item
                // stayed on screen — owner report).
                progressRows = progressRows.filterNot {
                    (entry.url.isNotBlank() && it.str("url", "") == entry.url) ||
                        (it.str("url", "").isBlank() && it.str("title", "") == entry.title)
                }
                _uiState.update { st ->
                    val list = st.list
                    if (list != null && list.kind == "cw") {
                        st.copy(
                            list = list.copy(
                                items = list.items.filterNot { it.id == "cw-${entry.base}" },
                            ),
                        )
                    } else {
                        st
                    }
                }
                loadLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(ZaynI18n.t("Could not remove"))
            }
        }
    }

    /** Start from beginning: awaits the clear first, then plays at 0 (HTML :11676-11700). */
    fun playFromBeginning(entry: HistoryEntry) {
        TitleEnricher.noteForegroundActivity()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // (v2.1.29 Bug 29) Blank url: clear nothing, still play.
                if (entry.url.isNotBlank()) {
                    loadProgressRows()
                    val rows = rowsForUrl(entry.url, entry.providerName)
                    for (row in rows) {
                        callData(
                            "clearProgress",
                            JSONObject().put("title", entry.title).put("url", entry.url)
                                .put("providerName", entry.providerName).put("ep", row.str("ep", "")),
                        )
                    }
                }
                progressRows = emptyList()
                progressLoaded = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
            val item = HomeItem(
                id = "cw-${entry.base}", title = entry.title,
                type = if (entry.ep.isNotBlank()) "series" else "movie",
                poster = entry.poster, year = "", rating = null, url = entry.url,
                apiName = entry.providerName, providerName = entry.providerName, mainUrl = "",
            )
            onNavigate(BrowseNav.Play(item, 0))
        }
    }

    // ---- progress / resume / CW / history ----

    private suspend fun loadProgressRows() {
        // (v2.1.24 B7) Single-flight under the mutex: two concurrent callers
        // must not both pass the progressLoaded check and fetch twice.
        progressMutex.withLock {
            if (progressLoaded) return
            try {
                val data = callData("progressAll", JSONObject())
                val rows = mutableListOf<JSONObject>()
                val keys = data.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    data.optJSONObject(k)?.let { rows.add(it) }
                }
                progressRows = rows
                progressLoaded = true
                _uiState.update { it.copy(progressTick = it.progressTick + 1) }
            } catch (e: Exception) {
                progressRows = emptyList()
            }
        }
    }

    fun refreshProgress() {
        progressLoaded = false
        viewModelScope.launch(Dispatchers.IO) {
            loadProgressRows()
            val history = buildHistory()
            _uiState.update { it.copy(library = it.library.copy(history = history)) }
        }
    }

    /** (v2.1.29 Bug 29) Progress rows for ONE title: url AND
     * providerName. A blank url matches nothing — the old shape
     * matched EVERY blank-url row, so one Remove/Mark-watched
     * cleared unrelated titles' progress. */
    private fun rowsForUrl(url: String, providerName: String): List<JSONObject> =
        if (url.isBlank()) {
            emptyList()
        } else {
            progressRows.filter {
                it.str("url", "") == url &&
                    it.str("providerName", "") == providerName
            }
        }

    /** (Step1 S1) One progress row = this item? Progress rows
     * carry url/providerName/title/ep (no repoId/apiName
     * today; checked when present). Primary: exact url +
     * provider (providerName or apiName form), so a healed/
     * renamed title still resumes. Legacy: blank row url
     * needs exact title + provider; a blank row provider
     * needs exact url + title. Title alone never matches. */
    private fun progressRowMatches(p: JSONObject, item: HomeItem): Boolean {
        val rowRepo = p.str("repoId", "")
        if (rowRepo.isNotBlank() && item.repoId.isNotBlank() &&
            rowRepo != item.repoId
        ) return false
        val rowApi = p.str("apiName", "")
        if (rowApi.isNotBlank() && item.apiName.isNotBlank() &&
            rowApi != item.apiName && rowApi != item.providerName
        ) return false
        val rowUrl = p.str("url", "")
        val rowProvider = p.str("providerName", "")
        val providerOk = rowProvider.isNotBlank() &&
            (rowProvider == item.providerName || rowProvider == item.apiName)
        val titleOk = item.title.isNotBlank() &&
            cleanNull(p.str("title", "")) == item.title
        return when {
            rowUrl.isNotBlank() && item.url.isNotBlank() ->
                rowUrl == item.url && (providerOk ||
                    (rowProvider.isBlank() && titleOk))
            rowUrl.isBlank() -> titleOk && providerOk
            else -> titleOk && providerOk
        }
    }

    /** Resume rules: resume OFF -> 0; pos <= 10 -> 0;
     * pos >= dur-30 -> 0. (Step1 S1) Identity via
     * progressRowMatches (url+provider primary, never
     * title-keyed); a blank epKey (movie / playItem) matches
     * ONLY ep-blank rows, so an episode position never leaks
     * into a movie/series-level play; newest row wins
     * (furthest only as tiebreak), not max position. */
    fun resumeSecFor(item: HomeItem, epKey: String): Int {
        if (!_uiState.value.resumeEnabled) return 0
        // (v2.1.43 season fix) Legacy "E<n>" progress is adopted
        // only by season 1 (its overwhelmingly likely owner);
        // later seasons must never inherit it.
        val legacyKey = Regex("^S1E(\\d+)$").matchEntire(epKey)
            ?.let { "E${it.groupValues[1]}" }
        var bestPos = 0
        var bestAt = -1L
        for (p in progressRows) {
            if (!progressRowMatches(p, item)) continue
            val rowEp = p.str("ep", "")
            if (epKey.isBlank()) {
                if (rowEp.isNotBlank()) continue
            } else if (rowEp != epKey && rowEp != legacyKey) {
                continue
            }
            if (p.optBoolean("completed", false)) continue
            val pos = p.optInt("posSec", 0)
            val dur = p.optInt("durSec", 0)
            if (pos <= 10) continue
            if (dur > 0 && pos >= dur - 30) continue
            val at = p.optLong("updatedAt", 0)
            if (at > bestAt || (at == bestAt && pos > bestPos)) {
                bestAt = at
                bestPos = pos
            }
        }
        return bestPos
    }

    /** (v2.1.40 Style A) Real watch state for one episode row:
     * fraction watched (null = none/unknown) + finished flag, from
     * the same progress rows resume uses. Nothing invented.
     * (Step1 S1) Shared identity matcher; the NEWEST matching
     * row decides (a rewatch after finishing shows progress,
     * not a stale finished tick). */
    fun episodeWatchState(item: HomeItem, ep: EpisodeRow): Pair<Float?, Boolean> {
        val epKey = ep.progressKey().ifBlank { return null to false }
        // Legacy season-less progress belongs to season 1 only.
        val legacyKey = if (ep.season == 1 && ep.episode != null) "E${ep.episode}" else null
        var newest: JSONObject? = null
        var newestAt = -1L
        var newestPos = -1
        for (p in progressRows) {
            if (!progressRowMatches(p, item)) continue
            val rowEp = p.str("ep", "")
            if (rowEp != epKey && rowEp != legacyKey) continue
            val pos = p.optInt("posSec", 0)
            val at = p.optLong("updatedAt", 0)
            if (at > newestAt || (at == newestAt && pos > newestPos)) {
                newest = p
                newestAt = at
                newestPos = pos
            }
        }
        val p = newest ?: return null to false
        val pos = p.optInt("posSec", 0)
        val dur = p.optInt("durSec", 0)
        val watched = p.optBoolean("completed", false) ||
            (dur > 0 && pos >= dur - 30 && pos > 10)
        val fraction = if (!watched && pos > 10 && dur > 0) {
            (pos.toFloat() / dur).coerceIn(0f, 1f)
        } else {
            null
        }
        return fraction to watched
    }

    /** (Step1 S2) Group winner = newest updatedAt UNFINISHED
     * row (furthest position only as tiebreak); History
     * (includeFinished) falls back to the newest finished row
     * only when no unfinished row exists. Most-recent first.
     * The old furthest-episode rule showed S1E10's episode/
     * position with S2E1's recency. */
    private fun buildCwEntries(rows: List<JSONObject>, includeFinished: Boolean): List<CwEntry> {
        data class Group(
            var title: String, var url: String, var providerName: String, var poster: String,
            var posSec: Int, var durSec: Int, var ep: String, var updatedAt: Long,
            var finished: Boolean,
        )
        val groups = linkedMapOf<String, Group>()
        for (p in rows) {
            val title = cleanNull(p.str("title", ""))
            if (title.isBlank()) continue
            val pos = p.optInt("posSec", 0)
            if (pos <= 0) continue
            val dur = p.optInt("durSec", 0)
            val finished = p.optBoolean("completed", false) ||
                (dur > 0 && pos >= dur - 30)
            if (!includeFinished && finished) continue
            // (v2.1.29 Bug 29) Group by url+providerName: the same
            // url from two providers is two titles, never one card.
            val urlPart = p.str("url", "").ifBlank { title }
            val base = "$urlPart|${p.str("providerName", "")}"
            val at = p.optLong("updatedAt", 0)
            val g = groups[base]
            if (g == null) {
                groups[base] = Group(
                    title, p.str("url", ""), p.str("providerName", ""),
                    p.str("poster", ""), pos, dur, p.str("ep", ""), at,
                    finished,
                )
            } else {
                // Unfinished beats finished; within the same
                // class newest wins, furthest breaks ties.
                val wins = when {
                    g.finished && !finished -> true
                    !g.finished && finished -> false
                    at != g.updatedAt -> at > g.updatedAt
                    else -> pos > g.posSec
                }
                if (wins) {
                    g.title = title
                    g.url = p.str("url", "")
                    g.providerName = p.str("providerName", "")
                    if (p.str("poster", "").isNotBlank()) {
                        g.poster = p.str("poster", "")
                    }
                    g.posSec = pos
                    g.durSec = dur
                    g.ep = p.str("ep", "")
                    g.updatedAt = at
                    g.finished = finished
                } else if (g.poster.isBlank()) {
                    g.poster = p.str("poster", "")
                }
            }
        }
        return groups.entries.sortedByDescending { it.value.updatedAt }
            .map { (base, g) ->
                CwEntry(
                    base = base, title = g.title, url = g.url,
                    providerName = g.providerName, poster = g.poster, posSec = g.posSec,
                    durSec = g.durSec, ep = g.ep, updatedAt = g.updatedAt,
                )
            }
    }

    private fun buildCwItems(): List<HomeItem> {
        return buildCwEntries(progressRows, includeFinished = false).map { entry ->
            HomeItem(
                id = "cw-${entry.base}", title = entry.title,
                type = if (entry.ep.isNotBlank()) "series" else "movie",
                poster = entry.poster, year = "", rating = null, url = entry.url,
                apiName = entry.providerName, providerName = entry.providerName, mainUrl = "",
            )
        }
    }

    /** Watch History: finished titles included (v1.0.19 P18-05). */
    private fun buildHistory(): List<HistoryEntry> {
        return buildCwEntries(progressRows, includeFinished = true).map {
            HistoryEntry(
                base = it.base, title = it.title, url = it.url, providerName = it.providerName,
                poster = it.poster, posSec = it.posSec, durSec = it.durSec, ep = it.ep,
                updatedAt = it.updatedAt,
            )
        }
    }

    override fun onCleared() {
        providerJob?.cancel()
        feedJob?.cancel()
        searchJob?.cancel()
        psearchJob?.cancel()
        searchFilterJob?.cancel()
        searchDebounceJob?.cancel()
        psearchDebounceJob?.cancel()
        detailsJob?.cancel()
        cancelPendingWarm()
        detailsPrefetchJob?.cancel()
        feedRetryJob?.cancel()
        listJob?.cancel()
        libraryJob?.cancel()
        super.onCleared()
    }
}
