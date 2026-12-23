package com.lagradost.cloudstream3.network

import android.webkit.CookieManager
import app.netlify.zaynplay.engine.EngineLogger
import com.lagradost.cloudstream3.mvvm.safe
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * (v2.1.93) Real Cloudflare bypass, ported from upstream
 * CloudStream (GPL-3.0, backend already vendored): on a CF
 * challenge (403/503 from cloudflare) solve in a WebView with the
 * default WebView UA, harvest cf_clearance from CookieManager,
 * replay the original request once with those cookies + the same
 * UA (cf_clearance is UA+IP bound), and replay saved cookies on
 * later requests to that host. Previously this was a pass-through
 * stub, so CNC Verse mirror providers (Netflix/Hotstar/Prime/
 * Disney via NewTV) got raw challenge HTML at loadLinks and
 * returned zero links while every other provider played.
 * Host-scoped single-flight: concurrent challenges on one host
 * share one solve.
 */
class CloudflareKiller : Interceptor {
    companion object {
        const val TAG = "CloudflareKiller"
        private val ERROR_CODES = listOf(403, 503)
        private val CLOUDFLARE_SERVERS = listOf("cloudflare-nginx", "cloudflare")
        // (v2.11.2 F5) Solve queues are bounded semaphores, not
        // monitors: a waiter used to block in synchronized()
        // indefinitely (cancellation and OkHttp call timeouts
        // cannot interrupt a monitor wait), so a queue of
        // challenged hosts serialised at up to 25-60 s each and
        // looked like a hang. Waiters now give up after a bounded
        // wait and return the real challenge response; the solve
        // itself, cooldown and recheck semantics are unchanged.
        private val solveLocks = ConcurrentHashMap<String, Semaphore>()
        // (v2.1.94) One WebView solve at a time process-wide, and a
        // host whose solve just failed is not re-solved for a while:
        // plain 403s from Cloudflare-fronted CDNs (hotlink/geo/WAF)
        // used to each block a dispatcher thread in a 60 s WebView
        // solve, starving feed/details/poster traffic app-wide.
        private val globalSolveLock = Semaphore(1, true)
        private val failedSolveUntil = ConcurrentHashMap<String, Long>()
        private const val FAILED_SOLVE_COOLDOWN_MS = 5L * 60L * 1000L
        private val CHALLENGE_MARKERS = listOf(
            "just a moment", "challenge-platform", "cf-challenge",
            "_cf_chl", "cf_chl_opt", "attention required",
        )
        private val MEDIA_EXTENSIONS = listOf(
            ".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif", ".svg",
            ".mp4", ".mkv", ".webm", ".m3u8", ".ts", ".mp3", ".css",
            ".woff", ".woff2", ".ttf",
        )
        // Process-wide saved cookies: killer instances are created
        // per client rebuild / per plugin, the clearance must
        // survive them.
        val savedCookies: MutableMap<String, Map<String, String>> = ConcurrentHashMap()
        // (v2.8.9) Hosts whose clearance WE solved. expireClearance
        // must never delete a plugin's own cf_clearance (its
        // bypass state lives in the same CookieManager): only a
        // clearance this killer minted may be expired by it.
        val ownSolvedHosts: MutableSet<String> =
            java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

        // (v2.1.97) CNC regression fix: the mirror host (net89.cc)
        // answers loadLinks with a BARE Cloudflare 403 whose whole
        // body is "Your request was blocked." — no cf-mitigated
        // header, no challenge markers (verified live). v2.1.94's
        // marker-only detection therefore never ran the bypass
        // that made v2.1.93 play, and CNC Verse stopped playing
        // again. A bare CF 403/503 is treated as a challenge ONLY
        // while a link resolution (Play / download) is running:
        // the user is waiting on that one solve, while feed,
        // details and poster traffic keep the strict v2.1.94
        // detection and can never be starved by WebView solves.
        private val linkResolveDepth = AtomicInteger(0)

        // (v2.2.0) Deep-research CNC fix: CloudStream's
        // buildDefaultClient has NO CloudflareKiller interceptor
        // at all, and the CNC Verse v117 dex references neither
        // CloudflareKiller nor WebViewResolver — the plugin runs
        // its OWN bypass (UtilsKt.bypass/newCookie, cf_clearance
        // + timestamp in its prefs, CookieManager). Zayn Play's
        // base-client killer (added v2.1.93) therefore sits in
        // front of a flow CloudStream never intercepts: on the
        // mirror probe / bypass requests it closed the bare-403
        // response (discarding the Set-Cookie headers the plugin
        // flow reads), blocked the leg in a 60 s WebView solve,
        // and replayed with the WebView UA over the plugin's
        // crafted headers. For providers with their own bypass
        // (CNC mirror family) the killer now passes requests
        // through untouched during link resolution — exact
        // CloudStream parity — while other providers keep the
        // v2.1.97 bare-403 solve.
        private val pluginOwnBypassDepth = AtomicInteger(0)

        suspend fun <T> withLinkResolve(
            pluginOwnBypass: Boolean = false,
            block: suspend () -> T,
        ): T {
            linkResolveDepth.incrementAndGet()
            if (pluginOwnBypass) pluginOwnBypassDepth.incrementAndGet()
            try {
                return block()
            } finally {
                if (pluginOwnBypass) pluginOwnBypassDepth.decrementAndGet()
                linkResolveDepth.decrementAndGet()
            }
        }

        /** (v2.2.9) WebView clearance cookies for a stream
         * host, for malformed-manifest variant recovery. The
         * plugin's own bypass stores cf_clearance here; the
         * player path never read it before. */
        fun webViewCookiesFor(url: String): String? = try {
            CookieManager.getInstance()?.getCookie(url)
        } catch (e: Exception) {
            null
        }

        fun parseCookieMap(cookie: String): Map<String, String> {
            return cookie.split(";").associate {
                // (v2.5.8 audit) Split on the FIRST '=' only:
                // cookie values may contain '=' and were
                // truncated at the second one.
                val split = it.split("=", limit = 2)
                (split.getOrNull(0)?.trim() ?: "") to (split.getOrNull(1)?.trim() ?: "")
            }.filter { it.key.isNotBlank() && it.value.isNotBlank() }
        }
    }

