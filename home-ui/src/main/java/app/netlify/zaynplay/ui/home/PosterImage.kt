package app.netlify.zaynplay.ui.home

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.ConnectException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * (Phase 1 native Home) Poster / hero image loading — NO Coil, by design.
 *
 * Decided from code (MIGRATION-PLAN.md §6): WebView `<img>` posters load
 * with no per-link headers or signed-URL handling, and Coil 2.7.0 is
 * UNPROVEN against frozen Kotlin 1.9.24 (and would pull a transitive
 * kotlinx-coroutines-core into the global-exclude invariant). So this is a
 * small loader on the already-pinned OkHttp 4.12.0 + BitmapFactory — the
 * vendored `ImageLoader.kt:27-58` pattern, adapted to Compose.
 *
 * Own OkHttp disk cache (`cacheDir/compose-posters`, 100 MB cap,
 * 5 MB per file) in its own directory — a second Cache instance on
 * the same directory would corrupt its journal, so the client (and
 * its Cache) is a process-wide singleton here. In-memory cache is byte-bounded
 * (32 MB, LRU by bytes, cleared on memory pressure — D9) and bitmaps are
 * downsampled to at most 1200 px on the long edge. In-flight fetches are
 * deduplicated (D14). Failures render the grey placeholder, never a
 * broken glyph — same contract as the WebView poster fallback.
 */
object PosterLoader {

    // (v2.1.42 perf) 64 MB: at 32 MB only ~40 card posters stayed
    // resident, so scrolling back re-decoded from disk constantly.
    private const val MAX_MEM_BYTES = 64L * 1024L * 1024L
    // (v2.1.43) 8 MB: full-HD hero/backdrop posters over 5 MB
    // were skipped entirely (grey placeholder forever).
    private const val MAX_POSTER_BYTES = 8L * 1024L * 1024L
    // (v2.1.42 perf) 1920: the player opening overlay asks for a
    // 1920px backdrop, but the old 1200 cap silently downscaled it.
    private const val MAX_DIMENSION_PX = 1920
    /** (v2.1.29 P5) Card decode target: a 112dp card is ~336px @3x;
     * decoding 1200px for it held ~12x the bytes in the LRU. */
    const val CARD_MAX_PX = 512

    @Volatile
    private var client: OkHttpClient? = null

    /** (v2.1.43) System-DNS clone of [client] (shares cache/pool):
     * one retry when the DoH answer is unusable (connect failure
     * before any response), instead of a grey poster. */
    @Volatile
    private var systemDnsClient: OkHttpClient? = null

    /** (v2.1.43) The fallback DNS behind [client], kept so a connect
     * failure can evict that host's cached answer. */
    @Volatile
    private var posterDns: PosterFallbackDns? = null

    /** (v2.1.43) Real concurrency bound. Fetches are synchronous
     * execute() calls, so the Dispatcher caps (64/24) never applied
     * and every card blocked its own IO thread unbounded. This
     * permit is taken (suspending) before the blocking fetch, so at
     * most 12 posters are on the wire / blocking threads at once;
     * the rest wait without holding a thread. */
    private val fetchSemaphore = Semaphore(12)

    /** (cache audit) The disk Cache behind [client], kept so
     * [clearDiskCache] can evict it properly instead of the folder
     * being deleted under the live client. */
    @Volatile
    private var diskCache: Cache? = null

    /** (cache audit) Settings Clear cache: evict every poster from
     * disk + memory. evictAll() keeps the journal/directory valid
     * for the live client; the old cacheClear deleted the
     * compose-posters folder recursively under this still-open
     * Cache, corrupting its journal until process restart. */
    fun clearDiskCache() {
        clearMemCache()
        try {
            diskCache?.evictAll()
        } catch (t: Throwable) {
        }
    }

    /** In-memory entry: bitmap + its native allocation size (bytes). */
    private data class CachedBitmap(val image: ImageBitmap, val bytes: Long)

    /** D9: access-order LRU, bounded by BYTES (not count). Guarded by its own monitor. */
    private val memCache = LinkedHashMap<String, CachedBitmap>(128, 0.75f, true)
    private var memBytes = 0L // guarded by memCache's monitor

