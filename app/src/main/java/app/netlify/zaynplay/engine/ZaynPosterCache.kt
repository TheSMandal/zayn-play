package app.netlify.zaynplay.engine

import android.content.Context
import com.lagradost.nicehttp.Requests.Companion.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * (v1.0.18 P16-07) Bounded disk poster cache.
 *
 * The V1.0.17 in-memory preload (bounded 200) is the only poster cache
 * today: repeat opens re-fetch posters whose CDN sends short/no-cache
 * headers, and nothing on disk backs them. This is a 100 MB OkHttp
 * disk cache under `<cacheDir>/posters`: `prefetch()` downloads a
 * bounded batch of poster URLs into it (fire-and-forget, from the
 * `posterPrefetch` bridge), `sizeBytes()` measures it, `clear()`
 * evicts it (called by `cacheClear`).
 *
 * Honest limit, documented not hidden: poster image requests are
 * loaded by the native image loader, not by OkHttp, so this cache
 * does not serve those requests themselves. What this cache
 * does is bound the prefetch side: posters the app explicitly warms
 * live on disk under a hard 100 MB cap instead of refetching on every
 * cold start, and the cap is enforced by OkHttp's own eviction.
 * Cap: 100 MB.
 *
 * (v1.0.28 item 2) Prefetch is now single-flight per URL (a URL
 * already being fetched by a concurrent prefetch call is skipped, not
 * downloaded twice), checks the OkHttp disk cache before downloading
 * (a FORCE_CACHE probe: 200 = hit, 504 = miss), runs at most 4 URLs
 * concurrently, gives each URL 5 s, and is genuinely cancellable:
 * the suspending `Call.await()` (already in the tree, Requests.kt)
 * cancels the OkHttp call when the bridge job is cancelled, and the
 * loop checks `ensureActive` while streaming. Bodies are streamed in
 * 8 KB chunks with a 5 MB per-file cap — never read whole into RAM.
 * (v1.0.28 item 3) `clear()` now closes the cache before deleting its
 * directory and recreates both afterwards; deleting a directory out
 * from under a live Cache corrupted its journal. Stats are process
 * lifetime counters for the Settings cache breakdown (posterStats);
 * `evictedBytes` is an estimate (cache size before + bytes written −
 * cache size after, floored at 0) because OkHttp reports no eviction
 * count.
 */
class ZaynPosterCache(context: Context) {

    companion object {
        /** Documented cap for the poster disk cache (P16-07). */
        const val CAP_BYTES: Long = 100L * 1024L * 1024L
        const val MAX_PREFETCH_PER_CALL = 30
        /** (v1.0.28) At most this many poster downloads in flight. */
        const val MAX_PREFETCH_CONCURRENCY = 4
        /** (v1.0.28) Per-URL budget, including the cache probe. */
        const val PER_URL_TIMEOUT_MS = 5_000L
        /** (v1.0.28) A poster file larger than this is skipped, not cached. */
        const val MAX_POSTER_BYTES = 5L * 1024L * 1024L
    }

    /** Process-lifetime prefetch diagnostics (see cacheSize() posterStats). */
    data class PosterStats(
        val hits: Long,
        val misses: Long,
        val evictedBytes: Long,
        val bytesDownloaded: Long,
    )

    private val cacheDir = File(context.cacheDir, "posters")
    private val lock = Any()

    @Volatile
    private var cache = Cache(cacheDir, CAP_BYTES)

    @Volatile
    private var client: OkHttpClient = OkHttpClient.Builder()
        .cache(cache)
        .build()

    /** URLs currently being fetched by a concurrent prefetch() call. */
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    // (v2.1.29 E-36) Shared semaphore (was per-call: concurrent calls
    // multiplied concurrency) + clear generation: a clear() invalidates
    // in-flight fetches instead of racing the closed cache.
    private val sharedSem = Semaphore(MAX_PREFETCH_CONCURRENCY)
    private val clearGen = java.util.concurrent.atomic.AtomicLong(0)
    private val hits = AtomicLong(0)
    private val misses = AtomicLong(0)
    private val evictedBytes = AtomicLong(0)
    private val bytesDownloaded = AtomicLong(0)

    fun stats(): PosterStats =
        PosterStats(hits.get(), misses.get(), evictedBytes.get(), bytesDownloaded.get())

