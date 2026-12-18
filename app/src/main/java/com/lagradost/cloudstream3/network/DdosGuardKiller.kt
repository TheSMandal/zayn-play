package com.lagradost.cloudstream3.network

import androidx.annotation.AnyThread
import com.lagradost.cloudstream3.app
import com.lagradost.nicehttp.Requests
import com.lagradost.nicehttp.cookies
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap

/**
 * (v2.5.3, step 1 small engines) Ported from upstream CloudStream
 * (GPL-3.0, backend already vendored). This was the only missing
 * file in the vendored network engine: provider plugins that
 * expect CloudStream's DdosGuard bypass interceptor can now use
 * it exactly as upstream. Like upstream it is NOT wired into the
 * app base client — a plugin adds it to its own client when its
 * site sits behind DDoS-Guard, so ordinary feed/poster traffic
 * and the CNC mirror flow are untouched.
 *
 * (v2.5.7) Cookie fetch is upstream's fresh Requests()
 * instance again — dual-stack networking exactly as
 * CloudStream, no IPv4-only adaptation. Two safety fixes
 * kept, behaviour otherwise upstream: the 403 response is
 * closed before the bypass replay (upstream leaks that
 * connection), and the cookie map is concurrent
 * (interceptors run on dispatcher threads).
 *
 * @param alwaysBypass will pre-emptively fetch ddos guard cookies if true.
 * If false it will only try to get cookies when a request returns 403
 * */
// As seen in https://github.com/anime-dl/anime-downloader/blob/master/anime_downloader/sites/erairaws.py
@AnyThread
class DdosGuardKiller(private val alwaysBypass: Boolean) : Interceptor {
    val savedCookiesMap = ConcurrentHashMap<String, Map<String, String>>()

    @Volatile
    private var ddosBypassPath: String? = null

    override fun intercept(chain: Interceptor.Chain): Response = runBlocking {
        val request = chain.request()
        if (alwaysBypass) return@runBlocking bypassDdosGuard(request)

        val response = chain.proceed(request)
        return@runBlocking if (response.code == 403) {
            response.close()
            bypassDdosGuard(request)
        } else response
    }

    private suspend fun bypassDdosGuard(request: Request): Response {
        ddosBypassPath = ddosBypassPath ?: Regex("'(.*?)'").find(
            app.get(
                "https://check.ddos-guard.net/check.js"
            ).text
        )?.groupValues?.get(1)

        val cookies =
            savedCookiesMap[request.url.host]
            // If no cookies are found fetch and save em.
                ?: (request.url.scheme + "://" + request.url.host + (ddosBypassPath ?: "")).let {
                    // Somehow app.get fails (upstream comment)
                    Requests().get(it).cookies.also { cookies ->
                        savedCookiesMap[request.url.host] = cookies
                    }
                }

        val headers = getHeaders(request.headers.toMap(), cookies + request.cookies)
        return app.baseClient.newCall(
            request.newBuilder()
                .headers(headers)
                .build()
        ).execute()
    }
}
