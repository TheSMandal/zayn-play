package com.lagradost.nicehttp

import okhttp3.Call
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap

/**
 * (v0.2.2) DNS that tries a DNS-over-HTTPS resolver first and falls
 * back to the system resolver when DoH fails. Without this, a DoH
 * endpoint that is unreachable on the phone's network (or slow) makes
 * EVERY request fail — including the .cs3 downloads — while the
 * manifest fetches still look fine because they are served from the
 * OkHttp cache. Upstream CloudStream defaults to system DNS; our
 * default was Cloudflare DoH with no fallback at all.
 */
class FallbackDns(
    private val primary: Dns,
    private val fallback: Dns = Dns.SYSTEM,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        return try {
            primary.lookup(hostname)
        } catch (e: Exception) {
            fallback.lookup(hostname)
        }
    }
}

/**
 * (v2.4.9) fastest-family smart ordering — owner's order: whichever
 * of IPv6/IPv4 is faster must be used, switching automatically.
 * This replaces the v2.4.4 "all AAAA first" rule, which made loading
 * slower on networks where the IPv6 route is slow or dead: OkHttp
 * 4.12 connects sequentially in DNS list order, so every AAAA result
 * burned a connect timeout before the first IPv4 address was tried.
 *
 * Mechanism (no socket racing): real connect outcomes are learned
 * per host by [FastestFamilyEventListener] (EMA connect time per
 * family + last-failure time per family), and [Ipv6PreferredDns]
 * orders the next lookup for that host fastest-family-first,
 * INTERLEAVED one-by-one (v6,v4,v6,v4... or v4,v6,v4,v6...) so a
 * dead first family costs at most ONE connect timeout before the
 * other family is tried. IPv6 stays the tie-break preference: it
 * goes first unless IPv4 is proven clearly faster (>25%), the IPv6
 * family failed recently for this host, the device has no global
 * IPv6, or IPv6 is failing across many hosts right now (global
 * demotion, which ages out by itself so IPv6 is reprobed).
 */
internal object FastestFamily {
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

