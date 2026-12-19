package app.netlify.zaynplay.ui.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.coroutineScope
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
    private val fetchHeal: suspend (HomeItem) -> HomeItem,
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
        private const val ATTEMPT_TIMEOUT_MS = 12_000L
        /** Drain in chunks so a newer screen's blanks (enqueued at
         * the front) are not stuck behind a previous provider's
         * whole feed. */
        private const val DRAIN_CHUNK = 24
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
            if (active) cancelInFlightEnrichment()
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
        private val inFlightAttemptJobs =
            java.util.Collections.newSetFromMap(
                java.util.concurrent.ConcurrentHashMap<Job, Boolean>(),
            )
        private val enrichmentCancelSeq = AtomicLong(0)

        fun cancelInFlightEnrichment() {
            enrichmentCancelSeq.incrementAndGet()
            inFlightAttemptJobs.forEach { it.cancel() }
        }
        fun isForegroundBusy(): Boolean = playbackActive || System.currentTimeMillis() < foregroundBusyUntilMs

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
            // (v2.6.3) Feed starting cancels in-flight
            // enrichment probes competing for the same host.
            cancelInFlightEnrichment()
            return token
        }

        fun endForegroundFeed(token: Long) {
            foregroundFeedTokens.remove(token)
        }

        fun isForegroundFeedActive(): Boolean =
            foregroundFeedTokens.isNotEmpty()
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
            listOf(item.id, "${item.providerName}|${item.url}", "${item.apiName}|${item.url}")
                .filter { it.isNotBlank() }.distinct()

        private fun noteCooldown(item: HomeItem, durationMs: Long) {
            val until = System.currentTimeMillis() + durationMs
            for (k in cooldownKeys(item)) cooldownUntil[k] = until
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

    /** Queue every blank-titled candidate not already queued/in flight/resting. */
    fun enqueue(candidates: List<HomeItem>) {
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
            // Newest derive = the screen the user is looking at:
            // its blanks jump ahead of older queued feeds (kept in
            // their own order), instead of healing last.
            val fresh = mutableListOf<HomeItem>()
            // (v2.1.96) Filter blanks FIRST, dedupe, then cap 96
            // visible-first (enqueue order = paint priority). The
            // old candidates.take(96) before filtering stranded
            // blanks past #96 forever on mostly-titled feeds.
            // (v2.6.5 perf) Same filter -> distinct -> take(96)
            // selection, but stop scanning once 96 distinct blanks
            // are collected: scheduleEnrichment re-presents the
            // WHOLE feed on every partial-section paint, and the
            // old shape filtered + deduped every card each time
            // only to keep the first 96 blanks. Candidates past
            // the 96th blank were never considered by this pass
            // before either (later derives re-present them).
            val needsHeal = mutableListOf<HomeItem>()
            val seenBlank = HashSet<String>()
            for (item in candidates) {
                if (needsHeal.size >= 96) break
                // A literal "Untitled"/"null" from a provider is
                // blank, not real — it must enrich too.
                val blankTitle = item.title.isBlank() ||
                    item.title.trim().equals("Untitled", ignoreCase = true) ||
                    item.title.trim().equals("null", ignoreCase = true)
                val blankPoster = item.poster.isBlank() ||
                    item.poster.trim().equals("null", ignoreCase = true)
                // (repo-fix round) Already queued/in-flight/
                // resting/cooling blanks must not consume the 96
                // scan cap: the old scan stopped at the first 96
                // blanks even when all were already queued, so
                // blank #97+ on a big feed was never enqueued
                // until a later derive happened to re-present it.
                val alreadyKnown = pending.containsKey(item.id) ||
                    item.id in inFlight ||
                    (lastAttemptAt[item.id]?.let { now - it < RETRY_WINDOW_MS } == true) ||
                    cooldownKeys(item).any { (cooldownUntil[it] ?: 0L) > now }
                if ((blankTitle || blankPoster) && !alreadyKnown &&
                    item.url.isNotBlank() && item.providerName.isNotBlank() &&
                    seenBlank.add(item.id.ifBlank { "${item.providerName}|${item.url}" })
                ) {
                    needsHeal.add(item)
                }
            }
            for (item in needsHeal) {
                if (pending.containsKey(item.id) || item.id in inFlight) continue
                val last = lastAttemptAt[item.id]
                if (last != null && now - last < RETRY_WINDOW_MS) continue
                // Shared cooldown (success/failure, either VM,
                // any id form of the same card).
                if (cooldownKeys(item).any { (cooldownUntil[it] ?: 0L) > now }) continue
                fresh.add(item)
                added = true
            }
            if (fresh.isNotEmpty()) {
                val merged = LinkedHashMap<String, HomeItem>()
                for (item in fresh) merged[item.id] = item
                for ((k, v) in pending) if (k !in merged) merged[k] = v
                pending.clear()
                pending.putAll(merged)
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
        synchronized(lock) { pending.clear(); inFlight.clear() }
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

    private suspend fun drain() {
        while (true) {
            val batch: List<HomeItem> = synchronized(lock) {
                if (pending.isEmpty()) {
                    worker = null
                    return
                }
                val items = pending.values.take(DRAIN_CHUNK)
                for (item in items) pending.remove(item.id)
                inFlight.addAll(items.map { it.id })
                items
            }
            try {
                coroutineScope {
                    batch.map { item ->
                        async {
                            // Global budget: both enrichers together
                            // never exceed CONCURRENCY in flight.
                            sharedSemaphore.withPermit { attempt(item) }
                        }
                    }.forEach { it.await() }
                }
            } finally {
                // (stability audit) Always release the batch ids: an
                // Error escaping attempt() (only Exception is caught
                // there) used to skip this, leaving every id in the
                // batch in inFlight forever — those titles could
                // never be enqueued again for the session.
                synchronized(lock) { inFlight.removeAll(batch.map { it.id }.toSet()) }
            }
        }
    }

    private suspend fun attempt(item: HomeItem) {
        // Foreground pause gate: park (holding the shared permit,
        // so no other enrichment attempt starts either) while a
        // details/play the user tapped is in flight. (v2.6.3)
        // Attempts already fetching when the note landed are
        // cancelled via cancelInFlightEnrichment and re-queued.
        while (true) {
            val remaining = foregroundBusyUntilMs - System.currentTimeMillis()
            // (v2.6.2) Park during a foreground feed load too:
            // the feed the user is waiting on owns the host
            // budget; healing resumes the moment it settles.
            if (remaining <= 0L && !playbackActive &&
                !isForegroundFeedActive()
            ) break
            delay(remaining.coerceIn(50L, 500L))
        }
        lastAttemptAt[item.id] = System.currentTimeMillis()
        var seqAtFetch = enrichmentCancelSeq.get()
        val healed = try {
            // (v2.6.3) Fetch under a child Job handle that
            // foreground entry can cancel WITHOUT cancelling
            // this attempt's own async job (cancelling that
            // would make drain()'s await throw and strand the
            // rest of the batch). Parent cancellation still
            // propagates into the child.
            seqAtFetch = enrichmentCancelSeq.get()
            val fetchHandle = Job(currentCoroutineContext()[Job])
            inFlightAttemptJobs.add(fetchHandle)
            try {
                withContext(fetchHandle) {
                    withTimeoutOrNull(ATTEMPT_TIMEOUT_MS) { fetchHeal(item) }
                }
            } finally {
                inFlightAttemptJobs.remove(fetchHandle)
            }
        } catch (e: CancellationException) {
            // (v2.6.3) Foreground-cancelled fetch: re-queue
            // the card at the front (never strand it blank /
            // resting) and return normally — batch and worker
            // survive, next attempts park behind the
            // foreground gate. Real teardown (own job
            // cancelled: profile switch / worker cancel)
            // still propagates and never re-queues.
            if (enrichmentCancelSeq.get() != seqAtFetch &&
                currentCoroutineContext()[Job]?.isCancelled != true
            ) {
                lastAttemptAt.remove(item.id)
                synchronized(lock) {
                    if (!pending.containsKey(item.id)) {
                        val merged = LinkedHashMap<String, HomeItem>()
                        merged[item.id] = item
                        merged.putAll(pending)
                        pending.clear()
                        pending.putAll(merged)
                    }
                }
                return
            }
            throw e
        } catch (e: Exception) {
            null
        }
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
        if (titleHealed || posterHealed) {
            rounds.remove(item.id)
            lastAttemptAt.remove(item.id)
            // Success cooldown: a stale blank copy re-presented by a
            // later derive (or the other VM, whose healed map may
            // not have re-read the store yet) must not immediately
            // re-probe this item. The heal is in the store; the
            // next derive/store re-read paints it without network.
            noteCooldown(item, RETRY_WINDOW_MS)
            try {
                onHealed(
                    item.copy(
                        title = if (titleHealed) healedTitle else item.title,
                        poster = if (posterHealed) healedPoster else item.poster,
                        posterHeaders = if (posterHealed &&
                            healed != null && healed.posterHeaders.isNotEmpty()
                        ) healed.posterHeaders else item.posterHeaders,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Painting/persisting one heal never blocks the queue.
            }
            return
        }
        // Failed or genuinely nameless: retry a few rounds with
        // backoff, then rest for the retry window. The re-queue is
        // delayed off-worker so other blanks keep draining.
        val round = (rounds[item.id] ?: 0) + 1
        if (round >= MAX_ROUNDS) {
            rounds.remove(item.id)
            // Failure rest, shared: the other VM does not start its
            // own probe cycle for an item that just exhausted ours.
            // (This instance's rest is lastAttemptAt, set above.)
            noteCooldown(item, RETRY_WINDOW_MS)
            return
        }
        rounds[item.id] = round
        // Longer backoff: a blank-title provider (e.g. Hotstar/
        // Disney, titled=0/100) answers every probe with a full
        // load(); 2 s/6 s retries just re-flooded it.
        val backoffMs = if (round == 1) 10_000L else 30_000L
        // While this instance backs off + retries, the other VM's
        // enqueue of the same blank is a duplicate probe — cool it
        // past the retry + one attempt timeout. The internal retry
        // below re-queues directly (not via enqueue), so it is not
        // blocked by its own cooldown.
        noteCooldown(item, backoffMs + ATTEMPT_TIMEOUT_MS + 5_000L)
        scope.launch(Dispatchers.IO) {
            delay(backoffMs)
            synchronized(lock) {
                if (!pending.containsKey(item.id) && item.id !in inFlight) {
                    pending[item.id] = item
                }
            }
            kick()
        }
    }
}
