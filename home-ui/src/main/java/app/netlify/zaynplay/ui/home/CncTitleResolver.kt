package app.netlify.zaynplay.ui.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * (v2.8.9) Real-title fallback for CNC Verse inner providers
 * (Netflix / Prime Video / Hotstar / Disney / Marvel /
 * Star Wars / Pixar).
 *
 * Proven cause of the missing names: the CNC plugin hardcodes
 * feed name="" for all seven inners — a card carries only a
 * poster template URL and an opaque {"id": "..."} url, and the
 * real title exists only behind the provider's load/post.php.
 * The generic enrichment path therefore paid a full provider
 * load() per card (slow, queue-bound, often CF-blocked on the
 * net89.cc mirror), so ~99% of names never arrived.
 *
 * This resolver asks the same backend the plugin itself uses,
 * on the host that answers without a Cloudflare wall
 * (tv.imgcdn.kim/newtv/post.php, verified live 2026-12-20 for
 * ott=nf/pv/hs: real title in ~0.4-1.0 s per id), with the
 * ott mapping the plugin uses: Netflix=nf, Prime=pv, and
 * Hotstar/Disney/Marvel/Star Wars/Pixar all load through hs.
 * It only ever returns the backend's real title for that exact
 * id — blank on any failure, never invented — and only for
 * cards whose url really is the CNC {"id"} shape, so no other
 * provider is affected. Healed titles persist through the
 * existing healed store (onHealed), so repeat visits are
 * instant with no network.
 */
object CncTitleResolver {

    private const val BASE = "https://tv.imgcdn.kim/newtv/post.php"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private const val MAX_CACHE = 2000
    private const val NEGATIVE_MS = 2 * 60_000L

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .build()
    }

    /** ott|id -> real title (success only, bounded). */
    private val cache = ConcurrentHashMap<String, String>()
    /** ott|id -> epoch ms until which a failed probe rests.
     * Short: a transient failure must not pin a blank name. */
    private val negativeUntil = ConcurrentHashMap<String, Long>()

    /** ott code for a CNC inner name, or null when the name is
     * not one of the seven inners. */
    fun ottFor(providerName: String, apiName: String): String? {
        val names = listOf(providerName, apiName)
            .map { it.lowercase().replace(Regex("[^a-z]"), "") }
        for (n in names) {
            when {
                n.contains("netflix") -> return "nf"
                n.contains("prime") -> return "pv"
                n.contains("hotstar") || n.contains("disney") ||
                    n.contains("marvel") || n.contains("starwars") ||
                    n.contains("pixar") -> return "hs"
            }
        }
        return null
    }

    /** The opaque CNC id from a {"id": "..."} card url, else null. */
    fun cncIdOf(url: String): String? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("{")) return null
        return try {
            val id = JSONObject(trimmed).optString("id", "").trim()
            id.takeIf { it.isNotBlank() && it.length <= 128 }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Real title for a blank CNC card, or "" when this is not a
     * CNC card / the backend did not answer with a title.
     * [poster] disambiguates the ott only when the provider
     * name is unrecognised but the poster really is an
     * imgcdn.kim CNC template (/pv/ or /hs/ path).
     */
    /** Engine-side form (play title repair): same resolver,
     * plain fields instead of a HomeItem. */
    suspend fun titleForNames(
        providerName: String,
        apiName: String,
        url: String,
        poster: String,
    ): String = titleFor(
        HomeItem(
            id = "", title = "", type = "movie", poster = poster,
            year = "", rating = null, url = url, apiName = apiName,
            providerName = providerName, mainUrl = "",
        ),
    )

    suspend fun titleFor(item: HomeItem): String {
        if (item.title.isNotBlank() &&
            !item.title.trim().equals("Untitled", ignoreCase = true) &&
            !item.title.trim().equals("null", ignoreCase = true)
        ) return ""
        val id = cncIdOf(item.url) ?: return ""
        val ott = ottFor(item.providerName, item.apiName)
            ?: when {
                item.poster.contains("imgcdn.kim/pv/") -> "pv"
                item.poster.contains("imgcdn.kim/hs/") -> "hs"
                else -> return ""
            }
        val key = "$ott|$id"
        cache[key]?.let { return it }
        if ((negativeUntil[key] ?: 0L) > System.currentTimeMillis()) return ""
        val title = try {
            withContext(Dispatchers.IO) {
                val req = Request.Builder()
                    .url("$BASE?id=" + URLEncoder.encode(id, "UTF-8"))
                    .header("User-Agent", UA)
                    .header("ott", ott)
                    .header("Referer", "https://tv.imgcdn.kim/newtv/")
                    .header("Accept", "application/json")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use ""
                    val body = resp.body?.string() ?: return@use ""
                    val obj = JSONObject(body)
                    // Real title fields only, in backend order.
                    listOf("title", "title_name", "name")
                        .firstNotNullOfOrNull { k ->
                            obj.optString(k, "").trim().takeIf {
                                it.isNotBlank() &&
                                    !it.equals("null", ignoreCase = true)
                            }
                        } ?: ""
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        if (title.isNotBlank()) {
            if (cache.size > MAX_CACHE) cache.clear()
            cache[key] = title
            negativeUntil.remove(key)
        } else {
            if (negativeUntil.size > MAX_CACHE) negativeUntil.clear()
            negativeUntil[key] = System.currentTimeMillis() + NEGATIVE_MS
        }
        return title
    }

    /**
     * (v2.8.9) Smaller real poster for CNC imgcdn templates.
     * The plugin's feed templates serve multi-MB images for a
     * card (Prime poster/v measured 0.3-4.6 MB; pv/341 is
     * 13-32 KB, hs/v/166 and poster/341 are the small forms).
     * Rewrite only the proven template shapes; anything else
     * is returned untouched.
     */
    fun downsizedPoster(url: String): String {
        if (!url.contains("imgcdn.kim/")) return url
        // Verified live 2026-12-20: pv/v 1.48 MB -> pv/341
        // 9.6 KB; poster/v (Netflix numeric id) 58 KB ->
        // poster/341 39 KB; hs/v/<id> 51 KB -> hs/v/166/<id>
        // 17 KB. poster/341 does NOT exist for Prime/Hotstar
        // ids (404), so the id shape decides the small form.
        val posterV = Regex("""imgcdn\.kim/poster/v/([A-Za-z0-9_-]+)\.jpg""")
            .find(url)
        if (posterV != null) {
            val id = posterV.groupValues[1]
            return if (id.all { it.isDigit() }) {
                url.replace("imgcdn.kim/poster/v/", "imgcdn.kim/poster/341/")
            } else {
                url.replace("imgcdn.kim/poster/v/", "imgcdn.kim/pv/341/")
            }
        }
        if (url.contains("imgcdn.kim/pv/v/")) {
            return url.replace("imgcdn.kim/pv/v/", "imgcdn.kim/pv/341/")
        }
        val hsV = Regex("""imgcdn\.kim/hs/v/(?!166/)([A-Za-z0-9_-]+)\.jpg""")
        if (hsV.containsMatchIn(url)) {
            return url.replace("imgcdn.kim/hs/v/", "imgcdn.kim/hs/v/166/")
        }
        return url
    }
}