    /** Distinct hosts whose IPv6 connect failed recently (global demotion). */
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
            if (isV6) {
                recentV6FailureHosts.remove(host)
            } else {
                lastV4SuccessAtMs = now
            }
            trimIfNeeded(now)
        } catch (t: Throwable) {
            // Learning must never break a request.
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
            // Learning must never break a request.
        }
    }

    /** True = try IPv6 first for [host]; false = IPv4 first. */
    fun preferV6First(host: String, deviceHasV6: Boolean): Boolean {
        if (!deviceHasV6) return false
        val now = System.currentTimeMillis()
        val record = hosts[host]
        if (record != null) {
            val v6FailedRecently = now - record.lastFailureV6AtMs < FAILURE_MEMORY_MS &&
                record.lastFailureV6AtMs != 0L
            val v4FailedRecently = now - record.lastFailureV4AtMs < FAILURE_MEMORY_MS &&
                record.lastFailureV4AtMs != 0L
            // One family failed recently and the other did not:
            // the healthy family goes first for this host.
            if (v6FailedRecently && !v4FailedRecently) return false
            if (v4FailedRecently && !v6FailedRecently) return true
            val emaV4 = record.emaV4Ms
            val emaV6 = record.emaV6Ms
            if (emaV4 != null && emaV6 != null) {
                // Faster family first, but IPv4 must be >25% faster
                // to take the lead; near-equal keeps IPv6 first
                // (owner preference tie-break).
                return emaV4 >= emaV6 * 0.75
            }
            // Only one family measured so far (e.g. IPv4 known fast
            // at <300 ms, IPv6 never tried): still probe IPv6 first
            // once — interleaving bounds the cost to one connect
            // timeout, and without probing the faster family could
            // never be discovered.
        }
        // Global demotion: IPv6 failing on >=3 distinct hosts in the
        // last 5 min while IPv4 is succeeding means the IPv6 route
        // itself is broken right now — IPv4 first everywhere until
        // those failures age out, then IPv6 is reprobed automatically.
        if (now - lastV4SuccessAtMs < GLOBAL_WINDOW_MS && lastV4SuccessAtMs != 0L) {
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
internal fun <T> interleaveFamilies(first: List<T>, second: List<T>): List<T> {
    val out = ArrayList<T>(first.size + second.size)
    var i = 0
    while (i < first.size || i < second.size) {
        if (i < first.size) out.add(first[i])
        if (i < second.size) out.add(second[i])
        i++
    }
    return out
}

/**
 * (v2.4.9) Feeds real connect outcomes into [FastestFamily].
 * Wire [Factory] into root OkHttp builders only; clients derived
 * with newBuilder() inherit it. Never throws.
 */
class FastestFamilyEventListener : EventListener() {
    @Volatile
    private var connectStartNanos: Long = 0L

    @Volatile
    private var connectHost: String? = null

    @Volatile
    private var connectIsV6: Boolean = false

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        try {
            // With a proxy the address is the proxy's, not the
            // origin's — recording it would teach the wrong host.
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
            FastestFamily.recordSuccess(host, connectIsV6, elapsedMs)
        } catch (t: Throwable) {
            // Never break a request for bookkeeping.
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
            FastestFamily.recordFailure(host, connectIsV6)
        } catch (t: Throwable) {
            // Never break a request for bookkeeping.
        } finally {
            connectHost = null
        }
    }

    companion object Factory : EventListener.Factory {
        override fun create(call: Call): EventListener = FastestFamilyEventListener()
    }
}

/**
 * (v2.4.9) fastest-family smart ordering (class name kept from
 * v2.4.4 so every call site stays): orders AAAA/A results by the
 * family proven faster for this host — see [FastestFamily] — and
 * interleaves the two families so a dead first family costs at
 * most one connect timeout. IPv6 is still preferred when equal,
 * unknown, or only slightly slower; IPv4 leads when it is proven
 * >25% faster, when IPv6 failed recently for this host, when the
 * device holds no global IPv6 address, or during a global IPv6
 * outage (which reprobes automatically as failures age out).
 *
 * Guard: [deviceHasGlobalIpv6] (cached 30 s, lookups are hot)
 * decides whether IPv6 may lead at all — on an IPv4-only network
 * IPv4 goes first and IPv6 stays only as the interleaved fallback.
 */
class Ipv6PreferredDns(
    private val delegate: Dns = Dns.SYSTEM,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = delegate.lookup(hostname)
        if (addresses.size < 2) return addresses
        val (v6, rest) = addresses.partition { it is Inet6Address }
        if (v6.isEmpty() || rest.isEmpty()) return addresses
        return if (FastestFamily.preferV6First(hostname, deviceHasGlobalIpv6())) {
            interleaveFamilies(v6, rest)
        } else {
            interleaveFamilies(rest, v6)
        }
    }

    companion object {
        @Volatile
        private var cachedAtMs: Long = 0L

        @Volatile
        private var cachedHasIpv6: Boolean = false

        fun deviceHasGlobalIpv6(): Boolean {
            val now = System.currentTimeMillis()
            if (now - cachedAtMs < 30_000L) return cachedHasIpv6
            val found = try {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                var has = false
                while (!has && interfaces.hasMoreElements()) {
                    val iface = interfaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet6Address &&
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
            cachedHasIpv6 = found
            cachedAtMs = now
            return found
        }
    }
}

fun OkHttpClient.Builder.addGenericDns(url: String, ips: List<String>) = dns(
    Ipv6PreferredDns(FallbackDns(
        DnsOverHttps
            .Builder()
            .client(build())
            .url(url.toHttpUrl())
            .bootstrapDnsHosts(
                ips.map { InetAddress.getByName(it) }
            )
            .build()
    ))
)
