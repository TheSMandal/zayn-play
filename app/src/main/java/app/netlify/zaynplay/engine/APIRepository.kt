package app.netlify.zaynplay.engine

import com.lagradost.cloudstream3.APIHolder.unixTime
import com.lagradost.cloudstream3.APIHolder.unixTimeMS
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import app.netlify.zaynplay.engine.EngineEvents.afterPluginsLoadedEvent
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.fixUrl
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.mvvm.safeApiCall
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.utils.Coroutines.atomicListOf
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import app.netlify.zaynplay.ui.home.SmartDns
import java.util.concurrent.ConcurrentHashMap

class APIRepository(val api: MainAPI) {
    companion object {
        // 2 minute timeout to prevent bad extensions/extractors from hogging the resources
        // No real provider should take longer, so we hard kill them.
        private const val DEFAULT_TIMEOUT = 120_000L
        private const val MAX_TIMEOUT = 4 * DEFAULT_TIMEOUT
        private const val MIN_TIMEOUT = 5_000L

        var dubStatusActive = HashSet<DubStatus>()

        val noneApi = object : MainAPI() {
            override var name = "None"
            override val supportedTypes = emptySet<TvType>()
            override var lang = ""
        }
        val randomApi = object : MainAPI() {
            override var name = "Random"
            override val supportedTypes = emptySet<TvType>()
            override var lang = ""
        }

        fun isInvalidData(data: String): Boolean {
            return data.isEmpty() || data == "[]" || data == "about:blank"
        }

        data class SavedLoadResponse(
            val unixTime: Long,
            val response: LoadResponse,
            val hash: Pair<String, String>
        )

        private val cache = atomicListOf<SavedLoadResponse>()

        init {
            afterPluginsLoadedEvent += { forceReload ->
                if (forceReload) cache.clear()
            }
        }

        private var cacheIndex: Int = 0
        const val CACHE_SIZE = 20

        // (v2.1.64 details speed) Single-flight provider load():
        // the same title was routinely loaded TWICE at once — a
        // blank-title enrichment probe for the card and the user's
        // own Details tap a moment later (or a double open / a
        // play-path fresh load) each ran a full provider load()
        // against the same host, competing for the same per-host
        // budget, so title/description/cast/genre all landed late.
        // Concurrent loads of the same (plugin, url) now JOIN one
        // shared fetch and every caller gets that one reply.
        // The shared fetch runs in its own supervisor scope: one
        // caller timing out / being cancelled never kills the load
        // the other callers are still waiting on.
        private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val inFlightLoads =
            ConcurrentHashMap<Pair<String, String>, Deferred<Resource<LoadResponse>>>()

        fun getTimeout(desired: Long?): Long {
            return (desired ?: DEFAULT_TIMEOUT).coerceIn(MIN_TIMEOUT, MAX_TIMEOUT)
        }

        // (repo-fix round, owner 22:15) A provider load()/section
        // that hangs must fail honestly in seconds, not hold the
        // screen for the old 120 s default (owner: Details waits
        // 2-3 minutes, MovieLinkBD never loads). Caller-side
        // timeouts alone were not enough: the shared load runs in
        // loadScope, so a timed-out caller left the fetch running
        // and competing for up to 120 s. Cap the work itself;
        // retry is the honest path for a genuinely slow provider.
        const val LOAD_CAP_MS = 35_000L
        const val MAIN_PAGE_CAP_MS = 30_000L
        // Own-solver providers show a human-verify dialog from
        // inside getMainPage/load (plugin verify window 180 s;
        // CloudStream budget 120 s). The 30/35 s caps cut the
        // verify mid-tap, so ONLY these named providers keep a
        // CloudStream-like budget; every other provider keeps
        // the bounded honest-failure caps above.
        val OWN_SOLVER_NAMES = setOf("MovieLinkBD", "MLSBD")
        const val OWN_SOLVER_CAP_MS = 150_000L
        fun loadCapFor(api: MainAPI): Long =
            if (api.name in OWN_SOLVER_NAMES) OWN_SOLVER_CAP_MS else LOAD_CAP_MS
        fun mainPageCapFor(api: MainAPI): Long =
            if (api.name in OWN_SOLVER_NAMES) OWN_SOLVER_CAP_MS else MAIN_PAGE_CAP_MS
        fun getTimeoutCapped(desired: Long?, capMs: Long): Long =
            minOf(getTimeout(desired), capMs)

        // (v2.11.4 F24) Search/quickSearch effective cap =
        // the engine's own search budget (dispatch search
        // withTimeout 150 s; the fan-out already wraps each
        // provider at min(getTimeout, 150 s)). Capping here
        // too bounds the callers that did not wrap (health
        // probe search) and a plugin-declared 480 s search
        // timeout, without changing any in-budget search:
        // the 120 s default is untouched, own-solver
        // providers keep exactly this same 150 s.
        // loadLinks is deliberately NOT capped here: the
        // engine play budget legitimately runs to 480 s
        // (user stream-timeout up to 300 s -> 450 s resolve
        // deadline + reserve), and the fast-play path already
        // wraps loadLinks at 150 s — a cap here would cut
        // user-configured resolves mid-flight.
        const val SEARCH_CAP_MS = 150_000L
        fun searchCapFor(api: MainAPI): Long =
            if (api.name in OWN_SOLVER_NAMES) {
                OWN_SOLVER_CAP_MS
            } else {
                SEARCH_CAP_MS
            }
    }

