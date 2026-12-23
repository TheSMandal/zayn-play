package com.lagradost.cloudstream3.network

import android.content.Context
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.mvvm.safe
import com.lagradost.nicehttp.Requests
import com.lagradost.nicehttp.ignoreAllSSLErrors
import okhttp3.Cache
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.Headers.Companion.toHeaders
import okhttp3.OkHttpClient
import org.conscrypt.Conscrypt
import java.io.File
import java.security.Security
import app.netlify.zaynplay.engine.EngineApp
import app.netlify.zaynplay.ui.home.SmartDns

// Backwards compatible constructor, mark as deprecated later
fun Requests.initClient(context: Context) {
    this.baseClient = buildDefaultClient(context)
}

/** Only use ignoreSSL if you know what you are doing*/
fun Requests.initClient(context: Context, ignoreSSL: Boolean = false) {
    this.baseClient = buildDefaultClient(context, ignoreSSL)
}


// Backwards compatible constructor, mark as deprecated later
fun buildDefaultClient(context: Context): OkHttpClient {
    return buildDefaultClient(context, false)
}

// (cache audit) ONE process-wide http_cache Cache, reused by every
// rebuilt client. initClient() runs on every MainActivity.onCreate
// plus DNS-change / settings-reset rebuilds, and each rebuild used to
// open a NEW OkHttp Cache on the same directory without closing the
// old one — OkHttp allows only one Cache per directory; concurrent
// instances corrupt the journal and the 50 MiB cap/eviction accounting
// stops being reliable. The DNS/SSL options still rebuild per call;
// only the disk cache (and its journal) is shared.
@Volatile
private var sharedHttpCache: Cache? = null

private fun sharedHttpCacheFor(context: Context): Cache =
    sharedHttpCache ?: synchronized(RequestsHelperLock) {
        sharedHttpCache ?: Cache(
            directory = File(context.applicationContext.cacheDir, "http_cache"),
            maxSize = 50L * 1024L * 1024L, // (v2.6.3) 50 MiB, upstream CloudStream parity (was 20 since v2.1.90)
        ).also {
            sharedHttpCache = it
            try { if (it.size() > it.maxSize()) it.evictAll() } catch (e: Exception) { }
            // (v2.3.0 CNC root fix) One-time eviction of the
            // shared http_cache: playback used to read this same
            // cache, and FORCE_CACHE plugin responses could store
            // a manifest error page that every Retry replayed.
            // Playback no longer uses it at all; clear the poison
            // once so feed/plugin traffic starts clean too.
            try {
                val prefs = context.applicationContext
                    .getSharedPreferences("zayn_cache_migration", Context.MODE_PRIVATE)
                if (!prefs.getBoolean("http_cache_evicted_v2300", false)) {
                    it.evictAll()
                    prefs.edit().putBoolean("http_cache_evicted_v2300", true).apply()
                }
            } catch (e: Exception) { }
        }
    }

private object RequestsHelperLock

/** (DNS audit) Automatic-mode transport feedback. A DNS
 * answer can resolve yet be unusable (blocked/geo-shifted
 * IPs): lookup success alone kept that resolver incumbent
 * forever while a manual DNS loaded the provider. On a
 * connect/SSL/connect-timeout failure — never a plain
 * lookup failure (the SmartDns chain already tried every
 * candidate) and never a cancellation — SmartDns evicts
 * the answer, demotes that candidate and rotates the host
 * to its best-known resolver, so the provider retry /
 * next provider switch uses a different DNS. Manual
 * modes are untouched:
 * the chosen resolver stays exact. */
private val smartDnsFeedback = okhttp3.Interceptor { chain ->
    try {
        chain.proceed(chain.request())
    } catch (e: java.io.IOException) {
        val dnsSignal = e is java.net.ConnectException ||
            e is javax.net.ssl.SSLException ||
            (e is java.net.SocketTimeoutException &&
                e.message?.contains("connect", ignoreCase = true) == true)
        if (dnsSignal && EngineApp.dnsMode == 9 &&
            !chain.call().isCanceled()
        ) {
            SmartDns.noteConnectionFailure(
                chain.request().url.host,
                sslFailure = e is javax.net.ssl.SSLException,
            )
        }
        throw e
    }
}

/** (cache audit) Evict every http_cache entry (Settings Clear cache).
 * The directory/journal stay — deleting the folder under the live
 * client is what cacheClear used to avoid by preserving http_cache,
 * which meant Clear cache never cleared the network cache at all. */
fun clearSharedHttpCache() {
    try {
        sharedHttpCache?.evictAll()
    } catch (e: Exception) {
    }
}

/** (v2.9.0 F19) Cache identity guard. OkHttp's disk cache keys
 * on URL (+Vary) only, so a response fetched with one
 * account's Authorization/Cookie could be replayed for another
 * account/profile hitting the same URL. Requests carrying
 * credentials are never stored and never served from cache;
 * responses setting cookies are likewise kept out. Public
 * provider/manifest traffic keeps the shared cache. Account
 * wipe additionally evicts everything (EngineStore). */
private val credentialCacheGuard = okhttp3.Interceptor { chain ->
    val request = chain.request()
    val credentialed = request.header("Authorization") != null ||
        request.header("Cookie") != null
    val effective = if (credentialed) {
        request.newBuilder()
            .cacheControl(okhttp3.CacheControl.Builder().noStore().build())
            .build()
    } else {
        request
    }
    val response = chain.proceed(effective)
    if (credentialed || response.header("Set-Cookie") != null) {
        response.newBuilder()
            .header("Cache-Control", "no-store")
            .removeHeader("Expires")
            .build()
    } else {
        response
    }
}

