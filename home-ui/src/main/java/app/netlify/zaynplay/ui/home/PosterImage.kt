package app.netlify.zaynplay.ui.home

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import okhttp3.Call
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.IOException
import java.net.ConnectException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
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
/** (v2.1.75) Poster headers with a real Referer fallback:
 * hotlink-protected poster CDNs 403 a bare request, and many
 * providers supply no posterHeaders at all — the provider's own
 * site (mainUrl, the page that linked the poster) is the real
 * referer those CDNs expect. A provider-supplied Referer always
 * wins; nothing is invented when mainUrl is unknown. */
fun HomeItem.effectivePosterHeaders(): Map<String, String> =
    if (posterHeaders.keys.any { it.equals("Referer", ignoreCase = true) } ||
        !mainUrl.startsWith("http")
    ) {
        posterHeaders
    } else {
        posterHeaders + ("Referer" to mainUrl)
    }

/**
 * (v2.4.9) fastest-family smart ordering, local copy for posters
 * (home-ui cannot import the engine's FastestFamily): whichever of
 * IPv6/IPv4 connects faster for a host goes first, interleaved
 * one-by-one so a dead first family costs at most one connect
 * timeout. IPv6 is the tie-break preference; IPv4 leads only when
 * proven >25% faster, when IPv6 failed recently for this host,
 * when the device has no global IPv6, or during a global IPv6
 * outage (>=3 distinct hosts failing in 5 min while IPv4 succeeds),
 * which ages out by itself so IPv6 is reprobed automatically.
 * This replaces the v2.4.4 all-AAAA-first order that made poster
 * loading slower on slow/dead IPv6 routes.
 */
private object PosterFastestFamily {
    private const val FAILURE_MEMORY_MS = 10L * 60L * 1000L
    private const val GLOBAL_WINDOW_MS = 5L * 60L * 1000L
    private const val GLOBAL_V6_FAILURE_HOSTS = 3
    private const val EMA_ALPHA = 0.3
    private const val MAX_TRACKED_HOSTS = 1024

    private class HostRecord {
        @Volatile var emaV4Ms: Double? = null
        @Volatile var emaV6Ms: Double? = null
        @Volatile var lastFailureV4AtMs: Long = 0L
        @Volatile var lastFailureV6AtMs: Long = 0L
        @Volatile var lastSeenAtMs: Long = 0L
    }

    private val hosts = ConcurrentHashMap<String, HostRecord>()
    private val recentV6FailureHosts = ConcurrentHashMap<String, Long>()

    @Volatile
    private var lastV4SuccessAtMs: Long = 0L

    fun recordSuccess(host: String, isV6: Boolean, connectMs: Long) {
        try {
            val now = System.currentTimeMillis()
            val record = hosts.getOrPut(host) { HostRecord() }
            synchronized(record) {
                val sample = connectMs.coerceAtLeast(1L).toDouble()
                if (isV6) {
                    record.emaV6Ms = record.emaV6Ms?.let { it + EMA_ALPHA * (sample - it) } ?: sample
                } else {
                    record.emaV4Ms = record.emaV4Ms?.let { it + EMA_ALPHA * (sample - it) } ?: sample
                }
                record.lastSeenAtMs = now
            }
            if (isV6) recentV6FailureHosts.remove(host) else lastV4SuccessAtMs = now
            trimIfNeeded(now)
        } catch (t: Throwable) {
            // Learning must never break a poster load.
        }
    }

    fun recordFailure(host: String, isV6: Boolean) {
        try {
            val now = System.currentTimeMillis()
            val record = hosts.getOrPut(host) { HostRecord() }
            synchronized(record) {
                if (isV6) record.lastFailureV6AtMs = now else record.lastFailureV4AtMs = now
                record.lastSeenAtMs = now
            }
            if (isV6) recentV6FailureHosts[host] = now
            trimIfNeeded(now)
        } catch (t: Throwable) {
            // Learning must never break a poster load.
        }
    }

