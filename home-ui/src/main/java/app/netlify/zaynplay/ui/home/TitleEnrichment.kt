package app.netlify.zaynplay.ui.home

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * (v2.4.7 buffering audit) ONE global home-feed section budget
 * shared by Home + Browse, foreground + retry. Each loader used
 * to own a Semaphore(10) (retry Semaphore(4)), so Home load +
 * orphaned previous-provider loads + Browse load could run
 * 20-30 section fetches at once against the same host (owner
 * log 2026-12-18: same provider's 14 sections fetched 2-3x
 * within seconds, ~21 s each, competing with resolve/playback).
 * Total section concurrency now never exceeds one load's
 * fan-out, however many loaders exist. Permits are acquired
 * per section, never held across a whole feed.
 */
object FeedSectionGate {
    // (v2.5.8 audit) 10 -> 5, matching the OkHttp per-host
    // default restored in RequestsHelper.
    // (v2.6.3 audit) 5 -> 10: sections of one feed span
    // several hosts (API + image/CDN hosts), so a 5-permit
    // section gate serialised rails well below what the
    // network could run; the per-host HTTP cap stays 5
    // (RequestsHelper maxRequestsPerHost), which is the
    // bound that protects any single host / resolve traffic.
    val semaphore = Semaphore(10)

    // Neighbour pre-load lane: at most 2 background section calls,
    // and only while NO foreground feed is loading. A plain shared
    // semaphore has no priority — background sections that entered
    // first held permits the selected provider's rails then queued
    // behind. Background work now yields structurally: it never
    // starts during a foreground feed, and the foreground fan-out
    // always has the full 10-permit budget to itself.
    private val backgroundSemaphore = Semaphore(2)

    /**
     * Run [block] as background (neighbour) section work, or return
     * null without running it when foreground work owns the budget.
     * Callers treat null as "stop this round", never as an error and
     * never as a negative-cache signal.
     */
    suspend fun <T> withBackgroundPermit(block: suspend () -> T): T? {
        if (TitleEnricher.isForegroundFeedActive() ||
            TitleEnricher.isForegroundBusy()
        ) return null
        return backgroundSemaphore.withPermit {
            if (TitleEnricher.isForegroundFeedActive() ||
                TitleEnricher.isForegroundBusy()
            ) {
                null
            } else {
                semaphore.withPermit { block() }
            }
        }
    }
}

/**
 * (v2.9.1 speed) Feed section LAUNCH order: hero-scored
 * (latest/trending) rails and the first rails launch first,
 * the rest follow in index order. Display order is untouched
 * — sections still paint/merge by canonical index (byIndex),
 * sequential providers keep their exact sequential contract,
 * and own-solver providers still run section 0 alone first;
 * only which async jobs enter the 10-permit gate first
 * changes, so on a many-section feed the hero rail no longer
 * waits behind ten lower rails for a permit. The hero score
 * is the exact Home hero scoring (moved here so Home + Browse
 * share one definition; Home delegates).
 */
object FeedLaunchOrder {
    private val TRENDING_SIGNALS = listOf(
        "trending", "popular", "most watched", "top 10", "top10",
        "hot now", "featured",
    )
    private val LATEST_SIGNALS = listOf(
        "latest", "new release", "recently added", "recent",
        "just added", "new movies", "new series", "new episodes",
        "newly added", "fresh", "updated",
    )
    private val HERO_CAMEL_REGEX = Regex("([a-z])([A-Z])")
    private val HERO_NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
    private val HERO_LETTER_DIGIT_REGEX = Regex("([a-z])([0-9])")

    /** (v2.1.85) Score a section name as a latest/trending
     * rail. 0 = neither. Word-ish matching on the normalised
     * name so "LatestMovies" / "Latest-Movies" count. */
    fun heroScore(name: String): Int {
        val n = " " + name
            .replace(HERO_CAMEL_REGEX, "$1 $2")
            .lowercase()
            .replace(HERO_NON_ALNUM_REGEX, " ")
            .replace(HERO_LETTER_DIGIT_REGEX, "$1 $2")
            .trim() + " "
        var score = 0
        if (TRENDING_SIGNALS.any { n.contains(" $it ") || n.contains(" $it") }) score += 2
        if (LATEST_SIGNALS.any { n.contains(" $it ") || n.contains(" $it") }) score += 2
        if (score == 0 && n.contains(" new ")) score += 1
        return score
    }

    /**
     * Launch order for section indices [from] until
     * [sectionCount], given the section [names] by index
     * (missing name = ""). Hero-scored rails first (score
     * desc, index asc), then the first rails (indices
     * [from]..[from]+2), then everything else in index
     * order. Every index appears exactly once.
     */
    fun launchOrder(
        names: Map<Int, String>,
        from: Int,
        sectionCount: Int,
    ): List<Int> {
        val all = (from until sectionCount).toList()
        val hero = all.filter { heroScore(names[it] ?: "") > 0 }
            .sortedWith(
                compareByDescending<Int> { heroScore(names[it] ?: "") }
                    .thenBy { it },
            )
        val firstRails = all.take(3)
        val lead = (hero + firstRails).distinct()
        val leadSet = lead.toSet()
        return lead + all.filter { it !in leadSet }
    }

    /** Section names by index from a homeFeedSections reply. */
    fun namesByIndex(listData: org.json.JSONObject?): Map<Int, String> {
        val arr = listData?.optJSONArray("sections") ?: return emptyMap()
        val out = mutableMapOf<Int, String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out[o.optInt("index", i)] = o.optString("name", "")
        }
        return out
    }
}

