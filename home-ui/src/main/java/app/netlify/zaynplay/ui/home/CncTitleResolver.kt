package app.netlify.zaynplay.ui.home

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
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
    private const val NEGATIVE_MS = 20_000L

    // (CNC/DNS audit) The resolver used plain system DNS
    // always, ignoring the app DNS setting — on a network
    // where system DNS cannot reach tv.imgcdn.kim every
    // title stayed blank while posters (app DNS) arrived.
    // Client now follows the app DNS mode, rebuilds on mode
    // change, and clears the negative cache with it.
    @Volatile private var appContext: Context? = null
    @Volatile private var dnsMode: Int = 9
    @Volatile private var cachedClient: Pair<Int, OkHttpClient>? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        SmartDns.init(context.applicationContext)
    }

    fun onDnsModeChanged(mode: Int) {
        dnsMode = mode
        cachedClient = null
        negativeUntil.clear()
        Log.i("CncTitle", "dns mode -> $mode, client rebuilt")
    }

    private fun clientFor(dns: Dns): OkHttpClient =
        OkHttpClient.Builder()
            // OkHttp default is 5 requests/host: the 8-wide
            // cheap lane queued 3 probes inside the dispatcher
            // before any DNS leg even started.
            .dispatcher(okhttp3.Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 16
            })
            .dns(dns)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .build()

    // (v2.9.1 speed) System/Smart leg clients are CACHED like
    // the app client. The old shape built a brand-new
    // OkHttpClient (cold connection pool, cold dispatcher)
    // for those legs on EVERY titleFor call that reached
    // them, so a fallback leg always paid a fresh TCP+TLS
    // handshake and its connections were thrown away.
    private val systemClient: OkHttpClient by lazy {
        clientFor(Dns.SYSTEM)
    }
    private val smartClient: OkHttpClient by lazy {
        clientFor(SmartDns)
    }

    private fun appDnsClient(): OkHttpClient {
        val mode = PosterLoader.currentDnsMode()
        cachedClient?.let { if (it.first == mode) return it.second }
        // Synchronized build: 8 cheap probes starting together
        // used to build up to 8 app clients, seven of them
        // discarded with their pools.
        synchronized(this) {
            cachedClient?.let { if (it.first == mode) return it.second }
            if (mode == 9) appContext?.let { SmartDns.init(it) }
            val built = clientFor(PosterLoader.dnsForMode(mode))
            cachedClient = mode to built
            return built
        }
    }

    /**
     * (v2.9.1 speed) Fallback legs with duplicates removed:
     * app DNS first, then system, then Smart — but when the
     * app mode already IS Smart (9, the default) the Smart
     * leg was the identical resolver run twice, and when the
     * app mode is system (0) the system leg duplicated the
     * app leg. A dead path was paid twice (up to 7 s each)
     * before the title could heal or rest.
     */
    private fun legs(): List<Pair<String, OkHttpClient>> {
        val mode = PosterLoader.currentDnsMode()
        val out = mutableListOf("app" to appDnsClient())
        if (mode != 0) out.add("system" to systemClient)
        if (mode != 9) out.add("smart" to smartClient)
        return out
    }

    /** Cheap title-only card: blank title, poster present,
     * CNC id + ott known — post.php is the whole heal. */
    fun isCheapTitleCard(item: HomeItem): Boolean =
        item.title.isBlank() && item.poster.isNotBlank() &&
            item.url.trimStart().startsWith("{") &&
            item.url.contains("\"id\"") &&
            (ottFor(item.providerName, item.apiName) != null ||
                item.poster.contains("imgcdn.kim/pv/") ||
                item.poster.contains("imgcdn.kim/hs/"))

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
        // (v2.9.1 speed) Single-flight per ott|id: Home,
        // Browse and the play path could each probe the same
        // card at once (the enrichment shared-probe mark does
        // not cover the engine play call, and a caller that
        // timed out at 4 s left the next derive free to
        // re-probe the same id immediately). One flight per
        // key now; every caller awaits the same result. The
        // flight runs in the resolver's own scope, so a
        // caller cancelling (foreground tap cancels
        // enrichment) never kills a flight another caller is
        // waiting on, and the result / negative rest is
        // recorded even when every caller already timed out
        // — the old shape recorded neither on caller timeout,
        // so a slow backend was re-probed on every derive.
        val flight = CompletableDeferred<String>()
        val existing = flights.putIfAbsent(key, flight)
        if (existing != null) return existing.await()
        flightScope.launch {
            try {
                val title = withTimeoutOrNull(FLIGHT_TIMEOUT_MS) {
                    fetchTitle(ott, id)
                } ?: ""
                if (title.isNotBlank()) {
                    if (cache.size > MAX_CACHE) cache.clear()
                    cache[key] = title
                    negativeUntil.remove(key)
                } else {
                    if (negativeUntil.size > MAX_CACHE) {
                        negativeUntil.clear()
                    }
                    negativeUntil[key] =
                        System.currentTimeMillis() + NEGATIVE_MS
                }
                flight.complete(title)
            } catch (e: Exception) {
                flight.complete("")
            } finally {
                flights.remove(key, flight)
            }
        }
        return flight.await()
    }

    /** In-flight probes by ott|id (single-flight, above). */
    private val flights =
        ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val flightScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Whole-flight bound: deduped legs are at most 3 x 7 s
    // call timeouts; 22 s guarantees the flight always
    // settles and records its negative rest.
    private const val FLIGHT_TIMEOUT_MS = 22_000L

    /** One backend probe: DNS legs RACE, first real title
     * wins. Sequential legs were the >90%-missing mechanism
     * on the owner phone: a dead/slow app-DNS leg burned its
     * full 7 s call timeout before the system/Smart leg was
     * even tried, while the caller gave up at 4 s and fell
     * into the 4-wide Details-load fallback — a whole feed
     * of blank cards queued there for 25 s each. Racing the
     * legs costs at most 3 tiny post.php requests and the
     * first answer (live: ~0.4-1.4 s) wins. */
    private suspend fun fetchTitle(ott: String, id: String): String =
        try {
            coroutineScope {
                val jobs = legs().map { (legName, legClient) ->
                    async(Dispatchers.IO) { fetchTitleLeg(ott, id, legName, legClient) }
                }
                var result = ""
                while (result.isBlank() && jobs.any { it.isActive }) {
                    for (job in jobs) {
                        if (job.isCompleted) {
                            val r = try { job.await() } catch (e: Exception) { "" }
                            if (r.isNotBlank()) { result = r; break }
                        }
                    }
                    if (result.isBlank() && jobs.any { it.isActive }) delay(25L)
                }
                jobs.forEach { it.cancel() }
                result
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }

    private fun fetchTitleLeg(
        ott: String,
        id: String,
        legName: String,
        legClient: OkHttpClient,
    ): String = try {
        val req = Request.Builder()
            .url("$BASE?id=" + URLEncoder.encode(id, "UTF-8"))
            .header("User-Agent", UA)
            .header("ott", ott)
            .header("Referer", "https://tv.imgcdn.kim/newtv/")
            .header("Accept", "application/json")
            .build()
        legClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.i("CncTitle", "ott=$ott leg=$legName http=${resp.code}")
                return@use ""
            }
            val body = resp.body?.string() ?: return@use ""
            val obj = JSONObject(body)
            listOf("title", "title_name", "name")
                .firstNotNullOfOrNull { k ->
                    obj.optString(k, "").trim().takeIf {
                        it.isNotBlank() && !it.equals("null", ignoreCase = true)
                    }
                } ?: ""
        }
    } catch (e: Exception) {
        Log.i("CncTitle", "ott=$ott leg=$legName fail=${e.javaClass.simpleName}")
        ""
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