    /** True = try IPv6 first for [host]; false = IPv4 first. */
    fun preferV6First(host: String, deviceHasV6: Boolean): Boolean {
        if (!deviceHasV6) return false
        val now = System.currentTimeMillis()
        val record = hosts[host]
        if (record != null) {
            val v6FailedRecently = record.lastFailureV6AtMs != 0L &&
                now - record.lastFailureV6AtMs < FAILURE_MEMORY_MS
            val v4FailedRecently = record.lastFailureV4AtMs != 0L &&
                now - record.lastFailureV4AtMs < FAILURE_MEMORY_MS
            if (v6FailedRecently && !v4FailedRecently) return false
            if (v4FailedRecently && !v6FailedRecently) return true
            val emaV4 = record.emaV4Ms
            val emaV6 = record.emaV6Ms
            if (emaV4 != null && emaV6 != null) {
                // Faster first; IPv4 needs >25% to take the lead,
                // near-equal keeps IPv6 first (owner tie-break).
                return emaV4 >= emaV6 * 0.75
            }
            // Only one family measured (e.g. IPv4 known fast,
            // IPv6 unknown): still probe IPv6 first once —
            // interleaving bounds the cost to one connect timeout.
        }
        // Global demotion until the failures age out (reprobe).
        if (lastV4SuccessAtMs != 0L && now - lastV4SuccessAtMs < GLOBAL_WINDOW_MS) {
            var recentFailures = 0
            for ((failedHost, atMs) in recentV6FailureHosts) {
                if (now - atMs < GLOBAL_WINDOW_MS) {
                    recentFailures++
                } else {
                    recentV6FailureHosts.remove(failedHost, atMs)
                }
            }
            if (recentFailures >= GLOBAL_V6_FAILURE_HOSTS) return false
        }
        return true
    }

    private fun trimIfNeeded(now: Long) {
        if (hosts.size <= MAX_TRACKED_HOSTS) return
        for ((host, record) in hosts) {
            if (now - record.lastSeenAtMs >= FAILURE_MEMORY_MS) hosts.remove(host, record)
        }
    }
}

/** Alternates [first] and [second] one-by-one, keeping each list's order. */
private fun <T> interleavePosterFamilies(first: List<T>, second: List<T>): List<T> {
    val out = ArrayList<T>(first.size + second.size)
    var i = 0
    while (i < first.size || i < second.size) {
        if (i < first.size) out.add(first[i])
        if (i < second.size) out.add(second[i])
        i++
    }
    return out
}

/** (v2.4.9) Feeds poster connect outcomes into [PosterFastestFamily]. Never throws. */
private class PosterFastestFamilyEventListener : EventListener() {
    @Volatile
    private var connectStartNanos: Long = 0L

    @Volatile
    private var connectHost: String? = null