    /** D14: in-flight fetches, so N identical URLs share one network call. */
    // (v2.1.28 Fix 3) Handler: a poster fetch Error (OOM in decode)
    // must never kill the process.
    private val fetchScope = CoroutineScope(
        Dispatchers.IO + SupervisorJob() +
            kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> },
    )
    private val inFlight = mutableMapOf<String, Deferred<ImageBitmap?>>()

    @Volatile
    private var trimHookRegistered = false

    private fun memPut(url: String, image: ImageBitmap) {
        val bytes = image.asAndroidBitmap().allocationByteCount.toLong()
        synchronized(memCache) {
            val old = memCache.put(url, CachedBitmap(image, bytes))
            memBytes += bytes - (old?.bytes ?: 0L)
            while (memBytes > MAX_MEM_BYTES && memCache.isNotEmpty()) {
                val eldest = memCache.entries.iterator().next()
                memBytes -= eldest.value.bytes
                memCache.remove(eldest.key)
            }
        }
    }

    private fun clearMemCache() {
        synchronized(memCache) { memCache.clear(); memBytes = 0L }
    }

    /** D9: evict the in-memory cache under memory pressure. */
    private fun ensureTrimHook(appContext: Context) {
        if (trimHookRegistered) return
        synchronized(this) {
            if (trimHookRegistered) return
            appContext.registerComponentCallbacks(object : ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) {
                    if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) clearMemCache()
                }
                override fun onConfigurationChanged(newConfig: Configuration) {}
                override fun onLowMemory() = clearMemCache()
            })
            trimHookRegistered = true
        }
    }

    /** (v2.1.43) DoH first, system fallback — same shape as the
     * provider stack's FallbackDns (home-ui cannot import the
     * vendored engine). Poster CDNs that the WiFi/ISP DNS blocks or
     * mis-resolves loaded on mobile data but never on WiFi.
     * Answers are cached per host for 5 minutes: without this,
     * every poster on a rail paid a fresh DoH round-trip (OkHttp
     * itself keeps no DNS cache). A connect failure evicts the
     * host (see [evict]) so a bad answer is not reused. */
    private class PosterFallbackDns(private val primary: Dns) : Dns {
        private val cache = ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()

        override fun lookup(hostname: String): List<InetAddress> {
            val now = System.currentTimeMillis()
            cache[hostname]?.let { (ips, ts) ->
                if (now - ts < DNS_CACHE_MS) return ips
            }
            val ips = try {
                primary.lookup(hostname).ifEmpty { throw UnknownHostException(hostname) }
            } catch (e: Exception) {
                Dns.SYSTEM.lookup(hostname)
            }
            if (ips.isNotEmpty()) cache[hostname] = ips to now
            return ips
        }

        fun evict(hostname: String) {
            cache.remove(hostname)
        }

        private companion object {
            const val DNS_CACHE_MS = 5L * 60L * 1000L
        }
    }

    private fun clientFor(context: Context): OkHttpClient {
        return client ?: synchronized(this) {
            client ?: OkHttpClient.Builder()
                .apply {
                    // (v2.1.43) NOTE: the Secure DNS setting itself is
                    // not readable from home-ui (it lives in :app's
                    // prefs store behind EngineApp, which home-ui
                    // cannot import), so posters stay DoH-first
                    // (Cloudflare) with a fast system fallback
                    // whatever the setting says. The bootstrap
                    // client gets hard 3 s timeouts: it used to
                    // inherit OkHttp's ~10 s defaults with no call
                    // timeout, so one dead DoH endpoint stalled
                    // every poster lookup for ~10 s before the
                    // system fallback even ran.
                    val bootstrap = OkHttpClient.Builder()
                        .connectTimeout(3, TimeUnit.SECONDS)
                        .readTimeout(3, TimeUnit.SECONDS)
                        .writeTimeout(3, TimeUnit.SECONDS)
                        .callTimeout(3, TimeUnit.SECONDS)
                        .build()
                    dns(
                        PosterFallbackDns(
                            DnsOverHttps.Builder()
                                .client(bootstrap)
                                .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
                                .bootstrapDnsHosts(
                                    listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001")
                                        .map { InetAddress.getByName(it) },
                                )
                                .build(),
                        ).also { posterDns = it },
                    )
                }
                .cache(
                    Cache(File(context.cacheDir, "compose-posters"), 100L * 1024L * 1024L)
                        .also { diskCache = it },
                )
                // (v2.1.38 perf) OkHttp defaults allow only 5 requests
                // per host — a rail of posters from one CDN queued
                // 5-at-a-time (owner: photos load slowly). Posters are
                // small; allow real parallelism + a warm pool.
                .dispatcher(Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 24
                })
                .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
                // (v2.1.38 perf) Many poster CDNs send no-cache/no-store,
                // forcing a network revalidate for every poster on
                // every visit. Poster URLs are effectively immutable:
                // cache successful image responses for 7 days.
                // (v2.1.43) ONLY real decodable image types: any-200
                // force-caching also pinned HTML challenge/error
                // pages and AVIF/SVG (BitmapFactory cannot decode
                // them) for 7 days — a poisoned entry that could
                // never heal. Non-image 200s keep the server's own
                // cache headers (usually no-store).
                .addNetworkInterceptor { chain ->
                    val resp = chain.proceed(chain.request())
                    val type = resp.header("Content-Type")
                        ?.substringBefore(';')?.trim()?.lowercase()
                    val cacheableImage = type != null &&
                        type.startsWith("image/") &&
                        type != "image/avif" && type != "image/svg+xml"
                    if (resp.isSuccessful && cacheableImage) {
                        resp.newBuilder()
                            .header("Cache-Control", "public, max-age=604800, immutable")
                            .removeHeader("Pragma")
                            .build()
                    } else resp
                }
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .build()
                .also { client = it }
        }
    }

    /** (v2.1.28 Fix 3) Synchronous memory-cache peek so a known
     * poster paints on the FIRST frame (scroll-back, tab return)
     * instead of flashing the grey placeholder through an async
     * round-trip every time the card re-enters composition. */
    private fun cacheKey(url: String, maxPx: Int): String = "$url@$maxPx"

    fun peek(url: String, maxPx: Int = CARD_MAX_PX): ImageBitmap? {
        val u = normalizeUrl(url) ?: return null
        return synchronized(memCache) { memCache[cacheKey(u, maxPx)]?.image }
    }

    /** (v2.1.38 perf) Warm memory+disk cache for upcoming posters
     * (hero + first rails) before their cards compose, so scrolling
     * paints instantly. Deduped by load(); bounded by caller. */
    fun prefetch(
        context: Context,
        entries: List<Pair<String, Map<String, String>>>,
        maxPx: Int = CARD_MAX_PX,
    ) {
        val appContext = context.applicationContext
        for ((u, headers) in entries) {
            if (peek(u, maxPx) != null) continue
            // (v2.1.42 perf) Headers ride along: a headerless
            // prefetch of a hotlink-protected poster 403'd, wasted
            // the slot, and (via in-flight dedupe) could poison the
            // real card load that carried the Referer.
            fetchScope.async { load(appContext, u, maxPx, headers) }
        }
    }

    /** (v2.1.34) Protocol-relative poster URLs become https;
     * anything non-absolute is unfetchable here (the engine now
     * resolves relative posters against the provider mainUrl).
     * (v2.1.43) http:// upgrades to https:// BEFORE the fetch:
     * cleartext is blocked, so the old flow threw on the http
     * attempt and never reached its https retry (that retry only
     * ran on a non-success RESPONSE). https-only — no cleartext
     * fallback exists to attempt. */
    private fun normalizeUrl(url: String): String? {
        val u = url.trim()
        if (u.isBlank() || u == "null") return null
        if (u.startsWith("//")) return "https:$u"
        if (u.startsWith("http://")) return "https://" + u.removePrefix("http://")
        if (u.startsWith("https://") || u.startsWith("data:")) return u
        return null
    }

    /** Returns the bitmap for [url], or null on any failure.
     * D8: [CancellationException] is rethrown (a cancelled load must not swallow cancellation).
     * D14: concurrent loads of the same URL share one fetch. */
    suspend fun load(
        context: Context,
        url: String,
        maxPx: Int = CARD_MAX_PX,
        headers: Map<String, String> = emptyMap(),
    ): ImageBitmap? {
        val url = normalizeUrl(url) ?: return null
        ensureTrimHook(context.applicationContext)
        val key = cacheKey(url, maxPx)
        synchronized(memCache) { memCache[key]?.image }?.let { return it }
        // (v2.1.42 perf) In-flight dedupe must not merge a
        // headerless fetch with a headered one (hotlink CDNs answer
        // them differently); the memory key stays URL+size.
        val flightKey = key + "|" + headers.entries
            .sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }.hashCode()
        val deferred: Deferred<ImageBitmap?>
        synchronized(inFlight) {
            val existing = inFlight[flightKey]
            if (existing != null) {
                deferred = existing
            } else {
                deferred = fetchScope.async { doFetch(context.applicationContext, url, maxPx, headers) }
                inFlight[flightKey] = deferred
            }
        }
        return try {
            deferred.await()
        } finally {
            synchronized(inFlight) { if (inFlight[flightKey] === deferred) inFlight.remove(flightKey) }
        }
    }

    /** One fetch: disk cache → 8 MB bound → downsampled decode → memory cache. */
    private suspend fun doFetch(appContext: Context, url: String, maxPx: Int, headers: Map<String, String>): ImageBitmap? {
        return try {
            // (v2.1.42 perf) data: posters decode locally — OkHttp
            // cannot fetch them, so they always failed (plus a
            // pointless retry) before. No network, no permit.
            if (url.startsWith("data:")) {
                return withContext(Dispatchers.IO) {
                    val comma = url.indexOf(',')
                    if (comma < 0) return@withContext null
                    val bytes = Base64.decode(url.substring(comma + 1), Base64.DEFAULT)
                    val image = decodeDownsampled(bytes, maxPx) ?: return@withContext null
                    memPut(cacheKey(url, maxPx), image)
                    image
                }
            }
            // (v2.1.43) Permit first (suspending, holds no thread),
            // then the blocking execute() on IO — at most 12 poster
            // fetches block threads / use the wire at once.
            fetchSemaphore.withPermit {
                withContext(Dispatchers.IO) { fetchNetwork(appContext, url, maxPx, headers) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // (v2.1.28 Fix 3) Includes decode OOM (an Error): a poster
            // must never crash the app — placeholder instead.
            null
        }
    }

    /** Blocking network fetch (call on IO, under [fetchSemaphore]).
     * [url] is already normalized (https). */
    private fun fetchNetwork(
        appContext: Context,
        url: String,
        maxPx: Int,
        headers: Map<String, String>,
    ): ImageBitmap? {
        // (v2.1.34) Browser UA + Accept + provider poster headers
        // (Referer): hotlink-protected poster CDNs 403'd the bare
        // OkHttp request.
        fun buildRequest(forceNetwork: Boolean): Request {
            val b = Request.Builder().url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36",
                )
                // (v2.1.43) Explicit decodable types only — no
                // image/* tail: it let CDNs serve AVIF/SVG, which
                // BitmapFactory cannot decode (grey forever).
                .header("Accept", "image/webp,image/jpeg,image/png,image/gif")
            if (forceNetwork) b.cacheControl(CacheControl.FORCE_NETWORK)
            for ((k, v) in headers) {
                if (k.isBlank() || v.isBlank()) continue
                // (v2.1.43) Never let provider headers break the
                // transport: Accept-Encoding disables OkHttp's
                // transparent gzip decompression, Host/Content-Length
                // corrupt routing/framing, Accept re-opens AVIF/SVG.
                when (k.trim().lowercase()) {
                    "accept-encoding", "host", "content-length", "accept" -> continue
                }
                try { b.header(k, v) } catch (e: IllegalArgumentException) { }
            }
            return b.build()
        }

        // One attempt, plus (v2.1.43) a single FORCE_NETWORK retry
        // when the undecodable bytes came from the disk cache — a
        // poisoned entry (HTML/AVIF pinned by the old any-200
        // force-cache) must heal instead of failing for 7 days.
        var forceNetwork = false
        while (true) {
            val resp = executeWithDnsFallback(appContext, buildRequest(forceNetwork))
            var retryFromNetwork = false
            var evictAfterClose = false
            val image = resp.use { resp ->
                if (!resp.isSuccessful) return@use null
                val fromCache = resp.cacheResponse != null
                val body = resp.body ?: return@use null
                // Bound the read: a poster larger than 8 MB is skipped.
                val bytes: ByteArray? = body.byteStream().use { stream ->
                    val buf = ByteArrayOutputStreamCapped(MAX_POSTER_BYTES)
                    val tmp = ByteArray(8192)
                    while (true) {
                        val n = stream.read(tmp)
                        if (n < 0) break
                        if (!buf.writeCapped(tmp, 0, n)) return@use null
                    }
                    buf.toByteArray()
                }
                if (bytes == null) return@use null
                val decoded = decodeDownsampled(bytes, maxPx)
                if (decoded == null) {
                    // Undecodable bytes must not stay cached. Evict
                    // whatever is on disk for this URL after the
                    // response closes (OkHttp will not remove an
                    // entry whose cache editor is still open, i.e.
                    // the one this very response is writing); retry
                    // from network once only when the bad bytes came
                    // from cache — fresh undecodable bytes would
                    // just repeat.
                    evictAfterClose = true
                    retryFromNetwork = fromCache && !forceNetwork
                }
                decoded
            }
            if (evictAfterClose) evictDiskEntry(url)
            if (image != null) {
                memPut(cacheKey(url, maxPx), image)
                return image
            }
            if (!retryFromNetwork) return null
            forceNetwork = true
        }
    }

    /** execute() with one system-DNS retry: if the DoH answer leads
     * to a connect failure before any response (unknown host /
     * connect refused-or-timeout / socket timeout), evict that
     * host's cached DNS answer and retry once on a client clone
     * using the system resolver (same disk cache/pool). */
    private fun executeWithDnsFallback(appContext: Context, request: Request): okhttp3.Response {
        val primary = clientFor(appContext)
        return try {
            primary.newCall(request).execute()
        } catch (e: Exception) {
            if (e !is UnknownHostException && e !is ConnectException &&
                e !is SocketTimeoutException
            ) throw e
            posterDns?.evict(request.url.host)
            val fallback = systemDnsClient ?: synchronized(this) {
                systemDnsClient ?: primary.newBuilder().dns(Dns.SYSTEM).build()
                    .also { systemDnsClient = it }
            }
            fallback.newCall(request).execute()
        }
    }

    /** Remove one URL from the disk cache (OkHttp's Cache.urls()
     * iterator supports remove()). Best-effort. */
    private fun evictDiskEntry(url: String) {
        try {
            val it = diskCache?.urls() ?: return
            while (it.hasNext()) {
                if (it.next() == url) it.remove()
            }
        } catch (t: Throwable) {
        }
    }

    /** D9 + (v2.1.29 P5): two-pass decode — downsample so the long
     * edge is at most [maxPx] (512 cards / 1200 hero+details). */
    private fun decodeDownsampled(bytes: ByteArray, maxPx: Int): ImageBitmap? {
        val cap = maxPx.coerceIn(64, MAX_DIMENSION_PX)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (maxOf(w, h) / sample > cap) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return bitmap.asImageBitmap()
    }

    /** L13: decodes a `data:image/...;base64,...` URL (avatar photo, <=20 KB)
     * to a small bitmap (max 256 px), or null on any failure. Synchronous —
     * call off the main thread. */
    fun decodeDataUrlImage(dataUrl: String): ImageBitmap? {
        return try {
            val comma = dataUrl.indexOf(',')
            if (!dataUrl.startsWith("data:image/") || comma < 0) return null
            val bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null
            var sample = 1
            while (maxOf(w, h) / sample > 256) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
        } catch (t: Throwable) {
            null
        }
    }

    /** Byte sink that refuses to grow past [cap] (returns false on overflow). */
    private class ByteArrayOutputStreamCapped(private val cap: Long) {
        private val out = java.io.ByteArrayOutputStream()
        fun writeCapped(b: ByteArray, off: Int, len: Int): Boolean {
            if (out.size().toLong() + len > cap) return false
            out.write(b, off, len)
            return true
        }
        fun toByteArray(): ByteArray = out.toByteArray()
    }
}

