package com.lagradost.nicehttp

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface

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
 * (v2.4.4) IPv6 preferred, IPv4 fallback — owner's order: when the
 * connection has IPv6 the app must use IPv6 first; only when there
 * is no IPv6 does it use IPv4. OkHttp connects to DNS results in
 * list order and, on connect failure, retries the next address
 * (retryOnConnectionFailure, on by default), so ordering AAAA
 * results ahead of A results is the real mechanism: IPv6 first,
 * IPv4 still present as the fallback route.
 *
 * Guard: reordering only happens when the phone actually holds a
 * global (non-link-local) IPv6 address right now. On an IPv4-only
 * network the resolver order is returned untouched, so a stray AAAA
 * record can never stall a connect on a route that does not exist.
 * The interface check is cached for 30 s (lookups are hot).
 */
class Ipv6PreferredDns(
    private val delegate: Dns = Dns.SYSTEM,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = delegate.lookup(hostname)
        if (addresses.size < 2 || !deviceHasGlobalIpv6()) return addresses
        val (v6, rest) = addresses.partition { it is Inet6Address }
        if (v6.isEmpty() || rest.isEmpty()) return addresses
        return v6 + rest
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