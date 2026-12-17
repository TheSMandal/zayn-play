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
        )
        return query.split("&").any { part ->
            part.substringBefore("=").lowercase() in signedKeys
        }
    }

    /** Request Cache-Control for a manifest fetch: "no-store" for signed
     * URLs (never serve from cache, never store — a cacheable error
     * response must not be replayed to the player), null otherwise. */
    fun cacheControlFor(url: String?): String? =
        if (isSignedUrl(url)) "no-store" else null

    /** Headers for one provider link: its Referer + link headers via
     * getAllHeaders(), copied into a fresh map. The copy matters: the
     * map getAllHeaders() returns must never be shared or mutated by a
     * caller, or one provider's headers could leak into the next link's
     * request. */
    fun headersFor(link: ExtractorLink): Map<String, String> =
        LinkedHashMap(link.getAllHeaders())

    /** Headers for a PlayLink (the snapshot ExoPlayer plays): the
     * link's Referer first, then the snapshot headers, deduped
     * case-insensitively on "referer" (the snapshot already contains the
     * Referer via getAllHeaders(), so a naive merge would send it twice). */
    fun headersForPlayLink(link: ZaynPlayer.PlayLink): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (link.referer.isNotBlank()) out["referer"] = link.referer
        for ((k, v) in link.headers) {
            if (k.equals("referer", ignoreCase = true)) continue
            out[k] = v
        }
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
    private val storedCookies = ConcurrentHashMap<String, Cookie>()

    val cookieInterceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        val url = request.url
        val now = System.currentTimeMillis()
        val matching = storedCookies.values.filter {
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
                    storedCookies["${cookie.domain}|${cookie.path}|${cookie.name}"] = cookie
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