    fun getCookieHeaders(url: String): Headers {
        val userAgentHeaders = WebViewResolver.webViewUserAgent?.let {
            mapOf("user-agent" to it)
        } ?: emptyMap()
        return getHeaders(userAgentHeaders, savedCookies[URI(url).host] ?: emptyMap())
    }

    override fun intercept(chain: Interceptor.Chain): Response = runBlocking {
        val request = chain.request()
        // (v2.2.0) Plugin-own-bypass resolve (CNC mirror family):
        // untouched pass-through, as in CloudStream where the
        // base client carries no killer. See companion note.
        if (pluginOwnBypassDepth.get() > 0) {
            return@runBlocking chain.proceed(request)
        }
        // (v2.3.0) Mirror-family hosts pass through in EVERY
        // phase, not only inside link resolution. Feed/details/
        // search traffic to these hosts still went through the
        // killer: saved-cookie replay overwrote the UA and a
        // failed replay EXPIRED cf_clearance in CookieManager —
        // deleting the plugin's own bypass state before the
        // protected resolve even started. Hosts are the proven
        // ones from the owner log / v2.1.97 live check.
        val reqHost = request.url.host.lowercase()
        // (v2.6.3 MLSBD) MLSBD runs its OWN Cloudflare/captcha
        // solver (Globals own-solver family); the base killer in
        // front of it closed/discarded the responses its solver
        // reads and blocked legs in WebView solves, same proven
        // mechanism as the CNC mirror hosts above. Pass its
        // proven host through untouched in every phase.
        // (repo-fix round) MovieLinkBD hostname family now
        // proven from its plugin dex + live checks
        // (movielinkbd.com landing, rotating *.movielinkbd.*
        // catalogue, own Turnstile/human-verify solver): the
        // base killer double-solved its challenge (25 s WebView
        // solve, global lock) in front of the plugin's own
        // verify — "keeps loading, never loads". Pass the
        // proven family through untouched, same as mlsbd.co.
        // Other own-solver members still have no proven
        // hostname, so none is invented for them.
        if (reqHost == "net89.cc" || reqHost.endsWith(".net89.cc") ||
            reqHost == "imgcdn.kim" || reqHost.endsWith(".imgcdn.kim") ||
            reqHost == "mlsbd.co" || reqHost.endsWith(".mlsbd.co") ||
            reqHost.startsWith("movielinkbd.") ||
            reqHost.contains(".movielinkbd.")
        ) {
            return@runBlocking chain.proceed(request)
        }
        val host = request.url.host
        val saved = savedCookies[host]
        val response = if (saved != null) {
            proceedWithCookies(chain, request, saved)
        } else {
            chain.proceed(request)
        }
        val linkResolve = linkResolveDepth.get() > 0
        if (!isChallenge(response, allowBare = linkResolve)) {
            return@runBlocking response
        }
        // (v2.1.94) Never solve for media/image subresources, and
        // never re-solve a host that just failed: return the real
        // response untouched instead of blocking on a WebView.
        // (v2.1.97) The cooldown does not apply inside a link
        // resolution: a tapped Play must re-solve exactly as
        // v2.1.93 did, not sit out a 5-minute failure cooldown.
        if (isMediaRequest(request) ||
            (!linkResolve &&
                (failedSolveUntil[host] ?: 0L) > System.currentTimeMillis())
        ) {
            return@runBlocking response
        }
        // Phase 1: if the solve fails and the bare replay below
        // would be byte-identical to this attempt (no saved
        // cookies were added) or impossible (one-shot body),
        // buffer the challenge response (bounded) and return it
        // instead of duplicating the request. peekBody does not
        // consume the original; any failure keeps old behavior.
        val challengeFallback: Response? =
            if (saved == null || request.body?.isOneShot() == true) {
                try {
                    val bytes = response.peekBody(256L * 1024L + 1L).bytes()
                    if (bytes.size <= 256 * 1024) {
                        response.newBuilder()
                            .body(bytes.toResponseBody(response.body?.contentType()))
                            .build()
                    } else null
                } catch (e: Exception) {
                    null
                }
            } else null
        response.close()
        if (saved != null) savedCookies.remove(host)
        val lock = solveLocks.getOrPut(host) { Semaphore(1, true) }
        var queueTimedOut = false
        fun solveOnce(): Map<String, String>? {
            // (v2.6.1) Recheck the failed-solve cooldown INSIDE
            // the lock: waiters queued behind a failed solve each
            // used to run their own serial 25/60 s WebView solve
            // for the same host (the cooldown was only checked
            // before queueing, and only set after the lock was
            // released). A cooldown stamped while THIS call was
            // waiting means the solve ahead of it just failed —
            // return null without re-solving. A cooldown that
            // already existed when this call arrived is the old
            // one: a fresh tapped Play (linkResolve) still
            // re-solves exactly as before.
            val cooldownBeforeWait = failedSolveUntil[host] ?: 0L
            // Bounded queue wait: a tapped Play (linkResolve) may
            // wait out one in-flight solve; background traffic
            // gives up quickly instead of piling up behind it.
            val waitDeadlineMs = System.currentTimeMillis() +
                if (linkResolve) 70_000L else 6_000L
            fun acquireBounded(sem: Semaphore): Boolean {
                val remaining = waitDeadlineMs - System.currentTimeMillis()
                if (remaining <= 0L) return false
                return try {
                    sem.tryAcquire(remaining, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
            }
            if (!acquireBounded(lock)) {
                queueTimedOut = true
                EngineLogger.log(
                    "bridge",
                    "cloudflare solve queue timeout host=$host linkResolve=$linkResolve",
                )
                return savedCookies[host]
            }
            try {
                return savedCookies[host] ?: run {
                    if (!acquireBounded(globalSolveLock)) {
                        queueTimedOut = true
                        EngineLogger.log(
                            "bridge",
                            "cloudflare global solve queue timeout host=$host linkResolve=$linkResolve",
                        )
                        return@run savedCookies[host]
                    }
                    try {
                    savedCookies[host] ?: run {
                        val cooldownNow = failedSolveUntil[host] ?: 0L
                        if (cooldownNow > cooldownBeforeWait &&
                            cooldownNow > System.currentTimeMillis()
                        ) {
                            EngineLogger.log(
                                "bridge",
                                "cloudflare solve skipped host=$host reason=failed-solve-cooldown (waiter)",
                            )
                            null
                        } else {
                            val solved = bypassCloudflare(request, linkResolve)
                            if (solved == null) {
                                // Stamp inside the lock so queued
                                // waiters see it on entry.
                                failedSolveUntil[host] =
                                    System.currentTimeMillis() +
                                        FAILED_SOLVE_COOLDOWN_MS
                            }
                            solved
                        }
                    }
                    } finally {
                        globalSolveLock.release()
                    }
                }
            } finally {
                lock.release()
            }
        }
        val cookies = solveOnce()
        if (cookies != null) {
            failedSolveUntil.remove(host)
            val resp = proceedWithCookies(chain, request, cookies)
            if (!isChallenge(resp, allowBare = linkResolve)) return@runBlocking resp
            // (v2.2.0) Stale-clearance loop break: upstream wipes
            // WebView cookies in the killer init, so a dead
            // cf_clearance can never be re-accepted forever.
            // Zayn's companion-shared state + persistent
            // CookieManager removed that escape: trySolve accepted
            // any pre-existing cf_clearance, skipped the WebView,
            // replay failed, and the same cookie was re-read on
            // the next Play. Expire it in CookieManager so a real
            // solve runs.
            // (v2.5.8 audit) The expiry used to end THIS request:
            // the caller got a third bare replay (initial +
            // solved replay + bare) with no clearance at all, and
            // only the NEXT request re-solved. Now expire and
            // re-solve once for this same request, then replay
            // with the fresh cookies. Whatever that replay
            // returns is the answer — no third bare replay
            // (upstream parity: bypassCloudflare returns its
            // replay response; the bare proceed below is only
            // for a solve that produced no cookies at all).
            val currentSaved = savedCookies[host]
            if (currentSaved == null || currentSaved == cookies) {
                savedCookies.remove(host)
                expireClearance(request)
                val fresh = solveOnce()
                if (fresh != null && fresh != cookies) {
                    resp.close()
                    val freshResp = proceedWithCookies(chain, request, fresh)
                    if (!isChallenge(freshResp, allowBare = linkResolve)) {
                        return@runBlocking freshResp
                    }
                    savedCookies.remove(host)
                    expireClearance(request)
                    failedSolveUntil[host] =
                        System.currentTimeMillis() + FAILED_SOLVE_COOLDOWN_MS
                    return@runBlocking freshResp
                }
                // Re-solve produced nothing new: return the
                // challenge replay itself (held open across the
                // re-solve for exactly this) — never a third
                // bare replay.
                failedSolveUntil[host] =
                    System.currentTimeMillis() + FAILED_SOLVE_COOLDOWN_MS
                return@runBlocking resp
            }
            // Another thread solved fresh cookies meanwhile:
            // replay with those instead of expiring them.
            resp.close()
            val retryResp = proceedWithCookies(chain, request, currentSaved)
            if (!isChallenge(retryResp, allowBare = linkResolve)) {
                return@runBlocking retryResp
            }
            savedCookies.remove(host)
            expireClearance(request)
            failedSolveUntil[host] =
                System.currentTimeMillis() + FAILED_SOLVE_COOLDOWN_MS
            return@runBlocking retryResp
        }
        if (!queueTimedOut) {
            failedSolveUntil[host] =
                System.currentTimeMillis() + FAILED_SOLVE_COOLDOWN_MS
        }
        challengeFallback ?: chain.proceed(request)
    }

    private fun isMediaRequest(request: Request): Boolean {
        val accept = request.header("Accept")?.lowercase().orEmpty()
        if (accept.startsWith("image/") || accept.startsWith("video/") ||
            accept.startsWith("audio/")
        ) return true
        val path = request.url.encodedPath.lowercase()
        return MEDIA_EXTENSIONS.any { path.endsWith(it) }
    }

    // (v2.1.94) A real CF challenge only: 403/503 from cloudflare
    // AND (cf-mitigated: challenge header OR challenge markers in
    // the body). A bare Cloudflare 403 is usually hotlink/geo/WAF
    // and must pass through instantly — treating it as a challenge
    // blocked feed/details threads in 60 s WebView solves and
    // content/posters stopped loading app-wide.
    private fun isChallenge(
        response: Response,
        allowBare: Boolean = false,
    ): Boolean {
        if (response.code !in ERROR_CODES) return false
        if (response.header("Server") !in CLOUDFLARE_SERVERS) return false
        if (response.header("cf-mitigated")?.contains("challenge", true) == true) {
            return true
        }
        val body = safe { response.peekBody(64L * 1024L).string() }?.lowercase()
            ?: return allowBare
        // (v2.1.97) Bare CF block (net89.cc: "Your request was
        // blocked.") counts only inside a link resolution.
        return CHALLENGE_MARKERS.any { body.contains(it) } || allowBare
    }

    private fun proceedWithCookies(
        chain: Interceptor.Chain,
        request: Request,
        cookies: Map<String, String>,
    ): Response {
        // (v2.3.0) WebView UA only when a cf_clearance is being
        // replayed (it is UA-bound). Overwriting the UA for any
        // saved cookie changed the request identity vs the
        // plugin's crafted headers for no reason.
        val ua = if (cookies.keys.any { it.equals("cf_clearance", true) }) {
            WebViewResolver.getWebViewUserAgent()
        } else {
            null
        }
        val builder = request.newBuilder()
        if (ua != null) builder.header("user-agent", ua)
        // (v2.5.8 audit) Merge by cookie NAME (upstream
        // proceed() merges maps): appending the saved cookies
        // to an existing Cookie header sent duplicate names —
        // a stale cf_clearance from the original request plus
        // the fresh solved one — and the server could honour
        // the stale first value. The solved/saved value wins
        // per name; unrelated request cookies are kept.
        val merged = LinkedHashMap<String, String>()
        request.header("Cookie")?.let { merged.putAll(parseCookieMap(it)) }
        merged.putAll(cookies)
        builder.header(
            "Cookie",
            merged.entries.joinToString("; ") { "${it.key}=${it.value}" },
        )
        return chain.proceed(builder.build())
    }

    // (v2.2.0) Expire cf_clearance for this host in the WebView
    // CookieManager (host + parent-domain variants). See the
    // stale-clearance loop note in intercept().
    private fun expireClearance(request: Request) {
        if (request.url.host !in ownSolvedHosts) {
            EngineLogger.log(
                "bridge",
                "cloudflare clearance kept host=${request.url.host} (not solved by killer)",
            )
            return
        }
        safe {
            val cm = CookieManager.getInstance() ?: return@safe
            val url = request.url.toString()
            val host = request.url.host
            val expired =
                "cf_clearance=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"
            cm.setCookie(url, expired)
            cm.setCookie(url, "$expired; Domain=$host")
            cm.setCookie(url, "$expired; Domain=.$host")
            cm.flush()
            EngineLogger.log(
                "bridge",
                "cloudflare stale clearance expired host=$host",
            )
        }
    }

    private fun getWebViewCookie(url: String): String? = safe {
        CookieManager.getInstance()?.getCookie(url)
    }

    private fun trySolveWithSavedCookies(request: Request): Boolean {
        return getWebViewCookie(request.url.toString())?.let { cookie ->
            cookie.contains("cf_clearance").also { solved ->
                if (solved) savedCookies[request.url.host] = parseCookieMap(cookie)
            }
        } ?: false
    }

    private fun bypassCloudflare(
        request: Request,
        linkResolve: Boolean = false,
    ): Map<String, String>? {
        val url = request.url.toString()
        val solveStartMs = System.currentTimeMillis()
        EngineLogger.log("bridge", "cloudflare solve start host=${request.url.host} linkResolve=$linkResolve")
        if (!trySolveWithSavedCookies(request)) {
            // We are about to mint this clearance ourselves.
            ownSolvedHosts.add(request.url.host)
            runBlocking {
                WebViewResolver(
                    Regex(".^"),
                    userAgent = null,
                    useOkhttp = false,
                    additionalUrls = listOf(Regex(".")),
                    // (v2.1.97) Play gets the v2.1.93 60 s solve window;
                    // other traffic keeps the shorter v2.1.94 cap.
                    timeout = if (linkResolve) 60_000L else 25_000L,
                ).resolveUsingWebView(url) {
                    trySolveWithSavedCookies(request)
                }
            }
            safe { CookieManager.getInstance()?.flush() }
            trySolveWithSavedCookies(request)
        }
        val result = savedCookies[request.url.host]
        EngineLogger.log(
            "bridge",
            "cloudflare solve done host=${request.url.host} solved=${result != null} ms=${System.currentTimeMillis() - solveStartMs}",
        )
        return result
    }
}
