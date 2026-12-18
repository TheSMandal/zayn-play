package com.lagradost.nicehttp

import okhttp3.Dns
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * (v2.5.0) IPv4 only — owner's order: IPv6 removed completely
 * because much content would not load over it. Every lookup
 * returns ONLY IPv4 (A) addresses, so OkHttp can never open an
 * IPv6 connection for feed, posters, providers, cloud, downloads
 * or the OkHttp player/probe paths, whatever the network offers.
 * This replaces the v2.4.4 IPv6-first and v2.4.9 fastest-family
 * ordering — do not re-add IPv6 ordering/learning without the
 * owner's order. A host with no IPv4 address fails honestly with
 * [UnknownHostException] instead of silently using IPv6.
 */
class Ipv4OnlyDns(
    private val delegate: Dns = Dns.SYSTEM,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val ipv4 = delegate.lookup(hostname).filter { it is Inet4Address }
        if (ipv4.isEmpty()) {
            throw UnknownHostException("No IPv4 address for $hostname")
        }
        return ipv4
    }
}

