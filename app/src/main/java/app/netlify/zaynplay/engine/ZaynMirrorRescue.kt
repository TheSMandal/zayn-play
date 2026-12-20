package app.netlify.zaynplay.engine

import java.net.URI

/**
 * (v2.10.0 CNC child rescue) Pure URL-shape logic for the mirror
 * (CNC Verse inner: Netflix / Prime Video / Hotstar / Disney /
 * Marvel / Star Wars / Pixar) dead-child failure.
 *
 * Proven shape (owner phone log): the master on tv.imgcdn.kim
 * answers 200, but every absolute child variant host
 * (s22.makhi23.top, s88.nm-cdn23.top/s22.makhi23.top/...) answers
 * 404, identically for the nf / pv / hs families because they
 * share one loadLinks. Re-resolving deterministically re-mints
 * the same dead mirror (shared API-base cache), so recovery that
 * only re-resolves replays the failure. The escape route is the
 * alternate-host family other NetMirror implementations use:
 * the server number is stable, the domain rotates
 * (nm-cdn<N> <-> freecdn<N>), relay hosts embed the real host in
 * the path (host/path where path starts with another host), and
 * makhi1.top / makhi4.top relay a bare host.
 *
 * This object only GENERATES candidates and rewrites playlists.
 * Nothing here plays: ZaynEngine probes every candidate
 * (200 + #EXTM3U, same path+query+referer) and only a validated
 * winner is played, through ZaynPlayer's manifest-rewriting
 * DataSource so ABR survives. The trigger is shape/mirror based,
 * never a single inner's name.
 */
object ZaynMirrorRescue {

    /** One deterministic URL transform. [apply] of the winning
     * transform to every variant/rendition/segment URI is what
     * the player rewrites, so candidate generation and playlist
     * rewriting can never drift apart. */
    data class Transform(
        val label: String,
        val stripEmbeddedHost: Boolean = false,
        val swapCdnFamily: Boolean = false,
        val knownServerMap: Boolean = false,
        val relayHost: String? = null,
        val appendMasterQuery: Boolean = false,
        val refererOverride: String? = null,
        // Rescue-only hd=on cookie merge. The FIRST play is
        // CloudStream-exact (provider headers only, no invented
        // cookie); hd=on is a recovery variant, never the
        // default identity the CDN sees.
        val addHdCookie: Boolean = true,
    ) {
        val isIdentity: Boolean
            get() = !stripEmbeddedHost && !swapCdnFamily &&
                !knownServerMap && relayHost == null &&
                !appendMasterQuery && refererOverride == null &&
                !addHdCookie
    }

    /** Body classification for a manifest/child fetch. The
     * proven Hotstar failure is HTTP 200 with the plain-text
     * body "File Has been Removed." — status alone called it
     * alive/HTML and the ladder repeated probes per variant.
     * Classification is logged (never the body itself) so a
     * phone log proves removed-file vs HTML vs playlist. */
    enum class BodyClass {
        PLAYLIST, REMOVED_FILE, HTML, JSON, EMPTY, TEXT, TOO_LARGE,
    }

    fun classifyBody(body: String, tooLarge: Boolean = false): BodyClass {
        if (tooLarge) return BodyClass.TOO_LARGE
        val head = body.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (head.startsWith("#EXTM3U")) return BodyClass.PLAYLIST
        if (head.isBlank()) return BodyClass.EMPTY
        val lower = head.lowercase()
        // Short plain-text removed/deleted notices only: a
        // long page mentioning removal is HTML/TEXT, and a
        // playlist was already returned above.
        if (head.length <= 512 &&
            Regex("""\bfile\b[^.\n]{0,40}\b(removed|deleted)\b""")
                .containsMatchIn(lower)
        ) {
            return BodyClass.REMOVED_FILE
        }
        return when {
            lower.startsWith("<!doctype html") ||
                lower.startsWith("<html") ||
                head.startsWith("<") -> BodyClass.HTML
            head.startsWith("{") || head.startsWith("[") ->
                BodyClass.JSON
            else -> BodyClass.TEXT
        }
    }