    // (v2.11.1 PIECE 1) Provider hint for Smart DNS
    // Automatic: host code sets it around provider calls
    // via a coroutine ThreadContextElement, so DNS
    // learning is per network+host+provider. Plugins are
    // never required to set it and the plugin ABI is
    // unchanged; a plugin spawning its own scope loses
    // the hint and host+network learning applies.
    private suspend fun <T> withProviderHint(
        block: suspend () -> T,
    ): T = withContext(
        SmartDns.providerHintElement(
            api.javaClass.name + "/" + api.name,
        ),
    ) { block() }

    val hasMainPage = api.hasMainPage
    val providerType = api.providerType
    val name = api.name
    val mainUrl = api.mainUrl
    val mainPage = api.mainPage
    val hasQuickSearch = api.hasQuickSearch
    val vpnStatus = api.vpnStatus

    suspend fun load(url: String, forceReload: Boolean = false): Resource<LoadResponse> {
        // (v2.1.64) Caller-side bound stays exactly as before; the
        // shared fetch inside has its own identical bound, so a
        // caller that times out leaves the fetch running for the
        // callers still waiting on it.
        return safeApiCall {
            withTimeout(getTimeoutCapped(api.loadTimeoutMs, loadCapFor(api))) {
                if (isInvalidData(url)) throw ErrorLoadingException()
                val fixedUrl = api.fixUrl(url)
                // (v2.1.29 E-37) Scope the cache key to this plugin
                // instance (class + mainUrl), not bare api.name.
                val lookingForHash = Pair(api.javaClass.name + "|" + api.mainUrl + "|" + api.name, fixedUrl)

                // (v2.1.55 Castle no_links) forceReload bypasses the
                // 10-minute cache READ: the play path's "fresh load"
                // fallback was silently served the identical cached
                // response (P1->P2 in 6 ms in the owner's log), so a
                // stale/expired dataUrl could never regenerate and
                // every retry repeated the same dead data. A forced
                // load still replaces the cache entry below.
                val cached = if (forceReload) null else cache.withLock {
                    var found: LoadResponse? = null
                    for (item in cache) {
                        // 10 min save
                        if (item.hash == lookingForHash && (unixTime - item.unixTime) < 60 * 10) {
                            found = item.response
                            break
                        }
                    }
                    found
                }

                if (cached != null) return@withTimeout cached
                // (v2.1.64) Join an identical in-flight load instead
                // of starting a second competing provider fetch.
                // A forceReload joins too: an in-flight fetch is a
                // LIVE regeneration, not the stale cached reply the
                // Castle fix bypasses. The first caller creates the
                // shared fetch; it writes the cache exactly once.
                val shared = inFlightLoads.computeIfAbsent(lookingForHash) {
                    loadScope.async {
                        safeApiCall {
                            withTimeout(getTimeoutCapped(api.loadTimeoutMs, loadCapFor(api))) {
                                withProviderHint { api.load(fixedUrl) }?.also { response ->
                                    // Remove all blank tags as early as possible
                                    response.tags = response.tags?.filter { it.isNotBlank() }
                                    val add = SavedLoadResponse(unixTime, response, lookingForHash)

                                    cache.withLock {
                                        // (v2.1.29 E-37) Replace-on-write + drop expired:
                                        // duplicates no longer eat the 20 slots.
                                        cache.removeAll { it.hash == lookingForHash || (unixTime - it.unixTime) >= 60 * 10 }
                                        if (cache.size >= CACHE_SIZE) {
                                            cache[cacheIndex % cache.size] = add // rolling cache
                                            cacheIndex = (cacheIndex + 1) % CACHE_SIZE
                                        } else {
                                            cache.add(add)
                                        }
                                    }
                                } ?: throw ErrorLoadingException()
                            }
                        }
                    }.also { deferred ->
                        // Removal is launched, never inline: an
                        // instantly-failing load can complete inside
                        // computeIfAbsent, and removing from the map
                        // during its own compute is a recursive update.
                        deferred.invokeOnCompletion {
                            loadScope.launch {
                                inFlightLoads.remove(lookingForHash, deferred)
                            }
                        }
                    }
                }
                // Belt and braces for that same race: a completed
                // shared fetch must never stay joinable (a later
                // load would be served the stale reply past the
                // cache expiry / a forceReload).
                val result = try {
                    shared.await()
                } finally {
                    if (shared.isCompleted) {
                        inFlightLoads.remove(lookingForHash, shared)
                    }
                }
                when (result) {
                    is Resource.Success -> result.value
                    // Keep the shared fetch's real failure message.
                    is Resource.Failure -> throw ErrorLoadingException(result.errorString)
                    is Resource.Loading -> throw ErrorLoadingException()
                }
            }
        }
    }

