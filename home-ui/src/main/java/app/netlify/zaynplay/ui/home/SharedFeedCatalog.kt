package app.netlify.zaynplay.ui.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * A shared flight ended without a reply for a reason that is NOT
 * the waiting caller's own cancellation: [SharedEngineCalls.cancelAll]
 * (profile/account switch or restore in another ViewModel), the
 * flight's queue/execution budget expiring, or the engine call
 * itself being cancelled internally.
 *
 * Deliberately NOT a [CancellationException]. The old shape
 * completed the flight with a plain CancellationException, so a
 * still-current Home feed load awaiting it rethrew as if IT had
 * been superseded: feedLoading stayed true, no error was set, and
 * the same-tab guard then swallowed every re-tap — a permanent
 * skeleton with no retry. As a regular exception it reaches the
 * callers' ordinary failure paths (error + Try Again, provider
 * retry loop, missing-section retry), which clear their loading
 * state. A waiter whose OWN job really was cancelled still gets
 * a CancellationException (see [SharedEngineCalls.call]).
 */
open class FlightInterruptedException(message: String) : Exception(message)

/** The flight's queue or execution budget expired (see
 * [FlightInterruptedException] for why this is not a
 * [TimeoutCancellationException]). */
class FlightTimeoutException(message: String) :
    FlightInterruptedException(message)

/**
 * Shared catalog/feed plumbing for Home, Browse and Providers.
 *
 * Before this, each ViewModel owned its own repos/repoProviders fan-out
 * and its own in-memory feed cache: entering Search/List/Providers while
 * Home was loading re-ran the same manifest calls, and a feed Home had
 * just fetched was fetched again whole by Browse (the See All hang).
 * The engine read-dedup cannot help — every call carries a unique
 * requestId — so identical read-only catalog/feed calls now join one
 * flight here, and parsed feeds live in one bounded cache.
 *
 * Safety rules:
 *  - Only deterministic read arms are shared (callers whitelist them);
 *    mutations, search, details and playback never join a flight.
 *  - The flight key carries the profile/account identity, so a call
 *    started under one profile can never serve another.
 *  - Waiters are refcounted: one caller cancelling (provider switch,
 *    leaving a screen) never kills a flight another caller still
 *    awaits, and when the LAST waiter leaves the flight is cancelled
 *    for real instead of downloading for nobody.
 *  - No catalog result is retained past the flight: ON/OFF, order and
 *    repo add/delete must reflect the very next read, so only the
 *    in-flight call is shared, never a stale manifest.
 *  - Feed entries are retained (that is the point of the cache) but
 *    bounded by provider count AND total items, access-order evicted,
 *    with the same monotonic/completeness/generation write guards the
 *    per-ViewModel caches had.
 *  - Every flight is bounded twice: a queue budget for its gate
 *    permit and an execution budget for the engine call itself
 *    (callers size the execution budget above the engine arm's own
 *    dispatch cap, so a legitimately slow provider is never cut
 *    earlier than the engine would cut it). A flight past its
 *    deadline is DEAD — its block ignored cancellation or never
 *    returned — and is evicted: waiters are woken with
 *    [FlightTimeoutException], its permit is released, and the next
 *    caller starts a fresh flight instead of joining the corpse
 *    forever.
 *  - Gate permits (catalog / section) are held by the FLIGHT, never
 *    by a waiter: duplicate Home+Browse waiters on one section used
 *    to each hold a section permit while awaiting the same flight,
 *    so ten permits could be consumed by five distinct sections and
 *    starve the rest of the feed.
 */
object SharedEngineCalls {

    /** One catalog budget across Home + Browse + Providers: each VM
     * used to run its own 4-10 wide repoProviders fan-out, so three
     * entries at once meant up to ~28 manifest calls competing with
     * the selected provider's feed. */
    val catalogSemaphore = Semaphore(8)

    /** Default execution budget: above the slowest shared engine
     * arm's own cap (homeFeed own-solver 180 s). Callers pass a
     * tighter per-arm budget where the arm's cap is lower. */
    const val DEFAULT_TIMEOUT_MS = 195_000L

    /** Default gate-queue budget. Generous on purpose: permit
     * holders are themselves execution-bounded and the queue is
     * FIFO, so a long wait means real waves of slow sections /
     * manifests ahead, not a deadlock. It exists to bound the
     * pathological pile-up (permits held by dead flights), not to
     * cut a many-section slow provider's later rails. */
    const val DEFAULT_QUEUE_TIMEOUT_MS = 360_000L

