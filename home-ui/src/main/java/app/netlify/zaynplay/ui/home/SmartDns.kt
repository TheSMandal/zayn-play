package app.netlify.zaynplay.ui.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.ThreadContextElement
import okhttp3.Dns
import okhttp3.Interceptor
import kotlin.coroutines.CoroutineContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * (v2.11.1, PIECE 1 DNS) Smart DNS "Automatic"
 * (Settings -> DNS over HTTPS, first row). Manual choices
 * never enter this object.
 *
 * Owner rule 2026-12-24: NO Google/Cloudflare-first
 * priority. Automatic ordering is learned-best-first per
 * network + host, with a provider hint (set by host code
 * around provider calls, never required from plugins)
 * and a network-global score as fallbacks:
 * host score -> provider score -> network-global score
 * -> cold probe. Scores are the persisted EWMA/failure
 * records every leg already wrote; ordering now reads
 * them. Anti-flapping hysteresis (SmartDnsScoring
 * margin/dwell/cooldown + win streak) keeps a proven
 * incumbent first unless a challenger is proven better
 * by margin or the incumbent provably fails.
 *
 * Cold start (no learning for host/provider/network):
 * bounded parallel probe — the first COLD_PROBE_WIDTH
 * candidates launch together, the rest stagger in, and
 * the rotating candidate set is chosen by hash of
 * host+network so a 34-provider fan-out does not
 * stampede the same three endpoints. First success
 * wins; there is NO grace for any named resolver. Warm
 * lookups launch the best/incumbent first alone and
 * hedge on stagger/failure, with a short grace only to
 * prefer that incumbent when it is still in flight.
 * Every leg stays bounded (DoH 2.5 s, system legs on
 * the isolated pool, whole flight 6.5 s), one flight
 * per host is shared by all waiters, successes cache
 * 60 s tagged with the winning candidate, total
 * failures negative-cache 4 s, saturation never
 * negative-caches and is never scored as a candidate
 * failure. Connection-failure feedback demotes the
 * answer's candidate and rotates to the best-known
 * resolver for that host+network (not fixed-order-next).
 * Incumbents expire after 24 h to the best-scored
 * candidate, never back to a named seed.
 *
 * Saturation / hang bounds (TEST1/2 lesson, kept and
 * tightened): 8 hedged DoH legs in flight across ALL
 * hosts with a reserve for new flights, a per-flight
 * launched-leg cap (MAX_LEGS_PER_FLIGHT unless every
 * launched leg failed), foreground (provider/cloud)
 * leg priority over background (poster/title) legs so
 * poster rails cannot starve provider load, isolated
 * bounded system pool + hang breaker, single-flight,
 * deferral inside the flight deadline instead of fake
 * failure learning. Background legs still progress
 * whenever no foreground flight is active.
 *
 * Pinned clearance hosts (net89.cc, mlsbd.co,
 * movielinkbd.*) stay system-first ONLY while system
 * works. A proven system lookup/connect failure opens
 * a per-network poisoned cooldown (~30 min) during
 * which best-scored DoH goes first (system last); after
 * the cooldown system is retried first again. The
 * v2.10.2 dead-host demotion keeps its shape (system
 * alone first, bounded, 10 min), with score-ordered
 * fallback instead of fixed order.
 *
 * WiFi-vs-mobile: a default-network monitor fingerprints
 * the network (transport + validated + hash of its DNS
 * servers/private-DNS name; no SSID, no location);
 * incumbents/scores/demotions/poisoned marks are learned
 * per network, and a debounced change clears short-lived
 * state, bumps [networkGeneration] and evicts registered
 * connection pools. IPv4-first family learning after a
 * proven dual-stack connect failure is unchanged.
 * DoH bootstrap hosts stay IPv4 literals; the Cloudflare
 * alternate official endpoint (https://1.1.1.1/dns-query)
 * is still tried once on a fast hostname-endpoint
 * failure inside the same candidate budget. No
 * WARP/VPN/proxy relay, no SNI/TLS tricks, no guessed
 * mirrors — an ISP blocking the content IP/SNI itself
 * still blocks it; only a different network/relay could
 * change that, and no relay is implemented.
 *
 * Honest limits: this controls OkHttp DNS in the app/
 * poster/title/cloud clients only. It cannot control
 * Cronet (player), WebView (Cloudflare solve / plugin
 * bypass), plugin-internal DNS, or already-signed
 * stream URLs. Player recovery is unchanged this piece.
 */
object SmartDnsScoring {
    const val MARGIN = 0.70
    const val DWELL_MS = 10 * 60_000L
    const val COOLDOWN_MS = 5 * 60_000L
    const val FAILURE_PENALTY_MS = 3_000.0
    const val EWMA_ALPHA = 0.3
    const val DECAY_IDLE_MS = 30 * 60_000L

    data class Score(
        val ewmaMs: Double,
        val samples: Int,
        val failures: Int,
        val lastSwitchAtMs: Long,
        val updatedAtMs: Long = 0L,
    )

    fun record(
        prev: Score?,
        latencyMs: Long,
        success: Boolean,
        nowMs: Long,
    ): Score {
        val sample = if (success) {
            latencyMs.coerceIn(1, 10_000).toDouble()
        } else {
            FAILURE_PENALTY_MS
        }
        if (prev == null) {
            return Score(sample, 1, if (success) 0 else 1, nowMs, nowMs)
        }
        // Idle decay: month-old failures on another network
        // must not outweigh today's evidence.
        val idle = prev.updatedAtMs > 0 &&
            nowMs - prev.updatedAtMs > DECAY_IDLE_MS
        val baseSamples = if (idle) prev.samples / 2 else prev.samples
        val baseFailures = if (idle) prev.failures / 2 else prev.failures
        return Score(
            ewmaMs = prev.ewmaMs * (1 - EWMA_ALPHA) +
                sample * EWMA_ALPHA,
            samples = baseSamples + 1,
            failures = baseFailures + if (success) 0 else 1,
            lastSwitchAtMs = prev.lastSwitchAtMs,
            updatedAtMs = nowMs,
        )
    }

    /**
     * Challenger may replace the incumbent only when it is
     * proven better by the margin, has enough samples, and
     * the dwell/cooldown since the last switch has passed.
     * (Kept for score consumers; foreground selection now
     * learns from hedged outcomes + connection feedback.)
     */
    fun shouldSwitch(
        incumbent: Score?,
        challenger: Score?,
        nowMs: Long,
    ): Boolean {
        if (challenger == null || challenger.samples < 1) return false
        if (incumbent == null) return true
        val incumbentBroken = incumbent.failures > 0 &&
            incumbent.ewmaMs >= 1_000.0
        val incumbentSlow = incumbent.ewmaMs >= 800.0
        if (incumbentBroken) return challenger.ewmaMs < incumbent.ewmaMs
        if (incumbentSlow) {
            return challenger.samples >= 2 &&
                challenger.ewmaMs < incumbent.ewmaMs * 0.5
        }
        if (challenger.samples < 3) return false
        if (nowMs - incumbent.lastSwitchAtMs < DWELL_MS) return false
        if (nowMs - challenger.lastSwitchAtMs < COOLDOWN_MS &&
            challenger.samples < 5
        ) return false
        return challenger.ewmaMs < incumbent.ewmaMs * MARGIN
    }
}

object SmartDns : Dns {
    // Candidate SET only — list position is NOT priority
    // (owner rule 2026-12-24). Ordering comes from learned
    // scores per network+host/provider, or the rotating
    // cold probe. Manual DNS modes never enter SmartDns.
    val CANDIDATES = listOf(
        "google", "cloudflare", "system", "quad9",
        "adguard", "dnswatch", "dnssb", "canadianshield",
    )

    // Hedged-fallback bounds (see class doc). The script
    // model in scripts/smart-dns-checks.js parses these
    // numbers from this file, so they cannot drift apart.
    const val STAGGER_MS = 500L
    // Cold probe: first COLD_PROBE_WIDTH candidates launch
    // together (rotating set by host+network hash), the
    // rest stagger at COLD_STAGGER_MS. No named-resolver
    // grace on a cold flight.
    const val COLD_PROBE_WIDTH = 3
    const val COLD_STAGGER_MS = 250L
    // Per-flight launched-leg cap: one host may not hold
    // more than this many legs in flight; further
    // candidates launch only when every launched leg has
    // failed, inside the same deadline.
    const val MAX_LEGS_PER_FLIGHT = 4
    // Pinned-host system-poisoned cooldown per network.
    const val PINNED_POISONED_MS = 30 * 60_000L
    const val GRACE_MS = 300L
    const val CANDIDATE_BUDGET_MS = 2_500L
    const val SYSTEM_BUDGET_MS = 2_000L
    const val DEADLINE_MS = 6_500L
    const val ANSWER_TTL_MS = 60_000L
    const val NEGATIVE_TTL_MS = 4_000L
    const val ROTATE_COOLDOWN_MS = 30_000L
    const val DEMOTE_TTL_MS = 10 * 60_000L
    const val INCUMBENT_TTL_MS = 24 * 60 * 60_000L
    const val ENDPOINT_DEAD_MS = 60_000L
    const val WIN_STREAK_TO_SWITCH = 3
    const val FAMILY_PREF_TTL_MS = 30 * 60_000L
    const val NETWORK_DEBOUNCE_MS = 800L
    // Saturation safeguards (bounded/conservative; owner
    // order, manual exactness and WiFi bypass unchanged):
    // at most MAX_LEGS_IN_FLIGHT hedged legs exist at once
    // across ALL hosts, and legs past the first three of a
    // flight may not consume the last LEG_RESERVE permits,
    // so a burst of 8-leg flights cannot starve a new
    // host's first legs or overflow the
    // pool queue with stale work. A leg that cannot launch
    // yet is deferred inside its flight deadline, never
    // recorded as a candidate failure.
    const val MAX_LEGS_IN_FLIGHT = 8
    const val LEG_RESERVE = 2
    // System-resolver isolation: its own bounded pool
    // (6 core, 12 max, no queue) so OS-resolver hangs can
    // neither occupy DoH threads nor pile up queued tasks.
    // Admission is a pre-enqueue permit; exhaustion fails
    // fast. After a proven hang, Automatic's system leg
    // rests for SYSTEM_BREAKER_MS (pinned/demoted/manual
    // system legs still attempt exactly as before), which
    // preserves the remaining permits for them.
    const val MAX_SYSTEM_IN_FLIGHT = 4
    const val SYSTEM_BREAKER_MS = 30_000L
    // Network-flap rate limit: a settled change still
    // applies (cache clear + pool eviction, WiFi bypass),
    // but applies are at most one per this interval; a
    // change inside the interval is deferred and rechecked
    // against the then-settled network, never dropped.
    const val NETWORK_APPLY_MIN_INTERVAL_MS = 5_000L
    // Bootstrap clients are created once per candidate
    // (7 DoH + 1 alt) under atomic resolver creation;
    // this cap is a hard retention bound, not a target.
    const val MAX_BOOTSTRAP_CLIENTS = 16
    // (v2.11.4 F18) Learned-map eviction cap: every host-keyed
    // learned map (incumbents, demotions, poisoned marks,
    // family preference, rotate/family timestamps, win
    // streaks) is trimmed to this size, oldest/expired first
    // — the same 512 shape the answer/negative caches already
    // had. Best-working-first ordering and manual-mode
    // exactness are untouched: eviction only forgets the
    // stalest Automatic learning, which then relearns via the
    // ordinary cold probe. Scores keep their 1536 bound
    // (3 learning grains x 512: host / provider / global);
    // endpointDeadUntil is keyed by candidate name only
    // (<= 9 keys by construction).
    const val LEARNED_MAP_CAP = 512

    private val DOH = mapOf(
        "cloudflare" to ("https://cloudflare-dns.com/dns-query" to
            listOf("1.1.1.1", "1.0.0.1")),
        "google" to ("https://dns.google/dns-query" to
            listOf("8.8.8.8", "8.8.4.4")),
        "quad9" to ("https://dns.quad9.net/dns-query" to
            listOf("9.9.9.9", "149.112.112.112")),
        "adguard" to ("https://dns.adguard.com/dns-query" to
            listOf("94.140.14.140", "94.140.14.141")),
        "dnswatch" to ("https://resolver2.dns.watch/dns-query" to
            listOf("84.200.69.80", "84.200.70.40")),
        "dnssb" to ("https://doh.dns.sb/dns-query" to
            listOf("185.222.222.222", "45.11.45.11")),
        "canadianshield" to
            ("https://private.canadianshield.cira.ca/dns-query" to
                listOf("149.112.121.10", "149.112.122.10")),
    )

    /** Plugin own-bypass / clearance hosts: system pinned. */
    private fun isPinnedSystem(host: String): Boolean {
        val h = host.lowercase()
        // (DNS audit) imgcdn.kim UNPINNED: pinning it to
        // system DNS made CNC posters/titles hostage to a
        // broken ISP resolver while Automatic sat unused.
        return h == "net89.cc" || h.endsWith(".net89.cc") ||
            h == "mlsbd.co" || h.endsWith(".mlsbd.co") ||
            h.startsWith("movielinkbd.") || h.contains(".movielinkbd.")
    }

    private data class Answer(
        val ips: List<InetAddress>,
        val candidate: String,
        val atMs: Long,
    )

    // Alternate official DoH endpoint per candidate, tried
    // once only when the hostname endpoint fails FAST
    // (< ALT_FAST_FAIL_MS: RST/SNI-block shape, not a slow
    // network) and inside the candidate budget. Only
    // Cloudflare documents an IP-literal endpoint
    // (https://1.1.1.1/dns-query); Google documents
    // dns.google only, so no guessed IP endpoints for the
    // others. Same operator, same answers — the candidate
    // keeps its owner-order place.
    private val DOH_ALT = mapOf(
        "cloudflare" to "https://1.1.1.1/dns-query",
    )
    const val ALT_FAST_FAIL_MS = 1_000L
    const val ALT_BUDGET_MS = 1_500L

    private val resolvers = ConcurrentHashMap<String, Dns>()
    // Bootstrap clients behind the DoH resolvers, kept so a
    // network change can evict their pooled connections
    // (a pooled DoH connection from the old network fails
    // slow and marks a healthy endpoint dead).
    private val bootstrapClients =
        java.util.Collections.newSetFromMap(
            ConcurrentHashMap<OkHttpClient, Boolean>(),
        )
    private val incumbents = ConcurrentHashMap<String, String>()
    private val incumbentAt = ConcurrentHashMap<String, Long>()
    private val demotedUntil = ConcurrentHashMap<String, Long>()
    private val scores =
        ConcurrentHashMap<String, SmartDnsScoring.Score>()
    private val answerCache = ConcurrentHashMap<String, Answer>()
    private val negativeUntil = ConcurrentHashMap<String, Long>()
    private val endpointDeadUntil = ConcurrentHashMap<String, Long>()
    private val lastRotateAt = ConcurrentHashMap<String, Long>()
    private val winStreak =
        ConcurrentHashMap<String, Pair<String, Int>>()
    // Per-network IPv4-first preference expiry, keyed
    // "<networkKey>|<host>" like incumbents/demotions.
    private val familyPrefUntil = ConcurrentHashMap<String, Long>()
    private val lastFamilyAt = ConcurrentHashMap<String, Long>()
    // Pinned hosts whose system answer/lookup provably
    // failed on this network: best-scored DoH first until
    // this expiry, then system is retried first.
    private val pinnedPoisonedUntil =
        ConcurrentHashMap<String, Long>()

    // (v2.11.4 F18) Eviction helpers. Until-maps drop expired
    // entries first, then the soonest to expire; timestamp
    // maps drop the oldest; win streaks carry no timestamp,
    // so excess streaks (never the just-written host) are
    // dropped — a forgotten streak only delays an incumbent
    // switch by WIN_STREAK_TO_SWITCH wins, nothing breaks.
    private fun trimUntilMap(map: ConcurrentHashMap<String, Long>) {
        if (map.size <= LEARNED_MAP_CAP) return
        val now = System.currentTimeMillis()
        map.entries.removeIf { it.value <= now }
        if (map.size > LEARNED_MAP_CAP) {
            map.entries.sortedBy { it.value }
                .take(map.size - (LEARNED_MAP_CAP - 64))
                .forEach { map.remove(it.key) }
        }
    }

    private fun trimTimestampMap(map: ConcurrentHashMap<String, Long>) {
        if (map.size <= LEARNED_MAP_CAP) return
        map.entries.sortedBy { it.value }
            .take(map.size - (LEARNED_MAP_CAP - 64))
            .forEach { map.remove(it.key) }
    }

    private fun trimWinStreak(keepHost: String) {
        if (winStreak.size <= LEARNED_MAP_CAP) return
        var excess = winStreak.size - (LEARNED_MAP_CAP - 64)
        for (key in winStreak.keys) {
            if (excess <= 0) break
            if (key == keepHost) continue
            winStreak.remove(key)
            excess--
        }
    }

    private fun trimIncumbents() {
        if (incumbents.size <= LEARNED_MAP_CAP) return
        incumbents.keys
            .sortedBy { incumbentAt[it] ?: 0L }
            .take(incumbents.size - (LEARNED_MAP_CAP - 64))
            .forEach {
                incumbents.remove(it)
                incumbentAt.remove(it)
            }
    }

    // ---- Provider hint + leg lane (host-code context) ----
    // Set by host code around its own provider calls via
    // ProviderHintElement (a coroutine ThreadContextElement,
    // so the hint follows the provider coroutine across
    // dispatcher hops and is restored after). Plugins are
    // never required to set it; a plugin spawning its own
    // scope simply loses the hint and host+network learning
    // applies exactly as before. No plugin ABI change.
    private val providerHintLocal = ThreadLocal<String?>()

    class ProviderHintElement(
        private val hint: String?,
    ) : ThreadContextElement<String?> {
        companion object Key :
            CoroutineContext.Key<ProviderHintElement>
        override val key: CoroutineContext.Key<*> get() = Key
        override fun updateThreadContext(
            context: CoroutineContext,
        ): String? {
            val old = providerHintLocal.get()
            providerHintLocal.set(hint)
            return old
        }
        override fun restoreThreadContext(
            context: CoroutineContext,
            oldState: String?,
        ) {
            providerHintLocal.set(oldState)
        }
    }

    fun providerHintElement(hint: String?): ProviderHintElement =
        ProviderHintElement(
            hint?.replace('|', '/')?.trim()
                ?.takeIf { it.isNotBlank() }?.take(120),
        )

    private fun currentHint(): String? = providerHintLocal.get()

    // Foreground = provider/cloud traffic (the load the
    // owner sees fail); background = poster/title rails.
    // Background legs defer to foreground legs for pool
    // permits so a poster fan-out cannot starve provider
    // load; with no foreground flight active they use the
    // full pool. The lane is chosen by which Dns wrapper
    // the client holds, never by plugins.
    enum class Lane { FOREGROUND, BACKGROUND }
    private val laneLocal = ThreadLocal<Lane?>()
    private val foregroundFlights =
        java.util.concurrent.atomic.AtomicInteger(0)

    /** Background-lane view of SmartDns for poster/title
     * clients. Same learning, same bounds, lower leg
     * priority. */
    val backgroundDns: Dns = object : Dns {
        override fun lookup(
            hostname: String,
        ): List<InetAddress> {
            val old = laneLocal.get()
            laneLocal.set(Lane.BACKGROUND)
            try {
                return this@SmartDns.lookup(hostname)
            } finally {
                laneLocal.set(old)
            }
        }
    }

    private fun currentLane(): Lane =
        laneLocal.get() ?: Lane.FOREGROUND

    /** Shared Automatic-mode transport feedback for the
     * poster/title/cloud clients (the engine client keeps
     * its identical interceptor in RequestsHelper). A DNS
     * answer can resolve yet be unusable (blocked/
     * geo-shifted IPs): on a connect/SSL/connect-timeout
     * failure — never a plain lookup failure and never a
     * cancellation — SmartDns demotes that candidate and
     * rotates the host to its best-known resolver, so the
     * retry uses a different DNS. Manual modes untouched:
     * [isAutomatic] is checked per failure. */
    fun feedbackInterceptor(
        isAutomatic: () -> Boolean,
    ): Interceptor = Interceptor { chain ->
        try {
            chain.proceed(chain.request())
        } catch (e: java.io.IOException) {
            val dnsSignal = e is java.net.ConnectException ||
                e is javax.net.ssl.SSLException ||
                (e is java.net.SocketTimeoutException &&
                    e.message?.contains(
                        "connect", ignoreCase = true,
                    ) == true)
            if (dnsSignal && isAutomatic() &&
                !chain.call().isCanceled()
            ) {
                noteConnectionFailure(
                    chain.request().url.host,
                    sslFailure =
                        e is javax.net.ssl.SSLException,
                )
            }
            throw e
        }
    }

    /** Current network fingerprint (see class doc). Learned
     * state is keyed by it, so WiFi and mobile each keep
     * their own incumbents/scores and switching back
     * reuses them instead of relearning or flip-flopping. */
    @Volatile private var networkKey: String = "unknown"
    @Volatile private var pendingNetworkKey: String? = null
    // Flap control, guarded by networkLock: exactly one
    // pending check (rescheduled on every event, so the
    // debounce is a quiet period, not first-event + 800 ms)
    // and the last apply time for the rate limit above.
    private val networkLock = Any()
    private var pendingNetworkCheck: ScheduledFuture<*>? = null
    private var lastNetworkApplyAtMs = 0L

    /** Bumped on every applied network change. Manual-mode
     * DNS caches (engine CachedDns, poster cache) compare
     * against it and drop answers from the old network
     * without changing the chosen resolver. */
    val networkGeneration = AtomicLong(0L)
    private val networkListeners = CopyOnWriteArrayList<() -> Unit>()
    private val networkScheduler: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "smart-dns-network").apply { isDaemon = true }
        }
    @Volatile private var monitorStarted = false

    private fun hostKey(host: String) = "$networkKey|$host"

    /** Register a pool-eviction listener for network
     * changes (idempotent per instance). */
    fun addNetworkChangeListener(listener: () -> Unit) {
        if (networkListeners.none { it === listener }) {
            networkListeners += listener
        }
    }
    private val inFlight =
        ConcurrentHashMap<String, CompletableFuture<List<InetAddress>>>()

    // Bounded pool for hedged DoH legs only. Admission is
    // the legPermit semaphore below (20 < 24 threads), so
    // legs run on arrival and the small queue is only a
    // burst buffer: the old 24+160 shape let 8 legs/host
    // from a 35-provider/poster fan-out fill the queue with
    // work that was stale (past its flight deadline) before
    // it started, then reject fresh hosts' first legs as
    // fake candidate failures. Saturation now defers a leg
    // inside its own flight instead (see hedge()).
    private val dnsExecutor = ThreadPoolExecutor(
        8, 8, 60L, TimeUnit.SECONDS,
        ArrayBlockingQueue(16),
        { r -> Thread(r, "smart-dns").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    )
    private val legPermits = Semaphore(MAX_LEGS_IN_FLIGHT)
    // Dns.SYSTEM cannot be interrupted once inside the OS
    // resolver, so it gets its OWN pool: 6 core threads,
    // growing to 12 only while all core threads are busy,
    // SynchronousQueue (no queued pile-up behind a dead
    // ISP resolver), 60 s idle shrink. A hang therefore
    // poisons at most this pool, never the DoH legs, and
    // fresh threads remain available for other hosts while
    // the first hangers sit in the OS resolver.
    private val systemExecutor = ThreadPoolExecutor(
        2, MAX_SYSTEM_IN_FLIGHT, 60L, TimeUnit.SECONDS,
        SynchronousQueue(),
        { r -> Thread(r, "smart-dns-system").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    )
    // Pre-enqueue admission for system lookups (permit is
    // taken by the launcher, released by the task that ran
    // the lookup — including after a caller timeout, so
    // abandoned lookups stay counted until they return).
    private val systemPermits = Semaphore(MAX_SYSTEM_IN_FLIGHT)
    // Automatic-only system-leg breaker (see constants).
    @Volatile private var systemBreakerUntilMs = 0L

    private fun noteSystemHang() {
        systemBreakerUntilMs =
            System.currentTimeMillis() + SYSTEM_BREAKER_MS
    }

    /** Saturation is not a DNS answer: it must not enter
     * the negative cache or candidate learning. */
    private class DnsSaturatedException(hostname: String) :
        UnknownHostException(hostname)
    private val persistExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "smart-dns-persist").apply { isDaemon = true }
    }
    private val persistPending = AtomicBoolean(false)
    @Volatile private var storeFile: File? = null
    @Volatile private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            storeFile = File(context.filesDir, "smart-dns.json")
            // Monitor even in manual DNS modes: network
            // changes must invalidate manual caches/pools
            // too (chosen resolver itself never changes).
            startNetworkMonitor(context.applicationContext)
            try {
                val f = storeFile ?: return
                if (!f.exists() || f.length() > 256 * 1024) return
                val obj = JSONObject(f.readText())
                // priorityVersion 2104: learned state is
                // keyed per network ("<networkKey>|<host>").
                // Older files keyed by host only (and before
                // that, poisoned incumbents): drop once and
                // relearn per network via the cold probe.
                if (obj.optInt("priorityVersion", 0) >= 2104) {
                    val now = System.currentTimeMillis()
                    val inc = obj.optJSONObject("incumbents")
                    val incAt = obj.optJSONObject("incumbentAt")
                    inc?.keys()?.forEach { host ->
                        val v = inc.optString(host, "")
                        if (v in CANDIDATES && host.contains('|')) {
                            incumbents[host] = v
                            incumbentAt[host] =
                                incAt?.optLong(host, now) ?: now
                        }
                    }
                    val dem = obj.optJSONObject("demotedUntil")
                    dem?.keys()?.forEach { host ->
                        val until = dem.optLong(host, 0L)
                        if (until > now) demotedUntil[host] = until
                    }
                    val poi = obj.optJSONObject(
                        "pinnedPoisonedUntil",
                    )
                    poi?.keys()?.forEach { host ->
                        val until = poi.optLong(host, 0L)
                        if (until > now) {
                            pinnedPoisonedUntil[host] = until
                        }
                    }
                }
                val sc = if (obj.optInt("priorityVersion", 0) >= 2104) {
                    obj.optJSONObject("scores")
                } else null
                sc?.keys()?.forEach { key ->
                    val o = sc.optJSONObject(key) ?: return@forEach
                    scores[key] = SmartDnsScoring.Score(
                        ewmaMs = o.optDouble("e", 0.0),
                        samples = o.optInt("n", 0),
                        failures = o.optInt("f", 0),
                        lastSwitchAtMs = o.optLong("t", 0L),
                        updatedAtMs = o.optLong("u", 0L),
                    )
                }
                // (v2.11.4 F18) Persisted state from older
                // builds may exceed the learned-map cap.
                trimIncumbents()
                trimUntilMap(demotedUntil)
                trimUntilMap(pinnedPoisonedUntil)
            } catch (e: Exception) {
                // Corrupt local state: start fresh, never crash.
                incumbents.clear()
                incumbentAt.clear()
                demotedUntil.clear()
                pinnedPoisonedUntil.clear()
                scores.clear()
            }
        }
    }

    /** Fingerprint of the default network: transport +
     * validated + hash of DNS servers / private-DNS name.
     * Distinguishes Alliance WiFi from mobile data (and a
     * captive-portal WiFi before/after validation) without
     * SSID or location permission. "none" when offline. */
    private fun fingerprint(context: Context): String {
        return try {
            val cm = context.getSystemService(
                Context.CONNECTIVITY_SERVICE,
            ) as? ConnectivityManager ?: return "unknown"
            val net = cm.activeNetwork ?: return "none"
            val caps = cm.getNetworkCapabilities(net)
            val transport = when {
                caps == null -> "other"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
                else -> "other"
            }
            val validated = if (caps?.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_VALIDATED,
                ) == true
            ) "1" else "0"
            val lp = cm.getLinkProperties(net)
            val dnsPart = lp?.dnsServers
                ?.map { it.hostAddress ?: "" }
                ?.sorted()?.joinToString(",") ?: ""
            // getPrivateDnsServerName is API 28+ (minSdk 26).
            val privateDns = if (
                android.os.Build.VERSION.SDK_INT >= 28
            ) {
                lp?.privateDnsServerName ?: ""
            } else {
                ""
            }
            val hash = (dnsPart + "|" + privateDns).hashCode()
                .toString(16)
            "$transport.$validated.$hash"
        } catch (e: Exception) {
            "unknown"
        }
    }

    private fun startNetworkMonitor(context: Context) {
        if (monitorStarted) return
        monitorStarted = true
        // Baseline immediately (not rate-limited, and it
        // does not start the rate-limit clock, so a genuine
        // switch seconds after boot still applies at once);
        // later changes debounce + rate-limit.
        applyNetworkKey(fingerprint(context), initial = true)
        try {
            val cm = context.getSystemService(
                Context.CONNECTIVITY_SERVICE,
            ) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) =
                        scheduleNetworkCheck(context)
                    override fun onLost(network: Network) =
                        scheduleNetworkCheck(context)
                    override fun onCapabilitiesChanged(
                        network: Network,
                        caps: NetworkCapabilities,
                    ) = scheduleNetworkCheck(context)
                    override fun onLinkPropertiesChanged(
                        network: Network,
                        lp: android.net.LinkProperties,
                    ) = scheduleNetworkCheck(context)
                },
            )
        } catch (e: Exception) {
            // No monitor (rare OEM): TTLs/feedback still
            // bound staleness; never crash for DNS.
            Log.i("SmartDns", "network monitor unavailable")
        }
    }

    /** Debounced/coalesced + rate-limited: exactly one
     * pending check exists; every callback reschedules it,
     * so a WiFi<->mobile flap must be quiet for the full
     * debounce before anything applies, and applies (cache
     * clear + generation bump + pool evictions) happen at
     * most once per NETWORK_APPLY_MIN_INTERVAL_MS. A
     * settled change inside that interval is deferred to
     * its end and rechecked then — the final network still
     * applies, eviction storms do not. Returning to the
     * current fingerprint cancels the pending check. */
    private fun scheduleNetworkCheck(context: Context) {
        val candidate = fingerprint(context)
        synchronized(networkLock) {
            if (candidate == networkKey) {
                pendingNetworkKey = null
                pendingNetworkCheck?.cancel(false)
                pendingNetworkCheck = null
                return
            }
            pendingNetworkKey = candidate
            pendingNetworkCheck?.cancel(false)
            pendingNetworkCheck = networkScheduler.schedule({
                checkSettledNetwork(context)
            }, NETWORK_DEBOUNCE_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun checkSettledNetwork(context: Context) {
        // Recompute at apply time: only the settled
        // default network counts.
        val settled = fingerprint(context)
        synchronized(networkLock) {
            pendingNetworkCheck = null
            if (settled == networkKey) {
                pendingNetworkKey = null
                return
            }
            if (settled != pendingNetworkKey) {
                // Changed again without a callback reaching
                // us first: treat as a fresh candidate and
                // require a new quiet period.
                pendingNetworkKey = settled
                pendingNetworkCheck = networkScheduler.schedule({
                    checkSettledNetwork(context)
                }, NETWORK_DEBOUNCE_MS, TimeUnit.MILLISECONDS)
                return
            }
            val waitMs = lastNetworkApplyAtMs +
                NETWORK_APPLY_MIN_INTERVAL_MS -
                System.currentTimeMillis()
            if (waitMs > 0L) {
                // Rate limit: defer, do not drop. The
                // recheck recomputes the settled network,
                // so flapping during the wait still lands
                // on the final fingerprint exactly once.
                pendingNetworkCheck = networkScheduler.schedule({
                    checkSettledNetwork(context)
                }, waitMs, TimeUnit.MILLISECONDS)
                return
            }
            pendingNetworkKey = null
            applyNetworkKey(settled)
        }
    }

    private fun applyNetworkKey(newKey: String, initial: Boolean = false) {
        if (newKey == networkKey) return
        val old = networkKey
        networkKey = newKey
        if (!initial) {
            synchronized(networkLock) {
                lastNetworkApplyAtMs = System.currentTimeMillis()
            }
        }
        // Short-lived state belongs to the old network.
        // Per-network incumbents/scores/demotions stay
        // stored under their own keys for the return trip.
        answerCache.clear()
        negativeUntil.clear()
        endpointDeadUntil.clear()
        winStreak.clear()
        lastRotateAt.clear()
        lastFamilyAt.clear()
        networkGeneration.incrementAndGet()
        bootstrapClients.forEach { client ->
            try {
                client.connectionPool.evictAll()
            } catch (e: Exception) {
                // Best-effort pool eviction.
            }
        }
        Log.i(
            "SmartDns",
            "network $old -> $newKey gen=${networkGeneration.get()}",
        )
        networkListeners.forEach { listener ->
            try {
                listener()
            } catch (e: Exception) {
                // Pool eviction is best-effort.
            }
        }
    }

    private fun persist() {
        val f = storeFile ?: return
        // Coalesce: a burst of switches writes once, and
        // persistence never queues behind DNS work.
        if (!persistPending.compareAndSet(false, true)) return
        persistExecutor.execute {
            persistPending.set(false)
            try {
                val now = System.currentTimeMillis()
                val inc = JSONObject()
                val incAt = JSONObject()
                incumbents.entries
                    .sortedByDescending { incumbentAt[it.key] ?: 0L }
                    .take(768)
                    .forEach { (k, v) ->
                        inc.put(k, v)
                        incAt.put(k, incumbentAt[k] ?: now)
                    }
                val dem = JSONObject()
                demotedUntil.entries
                    .filter { it.value > now }
                    .take(128)
                    .forEach { (k, v) -> dem.put(k, v) }
                val poi = JSONObject()
                pinnedPoisonedUntil.entries
                    .filter { it.value > now }
                    .take(128)
                    .forEach { (k, v) -> poi.put(k, v) }
                val sc = JSONObject()
                scores.entries
                    .sortedByDescending { it.value.updatedAtMs }
                    .take(1536)
                    .forEach { (k, v) ->
                        sc.put(
                            k,
                            JSONObject()
                                .put("e", v.ewmaMs)
                                .put("n", v.samples)
                                .put("f", v.failures)
                                .put("t", v.lastSwitchAtMs)
                                .put("u", v.updatedAtMs),
                        )
                    }
                f.writeText(
                    JSONObject().put("priorityVersion", 2104)
                        .put("incumbents", inc)
                        .put("incumbentAt", incAt)
                        .put("demotedUntil", dem)
                        .put("pinnedPoisonedUntil", poi)
                        .put("scores", sc).toString(),
                )
            } catch (e: Exception) {
                // Best-effort local persistence.
            }
        }
    }

    private fun dohResolver(
        url: String,
        bootstrapIps: List<String>,
        budgetMs: Long,
    ): Dns {
        val client = OkHttpClient.Builder()
            // 2.5 s, close to the manual 3 s budget; the
            // hedge stagger, not a short cap, bounds total
            // time. The alternate-endpoint leg gets the
            // smaller ALT_BUDGET_MS so primary-fast-fail +
            // alt stays inside one candidate budget.
            .connectTimeout(budgetMs, TimeUnit.MILLISECONDS)
            .readTimeout(budgetMs, TimeUnit.MILLISECONDS)
            .writeTimeout(budgetMs, TimeUnit.MILLISECONDS)
            .callTimeout(budgetMs, TimeUnit.MILLISECONDS)
            .build()
        // Retention is bounded: resolvers are created
        // atomically once per candidate (7 DoH + 1 alt =
        // 8 clients), and this cap stops any future caller
        // from growing the eviction set without bound.
        if (bootstrapClients.size < MAX_BOOTSTRAP_CLIENTS) {
            bootstrapClients += client
        }
        return DnsOverHttps.Builder()
            .client(client)
            .url(url.toHttpUrl())
            .bootstrapDnsHosts(
                bootstrapIps.map { InetAddress.getByName(it) },
            )
            .build()
    }

    // Atomic creation: ConcurrentHashMap.getOrPut is NOT
    // atomic — racing first lookups each built a resolver
    // (and bootstrap clients retained forever in
    // bootstrapClients), with all but one discarded.
    // computeIfAbsent builds exactly one per candidate.
    private fun resolver(name: String): Dns =
        resolvers.computeIfAbsent(name) {
            val doh = DOH[name]
            if (doh == null) {
                Dns.SYSTEM
            } else {
                val primary = dohResolver(
                    doh.first, doh.second, CANDIDATE_BUDGET_MS,
                )
                val altUrl = DOH_ALT[name]
                if (altUrl == null) {
                    primary
                } else {
                    // Smart Bypass: hostname endpoint blocked
                    // fast (SNI/hostname filtering) -> one try
                    // on the same operator's documented
                    // IP-literal endpoint. A slow failure is a
                    // slow network, not a block: no alt leg,
                    // the hedge already launched the next
                    // candidate. Manual modes never enter here.
                    val alt = dohResolver(
                        altUrl, doh.second, ALT_BUDGET_MS,
                    )
                    object : Dns {
                        override fun lookup(
                            hostname: String,
                        ): List<InetAddress> {
                            val startMs = System.currentTimeMillis()
                            try {
                                return primary.lookup(hostname)
                            } catch (e: Exception) {
                                if (System.currentTimeMillis() -
                                    startMs >= ALT_FAST_FAIL_MS
                                ) throw e
                                return alt.lookup(hostname)
                            }
                        }
                    }
                }
            }
        }

    private fun scoreKey(host: String, candidate: String) =
        "$networkKey|$host|$candidate"

    private fun recordScoreRaw(
        keyHost: String,
        candidate: String,
        latencyMs: Long,
        success: Boolean,
    ) {
        val key = scoreKey(keyHost, candidate)
        val now = System.currentTimeMillis()
        scores.compute(key) { _, prev ->
            SmartDnsScoring.record(prev, latencyMs, success, now)
        }
        if (scores.size > 1536) {
            // Evict the stalest slice, never everything.
            scores.entries
                .sortedBy { it.value.updatedAtMs }
                .take(scores.size - 1280)
                .forEach { scores.remove(it.key) }
        }
    }

    /** Record one leg outcome at every learning grain:
     * this host, the provider hint (when host code set
     * one), and the network-global aggregate. Ordering
     * reads host -> provider -> global, so a provider's
     * known-good resolver seeds its other hosts and a
     * new provider on a known network starts from what
     * works on that network — never from a named seed. */
    private fun recordScore(
        host: String,
        candidate: String,
        latencyMs: Long,
        success: Boolean,
        hint: String? = currentHint(),
    ) {
        recordScoreRaw(host, candidate, latencyMs, success)
        if (!hint.isNullOrBlank()) {
            recordScoreRaw(
                "provider:$hint", candidate, latencyMs, success,
            )
        }
        recordScoreRaw("*global*", candidate, latencyMs, success)
    }

    private fun effectiveScore(
        host: String,
        candidate: String,
        hint: String?,
    ): SmartDnsScoring.Score? =
        scores[scoreKey(host, candidate)]
            ?: hint?.takeIf { it.isNotBlank() }
                ?.let { scores[scoreKey("provider:$it", candidate)] }
            ?: scores[scoreKey("*global*", candidate)]

    /** Rotating cold-probe order: deterministic per
     * host+network, spread across the candidate set so a
     * fan-out does not stampede the same endpoints. */
    private fun coldOrder(host: String): List<String> {
        val offset = Math.floorMod(
            "$networkKey|$host".hashCode(), CANDIDATES.size,
        )
        return CANDIDATES.indices.map {
            CANDIDATES[(offset + it) % CANDIDATES.size]
        }
    }

    private data class OrderedCandidates(
        val order: List<String>,
        val cold: Boolean,
        val incumbent: String?,
    )

    /**
     * Learned-best-first ordering for one lookup.
     * Cold (no score at any grain): rotating probe order.
     * Warm: known candidates sorted by learned score
     * (EWMA latency incl. failure penalty; endpoint-dead
     * demoted last among known), unknown candidates after
     * in cold-rotation order for exploration. A live
     * incumbent stays first unless a challenger passes
     * SmartDnsScoring.shouldSwitch hysteresis or the
     * incumbent's endpoint is known-dead — anti-flapping.
     */
    private fun orderFor(
        host: String,
        hint: String?,
    ): OrderedCandidates {
        val now = System.currentTimeMillis()
        val scored = CANDIDATES.mapNotNull { candidate ->
            effectiveScore(host, candidate, hint)
                ?.let { candidate to it }
        }
        if (scored.isEmpty()) {
            return OrderedCandidates(
                coldOrder(host), cold = true, incumbent = null,
            )
        }
        val known = scored.sortedWith(
            compareBy<Pair<String, SmartDnsScoring.Score>> {
                if ((endpointDeadUntil[it.first] ?: 0L) > now) {
                    1
                } else {
                    0
                }
            }.thenBy { it.second.ewmaMs }
                .thenByDescending { it.second.samples },
        ).map { it.first }
        val unknown = coldOrder(host).filter { it !in known }
        var order = known + unknown
        var incumbent = incumbents[hostKey(host)]
            ?.takeIf { it in CANDIDATES }
        val learnedAt = incumbentAt[hostKey(host)] ?: 0L
        if (incumbent != null && learnedAt > 0L &&
            now - learnedAt > INCUMBENT_TTL_MS
        ) {
            // Expired incumbent: fall to best-scored,
            // never back to a named seed.
            incumbents.remove(hostKey(host))
            incumbentAt.remove(hostKey(host))
            incumbent = null
        }
        if (incumbent != null && order.first() != incumbent) {
            val challenger = order.first()
            val incumbentDead =
                (endpointDeadUntil[incumbent] ?: 0L) > now
            val provenBetter = SmartDnsScoring.shouldSwitch(
                effectiveScore(host, incumbent, hint),
                effectiveScore(host, challenger, hint),
                now,
            )
            if (!incumbentDead && !provenBetter) {
                order = listOf(incumbent) +
                    order.filter { it != incumbent }
            } else {
                // Challenger proven better (or incumbent
                // endpoint dead): it leads; learnFromWin
                // confirms it as incumbent on success.
                incumbent = challenger
            }
        }
        return OrderedCandidates(
            order, cold = false, incumbent = incumbent,
        )
    }

    private fun switchIncumbent(host: String, candidate: String) {
        incumbents[hostKey(host)] = candidate
        incumbentAt[hostKey(host)] = System.currentTimeMillis()
        trimIncumbents()
        val key = scoreKey(host, candidate)
        scores.computeIfPresent(key) { _, v ->
            v.copy(lastSwitchAtMs = System.currentTimeMillis())
        }
        answerCache.remove(host)
        negativeUntil.remove(host)
        persist()
    }

    /** DNS mode changed: cached answers from the old mode
     * must not ride into the new one. Learned incumbents
     * stay, so returning to Automatic reuses them. */
    fun clearAnswerCache() {
        answerCache.clear()
        negativeUntil.clear()
        winStreak.clear()
    }

    /** CloudStream-parity demotion for one exact host: a
     * mirror base/master host whose child proved dead under
     * Automatic is re-probed through the
     * SYSTEM resolver — the resolver CloudStream's plugin
     * traffic uses by default — before the next loadLinks.
     * Failure-driven only (never a blanket pin: imgcdn
     * posters/titles keep Automatic until a play actually
     * fails). System is tried alone first (bounded) for
     * [DEMOTE_TTL_MS]; only its failure falls back to the
     * hedged order, and a connection failure against the
     * system answer rotates onward (see
     * [noteConnectionFailure]). */
    fun demoteHostToSystem(host: String) {
        val h = host.lowercase()
        if (h.isBlank() || isPinnedSystem(h)) return
        incumbents[hostKey(h)] = "system"
        incumbentAt[hostKey(h)] = System.currentTimeMillis()
        trimIncumbents()
        demotedUntil[hostKey(h)] =
            System.currentTimeMillis() + DEMOTE_TTL_MS
        trimUntilMap(demotedUntil)
        answerCache.remove(h)
        negativeUntil.remove(h)
        winStreak.remove(h)
        persist()
    }

    /**
     * Transport feedback: a connection to an answer this
     * resolver returned failed (connect / SSL / connect
     * timeout — callers must not report plain lookup
     * failures, the chain already handled those, or
     * cancellations). Two stages, per host+network:
     *  1. Dual-stack answer + connect failure + no family
     *     preference yet: the IPv6 route may be blackholed
     *     on this network (Alliance WiFi shape; OkHttp 4.12
     *     walks routes in order, no happy eyeballs). Keep
     *     the resolver, evict the answer, and serve
     *     IPv4-first for [FAMILY_PREF_TTL_MS].
     *  2. Otherwise (SSL failure, single-family answer, or
     *     IPv4-first already failed): demote the answer's
     *     candidate in score and rotate to the best-known
     *     resolver for this host+network, so the provider's
     *     retry uses a different, proven DNS instead of
     *     replaying unusable IPs.
     * Rotation is bounded by a per-host cooldown so a
     * genuinely down server cannot spin it. Pinned hosts:
     * a system answer that provably cannot connect opens
     * the per-network poisoned cooldown (best-scored DoH
     * first, system retried after ~30 min) instead of
     * being trapped on a dead system answer forever; a
     * failed escaped-DoH answer is score-demoted so the
     * next order leads with a different resolver.
     * Automatic-only is the caller's check.
     */
    fun noteConnectionFailure(
        hostname: String,
        sslFailure: Boolean = false,
    ) {
        val host = hostname.lowercase()
        if (host.isBlank()) return
        // The failing answer may have come from a hedged
        // winner that is not incumbent yet; rotate from the
        // candidate that actually produced it.
        val answer = answerCache.remove(host)
        val answerCandidate = answer?.candidate
        val now = System.currentTimeMillis()
        if (!sslFailure && answer != null) {
            val hasV4 = answer.ips.any { it is Inet4Address }
            val hasV6 = answer.ips.any { it is Inet6Address }
            val prefActive =
                (familyPrefUntil[hostKey(host)] ?: 0L) > now
            if (hasV4 && hasV6 && !prefActive) {
                synchronized(lastFamilyAt) {
                    if (now - (lastFamilyAt[host] ?: 0L) <
                        ROTATE_COOLDOWN_MS
                    ) return
                    lastFamilyAt[host] = now
                    trimTimestampMap(lastFamilyAt)
                }
                familyPrefUntil[hostKey(host)] =
                    now + FAMILY_PREF_TTL_MS
                trimUntilMap(familyPrefUntil)
                Log.i(
                    "SmartDns",
                    "ipv4-first host=$host net=$networkKey",
                )
                return
            }
            if (prefActive) {
                // Symmetric drop: IPv4-first itself just
                // failed, so the preference was wrong for
                // this host+network (IPv4 route dead, or
                // both families dead). Keeping it would
                // reorder every rotated resolver's answer
                // the same wrong way for 30 min; drop it
                // and let rotation below change resolver
                // with natural family order restored.
                familyPrefUntil.remove(hostKey(host))
            }
        }
        synchronized(lastRotateAt) {
            if (now - (lastRotateAt[host] ?: 0L) <
                ROTATE_COOLDOWN_MS
            ) return
            lastRotateAt[host] = now
            trimTimestampMap(lastRotateAt)
        }
        val hint = currentHint()
        if (isPinnedSystem(host)) {
            // Escape a proven-dead system answer; demote a
            // failed escaped answer. No incumbent switch:
            // system-first resumes after the cooldown.
            val failed = answerCandidate ?: "system"
            recordScore(
                host, failed,
                SmartDnsScoring.FAILURE_PENALTY_MS.toLong(),
                false, hint,
            )
            if (failed == "system") {
                pinnedPoisonedUntil[hostKey(host)] =
                    now + PINNED_POISONED_MS
                trimUntilMap(pinnedPoisonedUntil)
                Log.i(
                    "SmartDns",
                    "pinned system poisoned host=$host " +
                        "net=$networkKey",
                )
                persist()
            }
            winStreak.remove(host)
            return
        }
        val current = answerCandidate
            ?: incumbents[hostKey(host)]
            ?: orderFor(host, hint).order.first()
        recordScore(
            host, current,
            SmartDnsScoring.FAILURE_PENALTY_MS.toLong(),
            false, hint,
        )
        // Rotate to best-known (score order after the
        // demotion above), never fixed-order-next.
        val next = orderFor(host, hint).order
            .firstOrNull { it != current } ?: current
        demotedUntil.remove(hostKey(host))
        winStreak.remove(host)
        switchIncumbent(host, next)
    }

    /**
     * System-resolver lookup with a hard caller bound, for
     * the manual-mode fallback legs (chosen resolver first,
     * system only when it cannot answer) and the pinned /
     * demoted system-first leg: the OS resolver itself
     * cannot be interrupted, so it runs on its own bounded
     * pool (see systemExecutor). Admission is taken BEFORE
     * enqueue: when every system slot is held by hung OS
     * lookups this fails fast instead of queueing stale
     * work behind them (the old shape queued into the DoH
     * pool first and only then discovered the permit was
     * gone). The task owns the permit until the OS lookup
     * actually returns — a caller timeout does not free a
     * slot that is still occupied — and a timeout opens
     * the Automatic-only breaker so hedged system legs stop
     * consuming the remaining slots. Manual/pinned callers
     * still attempt exactly as before; no resolver is ever
     * substituted here.
     */
    fun boundedSystemLookup(
        hostname: String,
        budgetMs: Long,
    ): List<InetAddress> {
        if (!systemPermits.tryAcquire()) {
            throw DnsSaturatedException(hostname)
        }
        val abandonAt = System.currentTimeMillis() + budgetMs
        val future = CompletableFuture<List<InetAddress>>()
        try {
            systemExecutor.execute {
                Thread.interrupted()
                try {
                    if (System.currentTimeMillis() > abandonAt) {
                        throw UnknownHostException(hostname)
                    }
                    val ips = Dns.SYSTEM.lookup(hostname)
                    // The OS resolver responded (answer or
                    // error below): it is not wedged.
                    systemBreakerUntilMs = 0L
                    if (ips.isEmpty()) {
                        throw UnknownHostException(hostname)
                    }
                    future.complete(ips)
                } catch (t: Throwable) {
                    if (t is UnknownHostException &&
                        System.currentTimeMillis() <= abandonAt
                    ) {
                        systemBreakerUntilMs = 0L
                    }
                    future.completeExceptionally(t)
                } finally {
                    systemPermits.release()
                }
            }
        } catch (e: RejectedExecutionException) {
            systemPermits.release()
            throw DnsSaturatedException(hostname).apply { initCause(e) }
        }
        return try {
            future.get(budgetMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            noteSystemHang()
            throw UnknownHostException(hostname).initCause(e)
        } catch (e: ExecutionException) {
            throw (e.cause as? UnknownHostException)
                ?: UnknownHostException(hostname).initCause(e.cause)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw UnknownHostException(hostname).initCause(e)
        }
    }

    private class HedgeTask(
        val candidate: String,
        val launchedAtMs: Long,
    ) {
        @Volatile var startedAtMs: Long = 0L
        @Volatile var doneAtMs: Long = 0L
        @Volatile var ips: List<InetAddress>? = null
        @Volatile var error: Throwable? = null
        // True when the leg never ran (system slots full /
        // breaker open): not evidence about the candidate,
        // so no score, no endpoint-dead mark, and learning
        // treats it like a still-pending earlier leg.
        @Volatile var saturatedSkip: Boolean = false
        val done: Boolean get() = doneAtMs > 0L
        val succeeded: Boolean get() = ips != null
    }

    /**
     * Launch one hedged leg, or return null to DEFER it
     * (candidate not consumed, hedge retries inside its
     * deadline). Deferral is the saturation safeguard: a
     * leg beyond the first three may not take the last
     * [LEG_RESERVE] leg permits while earlier legs of its
     * own flight are still running, so new hosts' first
     * legs always find capacity. The system leg runs on
     * the isolated system pool under pre-enqueue admission;
     * full slots / an open hang breaker produce a
     * saturated-skip task (never scored, never learned
     * from) and the hedge moves to the next candidate. Permits are released by the task when
     * the leg actually finishes — losing legs that outlive
     * their flight keep counting until their bounded
     * timeout, which is their real pool occupancy.
     */
    private fun launchTask(
        host: String,
        hostname: String,
        candidate: String,
        legIndex: Int,
        allLaunchedDone: Boolean,
        abandonAtMs: Long,
        lane: Lane = Lane.FOREGROUND,
    ): HedgeTask? {
        val task = HedgeTask(candidate, System.currentTimeMillis())
        if (candidate == "system") {
            // Background system legs yield the last system
            // slot to foreground flights (saturated-skip:
            // never scored, hedge moves to the next
            // candidate). With no foreground flight active
            // background uses the full system pool.
            if (lane == Lane.BACKGROUND &&
                foregroundFlights.get() > 0 &&
                systemPermits.availablePermits() <= 1
            ) {
                task.saturatedSkip = true
                task.error = DnsSaturatedException(hostname)
                task.doneAtMs = System.currentTimeMillis()
                return task
            }
            if (System.currentTimeMillis() < systemBreakerUntilMs ||
                !systemPermits.tryAcquire()
            ) {
                task.saturatedSkip = true
                task.error = DnsSaturatedException(hostname)
                task.doneAtMs = System.currentTimeMillis()
                return task
            }
            try {
                systemExecutor.execute {
                    Thread.interrupted()
                    task.startedAtMs = System.currentTimeMillis()
                    try {
                        if (task.startedAtMs > abandonAtMs) {
                            throw UnknownHostException(hostname)
                        }
                        val ips = Dns.SYSTEM.lookup(hostname)
                        systemBreakerUntilMs = 0L
                        if (ips.isEmpty()) {
                            throw UnknownHostException(hostname)
                        }
                        task.ips = ips
                    } catch (t: Throwable) {
                        if (t is UnknownHostException &&
                            task.startedAtMs <= abandonAtMs
                        ) {
                            systemBreakerUntilMs = 0L
                        }
                        task.error = t
                    } finally {
                        task.doneAtMs = System.currentTimeMillis()
                        systemPermits.release()
                    }
                }
            } catch (e: RejectedExecutionException) {
                systemPermits.release()
                task.saturatedSkip = true
                task.error = DnsSaturatedException(hostname)
                task.doneAtMs = System.currentTimeMillis()
            }
            return task
        }
        if (!legPermits.tryAcquire()) return null
        if (legIndex >= 3 && !allLaunchedDone &&
            legPermits.availablePermits() < LEG_RESERVE
        ) {
            legPermits.release()
            return null
        }
        // Foreground priority: background (poster/title)
        // legs may not take the last LEG_RESERVE+1 permits
        // while a foreground flight is active, so provider
        // load always finds capacity. Deferral is honest:
        // the candidate is not consumed or scored, and the
        // flight retries inside its deadline; when the
        // foreground flight ends, background proceeds.
        if (lane == Lane.BACKGROUND &&
            foregroundFlights.get() > 0 &&
            legPermits.availablePermits() <= LEG_RESERVE
        ) {
            legPermits.release()
            return null
        }
        try {
            dnsExecutor.execute {
                Thread.interrupted()
                task.startedAtMs = System.currentTimeMillis()
                try {
                    if (task.startedAtMs > abandonAtMs) {
                        throw UnknownHostException(hostname)
                    }
                    val ips = resolver(candidate).lookup(hostname)
                    if (ips.isEmpty()) {
                        throw UnknownHostException(hostname)
                    }
                    task.ips = ips
                } catch (t: Throwable) {
                    task.error = t
                } finally {
                    task.doneAtMs = System.currentTimeMillis()
                    legPermits.release()
                }
            }
        } catch (e: RejectedExecutionException) {
            // Not a candidate failure: defer and retry
            // inside the flight deadline.
            legPermits.release()
            return null
        }
        return task
    }

    /** Record a finished leg. Fast failures (NXDOMAIN /
     * filtering answer / RST) prove the endpoint is alive;
     * only slow failures mark it known-dead, which merely
     * removes the stagger before the next candidate — the
     * candidate is still tried, in order. */
    private fun recordLeg(
        host: String,
        task: HedgeTask,
        hint: String? = null,
    ) {
        if (task.startedAtMs == 0L || task.saturatedSkip) return
        val latency = (task.doneAtMs - task.startedAtMs)
            .coerceAtLeast(1L)
        recordScore(
            host, task.candidate, latency, task.succeeded, hint,
        )
        if (task.succeeded) {
            endpointDeadUntil.remove(task.candidate)
        } else if (latency >= 1_200L) {
            endpointDeadUntil[task.candidate] =
                System.currentTimeMillis() + ENDPOINT_DEAD_MS
        }
    }

    /**
     * Hedged walk of [ordered] until first success or
     * [deadlineAtMs]. Cold flight: first COLD_PROBE_WIDTH
     * candidates launch together, the rest stagger at
     * COLD_STAGGER_MS, first success wins with no grace
     * for any named resolver. Warm flight: best/incumbent
     * first alone, next candidates after STAGGER_MS (or
     * immediately on failure / known-dead endpoint), and
     * a GRACE_MS wait only to prefer the incumbent while
     * it is still in flight. Per-flight cap: at most
     * MAX_LEGS_PER_FLIGHT legs in flight; further
     * candidates launch only when every launched leg has
     * failed. Saturation defers a leg inside the deadline
     * and is never scored. Learning: cold winner and a
     * winner whose incumbent provably failed become
     * incumbent at once; a winner that merely outran a
     * pending incumbent needs the win streak plus
     * hysteresis (see learnFromWin).
     */
    private fun hedge(
        host: String,
        hostname: String,
        ordered: OrderedCandidates,
        deadlineAtMs: Long,
        learnIncumbent: Boolean,
        hint: String? = null,
        lane: Lane = Lane.FOREGROUND,
    ): Pair<String, List<InetAddress>> {
        val order = ordered.order
        val tasks = ArrayList<HedgeTask>(order.size)
        var nextIndex = 0
        var nextLaunchAtMs = System.currentTimeMillis()
        var firstSuccessAtMs = 0L
        var lastError: Throwable? = null

        while (true) {
            val now = System.currentTimeMillis()
            val allLaunchedDone = tasks.isNotEmpty() &&
                tasks.all { it.done }
            val allLaunchedFailed = allLaunchedDone &&
                tasks.none { it.succeeded }
            // Per-flight cap: no new leg while
            // MAX_LEGS_PER_FLIGHT legs are still in flight.
            val capReached = tasks.count { !it.done } >=
                MAX_LEGS_PER_FLIGHT
            if (nextIndex < order.size && !capReached &&
                (now >= nextLaunchAtMs || allLaunchedFailed) &&
                now < deadlineAtMs &&
                tasks.none { it.succeeded }
            ) {
                val candidate = order[nextIndex]
                val task = launchTask(
                    host, hostname, candidate, nextIndex,
                    allLaunchedDone, deadlineAtMs, lane,
                )
                if (task != null) {
                    tasks += task
                    nextIndex++
                    val knownDead =
                        (endpointDeadUntil[candidate] ?: 0L) > now
                    nextLaunchAtMs = now + when {
                        knownDead -> 0L
                        // Cold probe width launches together.
                        ordered.cold &&
                            nextIndex < COLD_PROBE_WIDTH -> 0L
                        ordered.cold -> COLD_STAGGER_MS
                        else -> STAGGER_MS
                    }
                    continue
                }
                // Saturated: candidate NOT consumed. Fall
                // through to the winner/deadline checks and
                // the 15 ms sleep, then retry the same leg.
                // A winner among launched legs still returns
                // without waiting for unneeded capacity.
            }

            val successes = tasks.filter { it.succeeded }
            if (successes.isNotEmpty()) {
                if (firstSuccessAtMs == 0L) {
                    firstSuccessAtMs =
                        successes.minOf { it.doneAtMs }
                }
                // Earliest answer wins (order only breaks
                // ties), except warm grace for incumbent.
                val best = successes.minWithOrNull(
                    compareBy<HedgeTask> { it.doneAtMs }
                        .thenBy { order.indexOf(it.candidate) },
                )!!
                val incumbent = ordered.incumbent
                val incumbentTask = incumbent?.let { inc ->
                    tasks.firstOrNull { it.candidate == inc }
                }
                val graceApplies = !ordered.cold &&
                    incumbent != null &&
                    best.candidate != incumbent &&
                    incumbentTask != null && !incumbentTask.done
                if (!graceApplies ||
                    now - firstSuccessAtMs >= GRACE_MS ||
                    now >= deadlineAtMs
                ) {
                    val winner = if (
                        graceApplies &&
                        incumbentTask?.succeeded == true
                    ) {
                        incumbentTask
                    } else {
                        successes.firstOrNull {
                            it.candidate == incumbent
                        } ?: best
                    }
                    tasks.filter { it.done }
                        .forEach { recordLeg(host, it, hint) }
                    notePendingSystemHang(tasks)
                    if (learnIncumbent) {
                        learnFromWin(
                            host, ordered, winner, tasks, hint,
                        )
                    }
                    return winner.candidate to winner.ips!!
                }
            } else if (nextIndex >= order.size &&
                tasks.all { it.done }
            ) {
                break
            }
            if (now >= deadlineAtMs) break
            try {
                Thread.sleep(15L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        tasks.filter { it.done }.forEach {
            recordLeg(host, it, hint)
            if (it.error != null) lastError = it.error
        }
        notePendingSystemHang(tasks)
        // No leg ever ran (saturation until the deadline,
        // or every leg saturated-skipped): that is not a
        // DNS failure for this host, so it must not enter
        // the negative cache in lookup().
        if (tasks.none { it.startedAtMs > 0L }) {
            throw DnsSaturatedException(hostname)
        }
        throw (lastError as? UnknownHostException)
            ?: UnknownHostException(hostname).initCause(lastError)
    }

    /** A system leg still inside the OS resolver past its
     * budget when its flight ends is a proven hang: open
     * the Automatic-only breaker so later hedges stop
     * feeding slots to the wedged resolver. The leg itself
     * keeps its permit until it returns. */
    private fun notePendingSystemHang(tasks: List<HedgeTask>) {
        val now = System.currentTimeMillis()
        if (tasks.any {
                it.candidate == "system" && !it.done &&
                    it.startedAtMs > 0L &&
                    now - it.startedAtMs > SYSTEM_BUDGET_MS
            }
        ) {
            noteSystemHang()
        }
    }

    private fun learnFromWin(
        host: String,
        ordered: OrderedCandidates,
        winner: HedgeTask,
        tasks: List<HedgeTask>,
        hint: String?,
    ) {
        val incumbent = ordered.incumbent
        if (incumbent != null && winner.candidate == incumbent) {
            winStreak.remove(host)
            // Refresh the incumbent's TTL on proven success.
            if (incumbents[hostKey(host)] == incumbent) {
                incumbentAt[hostKey(host)] =
                    System.currentTimeMillis()
            }
            return
        }
        if (ordered.cold || incumbent == null) {
            // Cold probe winner / first scored winner:
            // proven best right now, becomes incumbent.
            winStreak.remove(host)
            switchIncumbent(host, winner.candidate)
            return
        }
        val incumbentTask =
            tasks.firstOrNull { it.candidate == incumbent }
        val incumbentFailed = incumbentTask != null &&
            incumbentTask.done && !incumbentTask.succeeded &&
            !incumbentTask.saturatedSkip
        if (incumbentFailed) {
            // Incumbent provably failed: switch at once.
            winStreak.remove(host)
            switchIncumbent(host, winner.candidate)
            return
        }
        // Winner merely outran a pending / saturated-
        // skipped incumbent: anti-flapping — require the
        // win streak AND hysteresis margin (or no incumbent
        // score to defend) before displacing it.
        val streak = winStreak[host]
        val count = if (streak?.first == winner.candidate) {
            streak.second + 1
        } else {
            1
        }
        val now = System.currentTimeMillis()
        val hysteresisOk = SmartDnsScoring.shouldSwitch(
            effectiveScore(host, incumbent, hint),
            effectiveScore(host, winner.candidate, hint),
            now,
        )
        if (count >= WIN_STREAK_TO_SWITCH && hysteresisOk) {
            winStreak.remove(host)
            switchIncumbent(host, winner.candidate)
        } else {
            winStreak[host] = winner.candidate to count
            trimWinStreak(host)
        }
    }

    /** IPv4-first when this host+network proved its IPv6
     * route unusable (see noteConnectionFailure). All
     * addresses are kept; only order changes. */
    private fun orderForNetwork(
        host: String,
        ips: List<InetAddress>,
    ): List<InetAddress> {
        val pref = (familyPrefUntil[hostKey(host)] ?: 0L) >
            System.currentTimeMillis()
        if (!pref) return ips
        val v4 = ips.filterIsInstance<Inet4Address>()
        if (v4.isEmpty() || v4.size == ips.size) return ips
        return v4 + ips.filter { it !is Inet4Address }
    }

    private fun cacheAnswer(
        host: String,
        candidate: String,
        rawIps: List<InetAddress>,
    ): List<InetAddress> {
        val ips = orderForNetwork(host, rawIps)
        answerCache[host] =
            Answer(ips, candidate, System.currentTimeMillis())
        negativeUntil.remove(host)
        if (answerCache.size > 512) {
            answerCache.entries
                .sortedBy { it.value.atMs }
                .take(answerCache.size - 448)
                .forEach { answerCache.remove(it.key) }
        }
        return ips
    }

    private fun doLookup(
        host: String,
        hostname: String,
    ): List<InetAddress> {
        val lane = currentLane()
        if (lane == Lane.FOREGROUND) {
            foregroundFlights.incrementAndGet()
        }
        try {
            return doLookupInner(host, hostname, lane)
        } finally {
            if (lane == Lane.FOREGROUND) {
                foregroundFlights.decrementAndGet()
            }
        }
    }

    private fun doLookupInner(
        host: String,
        hostname: String,
        lane: Lane,
    ): List<InetAddress> {
        val startMs = System.currentTimeMillis()
        val deadlineAtMs = startMs + DEADLINE_MS
        val hint = currentHint()
        val pinned = isPinnedSystem(host)
        val demoted = (demotedUntil[hostKey(host)] ?: 0L) > startMs
        val poisoned = pinned &&
            (pinnedPoisonedUntil[hostKey(host)] ?: 0L) > startMs
        if (poisoned) {
            // Pinned escape: system provably failed on this
            // network, so best-scored DoH leads and system
            // is last, until the cooldown expires and
            // system-first is retried.
            val ordered = orderFor(host, hint)
            val order = ordered.order.filter { it != "system" } +
                "system"
            val (winner, ips) = hedge(
                host, hostname,
                ordered.copy(order = order, incumbent = null),
                deadlineAtMs,
                learnIncumbent = false,
                hint = hint, lane = lane,
            )
            return cacheAnswer(host, winner, ips)
        }
        if (pinned || demoted) {
            // System alone first, bounded: clearance pin and
            // dead-host demotion keep their meaning while
            // system works.
            var systemSaturated = false
            try {
                val ips = boundedSystemLookup(
                    hostname,
                    minOf(
                        SYSTEM_BUDGET_MS,
                        (deadlineAtMs - System.currentTimeMillis())
                            .coerceAtLeast(1L),
                    ),
                )
                recordScore(
                    host, "system",
                    System.currentTimeMillis() - startMs,
                    true, hint,
                )
                endpointDeadUntil.remove("system")
                return cacheAnswer(host, "system", ips)
            } catch (e: Exception) {
                // Saturation (all system slots held by hung
                // lookups) is not a system-resolver failure:
                // no score, no dead mark, no poisoned mark,
                // and below it does not end a demotion or
                // teach an incumbent.
                systemSaturated = e is DnsSaturatedException
                if (!systemSaturated) {
                    recordScore(
                        host, "system",
                        System.currentTimeMillis() - startMs,
                        false, hint,
                    )
                    if (System.currentTimeMillis() - startMs >=
                        1_200L
                    ) {
                        endpointDeadUntil["system"] =
                            System.currentTimeMillis() +
                            ENDPOINT_DEAD_MS
                    }
                    if (pinned) {
                        // Proven system lookup failure: escape
                        // to best-scored DoH for the cooldown,
                        // then retry system first.
                        pinnedPoisonedUntil[hostKey(host)] =
                            System.currentTimeMillis() +
                            PINNED_POISONED_MS
                        trimUntilMap(pinnedPoisonedUntil)
                        persist()
                    }
                }
            }
            val ordered = orderFor(host, hint)
            val rest = ordered.order.filter { it != "system" }
            val (winner, ips) = hedge(
                host, hostname,
                ordered.copy(order = rest, incumbent = null),
                deadlineAtMs,
                // Pinned: system stays first next time
                // (after any poisoned cooldown). Demoted:
                // system just failed, so the winner becomes
                // the learned incumbent. Saturated: system
                // never ran, so nothing is learned and the
                // demotion stays for the next lookup.
                learnIncumbent = !pinned && !systemSaturated,
                hint = hint, lane = lane,
            )
            if (demoted && !pinned && !systemSaturated) {
                demotedUntil.remove(hostKey(host))
                switchIncumbent(host, winner)
            }
            return cacheAnswer(host, winner, ips)
        }

        val ordered = orderFor(host, hint)
        val (winner, ips) = hedge(
            host, hostname, ordered, deadlineAtMs,
            learnIncumbent = true,
            hint = hint, lane = lane,
        )
        return cacheAnswer(host, winner, ips)
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val host = hostname.lowercase().trimEnd('.')
        answerCache[host]?.let { answer ->
            if (System.currentTimeMillis() - answer.atMs <
                ANSWER_TTL_MS
            ) return answer.ips
        }
        if ((negativeUntil[host] ?: 0L) >
            System.currentTimeMillis()
        ) {
            throw UnknownHostException(hostname)
        }
        // Single-flight per host: 35 providers (or a poster
        // rail + feed + titles) share one hedged walk
        // instead of each paying the whole chain.
        val mine = CompletableFuture<List<InetAddress>>()
        val existing = inFlight.putIfAbsent(host, mine)
        if (existing != null) {
            return try {
                existing.get(
                    DEADLINE_MS + 1_000L, TimeUnit.MILLISECONDS,
                )
            } catch (e: TimeoutException) {
                throw UnknownHostException(hostname).initCause(e)
            } catch (e: ExecutionException) {
                throw (e.cause as? UnknownHostException)
                    ?: UnknownHostException(hostname)
                        .initCause(e.cause)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw UnknownHostException(hostname).initCause(e)
            }
        }
        try {
            // A just-finished flight may have filled the
            // cache between our check and winning the slot.
            answerCache[host]?.let { answer ->
                if (System.currentTimeMillis() - answer.atMs <
                    ANSWER_TTL_MS
                ) {
                    mine.complete(answer.ips)
                    return answer.ips
                }
            }
            val ips = doLookup(host, hostname)
            mine.complete(ips)
            return ips
        } catch (t: Throwable) {
            // Short negative cache only: total failure rests
            // briefly (no retry amplification), never sticks.
            // Saturation is not a host failure: no negative
            // entry, so the next lookup retries at once
            // instead of resting on a fake DNS verdict.
            if (t !is DnsSaturatedException) {
                negativeUntil[host] =
                    System.currentTimeMillis() + NEGATIVE_TTL_MS
                if (negativeUntil.size > 512) {
                    negativeUntil.entries
                        .sortedBy { it.value }
                        .take(negativeUntil.size - 448)
                        .forEach { negativeUntil.remove(it.key) }
                }
            }
            mine.completeExceptionally(t)
            throw t
        } finally {
            inFlight.remove(host, mine)
        }
    }
}
