package app.netlify.zaynplay.ui.providers

import app.netlify.zaynplay.ui.home.ZaynI18n

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.netlify.zaynplay.ui.home.HomeEngine
import app.netlify.zaynplay.ui.home.HomeSettings
import app.netlify.zaynplay.ui.home.SharedEngineCalls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import app.netlify.zaynplay.ui.home.str

/**
 * (Phase 4 native Providers) One ViewModel with per-screen state slices,
 * mirroring AccountViewModel's shape: constructor (engine, settings,
 * formFactor, onNavigate), updateEngine(e), callData(method, params) on
 * Dispatchers.IO with nextRequestId, uiState StateFlow, hand-rolled back
 * stack, toasts via state.
 *
 * Engine arms used (audit §2.6, every seam a real existing arm): repos,
 * repoProviders, repoAdd, repoRemove, providerSetOn, providerHasRow,
 * providerTest, providerHealthCheck, providerHealth, pluginUpdateCheck,
 * customSitesGet, customSitesSet, settingsGet, settingsSet. The `play`
 * arm is never called; no player launch exists from Providers.
 *
 * Parity notes (audit §2):
 * - Catalog read = `repos()` once + `repoProviders()` per repo in
 *   parallel chunks of 4 (rebuildCatalog, HTML:10912-11000). The 5 s
 *   recent-toggle guard (HTML:10987-10995) is a ViewModel field: a
 *   rebuild never overwrites the on/autoOff of a key toggled <5 s ago.
 * - Toggle = ONE `providerSetOn` with the row name; the native side
 *   expands a plugin name to every API (E:1236+). The reply's
 *   {on, autoOff} is mirrored onto every API key of the plugin locally
 *   (zpProvKeysFor, HTML:6517-6531) before the reload lands, then the
 *   catalog reloads, and a just-turned-ON provider gets the 700 ms
 *   delayed `checkOne` health check (HTML:14859-14867).
 * - Test All runs `providerTest` SEQUENTIALLY (v31RunTestAll,
 *   HTML:13449-13470), jobs sorted by providerOrder then name; pass =
 *   video OR error == 'plugin_only'. Single-flight; cancelled on leave.
 * - Drag reorder ports zpProvDragEnd (HTML:13216-13232) exactly: the
 *   repo's keys take their slots in the global order, other repos'
 *   relative order is preserved, then `settingsSet('providerOrder')`.
 * - Test results (`ST.ptest`), Test All progress and the two-tap
 *   delete arm are in-memory only (D5 / audit §2.7).
 *
 * SECURITY: this ViewModel never logs a repo URL, a settings snapshot,
 * or a full repos/repoProviders payload. The bridge already logs only
 * the method name (MainActivity.kt:736-744); no logging is added here.
 */

data class ProvidersUiState(
    val backStack: List<ProvidersDestination> = emptyList(),
    val settings: JSONObject? = null,
    val settingsLoaded: Boolean = false,
    val isBengali: Boolean = false,
    val catalogLoading: Boolean = false,
    val catalogError: String? = null,
    val repos: List<RepoItem> = emptyList(),
    val providersByRepo: Map<String, List<ProviderRow>> = emptyMap(),
    val repoDead: Set<String> = emptySet(),
    val providerOrder: List<String> = emptyList(),
    val plugAutoUpd: Boolean = true,
    val customSites: List<CustomSite> = emptyList(),
    val testResults: Map<String, ProviderTestResult> = emptyMap(),
    val testAll: TestAllState = TestAllState(),
    val testingKeys: Set<String> = emptySet(),
    val togglingKeys: Set<String> = emptySet(),
    /** (v2.1.39) Repo-detail All ON/OFF in flight: repoId -> target on. */
    val bulkToggleByRepo: Map<String, Boolean> = emptyMap(),
    val loadingRepoIds: Set<String> = emptySet(),
    // (v2.9.0) Terminal per-repo load error code (network_error /
    // http_error / repo_parse_error / timeout): the detail page
    // renders it with Retry instead of spinning forever.
    val repoLoadError: Map<String, String> = emptyMap(),
    val confirmDeleteRepoId: String? = null,
    val addRepoInput: String = "",
    val addRepoBusy: Boolean = false,
    /** Exact input being added; paints an honest pending card on tap. */
    val addRepoPendingInput: String? = null,
    val updateChecking: Boolean = false,
    val refreshChecking: Boolean = false,
    /** (v2.9.6) Separate visible progress/result per button:
     * Refresh (repo list) and Update (plugin downloads) never
     * share a busy state or a result line. */
    val refreshStatus: String? = null,
    val updateStatus: String? = null,
    val repoTypeFilter: String = "all",
    /** (v2.1.39 preview) Repo-detail provider name search. */
    val repoSearch: String = "",
    /** (v2.1.39 owner ask) Inline repo edit (URL) on the list. */
    val editRepoId: String? = null,
    val editRepoInput: String = "",
    val editRepoBusy: Boolean = false,
    val siteProv: String = "",
    /** (v2.1.29 Bug 15) Repo of the picked provider — identity is
     * repoId+providerName, never the name alone. */
    val siteProvRepoId: String = "",
    val siteName: String = "",
    val siteUrl: String = "",
    // (v2.1.29 Bug 37) Default matches the picker English names
    // and shows in the field (was blank field, Bengali stored).
    val siteLang: String = "English",
    val siteError: String? = null,
    val siteBusy: Boolean = false,
    val toast: String? = null,
)

