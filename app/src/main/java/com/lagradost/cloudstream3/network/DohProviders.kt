package com.lagradost.cloudstream3.network

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/**
 * (v2.6.3) 5-minute DNS answer cache for the base client,
 * mirroring PosterImage's PosterCachedDns: OkHttp keeps no
 * DNS cache, so without this every feed/details/resolve
 * request paid a fresh DoH (or system) lookup round-trip.
 * Answers are returned in resolver order, unfiltered
 * (dual-stack parity); only successful non-empty answers
 * are cached, failures retry on the next request.
 */
class CachedDns(private val primary: Dns) : Dns {
    // (WiFi/mobile audit) Answers belong to the network
    // they were resolved on: SmartDns bumps its generation
    // on a debounced network change and this manual/system
    // cache drops old-network answers (5 min TTL otherwise
    // rode across WiFi<->mobile). Resolver choice exact.
    @Volatile private var seenGeneration: Long = -1L
    private val cache =
        ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()
    // Per-host single-flight WITHOUT holding a lock across the
    // network lookup: parallel first requests to one host share
    // one DoH lookup, and unrelated hosts never serialise behind
    // each other. (The 64-stripe lock shape made colliding hosts
    // queue behind a stranger's lookup on fresh state, when every
    // host is a first-time host.)
    private val inFlight =
        ConcurrentHashMap<String, CompletableFuture<List<InetAddress>>>()

    override fun lookup(hostname: String): List<InetAddress> {
        val generation =
            app.netlify.zaynplay.ui.home.SmartDns.networkGeneration.get()
        if (generation != seenGeneration) {
            seenGeneration = generation
            cache.clear()
        }
        cache[hostname]?.let { (ips, ts) ->
            if (System.currentTimeMillis() - ts < DNS_CACHE_MS) return ips
        }
        val mine = CompletableFuture<List<InetAddress>>()
        val existing = inFlight.putIfAbsent(hostname, mine)
        if (existing != null) {
            return try {
                // (v2.9.0) Bounded wait: a wedged first lookup
                // must not park every waiter on this host
                // forever (repo manifest legs hung with it).
                existing.get(10, java.util.concurrent.TimeUnit.SECONDS)
            } catch (e: java.util.concurrent.TimeoutException) {
                throw UnknownHostException(hostname).initCause(e)
            } catch (e: ExecutionException) {
                throw (e.cause as? UnknownHostException)
                    ?: UnknownHostException(hostname).initCause(e.cause)
            }
        }
        try {
            val ips = primary.lookup(hostname)
                .ifEmpty { throw UnknownHostException(hostname) }
            if (cache.size > 512) {
                // Evict the stalest slice, never everything:
                // clear-all made every host re-resolve at
                // once across a 35-provider fan-out.
                cache.entries.sortedBy { it.value.second }
                    .take(cache.size - 448)
                    .forEach { cache.remove(it.key) }
            }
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

    private companion object {
        const val DNS_CACHE_MS = 5L * 60L * 1000L
    }
}

/**
 * Based on https://github.com/tachiyomiorg/tachiyomi/blob/master/app/src/main/java/eu/kanade/tachiyomi/network/DohProviders.kt
 */

/** (DNS audit) Manual DoH with ONE bounded fallback: the
 * chosen resolver is tried first and exact while it answers;
 * only when it cannot answer at all (endpoint blocked/dead
 * on this ISP — owner evidence for Cloudflare) does system
 * DNS answer, so content arrives instead of never. The
 * system leg is caller-bounded (3 s): Dns.SYSTEM itself has
 * no timeout and a hanging ISP resolver previously stalled
 * the whole manual lookup behind it. */
class FallbackDns(
    private val primary: Dns,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        try {
            primary.lookup(hostname)
                .ifEmpty { throw UnknownHostException(hostname) }
        } catch (e: Exception) {
            app.netlify.zaynplay.ui.home.SmartDns
                .boundedSystemLookup(hostname, 3_000L)
        }
}

fun OkHttpClient.Builder.addGenericDns(url: String, ips: List<String>) = dns(
    CachedDns(
        FallbackDns(
        DnsOverHttps
            .Builder()
            // (v2.6.3) Dedicated bootstrap client, NOT build()
            // on this builder: build() inherited the base
            // client's CloudflareKiller interceptor (a DoH
            // query could be intercepted / WebView-solved),
            // its disk cache and dispatcher. Hard 3 s
            // timeouts, like PosterImage's bootstrap, so one
            // dead DoH endpoint cannot stall every lookup
            // for OkHttp's ~10 s defaults.
            .client(
                OkHttpClient.Builder()
                    .connectTimeout(3, TimeUnit.SECONDS)
                    .readTimeout(3, TimeUnit.SECONDS)
                    .writeTimeout(3, TimeUnit.SECONDS)
                    .callTimeout(3, TimeUnit.SECONDS)
                    .build()
            )
            .url(url.toHttpUrl())
            .bootstrapDnsHosts(
                ips.map { InetAddress.getByName(it) }
            )
            .build()
        )
    )
)

fun OkHttpClient.Builder.addGoogleDns() = (
        addGenericDns(
            "https://dns.google/dns-query",
            listOf(
                "8.8.4.4",
                "8.8.8.8"
            )
        ))

fun OkHttpClient.Builder.addCloudFlareDns() = (
        addGenericDns(
            "https://cloudflare-dns.com/dns-query",
            // https://www.cloudflare.com/ips/
            // (DNS audit) IPv4 bootstrap only: the IPv6
            // bootstrap hosts blackhole on broken-IPv6
            // routes and stall every lookup.
            listOf(
                "1.1.1.1",
                "1.0.0.1"
            )
        ))

// Commented out as it doesn't work
//fun OkHttpClient.Builder.addOpenDns() = (
//        addGenericDns(
//            "https://doh.opendns.com/dns-query",
//            // https://support.opendns.com/hc/en-us/articles/360038086532-Using-DNS-over-HTTPS-DoH-with-OpenDNS
//            listOf(
//                "208.67.222.222",
//                "208.67.220.220",
//                "2620:119:35::35",
//                "2620:119:53::53",
//            )
//        ))


fun OkHttpClient.Builder.addAdGuardDns() = (
        addGenericDns(
            "https://dns.adguard.com/dns-query",
            // https://github.com/AdguardTeam/AdGuardDNS
            listOf(
                // "Non-filtering"
                "94.140.14.140",
                "94.140.14.141",
            )
        ))

fun OkHttpClient.Builder.addDNSWatchDns() = (
    addGenericDns(
        "https://resolver2.dns.watch/dns-query",
        // https://dns.watch/
        listOf(
            "84.200.69.80",
            "84.200.70.40",
        )
    ))

fun OkHttpClient.Builder.addQuad9Dns() = (
    addGenericDns(
        "https://dns.quad9.net/dns-query",
        // https://www.quad9.net/service/service-addresses-and-features
        listOf(
            "9.9.9.9",
            "149.112.112.112",
        )
    ))

fun OkHttpClient.Builder.addDnsSbDns() = (
        addGenericDns(
            "https://doh.dns.sb/dns-query",
            //https://dns.sb/guide/
            listOf(
                "185.222.222.222",
                "45.11.45.11",
            )
        ))

fun OkHttpClient.Builder.addCanadianShieldDns() = (
        addGenericDns(
            "https://private.canadianshield.cira.ca/dns-query",
            //https://www.cira.ca/en/canadian-shield/configure/summary-cira-canadian-shield-dns-resolver-addresses/
            listOf(
                "149.112.121.10",
                "149.112.122.10",
            )
        ))