    /** Download up to MAX_PREFETCH_PER_CALL poster URLs into the disk
        cache. Failures are swallowed per URL (a dead poster must never
        break the rail render); the call never throws except on
        cancellation, which propagates so a bridge cancel really stops
        the in-flight work. Returns the number of URLs now in the cache
        (cache hits + successful downloads). */
    suspend fun prefetch(urls: List<String>): Int {
        val distinct = urls.filter { it.isNotBlank() }.distinct().take(MAX_PREFETCH_PER_CALL)
        if (distinct.isEmpty()) return 0
        val sem = sharedSem
        return coroutineScope {
            distinct.map { url ->
                async {
                    // Single-flight: another concurrent prefetch() is
                    // already fetching this URL — skip it, do not
                    // download it twice.
                    if (!inFlight.add(url)) return@async 0
                    try {
                        sem.withPermit { fetchOne(url) }
                    } finally {
                        inFlight.remove(url)
                    }
                }
            }.awaitAll().sum()
        }
    }

    /** One URL: cache hit (1), successful download (1), or skip/fail (0). */
    private suspend fun fetchOne(url: String): Int {
        return try {
            withTimeout(PER_URL_TIMEOUT_MS) {
                coroutineContext.ensureActive()
                val currentClient = client
                val currentCache = cache
                // Cache pre-check: a FORCE_CACHE request answers from
                // disk only (200 = hit, 504 = miss) — no network.
                val genAtStart = clearGen.get()
                // (v2.1.29 E-36) Max-stale 7 days: stale entries refresh
                // instead of counting as hits forever.
                val probeReq = Request.Builder().url(url)
                    .header("User-Agent", "ZaynPlay/1.0")
                    .cacheControl(
                        CacheControl.Builder().onlyIfCached()
                            .maxStale(7, java.util.concurrent.TimeUnit.DAYS).build(),
                    )
                    .build()
                val cached = currentClient.newCall(probeReq).await().use { it.isSuccessful }
                if (cached) {
                    hits.incrementAndGet()
                    return@withTimeout 1
                }
                misses.incrementAndGet()
                val sizeBefore = try {
                    currentCache.size()
                } catch (e: Exception) {
                    0L
                }
                val req = Request.Builder().url(url).header("User-Agent", "ZaynPlay/1.0").build()
                var downloaded = 0L
                var ok = false
                if (genAtStart != clearGen.get()) return@withTimeout 0
                currentClient.newCall(req).await().use { resp ->
                    // (v2.1.29 E-36) Images only.
                    val ct = (resp.header("Content-Type") ?: "").lowercase()
                    if (resp.isSuccessful && ct.isNotBlank() && !ct.startsWith("image/")) {
                        return@use
                    }
                    val body = resp.body ?: return@use
                    // Stream in 8 KB chunks: the body is consumed (which
                    // is what populates the OkHttp cache) without ever
                    // holding the whole file in RAM; abort above the cap.
                    val source = body.source()
                    val buf = Buffer()
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = source.read(buf, 8192)
                        if (read == -1L) break
                        downloaded += read
                        if (downloaded > MAX_POSTER_BYTES) return@use
                        buf.clear()
                    }
                    ok = resp.isSuccessful
                }
                if (!ok) return@withTimeout 0
                bytesDownloaded.addAndGet(downloaded)
                val sizeAfter = try {
                    currentCache.size()
                } catch (e: Exception) {
                    sizeBefore
                }
                val evicted = (sizeBefore + downloaded - sizeAfter).coerceAtLeast(0)
                if (evicted > 0) evictedBytes.addAndGet(evicted)
                1
            }
        } catch (e: CancellationException) {
            // Cancellation is real: propagate it (never relabel a
            // cancelled prefetch as a 0-count success).
            throw e
        } catch (e: Exception) {
            // Dead poster / offline / timeout: skip it, keep warming the rest.
            0
        }
    }

    fun sizeBytes(): Long {
        return try {
            cache.size()
        } catch (e: Exception) {
            0L
        }
    }

    /**
     * (v1.0.28 item 3) Close the cache BEFORE deleting its directory,
     * then recreate both, so the next prefetch() works on a live Cache
     * instead of a journal deleted out from under it. The old code did
     * evictAll() + deleteRecursively() under the still-open Cache and
     * reused that same instance afterwards.
     */
    fun clear() {
        clearGen.incrementAndGet()
        synchronized(lock) {
            try {
                cache.close()
            } catch (e: Exception) {
            }
            try {
                if (cacheDir.exists()) cacheDir.deleteRecursively()
            } catch (e: Exception) {
            }
            try {
                cache = Cache(cacheDir, CAP_BYTES)
                client = OkHttpClient.Builder().cache(cache).build()
            } catch (e: Exception) {
                // A cache that cannot be recreated degrades to no-cache
                // prefetching; sizeBytes()/prefetch() still tolerate it.
            }
        }
    }
}