class ProvidersViewModel(
    private var engine: HomeEngine,
    private val store: HomeSettings,
    var formFactor: String,
    var onNavigate: (ProvidersNav) -> Unit,
) : ViewModel() {

    companion object {
        private const val MAX_BACK_STACK = 50
        private const val RECENT_TOGGLE_MS = 60_000L
    }

    private val _uiState = MutableStateFlow(ProvidersUiState())
    val uiState: StateFlow<ProvidersUiState> = _uiState.asStateFlow()

    private val callCounter = AtomicLong(0)
    private var catalogJob: Job? = null
    private var settingsJob: Job? = null
    private var testAllJob: Job? = null
    // (v2.1.24 B5) One job per provider key: a shared toggleJob meant
    // toggling B cancelled A's in-flight toggle, skipping applyLocalOn +
    // loadCatalog and leaving A's UI state stale.
    private val toggleJobs = mutableMapOf<String, Job>()

    /** key -> toggle time ms (ZP_RECENT_TOGGLE, HTML:10987-10995). */
    private val recentToggle = mutableMapOf<String, Long>()
    // (v2.1.28 Fix 1) Deterministic stale-catalog guard: every catalog
    // fetch carries a sequence number; a toggle records the sequence
    // current at tap time plus the value it set. A catalog reply whose
    // fetch STARTED before the toggle can never overwrite that key,
    // however long the manifest fetch took (the old 5 s window expired
    // mid-fetch, so a pre-toggle reply flipped the switch back OFF —
    // "turn on doesn't take / turns off by itself").
    private val catalogSeq = AtomicLong(0)
    private val deletingRepos: MutableSet<String> =
        java.util.Collections.synchronizedSet(mutableSetOf())
    private data class ToggleMark(val on: Boolean, val autoOff: Boolean, val catalogSeq: Long, val atMs: Long)
    private val toggleMarks = mutableMapOf<String, ToggleMark>()
    private var loadPollJob: Job? = null
    // (v2.1.29 Bug 28) Repo-delete arm timeout job.
    private var deleteArmJob: Job? = null
    // (v2.3.2 repo instant add) Repo-card refresh loop; cancelled on profile switch.
    private var repoCardsJob: Job? = null
    private var addRepoJob: Job? = null
    private var editRepoJob: Job? = null
    // (v2.9.7 delete-stays-deleted) Monotonic guards: a delete
    // bumps both, so a pending add/edit/card-refresh that was
    // already past cancellation (engine call in flight) can
    // never paint the deleted repo back.
    private val repoCardsSeq = AtomicLong(0)
    private val repoOpSeq = AtomicLong(0)

    /** (v2.1.29 account provider state) Fired after a successful
     * provider toggle so MainActivity can schedule the debounced
     * account snapshot push — ON/OFF belongs to the login and must
     * survive logout/login and app kills. */
    var onProviderToggled: (() -> Unit)? = null

    /** Fired after a successful Settings write from this screen
     * (plugAutoUpd, providerOrder): MainActivity schedules the
     * coalesced account push. The store already marked dirty
     * synchronously; without this the change only synced on an
     * unrelated later trigger. */
    var onSettingsChanged: (() -> Unit)? = null

    /** (v2.1.29 multi-API tabs) Fired when a provider load poll
     * finishes: per-API names are known now, Home tabs must expand
     * without manual refresh. */
    var onProviderLoadFinished: (() -> Unit)? = null

    fun updateEngine(e: HomeEngine) {
        engine = e
    }

    /** (v2.2.0 profile isolation) Providers had no switch reset:
     * old profile's order/toggle marks/catalog painted and could be
     * persisted into the new profile. Clear everything profile-
     * scoped, cancel in-flight work, reload settings + catalog. */
    fun onProfileSwitched() {
        catalogJob?.cancel(); settingsJob?.cancel(); testAllJob?.cancel()
        loadPollJob?.cancel(); deleteArmJob?.cancel(); repoCardsJob?.cancel()
        addRepoJob?.cancel(); editRepoJob?.cancel()
        toggleJobs.values.forEach { it.cancel() }; toggleJobs.clear()
        synchronized(toggleMarks) { toggleMarks.clear() }
        synchronized(recentToggle) { recentToggle.clear() }
        catalogSeq.incrementAndGet()
        val bengali = _uiState.value.isBengali
        // (instant-fix) Never reset to an empty back-stack: an
        // async restore/pull landing while Providers is visible
        // stranded it on a theme-background-only blank screen
        // (black Dark / white Light). Keep a List root when the
        // user is inside Providers; hidden module stays empty.
        val wasInProviders = _uiState.value.backStack.isNotEmpty()
        _uiState.value = ProvidersUiState(
            isBengali = bengali,
            catalogLoading = true,
            backStack = if (wasInProviders) listOf(ProvidersDestination.List) else emptyList(),
        )
        loadSettings(); loadCatalog()
    }

    init {
        loadSettings()
        // (v2.1.28 Fix 3) Catalog + custom sites load on first
        // Providers entry (onDestinationEntered), not at cold start:
        // the manifest fetch per repo competed with Home's first
        // feed for network/CPU on every launch, even when the user
        // never opened Providers. Entry paint is cache-first
        // (paintLocalCatalog), so the tab still opens instantly.
    }

    // ---- engine plumbing (copied from AccountViewModel) ----

    private fun nextRequestId(method: String): String =
        "$method:${System.currentTimeMillis()}:${callCounter.incrementAndGet()}"

    private suspend fun callData(method: String, params: JSONObject): JSONObject {
        // Shared catalog single-flight with Home/Browse: entering
        // Providers used to re-run every repo manifest fetch Home
        // had just run. A FORCED manifest refresh (Refresh /
        // auto-refresh) never joins an unforced flight — it runs
        // its own call under the same shared catalog budget.
        val forced = method == "repoProviders" &&
            params.optBoolean("force", false)
        val resp = when {
            method == "repos" -> SharedEngineCalls.call(
                key = store.feedCacheProfileKey() + "|repos|" + params.toString(),
                catalog = true,
            ) { engine.call(method, params, nextRequestId(method)) }
            method == "repoProviders" && !forced -> SharedEngineCalls.call(
                key = store.feedCacheProfileKey() + "|repoProviders|" +
                    params.optString("repoId", ""),
                catalog = true,
            ) { engine.call(method, params, nextRequestId(method)) }
            method == "repoProviders" -> SharedEngineCalls.catalogSemaphore
                .withPermit { engine.call(method, params, nextRequestId(method)) }
            method == "repoProvidersLocal" -> SharedEngineCalls.call(
                key = store.feedCacheProfileKey() + "|repoProvidersLocal|" +
                    params.optString("repoId", ""),
                catalog = false,
            ) { engine.call(method, params, nextRequestId(method)) }
            else -> engine.call(method, params, nextRequestId(method))
        }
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

    fun toast(msg: String) {
        _uiState.update { it.copy(toast = msg) }
    }

    fun consumeToast() {
        _uiState.update { it.copy(toast = null) }
    }

    // ---- navigation (hand-rolled stack, clean pop) ----

    fun navigateTo(dest: ProvidersDestination) {
        // (v2.1.29 Bug 16) Same-destination guard: double-tap Open /
        // Test All / Add Site must not stack duplicates.
        if (_uiState.value.backStack.lastOrNull() == dest) return
        // (v2.1.29 Bug 28) Any navigation disarms repo delete.
        clearDeleteConfirm()
        _uiState.update { state ->
            val stack = (state.backStack + dest).takeLast(MAX_BACK_STACK)
            state.copy(backStack = stack)
        }
        onDestinationEntered(dest)
    }

    /**
     * (v2.1.26 Fix 8) Cross-module entry: opening Providers from
     * another module RESETS the stack to just that destination, so a
     * stale RepoDetail / AddSite left from an earlier visit cannot
     * hijack Back. Within-Providers pushes still use navigateTo().
     */
    fun navigateAsRoot(dest: ProvidersDestination) {
        clearDeleteConfirm()
        _uiState.update { it.copy(backStack = listOf(dest)) }
        onDestinationEntered(dest)
    }

    fun popBack(): Boolean {
        val stack = _uiState.value.backStack
        if (stack.size <= 1) return false
        clearDeleteConfirm()
        _uiState.update { it.copy(backStack = it.backStack.dropLast(1)) }
        _uiState.value.backStack.lastOrNull()?.let { onDestinationEntered(it) }
        return true
    }

    fun goHome() {
        clearDeleteConfirm()
        _uiState.update { it.copy(backStack = emptyList()) }
        onNavigate(ProvidersNav.Go("home"))
    }

    fun goSettings() {
        clearDeleteConfirm()
        _uiState.update { it.copy(backStack = emptyList()) }
        onNavigate(ProvidersNav.Go("settings"))
    }

    fun restoreStack(stack: List<ProvidersDestination>) {
        if (stack.isEmpty()) return
        _uiState.update { it.copy(backStack = stack.takeLast(MAX_BACK_STACK)) }
        stack.lastOrNull()?.let { onDestinationEntered(it) }
    }

    private fun onDestinationEntered(dest: ProvidersDestination) {
        // (v2.1.29 language-leak fix) Re-read settings on every
        // entry: language switched in Settings must apply here
        // immediately, not stay stale-Bengali until restart.
        loadSettings()
        when (dest) {
            is ProvidersDestination.List -> {
                // (v2.9.4) Auto refresh on Providers open:
                // force manifest (bypass 15-min cache) at
                // most every 5 min, so removed/added
                // providers reconcile without a manual tap.
                val now = System.currentTimeMillis()
                val force = now - lastAutoRefreshAt > 5 * 60_000L
                if (force) lastAutoRefreshAt = now
                loadCatalog(forceManifest = force)
            }
            is ProvidersDestination.RepoDetail -> {
                _uiState.update { it.copy(repoTypeFilter = "all") }
                ensureRepoLoaded(dest.repoId)
            }
            is ProvidersDestination.AddSite -> { loadCatalog(); loadCustomSites() }
            is ProvidersDestination.TestAll -> Unit
        }
    }

    // ---- settings snapshot ----

    fun settingString(key: String, def: String = ""): String =
        _uiState.value.settings?.str(key, def) ?: def

    fun settingBool(key: String, def: Boolean = false): Boolean =
        _uiState.value.settings?.optBoolean(key, def) ?: def

    fun loadSettings() {
        settingsJob?.cancel()
        settingsJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("settingsGet", JSONObject())
                val snap = data.optJSONObject("settings") ?: JSONObject()
                val order = snap.optJSONArray("providerOrder")?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.str(it).takeIf { s -> s.isNotBlank() } }
                } ?: emptyList()
                _uiState.update {
                    it.copy(
                        settings = snap,
                        settingsLoaded = true,
                        isBengali = snap.str("appLang", "English").also { ZaynI18n.setLanguage(it) } in listOf("Bengali", "বাংলা"),
                        plugAutoUpd = snap.optBoolean("plugAutoUpd", true),
                        providerOrder = order,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(settingsLoaded = true) }
            }
        }
    }

    fun setSetting(key: String, value: Any?, onSuccess: (() -> Unit)? = null) {
        // (v2.1.28 Fix 3) Optimistic paint, same as Account: the
        // plugAutoUpd switch waited for the IO round-trip before
        // flipping. Honest revert on failure.
        val previous = _uiState.value
        _uiState.update { state ->
            val snap = JSONObject(state.settings?.toString() ?: "{}")
            if (value == null) snap.remove(key) else snap.put(key, value)
            var s = state.copy(settings = snap)
            if (key == "plugAutoUpd" && value is Boolean) s = s.copy(plugAutoUpd = value)
            if (key == "providerOrder" && value is List<*>) {
                s = s.copy(providerOrder = value.filterIsInstance<String>())
            }
            s
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val params = JSONObject().put("key", key)
                when (value) {
                    null -> params.put("value", JSONObject.NULL)
                    is Boolean -> params.put("value", value)
                    is String -> params.put("value", value)
                    is JSONArray -> params.put("value", value)
                    is List<*> -> params.put("value", JSONArray(value))
                    else -> params.put("value", value.toString())
                }
                callData("settingsSet", params)
                // (F12) Success callbacks (account push) run
                // only after the write lands — pushing before
                // exported the old order and cleared dirty.
                onSuccess?.invoke()
                val unchanged = previous.settings != null &&
                    previous.settings.has(key) &&
                    previous.settings.opt(key)?.toString() ==
                    value?.toString()
                if (!unchanged && !key.startsWith("cloud")) {
                    onSettingsChanged?.invoke()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // (F12) Revert only this key, preserving any
                // concurrent change to other settings.
                _uiState.update { state ->
                    val snap = JSONObject(state.settings?.toString() ?: "{}")
                    val prevSnap = previous.settings
                    if (prevSnap != null && prevSnap.has(key)) {
                        snap.put(key, prevSnap.opt(key))
                    } else {
                        snap.remove(key)
                    }
                    var s = state.copy(settings = snap)
                    if (key == "plugAutoUpd") {
                        s = s.copy(plugAutoUpd = previous.plugAutoUpd)
                    }
                    if (key == "providerOrder") {
                        s = s.copy(providerOrder = previous.providerOrder)
                    }
                    s
                }
                toast(ZaynI18n.t("Could not save setting", "সেটিংস সংরক্ষণ করা যায়নি"))
            }
        }
    }

    // ---- catalog: repos + per-repo providers ----

    /** All known `repoId|providerName` keys, in current display order. */
    private fun allKnownKeys(): List<String> {
        val state = _uiState.value
        // (v2.1.38 perf) One flatten + set lookups: the old shape
        // re-flattened every repo's rows for every ordered key and
        // linear-scanned `ordered` for every remaining key.
        val allKeys = state.providersByRepo.values.flatten().map { it.key }
        val known = allKeys.toSet()
        val ordered = state.providerOrder.filter { it in known }
        val orderedSet = ordered.toSet()
        // (v2.1.68) Unordered keep manifest order (rows arrive
        // in plugins.json order), not A-Z.
        val rest = allKeys.filter { it !in orderedSet }
        return ordered + rest
    }

    /** zpProvKeysFor (HTML:6517-6531): every API key of the plugin with this internalName/name. */
    fun provKeysFor(internalName: String, name: String): List<String> {
        val out = mutableListOf<String>()
        val seen = HashSet<String>()
        for (rows in _uiState.value.providersByRepo.values) {
            for (row in rows) {
                if ((row.internalName.isNotBlank() && row.internalName == internalName) ||
                    (row.name.isNotBlank() && row.name == internalName) ||
                    (row.name.isNotBlank() && row.name == name)
                ) {
                    if (seen.add(row.key)) out.add(row.key)
                }
            }
        }
        return out
    }

    /** orderedProvNames: providerOrder keys first; (v2.1.68)
     * unordered keep manifest order (stable sort over row order). */
    fun orderedNames(repoId: String): List<String> {
        val rows = _uiState.value.providersByRepo[repoId] ?: return emptyList()
        val names = rows.map { it.name }.distinct()
        // (v2.1.38 perf) Index map built once: the comparator used
        // to linear-scan providerOrder on every comparison, and
        // this runs on the RepoDetail composition path for repos
        // with hundreds of rows.
        val orderIndex = HashMap<String, Int>()
        for ((i, k) in _uiState.value.providerOrder.withIndex()) {
            if (k !in orderIndex) orderIndex[k] = i
        }
        return names.sortedWith { a, b ->
            val ia = orderIndex["$repoId|$a"] ?: 1_000_000_000
            val ib = orderIndex["$repoId|$b"] ?: 1_000_000_000
            ia - ib
        }
    }

    /** (v2.7.6 instant apply) Admin change landed in the store
     * while the app is open: reload settings + catalog at once,
     * navigation stack untouched. */
    fun refreshFromStore() {
        loadSettings()
        loadCatalog()
    }

    @Volatile private var lastAutoRefreshAt = 0L

    fun loadCatalog(forceManifest: Boolean = false) {
        catalogJob?.cancel()
        val seq = catalogSeq.incrementAndGet()
        catalogJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(catalogLoading = true, catalogError = null) }
            try {
                // (v2.1.28 Fix 1) Cache-first paint: snapshot rows +
                // live ON state from disk, instantly; the manifest
                // fetch below replaces them when it lands. The screen
                // no longer waits on the network to show known rows.
                // (v2.1.38 perf) The paint already fetched `repos`;
                // reuse that list instead of fetching it a second
                // time in the same load (null = paint failed before
                // the fetch, so fetch here as before).
                val repos = paintLocalCatalog(seq)
                    ?: parseRepos(callData("repos", JSONObject()))
                val byRepo = mutableMapOf<String, List<ProviderRow>>()
                val dead = mutableSetOf<String>()
                // (v2.6.7 repo icon) repoProviders replies carry the
                // fresh repo record (manifest name/icon); merge it so
                // the Added Repos card shows the photo in THIS load.
                val freshRepos = mutableMapOf<String, RepoItem>()
                val healedRemoved = AtomicInteger(0)
                // All repos at once under the SHARED catalog
                // budget (8 across Home/Browse/Providers): the old
                // chunk-of-4 barrier let one slow repo stall every
                // later chunk while permits sat idle.
                val results = coroutineScope {
                    repos.map { repo ->
                        async {
                            try {
                                val data = callData("repoProviders", JSONObject().put("repoId", repo.id).put("force", forceManifest))
                                healedRemoved.addAndGet(maxOf(
                                    data.optInt("removedCount", 0),
                                    data.optInt("healedProviders", 0),
                                ))
                                Triple(repo.id, parseProviders(repo.id, data), parseRepoItem(data.optJSONObject("repo")))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Triple(repo.id, null, null)
                            }
                        }
                    }.awaitAll()
                }
                for ((id, rows, fresh) in results) {
                    if (rows == null) {
                        dead.add(id)
                        _uiState.update {
                            it.copy(repoLoadError = it.repoLoadError + (id to "network_error"))
                        }
                        // Keep last-good rows painted: a dead/
                        // offline manifest must not erase known
                        // providers or drop counts to zero.
                        _uiState.value.providersByRepo[id]?.let { byRepo[id] = it }
                    } else byRepo[id] = rows
                    if (fresh != null) freshRepos[id] = fresh
                }
                applyCatalog(repos.map { freshRepos[it.id] ?: it }, byRepo, dead, seq)
                if (healedRemoved.get() > 0) {
                    // Re-read scrubbed order/saved and push the
                    // healed state (engine callback also schedules
                    // it; the debounce makes this idempotent).
                    loadSettings()
                    onProviderToggled?.invoke()
                }
            } catch (e: CancellationException) {
                // (v2.9.0) Never leave catalogLoading stuck on.
                if (seq == catalogSeq.get()) {
                    _uiState.update { it.copy(catalogLoading = false) }
                }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(catalogLoading = false, catalogError = (e as? EngineError)?.code ?: "engine_error") }
            }
        }
    }

    /** Applies a catalog read, honouring the 5 s recent-toggle guard. */
    /** Reload the catalog and wait until it lands (v2.1.24 B12): callers
     * that need the fresh rows must join the reload instead of guessing a
     * settle delay. */
    private suspend fun loadCatalogAwait() {
        loadCatalog()
        catalogJob?.join()
    }

    /** `repos` arm reply -> repo cards (shared by the local paint
     *  and the network catalog load). */
    private fun parseRepoItem(r: JSONObject?): RepoItem? {
        if (r == null) return null
        val item = RepoItem(
            id = r.str("id", ""),
            catalogueId = if (r.isNull("catalogueId")) null else r.str("catalogueId"),
            name = r.str("name", ""),
            url = r.str("url", ""),
            iconUrl = if (r.isNull("iconUrl")) null else r.str("iconUrl"),
            description = if (r.isNull("description")) null else r.str("description"),
            providerCount = r.optInt("providerCount", 0),
            providersOn = r.optInt("providersOn", 0),
        )
        return item.takeIf { it.id.isNotBlank() }
    }

    private fun parseRepos(data: JSONObject): List<RepoItem> {
        val reposArr = data.optJSONArray("repos") ?: JSONArray()
        return (0 until reposArr.length()).mapNotNull { i ->
            parseRepoItem(reposArr.optJSONObject(i))
        }.distinctBy { it.id }
    }

    /** Snapshot paint for loadCatalog (see call site). Best-effort:
     * any failure leaves the network fetch as the only source.
     * Returns the fetched repo list for loadCatalog to reuse, or
     * null when the `repos` fetch itself failed. */
    private suspend fun paintLocalCatalog(seq: Long): List<RepoItem>? {
        val repos = try {
            parseRepos(callData("repos", JSONObject()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Local paint is best-effort only.
            return null
        }
        try {
            if (repos.isEmpty() || seq != catalogSeq.get()) return repos
            // (v2.1.38 perf) Per-repo snapshot reads are independent
            // disk reads; they ran one repo at a time, so the
            // cache-first paint itself waited on the sum of them.
            val byRepo = coroutineScope {
                repos.map { repo ->
                    async {
                        try {
                            val rows = parseProviders(
                                repo.id,
                                callData("repoProvidersLocal", JSONObject().put("repoId", repo.id)),
                            )
                            if (rows.isNotEmpty()) repo.id to rows else null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // No snapshot for this repo yet; network fills it.
                            null
                        }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
            if (seq != catalogSeq.get()) return repos
            // (v2.3.2 repo instant add) Paint the repo LIST itself
            // immediately, even when no repo has snapshot rows yet
            // (a just-added first repo): the old shape returned
            // without painting, so the screen sat on the catalog
            // spinner until every repo's providers had fetched
            // over the network — "repo add goes to loading, not
            // instant". Rows: snapshot rows replace, existing rows
            // for repos still present are kept, rows of repos no
            // longer present are dropped (profile isolation).
            val merged = byRepo.mapValues { (_, rows) -> guardRows(rows, seq) }
            _uiState.update { state ->
                val ids = repos.map { it.id }.toSet()
                state.copy(
                    repos = repos,
                    providersByRepo = state.providersByRepo.filterKeys { it in ids } + merged,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Local paint is best-effort only.
        }
        return repos
    }

    /** (v2.1.39 provider auto-OFF fix) One toggle guard for EVERY
     * paint path. Only applyCatalog had it: the snapshot paint
     * (paintLocalCatalog) and ensureRepoLoaded replaced rows
     * unguarded, so a stale snapshot row (plugin-name row whose
     * Room row was deleted by ON-expansion) painted the switch
     * OFF seconds after the owner turned it ON, until the network
     * catalog landed. The mark also wins by TIME now: the old
     * catalogSeq test never matched a loadCatalog started after
     * the toggle (it increments the seq first), leaving only a
     * 5 s window while downloads run far longer. */
    private fun guardRows(rows: List<ProviderRow>, seq: Long = catalogSeq.get()): List<ProviderRow> {
        val now = System.currentTimeMillis()
        // Prune stale marks so the maps stay bounded by recent
        // toggles, not every toggle of the session.
        if (toggleMarks.size > 512) {
            synchronized(toggleMarks) {
                toggleMarks.entries.removeAll {
                    it.value.catalogSeq < seq &&
                        now - it.value.atMs >= RECENT_TOGGLE_MS
                }
            }
        }
        if (recentToggle.size > 512) {
            synchronized(recentToggle) {
                recentToggle.entries.removeAll { now - it.value >= RECENT_TOGGLE_MS }
            }
        }
        // Old-row lookup indexed once (was firstOrNull per row).
        val oldByKey: Map<String, ProviderRow> =
            if (recentToggle.isEmpty()) {
                emptyMap()
            } else {
                _uiState.value.providersByRepo.values.flatten()
                    .associateBy { it.key }
            }
        return rows.map { row ->
            val mark = toggleMarks[row.key]
            if (mark != null && (mark.catalogSeq >= seq || now - mark.atMs < RECENT_TOGGLE_MS)) {
                row.copy(on = mark.on, autoOff = mark.autoOff)
            } else {
                val t = recentToggle[row.key]
                if (t != null && now - t < RECENT_TOGGLE_MS) {
                    val old = oldByKey[row.key]
                    if (old != null) row.copy(on = old.on, autoOff = old.autoOff) else row
                } else row
            }
        }
    }

    private fun applyCatalog(repos: List<RepoItem>, byRepo: Map<String, List<ProviderRow>>, dead: Set<String>, seq: Long = catalogSeq.get()) {
        // A catalog started before an add/delete/profile switch
        // must never overwrite newer state (erase a new card or
        // resurrect a deleted repo).
        if (seq < catalogSeq.get()) return
        val guarded = byRepo.mapValues { (_, rows) -> guardRows(rows, seq) }
        _uiState.update {
            it.copy(
                catalogLoading = false,
                catalogError = null,
                repos = repos,
                providersByRepo = guarded,
                repoDead = dead,
            )
        }
    }

    private fun parseProviders(repoId: String, data: JSONObject): List<ProviderRow> {
        val arr = data.optJSONArray("providers") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val p = arr.optJSONObject(i) ?: return@mapNotNull null
            ProviderRow(
                repoId = repoId,
                name = p.str("name", ""),
                internalName = p.str("internalName", ""),
                pluginName = p.str("pluginName", ""),
                lang = if (p.isNull("lang")) null else p.str("lang"),
                version = if (p.isNull("version")) null else p.str("version"),
                status = p.optInt("status", 0),
                on = p.optBoolean("on", false),
                autoOff = p.optBoolean("autoOff", false),
                health = if (p.isNull("health")) null else p.str("health"),
                healthDetail = if (p.isNull("healthDetail")) null else p.optJSONObject("healthDetail"),
                hasSettings = p.optBoolean("hasSettings", false),
                mainUrl = if (p.isNull("mainUrl")) null else p.str("mainUrl"),
                types = p.optJSONArray("types")?.let { a ->
                    (0 until a.length()).mapNotNull { a.str(it) }
                        .map { canonicalMediaType(it) }.filter { it.isNotBlank() }.distinct()
                } ?: emptyList(),
                iconUrl = if (p.isNull("iconUrl")) null else p.str("iconUrl"),
                description = if (p.isNull("description")) null else p.str("description"),
                authors = p.optJSONArray("authors")?.let { a -> (0 until a.length()).mapNotNull { a.str(it) } } ?: emptyList(),
                fileSize = if (p.isNull("fileSize")) null else p.optLong("fileSize"),
                notLoaded = p.optBoolean("notLoaded", false),
                noApi = p.optBoolean("noApi", false),
                // (v2.1.26 Fix 7 UI) Engine row JSON now carries the last
                // load state (providerRowJson, ZaynEngine.kt:1812-1813).
                loadState = p.str("loadState", "idle"),
                loadError = if (p.isNull("loadError")) null else p.str("loadError"),
            )
        }.filter { it.name.isNotBlank() }
            // (v2.1.29 Bug 1) Duplicate row keys crash Lazy keys.
            .distinctBy { it.key }
    }

    /** v2.1.13 A: load a repo's providers BEFORE navigating, never paint fallback rows. */
    // (v2.9.0) Single-flight per repo: re-entering the detail page
    // joins the running load instead of queueing another engine
    // call behind the repo mutex (the queue is what pushed calls
    // past the engine 120 s cap into a stuck spinner).
    private val repoLoadJobs = mutableMapOf<String, Job>()

    fun ensureRepoLoaded(repoId: String) {
        synchronized(repoLoadJobs) {
            if (repoLoadJobs[repoId]?.isActive == true) return
        }
        val job = viewModelScope.launch(Dispatchers.IO) {
            // (v2.1.28 Fix 1) Cache-first: snapshot rows paint
            // instantly; the manifest refresh follows and a failed
            // refresh keeps the known rows instead of marking the
            // repo dead over them.
            try {
                val localRows = parseProviders(
                    repoId,
                    callData("repoProvidersLocal", JSONObject().put("repoId", repoId)),
                )
                if (localRows.isNotEmpty()) {
                    _uiState.update {
                        it.copy(providersByRepo = it.providersByRepo + (repoId to guardRows(localRows)))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No snapshot yet; network below is the only source.
            }
            _uiState.update {
                it.copy(
                    loadingRepoIds = it.loadingRepoIds + repoId,
                    repoLoadError = it.repoLoadError - repoId,
                )
            }
            try {
                // (v2.9.0) Bounded: manifest + plugin list are two
                // 30 s legs worst case; 75 s caps the wait with an
                // honest timeout error instead of endless loading.
                // (The engine dispatch cap is 120 s and its
                // TimeoutCancellationException used to propagate
                // here and strand loadingRepoIds forever.)
                val data = kotlinx.coroutines.withTimeoutOrNull(75_000) {
                    callData("repoProviders", JSONObject().put("repoId", repoId))
                } ?: throw EngineError("timeout", "Repository load timed out")
                val rows = parseProviders(repoId, data)
                if (maxOf(
                        data.optInt("removedCount", 0),
                        data.optInt("healedProviders", 0),
                    ) > 0
                ) {
                    loadSettings()
                    onProviderToggled?.invoke()
                }
                val fresh = parseRepoItem(data.optJSONObject("repo"))
                _uiState.update {
                    it.copy(
                        providersByRepo = it.providersByRepo + (repoId to guardRows(rows)),
                        repos = if (fresh != null) {
                            it.repos.map { r -> if (r.id == repoId) fresh else r }
                        } else it.repos,
                        repoDead = it.repoDead - repoId,
                        repoLoadError = it.repoLoadError - repoId,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val code = (e as? EngineError)?.code ?: "network_error"
                _uiState.update {
                    val hasRows = it.providersByRepo[repoId]?.isNotEmpty() == true
                    it.copy(
                        repoDead = if (hasRows) it.repoDead else it.repoDead + repoId,
                        repoLoadError = if (hasRows) it.repoLoadError
                        else it.repoLoadError + (repoId to code),
                    )
                }
            } finally {
                // (v2.9.0) Loading ALWAYS ends — success, error,
                // timeout or cancellation.
                _uiState.update { it.copy(loadingRepoIds = it.loadingRepoIds - repoId) }
                synchronized(repoLoadJobs) {
                    if (repoLoadJobs[repoId] === coroutineContext[Job]) {
                        repoLoadJobs.remove(repoId)
                    }
                }
            }
        }
        synchronized(repoLoadJobs) { repoLoadJobs[repoId] = job }
    }

    fun openRepo(repoId: String) {
        // (v2.1.39 preview) Opening a repo resets category + search.
        _uiState.update { it.copy(repoTypeFilter = "all", repoSearch = "") }
        navigateTo(ProvidersDestination.RepoDetail(repoId))
    }

    fun setRepoSearch(text: String) {
        _uiState.update { it.copy(repoSearch = text) }
    }

    fun startEditRepo(repo: RepoItem) {
        _uiState.update { it.copy(editRepoId = repo.id, editRepoInput = repo.url) }
    }

    fun setEditRepoInput(text: String) {
        _uiState.update { it.copy(editRepoInput = text) }
    }

    fun cancelEditRepo() {
        _uiState.update { it.copy(editRepoId = null, editRepoInput = "") }
    }

    /** (v2.1.39 owner ask) Edit a repo's link: add the new link,
     * carry this repo's ON providers over by name, then remove the
     * old repo. If the new link resolves to an already-installed
     * repo (no new repo appears) nothing is removed — safe no-op. */
    fun saveEditRepo() {
        val st = _uiState.value
        val repoId = st.editRepoId ?: return
        val input = st.editRepoInput.trim()
        if (input.isBlank() || st.editRepoBusy) return
        val old = st.repos.firstOrNull { it.id == repoId }
        if (old != null && input == old.url.trim()) { cancelEditRepo(); return }
        val onNames = (st.providersByRepo[repoId] ?: emptyList())
            .filter { it.on && !it.autoOff }.map { it.name }
        val beforeIds = st.repos.map { it.id }.toSet()
        _uiState.update { it.copy(editRepoBusy = true) }
        val opSeq = repoOpSeq.get()
        editRepoJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                callData("repoAdd", JSONObject().put("input", input))
                // (v2.9.7) A delete landed mid-edit: do not carry
                // providers over or remove anything further.
                if (opSeq != repoOpSeq.get()) {
                    _uiState.update { it.copy(editRepoBusy = false) }
                    return@launch
                }
                val after = parseRepos(callData("repos", JSONObject()))
                val added = after.firstOrNull { it.id !in beforeIds }
                if (added != null) {
                    for (name in onNames) {
                        try {
                            callData(
                                "providerSetOn",
                                JSONObject().put("repoId", added.id)
                                    .put("providerName", name).put("on", true),
                            )
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { /* provider may not exist in new repo */ }
                    }
                    callData("repoRemove", JSONObject().put("repoId", repoId))
                    onProviderToggled?.invoke()
                }
                _uiState.update {
                    it.copy(editRepoId = null, editRepoInput = "", editRepoBusy = false)
                }
                loadCatalog()
            } catch (e: CancellationException) {
                _uiState.update { it.copy(editRepoBusy = false) }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(editRepoBusy = false) }
                toast(
                    ProvidersStrings.repoAddError(
                        _uiState.value.isBengali,
                        (e as? EngineError)?.code,
                    )
                )
            }
        }
    }

    /** (v2.3.2 repo instant add) Re-read only the repo cards
     * (local engine arm, no provider network fetch) so a just-added
     * repo's manifest name/icon replace the placeholder once the
     * engine's background manifest fill lands. Retries briefly;
     * never raises the catalog spinner. */
    private fun refreshRepoCards() {
        repoCardsJob?.cancel()
        // (v2.9.7) Sequence guard: only the latest card refresh
        // may paint, and a delete bumps the sequence so a refresh
        // started before the delete cannot resurrect the card.
        val seq = repoCardsSeq.incrementAndGet()
        repoCardsJob = viewModelScope.launch(Dispatchers.IO) {
            repeat(6) {
                delay(1_500L)
                if (seq != repoCardsSeq.get()) return@launch
                try {
                    val repos = parseRepos(callData("repos", JSONObject()))
                    if (seq != repoCardsSeq.get()) return@launch
                    // (v2.9.7) Empty is a real answer (last repo
                    // deleted): the old isNotEmpty guard kept the
                    // deleted card painted.
                    _uiState.update { state ->
                        // Keep counts the rows already prove; the
                        // card count pill reads rows, this only
                        // refreshes name/icon/description.
                        state.copy(repos = repos)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Best-effort paint only.
                }
            }
        }
    }

    // ---- add / delete repo ----

    fun setAddRepoInput(text: String) {
        _uiState.update { it.copy(addRepoInput = text) }
    }

    fun addRepo() {
        val input = _uiState.value.addRepoInput.trim()
        if (input.isBlank() || _uiState.value.addRepoBusy) return
        // Paint before any network work: a shortcode must resolve
        // before its repo identity/card can exist, but the tap must
        // still act instantly with an honest adding state.
        _uiState.update {
            it.copy(addRepoBusy = true, addRepoPendingInput = input)
        }
        val opSeq = repoOpSeq.get()
        addRepoJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("repoAdd", JSONObject().put("input", input))
                // (v2.9.7) A delete landed while this add was in
                // flight: never paint the card back.
                if (opSeq != repoOpSeq.get()) {
                    _uiState.update {
                        it.copy(addRepoBusy = false, addRepoPendingInput = null)
                    }
                    return@launch
                }
                // (v2.3.2 repo instant add) The engine reply already
                // carries the stored repo — paint its card NOW and
                // load only THIS repo's providers in the background.
                // The old shape discarded the reply and ran a full
                // loadCatalog(): catalog spinner up, then a network
                // provider fetch for EVERY repo before the new card
                // appeared. Manifest name/icon fill in via the
                // repos-only refresh after its providers land.
                val added = data.optJSONObject("repo")?.let { r ->
                    parseRepos(JSONObject().put("repos", JSONArray().put(r))).firstOrNull()
                }
                catalogSeq.incrementAndGet()
                _uiState.update { state ->
                    val repos = if (added == null) state.repos
                    else if (state.repos.any { it.id == added.id })
                        state.repos.map { if (it.id == added.id) added.copy(
                            providerCount = it.providerCount, providersOn = it.providersOn,
                        ) else it }
                    else state.repos + added
                    state.copy(
                        addRepoInput = "",
                        addRepoBusy = false,
                        addRepoPendingInput = null,
                        repos = repos,
                    )
                }
                // (v2.1.39 sync audit) A repo add must reach the
                // account snapshot by itself — before, only a
                // provider toggle pushed, so an added (or
                // un-hidden) repo with no toggle after it never
                // synced and clear+login lost it.
                onProviderToggled?.invoke()
                if (added != null) {
                    ensureRepoLoaded(added.id)
                    refreshRepoCards()
                } else {
                    loadCatalog()
                }
            } catch (e: CancellationException) {
                _uiState.update {
                    it.copy(addRepoBusy = false, addRepoPendingInput = null)
                }
                throw e
            } catch (e: Exception) {
                // Keep the typed input in place so Add is an immediate
                // retry; remove only the pending card.
                _uiState.update {
                    it.copy(addRepoBusy = false, addRepoPendingInput = null)
                }
                toast(
                    ProvidersStrings.repoAddError(
                        _uiState.value.isBengali,
                        (e as? EngineError)?.code,
                    )
                )
            }
        }
    }

    /** Two-tap delete arm (HTML:14473-14491): first tap arms, second
     * tap deletes. (v2.1.29 Bug 28) The arm EXPIRES after 6 s and on
     * any navigation — it used to stay armed forever, so a later
     * single tap deleted immediately. */
    fun deleteRepo(repoId: String) {
        if (_uiState.value.confirmDeleteRepoId != repoId) {
            _uiState.update { it.copy(confirmDeleteRepoId = repoId) }
            deleteArmJob?.cancel()
            deleteArmJob = viewModelScope.launch {
                delay(6_000L)
                if (_uiState.value.confirmDeleteRepoId == repoId) {
                    _uiState.update { it.copy(confirmDeleteRepoId = null) }
                }
            }
            return
        }
        if (!deletingRepos.add(repoId)) return
        deleteArmJob?.cancel()
        // (v2.9.7 delete-stays-deleted) Cancel every pending
        // job that could resurrect this repo — a queued add of
        // the same link, an edit carrying providers over, the
        // card-refresh loop, and this repo's provider load —
        // and bump the sequence guards for any engine call
        // already past cancellation.
        repoOpSeq.incrementAndGet()
        repoCardsSeq.incrementAndGet()
        addRepoJob?.cancel()
        editRepoJob?.cancel()
        repoCardsJob?.cancel()
        synchronized(repoLoadJobs) { repoLoadJobs.remove(repoId)?.cancel() }
        _uiState.update {
            it.copy(
                confirmDeleteRepoId = null,
                addRepoBusy = false,
                addRepoPendingInput = null,
                editRepoBusy = false,
                loadingRepoIds = it.loadingRepoIds - repoId,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                callData("repoRemove", JSONObject().put("repoId", repoId))
                catalogSeq.incrementAndGet()
                // Engine purged the repo from order/saved/bundles/
                // admin; mirror that in UI state at once so a
                // later reorder cannot re-persist its keys, and
                // drop its toggle marks.
                _uiState.update {
                    it.copy(
                        providerOrder = it.providerOrder.filter { k ->
                            !k.startsWith("$repoId|")
                        },
                        providersByRepo = it.providersByRepo - repoId,
                    )
                }
                synchronized(toggleMarks) {
                    toggleMarks.keys.removeAll { it.startsWith("$repoId|") }
                }
                synchronized(recentToggle) {
                    recentToggle.keys.removeAll { it.startsWith("$repoId|") }
                }
                loadSettings()
                // (v2.1.39 sync audit) Same for delete/hide: the
                // removal must sync, or clear+login resurrects the
                // repo in this profile from the stale snapshot.
                onProviderToggled?.invoke()
                toast(ProvidersStrings.repoDeleted(_uiState.value.isBengali))
                // The deleted repo may be the open detail page — go back to the list (HTML:14484-14491).
                val top = _uiState.value.backStack.lastOrNull()
                if (top is ProvidersDestination.RepoDetail && top.repoId == repoId) popBack()
                loadCatalog()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(ProvidersStrings.testReasonText((e as? EngineError)?.code))
            } finally {
                deletingRepos.remove(repoId)
            }
        }
    }

    fun clearDeleteConfirm() {
        deleteArmJob?.cancel()
        if (_uiState.value.confirmDeleteRepoId != null) {
            _uiState.update { it.copy(confirmDeleteRepoId = null) }
        }
    }

    // ---- provider toggle (+ post-toggle health check) ----

    fun toggleProvider(repoId: String, providerName: String, nowOn: Boolean) {
        val key = "$repoId|$providerName"
        if (key in _uiState.value.togglingKeys) return
        // (v2.1.39) No single toggle racing an All ON/OFF run.
        if (repoId in _uiState.value.bulkToggleByRepo) return
        // (v2.1.24 B5) Cancel only this provider's previous toggle, never
        // another provider's in-flight toggle.
        toggleJobs[key]?.cancel()
        val beforeRow = _uiState.value.providersByRepo[repoId]?.firstOrNull { it.name == providerName }
        val beforeOn = beforeRow?.on == true
        val beforeAuto = beforeRow?.autoOff == true
        // (v2.1.28 Fix 1) Which rows this toggle paints: ONLY the
        // tapped row, except a collapsed plugin-name row (name ==
        // pluginName with sibling API rows in the list), where the
        // engine expands to every API. The old shape mirrored onto
        // EVERY sibling API row, so turning one API ON painted its
        // siblings ON too — then the next catalog read flipped them
        // back OFF ("turns off by itself").
        val siblingKeys = provKeysFor(beforeRow?.internalName ?: providerName, providerName)
        val keys = if (beforeRow != null && beforeRow.name == beforeRow.pluginName && siblingKeys.size > 1) {
            siblingKeys
        } else {
            listOf(key)
        }
        // (v2.1.28 Fix 1) Optimistic flip in the same tick: the switch
        // used to stay put (disabled) until the engine replied, which
        // could mean a manifest fetch — "when I go to turn it on, it
        // doesn't turn on". Reverted honestly on engine error below.
        val tapSeq = catalogSeq.get()
        for (k in keys) {
            recentToggle[k] = System.currentTimeMillis()
            toggleMarks[k] = ToggleMark(nowOn, false, tapSeq, System.currentTimeMillis())
        }
        applyLocalOn(keys, nowOn, false)
        // Busy mark in the same tick as the tap: a rapid second
        // tap must not cancel/reverse this toggle.
        _uiState.update { it.copy(togglingKeys = it.togglingKeys + key) }
        val job = viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData(
                    "providerSetOn",
                    JSONObject().put("repoId", repoId).put("providerName", providerName)
                        .put("on", nowOn).put("foreground", true),
                )
                val ddOn = data.optBoolean("on", nowOn)
                val ddAutoOff = data.optBoolean("autoOff", false)
                for (k in keys) {
                    recentToggle[k] = System.currentTimeMillis()
                    toggleMarks[k] = ToggleMark(ddOn, ddAutoOff, catalogSeq.get(), System.currentTimeMillis())
                }
                applyLocalOn(keys, ddOn, ddAutoOff)
                _uiState.update { it.copy(togglingKeys = it.togglingKeys - key) }
                // (v2.1.29) Account remembers this toggle.
                onProviderToggled?.invoke()
                loadCatalog()
                if (nowOn && ddOn) {
                    // (v2.1.28 Fix 1) Poll THIS provider's load state
                    // until done/failed, then refresh once so expanded
                    // per-API rows + the honest load result land. The
                    // old checkOne ran a FULL health sweep of every
                    // provider 700 ms after every ON — competing with
                    // the toggle's own download, stamping health, and
                    // making the whole app feel slow. Manual Test /
                    // Test All are unchanged.
                    pollProviderLoad(repoId, providerName, keys)
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(togglingKeys = it.togglingKeys - key) }
                throw e
            } catch (e: Exception) {
                // Honest revert of the optimistic flip.
                for (k in keys) {
                    toggleMarks[k] = ToggleMark(beforeOn, beforeAuto, catalogSeq.get(), System.currentTimeMillis())
                }
                applyLocalOn(keys, beforeOn, beforeAuto)
                _uiState.update { it.copy(togglingKeys = it.togglingKeys - key) }
                val err = e as? EngineError
                val detail = err?.message?.takeIf { it.isNotBlank() && it != err.code }
                toast(
                    providerName + ProvidersStrings.testReasonText(err?.code) +
                        (detail?.let { " — $it" } ?: ""),
                )
            }
        }
        toggleJobs[key] = job
        job.invokeOnCompletion { if (toggleJobs[key] === job) toggleJobs.remove(key) }
    }

    /**
     * (v2.1.39 owner ask) Repo-detail "All providers ON / OFF": every
     * provider in THIS repo, whatever category filter is showing —
     * the category strip only filters the list, it never scopes the
     * bulk action. Paints instantly (same toggle marks as a single
     * tap, so no refresh can flip switches back), then one
     * providerSetOn per provider that actually needs changing.
     * A collapsed plugin-name row covers its API rows (the engine
     * expands it), so those APIs are not toggled twice; if ANY row
     * of such a group needs changing the plugin row is the target.
     * Failures revert only their own rows and are counted honestly;
     * account sync fires once at the end, then the catalog reloads.
     */
    fun setAllProviders(repoId: String, nowOn: Boolean) {
        val state = _uiState.value
        if (repoId in state.bulkToggleByRepo) return
        if (state.togglingKeys.any { it.startsWith("$repoId|") }) return
        val rows = (state.providersByRepo[repoId] ?: emptyList()).distinctBy { it.name }
        if (rows.isEmpty()) return
        fun needsChange(row: ProviderRow): Boolean =
            if (nowOn) !(row.on && !row.autoOff) else row.on
        val collapsedPlugins = rows
            .filter { it.pluginName.isNotBlank() && it.name == it.pluginName }
            .map { it.pluginName }
            .filter { plugin -> rows.any { it.pluginName == plugin && it.name != plugin } }
            .toSet()
        // Target name -> row keys its reply paints/reverts.
        val targets = mutableListOf<Pair<String, List<String>>>()
        for (row in rows) {
            when {
                row.pluginName in collapsedPlugins && row.name == row.pluginName -> {
                    val group = rows.filter { it.pluginName == row.pluginName }
                    if (group.any { needsChange(it) }) {
                        targets.add(row.name to group.map { it.key })
                    }
                }
                row.pluginName in collapsedPlugins -> Unit // covered above
                needsChange(row) -> targets.add(row.name to listOf(row.key))
            }
        }
        if (targets.isEmpty()) return
        val before = rows.associate { it.key to (it.on to it.autoOff) }
        val allKeys = rows.map { it.key }
        val tapSeq = catalogSeq.get()
        for (k in allKeys) {
            recentToggle[k] = System.currentTimeMillis()
            toggleMarks[k] = ToggleMark(nowOn, false, tapSeq, System.currentTimeMillis())
        }
        applyLocalOn(allKeys, nowOn, false)
        _uiState.update { it.copy(bulkToggleByRepo = it.bulkToggleByRepo + (repoId to nowOn)) }
        viewModelScope.launch(Dispatchers.IO) {
            var failed = 0
            try {
                for ((name, keys) in targets) {
                    try {
                        val data = callData(
                            "providerSetOn",
                            JSONObject().put("repoId", repoId).put("providerName", name).put("on", nowOn),
                        )
                        val ddOn = data.optBoolean("on", nowOn)
                        val ddAutoOff = data.optBoolean("autoOff", false)
                        for (k in keys) {
                            recentToggle[k] = System.currentTimeMillis()
                            toggleMarks[k] = ToggleMark(ddOn, ddAutoOff, catalogSeq.get(), System.currentTimeMillis())
                        }
                        applyLocalOn(keys, ddOn, ddAutoOff)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                        for (k in keys) {
                            val prev = before[k] ?: (false to false)
                            toggleMarks[k] = ToggleMark(prev.first, prev.second, catalogSeq.get(), System.currentTimeMillis())
                            applyLocalOn(listOf(k), prev.first, prev.second)
                        }
                    }
                }
            } finally {
                _uiState.update { it.copy(bulkToggleByRepo = it.bulkToggleByRepo - repoId) }
            }
            // One account sync for the whole run, then fresh rows.
            onProviderToggled?.invoke()
            loadCatalog()
            if (nowOn) onProviderLoadFinished?.invoke()
            val bn = _uiState.value.isBengali
            toast(
                when {
                    failed > 0 -> ProvidersStrings.allProvidersPartial(bn, failed)
                    nowOn -> ProvidersStrings.allProvidersOnDone(bn)
                    else -> ProvidersStrings.allProvidersOffDone(bn)
                },
            )
        }
    }

    /** Poll providerLoadState for one provider (500 ms, ~110 s cap —
     * the engine load job's own budget is 100 s), painting the row's
     * loadState as it goes; one catalog refresh at the end. */
    private fun pollProviderLoad(repoId: String, providerName: String, keys: List<String>) {
        loadPollJob?.cancel()
        loadPollJob = viewModelScope.launch(Dispatchers.IO) {
            var waitedMs = 0L
            while (waitedMs < 110_000L) {
                delay(500)
                waitedMs += 500
                val data = try {
                    callData(
                        "providerLoadState",
                        JSONObject().put("repoId", repoId).put("providerName", providerName),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@launch
                }
                val state = data.str("state", "idle")
                val error = if (data.isNull("error")) null else data.str("error")
                _uiState.update { st ->
                    st.copy(
                        providersByRepo = st.providersByRepo.mapValues { (_, rows) ->
                            rows.map { row ->
                                if (row.key in keys) row.copy(loadState = state, loadError = error) else row
                            }
                        },
                    )
                }
                if (state == "done" || state == "failed" || state == "idle") break
            }
            loadCatalog()
            // (v2.1.29 multi-API tabs) Home expands collapsed tabs.
            onProviderLoadFinished?.invoke()
        }
    }

    private fun applyLocalOn(keys: List<String>, on: Boolean, autoOff: Boolean) {
        _uiState.update { state ->
            val next = state.providersByRepo.mapValues { (_, rows) ->
                rows.map { row -> if (row.key in keys) row.copy(on = on, autoOff = autoOff) else row }
            }
            state.copy(providersByRepo = next)
        }
    }

    // ---- provider test (single + Test All) ----

    private suspend fun runProviderTest(repoId: String, providerName: String): ProviderTestResult {
        val data = callData(
            "providerTest",
            JSONObject().put("repoId", repoId).put("providerName", providerName),
        )
        return ProviderTestResult(
            repoId = repoId,
            providerName = providerName,
            load = data.optBoolean("load", false),
            content = data.optBoolean("content", false),
            video = data.optBoolean("video", false),
            error = if (data.isNull("error")) null else data.str("error"),
            detail = if (data.isNull("detail")) null else data.str("detail"),
            down = data.optBoolean("down", false),
            verdict = if (data.isNull("verdict")) "" else data.str("verdict"),
            stage = if (data.isNull("stage")) "" else data.str("stage"),
        )
    }

    fun testProvider(repoId: String, providerName: String) {
        val key = "$repoId|$providerName"
        if (key in _uiState.value.testingKeys) return
        // (v2.1.29 Bug 25) No shared-state clash with Test All.
        if (_uiState.value.testAll.running) {
            toast(ProvidersStrings.testing(_uiState.value.isBengali))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(testingKeys = it.testingKeys + key) }
            toast(ProvidersStrings.testing(_uiState.value.isBengali))
            try {
                val res = runProviderTest(repoId, providerName)
                _uiState.update {
                    it.copy(
                        testResults = it.testResults + (key to res),
                        testingKeys = it.testingKeys - key,
                    )
                }
                val bn = _uiState.value.isBengali
                toast(
                    when {
                        res.error == "plugin_only" -> ProvidersStrings.testLoadedPluginOnly(bn, providerName)
                        res.passed -> "✓ $providerName"
                        else -> ProvidersStrings.testFailed(bn, providerName) + ProvidersStrings.testReasonText(res.error)
                    },
                )
            } catch (e: CancellationException) {
                _uiState.update { it.copy(testingKeys = it.testingKeys - key) }
                throw e
            } catch (e: Exception) {
                val err = e as? EngineError
                val res = ProviderTestResult(repoId, providerName, false, false, false, err?.code ?: "network_error", null, false)
                _uiState.update {
                    it.copy(testResults = it.testResults + (key to res), testingKeys = it.testingKeys - key)
                }
                toast(
                    ProvidersStrings.testFailed(_uiState.value.isBengali, providerName) +
                        ProvidersStrings.testReasonText(err?.code),
                )
            }
        }
    }

    /** v31RunTestAll: sequential, providerOrder then manifest order; single-flight. */
    fun runTestAll() {
        if (_uiState.value.testAll.running) return
        // (v2.1.29 Bug 25) No shared-state clash with a single test.
        if (_uiState.value.testingKeys.isNotEmpty()) {
            toast(ProvidersStrings.testing(_uiState.value.isBengali))
            return
        }
        testAllJob?.cancel()
        testAllJob = viewModelScope.launch(Dispatchers.IO) {
            // (v2.8.9) Test All: ON providers only by default,
            // multi-API plugin inners grouped into ONE test
            // (result mirrored to every inner row), bounded
            // concurrency 3. The old sequential all-ON+OFF+
            // inners run took many minutes and reloaded/
            // unloaded the same plugin per inner.
            data class TestJob(
                val repoId: String,
                val name: String,
                val keys: List<String>,
            )
            val grouped = LinkedHashMap<String, TestJob>()
            for ((repoId, rows) in _uiState.value.providersByRepo) {
                for (row in rows) {
                    if (!row.on) continue
                    val groupKey = "$repoId|${row.pluginName.ifBlank { row.name }}"
                    val existing = grouped[groupKey]
                    grouped[groupKey] = if (existing == null) {
                        TestJob(repoId, row.name, listOf("$repoId|${row.name}"))
                    } else {
                        existing.copy(keys = existing.keys + "$repoId|${row.name}")
                    }
                }
            }
            val orderIndex = _uiState.value.providerOrder.withIndex()
                .associate { (i, k) -> k to i }
            val sorted = grouped.values.sortedWith { a, b ->
                val ia = orderIndex["${a.repoId}|${a.name}"] ?: 1_000_000_000
                val ib = orderIndex["${b.repoId}|${b.name}"] ?: 1_000_000_000
                ia - ib
            }
            _uiState.update {
                it.copy(
                    testResults = emptyMap(),
                    testAll = TestAllState(running = true, done = 0, total = sorted.size, pass = 0),
                )
            }
            if (sorted.isEmpty()) {
                _uiState.update { it.copy(testAll = TestAllState(running = false, done = 0, total = 0, pass = 0)) }
                return@launch
            }
            val passCount = java.util.concurrent.atomic.AtomicInteger(0)
            val doneCount = java.util.concurrent.atomic.AtomicInteger(0)
            val sem = kotlinx.coroutines.sync.Semaphore(3)
            coroutineScope {
                sorted.map { job ->
                    async {
                        sem.withPermit {
                            if (_uiState.value.testAll.cancelled) {
                                return@withPermit
                            }
                            val res = try {
                                runProviderTest(job.repoId, job.name)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                val err = e as? EngineError
                                ProviderTestResult(
                                    job.repoId, job.name, false, false, false,
                                    err?.code ?: "network_error", null, false,
                                    verdict = "UNKNOWN", stage = "load",
                                )
                            }
                            if (res.passed) passCount.incrementAndGet()
                            val done = doneCount.incrementAndGet()
                            _uiState.update { st ->
                                st.copy(
                                    testResults = st.testResults +
                                        job.keys.associateWith { res },
                                    testAll = st.testAll.copy(
                                        done = done,
                                        pass = passCount.get(),
                                    ),
                                )
                            }
                        }
                    }
                }.awaitAll()
            }
            val pass = passCount.get()
            val bn = _uiState.value.isBengali
            _uiState.update { it.copy(testAll = it.testAll.copy(running = false)) }
            toast(ProvidersStrings.testAllDone(bn, pass, sorted.size))
        }
    }

    fun cancelTestAll() {
        if (!_uiState.value.testAll.running) return
        // (v2.1.29 Bug 25) Honest cancelled summary (see screens).
        _uiState.update { it.copy(testAll = it.testAll.copy(running = false, cancelled = true)) }
        testAllJob?.cancel()
    }

    // ---- plugin update check ----

    /** (plugin-auto round) Silent auto update landed: refresh
     * rows only when the Providers list is on screen (entry
     * reload covers the rest); no toast. */
    fun onPluginsUpdatedSilently() {
        if (_uiState.value.backStack.lastOrNull() is ProvidersDestination.List) {
            loadCatalog()
        }
    }

    /**
     * (v2.9.4) Visible Refresh: force every repo manifest
     * now (removed providers purge instantly, ON/order of
     * the rest preserved), then the plugin update sweep.
     * Progress = button label; result toast names refreshed
     * repos, removed providers, updates and failures —
     * never a fake "up to date".
     */
    /**
     * (v2.9.6) Refresh button: repo manifests/list ONLY —
     * new plugins appear, removed providers disappear,
     * ON/order preserved, NO plugin downloads. Its own
     * progress/result line; Update stays untouched.
     */
    fun runRepoRefresh() {
        if (_uiState.value.refreshChecking || _uiState.value.updateChecking) return
        val bn0 = _uiState.value.isBengali
        _uiState.update {
            it.copy(refreshChecking = true, refreshStatus = ProvidersStrings.refreshing(bn0))
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val refresh = callData("repoRefresh", JSONObject())
                lastAutoRefreshAt = System.currentTimeMillis()
                val bn = _uiState.value.isBengali
                val result = ProvidersStrings.repoRefreshResult(
                    bn,
                    refresh.optInt("reposOk", 0),
                    refresh.optInt("added", 0),
                    refresh.optInt("removed", 0),
                    refresh.optInt("reposFailed", 0),
                )
                _uiState.update { it.copy(refreshStatus = result) }
                toast(result)
                if (refresh.optInt("removed", 0) > 0) {
                    // Removed providers were purged from rows/
                    // order/saved/bundles/admin: re-read settings
                    // and push the healed state to the account.
                    loadSettings()
                    onProviderToggled?.invoke()
                }
                loadCatalog()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val err = e as? EngineError
                val msg = ProvidersStrings.testReasonText(err?.code)
                _uiState.update { it.copy(refreshStatus = msg) }
                toast(msg)
            } finally {
                _uiState.update { it.copy(refreshChecking = false) }
            }
        }
    }

    /**
     * (v2.9.6) Update button: existing ON plugins only —
     * check versions and download newer plugin files.
     * It does NOT run the Refresh list sweep first and its
     * result never says "Refresh" (the old shape did both,
     * so the two buttons felt like the same tap). Its own
     * progress/result line; Refresh stays untouched.
     */
    fun runPluginUpdateCheck() {
        if (_uiState.value.updateChecking || _uiState.value.refreshChecking) return
        val bn0 = _uiState.value.isBengali
        _uiState.update {
            it.copy(updateChecking = true, updateStatus = ProvidersStrings.updating(bn0))
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("pluginUpdateCheck", JSONObject().put("manual", true))
                val n = data.optJSONArray("updated")?.length() ?: 0
                // Honest manual result: dead repos / failed /
                // deferred plugins are named as not-updated,
                // never folded into "up to date".
                val notUpdated = (data.optJSONArray("dead")?.length() ?: 0) +
                    (data.optJSONArray("failed")?.length() ?: 0) +
                    (data.optJSONArray("deferred")?.length() ?: 0)
                val bn = _uiState.value.isBengali
                val result = ProvidersStrings.pluginUpdateResult(bn, n, notUpdated)
                _uiState.update { it.copy(updateStatus = result) }
                toast(result)
                loadCatalog()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val err = e as? EngineError
                val msg = ProvidersStrings.testReasonText(err?.code)
                _uiState.update { it.copy(updateStatus = msg) }
                toast(msg)
            } finally {
                _uiState.update { it.copy(updateChecking = false) }
            }
        }
    }

    // ---- custom sites ----

    fun loadCustomSites() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("customSitesGet", JSONObject())
                val sites = data.optJSONObject("sites") ?: JSONObject()
                val out = mutableListOf<CustomSite>()
                val keys = sites.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val parts = k.split("|")
                    if (parts.size != 2) continue
                    val arr = sites.optJSONArray(k) ?: continue
                    for (i in 0 until arr.length()) {
                        val s = arr.optJSONObject(i) ?: continue
                        out.add(
                            CustomSite(
                                repoId = parts[0],
                                providerName = parts[1],
                                name = s.str("name", ""),
                                url = s.str("url", ""),
                                lang = s.str("lang", "English"),
                            ),
                        )
                    }
                }
                _uiState.update { it.copy(customSites = out) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Sites are secondary; a failed read leaves the last list (or empty) in place.
            }
        }
    }

    /** All providers across repos, sorted, for the Add Site picker (siteFormHTML, HTML:13335-13420). */
    fun allProvidersForPicker(): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for ((repoId, rows) in _uiState.value.providersByRepo) {
            for (row in rows) out.add(repoId to row.name)
        }
        return out.sortedBy { it.second }
    }

    fun setSiteField(
        prov: String? = null, provRepoId: String? = null,
        name: String? = null, url: String? = null, lang: String? = null,
    ) {
        _uiState.update {
            it.copy(
                siteProv = prov ?: it.siteProv,
                siteProvRepoId = provRepoId ?: it.siteProvRepoId,
                siteName = name ?: it.siteName,
                siteUrl = url ?: it.siteUrl,
                siteLang = lang ?: it.siteLang,
                siteError = null,
            )
        }
    }

    /** addSiteSubmit (HTML:13433-13454) + v31AddSiteToST (HTML:13455-13467). */
    fun submitSite(repoIdHint: String) {
        val state = _uiState.value
        val bn = state.isBengali
        if (state.siteProv.isBlank()) {
            _uiState.update { it.copy(siteError = ProvidersStrings.pickProviderFirst(bn)) }
            return
        }
        if (state.siteName.isBlank()) {
            _uiState.update { it.copy(siteError = ProvidersStrings.enterSiteName(bn)) }
            return
        }
        if (!Regex("^https?://.+\\..+").matches(state.siteUrl.trim())) {
            _uiState.update { it.copy(siteError = ProvidersStrings.enterValidUrl(bn)) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(siteBusy = true, siteError = null) }
            try {
                val sitesData = callData("customSitesGet", JSONObject())
                val sites = sitesData.optJSONObject("sites") ?: JSONObject()
                // (v2.1.29 Bug 15) The PICKED repoId+providerName is
                // the identity — never "first repo containing that
                // name" (duplicate names filed under the wrong repo).
                // The hint is only for a form opened without a pick.
                val repoId = state.siteProvRepoId.ifBlank { repoIdHint }
                val providerKnown = _uiState.value.providersByRepo[repoId]
                    ?.any { it.name == state.siteProv } == true
                if (!providerKnown) {
                    _uiState.update {
                        it.copy(
                            siteBusy = false,
                            siteError = ProvidersStrings.pickProviderFirst(bn),
                        )
                    }
                    return@launch
                }
                val key = "$repoId|${state.siteProv}"
                val arr = sites.optJSONArray(key) ?: JSONArray()
                arr.put(
                    JSONObject()
                        .put("name", state.siteName.trim())
                        .put("url", state.siteUrl.trim())
                        .put("lang", state.siteLang.ifBlank { "English" }),
                )
                sites.put(key, arr)
                callData("customSitesSet", JSONObject().put("sites", sites))
                loadCustomSites()
                _uiState.update {
                    it.copy(siteBusy = false, siteName = "", siteUrl = "", siteError = null)
                }
                toast(ProvidersStrings.siteAdded(bn))
                popBack()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(siteBusy = false) }
                toast(ProvidersStrings.testReasonText((e as? EngineError)?.code))
            }
        }
    }

    /** (v2.1.29 Bug 15) Delete by full identity repoId+providerName
     * (+ name/url within that one list) — the old name-only delete
     * removed the first same-named site in ANY repo. */
    fun deleteSite(site: CustomSite) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val sitesData = callData("customSitesGet", JSONObject())
                val sites = sitesData.optJSONObject("sites") ?: JSONObject()
                val key = "${site.repoId}|${site.providerName}"
                val arr = sites.optJSONArray(key)
                var done = false
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        if (o.str("name") == site.name && o.str("url") == site.url) {
                            arr.remove(i)
                            done = true
                            break
                        }
                    }
                }
                if (done) {
                    callData("customSitesSet", JSONObject().put("sites", sites))
                    loadCustomSites()
                    toast(ProvidersStrings.siteRemoved(_uiState.value.isBengali, site.name))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(ProvidersStrings.testReasonText((e as? EngineError)?.code))
            }
        }
    }

    // ---- drag reorder (zpProvDragEnd, HTML:13216-13232) ----

    /** (v2.1.29 Bug 14) Moves a provider by NAME within its repo's
     * ordered list and persists the merged global order. The old
     * shape took the index within the FILTERED shown list and
     * applied it to the unfiltered list — with a category filter on
     * it swapped different providers than the ones on screen. The
     * target is the neighbouring VISIBLE provider's name. */
    fun moveProvider(repoId: String, fromName: String, toName: String) {
        val names = orderedNames(repoId).toMutableList()
        val fromIndex = names.indexOf(fromName)
        val toIndex = names.indexOf(toName)
        if (fromIndex < 0 || toIndex < 0 || fromIndex == toIndex) return
        val moved = names.removeAt(fromIndex)
        names.add(toIndex, moved)
        val domKeys = names.map { "$repoId|$it" }
        val full = allKnownKeys()
        val set = domKeys.toSet()
        val out = mutableListOf<String>()
        var di = 0
        for (k in full) {
            if (k in set) out.add(domKeys[di++]) else out.add(k)
        }
        while (di < domKeys.size) out.add(domKeys[di++])
        // (F12) Account push only after the order write lands.
        setSetting("providerOrder", out) { onProviderToggled?.invoke() }
    }

    fun setRepoTypeFilter(type: String) {
        _uiState.update { it.copy(repoTypeFilter = type) }
    }

    override fun onCleared() {
        catalogJob?.cancel()
        testAllJob?.cancel()
        toggleJobs.values.forEach { it.cancel() }
        toggleJobs.clear()
        loadPollJob?.cancel()
        deleteArmJob?.cancel()
        super.onCleared()
    }
}
