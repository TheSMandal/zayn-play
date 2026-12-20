package app.netlify.zaynplay.ui.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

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
 */
object SharedEngineCalls {

    /** One catalog budget across Home + Browse + Providers: each VM
     * used to run its own 4-10 wide repoProviders fan-out, so three
     * entries at once meant up to ~28 manifest calls competing with
     * the selected provider's feed. */
    val catalogSemaphore = Semaphore(8)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private class Flight {
        val done = CompletableDeferred<JSONObject>()
        @Volatile var job: Job? = null
        var waiters = 0 // guarded by flights' monitor
    }

    private val flights = ConcurrentHashMap<String, Flight>()

    /**
     * Join (or start) the flight for [key]. [block] runs at most once
     * per key while any waiter remains; every waiter receives the same
     * reply object (callers must treat it as read-only — the parsers
     * already do). [catalog] flights additionally hold one permit of
     * the shared catalog budget while the engine call runs.
     */
    suspend fun call(
        key: String,
        catalog: Boolean = false,
        block: suspend () -> JSONObject,
    ): JSONObject {
        val flight = synchronized(flights) {
            val existing = flights[key]
            if (existing != null && !existing.done.isCompleted) {
                existing.waiters++
                existing
            } else {
                val created = Flight()
                created.waiters = 1
                flights[key] = created
                created.job = scope.launch {
                    try {
                        val result = if (catalog) {
                            catalogSemaphore.withPermit { block() }
                        } else {
                            block()
                        }
                        created.done.complete(result)
                    } catch (e: CancellationException) {
                        created.done.completeExceptionally(e)
                    } catch (e: Exception) {
                        created.done.completeExceptionally(e)
                    } finally {
                        synchronized(flights) {
                            if (flights[key] === created) flights.remove(key)
                        }
                    }
                }
                created
            }
        }
        try {
            return flight.done.await()
        } finally {
            // Last waiter out cancels the flight: a superseded feed /
            // catalog load must not keep downloading sections nobody
            // will paint, holding gate permits against the foreground.
            val cancelJob = synchronized(flights) {
                flight.waiters--
                if (flight.waiters <= 0 && !flight.done.isCompleted) {
                    if (flights[key] === flight) flights.remove(key)
                    flight.job
                } else {
                    null
                }
            }
            cancelJob?.cancel()
        }
    }

    /** Profile/account switch: no flight from the old identity may
     * complete into the new one. */
    fun cancelAll() {
        val jobs = synchronized(flights) {
            val out = flights.values.mapNotNull { it.job }
            flights.clear()
            out
        }
        jobs.forEach { it.cancel() }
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