    /** Slack past queue+execution before a flight counts as dead
     * and its waiters stop trusting the flight job to finish. */
    private const val DEAD_SLACK_MS = 5_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private class Flight(
        val semaphore: Semaphore?,
        val deadlineMs: Long,
    ) {
        val done = CompletableDeferred<JSONObject>()
        @Volatile var job: Job? = null
        var waiters = 0 // guarded by flights' monitor
        private val permitHeld = AtomicBoolean(false)
        private val permitReleased = AtomicBoolean(false)

        fun markPermitHeld() {
            permitHeld.set(true)
        }

        /** Release the gate permit exactly once, whoever gets
         * there first: the flight job finishing normally, or an
         * eviction/cancelAll declaring the flight dead while its
         * block still ignores cancellation. Without this a dead
         * flight leaked its permit forever and the queue behind
         * it hung with it. The zombie block may briefly overlap
         * its replacement; that one extra call is the bounded
         * price of unpinning the queue. */
        fun releasePermitOnce() {
            if (permitHeld.get() &&
                permitReleased.compareAndSet(false, true)
            ) {
                semaphore?.release()
            }
        }
    }

    private val flights = ConcurrentHashMap<String, Flight>()

    /** Wake every waiter and stop the work, even if the block
     * ignores cancellation: completing [Flight.done] is what
     * releases waiters, cancelling the job alone never did. */
    private fun killFlight(flight: Flight, cause: Exception) {
        flight.done.completeExceptionally(cause)
        flight.releasePermitOnce()
        flight.job?.cancel()
    }

    /**
     * Join (or start) the flight for [key]. [block] runs at most once
     * per key while any waiter remains; every waiter receives the same
     * reply object (callers must treat it as read-only — the parsers
     * already do). [catalog] flights hold one permit of the shared
     * catalog budget while the engine call runs, [section] flights
     * one permit of the shared section budget; the permit belongs
     * to the flight, so joiners never hold one. [timeoutMs] bounds
     * the engine call once running, [queueTimeoutMs] bounds waiting
     * for the permit.
     *
     * Failure contract: the waiter's own cancellation surfaces as
     * [CancellationException]; every flight-origin ending (cancelAll,
     * queue/execution timeout, internal engine cancellation)
     * surfaces as [FlightInterruptedException] /
     * [FlightTimeoutException] so callers run their normal
     * clear-loading-and-retry paths instead of dying silently.
     */
    suspend fun call(
        key: String,
        catalog: Boolean = false,
        section: Boolean = false,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        queueTimeoutMs: Long = DEFAULT_QUEUE_TIMEOUT_MS,
        block: suspend () -> JSONObject,
    ): JSONObject {
        val semaphore = when {
            catalog -> catalogSemaphore
            section -> FeedSectionGate.semaphore
            else -> null
        }
        val nowMs = System.currentTimeMillis()
        var dead: Flight? = null
        val flight = synchronized(flights) {
            val existing = flights[key]
            if (existing != null && !existing.done.isCompleted &&
                nowMs < existing.deadlineMs &&
                existing.job?.isCompleted != true
            ) {
                existing.waiters++
                existing
            } else {
                // No flight, a completed one not yet swept, or a
                // DEAD one (past its deadline / job ended without
                // completing): evict the corpse instead of pinning
                // this caller to it, and start fresh.
                if (existing != null && !existing.done.isCompleted) {
                    dead = existing
                }
                val created = Flight(
                    semaphore = semaphore,
                    deadlineMs = nowMs + queueTimeoutMs + timeoutMs +
                        DEAD_SLACK_MS,
                )
                created.waiters = 1
                flights[key] = created
                created.job = scope.launch {
                    try {
                        if (semaphore != null) {
                            withTimeout(queueTimeoutMs) {
                                semaphore.acquire()
                            }
                            created.markPermitHeld()
                            // Killed (cancelAll / eviction / last
                            // waiter) while queued: the permit we
                            // just took belongs to a dead flight —
                            // hand it back instead of running work
                            // nobody awaits.
                            if (created.done.isCompleted) {
                                throw CancellationException(
                                    "flight superseded while queued",
                                )
                            }
                        }
                        val result = withTimeout(timeoutMs) { block() }
                        created.done.complete(result)
                    } catch (e: TimeoutCancellationException) {
                        // Queue or execution budget expired. Not
                        // rethrown as-is: waiters must not read
                        // this as their own cancellation.
                        created.done.completeExceptionally(
                            FlightTimeoutException(
                                "Timed out — try again",
                            ),
                        )
                    } catch (e: CancellationException) {
                        // cancelAll / last-waiter / eviction already
                        // completed done with the real cause; an
                        // engine-internal cancellation lands here
                        // with done still open and must still wake
                        // waiters as a retryable failure.
                        created.done.completeExceptionally(
                            FlightInterruptedException(
                                "Content did not load — try again",
                            ),
                        )
                    } catch (e: Exception) {
                        created.done.completeExceptionally(e)
                    } finally {
                        created.releasePermitOnce()
                        synchronized(flights) {
                            if (flights[key] === created) flights.remove(key)
                        }
                    }
                }
                created
            }
        }
        dead?.let {
            killFlight(it, FlightTimeoutException("Timed out — try again"))
        }
        try {
            // Waiter-side deadline as the last line of defence: a
            // block that ignores cancellation never completes done,
            // so without this the waiter (and its loading state)
            // hangs past every budget. External cancellation of
            // THIS waiter still propagates as CancellationException
            // out of withTimeoutOrNull, never as the null below.
            val remainingMs = flight.deadlineMs - System.currentTimeMillis()
            val result = withTimeoutOrNull(remainingMs.coerceAtLeast(1L)) {
                flight.done.await()
            }
            if (result != null) return result
            synchronized(flights) {
                if (flights[key] === flight) flights.remove(key)
            }
            killFlight(
                flight,
                FlightTimeoutException("Timed out — try again"),
            )
            throw FlightTimeoutException("Timed out — try again")
        } catch (e: CancellationException) {
            // Our own job cancelled -> structured cancellation,
            // rethrow. Our job still active -> the cancellation
            // came from the flight/engine side; convert it so the
            // caller clears loading and offers retry instead of
            // treating itself as superseded.
            if (currentCoroutineContext().isActive) {
                throw FlightInterruptedException(
                    "Content did not load — try again",
                )
            }
            throw e
        } catch (e: Exception) {
            // A flight failure landing after THIS waiter was
            // cancelled (profile switch cancels the waiter and
            // cancelAll wakes it in the same breath) must not run
            // the caller's error/retry path under the new profile.
            if (!currentCoroutineContext().isActive) {
                throw CancellationException("waiter cancelled")
            }
            throw e
        } finally {
            // Last waiter out cancels the flight: a superseded feed /
            // catalog load must not keep downloading sections nobody
            // will paint, holding gate permits against the foreground.
            val orphaned = synchronized(flights) {
                flight.waiters--
                if (flight.waiters <= 0 && !flight.done.isCompleted) {
                    if (flights[key] === flight) flights.remove(key)
                    flight
                } else {
                    null
                }
            }
            orphaned?.let {
                killFlight(
                    it,
                    FlightInterruptedException(
                        "Content did not load — try again",
                    ),
                )
            }
        }
    }

