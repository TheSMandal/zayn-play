package app.netlify.zaynplay.ui.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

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
 *  - drains with bounded concurrency (8) in one worker job that is
 *    never cancelled by a new derive — new candidates just append;
 *  - retries a failed/blank fetch up to 3 rounds (20 s, then 60 s
 *    later) before resting it for [RETRY_WINDOW_MS], after which any
 *    later enqueue (derive, search, refresh) tries again;
 *  - never invents a title: [fetchTitle] returns the provider's real
 *    name or blank, and blank stays blank ("Untitled" is then honest).
 *
 * [fetchTitle] may first consult the healed-titles store (cheap,
 * covers the store-load race) and otherwise makes the `details`
 * call. [onHealed] persists + paints the healed item.
 */
class TitleEnricher(
    private val scope: CoroutineScope,
    private val fetchTitle: suspend (HomeItem) -> String,
    private val onHealed: (HomeItem) -> Unit,
) {
    companion object {
        // (v2.1.38 perf) 4, not 8: details calls are heavy and competed
        // with feed + poster downloads for bandwidth/CPU.
        private const val CONCURRENCY = 4
        private const val MAX_ROUNDS = 3
        private const val RETRY_WINDOW_MS = 5 * 60_000L
        /** Safety bound on queued blanks; oldest dropped past this. */
        private const val MAX_PENDING = 2000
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
        var added = false
        synchronized(lock) {
            for (item in candidates) {
                if (item.title.isNotBlank() || item.url.isBlank() || item.providerName.isBlank()) continue
                if (pending.containsKey(item.id) || item.id in inFlight) continue
                val last = lastAttemptAt[item.id]
                if (last != null && now - last < RETRY_WINDOW_MS) continue
                pending[item.id] = item
                added = true
            }
            while (pending.size > MAX_PENDING) {
                val oldest = pending.keys.firstOrNull() ?: break
                pending.remove(oldest)
            }
        }
        if (added) kick()
    }

    /** User-initiated refresh: resting blanks may be tried again at once. */
    fun clearAttempts() {
        lastAttemptAt.clear()
        rounds.clear()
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
                val items = pending.values.toList()
                pending.clear()
                inFlight.addAll(items.map { it.id })
                items
            }
            val sem = Semaphore(CONCURRENCY)
            try {
                coroutineScope {
                    batch.map { item ->
                        async {
                            sem.withPermit { attempt(item) }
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
        lastAttemptAt[item.id] = System.currentTimeMillis()
        val title = try {
            fetchTitle(item)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        if (title.isNotBlank()) {
            rounds.remove(item.id)
            lastAttemptAt.remove(item.id)
            try {
                onHealed(item.copy(title = title))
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
            return
        }
        rounds[item.id] = round
        val backoffMs = if (round == 1) 20_000L else 60_000L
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
