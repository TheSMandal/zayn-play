package app.netlify.zaynplay.engine

import com.lagradost.cloudstream3.utils.ExtractorLink
import okhttp3.Cookie
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap

/**
 * (v1.0.13 P3-C) Header manager — the ONE place that builds request
 * headers per provider/link. Every request shape that talks to a
 * provider's CDN goes through here, so the probe/validator and the
 * ExoPlayer MediaSource path can never drift apart:
 *
 *  - probe/validator: [headersFor] (ZaynEngine probePlayable /
 *    validateManifestLink / measureTtfb)
 *  - ExoPlayer: [headersForPlayLink] (ZaynPlayer.play, applied as
 *    setDefaultRequestProperties on the per-link OkHttpDataSource)
 *
 * Per-provider isolation is STRUCTURAL: a header map is built ONLY from
 * the link it belongs to (its own Referer + its own link headers via
 * getAllHeaders()), copied into a fresh map — never from a shared or
 * previously-built map. [isIsolated] is the runtime check for the one
 * case structure cannot rule out: a provider plugin handing back
 * another provider's Referer/headers. The engine runs it when it builds
 * headers for a link from a different source than the previous link and
 * logs a WARNING (never blocks play — two providers on the same site
 * may legitimately share a Referer).
 *
 * (v1.0.13 P3-B) Signed-URL request policy lives here too: [isSignedUrl]
 * recognises a signed URL (an `in=` query token and/or a
 * `::<epoch-seconds>::` token segment) and [cacheControlFor] returns
 * "no-store" for it, so a cacheable error response can never be replayed.
 * No token value is ever logged from this file.
 */
object ZaynHeaderManager {

