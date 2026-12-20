package app.netlify.zaynplay.ui.home

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Base64
import android.util.Log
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Cookie
import okhttp3.Interceptor
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.UnknownHostException
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.TreeMap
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
 * 8 MB per file) in its own directory — a second Cache instance on
 * the same directory would corrupt its journal, so the client (and
 * its Cache) is a process-wide singleton here. In-memory cache is
 * byte-bounded (64-128 MB by device heap class, LRU by bytes,
 * cleared on memory pressure — D9) and bitmaps are decoded to the
 * caller's size cap on the long edge. Known size-segment CDNs
 * (TMDB, YouTube thumbs) are asked for the smallest size that
 * still fills the cap instead of the provider's original. In-flight
 * fetches are deduplicated (D14) and cancelled when their last
 * waiter leaves composition, so a fast scroll never leaves stale
 * downloads holding the fetch lane ahead of visible posters.
 * Failures render the grey placeholder, never a broken glyph —
 * same contract as the WebView poster fallback.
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

object PosterLoader {

    // (v2.6.5 perf, owner: larger poster cache) Memory cache
    // scales with the device heap class instead of one fixed
    // 64 MB: 64 MB on low-RAM / small-heap devices (unchanged,
    // safe there), 96 MB at a 256 MB heap class, 128 MB at
    // 512 MB+. Exact-size decode (below) makes each card bitmap
    // bigger than the old power-of-two undershoot, so the extra
    // room is what keeps scroll-back painting from memory
    // instead of re-decoding from disk. Still cleared wholesale
    // on TRIM_MEMORY_RUNNING_LOW (ensureTrimHook). Set once from
    // the first Context seen; 96 MB until then.
    @Volatile
    private var maxMemBytes = 96L * 1024L * 1024L

