package com.lagradost.cloudstream3.network

import androidx.annotation.AnyThread
import com.lagradost.cloudstream3.app
import com.lagradost.nicehttp.Requests
import com.lagradost.nicehttp.cookies
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    // (v2.11.4 F25) Per-host single-flight: concurrent 403s
    // for one host each fetched bypass cookies (stampede on
    // the guard endpoint + racing map writes). One fetch per
    // host now; waiters re-check the cache inside the lock.
    // The bypass-path lookup is single-flighted the same way.
    // Striped locks: same host always lands on the same
    // stripe (single-flight guaranteed, no getOrPut race on
    // first creation), retention bounded at 64 mutexes
    // however many hosts a plugin contacts.
    private val hostLockStripes = Array(64) { Mutex() }
    private fun hostLock(host: String): Mutex =
        hostLockStripes[Math.floorMod(host.hashCode(), 64)]
    private val bypassPathLock = Mutex()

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
        if (ddosBypassPath == null) {
            bypassPathLock.withLock {
                if (ddosBypassPath == null) {
                    ddosBypassPath = Regex("'(.*?)'").find(
                        app.get(
                            "https://check.ddos-guard.net/check.js"
                        ).text
                    )?.groupValues?.get(1)
                }
            }
        }

        val host = request.url.host
        val cookies = savedCookiesMap[host]
            ?: hostLock(host).withLock {
                // Re-check inside the lock: a concurrent 403
                // for this host may have just fetched them.
                savedCookiesMap[host]
                    // If no cookies are found fetch and save em.
                    ?: (request.url.scheme + "://" + host + (ddosBypassPath ?: "")).let {
                        // Somehow app.get fails (upstream comment)
                        Requests().get(it).cookies.also { fetched ->
                            // Bounded retention: cookie sets
                            // are per-host and small; forget
                            // arbitrary hosts past the cap
                            // (they simply re-fetch on 403).
                            if (savedCookiesMap.size >= 512) {
                                savedCookiesMap.keys
                                    .take(savedCookiesMap.size - 448)
                                    .forEach { savedCookiesMap.remove(it) }
                            }
                            savedCookiesMap[host] = fetched
                        }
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