    /** Profile/account switch or restore: no flight from the old
     * identity may complete into the new one. Waiters are woken
     * immediately with a retryable [FlightInterruptedException]
     * (a still-current waiter in another ViewModel clears its
     * loading state and can retry; a waiter that was itself
     * cancelled by the switch still sees CancellationException),
     * permits are released, and jobs are cancelled — in that
     * order, so a block ignoring cancellation can neither pin
     * its waiters nor hold its gate permit hostage. */
    fun cancelAll() {
        val victims = synchronized(flights) {
            val out = flights.values.toList()
            flights.clear()
            out
        }
        victims.forEach {
            killFlight(
                it,
                FlightInterruptedException(
                    "Content did not load — try again",
                ),
            )
        }
    }
}

/**
 * The one in-memory feed cache (Home + Browse). Keyed by
 * profile identity + provider key (`repoId|name`), so same-named
 * providers in different repos and different profiles never share an
 * entry. Write guards mirror the old per-VM caches exactly:
 * generation, monotonic timestamp, partial-never-replaces-fuller,
 * same-generation fuller wins.
 */
object SharedFeedCache {

    data class Entry(
        val sections: List<HomeSection>,
        val at: Long,
        val complete: Boolean = true,
        val gen: Long = 0L,
        val itemCount: Int = sections.sumOf { it.items.size },
    )

    private const val MAX_PROVIDERS = 48
    private const val MAX_TOTAL_ITEMS = 30_000

    private val lock = Any()
    // Access-order: the selected/neighbour feeds stay, cold ones go.
    private val entries = LinkedHashMap<String, Entry>(64, 0.75f, true)
    private val gens = ConcurrentHashMap<String, AtomicLong>()
    private val lastDiskWriteAt = ConcurrentHashMap<String, Long>()

    private fun fullKey(profileKey: String, providerKey: String): String =
        "$profileKey\u0001$providerKey"

    fun gen(profileKey: String, providerKey: String): Long =
        gens.getOrPut(fullKey(profileKey, providerKey)) { AtomicLong(0) }.get()