    private fun sizeMemCache(appContext: Context) {
        try {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE)
                as? android.app.ActivityManager ?: return
            val mb = when {
                am.isLowRamDevice -> 64L
                am.memoryClass >= 512 -> 128L
                am.memoryClass >= 256 -> 96L
                else -> 64L
            }
            maxMemBytes = mb * 1024L * 1024L
        } catch (t: Throwable) {
        }
    }
    // (v2.1.43) 8 MB: full-HD hero/backdrop posters over 5 MB
    // were skipped entirely (grey placeholder forever).
    private const val MAX_POSTER_BYTES = 8L * 1024L * 1024L
    // OOM safeguards (bounded/conservative; same 8 MB
    // poster bound the network path already enforces):
    // a data: URL is rejected by LENGTH before any decode
    // copy is made (base64 of 8 MB is ~11.2M chars), an
    // SVG wrapper / its embedded base64 is capped before
    // the String/regex/Base64 copies, source dimensions
    // are sanity-bounded before BitmapFactory sees them
    // (decompression-bomb headers), and the decoded
    // bitmap's real size is verified against the cap.
    private const val MAX_DATA_URL_CHARS = 11_200_000
    private const val MAX_SVG_CHARS = 8 * 1024 * 1024
    private const val MAX_EMBEDDED_BASE64_CHARS = 11_200_000
    private const val MAX_SOURCE_DIMENSION_PX = 32_768
    private const val MAX_SOURCE_PIXELS = 64_000_000L
    // Avatar data URLs are produced locally at <=20 KB;
    // 1M chars is generous headroom, still bounded.
    private const val MAX_AVATAR_DATA_URL_CHARS = 1_000_000
    // Total fetched-but-not-yet-decoded bytes across all
    // fetch lanes (12 card + 16 icon permits x 8 MB was
    // up to ~224 MB of byte arrays awaiting decode).
    // Reserved in 1 MB units before the body is read,
    // released after decode; holders always make progress
    // (decode permits are independent), waiters are
    // bounded and then take the placeholder/retry path.
    private const val MAX_INFLIGHT_BYTES_MB = 64
    private val inflightBytesSemaphore =
        java.util.concurrent.Semaphore(MAX_INFLIGHT_BYTES_MB)
    // (v2.1.42 perf) 1920: the player opening overlay asks for a
    // 1920px backdrop, but the old 1200 cap silently downscaled it.
    private const val MAX_DIMENSION_PX = 1920
    /** (v2.1.29 P5) Card decode target: a 112dp card is ~336px @3x;
     * decoding 1200px for it held ~12x the bytes in the LRU. */
    const val CARD_MAX_PX = 512

    @Volatile
    private var client: OkHttpClient? = null

    /** (v2.5.2 owner) CloudStream DNS-over-HTTPS mode, pushed in
     * from :app (EngineApp.dnsMode) at boot and on every DNS
     * settings change/reset — home-ui cannot import the engine.
     * 0 None/system, 1 Google, 2 Cloudflare
     * (fresh-install default, v2.6.0), 4 AdGuard,
     * 5 DNS.WATCH, 6 Quad9, 7 DNS.SB, 8 Canadian Shield.
     * The initial mode follows the fresh-install default;
     * the saved choice is pushed in at boot via setDnsMode —
     * posters never hardcode Cloudflare behind its back.
     * (v2.5.7) Dual-stack exactly as CloudStream: IPv6 + IPv4
     * answers kept in resolver order, nothing filtered. */
    @Volatile
    private var dnsMode: Int = 9 // Automatic until boot push (v2.9.0)

    @Volatile
    private var clientDnsMode: Int = -1

    fun setDnsMode(mode: Int) {
        synchronized(this) {
            if (dnsMode != mode) {
                dnsMode = mode
                posterDns = null
                // (DNS audit) Mode change clears cached
                // answers + CNC negative cache and rebuilds
                // the title resolver on the new DNS.
                SmartDns.clearAnswerCache()
                CncTitleResolver.onDnsModeChanged(mode)
            }
        }
    }

    internal fun currentDnsMode(): Int = dnsMode

    /** The DNS behind [client], kept so a failed lookup can evict
     * that host's cached answer. */
    @Volatile
    private var posterDns: PosterCachedDns? = null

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

    /** (v2.6.5 perf) Decode lane, separate from the fetch lane:
     * decode used to run inside the fetch permit, so a poster
     * being decoded kept a network slot idle, and up to 12
     * decodes ran at once thrashing the CPU. Now the fetch
     * permit is released as soon as the bytes land and at most
     * 4 card decodes (2 priority: hero/icon, tiny or single)
     * run at once on Dispatchers.Default — network and decode
     * pipeline instead of taking turns. */
    private val decodeSemaphore = Semaphore(4)
    private val priorityDecodeSemaphore = Semaphore(2)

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
    /** (poster audit) Cookie capture/replay for poster hosts.
     * The poster client had NO cookie handling at all: a CDN/WAF
     * (Cloudflare __cf_bm / cf_clearance, session-gated image
     * hosts) that sets a cookie on the first poster response and
     * demands it on the next 403'd every card from that host
     * while the provider feed (engine client) loaded fine —
     * titles present, posters grey (ZDK Serials shape). Same
     * interceptor shape as the engine's cookie store, NOT
     * OkHttp's CookieJar: a provider-supplied Cookie header
     * always stays, stored cookies only fill names it did not
     * send. In-memory only, bounded, matched with OkHttp's own
     * Cookie.matches (domain/path/secure/expiry). */
    private val posterCookies = ConcurrentHashMap<String, Cookie>()

    private val cookieInterceptor = Interceptor { chain ->
        val request = chain.request()
        val url = request.url
        val now = System.currentTimeMillis()
        val matching = posterCookies.values.filter {
            it.expiresAt > now && it.matches(url)
        }
        val outgoing = if (matching.isEmpty()) {
            request
        } else {
            val existing = request.header("Cookie") ?: ""
            val existingNames = existing.split(';')
                .map { it.substringBefore('=').trim().lowercase() }
                .filter { it.isNotEmpty() }.toSet()
            val extra = matching
                .filter { it.name.lowercase() !in existingNames }
                .joinToString("; ") { "${it.name}=${it.value}" }
            if (extra.isEmpty()) request else request.newBuilder()
                .header(
                    "Cookie",
                    if (existing.isBlank()) extra else "$existing; $extra",
                )
                .build()
        }
        val response = chain.proceed(outgoing)
        try {
            val setCookies = response.headers("Set-Cookie")
            if (setCookies.isNotEmpty()) {
                if (posterCookies.size > 128) posterCookies.clear()
                for (header in setCookies) {
                    val cookie = Cookie.parse(url, header) ?: continue
                    posterCookies["${cookie.domain}|${cookie.path}|${cookie.name}"] =
                        cookie
                }
            }
        } catch (t: Throwable) {
            // Cookie capture must never break a poster fetch.
        }
        response
    }

    /** AVIF decodes in BitmapFactory only on API 34+; below
     * that it stays rejected exactly as before. */
    private val avifDecodable: Boolean
        get() = Build.VERSION.SDK_INT >= 34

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

    // (v2.6.5 perf) URL -> (decode size -> cache key) index, guarded
    // by memCache's monitor and kept in step in memPut/clearMemCache.
    // peek() used to scan EVERY cache entry (string-splitting each
    // key) on the main thread for every card that composed — O(n)
    // per poster. Now exact + smallest-sufficient are both O(1)-ish.
    private val memIndex = HashMap<String, TreeMap<Int, String>>()

    private fun indexAdd(key: String) {
        val at = key.lastIndexOf('@')
        if (at <= 0) return
        val px = key.substring(at + 1).toIntOrNull() ?: return
        memIndex.getOrPut(key.substring(0, at)) { TreeMap() }[px] = key
    }

    private fun indexRemove(key: String) {
        val at = key.lastIndexOf('@')
        if (at <= 0) return
        val px = key.substring(at + 1).toIntOrNull() ?: return
        val url = key.substring(0, at)
        memIndex[url]?.let { sizes ->
            if (sizes[px] == key) sizes.remove(px)
            if (sizes.isEmpty()) memIndex.remove(url)
        }
    }

    /** D14: in-flight fetches, so N identical URLs share one network call. */
    // (v2.1.28 Fix 3) Handler: a poster fetch Error (OOM in decode)
    // must never kill the process.
    private val fetchScope = CoroutineScope(
        Dispatchers.IO + SupervisorJob() +
            kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> },
    )
    /** (v2.6.5 perf) One shared fetch + its live waiters. When
     * the last waiter leaves (card scrolled off / disposed, hero
     * rotated away) the fetch is cancelled for real — the OkHttp
     * call is aborted and a still-queued fetch never starts —
     * instead of finishing a download nobody is waiting for
     * while visible posters queue behind it. A fetch with any
     * waiter left (Details preload + the hero painting the same
     * URL) is never cancelled. [waiters] is guarded by
     * inFlight's monitor; [call]/[cancelled] cross threads. */
    private class Flight {
        lateinit var deferred: Deferred<ImageBitmap?>
        var waiters = 0
        @Volatile var call: okhttp3.Call? = null
        @Volatile var cancelled = false
    }

    private val inFlight = mutableMapOf<String, Flight>()

    @Volatile
    private var trimHookRegistered = false

    private fun memPut(url: String, image: ImageBitmap) {
        val bytes = image.asAndroidBitmap().allocationByteCount.toLong()
        synchronized(memCache) {
            val old = memCache.put(url, CachedBitmap(image, bytes))
            if (old == null) indexAdd(url)
            memBytes += bytes - (old?.bytes ?: 0L)
            while (memBytes > maxMemBytes && memCache.isNotEmpty()) {
                val eldest = memCache.entries.iterator().next()
                memBytes -= eldest.value.bytes
                memCache.remove(eldest.key)
                indexRemove(eldest.key)
            }
        }
    }

    private fun clearMemCache() {
        synchronized(memCache) { memCache.clear(); memIndex.clear(); memBytes = 0L }
        // (ultimate opt) Icon cache also evicts under memory pressure.
        synchronized(centeredIconCache) { centeredIconCache.clear() }
    }

    /** D9: evict the in-memory cache under memory pressure. */
    private fun ensureTrimHook(appContext: Context) {
        if (trimHookRegistered) return
        synchronized(this) {
            if (trimHookRegistered) return
            sizeMemCache(appContext)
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

    /** (v2.5.2 owner) The selected CloudStream DNS category.
     * (v2.5.7) IPv6 + IPv4 dual-stack exactly as CloudStream —
     * answers kept in resolver order, nothing filtered or
     * re-sorted. Answers are cached per host
     * for 5 minutes: without this, every poster on a rail paid a
     * fresh DoH round-trip (OkHttp itself keeps no DNS cache).
     * No custom fallback to another resolver — the setting is
     * honoured exactly, like CloudStream. */
    private class PosterCachedDns(private val primary: Dns) : Dns {
        // (WiFi/mobile audit) Drop old-network answers on
        // SmartDns generation change; resolver exact.
        @Volatile private var seenGeneration: Long = -1L
        private val cache = ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()
        // Per-host single-flight without holding a lock across
        // the lookup: one poster host pays one DoH round-trip,
        // unrelated hosts never queue behind each other (the
        // 64-stripe lock shape serialised colliding hosts and
        // held fetch-lane permits while waiting).
        private val inFlight = ConcurrentHashMap<
            String, java.util.concurrent.CompletableFuture<List<InetAddress>>>()

        override fun lookup(hostname: String): List<InetAddress> {
            val generation = SmartDns.networkGeneration.get()
            if (generation != seenGeneration) {
                seenGeneration = generation
                cache.clear()
            }
            cache[hostname]?.let { (ips, ts) ->
                if (System.currentTimeMillis() - ts < DNS_CACHE_MS) return ips
            }
            val mine = java.util.concurrent.CompletableFuture<List<InetAddress>>()
            val existing = inFlight.putIfAbsent(hostname, mine)
            if (existing != null) {
                return try {
                    // (DNS audit) Bounded wait, like the
                    // engine CachedDns: a wedged first lookup
                    // must not park every poster waiter (and
                    // its fetch permit) on this host forever.
                    existing.get(10, TimeUnit.SECONDS)
                } catch (e: java.util.concurrent.TimeoutException) {
                    throw UnknownHostException(hostname).initCause(e)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw UnknownHostException(hostname).initCause(e)
                } catch (e: java.util.concurrent.ExecutionException) {
                    throw (e.cause as? UnknownHostException)
                        ?: UnknownHostException(hostname).initCause(e.cause)
                }
            }
            try {
                val ips = primary.lookup(hostname)
                    .ifEmpty { throw UnknownHostException(hostname) }
                if (cache.size > 512) cache.clear()
                cache[hostname] = ips to System.currentTimeMillis()
                mine.complete(ips)
                return ips
            } catch (t: Throwable) {
                mine.completeExceptionally(t)
                throw t
            } finally {
                inFlight.remove(hostname, mine)
            }
        }

        fun evict(hostname: String) {
            cache.remove(hostname)
        }

        private companion object {
            const val DNS_CACHE_MS = 5L * 60L * 1000L
        }
    }

    /** CloudStream DohProviders endpoints/bootstrap hosts, by mode. */
    internal fun dnsForMode(mode: Int): Dns {
        // (v2.8.9) Smart DNS Automatic shares the engine's
        // per-host resolver/scores. Context is set in
        // clientFor before this runs (see below).
        if (mode == 9) return SmartDns
        val provider = when (mode) {
            1 -> "https://dns.google/dns-query" to listOf("8.8.4.4", "8.8.8.8")
            2 -> "https://cloudflare-dns.com/dns-query" to listOf("1.1.1.1", "1.0.0.1")
            4 -> "https://dns.adguard.com/dns-query" to listOf("94.140.14.140", "94.140.14.141")
            5 -> "https://resolver2.dns.watch/dns-query" to listOf("84.200.69.80", "84.200.70.40")
            6 -> "https://dns.quad9.net/dns-query" to listOf("9.9.9.9", "149.112.112.112")
            7 -> "https://doh.dns.sb/dns-query" to listOf("185.222.222.222", "45.11.45.11")
            8 -> "https://private.canadianshield.cira.ca/dns-query" to listOf("149.112.121.10", "149.112.122.10")
            else -> null // None = system DNS, CloudStream mode 0
        }
        val primary: Dns = if (provider == null) {
            // None/system exact, but caller-bounded: a
            // hanging ISP resolver must not park the
            // single-flight leader (and every waiter).
            object : Dns {
                override fun lookup(hostname: String) =
                    SmartDns.boundedSystemLookup(hostname, 5_000L)
            }
        } else {
            // Bootstrap client with hard 3 s timeouts so one dead
            // DoH endpoint cannot stall every poster lookup for
            // OkHttp's ~10 s defaults. Created atomically once
            // per manual mode and retained in a bounded map
            // (7 modes): repeated DNS-mode toggling used to
            // mint a fresh bootstrap client every time, and
            // its pooled DoH connections were never evicted on
            // a network change. Manual choice stays exact —
            // same endpoint/bootstrap hosts per mode.
            val bootstrap = manualBootstrapClients.computeIfAbsent(mode) {
                OkHttpClient.Builder()
                    .connectTimeout(3, TimeUnit.SECONDS)
                    .readTimeout(3, TimeUnit.SECONDS)
                    .writeTimeout(3, TimeUnit.SECONDS)
                    .callTimeout(3, TimeUnit.SECONDS)
                    .build()
            }
            DnsOverHttps.Builder()
                .client(bootstrap)
                .url(provider.first.toHttpUrl())
                .bootstrapDnsHosts(provider.second.map { InetAddress.getByName(it) })
                .build()
        }
        // (DNS audit) Manual DoH fallback to system only
        // when the chosen resolver cannot answer at all;
        // the system leg is now actually bounded (3 s) —
        // a hanging ISP resolver previously stalled every
        // poster lookup behind the manual choice.
        val effective: Dns = if (provider == null) primary else object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                try {
                    primary.lookup(hostname).ifEmpty {
                        throw UnknownHostException(hostname)
                    }
                } catch (e: Exception) {
                    SmartDns.boundedSystemLookup(hostname, 3_000L)
                }
        }
        return PosterCachedDns(effective).also { posterDns = it }
    }

    // Bounded retention: one bootstrap client per manual
    // DoH mode (see dnsForMode), evicted with the poster
    // pool on a network change so a pooled DoH connection
    // from the old network cannot fail slow on the new one.
    private val manualBootstrapClients =
        ConcurrentHashMap<Int, OkHttpClient>()

    private val poolEvictListener: () -> Unit = {
        try { client?.connectionPool?.evictAll() } catch (t: Throwable) { }
        manualBootstrapClients.values.forEach { bootstrap ->
            try { bootstrap.connectionPool.evictAll() } catch (t: Throwable) { }
        }
    }

    private fun clientFor(context: Context): OkHttpClient {
        SmartDns.init(context.applicationContext)
        SmartDns.addNetworkChangeListener(poolEvictListener)
        client?.let { if (clientDnsMode == dnsMode) return it }
        return synchronized(this) {
            val existing = client
            if (existing != null && clientDnsMode == dnsMode) {
                existing
            } else if (existing != null) {
                // DNS setting changed: clone sharing the same disk
                // Cache/pool/dispatcher, only the resolver swaps.
                existing.newBuilder().dns(dnsForMode(dnsMode)).build()
                    .also { client = it; clientDnsMode = dnsMode }
            } else {
                OkHttpClient.Builder()
                .dns(dnsForMode(dnsMode))
                .cache(
                    // (v2.6.5 perf, owner: larger poster cache)
                    // 100 MB disk (was 40 MB since the v2.1.90
                    // small-cache round; 100 MB is the size this
                    // cache already ran at before that). At CDN
                    // card sizes (~50-150 KB) that is roughly
                    // 700-2000 posters resident instead of
                    // 270-800, so revisits/scroll-back hit disk
                    // instead of the network. It lives in
                    // cacheDir: Android may purge it under
                    // storage pressure and Settings Clear cache
                    // evicts it; the tradeoff is up to ~60 MB
                    // more cache storage on the phone.
                    Cache(File(context.cacheDir, "compose-posters"), 100L * 1024L * 1024L)
                        .also {
                            diskCache = it
                            // One-time trim of an over-cap old cache.
                            try { if (it.size() > it.maxSize()) it.evictAll() } catch (e: Exception) { }
                        },
                )
                // (poster audit) WAF/session cookies replay (above).
                .addInterceptor(cookieInterceptor)
                // (v2.1.38 perf) OkHttp defaults allow only 5 requests
                // per host — a rail of posters from one CDN queued
                // 5-at-a-time (owner: photos load slowly). Posters are
                // small; allow real parallelism + a warm pool.
                .dispatcher(Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 24
                })
                // (v2.6.5 perf) 24 idle keep-alive connections
                // (was 16): the fetch+icon lanes can hold 28
                // calls at once across several poster hosts, and
                // an evicted idle connection means a fresh
                // TCP+TLS handshake on the next rail. HTTP/2
                // hosts multiplex on one connection either way
                // (OkHttp default protocols, unchanged).
                .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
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
                        type != "image/svg+xml" &&
                        (type != "image/avif" || avifDecodable)
                    if (resp.isSuccessful && cacheableImage) {
                        resp.newBuilder()
                            .header("Cache-Control", "public, max-age=604800, immutable")
                            .removeHeader("Pragma")
                            .build()
                    } else resp
                }
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                // (v2.6.5 perf) Whole-call cap: a trickling poster
                // host could hold a fetch permit far past the read
                // timeout (each drip resets it). 20 s total, then the
                // placeholder/retry path takes over as before.
                .callTimeout(20, TimeUnit.SECONDS)
                .build()
                .also { client = it; clientDnsMode = dnsMode }
            }
        }
    }

    /** (v2.1.28 Fix 3) Synchronous memory-cache peek so a known
     * poster paints on the FIRST frame (scroll-back, tab return)
     * instead of flashing the grey placeholder through an async
     * round-trip every time the card re-enters composition. */
    // A data: poster's URL IS the image payload (up to
    // ~11M chars): using it verbatim as the memory-cache /
    // index / flight key retained the whole payload for as
    // long as the bitmap lived. Large data URLs key by
    // SHA-256 digest instead; the digest mapping itself is
    // weak-keyed and size-capped so it retains nothing.
    private val dataKeyCache = java.util.WeakHashMap<String, String>()

    private fun cacheBase(url: String): String {
        if (!url.startsWith("data:") || url.length <= 4096) return url
        synchronized(dataKeyCache) {
            dataKeyCache[url]?.let { return it }
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            var at = 0
            while (at < url.length) {
                val end = minOf(at + 65_536, url.length)
                digest.update(
                    url.substring(at, end).toByteArray(Charsets.UTF_8),
                )
                at = end
            }
            val base = "data:sha256:" + digest.digest()
                .joinToString("") { "%02x".format(it) }
            if (dataKeyCache.size > 256) dataKeyCache.clear()
            dataKeyCache[url] = base
            return base
        }
    }

    private fun cacheKey(url: String, maxPx: Int): String =
        "${cacheBase(url)}@$maxPx"

    fun peek(
        url: String,
        maxPx: Int = CARD_MAX_PX,
        headers: Map<String, String> = emptyMap(),
    ): ImageBitmap? {
        val u = normalizeUrl(url, refererBase(headers)) ?: return null
        val base = cacheBase(u)
        return synchronized(memCache) {
            // (v2.2.3) Reuse a larger cached decode for a smaller
            // request (hero 1200 -> card 512, card -> icon): the
            // size-keyed cache used to re-fetch/re-decode the
            // same URL at every size. Smallest sufficient wins;
            // a smaller decode is never upscaled for a bigger ask.
            memCache["$base@$maxPx"]?.image
                ?: memIndex[base]?.higherEntry(maxPx)?.value
                    ?.let { memCache[it]?.image }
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
    // Bounded: 512 provider names is far beyond any real
    // catalog; expired entries prune first, then oldest.
    private const val ICON_CACHE_MAX = 512
    private val iconSearchCache = ConcurrentHashMap<String, Pair<String, Long>>()

    private fun pruneIconCache() {
        if (iconSearchCache.size <= ICON_CACHE_MAX) return
        val now = System.currentTimeMillis()
        iconSearchCache.entries.removeAll { (_, v) ->
            val maxAge = if (v.first.isBlank()) 3L * 24 * 3600_000
            else 30L * 24 * 3600_000
            now - v.second >= maxAge
        }
        if (iconSearchCache.size > ICON_CACHE_MAX) {
            iconSearchCache.entries.sortedBy { it.value.second }
                .take(iconSearchCache.size - ICON_CACHE_MAX)
                .forEach { iconSearchCache.remove(it.key) }
        }
    }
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
            pruneIconCache()
        }
    }

    // Coalesced save: every search result used to rewrite the
    // whole TSV (quadratic over providers on first catalog
    // load). One delayed write per burst now.
    @Volatile private var iconSaveJob: Job? = null

    private fun saveIconCache(appContext: Context) {
        synchronized(iconSearchCache) {
            if (iconSaveJob?.isActive == true) return
            iconSaveJob = fetchScope.launch {
                delay(2_000L)
                try {
                    pruneIconCache()
                    val text = iconSearchCache.entries.joinToString("\n") {
                        "${it.key}\t${it.value.first}\t${it.value.second}"
                    }
                    iconCacheFile(appContext).writeText(text)
                } catch (t: Throwable) { }
            }
        }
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
                        if (iconSearchBlockedUntil.size > ICON_CACHE_MAX) {
                            val nowMs = System.currentTimeMillis()
                            iconSearchBlockedUntil.entries
                                .removeAll { it.value <= nowMs }
                        }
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

    /** Base for resolving a relative poster: the Referer the
     * caller already carries (effectivePosterHeaders puts the
     * provider mainUrl there; a provider-supplied Referer is
     * the page that linked the poster). No base = no guess. */
    private fun refererBase(headers: Map<String, String>): String? =
        headers.entries
            .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
            ?.value?.trim()?.takeIf { it.startsWith("http") }

    /** (v2.1.34) Protocol-relative poster URLs become https.
     * (v2.1.43) http:// upgrades to https:// BEFORE the fetch:
     * cleartext is blocked, so the old flow threw on the http
     * attempt and never reached its https retry (that retry only
     * ran on a non-success RESPONSE). https-only — no cleartext
     * fallback exists to attempt.
     * (poster audit) Relative posters ("/img/x.jpg", "img/x.jpg")
     * used to return null here and paint grey forever. The
     * engine resolves them for main-page/search, but episode
     * posterUrl, cast photos and stored library/download rows
     * bypass that normaliser. Resolve against [base] (the
     * provider mainUrl via Referer) with real URL resolution —
     * the provider's own poster, never a guessed CDN path.
     * Without a base a relative URL stays unfetchable. */
    private fun normalizeUrl(url: String, base: String? = null): String? {
        // (v2.1.75) Stored/provider poster URLs also arrive
        // HTML-escaped, quoted or space-bearing (library/download
        // rows bypass the engine normaliser).
        val u = url.trim().trim('"', '\'')
            .replace("&amp;", "&").replace(" ", "%20")
        if (u.isBlank() || u.equals("null", ignoreCase = true)) return null
        if (u.startsWith("//")) return "https:$u"
        if (u.startsWith("http://")) return "https://" + u.removePrefix("http://")
        if (u.startsWith("https://") || u.startsWith("data:")) return u
        val b = base?.trim()?.takeIf { it.startsWith("http") } ?: return null
        return try {
            val resolved = java.net.URI(
                if (b.endsWith("/")) b else "$b/",
            ).resolve(u).toString()
            when {
                resolved.startsWith("https://") -> resolved
                resolved.startsWith("http://") ->
                    "https://" + resolved.removePrefix("http://")
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** (v2.6.5 perf) Ask known size-segment CDNs for the
     * smallest size that still fills [maxPx] instead of
     * whatever the provider returned. Providers commonly hand
     * back TMDB `original` (poster up to 2000x3000, backdrop up
     * to 3840x2160, several MB) for a 512px card / 1200px hero:
     * that was the single biggest poster cost — bytes, decode
     * and disk-cache eviction — for pixels that were thrown
     * away. Only ever rewrites DOWN (a provider's smaller size
     * is kept exactly), only on hosts whose size scheme is
     * fixed and documented, and the 1920px player backdrop
     * keeps the original. The memory/flight key stays the
     * provider URL, so a hero decode still serves the card via
     * peek()'s larger-entry reuse; if a sized variant is not
     * served (400/404/410) the caller falls back to the
     * provider URL once. Unknown CDNs are untouched — their
     * URL parameters are not guessed at. */
    private fun cdnSizedUrl(url: String, maxPx: Int): String {
        if (maxPx >= MAX_DIMENSION_PX) return url
        // (v2.8.9) CNC imgcdn card templates: proven small
        // forms (pv/v 1.48 MB -> pv/341 9.6 KB live). Cards
        // only — a hero/backdrop keeps the provider URL.
        if (maxPx <= CARD_MAX_PX) {
            val small = CncTitleResolver.downsizedPoster(url)
            if (small != url) return small
        }
        val tmdbPrefix = "https://image.tmdb.org/t/p/"
        if (url.startsWith(tmdbPrefix)) {
            val rest = url.removePrefix(tmdbPrefix)
            val slash = rest.indexOf('/')
            if (slash > 0) {
                val size = rest.substring(0, slash)
                val currentWidth = when {
                    size == "original" -> Int.MAX_VALUE
                    size.startsWith("w") -> size.drop(1).toIntOrNull()
                    // h632 (profile): treat its height as the
                    // comparable edge; w500 still beats it for
                    // cards, a hero keeps it.
                    size.startsWith("h") -> size.drop(1).toIntOrNull()
                    else -> null
                }
                if (currentWidth != null) {
                    // Width that fills the cap for both shapes:
                    // a portrait poster's long edge is 1.5x its
                    // width, a backdrop's is its width.
                    val want = when {
                        maxPx <= 192 -> 185 // icon/logo
                        maxPx <= 256 -> 300 // cast/download thumb
                        maxPx <= 512 -> 500 // card + episode thumb
                        else -> 1280 // hero/details backdrop
                    }
                    if (want < currentWidth) {
                        return tmdbPrefix + "w" + want + rest.substring(slash)
                    }
                }
            }
            return url
        }
        val ytPrefix = "https://i.ytimg.com/vi/"
        if (url.startsWith(ytPrefix)) {
            val rest = url.removePrefix(ytPrefix)
            val slash = rest.indexOf('/')
            if (slash > 0) {
                val file = rest.substring(slash + 1)
                val currentWidth = when {
                    file.startsWith("maxresdefault") -> 1280
                    file.startsWith("sddefault") -> 640
                    file.startsWith("hqdefault") -> 480
                    file.startsWith("mqdefault") -> 320
                    file.startsWith("default") -> 120
                    else -> null
                }
                if (currentWidth != null) {
                    val (wantName, wantWidth) = when {
                        maxPx <= 192 -> "mqdefault" to 320
                        maxPx <= 512 -> "hqdefault" to 480
                        else -> "maxresdefault" to 1280
                    }
                    if (wantWidth < currentWidth) {
                        val dot = file.indexOf('.')
                        val ext = if (dot >= 0) file.substring(dot) else ".jpg"
                        return ytPrefix + rest.substring(0, slash + 1) + wantName + ext
                    }
                }
            }
        }
        return url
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
        val url = normalizeUrl(url, refererBase(headers)) ?: return null
        ensureTrimHook(context.applicationContext)
        val key = cacheKey(url, maxPx)
        peek(url, maxPx, headers)?.let { return it }
        // (v2.1.42 perf) In-flight dedupe must not merge a
        // headerless fetch with a headered one (hotlink CDNs answer
        // them differently); the memory key stays URL+size.
        val flightKey = key + "|" + headers.entries
            .sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }.hashCode()
        val flight: Flight
        synchronized(inFlight) {
            val existing = inFlight[flightKey]
            if (existing != null && !existing.cancelled) {
                flight = existing
            } else {
                flight = Flight()
                flight.deferred = fetchScope.async {
                    doFetch(context.applicationContext, url, maxPx, headers, priority, flight)
                }
                inFlight[flightKey] = flight
            }
            flight.waiters++
        }
        return try {
            flight.deferred.await()
        } finally {
            // (v2.6.5 perf) Last waiter gone = nobody paints
            // this poster: cancel the real download (or the
            // queued fetch that never started) so visible
            // posters get the lane. Bytes already in the disk
            // cache stay there for a scroll-back.
            synchronized(inFlight) {
                flight.waiters--
                if (flight.waiters <= 0) {
                    if (inFlight[flightKey] === flight) inFlight.remove(flightKey)
                    if (!flight.deferred.isCompleted) {
                        flight.cancelled = true
                        flight.call?.cancel()
                        flight.deferred.cancel()
                    }
                }
            }
        }
    }

    /** One fetch: disk cache → 8 MB bound → exact-size decode → memory cache. */
    private suspend fun doFetch(
        appContext: Context,
        url: String,
        maxPx: Int,
        headers: Map<String, String>,
        priority: Boolean,
        flight: Flight,
    ): ImageBitmap? {
        return try {
            // (v2.1.42 perf) data: posters decode locally — OkHttp
            // cannot fetch them, so they always failed (plus a
            // pointless retry) before. No network, no permit.
            if (url.startsWith("data:")) {
                // Length cap BEFORE any substring/decode copy,
                // and the whole decode runs under the decode
                // lane: this path used to bypass every permit
                // with an unbounded payload, so a rail of
                // data: posters decoded in parallel at
                // whatever size the provider sent.
                if (url.length > MAX_DATA_URL_CHARS) return null
                return (if (priority) priorityDecodeSemaphore
                else decodeSemaphore).withPermit {
                    withContext(Dispatchers.Default) {
                    val comma = url.indexOf(',')
                    if (comma < 0) return@withContext null
                    val meta = url.substring(5, comma).lowercase()
                    val payload = url.substring(comma + 1)
                    // (poster audit) data:image/svg+xml (base64 or
                    // URL-encoded) fed Base64.decode + BitmapFactory
                    // and always failed. An SVG wrapper around a
                    // real raster poster decodes via its embedded
                    // image; a pure-vector SVG has no raster poster
                    // to show and stays placeholder (never invented).
                    val bytes = if (meta.contains("svg")) {
                        val svgText = if (meta.contains("base64")) {
                            String(
                                Base64.decode(payload, Base64.DEFAULT),
                                Charsets.UTF_8,
                            )
                        } else {
                            java.net.URLDecoder.decode(payload, "UTF-8")
                        }
                        embeddedRasterBytes(svgText) ?: return@withContext null
                    } else if (meta.contains("base64")) {
                        Base64.decode(payload, Base64.DEFAULT)
                    } else {
                        java.net.URLDecoder.decode(payload, "UTF-8")
                            .toByteArray(Charsets.ISO_8859_1)
                    }
                    if (bytes.size > MAX_POSTER_BYTES) {
                        return@withContext null
                    }
                    val image = decodeDownsampled(bytes, maxPx) ?: return@withContext null
                    memPut(cacheKey(url, maxPx), image)
                    image
                    }
                }
            }
            val sizedUrl = cdnSizedUrl(url, maxPx)
            var lastFetchUrl = sizedUrl
            var outcome = fetchAndDecode(
                appContext, sizedUrl, url, maxPx, headers, priority, flight,
            )
            if (outcome.image != null) return outcome.image
            // (v2.6.5 perf) The sized CDN variant is not served
            // for this file: fall back to the provider's own URL
            // once. Only a definitive not-served answer earns
            // this — a transient failure keeps the existing
            // retry behaviour in PosterImage, and a cancelled
            // flight stays cancelled.
            if (sizedUrl != url && !flight.cancelled &&
                outcome.httpCode in intArrayOf(400, 404, 410)
            ) {
                lastFetchUrl = url
                outcome = fetchAndDecode(
                    appContext, url, url, maxPx, headers, priority, flight,
                )
                if (outcome.image != null) return outcome.image
            }
            // (poster audit) WAF/hotlink block (401/403/406/429/
            // 503): ONE retry of the SAME real poster URL with a
            // full browser image-request identity. Live-proven
            // shape (ZDK Serials, Cloudflare): the poster host
            // 403s a bare/non-browser request and 200s a browser
            // one; several WAFs also key on the missing
            // sec-fetch-*/sec-ch-ua headers a real <img> sends,
            // which the plain UA+Accept request lacked — every
            // card from that host stayed grey while titles (feed
            // fetch) arrived. Bounded: blocked codes only, once,
            // same URL, provider Cookie/Referer preserved.
            if (!flight.cancelled &&
                outcome.httpCode in intArrayOf(401, 403, 406, 429, 503)
            ) {
                outcome = fetchAndDecode(
                    appContext, lastFetchUrl, url, maxPx,
                    browserImageHeaders(headers, lastFetchUrl), priority, flight,
                )
                if (outcome.image != null) return outcome.image
            }
            if (!flight.cancelled) {
                // Host + code only (no URL/query): the next
                // missing-poster report is diagnosable from logcat
                // instead of guessed.
                Log.i(
                    "Poster",
                    "fail host=${hostOf(url)} code=${outcome.httpCode}",
                )
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // (v2.1.28 Fix 3) Includes decode OOM (an Error): a poster
            // must never crash the app — placeholder instead.
            // A cancelled OkHttp call lands here as IOException;
            // the cancelled deferred discards the null.
            null
        }
    }

    private class FetchOutcome(val image: ImageBitmap?, val httpCode: Int)

    private fun hostOf(url: String): String =
        try {
            java.net.URI(url).host ?: "?"
        } catch (e: Exception) {
            "?"
        }

    /** (poster audit) Full browser <img> identity for the one
     * blocked-code retry: sec-ch-ua / sec-fetch-* / language a
     * real browser image request carries. Provider headers win
     * per-key (their Cookie/Referer/UA are never replaced);
     * Referer fills from the poster origin only when absent. */
    private fun browserImageHeaders(
        headers: Map<String, String>,
        posterUrl: String,
    ): Map<String, String> {
        val out = LinkedHashMap(headers)
        fun putIfAbsent(name: String, value: String) {
            if (out.keys.none { it.equals(name, ignoreCase = true) }) {
                out[name] = value
            }
        }
        putIfAbsent(
            "sec-ch-ua",
            "\"Chromium\";v=\"120\", \"Google Chrome\";v=\"120\", " +
                "\"Not-A.Brand\";v=\"99\"",
        )
        putIfAbsent("sec-ch-ua-mobile", "?1")
        putIfAbsent("sec-ch-ua-platform", "\"Android\"")
        putIfAbsent("Sec-Fetch-Dest", "image")
        putIfAbsent("Sec-Fetch-Mode", "no-cors")
        putIfAbsent("Sec-Fetch-Site", "cross-site")
        putIfAbsent("Accept-Language", "en-US,en;q=0.9")
        try {
            val uri = java.net.URI(posterUrl)
            if (uri.host != null) {
                putIfAbsent("Referer", "${uri.scheme}://${uri.host}/")
            }
        } catch (e: Exception) {
        }
        return out
    }

    /** (poster audit) Real raster embedded in an SVG poster
     * (<image href="data:image/...;base64,...">), or null when
     * the SVG is pure vector (no raster poster exists — the
     * placeholder stays, nothing is invented). */
    private fun embeddedRasterBytes(svgText: String): ByteArray? {
        // Caps before the regex/Base64 copies, and the
        // embedded image must be a raster: data:image/
        // svg+xml;base64 used to match too, so nested SVG
        // wrappers recursed (each level re-copying and
        // re-decoding) with no depth bound.
        if (svgText.length > MAX_SVG_CHARS) return null
        val match = Regex(
            """(?:href|xlink:href)\s*=\s*["']data:image/(?!svg)[^"']*?;base64,([A-Za-z0-9+/=\s]+)["']""",
        ).find(svgText) ?: return null
        val encoded = match.groupValues[1]
        if (encoded.length > MAX_EMBEDDED_BASE64_CHARS) return null
        return try {
            Base64.decode(encoded, Base64.DEFAULT)
                .takeIf { it.size <= MAX_POSTER_BYTES }
        } catch (e: Exception) {
            null
        }
    }

    /** Fetch [fetchUrl] and decode it; the bitmap is cached
     * under [memUrl] (the provider URL) so peek() reuse across
     * sizes keeps working when the CDN size was rewritten.
     * Fetch permit and decode permit are taken separately so
     * the two stages pipeline (see decodeSemaphore). */
    private suspend fun fetchAndDecode(
        appContext: Context,
        fetchUrl: String,
        memUrl: String,
        maxPx: Int,
        headers: Map<String, String>,
        priority: Boolean,
        flight: Flight,
    ): FetchOutcome {
        // One attempt, plus (v2.1.43) a single FORCE_NETWORK
        // retry when the undecodable bytes came from the disk
        // cache — a poisoned entry (HTML/AVIF pinned by the old
        // any-200 force-cache) must heal instead of failing for
        // 7 days.
        var forceNetwork = false
        var httpCode = -1
        while (true) {
            if (flight.cancelled) return FetchOutcome(null, httpCode)
            // (v2.1.43) Permit first (suspending, holds no
            // thread), then the blocking execute() on IO — at
            // most 12 poster fetches (16 priority icons/heroes)
            // block threads / use the wire at once.
            val fetched = (if (priority) iconSemaphore else fetchSemaphore).withPermit {
                withContext(Dispatchers.IO) {
                    fetchBytesOnce(appContext, fetchUrl, headers, forceNetwork, flight)
                }
            }
            httpCode = fetched.httpCode
            // The in-flight bytes reservation (taken in
            // fetchBytesOnce before the body was read) is
            // released on EVERY exit from here — success,
            // cancel, undecodable-retry and failure alike.
            try {
                val bytes = fetched.bytes
                    ?: return FetchOutcome(null, httpCode)
                // Nobody waits for this poster any more: skip
                // the decode CPU. Cacheable bytes are already
                // in the disk cache, so a scroll-back
                // re-decodes locally.
                if (flight.cancelled) return FetchOutcome(null, httpCode)
                val image = (if (priority) priorityDecodeSemaphore
                else decodeSemaphore)
                    .withPermit {
                        if (flight.cancelled) null
                        else withContext(Dispatchers.Default) {
                            decodeDownsampled(bytes, maxPx)
                        }
                    }
                if (image != null) {
                    memPut(cacheKey(memUrl, maxPx), image)
                    return FetchOutcome(image, httpCode)
                }
                if (flight.cancelled) return FetchOutcome(null, httpCode)
                // Undecodable bytes must not stay cached. The
                // response is already closed here, so OkHttp
                // can remove the entry (it will not remove
                // one whose cache editor is still open).
                // Retry from network once only when the bad
                // bytes came from cache — fresh undecodable
                // bytes would just repeat.
                evictDiskEntry(fetchUrl)
                if (fetched.fromCache && !forceNetwork) {
                    forceNetwork = true
                    continue
                }
                return FetchOutcome(null, httpCode)
            } finally {
                if (fetched.reservedMb > 0) {
                    inflightBytesSemaphore.release(fetched.reservedMb)
                }
            }
        }
    }

    private class FetchedBytes(
        val bytes: ByteArray?,
        val fromCache: Boolean,
        val httpCode: Int,
        // In-flight bytes budget held by [bytes] (1 MB
        // units); the caller releases it after decode.
        val reservedMb: Int = 0,
    )

    /** Blocking network fetch of the raw bytes (call on IO,
     * under the fetch permit). [url] is already normalized
     * (https) and CDN-sized. Decode happens afterwards under
     * the decode permit, never inside the fetch permit. */
    private fun fetchBytesOnce(
        appContext: Context,
        url: String,
        headers: Map<String, String>,
        forceNetwork: Boolean,
        flight: Flight,
    ): FetchedBytes {
        // (v2.1.34) Browser UA + Accept + provider poster headers
        // (Referer): hotlink-protected poster CDNs 403'd the bare
        // OkHttp request.
        val b = Request.Builder().url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36",
            )
            // (v2.1.43) Explicit decodable types only — no
            // image/* tail: it let CDNs serve AVIF/SVG, which
            // BitmapFactory cannot decode (grey forever).
            // (poster audit) AVIF joins Accept only where the
            // platform decoder really supports it (API 34+).
            .header(
                "Accept",
                if (avifDecodable) {
                    "image/avif,image/webp,image/jpeg,image/png,image/gif"
                } else {
                    "image/webp,image/jpeg,image/png,image/gif"
                },
            )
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
        val resp = executeRequest(appContext, b.build(), flight)
        return resp.use { resp ->
            if (!resp.isSuccessful) {
                return@use FetchedBytes(null, false, resp.code)
            }
            val fromCache = resp.cacheResponse != null
            val type = resp.header("Content-Type")
                ?.substringBefore(';')?.trim()?.lowercase()
            if (type == "image/avif" && !avifDecodable) {
                // (v2.6.5 perf) BitmapFactory cannot decode
                // AVIF below API 34: do not download the body
                // at all. Empty bytes route through the
                // undecodable path, so a cached entry is still
                // evicted/healed exactly as before.
                return@use FetchedBytes(ByteArray(0), fromCache, resp.code)
            }
            // (poster audit) image/svg+xml downloads (bounded
            // below): decodeDownsampled extracts a real raster
            // embedded in the SVG; pure vector stays grey.
            val body = resp.body
                ?: return@use FetchedBytes(null, fromCache, resp.code)
            val declared = body.contentLength()
            if (declared > MAX_POSTER_BYTES) {
                // (v2.6.5 perf) Known-doomed poster: the old
                // flow downloaded a full 8 MB before the cap
                // rejected it, holding the fetch permit the
                // whole time. Same grey placeholder, sooner,
                // and the lane frees for visible posters.
                return@use FetchedBytes(null, fromCache, resp.code)
            }
            // Reserve the in-flight bytes budget BEFORE
            // reading the body (declared size, or the full
            // 8 MB cap when undeclared), so fetched arrays
            // awaiting decode are globally bounded instead
            // of 28 lanes x 8 MB. Bounded wait, cancellation
            // aware; on timeout this poster takes the
            // placeholder/retry path rather than piling
            // bytes into a saturated heap. Holders always
            // progress: decode permits are independent of
            // this budget, and body reads are call-capped.
            val reserveMb = if (declared > 0) {
                ((declared + 1024L * 1024L - 1) /
                    (1024L * 1024L)).toInt().coerceAtLeast(1)
            } else {
                (MAX_POSTER_BYTES / (1024L * 1024L)).toInt()
            }
            val reserveDeadlineMs =
                System.currentTimeMillis() + 15_000L
            var reserved = false
            while (!reserved) {
                if (flight.cancelled ||
                    System.currentTimeMillis() > reserveDeadlineMs
                ) {
                    return@use FetchedBytes(null, fromCache, resp.code)
                }
                reserved = try {
                    inflightBytesSemaphore.tryAcquire(
                        reserveMb, 250L, TimeUnit.MILLISECONDS,
                    )
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@use FetchedBytes(null, fromCache, resp.code)
                }
            }
            try {
                var overflow = false
                val bytes = body.byteStream().use { stream ->
                    val buf = ByteArrayOutputStreamCapped(
                        MAX_POSTER_BYTES, declared,
                    )
                    val tmp = ByteArray(32768)
                    while (true) {
                        val n = stream.read(tmp)
                        if (n < 0) break
                        if (!buf.writeCapped(tmp, 0, n)) {
                            overflow = true
                            break
                        }
                    }
                    buf.toByteArray()
                }
                if (overflow) {
                    inflightBytesSemaphore.release(reserveMb)
                    FetchedBytes(null, fromCache, resp.code)
                } else {
                    // Caller releases after decode.
                    FetchedBytes(bytes, fromCache, resp.code, reserveMb)
                }
            } catch (t: Throwable) {
                inflightBytesSemaphore.release(reserveMb)
                throw t
            }
        }
    }

    /** execute() on the selected-DNS client, registered on the
     * flight so the last waiter leaving can abort it. A failed
     * lookup evicts that host's cached answer so the next
     * poster retries fresh; no silent switch to another
     * resolver (v2.5.2). */
    private fun executeRequest(
        appContext: Context,
        request: Request,
        flight: Flight,
    ): okhttp3.Response {
        val call = clientFor(appContext).newCall(request)
        flight.call = call
        if (flight.cancelled) call.cancel()
        return try {
            call.execute()
        } catch (e: Exception) {
            if (e is UnknownHostException) posterDns?.evict(request.url.host)
            // (DNS audit) Automatic: an answer that resolves
            // but cannot connect rotates the host to the
            // next resolver (posterDns is null in mode 9, so
            // the evict above never reached SmartDns).
            // Cancellations and lookup failures excluded.
            val dnsSignal = e is java.net.ConnectException ||
                e is javax.net.ssl.SSLException ||
                (e is java.net.SocketTimeoutException &&
                    e.message?.contains("connect", ignoreCase = true) == true)
            if (dnsSignal && dnsMode == 9 && !flight.cancelled) {
                SmartDns.noteConnectionFailure(
                    request.url.host,
                    sslFailure = e is javax.net.ssl.SSLException,
                )
            }
            throw e
        } finally {
            if (flight.call === call) flight.call = null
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

    /** D9 + (v2.1.29 P5): two-pass decode to the [maxPx] cap
     * (512 cards / 1200 hero+details).
     *
     * (v2.6.5 perf) inSampleSize alone is power-of-two only, so
     * the old decode landed anywhere in (cap/2, cap]: a w500
     * poster (500x750) became 250x375 for a ~345x483 card and a
     * w1280 backdrop became 640x360 for a ~1200px hero — both
     * upscaled on screen, visibly soft, and the reason CDN
     * downsizing alone would have lost quality. When the
     * sampled size would undershoot the cap by more than 20%
     * (10% for hero-size caps, where one decode is cheap next
     * to the network), decode one sample step less and let
     * BitmapFactory's density scaling land on the cap exactly
     * — the same exact-size result Coil/Glide produce, in the
     * decode pass itself. Near-cap sources keep the cheap
     * sampled decode unchanged. Bitmaps grow versus the old
     * undershoot (that is the sharpness); the larger memory
     * cache above is sized for it, and the LRU accounts real
     * allocation bytes either way. If a decoder ignored the
     * density scale the bitmap would simply be under 2x cap —
     * still correct, just larger in the LRU. */
    private fun decodeDownsampled(
        bytes: ByteArray,
        maxPx: Int,
        depth: Int = 0,
    ): ImageBitmap? {
        if (bytes.size > MAX_POSTER_BYTES) return null
        // (poster audit) SVG wrapper: decode its embedded real
        // raster poster; pure vector returns null (placeholder).
        // Depth-bounded and size-capped before the full
        // String copy: nested wrappers cannot recurse or
        // re-copy without limit.
        if (bytes.size > 4) {
            val head = String(
                bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8,
            ).trimStart('﻿', ' ', '\t', '\r', '\n')
            if (head.startsWith("<") &&
                (head.contains("<svg") || head.startsWith("<?xml"))
            ) {
                if (depth >= 1 || bytes.size > MAX_SVG_CHARS) return null
                val embedded = embeddedRasterBytes(
                    String(bytes, Charsets.UTF_8),
                ) ?: return null
                return decodeDownsampled(embedded, maxPx, depth + 1)
            }
        }
        val cap = maxPx.coerceIn(64, MAX_DIMENSION_PX)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        // Decompression-bomb header: a tiny file claiming
        // enormous dimensions must not reach the decoder.
        // Legit posters/backdrops are far inside these
        // bounds (3840x2160 = 8.3 MP of the 64 MP allowed).
        if (w > MAX_SOURCE_DIMENSION_PX ||
            h > MAX_SOURCE_DIMENSION_PX ||
            w.toLong() * h.toLong() > MAX_SOURCE_PIXELS
        ) return null
        val longEdge = maxOf(w, h)
        var sample = 1
        while (longEdge / sample > cap) sample *= 2
        val sampled = longEdge / sample
        val exactThreshold = if (cap >= 1024) cap * 9 / 10 else cap * 4 / 5
        val opts = BitmapFactory.Options().apply {
            if (sampled >= exactThreshold || sample == 1) {
                inSampleSize = sample
            } else {
                inSampleSize = sample / 2
                inDensity = longEdge / (sample / 2)
                inTargetDensity = cap
                inScaled = true
            }
        }
        var bitmap = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, opts,
        ) ?: return null
        // Verify the real output: if a decoder ignored the
        // density scale, the exact-size path could hand
        // back up to ~2x cap per edge (~4x the intended
        // allocation, retained in the memory cache).
        // Recycle and retry once with plain sampling
        // (long edge <= cap by construction); still
        // oversize means placeholder, never a giant bitmap.
        val maxLongEdge = cap + cap / 4
        val maxPixels = maxLongEdge.toLong() * maxLongEdge.toLong()
        fun oversize(b: android.graphics.Bitmap): Boolean =
            maxOf(b.width, b.height) > maxLongEdge ||
                b.width.toLong() * b.height.toLong() > maxPixels
        if (oversize(bitmap)) {
            bitmap.recycle()
            val plain = BitmapFactory.Options().apply {
                inSampleSize = sample
            }
            bitmap = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size, plain,
            ) ?: return null
            if (oversize(bitmap)) {
                bitmap.recycle()
                return null
            }
        }
        return bitmap.asImageBitmap()
    }

    /** L13: decodes a `data:image/...;base64,...` URL (avatar photo, <=20 KB)
     * to a small bitmap (max 256 px), or null on any failure. Synchronous —
     * call off the main thread. */
    fun decodeDataUrlImage(dataUrl: String): ImageBitmap? {
        return try {
            val comma = dataUrl.indexOf(',')
            if (!dataUrl.startsWith("data:image/") || comma < 0 ||
                dataUrl.length > MAX_AVATAR_DATA_URL_CHARS
            ) return null
            val bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
            decodeDownsampled(bytes, 256)
        } catch (t: Throwable) {
            null
        }
    }

    /** Byte sink that refuses to grow past [cap] (returns false
     * on overflow). Presized to the declared length (or 64 KB)
     * so a poster body is not copied through repeated doubling
     * growth from a 32-byte buffer. */
    private class ByteArrayOutputStreamCapped(
        private val cap: Long,
        declaredLength: Long = -1L,
    ) {
        private val out = java.io.ByteArrayOutputStream(
            if (declaredLength in 1..cap) declaredLength.toInt() else 64 * 1024,
        )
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
    var bitmap by remember(url, targetMaxPx, headersKey) {
        mutableStateOf(PosterLoader.peek(url, targetMaxPx, headers))
    }
    // D10: bounded retries (transient network/CDN hiccup;
    // the old 3 s wait left a grey card long after the CDN healed).
    var retryTick by remember(url, headersKey) { mutableStateOf(0) }
    LaunchedEffect(url, retryTick, headersKey, targetMaxPx, priority) {
        // (v2.1.28 Fix 3) No bitmap=null reset: a cached poster stays
        // painted while the (re)load runs — no placeholder flicker.
        if (bitmap != null && retryTick == 0) return@LaunchedEffect
        if (url.isNotBlank()) {
            val loaded = PosterLoader.load(context, url, targetMaxPx, headers, priority)
            // (v2.8.9) Two bounded retries for a visible card
            // (0.7 s, then 1.4 s): one retry left grey posters
            // on a transient CDN hiccup for the whole visit.
            // (poster audit) One last retry after 6 s: a WAF
            // cookie set by the blocked attempt, a DNS demotion
            // or a slow first connection heals on that scale,
            // and the old schedule then stayed grey until the
            // card left composition. Still bounded (3 retries,
            // visible card only), titles/feed never wait on it.
            if (loaded == null && retryTick < 3) {
                delay(if (retryTick < 2) 700L * (retryTick + 1) else 6_000L)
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
            synchronized(centeredIconCache) { centeredIconCache.getOrPut("$url@$targetMaxPx") { centerIconBitmap(rawBitmap) } }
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
// (engineering audit) Bounded: was an unbounded map that only grew.
private val centeredIconCache = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 128
}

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
