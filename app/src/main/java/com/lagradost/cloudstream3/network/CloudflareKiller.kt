package com.lagradost.cloudstream3.network

import android.webkit.CookieManager
import com.lagradost.cloudstream3.mvvm.safe
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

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
        private val solveLocks = ConcurrentHashMap<String, Any>()
        // Process-wide saved cookies: killer instances are created
        // per client rebuild / per plugin, the clearance must
        // survive them.
        val savedCookies: MutableMap<String, Map<String, String>> = ConcurrentHashMap()

        fun parseCookieMap(cookie: String): Map<String, String> {
            return cookie.split(";").associate {
                val split = it.split("=")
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
        val host = request.url.host
        val saved = savedCookies[host]
        if (saved != null) {
            val resp = proceedWithCookies(chain, request, saved)
            if (!isChallenge(resp)) return@runBlocking resp
            // Clearance expired: drop and re-solve below.
            resp.close()
            savedCookies.remove(host)
        } else {
            val response = chain.proceed(request)
            if (!isChallenge(response)) return@runBlocking response
            response.close()
        }
        val lock = solveLocks.getOrPut(host) { Any() }
        val cookies = synchronized(lock) {
            savedCookies[host] ?: bypassCloudflare(request)
        }
        if (cookies != null) {
            val resp = proceedWithCookies(chain, request, cookies)
            if (!isChallenge(resp)) return@runBlocking resp
            resp.close()
            savedCookies.remove(host)
        }
        chain.proceed(request)
    }

    private fun isChallenge(response: Response): Boolean =
        response.header("Server") in CLOUDFLARE_SERVERS && response.code in ERROR_CODES

    private fun proceedWithCookies(
        chain: Interceptor.Chain,
        request: Request,
        cookies: Map<String, String>,
    ): Response {
        val ua = WebViewResolver.getWebViewUserAgent()
        val builder = request.newBuilder()
        if (ua != null) builder.header("user-agent", ua)
        val existing = request.header("Cookie")
        val cookieHeader = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        builder.header(
            "Cookie",
            if (existing.isNullOrBlank()) cookieHeader else "$existing; $cookieHeader",
        )
        return chain.proceed(builder.build())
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

    private fun bypassCloudflare(request: Request): Map<String, String>? {
        val url = request.url.toString()
        if (!trySolveWithSavedCookies(request)) {
            runBlocking {
                WebViewResolver(
                    Regex(".^"),
                    userAgent = null,
                    useOkhttp = false,
                    additionalUrls = listOf(Regex(".")),
                ).resolveUsingWebView(url) {
                    trySolveWithSavedCookies(request)
                }
            }
            safe { CookieManager.getInstance()?.flush() }
            trySolveWithSavedCookies(request)
        }
        return savedCookies[request.url.host]
    }
}