    fun bumpGen(profileKey: String, providerKey: String): Long =
        gens.getOrPut(fullKey(profileKey, providerKey)) { AtomicLong(0) }
            .incrementAndGet()

    fun get(profileKey: String, providerKey: String): Entry? =
        synchronized(lock) { entries[fullKey(profileKey, providerKey)] }

    fun contains(profileKey: String, providerKey: String): Boolean =
        synchronized(lock) { entries.containsKey(fullKey(profileKey, providerKey)) }

    /** Provider-key -> entry for one profile only (popular
     * titles / local matches). */
    fun snapshot(profileKey: String): Map<String, Entry> = synchronized(lock) {
        val prefix = "$profileKey\u0001"
        entries.entries
            .filter { it.key.startsWith(prefix) }
            .associate { it.key.removePrefix(prefix) to it.value }
    }

    /**
     * Guarded insert. Returns true when the entry was accepted.
     * [gen] null = adopt/disk path (no generation claim); a non-null
     * gen must still own the key, so a superseded load can never
     * cache over the newer load that replaced it.
     */
    fun put(
        profileKey: String,
        providerKey: String,
        sections: List<HomeSection>,
        atMs: Long,
        complete: Boolean = true,
        gen: Long? = null,
    ): Boolean {
        if (sections.isEmpty() || sections.all { it.items.isEmpty() }) return false
        val key = fullKey(profileKey, providerKey)
        val newItems = sections.sumOf { it.items.size }
        synchronized(lock) {
            if (gen != null && gen != gen(profileKey, providerKey)) return false
            val existing = entries[key]
            if (existing != null) {
                if (existing.at > atMs) return false
                if (!complete && existing.complete && existing.at >= atMs) return false
                if (!complete && newItems <= existing.itemCount) return false
                if (complete && existing.complete && gen != null &&
                    existing.gen == gen && existing.itemCount > newItems
                ) return false
            }
            entries[key] = Entry(
                sections, atMs, complete,
                gen ?: gen(profileKey, providerKey), newItems,
            )
            evictLocked(keepKey = key)
            return true
        }
    }

    /** Disk adopt: only when memory holds nothing newer for the key. */
    fun adopt(
        profileKey: String,
        providerKey: String,
        sections: List<HomeSection>,
        atMs: Long,
        complete: Boolean = true,
    ): Boolean {
        if (sections.isEmpty() || sections.all { it.items.isEmpty() }) return false
        val key = fullKey(profileKey, providerKey)
        synchronized(lock) {
            val existing = entries[key]
            if (existing != null && existing.at > atMs) return false
            if (existing != null && existing.complete && !complete &&
                existing.itemCount >= sections.sumOf { it.items.size }
            ) return false
            entries[key] = Entry(
                sections, atMs, complete, gen(profileKey, providerKey),
            )
            evictLocked(keepKey = key)
            return true
        }
    }

    private fun evictLocked(keepKey: String) {
        var totalItems = entries.values.sumOf { it.itemCount }
        val it = entries.entries.iterator()
        while ((entries.size > MAX_PROVIDERS || totalItems > MAX_TOTAL_ITEMS) &&
            it.hasNext()
        ) {
            val eldest = it.next()
            if (eldest.key == keepKey) continue
            totalItems -= eldest.value.itemCount
            it.remove()
        }
    }

    fun remove(profileKey: String, providerKey: String) {
        synchronized(lock) { entries.remove(fullKey(profileKey, providerKey)) }
    }

    /**
     * Disk-write throttle shared by Home + Browse: partial section
     * arrivals from both VMs used to re-encode + rewrite the same
     * feed file on every arrival. Returns true (and stamps) when a
     * write may proceed now.
     */
    fun claimDiskWrite(
        profileKey: String,
        providerKey: String,
        throttleMs: Long,
    ): Boolean {
        if (throttleMs <= 0L) return true
        val key = fullKey(profileKey, providerKey)
        val now = System.currentTimeMillis()
        val last = lastDiskWriteAt[key] ?: 0L
        if (now - last < throttleMs) return false
        // Only stamp when we win the race to this timestamp.
        return lastDiskWriteAt.replace(key, last, now) ||
            (last == 0L && lastDiskWriteAt.putIfAbsent(key, now) == null)
    }

    /** Profile/account switch: drop every retained feed and
     * invalidate every in-flight cache write's generation. */
    fun clearAll() {
        synchronized(lock) { entries.clear() }
        gens.values.forEach { it.incrementAndGet() }
        lastDiskWriteAt.clear()
    }
}
