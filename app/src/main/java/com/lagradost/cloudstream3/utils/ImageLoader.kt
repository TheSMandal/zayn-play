package com.lagradost.cloudstream3.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.ImageView
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * (v0.2.10) Minimal restore of upstream's ImageLoader.loadImage.
 *
 * StreamCenter's settings fragments call loadImage(imageView, url,
 * headers, callback) to show provider icons. Upstream's implementation
 * is Coil3-based; this host has no Coil, so this is a small real
 * implementation instead: OkHttp download + BitmapFactory decode,
 * set on the ImageView on the main thread. The callback (an error /
 * completion handler in the plugin's code) is never invoked — the
 * caller's contract does not depend on it, and invoking it with a
 * guessed type would risk a ClassCastException. On failure the image
 * is simply left as-is.
 *
 * The loadImage$default synthetic (generated because headers and the
 * callback have defaults) matches the descriptor the plugins call.
 *
 * (v2.6.5 perf) Bounded and cached: the old version spawned an
 * unbounded thread per call, downloaded with no size cap, decoded
 * at full source size, re-downloaded the same icon on every bind,
 * and could paint a stale icon into a recycled ImageView. Now a
 * 4-thread daemon pool, a 4 MB body cap, decode capped at 512px
 * (these are settings icons), a small byte-bounded memory cache,
 * a whole-call timeout, http upgraded to https (cleartext is
 * blocked, so http icons simply never loaded), and a per-view
 * latest-URL guard so a slow earlier icon cannot overwrite a
 * newer one in the same view.
 */
object ImageLoader {
    private const val MAX_ICON_BYTES = 4L * 1024L * 1024L
    private const val MAX_DIMENSION_PX = 512
    private const val MAX_CACHE_BYTES = 8L * 1024L * 1024L

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    private val pool = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "plugin-icon-loader").apply { isDaemon = true }
    }

    /** Access-order LRU by bytes, guarded by its own monitor. */
    private val cache = LinkedHashMap<String, Bitmap>(32, 0.75f, true)
    private var cacheBytes = 0L // guarded by cache's monitor

    /** Latest URL asked for per view, so a stale completion
     * cannot paint over a newer request in a recycled view.
     * Weak keys: views are not kept alive by this map. */
    private val latestByView = WeakHashMap<ImageView, String>()

    fun loadImage(
        imageView: ImageView,
        url: String?,
        headers: Map<String, String>? = null,
        callback: ((Throwable?) -> Unit)? = null,
    ) {
        if (url.isNullOrBlank()) return
        val fetchUrl = when {
            url.startsWith("//") -> "https:$url"
            url.startsWith("http://") -> "https://" + url.removePrefix("http://")
            else -> url
        }
        if (!fetchUrl.startsWith("https://")) return
        // Headers are part of the cache identity, as in
        // PosterLoader: a headerless and a headered fetch of the
        // same URL can legitimately return different bytes.
        val key = fetchUrl + "|" + (headers?.entries
            ?.sortedBy { it.key }
            ?.joinToString("&") { "${it.key}=${it.value}" }
            ?.hashCode() ?: 0)
        synchronized(latestByView) { latestByView[imageView] = key }
        synchronized(cache) { cache[key] }?.let { cached ->
            imageView.post {
                if (isLatest(imageView, key)) imageView.setImageBitmap(cached)
            }
            return
        }
        pool.execute {
            try {
                val reqBuilder = Request.Builder().url(fetchUrl)
                    .header("Accept", "image/webp,image/jpeg,image/png,image/gif")
                headers?.forEach { (name, value) ->
                    when (name.trim().lowercase()) {
                        "accept-encoding", "host", "content-length", "accept" -> Unit
                        else -> try {
                            reqBuilder.addHeader(name, value)
                        } catch (_: IllegalArgumentException) {
                        }
                    }
                }
                val bitmap = client.newCall(reqBuilder.build()).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    val body = res.body ?: return@use null
                    if (body.contentLength() > MAX_ICON_BYTES) return@use null
                    var overflow = false
                    val bytes = body.byteStream().use { stream ->
                        val out = java.io.ByteArrayOutputStream()
                        val tmp = ByteArray(32768)
                        while (true) {
                            val n = stream.read(tmp)
                            if (n < 0) break
                            if (out.size().toLong() + n > MAX_ICON_BYTES) {
                                overflow = true
                                break
                            }
                            out.write(tmp, 0, n)
                        }
                        out.toByteArray()
                    }
                    if (overflow) null else decodeCapped(bytes)
                } ?: return@execute
                synchronized(cache) {
                    val old = cache.put(key, bitmap)
                    cacheBytes += bitmap.allocationByteCount.toLong() -
                        (old?.allocationByteCount?.toLong() ?: 0L)
                    while (cacheBytes > MAX_CACHE_BYTES && cache.isNotEmpty()) {
                        val eldest = cache.entries.iterator().next()
                        cacheBytes -= eldest.value.allocationByteCount.toLong()
                        cache.remove(eldest.key)
                    }
                }
                imageView.post {
                    if (isLatest(imageView, key)) {
                        imageView.setImageBitmap(bitmap)
                    }
                }
            } catch (_: Throwable) {
                // Leave the ImageView as-is; never invoke the callback.
            }
        }
    }

    private fun isLatest(imageView: ImageView, key: String): Boolean =
        synchronized(latestByView) { latestByView[imageView] == key }

    /** Two-pass decode, long edge at most [MAX_DIMENSION_PX],
     * exact-size when power-of-two sampling would undershoot
     * by more than 20% (same rule as PosterLoader). */
    private fun decodeCapped(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        val longEdge = maxOf(w, h)
        var sample = 1
        while (longEdge / sample > MAX_DIMENSION_PX) sample *= 2
        val sampled = longEdge / sample
        val opts = BitmapFactory.Options().apply {
            if (sampled >= MAX_DIMENSION_PX * 4 / 5 || sample == 1) {
                inSampleSize = sample
            } else {
                inSampleSize = sample / 2
                inDensity = longEdge / (sample / 2)
                inTargetDensity = MAX_DIMENSION_PX
                inScaled = true
            }
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}