/**
 * (v2.1.30) Shared blank-title enrichment queue for Home + Browse.
 *
 * Why this exists: the old per-pass enrichment (Home v2.1.23 Fix 11,
 * Browse mirrored v2.1.30) marked EVERY blank card as "attempted"
 * inside the candidate filter and only then took the first 32 — so
 * on a feed with more than 32 blank titles (a multi-section Home
 * feed easily has 100+), every blank past the cap was consumed
 * without ever being enriched and stayed "Untitled" for the whole
 * feed. A cancelled pass (provider switch / cache repaint derive)
 * likewise consumed its candidates, and a failed `details` call was
 * never retried. Owner report 2026-12-16: Home full of "Untitled".
 *
 * This queue instead:
 *  - accepts ALL blank candidates (deduped by item id, enqueue order
 *    = priority, so hero/first rails heal first), no per-pass cap;
 *  - drains with bounded concurrency in one worker job that is
 *    never cancelled by a new derive — new candidates just append.
 *    The budget is GLOBAL (companion semaphore): Home + Browse each
 *    own an enricher, and at 12 each their combined flood of full
 *    provider load() calls starved foreground details/play on the
 *    shared dispatcher (log: loadLinks never completed during the
 *    flood). Total in-flight enrichment is now 4 across BOTH;
 *  - parks before each attempt while foreground work (details open /
 *    play) is noted via [noteForegroundActivity], so enrichment
 *    never competes with what the user just tapped;
 *  - retries a failed/blank fetch up to 3 rounds (10 s, then 30 s
 *    later) before resting it for [RETRY_WINDOW_MS], after which any
 *    later enqueue (derive, search, refresh) tries again. A shared
 *    success/failure cooldown stops a re-presented blank copy (a
 *    surface the heal did not paint, or the other ViewModel) from
 *    immediately re-probing the same item;
 *  - never invents a title or poster: [fetchHeal] returns the
 *    provider's real name/poster or blank, and blank stays blank
 *    (the UI shows a skeleton / labelled tile, never a fake).
 *  - (v2.1.96) Candidates are blank-title OR blank-poster cards,
 *    filtered + deduped BEFORE the 96 cap: the old take(96) first
 *    stranded every blank past #96 in a mostly-titled feed forever.
 *
 * [fetchHeal] may first consult the healed store (cheap, covers
 * the store-load race) and otherwise makes the `details` call,
 * returning the item with real title/poster (+poster headers)
 * filled. [onHealed] persists + paints the healed item.
 */
