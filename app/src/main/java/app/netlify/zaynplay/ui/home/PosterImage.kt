package app.netlify.zaynplay.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * (Phase 1 native Home) Poster / hero image loading — NO Coil, by design.
 *
 * Decided from code (MIGRATION-PLAN.md §6): WebView `<img>` posters load
 * with no per-link headers or signed-URL handling, and Coil 2.7.0 is
 * UNPROVEN against frozen Kotlin 1.9.24 (and would pull a transitive
 * kotlinx-coroutines-core into the global-exclude invariant). So this is a
 * small loader on the already-pinned OkHttp 4.12.0 + BitmapFactory — the
 * vendored `ImageLoader.kt:27-58` pattern, adapted to Compose.
 *
 * Own OkHttp disk cache (`cacheDir/compose-posters`, 50 MB cap, 5 s per
 * URL, 5 MB per file — the same bounds as ZaynPosterCache) in its own
 * directory: sharing ZaynPosterCache's directory with a second Cache
 * instance would corrupt its journal. In-memory LRU holds 100 bitmaps.
 * Failures render the grey placeholder, never a broken glyph — same
 * contract as the WebView poster fallback.
 */
object PosterLoader {

    private const val MAX_MEM_BITMAPS = 100
    private const val MAX_POSTER_BYTES = 5L * 1024L * 1024L

    @Volatile
    private var client: OkHttpClient? = null

    private val memCache = object : LinkedHashMap<String, ImageBitmap>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>): Boolean =
            size > MAX_MEM_BITMAPS
    }

    private fun clientFor(context: Context): OkHttpClient {
        return client ?: synchronized(this) {
            client ?: OkHttpClient.Builder()
                .cache(Cache(File(context.cacheDir, "compose-posters"), 50L * 1024L * 1024L))
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
                .also { client = it }
        }
    }

    /** Returns the bitmap for [url], or null on any failure. Never throws. */
    suspend fun load(context: Context, url: String): ImageBitmap? {
        if (url.isBlank()) return null
        synchronized(memCache) { memCache[url] }?.let { return it }
        return try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder().url(url).build()
                clientFor(context.applicationContext).newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body ?: return@withContext null
                    // Bound the read: a poster larger than 5 MB is skipped.
                    val bytes = body.byteStream().use { stream ->
                        val buf = ByteArrayOutputStreamCapped(MAX_POSTER_BYTES)
                        val tmp = ByteArray(8192)
                        while (true) {
                            val n = stream.read(tmp)
                            if (n < 0) break
                            if (!buf.writeCapped(tmp, 0, n)) return@withContext null
                        }
                        buf.toByteArray()
                    }
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
                    val image = bitmap.asImageBitmap()
                    synchronized(memCache) { memCache[url] = image }
                    image
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Byte sink that refuses to grow past [cap] (returns false on overflow). */
    private class ByteArrayOutputStreamCapped(private val cap: Long) {
        private val out = java.io.ByteArrayOutputStream()
        fun writeCapped(b: ByteArray, off: Int, len: Int): Boolean {
            if (out.size().toLong() + len > cap) return false
            out.write(b, off, len)
            return true
        }
        fun toByteArray(): ByteArray = out.toByteArray()
    }
}

/**
 * Loads [url] and draws it with [contentScale]; while loading (or on
 * failure / blank URL) draws a flat [Color(0xFF1D2029)] placeholder box
 * so rails never show a broken image.
 */
@Composable
fun PosterImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        bitmap = null
        if (url.isNotBlank()) bitmap = PosterLoader.load(context, url)
    }
    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
        )
    } else {
        Box(modifier = modifier.background(Color(0xFF1D2029)))
    }
}
