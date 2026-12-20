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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Dns
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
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
    private const val MAX_CACHE = 10000
    private const val NEGATIVE_MS = 3_000L

    // (CNC/DNS audit) The resolver used plain system DNS
    // always, ignoring the app DNS setting — on a network
    // where system DNS cannot reach tv.imgcdn.kim every
    // title stayed blank while posters (app DNS) arrived.
    // Client now follows the app DNS mode, rebuilds on mode
    // change, and clears the negative cache with it.
    @Volatile private var appContext: Context? = null
    @Volatile private var dnsMode: Int = 9
    @Volatile private var cachedClient: Pair<Int, OkHttpClient>? = null

    /** Worker batch fetcher (auth inside): items JSON -> titles JSON. */
    @Volatile var batchFetcher: ((String) -> String)? = null

    // Playback/content-load gate for BULK title work. Bulk
    // whole-feed healing used to bypass TitleEnricher's
    // playback gate entirely: hundreds of async(IO) title
    // flights kept hitting the same backend (post.php /
    // Worker batch) and the shared IO dispatcher while a
    // CNC play was resolving/playing — traffic CloudStream
    // never generates. Play starting now cancels bulk-only
    // flights + direct calls and bulk passes stop launching;
    // single priority titleFor (visible card / play-title
    // repair) is never gated, so instant titles keep
    // working, and the enrichment queue backstop resumes
    // bulk misses after playback.
    private val playbackGateSeq =
        java.util.concurrent.atomic.AtomicLong(0)

    fun onPlaybackStarted() {
        playbackGateSeq.incrementAndGet()
        var cancelled = 0
        for ((key, flight) in flights) {
            if (flight.bulkOnly.get()) {
                flight.job?.cancel()
                flight.done.complete("")
                flights.remove(key, flight)
                cancelled++
            }
        }
        for (call in bulkDirectCalls) {
            try { call.cancel() } catch (e: Exception) { }
        }
        bulkDirectCalls.clear()
        synchronized(batchLock) {
            batchPriorityQueue.removeAll { it.bulk }
            batchBackgroundQueue.removeAll { it.bulk }
        }
        if (cancelled > 0) {
            Log.i("CncTitle", "playback gate: cancelled bulk flights=$cancelled")
        }
    }

    private fun playbackActive(): Boolean =
        TitleEnricher.playbackActive

    // (WiFi/mobile audit) Title pool sockets + negative
    // cache belong to the old network; evict/clear on a
    // debounced network change (DNS mode untouched).
    private val networkEvictListener: () -> Unit = {
        try { cachedClient?.second?.connectionPool?.evictAll() }
        catch (e: Exception) { }
        synchronized(negativeUntil) { negativeUntil.clear() }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        SmartDns.init(context.applicationContext)
        SmartDns.addNetworkChangeListener(networkEvictListener)
    }

    fun onDnsModeChanged(mode: Int) {
        dnsMode = mode
        synchronized(this) {
            cachedClient?.second?.connectionPool?.evictAll()
            cachedClient = null
        }
        synchronized(negativeUntil) { negativeUntil.clear() }
        Log.i("CncTitle", "dns mode -> $mode, client rebuilt")
    }

    /**
     * (v2.9.2) ONE direct-fallback client for the whole
     * resolver: HTTP/2 multiplexing over a retained pool,
     * bounded to 16 in flight. The previous shape kept
     * separate app/system/Smart clients and could walk
     * sequential DNS legs per card, multiplying sockets and
     * connection churn against one small host. Worker batch
     * is primary; this client is only the direct fallback.
     * It follows the user's app DNS mode exactly (Automatic
     * = SmartDns); a mode change replaces the one client and
     * evicts the old pool, never races legs.
     */
    private fun buildDirectClient(mode: Int): OkHttpClient =
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .dispatcher(okhttp3.Dispatcher().apply {
                maxRequests = DIRECT_CONCURRENCY
                maxRequestsPerHost = DIRECT_CONCURRENCY
            })
            .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
            .dns(PosterLoader.dnsForMode(mode))
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .build()

    private fun directClient(): OkHttpClient {
        val mode = PosterLoader.currentDnsMode()
        cachedClient?.let { if (it.first == mode) return it.second }
        synchronized(this) {
            cachedClient?.let { if (it.first == mode) return it.second }
            if (mode == 9) appContext?.let { SmartDns.init(it) }
            val old = cachedClient?.second
            val built = buildDirectClient(mode)
            cachedClient = mode to built
            old?.connectionPool?.evictAll()
            return built
        }
    }

    // (v2.9.5 measured 2026-12-20) Origin queues at high
    // concurrency: first-40 wall 1.66s at 8, 2.80s at 32.
    // 16 keeps whole-feed throughput without the tail penalty.
    private const val DIRECT_CONCURRENCY = 16
    // Background direct probes may use 12 of the 16 slots;
    // 4 stay reserved so a visible card never queues behind
    // a full background wave.
    private val directSemaphore = Semaphore(DIRECT_CONCURRENCY)
    private val directBackgroundSemaphore = Semaphore(12)

    /** Cheap title-only card: blank title, poster present,
     * CNC id + ott known — post.php is the whole heal. */
    fun isCheapTitleCard(item: HomeItem): Boolean =
        (item.title.isBlank() ||
            item.title.trim().equals("Untitled", ignoreCase = true) ||
            item.title.trim().equals("null", ignoreCase = true)) &&
            item.url.trimStart().startsWith("{") &&
            item.url.contains("\"id\"") &&
            (ottFor(item.providerName, item.apiName) != null ||
                item.poster.contains("imgcdn.kim/pv/") ||
                item.poster.contains("imgcdn.kim/hs/"))

    /** ott|id -> real title (success only, bounded LRU).
     * The old ConcurrentHashMap cleared ALL 10k titles when
     * full — every healed name then re-probed at once. */
    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, String>,
        ): Boolean = size > MAX_CACHE
    }
    /** ott|id -> epoch ms until which a failed probe rests.
     * Short: a transient failure must not pin a blank name. */
    private val negativeUntil = object : LinkedHashMap<String, Long>(256, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Long>,
        ): Boolean = size > MAX_CACHE
    }

    private fun cacheGet(key: String): String? =
        synchronized(cache) { cache[key] }

    private fun cachePut(key: String, title: String) {
        synchronized(cache) { cache[key] = title }
    }

    private fun negativeRestUntil(key: String): Long =
        synchronized(negativeUntil) { negativeUntil[key] ?: 0L }

    private fun negativePut(key: String, until: Long) {
        synchronized(negativeUntil) { negativeUntil[key] = until }
    }

    private fun negativeRemove(key: String) {
        synchronized(negativeUntil) { negativeUntil.remove(key) }
    }

    /** ott code for a CNC inner name, or null when the name is
     * not one of the seven inners. */
    private val NON_LETTER_REGEX = Regex("[^a-z]")

    fun ottFor(providerName: String, apiName: String): String? {
        for (raw in arrayOf(providerName, apiName)) {
            if (raw.isBlank()) continue
            val n = raw.lowercase().replace(NON_LETTER_REGEX, "")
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

    /** ott|id identity of a cheap card, computed once. */
    private fun keyOf(item: HomeItem): String? {
        val ott = ottFor(item.providerName, item.apiName)
            ?: when {
                item.poster.contains("imgcdn.kim/pv/") -> "pv"
                item.poster.contains("imgcdn.kim/hs/") -> "hs"
                else -> return null
            }
        val id = cncIdOf(item.url) ?: return null
        return "$ott|$id"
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

    suspend fun titleFor(item: HomeItem, priority: Boolean = false, force: Boolean = false, bulk: Boolean = false): String {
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
        cacheGet(key)?.let { return it }
        if (!force && negativeRestUntil(key) > System.currentTimeMillis()) return ""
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
        val flight = Flight(
            CompletableDeferred(),
            java.util.concurrent.atomic.AtomicBoolean(bulk),
        )
        val existing = flights.putIfAbsent(key, flight)
        if (existing != null) {
            // A non-bulk waiter makes the flight uncancellable
            // by the playback gate (instant titles win).
            if (!bulk) existing.bulkOnly.set(false)
            return existing.done.await()
        }
        flight.job = flightScope.launch {
            try {
                val title = withTimeoutOrNull(FLIGHT_TIMEOUT_MS) {
                    raceTitle(ott, id, priority, bulk)
                } ?: ""
                if (title.isNotBlank()) {
                    cachePut(key, title)
                    negativeRemove(key)
                } else if (!bulk || !playbackActive()) {
                    // A gate-cancelled bulk flight records no
                    // negative rest: titles must heal at once
                    // when the user returns to the feed.
                    negativePut(key, System.currentTimeMillis() + NEGATIVE_MS)
                }
                flight.done.complete(title)
            } catch (e: CancellationException) {
                flight.done.complete("")
            } catch (e: Exception) {
                flight.done.complete("")
            } finally {
                flights.remove(key, flight)
            }
        }
        return flight.done.await()
    }


    /**
     * (v2.9.5) Title-first whole-feed bulk heal. The per-card
     * enrichment queue only promoted 24 cards, parked the
     * background wave during feed load, and a race miss then
     * held a cheap-lane slot through a 25 s Details load —
     * so titles arrived, but not all and not instant, until
     * Details+back healed one card. Bulk launches EVERY
     * blank CNC card in the feed at once through the same
     * single-flight race (Worker chunks of 40, four lanes;
     * direct HTTP/2 capped 16), paints each title as it
     * lands, then force-retries misses once immediately
     * (negative rest bypassed). No Details dependency.
     */
    suspend fun bulkTitles(
        items: List<HomeItem>,
        priority: Boolean,
        onTitle: (HomeItem, String) -> Unit,
    ): Int {
        // Identity computed ONCE per card (ott + id parse used to
        // repeat in distinct/filter/finally — 3x per card).
        val seen = HashSet<String>()
        val all = mutableListOf<Pair<HomeItem, String>>()
        for (item in items) {
            if (!isCheapTitleCard(item)) continue
            val key = keyOf(item) ?: continue
            if (seen.add(key)) all.add(item to key)
        }
        // Repeated derives must not relaunch the whole bulk:
        // keys already bulk-healing are skipped this pass.
        // Playback gate: bulk never starts during playback.
        // Priority bulk is the feed's own instant-title work
        // (allowed during feed load); neighbour/background bulk
        // also yields to a foreground feed + content load.
        if (playbackActive()) return 0
        if (!priority && (TitleEnricher.isForegroundBusy() ||
                TitleEnricher.isForegroundFeedActive())
        ) return 0
        val gateSeq = playbackGateSeq.get()
        val targets = all.filter { bulkInFlight.add(it.second) }
        if (targets.isEmpty()) return 0
        val healed = java.util.concurrent.atomic.AtomicInteger(0)
        fun gated(): Boolean = playbackActive() ||
            playbackGateSeq.get() != gateSeq ||
            (!priority && TitleEnricher.isForegroundFeedActive())
        suspend fun pass(
            list: List<Pair<HomeItem, String>>,
            force: Boolean,
        ): List<Pair<HomeItem, String>> {
            val misses = java.util.Collections.synchronizedList(
                mutableListOf<Pair<HomeItem, String>>(),
            )
            // Fixed 12 lanes pulling from one index: the old
            // shape launched one coroutine per card (hundreds
            // suspended on a semaphore, all on shared IO).
            val nextIndex = java.util.concurrent.atomic.AtomicInteger(0)
            coroutineScope {
                val lanes = (1..minOf(12, list.size)).map {
                    async(Dispatchers.IO) {
                        while (true) {
                            val i = nextIndex.getAndIncrement()
                            if (i >= list.size) break
                            val (item, _) = list[i]
                            if (gated()) {
                                misses.add(list[i])
                                continue
                            }
                            val t = withTimeoutOrNull(9_000L) {
                                titleFor(item, priority, force, bulk = true)
                            } ?: ""
                            if (t.isNotBlank()) {
                                healed.incrementAndGet()
                                onTitle(item, t)
                            } else {
                                misses.add(list[i])
                            }
                        }
                    }
                }
                lanes.forEach { it.await() }
            }
            return misses
        }
        try {
            val misses = pass(targets, force = false)
            // No force-retry pass into a running playback.
            if (misses.isNotEmpty() && !gated()) {
                pass(misses, force = true)
            }
        } finally {
            for ((_, key) in targets) bulkInFlight.remove(key)
        }
        Log.i("CncTitle", "bulk targets=${targets.size} healed=${healed.get()} priority=$priority")
        return healed.get()
    }

    private val bulkInFlight =
        java.util.Collections.newSetFromMap(
            java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    private class Flight(
        val done: CompletableDeferred<String>,
        val bulkOnly: java.util.concurrent.atomic.AtomicBoolean,
    ) {
        @Volatile var job: Job? = null
    }

    /** In-flight probes by ott|id (single-flight, above). */
    private val flights = ConcurrentHashMap<String, Flight>()

    // Bulk concurrency is the fixed 12 lanes in bulkTitles.

    /** Direct OkHttp calls owned by bulk flights, cancelled
     * outright when playback starts (coroutine cancellation
     * alone cannot interrupt a blocking execute()). */
    private val bulkDirectCalls =
        java.util.Collections.newSetFromMap(
            ConcurrentHashMap<okhttp3.Call, Boolean>(),
        )
    private val flightScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Whole-flight bound: deduped legs are at most 3 x 7 s
    // call timeouts; 22 s guarantees the flight always
    // settles and records its negative rest.
    private const val FLIGHT_TIMEOUT_MS = 35_000L // batch wait + queued direct call

    /**
     * (v2.9.4) Worker batch and direct HTTP/2 RACE; first
     * real title wins, loser cancelled. The old sequential
     * shape waited up to 15 s on the Worker (auth/rate/
     * upstream failure was silent) before even starting
     * the direct probe — a dead batch path alone could
     * strand a whole first screen. Visible cards race at
     * once; background cards give the shared-cache batch a
     * short head start so the common case stays one batch
     * request, then race. No DNS-leg racing/client churn:
     * direct is still the one multiplexed client.
     */
    private suspend fun raceTitle(
        ott: String, id: String, priority: Boolean,
        bulk: Boolean = false,
    ): String = coroutineScope {
        val winner = CompletableDeferred<String>()
        var remaining = 2
        fun settle(t: String) {
            synchronized(winner) {
                if (t.isNotBlank() && !winner.isCompleted) {
                    winner.complete(t)
                } else if (--remaining == 0 && !winner.isCompleted) {
                    winner.complete("")
                } else {
                    // one leg settled blank; other still racing
                }
            }
        }
        val batchJob = launch {
            settle(try {
                withTimeoutOrNull(if (priority) 4_000L else 6_000L) {
                    batchTitle(ott, id, priority, bulk)
                } ?: ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { "" })
        }
        val directJob = launch {
            if (!priority) delay(600L)
            settle(try {
                fetchTitle(ott, id, priority, bulk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { "" })
        }
        try {
            winner.await()
        } finally {
            batchJob.cancel()
            directJob.cancel()
        }
    }

    // Batch coalescing: concurrent titleFor calls collect for
    // 75 ms, then Worker requests of <=40 ids run at most
    // four chunks in parallel (server does parallel upstream
    // + shared D1 cache). Visible waiters are selected into
    // the next chunk before background waiters, preserving
    // arrival order inside each class. Misses fall back to
    // the one direct HTTP/2 client in the flight above.
    private data class BatchWaiter(
        val ott: String,
        val id: String,
        val priority: Boolean,
        val seq: Long,
        val done: CompletableDeferred<String>,
        val bulk: Boolean = false,
    )
    // Two FIFO queues (priority / background): taking a chunk
    // used to sort the WHOLE queue per 40 ids.
    private val batchLock = Any()
    private val batchPriorityQueue = ArrayDeque<BatchWaiter>()
    private val batchBackgroundQueue = ArrayDeque<BatchWaiter>()
    private val batchSeq = java.util.concurrent.atomic.AtomicLong(0)
    private var batchDraining = false

    private suspend fun batchTitle(
        ott: String, id: String, priority: Boolean,
        bulk: Boolean = false,
    ): String {
        if (batchFetcher == null) return ""
        val waiter = BatchWaiter(
            ott, id, priority, batchSeq.incrementAndGet(),
            CompletableDeferred(), bulk,
        )
        val startDrain = synchronized(batchLock) {
            if (priority) batchPriorityQueue.addLast(waiter)
            else batchBackgroundQueue.addLast(waiter)
            if (batchDraining) false else {
                batchDraining = true
                true
            }
        }
        if (startDrain) {
            flightScope.launch {
                delay(25L)
                drainBatch()
            }
        }
        val result = try {
            withTimeoutOrNull(10_000L) { waiter.done.await() }
        } catch (e: CancellationException) {
            // Gate-cancelled bulk waiter leaves the queue at
            // once instead of riding the next Worker chunk.
            synchronized(batchLock) {
                batchPriorityQueue.remove(waiter)
                batchBackgroundQueue.remove(waiter)
            }
            throw e
        }
        if (result == null) synchronized(batchLock) {
            batchPriorityQueue.remove(waiter)
            batchBackgroundQueue.remove(waiter)
        }
        return result ?: ""
    }

    private fun takeBatchChunk(): List<BatchWaiter> = synchronized(batchLock) {
        val chunk = mutableListOf<BatchWaiter>()
        while (chunk.size < 40 && batchPriorityQueue.isNotEmpty()) {
            chunk.add(batchPriorityQueue.removeFirst())
        }
        while (chunk.size < 40 && batchBackgroundQueue.isNotEmpty()) {
            chunk.add(batchBackgroundQueue.removeFirst())
        }
        chunk
    }

    private suspend fun drainBatch() {
        // Four Worker chunks in parallel; each finished lane
        // immediately takes the next visible-first chunk.
        coroutineScope {
            val lanes = (1..4).map {
                async {
                    while (true) {
                        val chunk = takeBatchChunk()
                        if (chunk.isEmpty()) break
                        fetchBatchChunk(chunk)
                    }
                }
            }
            lanes.forEach { it.await() }
        }
        // A waiter may have arrived just as the last lane saw
        // an empty queue and cleared batchDraining; if it was
        // added before that clear it is still queued here.
        val restart = synchronized(batchLock) {
            if (batchPriorityQueue.isNotEmpty() ||
                batchBackgroundQueue.isNotEmpty()
            ) {
                true
            } else {
                batchDraining = false
                false
            }
        }
        if (restart) drainBatch()
    }

    private suspend fun fetchBatchChunk(chunk: List<BatchWaiter>) {
        val titles = withContext(Dispatchers.IO) {
            try {
                val items = org.json.JSONArray()
                for (w in chunk) items.put(
                    JSONObject().put("ott", w.ott).put("id", w.id))
                val body = JSONObject().put("items", items).toString()
                val reply = batchFetcher?.invoke(body) ?: ""
                if (reply.isBlank()) null else JSONObject(reply)
            } catch (e: Exception) { null }
        }
        for (w in chunk) {
            val t = titles?.optString("${w.ott}|${w.id}", "")?.trim() ?: ""
            w.done.complete(
                if (t.equals("null", ignoreCase = true)) "" else t)
        }
    }

    private suspend fun fetchTitle(
        ott: String, id: String, priority: Boolean,
        bulk: Boolean = false,
    ): String {
        // One client, no DNS-leg racing. Background probes
        // additionally hold the 24-wide background permit so
        // visible probes keep reserved multiplex slots.
        return if (priority) {
            directSemaphore.withPermit {
                withContext(Dispatchers.IO) { fetchTitleDirect(ott, id, bulk) }
            }
        } else {
            directBackgroundSemaphore.withPermit {
                directSemaphore.withPermit {
                    withContext(Dispatchers.IO) { fetchTitleDirect(ott, id, bulk) }
                }
            }
        }
    }

    private fun fetchTitleDirect(
        ott: String, id: String, bulk: Boolean = false,
    ): String = try {
        val req = Request.Builder()
            .url("$BASE?id=" + URLEncoder.encode(id, "UTF-8"))
            .header("User-Agent", UA)
            .header("ott", ott)
            .header("Referer", "https://tv.imgcdn.kim/newtv/")
            .header("Accept", "application/json")
            .build()
        val call = directClient().newCall(req)
        if (bulk) bulkDirectCalls.add(call)
        try {
            call.execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.i("CncTitle", "ott=$ott direct http=${resp.code}")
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
        } finally {
            bulkDirectCalls.remove(call)
        }
    } catch (e: Exception) {
        Log.i("CncTitle", "ott=$ott direct fail=${e.javaClass.simpleName}")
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
    private val POSTER_V_REGEX =
        Regex("""imgcdn\.kim/poster/v/([A-Za-z0-9_-]+)\.jpg""")
    private val HS_V_REGEX =
        Regex("""imgcdn\.kim/hs/v/(?!166/)([A-Za-z0-9_-]+)\.jpg""")

    fun downsizedPoster(url: String): String {
        if (!url.contains("imgcdn.kim/")) return url
        // Verified live 2026-12-20: pv/v 1.48 MB -> pv/341
        // 9.6 KB; poster/v (Netflix numeric id) 58 KB ->
        // poster/341 39 KB; hs/v/<id> 51 KB -> hs/v/166/<id>
        // 17 KB. poster/341 does NOT exist for Prime/Hotstar
        // ids (404), so the id shape decides the small form.
        val posterV = POSTER_V_REGEX.find(url)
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
        if (HS_V_REGEX.containsMatchIn(url)) {
            return url.replace("imgcdn.kim/hs/v/", "imgcdn.kim/hs/v/166/")
        }
        return url
    }
}