// Phase 1: reuse the warm client when DNS mode + SSL mode are
// unchanged. Rebuilding reset the 5-per-host dispatcher cap, cold
// connection pool and DNS cache on every onCreate / same-mode
// settings write. Cache semantics, interceptors and headers are
// identical; a real DNS change still builds fresh (old client is
// left to expire, never shut down under in-flight calls).
private val builtClients = HashMap<Pair<Int, Boolean>, OkHttpClient>()

/** Only use ignoreSSL if you know what you are doing*/
private val poolEvictListener: () -> Unit = {
    // (WiFi/mobile audit) Pooled sockets are bound to the
    // old network; evict on change. Derived clients
    // (downloads/updater/player OkHttp) share this pool.
    synchronized(RequestsHelperLock) {
        builtClients.values.forEach {
            try { it.connectionPool.evictAll() } catch (e: Exception) { }
        }
    }
}

fun buildDefaultClient(context: Context, ignoreSSL: Boolean = false): OkHttpClient {
    // Monitor runs in every DNS mode so manual caches/pools
    // invalidate on network change too.
    SmartDns.init(context)
    SmartDns.addNetworkChangeListener(poolEvictListener)
    val dns = EngineApp.dnsMode
    synchronized(RequestsHelperLock) {
        builtClients[dns to ignoreSSL]?.let { return it }
    }
    safe { Security.insertProviderAt(Conscrypt.newProvider(), 1) }

    val baseClient = OkHttpClient.Builder()
        .addInterceptor(smartDnsFeedback)
        .addInterceptor(credentialCacheGuard)
        .addInterceptor(CloudflareKiller()) // (v2.1.93) real CF bypass for mirror providers
        .followRedirects(true)
        .followSslRedirects(true)
        // (v2.5.8 audit) OkHttp/CloudStream default: 5 requests
        // per host. The raised 16 let feed/enrichment floods
        // saturate one host (and the shared connection pool)
        // against resolve/playback traffic to the same host.
        // Total cap stays the 64 default.
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 5 })
        // (v2.9.1 speed) 16 idle keep-alive connections for
        // 5 min (OkHttp default pool is 5 idle): feed
        // sections, search fan-out and resolve span many
        // hosts, and an evicted idle connection meant a
        // fresh TCP+TLS handshake on the next request to a
        // host just used. Per-host request cap above is
        // unchanged; derived clients (player/probe/download
        // newBuilder) share this pool as before. Poster
        // client already keeps its own 24-idle pool.
        .connectionPool(
            okhttp3.ConnectionPool(16, 5, java.util.concurrent.TimeUnit.MINUTES),
        )
        .apply {
            if (ignoreSSL) {
                ignoreAllSSLErrors()
            }
        }
        .cache(
            // Note that you need to add a ResponseInterceptor to make this 100% active.
            // The server response dictates if and when stuff should be cached.
            // (cache audit) Shared instance — see sharedHttpCacheFor above.
            sharedHttpCacheFor(context)
        ).apply {
            when (dns) {
                // (v2.8.9) Smart DNS Automatic: one shared
                // per-host resolver for secure + insecure
                // clients (same instance, same scores).
                9 -> {
                    SmartDns.init(context)
                    dns(SmartDns)
                }
                1 -> addGoogleDns()
                2 -> addCloudFlareDns()
//                3 -> addOpenDns()
                4 -> addAdGuardDns()
                5 -> addDNSWatchDns()
                6 -> addQuad9Dns()
                7 -> addDnsSbDns()
                8 -> addCanadianShieldDns()
                // 0/None = system DNS exactly as CloudStream:
                // resolver order untouched (IPv6 + IPv4
                // dual-stack, v2.5.7 owner order). (v2.6.3)
                // Only a 5-minute answer cache wraps it, like
                // PosterImage's: OkHttp keeps no DNS cache, so
                // every request otherwise paid a fresh lookup.
                // (DNS audit) Caller-bounded at 5 s: the OS
                // resolver has no timeout of its own.
                else -> dns(
                    CachedDns(object : okhttp3.Dns {
                        override fun lookup(hostname: String) =
                            SmartDns.boundedSystemLookup(
                                hostname, 5_000L,
                            )
                    }),
                )
            }
        }
        // Needs to be build as otherwise the other builders will change this object
        .build()
    synchronized(RequestsHelperLock) {
        // Single-entry per SSL mode: drop the stale-DNS client.
        builtClients.keys.removeAll { it.second == ignoreSSL }
        builtClients[dns to ignoreSSL] = baseClient
    }
    return baseClient
}

private val DEFAULT_HEADERS = mapOf("user-agent" to USER_AGENT)

/**
 * Set headers > Set cookies > Default headers > Default Cookies
 * TODO REMOVE AND REPLACE WITH NICEHTTP
 */
fun getHeaders(
    headers: Map<String, String>,
    cookie: Map<String, String>
): Headers {
    val cookieMap =
        if (cookie.isNotEmpty()) mapOf(
            "Cookie" to cookie.entries.joinToString(" ") {
                "${it.key}=${it.value};"
            }) else mapOf()
    val tempHeaders = (DEFAULT_HEADERS + headers + cookieMap)
    return tempHeaders.toHeaders()
}