    suspend fun search(query: String, page: Int): Resource<SearchResponseList> {
        if (query.isEmpty())
            return Resource.Success(newSearchResponseList(emptyList()))

        return safeApiCall {
            withTimeout(getTimeoutCapped(api.searchTimeoutMs, searchCapFor(api))) {
                (withProviderHint { api.search(query, page) }
                    ?: throw ErrorLoadingException())
                //                .filter { typesActive.contains(it.type) }
            }
        }
    }

    suspend fun quickSearch(query: String): Resource<SearchResponseList> {
        if (query.isEmpty())
            return Resource.Success(newSearchResponseList(emptyList()))

        return safeApiCall {
            withTimeout(getTimeoutCapped(api.quickSearchTimeoutMs, searchCapFor(api))) {
                newSearchResponseList(
                    withProviderHint { api.quickSearch(query) } ?: throw ErrorLoadingException(),
                    false
                )
            }
        }
    }

    suspend fun waitForHomeDelay() {
        val delta = api.sequentialMainPageScrollDelay + api.lastHomepageRequest - unixTimeMS
        if (delta < 0) return
        delay(delta)
    }

    suspend fun getMainPage(page: Int, nameIndex: Int? = null): Resource<List<HomePageResponse?>> {
        return safeApiCall {
            withProviderHint {
            withTimeout(getTimeoutCapped(api.getMainPageTimeoutMs, mainPageCapFor(api))) {
                api.lastHomepageRequest = unixTimeMS

                nameIndex?.let { api.mainPage.getOrNull(it) }?.let { data ->
                    listOf(
                        try {
                            // (v2.1.29 E-37) Sequential sections isolated
                            // like the parallel branch: one throw = null
                            // section, never a dead feed.
                            try {
                                api.getMainPage(
                                    page,
                                    MainPageRequest(data.name, data.data, data.horizontalImages)
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                EngineLogger.log("feed", "section failed: ${e.javaClass.simpleName}")
                                null
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            EngineLogger.log("feed", "section failed: ${e.javaClass.simpleName}")
                            null
                        }
                    )
                } ?: run {
                    if (api.sequentialMainPage) {
                        var first = true
                        api.mainPage.map { data ->
                            if (!first) // dont want to sleep on first request
                                delay(api.sequentialMainPageDelay)
                            first = false

                            // (stability audit) Same per-section
                            // isolation as the parallel branch: this
                            // branch had none, so ONE throwing section
                            // of a sequential provider failed the
                            // whole feed (safeApiCall -> Failure)
                            // instead of dropping just that section.
                            try {
                                api.getMainPage(
                                    page,
                                    MainPageRequest(data.name, data.data, data.horizontalImages)
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                EngineLogger.log("feed", "section failed: ${e.javaClass.simpleName}")
                                null
                            }
                        }
                    } else {
                        with(CoroutineScope(coroutineContext)) {
                            api.mainPage.map { data ->
                                async {
                                    // (v1.0.28 D-F1) Per-section isolation:
                                    // one failing section returns null
                                    // (the result type is already
                                    // List<HomePageResponse?>, and
                                    // homeFeed already skips nulls) —
                                    // it must never kill the whole feed.
                                    try {
                                        api.getMainPage(
                                            page,
                                            MainPageRequest(data.name, data.data, data.horizontalImages)
                                        )
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        // (stability audit) Throwable, not
                                        // Exception: plugin dex can throw
                                        // Error (NoClassDefFoundError /
                                        // AbstractMethodError) — that used
                                        // to escape the async and kill the
                                        // whole feed, unlike the sequential
                                        // branches which catch Throwable.
                                        EngineLogger.log("feed", "section failed: ${e.javaClass.simpleName}")
                                        null
                                    }
                                }
                            }.map { it.await() }
                        }
                    }
                }
            }
            }
        }
    }

    suspend fun extractorVerifierJob(extractorData: String?) {
        safeApiCall {
            withProviderHint {
                api.extractorVerifierJob(extractorData)
            }
        }
    }

    // (v0.2.9) Fix C: loadLinks used to swallow every throwable and return
    // a bare `false`, so a failed video check had no cause anywhere and the
    // row could only say "unknown reason". It now returns its cause; a
    // cancellation still propagates (Fix D) instead of becoming `false`.
    data class LoadLinksResult(val ok: Boolean, val error: String?)

    suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): LoadLinksResult {
        if (isInvalidData(data)) return LoadLinksResult(false, "invalid_data") // this makes providers cleaner
        // (v2.1.29 E-37) Callbacks after timeout/completion are dropped.
        val active = java.util.concurrent.atomic.AtomicBoolean(true)
        return try {
            val ok = withTimeout(getTimeout(api.loadLinksTimeoutMs)) {
                withProviderHint { api.loadLinks(
                    data, isCasting,
                    { s -> if (active.get()) subtitleCallback(s) },
                    { l -> if (active.get()) callback(l) },
                ) }
            }
            LoadLinksResult(ok, null)
        } catch (throwable: CancellationException) {
            throw throwable
        } catch (throwable: Throwable) {
            // (v2.1.29 E-37/E-44) Redacted error, no raw throwable log.
            val msg = ZaynLogRedactor.redactText(throwable.message)
            EngineLogger.log("links", "loadLinks failed ${throwable.javaClass.simpleName}: $msg")
            LoadLinksResult(
                false,
                "${throwable.javaClass.simpleName}: $msg"
                    .replace('\n', ' ').take(200)
            )
        } finally {
            active.set(false)
        }
    }
}