/**
 * Loads [url] and draws it with [contentScale]; while loading (or on
 * failure / blank URL) draws the solid #19191D placeholder (v2.1.29
 * P5/C11 — was the off-token #1D2029) so rails never show a broken
 * image. First load crossfades 150 ms; a memory-cache peek paints
 * instantly with no fade (v2.1.28 behaviour kept). [targetMaxPx] is
 * the decode cap: 512 for cards, 1200 for hero/details.
 */
@Composable
fun PosterImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    targetMaxPx: Int = PosterLoader.CARD_MAX_PX,
    // (v2.1.23 Fix 8) Optional failure report: invoked once when the
    // final load attempt (after the one retry) returns null, so a
    // caller can fall back (e.g. CastFigure's initials tile).
    // Default null — every existing caller is unaffected.
    onError: (() -> Unit)? = null,
    headers: Map<String, String> = emptyMap(),
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // (v2.1.43) Headers are part of the load identity: a card that
    // first composed headerless (403 on a hotlink CDN) must reload
    // when the real posterHeaders arrive, not stay grey.
    val headersKey = headers.hashCode()
    var bitmap by remember(url, targetMaxPx) { mutableStateOf(PosterLoader.peek(url, targetMaxPx)) }
    // D10: one retry after ~0.7 s (transient network/CDN hiccup;
    // the old 3 s wait left a grey card long after the CDN healed).
    var retryTick by remember(url, headersKey) { mutableStateOf(0) }
    LaunchedEffect(url, retryTick, headersKey) {
        // (v2.1.28 Fix 3) No bitmap=null reset: a cached poster stays
        // painted while the (re)load runs — no placeholder flicker.
        if (bitmap != null && retryTick == 0) return@LaunchedEffect
        if (url.isNotBlank()) {
            val loaded = PosterLoader.load(context, url, targetMaxPx, headers)
            if (loaded == null && retryTick < 2) {
                delay(700L * (retryTick + 1))
                retryTick += 1
            } else {
                bitmap = loaded
                // (v2.1.23 Fix 8) Report the final failure (after the
                // one retry) so callers can fall back — e.g. CastFigure
                // shows the initials tile instead of the grey box.
                if (loaded == null) onError?.invoke()
            }
        }
    }
    val current = bitmap
    val imageAlpha by animateFloatAsState(
        targetValue = if (current != null) 1f else 0f,
        animationSpec = tween(180, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
        label = "posterFade",
    )
    // (TEST fix, owner screenshot) A missing/failed poster was a
    // blank pale glass rectangle. Fallback is now an OPAQUE themed
    // gradient with the title initial + play glyph, so a rail card
    // never looks empty/broken while loading or on failure.
    val theme = GlassThemes.current
    val placeholder = remember(theme.id) {
        Brush.linearGradient(
            listOf(theme.bg3, theme.bg1, theme.bg2),
            start = androidx.compose.ui.geometry.Offset.Zero,
            end = androidx.compose.ui.geometry.Offset.Infinite,
        )
    }
    Box(modifier = modifier.background(placeholder)) {
        if (current == null) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = contentDescription?.trim()?.firstOrNull()?.uppercase() ?: "Z",
                    color = if (theme.dark) Color.White else theme.ink,
                    fontSize = 34.sp, fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    text = "\u25B6",
                    color = theme.accent1,
                    fontSize = 16.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
        if (current != null) {
            Image(
                bitmap = current,
                contentDescription = contentDescription,
                // (v2.1.38 perf) Fade in the draw phase: reading the
                // animated alpha in graphicsLayer avoids recomposing
                // every poster card on every animation frame.
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = imageAlpha },
                contentScale = contentScale,
            )
        }
    }
}
