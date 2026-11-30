package app.netlify.zaynplay.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.netlify.zaynplay.engine.EngineStore
import app.netlify.zaynplay.engine.ZaynEngine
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * (Phase 1 native Home) Home screen state + data.
 *
 * Calls [ZaynEngine.call] DIRECTLY with the existing engine instance
 * (never a second ZaynEngine). All engine calls run on Dispatchers.IO in
 * [viewModelScope]; composables only collect [uiState]. No network request
 * runs inside a composable. Feed caching mirrors the JS `FEED_MEM` rule
 * (inventory §2.3): in-memory only, 5-min freshness, a good cached feed is
 * never overwritten by an empty one. There is NO persisted feed cache in
 * Phase 1 — the JS one lives in WebView localStorage, unreachable from
 * Kotlin — so a cold start always fetches.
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
 * Deliberately NOT ported in Phase 1 (see MIGRATION-PLAN.md §10): title
 * healing / enrichment (blank provider titles stay blank), adjacent-tab
 * prefetch, update banner, `perfFirstPaint`.
 */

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
)

data class HomeProvider(
    val key: String, // "<repoId>|<name>"
    val repoId: String,
    val name: String,
    val parent: String, // repo name
    val mainUrl: String,
    val lang: String,
    val healthBad: Boolean,
)

data class HomeSection(val name: String, val items: List<HomeItem>)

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

/** Navigation out of Compose Home into existing WebView screens. */
sealed class HomeNav {
    data class Details(val item: HomeItem) : HomeNav()
    data class Play(val item: HomeItem, val resumeSec: Int) : HomeNav()
    data class PlayCw(val entry: CwEntry) : HomeNav()
    /** kind: "trending" | "series" | "movies" | "cw" | numeric dynamic index as string. */
    data class SeeAll(val kind: String) : HomeNav()
    data class Go(val route: String) : HomeNav() // "psearch" | "settings" | "search" | "library" | "downloads" | "home"
}

data class HomeUiState(
    val providers: List<HomeProvider> = emptyList(),
    val selectedKey: String? = null,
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
    /** Feed error shown only when nothing is on screen (else [feedNotice]). */
    val feedError: String? = null,
    /** Feed error with a stale feed still on screen (JS toasts; no toast infra here). */
    val feedNotice: String? = null,
    val showPicker: Boolean = false,
    /** "url|providerName" keys currently in the library as plan-to-watch. */
    val planToWatchKeys: Set<String> = emptySet(),
    val resumeEnabled: Boolean = true,
    val rowTrend: Boolean = true,
    val rowCw: Boolean = true,
    val bottomTitles: Boolean = true,
)

class HomeViewModel(
    private val engine: ZaynEngine,
    private val store: EngineStore,
    val formFactor: String,
    private val onNavigate: (HomeNav) -> Unit,
) : ViewModel() {

    // BISECT STUB (temporary, diagnostic only): the full implementation is
    // restored from /tmp/phase1-bisect-backup/ after this experiment. Data
    // classes above are kept verbatim; only this class body is stubbed, to
    // test whether the CONFLICTING_JVM_DECLARATIONS crash lives in the
    // ViewModel implementation (EngineError, Group, coroutines, companion).
    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    var onProviderSelected: ((String) -> Unit)? = null

    fun loadProviders(force: Boolean = false) {}
    fun onPageReady() {}
    fun applySavedProvider(key: String?) {}
    fun selectProvider(key: String, userInitiated: Boolean = true) {}
    fun refreshFeed() {}
    fun retryFeed() {}
    fun dismissNotice() {}
    fun loadProgress() {}
    fun resumeSecFor(item: HomeItem): Int = 0
    fun setHeroIndex(i: Int) {}
    fun heroNext() {}
    fun heroPrev() {}
    fun togglePlanToWatch(item: HomeItem) {}
    fun isPlanToWatch(item: HomeItem): Boolean = false
    fun openDetails(item: HomeItem) = onNavigate(HomeNav.Details(item))
    fun playHero(item: HomeItem) = onNavigate(HomeNav.Play(item, 0))
    fun playCw(entry: CwEntry) = onNavigate(HomeNav.PlayCw(entry))
    fun openSearch() = onNavigate(HomeNav.Go("psearch"))
    fun openSettings() = onNavigate(HomeNav.Go("settings"))
    fun openDock(route: String) = onNavigate(HomeNav.Go(route))
    fun openSeeAll(kind: String) = onNavigate(HomeNav.SeeAll(kind))
    fun setPickerVisible(visible: Boolean) {}
    fun onReturnedToHome() {}
}