    @Volatile
    private var connectIsV6: Boolean = false

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        try {
            // With a proxy the address is the proxy's, not the origin's.
            if (proxy.type() != Proxy.Type.DIRECT) {
                connectHost = null
                return
            }
            connectStartNanos = System.nanoTime()
            connectHost = call.request().url.host
            connectIsV6 = inetSocketAddress.address is Inet6Address
        } catch (t: Throwable) {
            connectHost = null
        }
    }

    override fun connectEnd(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?,
    ) {
        try {
            val host = connectHost ?: return
            val elapsedMs = (System.nanoTime() - connectStartNanos) / 1_000_000L
            PosterFastestFamily.recordSuccess(host, connectIsV6, elapsedMs)
        } catch (t: Throwable) {
            // Never break a poster load for bookkeeping.
        } finally {
            connectHost = null
        }
    }

    override fun connectFailed(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?,
        ioe: IOException,
    ) {
        try {
            val host = connectHost ?: return
            PosterFastestFamily.recordFailure(host, connectIsV6)
        } catch (t: Throwable) {
            // Never break a poster load for bookkeeping.
        } finally {
            connectHost = null
        }
    }

    companion object Factory : EventListener.Factory {
        override fun create(call: Call): EventListener = PosterFastestFamilyEventListener()
    }
}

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

    /** (v2.1.80) Provider icons are tiny and sit above the fold:
     * they must never queue behind a rail of posters on the shared
     * 12-permit lane (icons arrived seconds after Home painted).
     * Their own small lane keeps them instant without unbounded
     * parallelism. */
    private val iconSemaphore = Semaphore(16)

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
            val resolved = try {
                primary.lookup(hostname).ifEmpty { throw UnknownHostException(hostname) }
            } catch (e: Exception) {
                Dns.SYSTEM.lookup(hostname)
            }
            // (v2.4.9) fastest-family smart ordering — same rule
            // as the engine's Ipv6PreferredDns (home-ui cannot
            // import it): fastest proven family first, families
            // interleaved so a dead first family costs at most one
            // connect timeout; IPv6 preferred when equal/unknown.
            // The ordered answer is cached 5 min below, so a newly
            // learned preference can lag at most that long for a
            // host already cached (acceptable; evict() on connect
            // failure clears it sooner).
            val ips = if (resolved.size > 1) {
                val (v6, rest) = resolved.partition { it is Inet6Address }
                when {
                    v6.isEmpty() || rest.isEmpty() -> resolved
                    PosterFastestFamily.preferV6First(hostname, deviceHasGlobalIpv6()) ->
                        interleavePosterFamilies(v6, rest)
                    else -> interleavePosterFamilies(rest, v6)
                }
            } else {
                resolved
            }
            if (ips.isNotEmpty()) cache[hostname] = ips to now
            return ips
        }

        fun evict(hostname: String) {
            cache.remove(hostname)
        }

        private companion object {
            const val DNS_CACHE_MS = 5L * 60L * 1000L

            @Volatile
            private var ipv6CheckedAtMs: Long = 0L

            @Volatile
            private var ipv6Cached: Boolean = false

            fun deviceHasGlobalIpv6(): Boolean {
                val now = System.currentTimeMillis()
                if (now - ipv6CheckedAtMs < 30_000L) return ipv6Cached
                val found = try {
                    val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
                    var has = false
                    while (!has && interfaces.hasMoreElements()) {
                        val iface = interfaces.nextElement()
                        if (!iface.isUp || iface.isLoopback) continue
                        val addrs = iface.inetAddresses
                        while (addrs.hasMoreElements()) {
                            val addr = addrs.nextElement()
                            if (addr is java.net.Inet6Address &&
                                !addr.isLinkLocalAddress &&
                                !addr.isLoopbackAddress &&
                                !addr.isAnyLocalAddress
                            ) {
                                has = true
                                break
                            }
                        }
                    }
                    has
                } catch (e: Exception) {
                    false
                }
                ipv6Cached = found
                ipv6CheckedAtMs = now
                return found
            }
        }
    }

    private fun clientFor(context: Context): OkHttpClient {
        return client ?: synchronized(this) {
            client ?: OkHttpClient.Builder()
                // (v2.4.9) fastest-family learning for poster hosts;
                // the bootstrap DoH client inside apply{} is NOT
                // wired (its connects are to the DoH endpoint).
                .eventListenerFactory(PosterFastestFamilyEventListener.Factory)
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
                    Cache(File(context.cacheDir, "compose-posters"), 40L * 1024L * 1024L) // (v2.1.90) small cache: was 100 MB
                        .also {
                            diskCache = it
                            // One-time trim of an over-cap old cache.
                            try { if (it.size() > it.maxSize()) it.evictAll() } catch (e: Exception) { }
                        },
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
        return synchronized(memCache) {
            // (v2.2.3) Reuse a larger cached decode for a smaller
            // request (hero 1200 -> card 512, card -> icon): the
            // size-keyed cache used to re-fetch/re-decode the
            // same URL at every size. Smallest sufficient wins;
            // a smaller decode is never upscaled for a bigger ask.
            memCache[cacheKey(u, maxPx)]?.image ?: memCache.entries
                .mapNotNull { (k, v) ->
                    val at = k.lastIndexOf('@')
                    if (at <= 0 || k.substring(0, at) != u) null
                    else k.substring(at + 1).toIntOrNull()
                        ?.takeIf { it > maxPx }?.let { it to v.image }
                }
                .minByOrNull { it.first }?.second
        }
    }

    /** (v2.1.67 owner order, v2.1.69 search fixes) Provider
     * icon by ONLINE SEARCH for every provider: search the
     * provider name online (DuckDuckGo first — live-tested
     * 2026-12-17: Google's HTML search page returns no result
     * links to this client at all, so Google is only the last
     * resort), find the provider's official site in the results
     * and return that site's real original icon URL (Google
     * favicon service). The icon is never taken from inside the
     * provider (no manifest iconUrl, no provider mainUrl
     * favicon). Automatic at runtime for any provider added
     * later. A host is trusted only when it is not a
     * search/social/store/icon-aggregator host AND really
     * matches the provider name (scored, best match wins) — so
     * a provider gets ITS icon, never a wrong/fake one; nothing
     * trustworthy = null and the caller shows the letter tile.
     * Positive results cache 30 days and a genuine "searched,
     * nothing trustworthy" 3 days on disk, but a BLOCKED or
     * failed search (DuckDuckGo answers HTTP 202 under load)
     * is never negative-cached to disk — it retries once with
     * backoff and otherwise only pauses a few minutes in
     * memory, so a transient block cannot hide a provider's
     * icon for days. Concurrent lookups for the same provider
     * share one search, at most 2 searches at once (3 parallel
     * searches tripped DuckDuckGo's rate limit on device). */
    private val iconSearchCache = ConcurrentHashMap<String, Pair<String, Long>>()
    private val iconSearchInFlight = ConcurrentHashMap<String, Deferred<String?>>()
    private val iconSearchBlockedUntil = ConcurrentHashMap<String, Long>()
    private val iconSearchSemaphore = Semaphore(2)
    @Volatile private var iconCacheLoaded = false

    private fun iconCacheFile(appContext: Context) =
        // v2: v2.1.67/68 negative-cached blocked searches for
        // 3 days; that file is abandoned so those providers
        // search again immediately on this build.
        File(appContext.cacheDir, "provider-icon-search-v2.tsv")

    private fun loadIconCache(appContext: Context) {
        if (iconCacheLoaded) return
        synchronized(iconSearchCache) {
            if (iconCacheLoaded) return
            iconCacheLoaded = true
            try {
                val f = iconCacheFile(appContext)
                if (f.isFile) {
                    for (line in f.readLines()) {
                        val parts = line.split("\t")
                        if (parts.size == 3) {
                            val ts = parts[2].toLongOrNull() ?: continue
                            iconSearchCache[parts[0]] = parts[1] to ts
                        }
                    }
                }
            } catch (t: Throwable) { }
        }
    }

    private fun saveIconCache(appContext: Context) {
        try {
            val text = iconSearchCache.entries.joinToString("\n") {
                "${it.key}\t${it.value.first}\t${it.value.second}"
            }
            iconCacheFile(appContext).writeText(text)
        } catch (t: Throwable) { }
    }

    /** url = found icon; answered = a search engine really
     * answered (so "nothing found" is genuine, not a block). */
    private class IconSearchOutcome(val url: String?, val answered: Boolean)

    suspend fun searchProviderIconUrl(
        context: Context,
        providerName: String,
        pluginName: String = "",
    ): String? {
        val name = providerName.trim()
        if (name.length < 2) return null
        val appContext = context.applicationContext
        val key = name.lowercase()
        // (v2.1.80) First call used to read the cache file on the
        // caller's thread — the main thread, from composition.
        if (!iconCacheLoaded) withContext(Dispatchers.IO) { loadIconCache(appContext) }
        iconSearchCache[key]?.let { (url, ts) ->
            val maxAge = if (url.isBlank()) 3L * 24 * 3600_000 else 30L * 24 * 3600_000
            if (System.currentTimeMillis() - ts < maxAge) return url.ifBlank { null }
        }
        // A recent block/network failure pauses re-search for a
        // few minutes in memory only — never days on disk.
        if ((iconSearchBlockedUntil[key] ?: 0L) > System.currentTimeMillis()) {
            return null
        }
        val deferred = synchronized(iconSearchInFlight) {
            iconSearchInFlight[key] ?: fetchScope.async {
                iconSearchSemaphore.withPermit {
                    val outcome = try {
                        val first = searchIconOnline(appContext, name)
                        if (first.url != null) first else {
                            val alt = pluginName.trim().takeIf {
                                it.length >= 2 && !it.equals(name, ignoreCase = true)
                            }?.let { searchIconOnline(appContext, it) }
                            when {
                                alt?.url != null -> alt
                                alt != null -> IconSearchOutcome(
                                    null, first.answered || alt.answered,
                                )
                                else -> first
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        IconSearchOutcome(null, answered = false)
                    }
                    if (outcome.url != null || outcome.answered) {
                        iconSearchCache[key] =
                            (outcome.url ?: "") to System.currentTimeMillis()
                        saveIconCache(appContext)
                        iconSearchBlockedUntil.remove(key)
                    } else {
                        iconSearchBlockedUntil[key] =
                            System.currentTimeMillis() + 5 * 60_000L
                    }
                    outcome.url
                }
            }.also { iconSearchInFlight[key] = it }
        }
        return try {
            deferred.await()
        } finally {
            synchronized(iconSearchInFlight) {
                if (iconSearchInFlight[key] === deferred) iconSearchInFlight.remove(key)
            }
        }
    }

    /** One provider name: "<name> icon" search first (owner
     * order), "<name> official website" if that found no
     * trustworthy official host (live test: "icon" queries
     * mostly return icon-aggregator sites, the official-site
     * query is the one that returns the provider's own host).
     * DuckDuckGo first, Google last (its HTML page returns no
     * result links to this client). */
    private suspend fun searchIconOnline(
        appContext: Context,
        name: String,
    ): IconSearchOutcome {
        var answered = false
        for (queryText in listOf("$name icon", "$name official website")) {
            val query = java.net.URLEncoder.encode(queryText, "UTF-8")
            for (searchUrl in listOf(
                "https://html.duckduckgo.com/html/?q=$query",
                "https://lite.duckduckgo.com/lite/?q=$query",
                "https://www.google.com/search?q=$query&hl=en",
            )) {
                val (hosts, ok) = searchResultHosts(appContext, searchUrl)
                if (ok) answered = true
                val host = hosts
                    .map { it to officialHostScore(it, name) }
                    .filter { it.second >= 50 }
                    .maxByOrNull { it.second }?.first
                if (host != null) {
                    return IconSearchOutcome(
                        "https://www.google.com/s2/favicons?domain=$host&sz=256",
                        answered = true,
                    )
                }
                // DuckDuckGo answered with real results: the
                // lite mirror of the same query adds nothing.
                if (ok && searchUrl.contains("duckduckgo")) break
            }
        }
        return IconSearchOutcome(null, answered)
    }

    /** Hosts of result links on a search page, in result order,
     * plus whether the engine really answered. DuckDuckGo
     * rate-limits with HTTP 202 and a block page: retry once
     * after a backoff, then report not-answered so the caller
     * does not negative-cache a transient block. */
    private suspend fun searchResultHosts(
        appContext: Context,
        searchUrl: String,
    ): Pair<List<String>, Boolean> {
        var attempt = 0
        while (true) {
            attempt++
            val request = Request.Builder().url(searchUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36",
                )
                .header("Accept", "text/html")
                .build()
            val (code, html) = try {
                clientFor(appContext).newCall(request).execute().use { resp ->
                    resp.code to (resp.body?.string()?.take(600_000) ?: "")
                }
            } catch (t: Throwable) {
                -1 to ""
            }
            if (code == 202 && attempt == 1) {
                delay(2_500)
                continue
            }
            // 202 is DuckDuckGo's block page, not an answer.
            if (code != 200) return emptyList<String>() to false
            val hosts = linkedSetOf<String>()
            // DuckDuckGo wraps results as
            // //duckduckgo.com/l/?uddg=<encoded target>; Google
            // as /url?q=<target>; both also carry plain hrefs.
            val patterns = listOf(
                Regex("""uddg=([^&"']+)"""),
                Regex("""[?&]q=(https?%3A%2F%2F[^&"']+)"""),
                Regex("href=\"(https?://[^\"]+)\""),
            )
            for (pattern in patterns) {
                for (match in pattern.findAll(html)) {
                    val raw = try {
                        java.net.URLDecoder.decode(match.groupValues[1], "UTF-8")
                    } catch (e: Exception) {
                        match.groupValues[1]
                    }
                    val host = try {
                        java.net.URI(raw).host?.lowercase()?.removePrefix("www.")
                    } catch (e: Exception) {
                        null
                    }
                    if (!host.isNullOrBlank()) hosts += host
                }
                if (hosts.isNotEmpty()) break
            }
            // A 200 page with no result hosts is a consent/block
            // page, not an answer.
            return hosts.toList() to hosts.isNotEmpty()
        }
    }

    /** How strongly a result host matches the provider's own
     * site; 0 = not trusted. Blocked hosts match by domain
     * suffix / whole label only — the old substring check
     * rejected netflix.com because it contains "x.com".
     * The name must really be IN the host: the old reverse
     * check (provider name contains host token) trusted
     * rog.asus.com for Rogmovies. Best score wins, so
     * 4khdhub.in (exact) beats hdhub4u.boo (partial) for
     * "4K HDHUB", and allmovieland.cc beats allmovie.com. */
    private fun officialHostScore(host: String, providerName: String): Int {
        val blockedSuffixes = listOf(
            "x.com", "t.me", "play.google.com", "apps.apple.com",
            "apps.microsoft.com",
        )
        if (blockedSuffixes.any { host == it || host.endsWith(".$it") }) return 0
        val blockedLabels = setOf(
            "google", "duckduckgo", "bing", "yahoo", "wikipedia",
            "wikimedia", "youtube", "facebook", "instagram",
            "twitter", "github", "reddit", "telegram", "amazon",
            "imdb", "justwatch", "flaticon", "icons8",
            "iconfinder", "freepik", "pngwing", "seeklogo",
            "apkpure", "apkcombo", "uptodown", "softonic",
            "fandom", "themoviedb", "thetvdb", "letterboxd",
            "rottentomatoes", "metacritic", "pinterest",
            "shutterstock", "dreamstime", "iconscout", "iconbuddy",
            "brandfetch", "iconarchive", "thenounproject",
            "similarweb", "whois", "archive",
        )
        val labels = host.split('.')
        if (labels.any { it in blockedLabels }) return 0
        val hostToken = labels.firstOrNull()
            ?.filter { it.isLetterOrDigit() } ?: return 0
        if (hostToken.length < 3) return 0
        // Icon-aggregator hosts (starwarsicons.com, icon-icons.com).
        if (hostToken.endsWith("icon") || hostToken.endsWith("icons") ||
            hostToken.endsWith("logo") || hostToken.endsWith("logos")
        ) return 0
        val spaced = providerName.replace(
            Regex("(?<=[a-z0-9])(?=[A-Z])"), " ",
        )
        val tokens = spaced.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 }
        if (tokens.isEmpty()) return 0
        val significant = tokens.filter { it.length >= 3 }
        val joined = tokens.joinToString("")
        val joinedSignificant = significant.joinToString("")
        return when {
            hostToken == joined -> 100
            joined.length >= 4 && hostToken.contains(joined) -> 90
            significant.isNotEmpty() &&
                significant.all { hostToken.contains(it) } -> 70
            // One strong token plus a short suffix/prefix only
            // (castleapp for Castle TV); a bare fragment of the
            // name (rog for Rogmovies) never qualifies.
            significant.maxByOrNull { it.length }?.let { longest ->
                longest.length >= 6 && hostToken.contains(longest) &&
                    hostToken.length <= longest.length + 4
            } == true -> 50
            joinedSignificant.length >= 4 &&
                hostToken == joinedSignificant -> 50
            else -> 0
        }
    }

    /** (v2.1.38 perf) Warm memory+disk cache for upcoming posters
     * (hero + first rails) before their cards compose, so scrolling
     * paints instantly. Deduped by load(); bounded by caller. */
    fun prefetch(
        context: Context,
        entries: List<Pair<String, Map<String, String>>>,
        maxPx: Int = CARD_MAX_PX,
        priority: Boolean = false,
    ) {
        // (v2.1.95) Owner order: background poster/icon download OFF.
        // Visible cards/icons still load on demand via load().
        return
        val appContext = context.applicationContext
        for ((u, headers) in entries) {
            if (peek(u, maxPx) != null) continue
            // (v2.1.42 perf) Headers ride along: a headerless
            // prefetch of a hotlink-protected poster 403'd, wasted
            // the slot, and (via in-flight dedupe) could poison the
            // real card load that carried the Referer.
            fetchScope.async { load(appContext, u, maxPx, headers, priority) }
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
        // (v2.1.75) Stored/provider poster URLs also arrive
        // HTML-escaped, quoted or space-bearing (library/download
        // rows bypass the engine normaliser).
        val u = url.trim().trim('"', '\'')
            .replace("&amp;", "&").replace(" ", "%20")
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
        priority: Boolean = false,
    ): ImageBitmap? {
        val url = normalizeUrl(url) ?: return null
        ensureTrimHook(context.applicationContext)
        val key = cacheKey(url, maxPx)
        peek(url, maxPx)?.let { return it }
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
                deferred = fetchScope.async { doFetch(context.applicationContext, url, maxPx, headers, priority) }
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
    private suspend fun doFetch(appContext: Context, url: String, maxPx: Int, headers: Map<String, String>, priority: Boolean = false): ImageBitmap? {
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
            (if (priority) iconSemaphore else fetchSemaphore).withPermit {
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
                systemDnsClient ?: primary.newBuilder().dns(PosterFallbackDns(Dns.SYSTEM)).build()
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
    // (v2.1.65) Provider icon tiles paint their letter tile behind
    // the icon: no opaque placeholder box over it while loading.
    showPlaceholder: Boolean = true,
    // (v2.1.66) Provider icon tiles: trim uneven favicon padding
    // and re-centre the glyph so it fills the square tile properly
    // (Netflix arrived off-centre / badly fitted).
    centerIconContent: Boolean = false,
    priority: Boolean = false,
    // (v2.2.7) Details reveal gate: episode/cast photos are
    // already loaded behind the gate (or fill in after it), so
    // they paint at full alpha — no 180 ms fade making a loaded
    // page still look like it is loading piece by piece.
    noFade: Boolean = false,
    // (v2.1.96) Photoless tile: when there is no poster (or it
    // failed), show the REAL title and/or provider name over a
    // film glyph instead of a blank gradient box. Optional with
    // defaults — callers without the values are unchanged, and
    // no poster art is ever invented.
    fallbackTitle: String = "",
    fallbackProvider: String = "",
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
            val loaded = PosterLoader.load(context, url, targetMaxPx, headers, priority)
            if (loaded == null && retryTick < 1) {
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
    val rawBitmap = bitmap
    // (v2.1.80) Centring scans every pixel; the same icon appears
    // in tabs/search/library rows, and each instance re-scanned on
    // the main thread during composition. Cache per URL+size.
    val current = remember(rawBitmap, centerIconContent, url, targetMaxPx) {
        if (rawBitmap != null && centerIconContent) {
            centeredIconCache.getOrPut("$url@$targetMaxPx") { centerIconBitmap(rawBitmap) }
        } else rawBitmap
    }
    // (v2.2.6) Priority heroes (Home/Details) paint at full
    // alpha the frame the bitmap lands — the 180 ms fade made
    // an already-loaded hero still look like it was loading.
    val imageAlpha by animateFloatAsState(
        targetValue = if (current != null) 1f else 0f,
        animationSpec = if (priority || noFade) tween(0)
            else tween(180, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
        label = "posterFade",
    )
    val dark = isSystemInDarkTheme()
    val placeholder = remember(dark) { gradCardBrushForDark(dark) }
    Box(modifier = if (showPlaceholder) modifier.background(placeholder) else modifier) {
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
        } else if (showPlaceholder &&
            (fallbackTitle.isNotBlank() || fallbackProvider.isNotBlank())
        ) {
            // (v2.1.96) No poster yet / none exists: a labelled
            // tile with the real title + provider, never a blank
            // photoless box and never invented art. The real
            // poster replaces it the moment it loads/heals.
            val fg = if (dark) Color.White.copy(alpha = 0.88f)
                else Color.Black.copy(alpha = 0.78f)
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            ) {
                ZaynGlyphIcon(ZaynGlyph.FILM, fg.copy(alpha = 0.65f), size = 26.dp)
                if (fallbackTitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(7.dp))
                    Text(
                        text = fallbackTitle,
                        color = fg,
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (fallbackProvider.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = fallbackProvider,
                        color = fg.copy(alpha = 0.62f),
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** (v2.1.96) Reserved-height shimmer bar shown where a title is
 * still blank (enrichment pending / provider gave none) instead
 * of the word "Untitled". The caller sizes it to the title line
 * it replaces, so the layout does not jump when the real title
 * lands. */
@Composable
fun BlankTitleSkeleton(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(color),
    )
}


/**
 * (v2.1.66) Re-centre a provider icon glyph in its square.
 * Favicons often carry uneven transparent or solid-colour padding
 * (Netflix's N sat off-centre / badly fitted in the tile), so:
 * find the real content box (ignoring transparent pixels and a
 * uniform corner-colour border), then rebuild a square bitmap
 * with that content centred and a small even margin, padded with
 * the icon's own border colour (transparent stays transparent).
 * Full-bleed icons (content already fills the frame, e.g. a
 * gradient app icon) are returned untouched.
 */
private val centeredIconCache = ConcurrentHashMap<String, ImageBitmap>()

private fun centerIconBitmap(source: ImageBitmap): ImageBitmap {
    return try {
        val bmp = source.asAndroidBitmap()
        val w = bmp.width
        val h = bmp.height
        if (w < 8 || h < 8) return source
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        fun alpha(c: Int) = (c ushr 24) and 0xFF
        fun red(c: Int) = (c ushr 16) and 0xFF
        fun green(c: Int) = (c ushr 8) and 0xFF
        fun blue(c: Int) = c and 0xFF
        val corners = listOf(pixels[0], pixels[w - 1], pixels[(h - 1) * w], pixels[h * w - 1])
        val transparentBorder = corners.count { alpha(it) < 24 } >= 3
        // Uniform solid border only when all corners agree closely.
        val borderColor: Int? = if (transparentBorder) {
            null
        } else {
            val r = corners.map { red(it) }
            val g = corners.map { green(it) }
            val b = corners.map { blue(it) }
            if ((r.maxOrNull() ?: 0) - (r.minOrNull() ?: 0) <= 18 &&
                    (g.maxOrNull() ?: 0) - (g.minOrNull() ?: 0) <= 18 &&
                    (b.maxOrNull() ?: 0) - (b.minOrNull() ?: 0) <= 18) {
                (0xFF shl 24) or (r.average().toInt() shl 16) or
                    (g.average().toInt() shl 8) or b.average().toInt()
            } else {
                null
            }
        }
        if (!transparentBorder && borderColor == null) return source
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = pixels[y * w + x]
                if (alpha(c) < 24) continue
                if (borderColor != null) {
                    val dr = red(c) - red(borderColor)
                    val dg = green(c) - green(borderColor)
                    val db = blue(c) - blue(borderColor)
                    if (dr * dr + dg * dg + db * db < 28 * 28) continue
                }
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        if (maxX < 0) return source
        val contentW = maxX - minX + 1
        val contentH = maxY - minY + 1
        // Already fills the frame: leave the original icon alone.
        if (contentW >= w * 0.92 && contentH >= h * 0.92) return source
        // Square canvas: content + ~9% even margin each side.
        val side = (maxOf(contentW, contentH) * 1.18f).toInt().coerceAtLeast(8)
        val out = android.graphics.Bitmap.createBitmap(
            side, side, android.graphics.Bitmap.Config.ARGB_8888,
        )
        if (borderColor != null) out.eraseColor(borderColor)
        val canvas = android.graphics.Canvas(out)
        val srcRect = android.graphics.Rect(minX, minY, maxX + 1, maxY + 1)
        val dstLeft = (side - contentW) / 2f
        val dstTop = (side - contentH) / 2f
        val dstRect = android.graphics.RectF(
            dstLeft, dstTop, dstLeft + contentW, dstTop + contentH,
        )
        canvas.drawBitmap(bmp, srcRect, dstRect, android.graphics.Paint(
            android.graphics.Paint.FILTER_BITMAP_FLAG,
        ))
        out.asImageBitmap()
    } catch (t: Throwable) {
        source
    }
}