class TitleEnricher(
    private val scope: CoroutineScope,
    private val fetchHeal: suspend (HomeItem, Boolean) -> HomeItem,
    private val onHealed: (HomeItem) -> Unit,
) {
    companion object {
        // (v2.1.43) TOTAL across both enrichers (Home + Browse),
        // not per instance: 12+12 full load() probes flooded the
        // shared dispatcher/per-host budget and foreground
        // details/play never completed. 4 keeps healing moving
        // (a blank-title feed still heals, just behind the user).
        // (repo-fix round, owner 22:15) 2 -> 4: poster painted
        // while its real name waited minutes behind a 2-wide
        // queue of up-to-20 s probes. Foreground safety is now
        // structural (park + cancel-in-flight on details/play/
        // feed, v2.6.3) and the per-host HTTP cap stays 5, so 4
        // heals names ~2x faster without competing with a tap.
        private const val CONCURRENCY = 4
        /** The one shared budget both instances drain through. */
        private val sharedSemaphore = Semaphore(CONCURRENCY)
        /** Visible-title lane while a feed refresh runs: ONE
         * title probe may compete with section fan-out; posters
         * and feed sections always win the network budget. */
        // (v2.8.9) Visible lane 1 -> 2 during a feed: one-wide
        // starved on-screen CNC names behind the whole section
        // fan-out; two probes still leave the per-host HTTP cap
        // (5) mostly to sections/posters.
        private val feedTitleSemaphore = Semaphore(2)
        // (CNC audit) Cheap title-only lane: post.php probes
        // (~0.5 s, no provider load) run 10-wide, separate
        // from the 4-wide full-load budget, so a whole CNC
        // feed of blank titles heals in seconds, visible
        // cards first via the same queue order.
        private val cheapTitleSemaphore = Semaphore(32)
        // (v2.9.1 speed) Drain accounting is now SEPARATE per
        // lane. The old drain capped ALL active attempts at
        // CONCURRENCY (4), so the 10-wide cheap semaphore was
        // never reached — a CNC feed healed 4-at-a-time
        // however cheap each probe was. Cheap attempts now
        // hold one of CHEAP_CONCURRENCY global drain slots
        // (across BOTH enrichers, like the semaphore);
        // non-cheap attempts keep the 4-wide drain cap and
        // the shared 4-wide fetch semaphore. The cheap
        // semaphore width itself is unchanged (10); the
        // Details-load fallback inside a cheap attempt stays
        // bounded by detailsFallbackSemaphore (4).
        private const val CHEAP_CONCURRENCY = 32
        private val cheapActive =
            java.util.concurrent.atomic.AtomicInteger(0)

        private fun tryAcquireCheapSlot(priority: Boolean): Boolean {
            // (v2.9.4) Background CNC title work may use 24
            // of 32 multiplex slots; 8 stay reserved so a
            // visible first screen never queues behind the
            // whole-feed background wave.
            val cap = if (priority) CHEAP_CONCURRENCY else CHEAP_CONCURRENCY - 8
            while (true) {
                val cur = cheapActive.get()
                if (cur >= cap) return false
                if (cheapActive.compareAndSet(cur, cur + 1)) return true
            }
        }

        private fun releaseCheapSlot() {
            cheapActive.decrementAndGet()
        }
        /** Bounds provider load() Details fallback for CNC cards. */
        val detailsFallbackSemaphore = Semaphore(8)
        // (v2.9.4) Details-gate priority reserve: background
        // Details loads may hold 6 of 8 permits; 2 stay free
        // for visible cards (a plain Semaphore has no
        // priority, so background waves starved the screen).
        private val detailsActive =
            java.util.concurrent.atomic.AtomicInteger(0)
        suspend fun <T> withDetailsPermit(
            priority: Boolean,
            block: suspend () -> T,
        ): T {
            val cap = if (priority) 8 else 6
            while (true) {
                val cur = detailsActive.get()
                if (cur < cap &&
                    detailsActive.compareAndSet(cur, cur + 1)
                ) break
                delay(40L)
            }
            try {
                return block()
            } finally {
                detailsActive.decrementAndGet()
            }
        }
        // (v2.9.4) Cross-ViewModel heal bus. Proven defect:
        // Details success healed Browse state + the store,
        // but Home kept its stale blank copy — its healed
        // re-read is throttled 30 s and nothing repainted
        // Home on Back, so some cards stayed blank even
        // after Details open+back. Every real heal now
        // publishes here; Home and Browse both apply it to
        // every duplicate immediately (sameItem matching).
        private val healListeners =
            java.util.Collections.newSetFromMap(
                java.util.concurrent.ConcurrentHashMap<(HomeItem) -> Unit, Boolean>(),
            )
        fun addHealListener(listener: (HomeItem) -> Unit) {
            healListeners.add(listener)
        }
        fun publishHealed(item: HomeItem) {
            if (item.title.isBlank() || item.url.isBlank()) return
            for (l in healListeners) {
                try { l(item) } catch (e: Exception) { }
            }
        }
        // (v2.9.3) Title coverage counts (log only, no UI):
        // queued/healed/failed per process so a phone log
        // proves coverage instead of guessing from skeletons.
        val cncQueued = java.util.concurrent.atomic.AtomicInteger(0)
        val cncHealed = java.util.concurrent.atomic.AtomicInteger(0)
        val cncFailed = java.util.concurrent.atomic.AtomicInteger(0)
        // (poster-regression fix) The plugin-auto round raised
        // probe budgets to 45 s/85 s and kept priority probes
        // alive across feed starts; on the owner's phone posters
        // then stopped arriving too. Budgets are back below the
        // posters-instant build's total occupancy (1 x 40 s in a
        // feed vs its 2 x 25 s), and the timeout below starts
        // BEFORE semaphore waits so permit queues cannot extend
        // a probe's life. Background probes stay short.
        // (v2.8.9) Background budget aligned with the heal call
        // itself (25 s first leg): 15 s killed heals that were
        // still legitimately running and counted them failures.
        private const val ATTEMPT_TIMEOUT_MS = 25_000L
        private const val PRIORITY_ATTEMPT_TIMEOUT_MS = 40_000L
        private const val MAX_ROUNDS = 3
        private const val RETRY_WINDOW_MS = 5 * 60_000L
        /** Safety bound on queued blanks; oldest dropped past this. */
        private const val MAX_PENDING = 2000

        /** Shared (cross-ViewModel) cooldown: item id -> epoch ms
         * until which enqueue must skip it. Set on success (a stale
         * blank copy re-presented by a derive/other VM must not
         * re-probe a title already healed into the store) and on
         * failure (the other VM must not duplicate a probe this
         * one is already retrying/resting). Bounded in enqueue. */
        private val cooldownUntil = ConcurrentHashMap<String, Long>()

        /** (plugin-auto round) Probes running right now across
         * BOTH enrichers, keyed by every id form. Home and Browse
         * each own a queue; without this, the same blank card on
         * both surfaces was probed twice at once against the same
         * host. Set at attempt START (with the cooldown below), so
         * the other queue's enqueue/drain skips it. */
        private val sharedProbeKeys =
            java.util.Collections.newSetFromMap(
                java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
            )

        /** Foreground pause gate: enrichers park before each attempt
         * while this is in the future. */
        @Volatile
        var foregroundBusyUntilMs: Long = 0L
            private set
        private val foregroundSeq = AtomicLong(0)
        @Volatile
        private var foregroundOwner: Long = 0L

        /**
         * Note foreground work the user is waiting on (details open,
         * play): enrichment attempts park until [durationMs] passes
         * or the owner clears it via [clearForegroundActivity].
         * Returns an owner token so a stale clear (a cancelled
         * details fetch finishing after a newer open) cannot lift a
         * newer note's gate. Play paths note without clearing — the
         * gate simply expires.
         */
        // (v2.1.90) Smart background: prefetch jobs register here;
        // any foreground tap/play cancels them immediately instead
        // of only parking before the next item. Shared single-flight
        // fetches a foreground caller also awaits are NOT cancelled
        // (they live in viewModelScope, not in the prefetch job).
        private val backgroundJobs =
            java.util.Collections.newSetFromMap(
                java.util.concurrent.ConcurrentHashMap<kotlinx.coroutines.Job, Boolean>(),
            )

        fun registerBackgroundJob(job: kotlinx.coroutines.Job) {
            backgroundJobs.add(job)
            job.invokeOnCompletion { backgroundJobs.remove(job) }
        }

        // (v2.1.92) Playback-active gate: the 45 s timer expired
        // mid-play/mid-load and enrichment resumed at full tilt
        // (owner log titleProbe flood). Park for the whole play.
        @Volatile var playbackActive: Boolean = false
            private set
        fun setPlaybackActive(active: Boolean) {
            playbackActive = active
            // (v2.6.3) Play starting cancels in-flight
            // enrichment, not only parks the next attempt.
            // Bulk CNC title flights bypassed this gate
            // entirely (shared IO + backend traffic during
            // CNC resolve/playback, which CloudStream never
            // generates): cancel bulk-only title work too.
            // Single priority titleFor stays ungated.
            if (active) {
                cancelInFlightEnrichment()
                CncTitleResolver.onPlaybackStarted()
            }
        }

        // (v2.6.3) In-flight enrichment cancellation: attempts
        // already fetching when foreground play/feed started
        // used to run to their 20 s timeout against the same
        // host/per-host budget the user is waiting on (the
        // park gate only stopped the NEXT attempt). Attempt
        // jobs register here; foreground entry points cancel
        // them and bump the generation so a cancelled attempt
        // knows to re-queue its card (never strand it blank /
        // resting) instead of propagating as a real cancel
        // (profile switch / worker teardown still propagates).
        /** Attempt job -> was it a visible (priority) probe? */
        private val inFlightAttemptJobs =
            java.util.concurrent.ConcurrentHashMap<Job, Boolean>()
        private val enrichmentCancelSeq = AtomicLong(0)

        /**
         * Cancel in-flight probes. Feed start cancels ALL of
         * them (the posters-instant behaviour): visible cards
         * re-queue at the front and re-enter through the
         * one-wide feed lane, so no stale probe competes with
         * the sections/posters the user is waiting for.
         */
        fun cancelInFlightEnrichment(keepPriority: Boolean = false) {
            enrichmentCancelSeq.incrementAndGet()
            inFlightAttemptJobs.forEach { (job, priority) ->
                if (!keepPriority || !priority) job.cancel()
            }
        }
        fun isForegroundBusy(): Boolean = playbackActive || isForegroundSearchActive() ||
            System.currentTimeMillis() < foregroundBusyUntilMs

        // (v2.6.2 MLSBD/CineFreak) Foreground feed gate:
        // enrichment was never parked during a foreground feed
        // load, so blank-title details probes (full provider
        // load() calls against the same host / per-host budget)
        // competed with the section fan-out of a slow provider
        // and pushed sections past their budgets. Home/Browse
        // hold a token for the whole feed fetch (including the
        // background section retry); attempts park before
        // starting while any token is held. Token-set, not a
        // counter: a leaked/stale end can never drive it
        // negative or lift another feed's gate.
        private val foregroundFeedTokens =
            java.util.Collections.newSetFromMap(
                java.util.concurrent.ConcurrentHashMap<Long, Boolean>(),
            )
        private val foregroundFeedSeq = AtomicLong(0)

        fun beginForegroundFeed(): Long {
            val token = foregroundFeedSeq.incrementAndGet()
            foregroundFeedTokens.add(token)
            // Feed starting cancels every in-flight probe;
            // visible cards re-queue at the front (attempt()
            // cancel path) and re-enter one at a time.
            cancelInFlightEnrichment()
            return token
        }

        fun endForegroundFeed(token: Long) {
            foregroundFeedTokens.remove(token)
        }

        fun isForegroundFeedActive(): Boolean =
            foregroundFeedTokens.isNotEmpty()

        // (v2.9.1 speed) Foreground SEARCH gate: bottom
        // Search, provider Search and the global filter scan
        // never held a foreground token, so title probes,
        // prefetch and plugin-auto competed with the search
        // fan-out the user was watching. Same token-set shape
        // as the feed gate: begin cancels in-flight
        // enrichment + registered background jobs (exactly
        // like a details/play tap), attempts park while any
        // token is held, and the owner clears its own token
        // in a finally — end, cancel and supersede all clear
        // owner-safely, so a stale search finishing late can
        // never lift a newer search's gate.
        private val foregroundSearchTokens =
            java.util.Collections.newSetFromMap(
                java.util.concurrent.ConcurrentHashMap<Long, Boolean>(),
            )
        private val foregroundSearchSeq = AtomicLong(0)

        fun beginForegroundSearch(): Long {
            val token = foregroundSearchSeq.incrementAndGet()
            foregroundSearchTokens.add(token)
            backgroundJobs.forEach { it.cancel() }
            cancelInFlightEnrichment()
            return token
        }

        fun endForegroundSearch(token: Long) {
            foregroundSearchTokens.remove(token)
        }

        fun isForegroundSearchActive(): Boolean =
            foregroundSearchTokens.isNotEmpty()
        fun renewForegroundActivity(durationMs: Long = 45_000L) { val until = System.currentTimeMillis() + durationMs; if (until > foregroundBusyUntilMs) foregroundBusyUntilMs = until }

        fun noteForegroundActivity(durationMs: Long = 45_000L): Long {
            backgroundJobs.forEach { it.cancel() }
            // (v2.6.3) Details/play tap cancels in-flight
            // enrichment, same as feed/playback entry above.
            cancelInFlightEnrichment()
            val token = foregroundSeq.incrementAndGet()
            foregroundOwner = token
            val until = System.currentTimeMillis() + durationMs
            if (until > foregroundBusyUntilMs) foregroundBusyUntilMs = until
            return token
        }

        /** Lift the gate early (details settled) — owner token only. */
        fun clearForegroundActivity(token: Long) {
            if (token != 0L && foregroundOwner == token) {
                foregroundBusyUntilMs = 0L
            }
        }

        /** Keyed by every id form of the item (id, provider|url,
         * api|url): Home and Browse copies of one card can carry
         * different id forms, and the cooldown must still match. */
        private fun cooldownKeys(item: HomeItem): List<String> =
            listOf(
                item.id,
                "${item.providerName}|${item.url}",
                "${item.apiName}|${item.url}",
                // (v2.8.9) Repo-scoped identity: the same
                // provider name + url string in two repos is
                // two different cards; a heal/cooldown from one
                // repo must not suppress the other's probe.
                "${item.repoId}|${item.apiName.ifBlank { item.providerName }}|${item.url}",
            ).filter { it.isNotBlank() }.distinct()

        private fun noteCooldown(item: HomeItem, durationMs: Long) {
            val until = System.currentTimeMillis() + durationMs
            for (k in cooldownKeys(item)) cooldownUntil[k] = until
        }

        private fun clearCooldown(item: HomeItem) {
            for (k in cooldownKeys(item)) cooldownUntil.remove(k)
        }
    }

    private val lock = Any()
    /** Pending blanks in enqueue (priority) order, keyed by item id. */
    private val pending = LinkedHashMap<String, HomeItem>()
    /** Ids currently being fetched (never fetched twice at once). */
    private val inFlight = mutableSetOf<String>()
    /** Id -> last attempt time (rest window after rounds exhausted). */
    private val lastAttemptAt = ConcurrentHashMap<String, Long>()
    /** Id -> rounds attempted in the current cycle. */
    private val rounds = ConcurrentHashMap<String, Int>()
    private var worker: Job? = null
    private val priorityKeys = mutableSetOf<String>()
    /** Visible cards that exhausted their rounds while on
     * screen: bounded wake-ups so sitting on a skeleton name
     * re-triggers instead of resting the full window. */
    private val wakeCounts = ConcurrentHashMap<String, Int>()
    /** Last time promotion cleared a card's rest/backoff. */
    private val lastPromoteClearAt = ConcurrentHashMap<String, Long>()
    private val retryJobs = mutableSetOf<Job>()
    /** Provider whose screen owns this queue right now. */
    @Volatile private var currentProviderName: String = ""
    /** Bumped on provider switch; stale retry/wake jobs from
     * the previous provider must not re-queue its cards. */
    private val queueEpoch = AtomicLong(0)
    private fun itemKey(item: HomeItem): String =
        // (v2.8.9) repo|provider|url identity (see cooldownKeys).
        "${item.repoId}|${item.apiName.ifBlank { item.providerName }}|${item.url}"
            .ifBlank { item.id }

    // Cheap-card classification + cooldown key forms, computed
    // ONCE per queued card. Drain/enqueue used to recompute both
    // (regex/OTT parsing + list building) for every pending card
    // on every pick — quadratic over a large blank feed.
    private val cheapByKey = ConcurrentHashMap<String, Boolean>()
    private val probeKeysByKey = ConcurrentHashMap<String, List<String>>()

    private fun cheapOf(item: HomeItem): Boolean {
        val key = itemKey(item)
        cheapByKey[key]?.let { return it }
        if (cheapByKey.size > 4000) cheapByKey.clear()
        val cheap = cheapOf(item)
        cheapByKey[key] = cheap
        return cheap
    }

    private fun probeKeysOf(item: HomeItem): List<String> {
        val key = itemKey(item)
        probeKeysByKey[key]?.let { return it }
        if (probeKeysByKey.size > 4000) probeKeysByKey.clear()
        val keys = cooldownKeys(item)
        probeKeysByKey[key] = keys
        return keys
    }

    private fun isBlankCard(item: HomeItem): Boolean {
        val blankTitle = item.title.isBlank() ||
            item.title.trim().equals("Untitled", ignoreCase = true) ||
            item.title.trim().equals("null", ignoreCase = true)
        val blankPoster = item.poster.isBlank() ||
            item.poster.trim().equals("null", ignoreCase = true)
        return (blankTitle || blankPoster) &&
            item.url.isNotBlank() && item.providerName.isNotBlank()
    }

    /** Drop stale visible-lane marks (provider switch). */
    fun clearPriority() {
        synchronized(lock) { priorityKeys.clear() }
    }

    /**
     * Provider/inner-API switch: the previous provider's queued
     * blanks must not monopolise the shared budget against the
     * new screen (owner evidence: Netflix titles partly arrived,
     * then Prime/Hotstar/Disney/Marvel/Star Wars/Pixar got none
     * — the queue stayed full of the first inner API's cards).
     * Pending cards of other providers drop (they re-enqueue on
     * revisit), in-flight probes cancel and re-queue only if
     * they belong to the new provider, and stale retry/wake
     * jobs are epoch-invalidated.
     */
    fun onProviderSwitched(providerName: String) {
        if (providerName.isBlank() || providerName == currentProviderName) return
        currentProviderName = providerName
        queueEpoch.incrementAndGet()
        synchronized(lock) {
            pending.entries.removeIf { it.value.providerName != providerName }
            priorityKeys.retainAll(pending.keys)
        }
        cancelInFlightEnrichment()
    }

    /**
     * (plugin-auto round, CNC names) REAL viewport promotion.
     * Cards actually on screen jump to the queue front and take
     * the visible lane REGARDLESS of already-known state: the old
     * path re-enqueued them, and enqueue's alreadyKnown filter
     * (pending / in-flight / resting / cooling) silently dropped
     * every card past the first screenful — scroll, loadMore and
     * BYW cards could never become priority, and a resting card
     * the user was staring at stayed skeleton for the whole
     * 5-minute rest. Promotion moves the bounded viewport set
     * to the front; rest/cooldown clearing is throttled to
     * once per card per minute — viewport emissions repeat on
     * every partial paint/heal, and unconditional clearing
     * defeated backoff/round bounds and re-probed failing
     * visible cards continuously (poster regression).
     */
    fun promoteVisible(items: List<HomeItem>) {
        val bounded = items.filter { isBlankCard(it) }
            .distinctBy { itemKey(it) }.take(48)
        if (bounded.isEmpty()) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            for (item in bounded) {
                val key = itemKey(item)
                priorityKeys.add(key)
                if (now - (lastPromoteClearAt[key] ?: 0L) >= 60_000L) {
                    lastPromoteClearAt[key] = now
                    lastAttemptAt.remove(key)
                    clearCooldown(item)
                }
            }
            if (priorityKeys.size > 512) {
                val keep = bounded.map { itemKey(it) }.toSet() + pending.keys
                priorityKeys.retainAll(keep)
            }
            // Already at the front in viewport order (repeated
            // snapshot emissions): no rebuild.
            val boundedKeys = bounded.map { itemKey(it) }
                .filter { it !in inFlight }
            if (pending.keys.take(boundedKeys.size) == boundedKeys) {
                // fall through to kick below
            } else {
            // Front, in viewport order. A card the OTHER queue
            // is probing still queues here (drain eligibility
            // skips it while sharedProbeKeys holds it) instead
            // of being dropped and stranded on cooldown.
            val merged = LinkedHashMap<String, HomeItem>()
            for (item in bounded) {
                val key = itemKey(item)
                if (key in inFlight) continue
                merged[key] = pending[key] ?: item
            }
            for ((k, v) in pending) if (k !in merged) merged[k] = v
            pending.clear()
            pending.putAll(merged)
            while (pending.size > MAX_PENDING) {
                val oldest = pending.keys.lastOrNull() ?: break
                pending.remove(oldest)
            }
            }
        }
        kick()
    }

    /**
     * Queue every blank-titled candidate not already queued/in
     * flight/resting. [priorityItems] is the EXPLICIT visible set
     * (hero + first rail / first screenful) — never a count into
     * the candidate list: the old priorityCount marked hero +
     * first-6 of EVERY rail (100+ cards on a CNC feed) as
     * priority, duplicates included, so the visible lane was a
     * flood and the cards on screen waited behind off-screen
     * rails. Priority marks apply even when the card is already
     * queued/resting (it is on screen now).
     */
    fun enqueue(candidates: List<HomeItem>, priorityItems: List<HomeItem> = emptyList()) {
        val now = System.currentTimeMillis()
        // (stability audit) Bound the attempt bookkeeping: a failed
        // id kept its lastAttemptAt entry forever (only success /
        // clearAttempts removed it), so a long browsing session grew
        // the map without limit. Entries past the rest window carry
        // no information — enqueue already ignores them — so drop
        // them once the map is large.
        if (lastAttemptAt.size > MAX_PENDING) {
            lastAttemptAt.entries.removeAll { now - it.value >= RETRY_WINDOW_MS }
            if (lastAttemptAt.size > MAX_PENDING) {
                // Still oversized (all resting): drop the oldest.
                lastAttemptAt.entries.sortedBy { it.value }
                    .take(lastAttemptAt.size - MAX_PENDING)
                    .forEach { lastAttemptAt.remove(it.key); rounds.remove(it.key) }
            }
        }
        // Bound the shared cooldown map the same way: expired
        // entries carry no information; if still oversized (all
        // cooling), drop the soonest to expire.
        if (cooldownUntil.size > MAX_PENDING) {
            cooldownUntil.entries.removeAll { it.value <= now }
            if (cooldownUntil.size > MAX_PENDING) {
                cooldownUntil.entries.sortedBy { it.value }
                    .take(cooldownUntil.size - MAX_PENDING)
                    .forEach { cooldownUntil.remove(it.key) }
            }
        }
        var added = false
        synchronized(lock) {
            // Explicit visible set first: priority marks land even
            // for already-known cards.
            val priorityBounded = priorityItems.filter { isBlankCard(it) }
                .distinctBy { itemKey(it) }.take(48)
            for (item in priorityBounded) priorityKeys.add(itemKey(item))
            if (priorityKeys.size > 512) {
                val keep = priorityBounded.map { itemKey(it) }.toSet() + pending.keys
                priorityKeys.retainAll(keep)
            }
            // Every blank candidate in caller order (for queue
            // reprioritisation, already-known included) and the
            // subset that is actually new work.
            val blankCandidates = mutableListOf<HomeItem>()
            val needsHeal = mutableListOf<HomeItem>()
            val seenBlank = HashSet<String>()
            for (item in candidates) {
                if (!isBlankCard(item)) continue
                val key = itemKey(item)
                if (!seenBlank.add(key)) continue
                blankCandidates.add(item)
                // (v2.9.3) CNC blank title is must-heal: a
                // rest/cooldown stamp never makes it
                // "already known" — only pending/in-flight do.
                val cncMustHeal = cheapOf(item)
                val alreadyKnown = pending.containsKey(key) ||
                    key in inFlight ||
                    (!cncMustHeal && (
                        (lastAttemptAt[key]?.let { now - it < RETRY_WINDOW_MS } == true) ||
                        cooldownKeys(item).any { (cooldownUntil[it] ?: 0L) > now }))
                if (!alreadyKnown) needsHeal.add(item)
            }
            // Blank titles (visible skeletons) before poster-only
            // blanks, stable within each tier.
            fun titleTier(item: HomeItem): Int =
                if (item.title.isBlank() || item.title.trim().equals("Untitled", true) ||
                    item.title.trim().equals("null", true)) 0 else 1
            // Stable partition, not a sort: title tier is binary.
            val (newTitles, newPosters) = needsHeal.partition { titleTier(it) == 0 }
            val orderedNew = newTitles + newPosters
            val freshCnc = orderedNew.count { cheapOf(it) }
            if (freshCnc > 0) {
                val q = cncQueued.addAndGet(freshCnc)
                Log.i("CncTitle", "coverage queued=$q healed=${cncHealed.get()} failed=${cncFailed.get()} pending=${pending.size}")
            }
            val freshKeys = orderedNew.map { itemKey(it) }.toSet()
            // Candidate order is authoritative: re-prioritise
            // already-pending cards to this screen's order instead
            // of letting each new partial section leapfrog the
            // cards already on screen. Old entries not presented
            // here keep their order at the tail. Priority cards
            // presented here lead, in their given order.
            val merged = LinkedHashMap<String, HomeItem>()
            for (item in priorityBounded) {
                val key = itemKey(item)
                val existing = pending[key]
                if (existing != null) merged[key] = existing
                else if (key in freshKeys) merged[key] = item
            }
            val (candTitles, candPosters) =
                blankCandidates.partition { titleTier(it) == 0 }
            for (item in candTitles + candPosters) {
                val key = itemKey(item)
                if (key in merged) continue
                val existing = pending[key]
                if (existing != null) merged[key] = existing
                else if (key in freshKeys) merged[key] = item
            }
            for ((k, v) in pending) if (k !in merged) merged[k] = v
            if (freshKeys.isNotEmpty() ||
                merged.size != pending.size ||
                !merged.keys.zip(pending.keys).all { (a, b) -> a == b }
            ) {
                pending.clear()
                pending.putAll(merged)
                added = true
            }
            while (pending.size > MAX_PENDING) {
                // Front = newest screen; drop from the tail (oldest).
                val oldest = pending.keys.lastOrNull() ?: break
                pending.remove(oldest)
            }
        }
        if (added) kick()
    }

    /** (v2.2.0 profile isolation) Drop queued blanks on switch. */
    fun clearPending() {
        synchronized(lock) {
            pending.clear(); inFlight.clear(); priorityKeys.clear()
            retryJobs.forEach { it.cancel() }; retryJobs.clear()
        }
        // (plugin-auto round) Profile switch: the shared
        // cooldown / rest bookkeeping is profile-scoped in
        // effect (same provider|url under the new profile must
        // heal at once, not after the old profile's rest).
        cooldownUntil.clear()
        lastAttemptAt.clear()
        rounds.clear()
        wakeCounts.clear()
        lastPromoteClearAt.clear()
        worker?.cancel(); worker = null
    }

    /** User-initiated refresh: resting blanks may be tried again at once. */
    fun clearAttempts() {
        lastAttemptAt.clear()
        rounds.clear()
        // Explicit refresh also lifts the shared cooldown: the user
        // asked for a retry now, not after the rest window.
        cooldownUntil.clear()
    }

    private fun kick() {
        synchronized(lock) { kickLocked() }
    }

    /** Caller holds [lock]. The completion handler re-kicks when a
     * candidate landed in the gap between the worker's empty-check
     * and the job actually finishing, so nothing ever strands. */
    private fun kickLocked() {
        if (worker?.isActive == true) return
        val job = scope.launch(Dispatchers.IO) { drain() }
        worker = job
        job.invokeOnCompletion {
            synchronized(lock) {
                if (worker === job) worker = null
                if (pending.isNotEmpty()) kickLocked()
            }
        }
    }

    /**
     * (plugin-auto round, CNC names) Eligible-per-permit drain.
     * The old shape took a fixed batch of 4 and awaited ALL of
     * them: one parked non-visible card in the batch (feed
     * refresh running) blocked the visible priority cards
     * queued behind it for the whole feed. Now each free slot
     * picks the next ELIGIBLE card — visible first, then queue
     * order — and ineligible cards (non-visible during a feed,
     * anything during details/play, a card the other queue is
     * probing) simply stay queued without holding a slot.
     */
    private suspend fun drain() {
        // Active attempt job -> was it a cheap-lane card?
        // (v2.9.1 speed) Separate lane accounting: cheap and
        // non-cheap attempts no longer share one 4-wide drain
        // cap (see CHEAP_CONCURRENCY).
        val active = mutableMapOf<Job, Boolean>()
        // Attempt jobs are children of the worker job: profile
        // switch (clearPending cancels the worker) must cancel
        // in-flight probes too, as the old batch shape did.
        val parentJob = currentCoroutineContext()[Job]
        while (true) {
            // Pick a BATCH in one scan: the old shape re-mapped,
            // re-filtered and re-sorted the whole pending set for
            // every single pick (quadratic over a blank feed, with
            // cheap-classification recomputed per card per pick).
            // One pass collects eligible priority cards then
            // eligible normal cards, each in queue order; lane
            // slots are claimed in that order until both lanes
            // are full.
            val picks: List<Pair<HomeItem, Boolean>> = synchronized(lock) {
                active.keys.removeAll { !it.isActive }
                val feedActive = isForegroundFeedActive()
                val now = System.currentTimeMillis()
                val foregroundBusy = playbackActive ||
                    isForegroundSearchActive() ||
                    now < foregroundBusyUntilMs
                if (foregroundBusy || pending.isEmpty()) {
                    emptyList()
                } else {
                    var activeNonCheap = active.values.count { !it }
                    val priorityEligible = mutableListOf<Pair<String, HomeItem>>()
                    val normalEligible = mutableListOf<Pair<String, HomeItem>>()
                    for ((key, item) in pending) {
                        val cheap = cheapOf(item)
                        val priority = key in priorityKeys
                        // (v2.9.5) Title-first: cheap CNC titles
                        // never park behind feed/posters; only
                        // non-cheap full loads park (priority
                        // non-cheap still runs via the feed lane).
                        if (feedActive && !cheap && !priority) continue
                        val probeKeys = probeKeysOf(item)
                        if (probeKeys.any { it in sharedProbeKeys }) continue
                        // (v2.9.5) Cross-VM duplicate guard: a card
                        // in retry backoff is not eligible from
                        // the other queue either.
                        if (probeKeys.any { (cooldownUntil[it] ?: 0L) > now }) continue
                        if (priority) priorityEligible.add(key to item)
                        else normalEligible.add(key to item)
                    }
                    val chosen = mutableListOf<Pair<HomeItem, Boolean>>()
                    for ((key, cand) in priorityEligible + normalEligible) {
                        val candCheap = cheapOf(cand)
                        if (candCheap) {
                            if (tryAcquireCheapSlot(key in priorityKeys)) {
                                chosen.add(cand to true)
                            }
                        } else {
                            val slotFree = activeNonCheap < CONCURRENCY ||
                                (feedActive && key in priorityKeys &&
                                    activeNonCheap < CONCURRENCY + 2)
                            if (slotFree) {
                                chosen.add(cand to false)
                                activeNonCheap++
                            }
                        }
                    }
                    for ((cand, _) in chosen) {
                        pending.remove(itemKey(cand))
                        inFlight.add(itemKey(cand))
                    }
                    chosen
                }
            }
            for ((next, pickCheap) in picks) {
                val job = scope.launch(Dispatchers.IO + Job(parentJob)) {
                    try {
                        attempt(next)
                    } finally {
                        synchronized(lock) { inFlight.remove(itemKey(next)) }
                        // Backstop: a cancelled/errored attempt
                        // must never leak its shared-probe mark.
                        sharedProbeKeys.removeAll(probeKeysOf(next).toSet())
                    }
                }
                if (pickCheap) {
                    // Release on ANY completion — including a
                    // job cancelled before its body ever ran,
                    // whose finally would never execute.
                    job.invokeOnCompletion { releaseCheapSlot() }
                }
                synchronized(lock) { active[job] = pickCheap }
            }
            val done = synchronized(lock) {
                active.keys.removeAll { !it.isActive }
                pending.isEmpty() && active.isEmpty()
            }
            if (done) {
                synchronized(lock) { worker = null }
                return
            }
            delay(120L)
        }
    }

    private suspend fun attempt(item: HomeItem) {
        val key = itemKey(item)
        // Re-read priority while parking: a viewport promotion
        // landing after this attempt was picked must lift its
        // feed park and widen its budget.
        var isPriority = synchronized(lock) { key in priorityKeys }
        // Park BEFORE taking the shared permit. Details/play park
        // every probe; a feed refresh parks only non-visible
        // probes — visible titles use the bounded 2-wide lane so
        // posters never sit with skeleton names for the whole
        // (possibly minutes-long) section fan-out.
        while (true) {
            isPriority = synchronized(lock) { key in priorityKeys }
            val remaining = foregroundBusyUntilMs - System.currentTimeMillis()
            val feedPark = isForegroundFeedActive() && !isPriority
            // (v2.9.1 speed) A foreground search parks every
            // probe, cheap included — same as details/play.
            val searchPark = isForegroundSearchActive()
            if (remaining <= 0L && !playbackActive && !feedPark &&
                !searchPark
            ) break
            delay(
                if (remaining > 0L) remaining.coerceIn(50L, 500L)
                else 200L,
            )
        }
        lastAttemptAt[key] = System.currentTimeMillis()
        val probeKeys = cooldownKeys(item)
        var seqAtFetch = enrichmentCancelSeq.get()
        val healed = try {
            seqAtFetch = enrichmentCancelSeq.get()
            val fetchHandle = Job(currentCoroutineContext()[Job])
            inFlightAttemptJobs[fetchHandle] = isPriority
            try {
                val cheap = CncTitleResolver.isCheapTitleCard(item)
                val timeoutMs = when {
                    // Cheap probe (<=4s) + Details load fallback.
                    cheap -> 15_000L
                    isPriority -> PRIORITY_ATTEMPT_TIMEOUT_MS
                    else -> ATTEMPT_TIMEOUT_MS
                }
                // (v2.8.9) Timeout starts AFTER the permits are
                // held: permit wait used to eat the whole budget,
                // so queued probes timed out before ever starting
                // and were counted as failures/backoff — on a
                // 100+ blank CNC feed most cards never got one
                // real attempt. A probe that never started now
                // re-queues without a round/failure (below).
                // Shared-probe/cooldown marks land only when the
                // fetch actually starts (inside the permits).
                var fetchStarted = false
                suspend fun fetchOnce(): HomeItem? {
                    fetchStarted = true
                    sharedProbeKeys.addAll(probeKeys)
                    noteCooldown(item, timeoutMs + 5_000L)
                    // Timeout INSIDE fetchHandle so its
                    // cancellation really reaches fetchHeal
                    // (a timeout job outside a switched Job
                    // cannot cancel the switched coroutine).
                    return withContext(fetchHandle) {
                        withTimeoutOrNull(timeoutMs) { fetchHeal(item, isPriority) }
                    }
                }
                val result = when {
                    // (v2.9.1 speed) Cheap branch FIRST: a cheap
                    // CNC card that was also visible during a
                    // feed used to take the 2-wide feed lane +
                    // shared 4-wide permit for its whole heal,
                    // queueing a ~0.5 s post.php probe behind
                    // full provider loads. It now takes only
                    // the cheap lane (drain cap 8, semaphore
                    // 10); the Details-load fallback inside
                    // fetchHeal stays bounded by
                    // detailsFallbackSemaphore (4). Details /
                    // play / search still park it above and
                    // cancel it in flight — only the feed lane
                    // no longer throttles it.
                    cheap -> cheapTitleSemaphore.withPermit {
                        fetchOnce()
                    }
                    isForegroundFeedActive() && isPriority ->
                        feedTitleSemaphore.withPermit {
                            sharedSemaphore.withPermit { fetchOnce() }
                        }
                    else -> sharedSemaphore.withPermit { fetchOnce() }
                }
                if (!fetchStarted) {
                    // Never started (permit wait cancelled by a
                    // foreground entry): not a failure — re-queue
                    // at the front, no round, no backoff.
                    lastAttemptAt.remove(key)
                    clearCooldown(item)
                    if (currentProviderName.isBlank() ||
                        item.providerName == currentProviderName
                    ) {
                        synchronized(lock) {
                            if (!pending.containsKey(key)) {
                                val merged = LinkedHashMap<String, HomeItem>()
                                merged[key] = item
                                merged.putAll(pending)
                                pending.clear()
                                pending.putAll(merged)
                            }
                        }
                    }
                    return
                }
                result
            } finally {
                inFlightAttemptJobs.remove(fetchHandle)
            }
        } catch (e: CancellationException) {
            if (enrichmentCancelSeq.get() != seqAtFetch &&
                currentCoroutineContext()[Job]?.isCancelled != true
            ) {
                lastAttemptAt.remove(key)
                sharedProbeKeys.removeAll(probeKeys.toSet())
                clearCooldown(item)
                if (currentProviderName.isBlank() ||
                    item.providerName == currentProviderName
                ) {
                    synchronized(lock) {
                        if (!pending.containsKey(key)) {
                            val merged = LinkedHashMap<String, HomeItem>()
                            merged[key] = item
                            merged.putAll(pending)
                            pending.clear()
                            pending.putAll(merged)
                        }
                    }
                }
                return
            }
            throw e
        } catch (e: Exception) {
            null
        }
        sharedProbeKeys.removeAll(probeKeys.toSet())
        // Success = at least one needed field really healed. A
        // title-only heal on a photoless card (or vice versa)
        // rests on the success cooldown, then a later derive
        // re-queues it for the still-blank field — no retry flood.
        val healedTitle = healed?.title?.takeIf {
            it.isNotBlank() && !it.trim().equals("Untitled", ignoreCase = true) &&
                !it.trim().equals("null", ignoreCase = true)
        } ?: ""
        val healedPoster = healed?.poster?.takeIf {
            it.isNotBlank() && !it.trim().equals("null", ignoreCase = true)
        } ?: ""
        val titleWasBlank = item.title.isBlank() ||
            item.title.trim().equals("Untitled", ignoreCase = true) ||
            item.title.trim().equals("null", ignoreCase = true)
        val posterWasBlank = item.poster.isBlank() ||
            item.poster.trim().equals("null", ignoreCase = true)
        val titleHealed = titleWasBlank && healedTitle.isNotBlank()
        val posterHealed = posterWasBlank && healedPoster.isNotBlank()
        val fullyHealed = (!titleWasBlank || titleHealed) &&
            (!posterWasBlank || posterHealed)
        if (titleHealed || posterHealed) {
            if (fullyHealed) {
                rounds.remove(key)
                wakeCounts.remove(key)
                lastAttemptAt.remove(key)
                synchronized(lock) { priorityKeys.remove(key) }
            }
            // Success cooldown: a stale blank copy re-presented by a
            // later derive (or the other VM, whose healed map may
            // not have re-read the store yet) must not immediately
            // re-probe this item. The heal is in the store; the
            // next derive/store re-read paints it without network.
            if (fullyHealed) noteCooldown(item, RETRY_WINDOW_MS)
            val updated = item.copy(
                title = if (titleHealed) healedTitle else item.title,
                poster = if (posterHealed) healedPoster else item.poster,
                posterHeaders = if (posterHealed &&
                    healed != null && healed.posterHeaders.isNotEmpty()
                ) healed.posterHeaders else item.posterHeaders,
            )
            if (titleHealed && CncTitleResolver.isCheapTitleCard(item)) {
                val h = cncHealed.incrementAndGet()
                if (h % 20 == 0) Log.i("CncTitle", "coverage queued=${cncQueued.get()} healed=$h failed=${cncFailed.get()}")
            }
            try {
                onHealed(updated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
            if (fullyHealed) return
            // Partial heal painted; retry only the still-blank
            // field with the updated item (no 5-minute rest).
            scheduleRetry(updated, key, isPriority)
            return
        }
        if (CncTitleResolver.isCheapTitleCard(item)) {
            val f = cncFailed.incrementAndGet()
            Log.i("CncTitle", "coverage queued=${cncQueued.get()} healed=${cncHealed.get()} failed=$f provider=${item.providerName}")
        }
        scheduleRetry(item, key, isPriority)
    }

    private fun scheduleRetry(item: HomeItem, key: String, isPriority: Boolean) {
        val epochAtSchedule = queueEpoch.get()
        val round = (rounds[key] ?: 0) + 1
        // (v2.9.3 owner must-rule) Every CNC content title
        // must arrive: no MAX_ROUNDS, no 5-minute rest, no
        // wake cap. Capped backoff only; provider/profile
        // switch still stops stale work via epoch check.
        val cncMustHeal = item.title.isBlank() &&
            CncTitleResolver.isCheapTitleCard(item)
        if (round >= MAX_ROUNDS && !cncMustHeal) {
            rounds.remove(key)
            // (plugin-auto round) A VISIBLE card that exhausted
            // its rounds wakes again while the user sits on it
            // (bounded: 10 wakes, ~1 min apart) instead of
            // resting skeleton-named for the full window with no
            // re-trigger. Priority mark is kept for the wake.
            val wakes = wakeCounts[key] ?: 0
            if (isPriority && wakes < 10) {
                wakeCounts[key] = wakes + 1
                noteCooldown(item, 65_000L)
                val wakeJob = scope.launch(Dispatchers.IO) {
                    delay(60_000L)
                    if (queueEpoch.get() != epochAtSchedule &&
                        item.providerName != currentProviderName
                    ) return@launch
                    lastAttemptAt.remove(key)
                    clearCooldown(item)
                    synchronized(lock) {
                        if (!pending.containsKey(key) && key !in inFlight) {
                            val merged = LinkedHashMap<String, HomeItem>()
                            merged[key] = item
                            merged.putAll(pending)
                            pending.clear()
                            pending.putAll(merged)
                        }
                    }
                    kick()
                }
                synchronized(lock) { retryJobs.add(wakeJob) }
                wakeJob.invokeOnCompletion {
                    synchronized(lock) { retryJobs.remove(wakeJob) }
                }
                return
            }
            wakeCounts.remove(key)
            synchronized(lock) { priorityKeys.remove(key) }
            noteCooldown(item, RETRY_WINDOW_MS)
            return
        }
        rounds[key] = minOf(round, 12)
        val backoffMs = when {
            cncMustHeal && isPriority -> minOf(500L * round, 3_000L)
            cncMustHeal -> minOf(1_000L * round, 5_000L)
            isPriority && round == 1 -> 5_000L
            isPriority -> 15_000L
            round == 1 -> 10_000L
            else -> 30_000L
        }
        noteCooldown(item, backoffMs + 1_000L)
        val job = scope.launch(Dispatchers.IO) {
            delay(backoffMs)
            if (queueEpoch.get() != epochAtSchedule &&
                item.providerName != currentProviderName
            ) return@launch
            synchronized(lock) {
                if (!pending.containsKey(key) && key !in inFlight) {
                    if (isPriority) {
                        val merged = LinkedHashMap<String, HomeItem>()
                        merged[key] = item
                        merged.putAll(pending)
                        pending.clear()
                        pending.putAll(merged)
                    } else {
                        pending[key] = item
                    }
                }
            }
            kick()
        }
        synchronized(lock) { retryJobs.add(job) }
        job.invokeOnCompletion {
            synchronized(lock) { retryJobs.remove(job) }
        }
    }
}