    /** True when the URL carries a signed query token (`in=...`) and/or a
     * `::<epoch-seconds>::` token segment (INVESTIGATION-4 §5.1). */
    fun isSignedUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (Regex("::\\d{9,11}::").containsMatchIn(url)) return true
        // (v2.1.45 MovieBoxIN 429) `sign=`/`t=` links were not
        // recognised as signed, so the ranged probe spent server
        // quota before play and the dead links were cached as
        // reusable. Recognise the common signed-query keys.
        val query = url.substringAfter("?", "").substringBefore("#")
        if (query.isBlank()) return false
        val signedKeys = setOf(
            "in", "sign", "signature", "token", "auth", "expires",
            "t", "exp", "expiry", "hash",
            "x-amz-signature", "x-amz-credential", "x-goog-signature",
            // (v2.6.1) More signed shapes the probe/TTFB used to
            // fetch (and burn) because they were not recognised:
            // Akamai hdnts/hdnea, CloudFront policy/key-pair-id,
            // and the common sig/key/authkey/verify/secure/st/e/
            // download_token/access_token family.
            "sig", "key", "authkey", "hdnts", "hdnea", "verify",
            "secure", "st", "e", "download_token", "access_token",
            "policy", "key-pair-id",
        )
        // (engineering audit) Generic short keys (t/e/key/st) also
        // appear as ordinary params; require a plausible token
        // length for those so unsigned URLs are not misclassified
        // (probe/TTFB skipped, cache excluded). Specific signed
        // keys match at any length.
        val genericKeys = setOf("t", "e", "key", "st")
        return query.split("&").any { part ->
            val k = part.substringBefore("=").lowercase()
            val v = part.substringAfter("=", "")
            k in signedKeys && (k !in genericKeys || v.length >= 6)
        }
    }

    /** Request Cache-Control for a manifest fetch: signed URLs get
     * "no-cache, no-store", null otherwise. (v2.3.0) Plain
     * "no-store" was not enough: in OkHttp it prevents STORING a
     * response but does NOT prevent SERVING a cached one, so a
     * poisoned error page already in the shared http_cache was
     * replayed on every Retry. "no-cache" forces the network. */
    fun cacheControlFor(url: String?): String? =
        if (isSignedUrl(url)) "no-cache, no-store" else null

    /** (v2.3.0) CNC Verse inner (mirror) provider names — the
     * same set ZaynEngine.MIRROR_PROVIDER_NAMES uses. The player
     * path needs it to apply CloudStream parity for these links:
     * system DNS (Cronet in CloudStream never uses the app DoH),
     * no child-token re-attach (CloudStream resolves children
     * untouched), no stale cross-play cookies. */
    private val mirrorSourceNames = setOf(
        "Netflix", "Prime Video", "Hotstar", "Disney",
        "Marvel", "Star Wars", "Pixar",
    )

    fun isMirrorSource(source: String?): Boolean =
        source != null && source in mirrorSourceNames

    /** True when this link must play with the CloudStream-parity
     * network identity: mirror provider or signed URL. */
    fun needsParityNetwork(source: String?, url: String?): Boolean =
        isMirrorSource(source) || isSignedUrl(url)

    /** Headers for one provider link: its Referer + link headers via
     * getAllHeaders(), copied into a fresh map. The copy matters: the
     * map getAllHeaders() returns must never be shared or mutated by a
     * caller, or one provider's headers could leak into the next link's
     * request. */
    /** (v2.10.0 CNC child rescue) Mirror child/segment hosts
     * gate on Referer + Cookie hd=on: the plugin sets only the
     * referer, and other NetMirror implementations prove the
     * child answers 404 without hd=on and 200 with it. Merge,
     * never clobber: a provider Cookie keeps every pair it sent,
     * hd=on is appended only when no hd pair exists. RESCUE
     * ONLY: CloudStream sends no hd=on and plays the same CNC
     * title, so the first play/probe identity is provider
     * headers only (headersFor/headersForPlayLink add
     * nothing); the engine rescue applies this merge only to
     * ladder variants whose Transform.addHdCookie is set, and
     * the winner's validated headers ride to the player. */
    fun withMirrorHdCookie(headers: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap(headers)
        val cookieKey = out.keys.firstOrNull { it.equals("cookie", ignoreCase = true) }
        val existing = cookieKey?.let { out[it] } ?: ""
        val hasHd = existing.split(';').any {
            it.substringBefore('=').trim().equals("hd", ignoreCase = true)
        }
        if (!hasHd) {
            out[cookieKey ?: "Cookie"] =
                if (existing.isBlank()) "hd=on" else "$existing; hd=on"
        }
        return out
    }

    fun headersFor(link: ExtractorLink): Map<String, String> {
        // CloudStream parity: provider headers ONLY (referer +
        // link.headers via getAllHeaders). No invented hd=on
        // cookie on the first play/probe — CloudStream sends
        // none and plays the same CNC title, so Zayn's first
        // identity must be identical. hd=on survives only as
        // an explicit rescue-ladder variant
        // (ZaynMirrorRescue.Transform.addHdCookie).
        return LinkedHashMap(link.getAllHeaders())
    }

    /** Headers for a PlayLink (the snapshot ExoPlayer plays).
     * (v2.3.0) CloudStream semantics (CS3IPlayer createVideoSource:
     * refererMap + link.headers): a referer inside the headers map
     * WINS over the referer field, and a blank field must never
     * drop the map's referer. The old merge did the opposite —
     * field first, map referer skipped — so a link whose real
     * referer lived only in the map played with NO referer. */
    fun headersForPlayLink(link: ZaynPlayer.PlayLink): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((k, v) in link.headers) {
            // First referer key wins; never send it twice.
            if (k.equals("referer", ignoreCase = true) &&
                out.keys.any { it.equals("referer", ignoreCase = true) }
            ) continue
            out[k] = v
        }
        if (link.referer.isNotBlank() &&
            out.keys.none { it.equals("referer", ignoreCase = true) }
        ) {
            out["referer"] = link.referer
        }
        // CloudStream parity (see headersFor): no invented
        // hd=on here. A rescue winner already carries hd=on
        // inside its validated headerOverrides, so the player
        // still sends exactly what the probe validated.
        return out
    }

    /** (v1.0.13 P4-A) Re-attach the top-level URL's query (the signed
     * token) to a resolved child URL that carries none. RFC 3986 drops
     * the query on relative resolution, so a child resolved from a
     * signed master URL loses `?in=...` unless it is put back here.
     * SAME RULE as ZaynEngine.reattachToken (validator's own fetches)
     * — the two MUST stay identical; this copy serves ExoPlayer's
     * child/segment requests at play time via
     * ZaynPlayer.TokenReattachingDataSource, the engine copy serves
     * the validator's child probes. A child URL that already carries
     * a query is never touched, and a top URL with no query changes
     * nothing. */
    fun reattachToken(topUrl: String, childUrl: String): String {
        if (childUrl.contains("?")) return childUrl
        // (v2.1.29 E-48) Never leak the signed query to another host:
        // an absolute child URL on a different host gets no token.
        val topHost = try { java.net.URI(topUrl).host } catch (e: Exception) { null }
        val childHost = try { java.net.URI(childUrl).host } catch (e: Exception) { null }
        if (childHost != null && topHost != null && !childHost.equals(topHost, ignoreCase = true)) {
            return childUrl
        }
        val query = topUrl.substringAfter("?", "").substringBefore("#")
        if (query.isEmpty()) return childUrl
        val hashIdx = childUrl.indexOf('#')
        return if (hashIdx >= 0) {
            childUrl.substring(0, hashIdx) + "?" + query + childUrl.substring(hashIdx)
        } else {
            "$childUrl?$query"
        }
    }

    /**
     * (v2.1.87 playback audit) Cookie capture/replay for the player
     * and probe clients. There was NO cookie jar anywhere: a CDN
     * that sets a session cookie on the manifest/redirect and
     * demands it on segments (or on the next mirror) 403'd every
     * segment while other players, which keep cookies, played.
     * This is an interceptor, NOT OkHttp's CookieJar, on purpose:
     * BridgeInterceptor REPLACES the request's Cookie header with
     * the jar's, which would silently drop a provider-supplied
     * Cookie header. Here a provider Cookie always stays; stored
     * cookies only fill in names the provider did not send.
     * Cookies are matched with OkHttp's own Cookie.matches
     * (domain/path/secure/expiry), kept in memory only, capped.
     */
    private val storedCookies = ConcurrentHashMap<String, Pair<Cookie, Long>>()

    /** (v2.3.0) Drop stored cookies for one host at play start.
     * The store is process-wide and captures Set-Cookie from ANY
     * probe/player response — including WAF error pages — so a
     * bad session cookie set by a failed attempt was replayed on
     * every retry, a self-sustaining block loop CloudStream
     * (Cronet-scoped cookies) never has. Clearing per play keeps
     * the within-play manifest→segment session flow and removes
     * the cross-play poison. */
    fun clearCookiesForHost(host: String?) {
        clearCookiesForHosts(listOfNotNull(host))
    }

    /** Drop stored cookies for [hosts] captured BEFORE
     * [capturedBeforeMs] (default: all). Child-host variant
     * for mirror rescue: a stale session cookie captured by
     * the failed play must not replay into rescue probes,
     * while a cookie the fresh master response just set
     * (captured after rescue start) is preserved. Provider
     * Cookie headers are untouched — they live in the header
     * map, not this store. Returns how many were dropped. */
    fun clearCookiesForHosts(
        hosts: Collection<String>,
        capturedBeforeMs: Long = Long.MAX_VALUE,
    ): Int {
        val wanted = hosts.map { it.lowercase() }
            .filter { it.isNotBlank() }.toSet()
        if (wanted.isEmpty()) return 0
        var dropped = 0
        storedCookies.entries.removeAll { (key, value) ->
            val domain = key.substringBefore('|').lowercase()
            val hostMatch = wanted.any { h ->
                domain == h || h.endsWith(".$domain") ||
                    domain.endsWith(".$h")
            }
            (hostMatch && value.second < capturedBeforeMs)
                .also { if (it) dropped++ }
        }
        return dropped
    }

    val cookieInterceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        val url = request.url
        val now = System.currentTimeMillis()
        val matching = storedCookies.values.map { it.first }.filter {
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
            if (extra.isEmpty()) {
                request
            } else {
                request.newBuilder()
                    .header(
                        "Cookie",
                        if (existing.isBlank()) extra else "$existing; $extra",
                    )
                    .build()
            }
        }
        val response: Response = chain.proceed(outgoing)
        try {
            val setCookies = response.headers("Set-Cookie")
            if (setCookies.isNotEmpty()) {
                if (storedCookies.size > 256) storedCookies.clear()
                for (header in setCookies) {
                    val cookie = Cookie.parse(url, header) ?: continue
                    storedCookies["${cookie.domain}|${cookie.path}|${cookie.name}"] =
                        cookie to System.currentTimeMillis()
                }
            }
        } catch (e: Exception) {
            // Cookie capture must never break a segment fetch.
        }
        response
    }

    /** Per-provider isolation check: [candidateHeaders] (for one
     * provider's link) must not carry [otherHeaders]' (another
     * provider's) Referer, Authorization or Cookie. Returns false when
     * the candidate's Referer equals the other's Referer, or when a
     * sensitive header value is identical — either is a cross-provider
     * leak. Two links from the SAME provider legitimately share headers;
     * only ever compare across providers. */
    fun isIsolated(
        candidateHeaders: Map<String, String>,
        otherHeaders: Map<String, String>,
    ): Boolean {
        val candReferer = candidateHeaders.entries
            .firstOrNull { it.key.equals("referer", ignoreCase = true) }?.value
        val otherReferer = otherHeaders.entries
            .firstOrNull { it.key.equals("referer", ignoreCase = true) }?.value
        if (candReferer != null && otherReferer != null && candReferer == otherReferer) return false
        for ((k, v) in candidateHeaders) {
            val lk = k.lowercase()
            if (lk == "authorization" || lk == "cookie") {
                val ov = otherHeaders.entries
                    .firstOrNull { it.key.equals(k, ignoreCase = true) }?.value
                if (ov != null && ov == v) return false
            }
        }
        return true
    }
}