    data class Candidate(val url: String, val transform: Transform)

    /** Hosts of the mirror CDN family. Shape trigger only: a
     * renamed inner still rescues, an unrelated provider whose
     * children merely 404 does not get host guessing. */
    fun isMirrorShapeUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val host = try { URI(url).host?.lowercase() } catch (e: Exception) { null }
            ?: return false
        return host.contains("makhi") || host.contains("nm-cdn") ||
            host.contains("freecdn") || host.contains("imgcdn") ||
            host == "net52.cc" || host.endsWith(".net52.cc")
    }

    private fun isHostLike(segment: String): Boolean {
        if (!segment.contains('.')) return false
        if (segment.contains(' ') || segment.contains('%')) return false
        val labels = segment.lowercase().split('.')
        if (labels.size < 2) return false
        if (labels.any { it.isEmpty() || !it.all { c -> c.isLetterOrDigit() || c == '-' } }) {
            return false
        }
        val tld = labels.last()
        return tld.length >= 2 && tld.all { it.isLetter() } &&
            labels.first().any { it.isLetter() }
    }

    /** Known stable server-number -> live domain mapping. The
     * server number survives domain rotation; s22's live domain
     * is s22.freecdn41.top (the makhi23/nm-cdn23 forms 404). */
    private fun knownMappedHost(host: String): String? {
        val m = Regex("^(s\\d+)\\..*").matchEntire(host.lowercase()) ?: return null
        return when (m.groupValues[1]) {
            "s22" -> "s22.freecdn41.top"
            else -> null
        }
    }

    private fun swappedHost(host: String): String? {
        val h = host.lowercase()
        Regex("^(s\\d+)\\.nm-cdn(\\d+)\\.(.+)$").matchEntire(h)?.let {
            return "${it.groupValues[1]}.freecdn${it.groupValues[2]}.${it.groupValues[3]}"
        }
        Regex("^(s\\d+)\\.freecdn(\\d+)\\.(.+)$").matchEntire(h)?.let {
            return "${it.groupValues[1]}.nm-cdn${it.groupValues[2]}.${it.groupValues[3]}"
        }
        return null
    }

    /** Apply [transform] to [url]. Returns the input unchanged
     * when the transform does not apply to this URL's shape
     * (relative segments already resolved against a rewritten
     * child, foreign hosts, non-http schemes). */
    fun apply(transform: Transform, url: String, masterUrl: String? = null): String {
        val uri = try { URI(url) } catch (e: Exception) { return url }
        val scheme = uri.scheme?.lowercase() ?: return url
        if (scheme != "http" && scheme != "https") return url
        var host = uri.host?.lowercase() ?: return url
        var path = uri.rawPath ?: ""
        val query = uri.rawQuery
        val fragment = uri.rawFragment

        if (transform.stripEmbeddedHost) {
            val segments = path.removePrefix("/").split("/", limit = 2)
            if (segments.size == 2 && isHostLike(segments[0])) {
                host = segments[0].lowercase()
                path = "/" + segments[1]
            }
        }
        if (transform.knownServerMap) {
            knownMappedHost(host)?.let { host = it }
        }
        if (transform.swapCdnFamily) {
            swappedHost(host)?.let { host = it }
        }
        if (transform.relayHost != null && host != transform.relayHost) {
            path = "/" + host + path
            host = transform.relayHost
        }
        var outQuery = query
        if (transform.appendMasterQuery && !masterUrl.isNullOrBlank()) {
            val masterQuery = try { URI(masterUrl).rawQuery } catch (e: Exception) { null }
            if (!masterQuery.isNullOrBlank() &&
                (outQuery.isNullOrBlank() || !outQuery.contains(masterQuery))
            ) {
                outQuery = if (outQuery.isNullOrBlank()) masterQuery
                else "$outQuery&$masterQuery"
            }
        }
        val portPart = if (uri.port > 0 && transform.relayHost == null &&
            !transform.stripEmbeddedHost
        ) ":${uri.port}" else ""
        return buildString {
            append(scheme).append("://").append(host).append(portPart)
            append(if (path.isEmpty()) "/" else path)
            if (!outQuery.isNullOrBlank()) append('?').append(outQuery)
            if (!fragment.isNullOrBlank()) append('#').append(fragment)
        }
    }

    /** Ordered candidate transforms for one child URL. Original
     * first (with hd=on headers it may simply work), then the
     * escape routes, cheapest/most-proven first. Duplicates
     * (transforms that do not change this URL) are dropped by
     * the caller via URL dedup. */
    fun transforms(): List<Transform> = listOf(
        // CloudStream-exact identity first: provider headers
        // only. hd=on is the second, rescue-only variant.
        Transform("original", addHdCookie = false),
        Transform("original+hd"),
        Transform("strip-embedded", stripEmbeddedHost = true),
        Transform("known-server", knownServerMap = true),
        Transform("strip+known", stripEmbeddedHost = true, knownServerMap = true),
        Transform("cdn-swap", swapCdnFamily = true),
        Transform("strip+swap", stripEmbeddedHost = true, swapCdnFamily = true),
        Transform("relay-makhi1", relayHost = "makhi1.top"),
        Transform("relay-makhi4", relayHost = "makhi4.top"),
        Transform("strip+relay-makhi1", stripEmbeddedHost = true, relayHost = "makhi1.top"),
        Transform("strip+relay-makhi4", stripEmbeddedHost = true, relayHost = "makhi4.top"),
        Transform("swap+relay-makhi1", swapCdnFamily = true, relayHost = "makhi1.top"),
        Transform("known+relay-makhi1", knownServerMap = true, relayHost = "makhi1.top"),
        Transform("original+master-token", appendMasterQuery = true),
        Transform("strip+master-token", stripEmbeddedHost = true, appendMasterQuery = true),
        Transform("known+master-token", knownServerMap = true, appendMasterQuery = true),
        Transform(
            "original+net52-referer",
            refererOverride = "https://net52.cc/",
        ),
        Transform(
            "strip+net52-referer",
            stripEmbeddedHost = true,
            refererOverride = "https://net52.cc/",
        ),
        Transform(
            "known+net52-referer",
            knownServerMap = true,
            refererOverride = "https://net52.cc/",
        ),
    )

    fun candidatesFor(childUrl: String, masterUrl: String): List<Candidate> {
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<Candidate>()
        for (t in transforms()) {
            val url = apply(t, childUrl, masterUrl)
            // Referer variants share the URL but differ in
            // headers, so dedup on url+referer, not url alone.
            val key = url + "|" + (t.refererOverride ?: "") +
                "|" + t.addHdCookie
            if (seen.add(key)) out.add(Candidate(url, t))
        }
        return out
    }

    /** Variant + rendition child URIs of a master playlist,
     * resolved absolute against [masterUrl]. Variant URIs are
     * the bare URI lines; rendition URIs ride URI="..." on
     * #EXT-X-MEDIA / #EXT-X-I-FRAME-STREAM-INF lines. */
    fun childUris(masterBody: String, masterUrl: String): Pair<List<String>, List<String>> {
        val variants = mutableListOf<String>()
        val renditions = mutableListOf<String>()
        val uriAttr = Regex("""URI="([^"]+)"""")
        for (raw in masterBody.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                if (line.startsWith("#EXT-X-MEDIA") ||
                    line.startsWith("#EXT-X-I-FRAME-STREAM-INF")
                ) {
                    uriAttr.find(line)?.groupValues?.get(1)?.let {
                        renditions.add(resolve(masterUrl, it))
                    }
                }
            } else {
                variants.add(resolve(masterUrl, line))
            }
        }
        return variants.distinct() to renditions.distinct()
    }

    fun resolve(baseUrl: String, child: String): String = try {
        URI(baseUrl).resolve(child).toString()
    } catch (e: Exception) {
        child
    }

    /**
     * Rewrite one playlist body: every URI line and URI="..."
     * attribute is resolved against [baseUrl] (the URL this
     * body was fetched from), transformed, and written back
     * absolute. Entries whose ORIGINAL resolved URI is in
     * [excludeUris] are dropped whole (a #EXT-X-STREAM-INF line
     * plus its URI line, or a #EXT-X-MEDIA line) so ABR can
     * never pick a variant the ladder proved dead. Relative
     * segment lines inside a child playlist resolve against
     * the rewritten child host, which is exactly the host that
     * validated.
     */
    fun rewritePlaylist(
        body: String,
        baseUrl: String,
        masterUrl: String,
        transform: Transform,
        excludeUris: Set<String> = emptySet(),
        isMasterBody: Boolean = false,
    ): String {
        // Child bodies were fetched from the already-rewritten
        // (validated) host: a relative segment resolves onto
        // that host and must NOT be transformed again (a swap
        // would flip freecdn back to the dead nm-cdn, a relay
        // would double-prepend). Only absolute URIs pointing
        // at a different (dead) host are transformed in child
        // bodies. Master bodies transform every URI, matching
        // exactly what the ladder validated.
        fun mapUri(written: String, resolved: String): String {
            if (isMasterBody) return apply(transform, resolved, masterUrl)
            val writtenHost = try { URI(written).host } catch (e: Exception) { null }
            if (writtenHost == null) return resolved
            val baseHost = try { URI(baseUrl).host } catch (e: Exception) { null }
            if (writtenHost.equals(baseHost, ignoreCase = true)) return resolved
            return apply(transform, resolved, masterUrl)
        }
        val uriAttr = Regex("""URI="([^"]+)"""")
        val lines = body.lines()
        val out = StringBuilder(body.length + 256)
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-STREAM-INF") -> {
                    val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                    val resolved = if (next.isNotEmpty() && !next.startsWith("#")) {
                        resolve(masterUrl, next)
                    } else {
                        null
                    }
                    if (resolved != null && resolved in excludeUris) {
                        i += 2 // drop tag + its URI line
                        continue
                    }
                    out.append(raw).append('\n')
                    if (resolved != null) {
                        out.append(mapUri(next, resolved)).append('\n')
                        i += 2
                        continue
                    }
                    i++
                }
                line.startsWith("#EXT-X-MEDIA") ||
                    line.startsWith("#EXT-X-I-FRAME-STREAM-INF") ||
                    line.startsWith("#EXT-X-KEY") ||
                    line.startsWith("#EXT-X-SESSION-KEY") ||
                    line.startsWith("#EXT-X-MAP") -> {
                    val m = uriAttr.find(raw)
                    if (m == null) {
                        out.append(raw).append('\n')
                    } else {
                        val resolved = resolve(baseUrl, m.groupValues[1])
                        val isRendition = line.startsWith("#EXT-X-MEDIA") ||
                            line.startsWith("#EXT-X-I-FRAME-STREAM-INF")
                        if (isRendition && resolve(masterUrl, m.groupValues[1]) in excludeUris) {
                            // Dead rendition: drop the whole line.
                        } else {
                            out.append(
                                raw.replaceRange(
                                    m.range,
                                    "URI=\"" + mapUri(m.groupValues[1], resolved) + "\"",
                                ),
                            ).append('\n')
                        }
                    }
                    i++
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    val resolved = resolve(baseUrl, line)
                    out.append(mapUri(line, resolved)).append('\n')
                    i++
                }
                else -> {
                    out.append(raw).append('\n')
                    i++
                }
            }
        }
        return out.toString()
    }
}
