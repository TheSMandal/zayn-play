package app.netlify.zaynplay.ui.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import okhttp3.Dns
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
 * (v2.8.9, reworked DNS audit) Smart DNS "Automatic"
 * (Settings -> DNS over HTTPS, first row). Manual choices
 * never enter this object. Automatic is per-host with the
 * fixed owner order Google -> Cloudflare -> System ->
 * Quad9 -> AdGuard -> DNS.WATCH -> DNS.SB -> Canadian
 * Shield; a host's learned incumbent goes first, the rest
 * keep owner order.
 *
 * Why the old shape failed where a manual DNS worked
 * (proven from code, not guessed):
 *  1. Sequential chain, unbounded system leg: candidates
 *     were tried one at a time, each DoH capped 1.5 s but
 *     Dns.SYSTEM uncapped, sitting third in the chain. A
 *     hanging ISP resolver blocked Quad9/AdGuard/... for
 *     as long as Android took to give up, past caller call
 *     timeouts (e.g. CNC titles 7 s) — the working manual
 *     resolver was simply never reached in time.
 *  2. Half the manual budget: manual DoH gets 3 s, the
 *     Automatic candidate got 1.5 s, so a slow-but-working
 *     resolver that manual accepts was declared dead here.
 *  3. Lookup success was treated as usable: a resolver
 *     returning blocked/geo-shifted IPs "succeeded", became
 *     incumbent, and was cached forever (persisted, no
 *     TTL, no connection feedback). Manual choice of a
 *     different resolver returned different IPs and loaded.
 *  4. No single-flight and clear-all maps: 35 providers
 *     hitting one host each walked the whole chain in
 *     parallel, and crossing 512 incumbents / 1024 scores
 *     wiped ALL learned state at once.
 *  5. The background probe only ever probed the first
 *     non-incumbent (Google/Cloudflare) on an unbounded
 *     single-thread queue shared with persistence.
 *
 * New shape: hedged fallback. Candidate 0 launches at
 * once; each next candidate launches after a 500 ms
 * stagger (immediately when every launched candidate has
 * failed, or when the previous candidate's endpoint is
 * known-dead). First success wins, with a 300 ms grace
 * for an earlier candidate still in flight, so Google
 * keeps priority unless it is clearly slower/dead. Every
 * leg is bounded (DoH 2.5 s, system legs run on the pool
 * under the same overall 6.5 s deadline), one flight per
 * host is shared by all waiters, successes cache 60 s
 * tagged with the winning candidate, total failures
 * negative-cache 4 s, and a transport failure against a
 * returned answer rotates the host to the next resolver
 * in owner order (30 s cooldown) so the provider's retry
 * uses a different DNS instead of replaying dead IPs.
 * Learned incumbents expire after 24 h and scores decay,
 * so no failure poisons a host forever.
 *
 * WiFi-vs-mobile (Alliance WiFi fails, mobile works):
 * nothing previously observed network changes, so answers
 * (60 s here, 5 min in the manual caches), incumbents,
 * scores, endpoint-dead marks and OkHttp connection pools
 * all rode across the switch, and learning flip-flopped
 * between networks. Now a default-network monitor
 * fingerprints the network (transport + validated + hash
 * of its DNS servers/private-DNS name; no SSID, no
 * location), incumbents/scores/demotions are learned
 * per network, and a debounced change clears short-lived
 * state, bumps [networkGeneration] (manual caches check
 * it) and evicts registered connection pools. IPv6: OkHttp
 * 4.12 has no happy eyeballs and walks routes in answer
 * order, so a blackholed AAAA route on one network burns
 * connect timeouts before IPv4; after a connect failure
 * on a dual-stack answer the host (per network, 30 min)
 * gets IPv4-first ordering — all addresses kept, resolver
 * order otherwise untouched — and only a further failure
 * rotates the resolver. DoH bootstrap hosts stay IPv4
 * literals (IPv6 bootstrap blackholed in owner evidence);
 * a blocked bootstrap/SNI is a bounded candidate failure
 * and the hedge moves to the next resolver/system.
 *
 * Smart Bypass layers (TEST, owner-approved; no switch,
 * no UI, failure-driven only): hedged alternate resolvers
 * (above), IPv4-first family retry with symmetric drop
 * when IPv4-first itself fails, one alternate official
 * DoH endpoint for Cloudflare (https://1.1.1.1/dns-query,
 * Cloudflare-documented) when the hostname endpoint
 * fails fast (SNI/hostname block shape) inside the same
 * candidate budget, per-network relearn + pool eviction
 * on network change, and the existing mirror/host rescue
 * transforms + jsDelivr plugin-file alternate host in
 * their own paths. NOT bypass: no WARP/VPN/proxy relay,
 * no SNI/TLS tricks, no guessed mirror domains, no
 * IP-direct Host/SNI spoofing — an ISP that blocks the
 * content IP/SNI itself (not just DNS) still blocks it;
 * only a different network/relay could change that, and
 * no relay is implemented.
 *
 * Honest limits: this controls OkHttp DNS in the app/
 * poster/cloud clients only. It cannot control Cronet
 * (player), WebView (Cloudflare solve / plugin bypass),
 * or already-signed stream URLs. Clearance-bound plugin
 * hosts stay pinned to system DNS first (sequential,
 * bounded) so a resolver switch can never disturb a
 * plugin's own bypass state; the v2.10.2 dead-host
 * demotion likewise tries system alone first, bounded,
 * for 10 minutes before normal hedging resumes.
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
    // (v2.9.3 owner rule) Automatic priority is fixed:
    // Google first, Cloudflare second, then smart others.
    // Per-host failure demotion may move a host down this
    // order; manual DNS modes never enter SmartDns.
    val CANDIDATES = listOf(
        "google", "cloudflare", "system", "quad9",
        "adguard", "dnswatch", "dnssb", "canadianshield",
    )

    // Hedged-fallback bounds (see class doc). The script
    // model in scripts/smart-dns-checks.js parses these
    // numbers from this file, so they cannot drift apart.
    const val STAGGER_MS = 500L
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
    // host's Google/Cloudflare/system legs or overflow the
    // pool queue with stale work. A leg that cannot launch
    // yet is deferred inside its flight deadline, never
    // recorded as a candidate failure.
    const val MAX_LEGS_IN_FLIGHT = 20
    const val LEG_RESERVE = 6
    // System-resolver isolation: its own bounded pool
    // (6 core, 12 max, no queue) so OS-resolver hangs can
    // neither occupy DoH threads nor pile up queued tasks.
    // Admission is a pre-enqueue permit; exhaustion fails
    // fast. After a proven hang, Automatic's system leg
    // rests for SYSTEM_BREAKER_MS (pinned/demoted/manual
    // system legs still attempt exactly as before), which
    // preserves the remaining permits for them.
    const val MAX_SYSTEM_IN_FLIGHT = 12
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

    /** Provider-preferred seed incumbent for a host. */
    private fun seedFor(host: String): String {
        val h = host.lowercase()
        return when {
            isPinnedSystem(h) -> "system"
            h.endsWith("googlevideo.com") || h.endsWith("youtube.com") ||
                h.endsWith("ytimg.com") -> "google"
            // (v2.9.3) Every non-pinned host/provider seeds
            // on Google; failure falls to Cloudflare, then
            // the smart candidate order, per host.
            else -> "google"
        }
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
    // it started, then reject fresh hosts' Google legs as
    // fake candidate failures. Saturation now defers a leg
    // inside its own flight instead (see hedge()).
    private val dnsExecutor = ThreadPoolExecutor(
        24, 24, 60L, TimeUnit.SECONDS,
        ArrayBlockingQueue(32),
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
        6, MAX_SYSTEM_IN_FLIGHT, 60L, TimeUnit.SECONDS,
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
                // relearn per network from the Google seed.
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
            } catch (e: Exception) {
                // Corrupt local state: start fresh, never crash.
                incumbents.clear()
                incumbentAt.clear()
                demotedUntil.clear()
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

    private fun recordScore(
        host: String,
        candidate: String,
        latencyMs: Long,
        success: Boolean,
    ) {
        val key = scoreKey(host, candidate)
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

    private fun switchIncumbent(host: String, candidate: String) {
        incumbents[hostKey(host)] = candidate
        incumbentAt[hostKey(host)] = System.currentTimeMillis()
        if (incumbents.size > 768) {
            incumbents.keys
                .sortedBy { incumbentAt[it] ?: 0L }
                .take(incumbents.size - 640)
                .forEach {
                    incumbents.remove(it)
                    incumbentAt.remove(it)
                }
        }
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
     * Automatic (Google DoH first) is re-probed through the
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
        demotedUntil[hostKey(h)] =
            System.currentTimeMillis() + DEMOTE_TTL_MS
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
     *     IPv4-first already failed): rotate to the next
     *     candidate in owner order, so the provider's retry
     *     / next provider switch uses a different DNS
     *     instead of replaying unusable IPs.
     * Rotation is bounded by a per-host cooldown so a
     * genuinely down server cannot spin it. Pinned hosts
     * keep system (clearance) and only lose the cached
     * answer. Automatic-only is the caller's check.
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
                }
                familyPrefUntil[hostKey(host)] =
                    now + FAMILY_PREF_TTL_MS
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
        // Pinned hosts: family ordering above is fine
        // (same system resolver), rotation is not.
        if (isPinnedSystem(host)) return
        synchronized(lastRotateAt) {
            if (now - (lastRotateAt[host] ?: 0L) <
                ROTATE_COOLDOWN_MS
            ) return
            lastRotateAt[host] = now
        }
        val current = answerCandidate ?: incumbents[hostKey(host)]
            ?: seedFor(host)
        recordScore(
            host, current,
            SmartDnsScoring.FAILURE_PENALTY_MS.toLong(), false,
        )
        val next = CANDIDATES[
            (CANDIDATES.indexOf(current).coerceAtLeast(0) + 1) %
                CANDIDATES.size
        ]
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
     * own flight are still running, so new hosts' Google
     * legs always find capacity. The system leg runs on
     * the isolated system pool under pre-enqueue admission;
     * full slots / an open hang breaker produce a
     * saturated-skip task (never scored, never learned
     * from) and the hedge moves to the next candidate in
     * owner order. Permits are released by the task when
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
    ): HedgeTask? {
        val task = HedgeTask(candidate, System.currentTimeMillis())
        if (candidate == "system") {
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
    private fun recordLeg(host: String, task: HedgeTask) {
        if (task.startedAtMs == 0L || task.saturatedSkip) return
        val latency = (task.doneAtMs - task.startedAtMs)
            .coerceAtLeast(1L)
        recordScore(host, task.candidate, latency, task.succeeded)
        if (task.succeeded) {
            endpointDeadUntil.remove(task.candidate)
        } else if (latency >= 1_200L) {
            endpointDeadUntil[task.candidate] =
                System.currentTimeMillis() + ENDPOINT_DEAD_MS
        }
    }

    /**
     * Hedged walk of [order] until first success (with
     * priority grace) or [deadlineAtMs]. Returns the
     * winning candidate to its answer; throws
     * UnknownHostException when every candidate failed or
     * the deadline passed. Learning: a winner whose
     * earlier candidates all failed becomes incumbent at
     * once; a winner that merely outran a still-pending
     * earlier candidate must repeat [WIN_STREAK_TO_SWITCH]
     * times before it displaces the incumbent.
     */
    private fun hedge(
        host: String,
        hostname: String,
        order: List<String>,
        deadlineAtMs: Long,
        learnIncumbent: Boolean,
    ): Pair<String, List<InetAddress>> {
        val tasks = ArrayList<HedgeTask>(order.size)
        var nextIndex = 0
        var nextLaunchAtMs = System.currentTimeMillis()
        var firstSuccessAtMs = 0L
        var lastError: Throwable? = null

        while (true) {
            val now = System.currentTimeMillis()
            val allLaunchedDone = tasks.isNotEmpty() &&
                tasks.all { it.done }
            if (nextIndex < order.size &&
                (now >= nextLaunchAtMs || allLaunchedDone) &&
                now < deadlineAtMs
            ) {
                val candidate = order[nextIndex]
                val task = launchTask(
                    host, hostname, candidate, nextIndex,
                    allLaunchedDone, deadlineAtMs,
                )
                if (task != null) {
                    tasks += task
                    nextIndex++
                    val knownDead =
                        (endpointDeadUntil[candidate] ?: 0L) > now
                    nextLaunchAtMs =
                        now + if (knownDead) 0L else STAGGER_MS
                    continue
                }
                // Saturated: candidate NOT consumed. Fall
                // through to the winner/deadline checks and
                // the 15 ms sleep, then retry the same leg
                // in owner order. A winner among launched
                // legs still returns without waiting for
                // capacity for legs it no longer needs.
            }

            val successes = tasks.filter { it.succeeded }
            if (successes.isNotEmpty()) {
                if (firstSuccessAtMs == 0L) {
                    firstSuccessAtMs = successes.minOf { it.doneAtMs }
                }
                val best = successes.first() // earliest in order
                val earlier = tasks.takeWhile { it !== best }
                val earlierPending = earlier.any { !it.done }
                // A saturated-skipped earlier leg never ran:
                // like a pending leg, it must not let the
                // winner displace the incumbent on no
                // evidence (win-streak path instead). Grace
                // timing still uses real pending only, so a
                // skip never delays the winner.
                val earlierUnproven = earlierPending ||
                    earlier.any { it.saturatedSkip }
                if (!earlierPending ||
                    now - firstSuccessAtMs >= GRACE_MS ||
                    now >= deadlineAtMs
                ) {
                    tasks.filter { it.done }.forEach { recordLeg(host, it) }
                    notePendingSystemHang(tasks)
                    if (learnIncumbent) {
                        learnFromWin(host, order, best, earlierUnproven)
                    }
                    return best.candidate to best.ips!!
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
            recordLeg(host, it)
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
        order: List<String>,
        best: HedgeTask,
        earlierPending: Boolean,
    ) {
        val incumbent = order.first()
        if (best.candidate == incumbent) {
            winStreak.remove(host)
            // Refresh the incumbent's TTL on proven success.
            if (incumbents[hostKey(host)] == incumbent) {
                incumbentAt[hostKey(host)] = System.currentTimeMillis()
            }
            return
        }
        if (!earlierPending) {
            // Every earlier candidate provably failed.
            winStreak.remove(host)
            switchIncumbent(host, best.candidate)
            return
        }
        val streak = winStreak[host]
        val count = if (streak?.first == best.candidate) {
            streak.second + 1
        } else {
            1
        }
        if (count >= WIN_STREAK_TO_SWITCH) {
            winStreak.remove(host)
            switchIncumbent(host, best.candidate)
        } else {
            winStreak[host] = best.candidate to count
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
        val startMs = System.currentTimeMillis()
        val deadlineAtMs = startMs + DEADLINE_MS
        val pinned = isPinnedSystem(host)
        val demoted = (demotedUntil[hostKey(host)] ?: 0L) > startMs
        if (pinned || demoted) {
            // System alone first, bounded: clearance pin and
            // dead-host demotion keep their exact meaning.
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
                    System.currentTimeMillis() - startMs, true,
                )
                endpointDeadUntil.remove("system")
                return cacheAnswer(host, "system", ips)
            } catch (e: Exception) {
                // Saturation (all system slots held by hung
                // lookups) is not a system-resolver failure:
                // no score, no dead mark, and below it does
                // not end a demotion or teach an incumbent.
                systemSaturated = e is DnsSaturatedException
                if (!systemSaturated) {
                    recordScore(
                        host, "system",
                        System.currentTimeMillis() - startMs, false,
                    )
                    if (System.currentTimeMillis() - startMs >= 1_200L) {
                        endpointDeadUntil["system"] =
                            System.currentTimeMillis() + ENDPOINT_DEAD_MS
                    }
                }
            }
            val rest = CANDIDATES.filter { it != "system" }
            val (winner, ips) = hedge(
                host, hostname, rest, deadlineAtMs,
                // Pinned: system stays first next time too.
                // Demoted: system just failed, so the winner
                // becomes the learned incumbent. Saturated:
                // system never ran, so nothing is learned
                // and the demotion stays for the next lookup.
                learnIncumbent = !pinned && !systemSaturated,
            )
            if (demoted && !pinned && !systemSaturated) {
                demotedUntil.remove(hostKey(host))
                switchIncumbent(host, winner)
            }
            return cacheAnswer(host, winner, ips)
        }

        var incumbent = incumbents[hostKey(host)] ?: seedFor(host)
        val learnedAt = incumbentAt[hostKey(host)] ?: 0L
        if (incumbent != seedFor(host) && learnedAt > 0L &&
            startMs - learnedAt > INCUMBENT_TTL_MS
        ) {
            // Stale learning from another network/day:
            // re-prove from the Google seed.
            incumbent = seedFor(host)
            incumbents.remove(hostKey(host))
            incumbentAt.remove(hostKey(host))
        }
        val order = (listOf(incumbent) +
            CANDIDATES.filter { it != incumbent }).distinct()
        val (winner, ips) = hedge(
            host, hostname, order, deadlineAtMs,
            learnIncumbent = true,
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
