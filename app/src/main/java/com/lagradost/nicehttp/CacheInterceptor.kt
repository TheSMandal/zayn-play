package com.lagradost.nicehttp

import okhttp3.CacheControl
import okhttp3.Interceptor
import okhttp3.Response

class CacheInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val resp = chain.proceed(chain.request())
        // Never cache error/challenge pages: a cached Cloudflare
        // challenge was re-served as feed content (empty feed).
        if (resp.code == 403 || resp.code == 503 || resp.code >= 500) {
            return resp.newBuilder()
                .removeHeader("Cache-Control")
                .removeHeader("Pragma")
                .addHeader("Cache-Control", "no-store")
                .build()
        }
        return resp.newBuilder()
            .removeHeader("Cache-Control")
            .removeHeader("Pragma")
            .addHeader("Cache-Control", CacheControl.FORCE_CACHE.toString())
            .build()
    }
}
