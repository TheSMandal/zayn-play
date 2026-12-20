package app.netlify.zaynplay.ui.home

import android.content.Context
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * (v2.8.9) Smart DNS "Automatic" (Settings -> DNS over HTTPS,
 * first row). Manual choices stay exact; the fresh-install
 * default stays Cloudflare. Automatic is per-host: each host
 * keeps an incumbent resolver, foreground lookups use the
 * incumbent only (fallback to at most 2 more candidates on
 * failure, each bounded 1.5 s), and passive latency/failure
 * scoring plus bounded background probes move the incumbent
 * only past a margin gate with dwell + cooldown (anti-flap).
 * Scores persist locally (filesDir, never synced, bounded).
 *
 * Honest limits: this controls OkHttp DNS in the app/poster
 * clients only. It cannot control Cronet (player), WebView
 * (Cloudflare solve / plugin bypass), or already-signed
 * stream URLs. cf_clearance-bound plugin hosts are pinned to
 * system DNS so a resolver switch can never disturb a
 * plugin's own bypass state.
 */
object SmartDnsScoring {
    const val MARGIN = 0.70
    const val DWELL_MS = 10 * 60_000L
    const val COOLDOWN_MS = 5 * 60_000L
    const val FAILURE_PENALTY_MS = 3_000.0
    const val EWMA_ALPHA = 0.3

    data class Score(
        val ewmaMs: Double,
        val samples: Int,
        val failures: Int,
        val lastSwitchAtMs: Long,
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
        return if (prev == null) {
            Score(sample, 1, if (success) 0 else 1, nowMs)
        } else {
            Score(
                ewmaMs = prev.ewmaMs * (1 - EWMA_ALPHA) +
                    sample * EWMA_ALPHA,
                samples = prev.samples + 1,
                failures = prev.failures + if (success) 0 else 1,
                lastSwitchAtMs = prev.lastSwitchAtMs,
            )
        }
    }

    /**
     * Challenger may replace the incumbent only when it is
     * proven better by the margin, has enough samples, and
     * the dwell/cooldown since the last switch has passed.
     */
    fun shouldSwitch(
        incumbent: Score?,
        challenger: Score?,
        nowMs: Long,
    ): Boolean {
        if (challenger == null || challenger.samples < 1) return false
        if (incumbent == null) return true
        // (DNS audit) A failing or slow incumbent is demoted
        // at once — dwell/cooldown only guard speed-only
        // switches between healthy resolvers. The old gate
        // stuck a broken Cloudflare incumbent for 10 minutes
        // while content never arrived.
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

    private val resolvers = ConcurrentHashMap<String, Dns>()
    private val incumbents = ConcurrentHashMap<String, String>()
    private val scores =
        ConcurrentHashMap<String, SmartDnsScoring.Score>()
    private val answerCache =
        ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()
    private val probeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "smart-dns-probe").apply { isDaemon = true }
    }
    @Volatile private var storeFile: File? = null
    @Volatile private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            storeFile = File(context.filesDir, "smart-dns.json")
            try {
                val f = storeFile ?: return
                if (!f.exists() || f.length() > 256 * 1024) return
                val obj = JSONObject(f.readText())
                // v2.9.3 priority change: pre-existing
                // system/cloudflare incumbents must not keep
                // Google from being tried first. Scores stay.
                val inc = if (obj.optInt("priorityVersion", 0) >= 293) {
                    obj.optJSONObject("incumbents")
                } else null
                inc?.keys()?.forEach { host ->
                    val v = inc.optString(host, "")
                    if (v in CANDIDATES) incumbents[host] = v
                }
                val sc = obj.optJSONObject("scores")
                sc?.keys()?.forEach { key ->
                    val o = sc.optJSONObject(key) ?: return@forEach
                    scores[key] = SmartDnsScoring.Score(
                        ewmaMs = o.optDouble("e", 0.0),
                        samples = o.optInt("n", 0),
                        failures = o.optInt("f", 0),
                        lastSwitchAtMs = o.optLong("t", 0L),
                    )
                }
            } catch (e: Exception) {
                // Corrupt local state: start fresh, never crash.
                incumbents.clear()
                scores.clear()
            }
        }
    }

    private fun persist() {
        val f = storeFile ?: return
        probeExecutor.execute {
            try {
                val inc = JSONObject()
                incumbents.entries.take(256).forEach { (k, v) ->
                    inc.put(k, v)
                }
                val sc = JSONObject()
                scores.entries.take(512).forEach { (k, v) ->
                    sc.put(
                        k,
                        JSONObject()
                            .put("e", v.ewmaMs)
                            .put("n", v.samples)
                            .put("f", v.failures)
                            .put("t", v.lastSwitchAtMs),
                    )
                }
                f.writeText(
                    JSONObject().put("priorityVersion", 293)
                        .put("incumbents", inc)
                        .put("scores", sc).toString(),
                )
            } catch (e: Exception) {
                // Best-effort local persistence.
            }
        }
    }

    private fun resolver(name: String): Dns =
        resolvers.getOrPut(name) {
            val doh = DOH[name]
            if (doh == null) {
                Dns.SYSTEM
            } else {
                DnsOverHttps.Builder()
                    .client(
                        OkHttpClient.Builder()
                            .connectTimeout(1_500, TimeUnit.MILLISECONDS)
                            .readTimeout(1_500, TimeUnit.MILLISECONDS)
                            .writeTimeout(1_500, TimeUnit.MILLISECONDS)
                            .callTimeout(1_500, TimeUnit.MILLISECONDS)
                            .build(),
                    )
                    .url(doh.first.toHttpUrl())
                    .bootstrapDnsHosts(
                        doh.second.map { InetAddress.getByName(it) },
                    )
                    .build()
            }
        }

    private fun scoreKey(host: String, candidate: String) =
        "$host|$candidate"

    private fun recordScore(
        host: String,
        candidate: String,
        latencyMs: Long,
        success: Boolean,
    ) {
        val key = scoreKey(host, candidate)
        scores[key] = SmartDnsScoring.record(
            scores[key], latencyMs, success,
            System.currentTimeMillis(),
        )
        if (scores.size > 1024) scores.clear()
    }

    private fun maybeSwitch(host: String) {
        val incumbent = incumbents[host] ?: seedFor(host)
        val incScore = scores[scoreKey(host, incumbent)]
        val best = CANDIDATES
            .filter { it != incumbent }
            .mapNotNull { c ->
                scores[scoreKey(host, c)]?.let { c to it }
            }
            .minByOrNull { it.second.ewmaMs }
            ?: return
        if (SmartDnsScoring.shouldSwitch(
                incScore, best.second, System.currentTimeMillis(),
            )
        ) {
            switchIncumbent(host, best.first)
        }
    }

    private fun switchIncumbent(host: String, candidate: String) {
        incumbents[host] = candidate
        if (incumbents.size > 512) incumbents.clear()
        // Stamp the switch so dwell is measured from it.
        val key = scoreKey(host, candidate)
        scores[key]?.let {
            scores[key] = it.copy(
                lastSwitchAtMs = System.currentTimeMillis(),
            )
        }
        answerCache.remove(host)
        persist()
    }

    /** DNS mode changed: cached answers from the old mode
     * must not ride into the new one. */
    fun clearAnswerCache() {
        answerCache.clear()
    }

    /** CloudStream-parity demotion for one exact host: a
     * mirror base/master host whose child proved dead under
     * Automatic (Google DoH first) is re-probed through the
     * SYSTEM resolver — the resolver CloudStream's plugin
     * traffic uses by default — before the next loadLinks.
     * Failure-driven only (never a blanket pin: imgcdn
     * posters/titles keep Automatic until a play actually
     * fails), and the normal failure demotion can move the
     * host back if system then fails. */
    fun demoteHostToSystem(host: String) {
        val h = host.lowercase()
        if (h.isBlank() || isPinnedSystem(h)) return
        if (incumbents[h] != "system") {
            incumbents[h] = "system"
            answerCache.remove(h)
            persist()
        }
    }

    /** Bounded background probe of one challenger for [host]. */
    private fun probeChallenger(host: String, incumbent: String) {
        probeExecutor.execute {
            val challenger = CANDIDATES
                .firstOrNull { it != incumbent }
                ?: return@execute
            val t0 = System.currentTimeMillis()
            try {
                val ips = resolver(challenger).lookup(host)
                recordScore(
                    host, challenger,
                    System.currentTimeMillis() - t0, ips.isNotEmpty(),
                )
            } catch (e: Exception) {
                recordScore(
                    host, challenger,
                    System.currentTimeMillis() - t0, false,
                )
            }
            maybeSwitch(host)
        }
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val host = hostname.lowercase()
        answerCache[host]?.let { (ips, at) ->
            // 60 s: a bad answer must recover fast, not ride
            // for five minutes (DNS audit).
            if (System.currentTimeMillis() - at < 60_000L) return ips
        }
        if (isPinnedSystem(host)) {
            // System first (clearance-bound), bounded fallback
            // only when system cannot answer at all.
            try {
                return Dns.SYSTEM.lookup(hostname)
                    .ifEmpty { throw UnknownHostException(hostname) }
                    .also {
                        answerCache[host] =
                            it to System.currentTimeMillis()
                    }
            } catch (e: Exception) {
                recordScore(host, "system", 1_500L, false)
            }
        }
        val incumbent = incumbents[host] ?: seedFor(host)
        // Foreground: incumbent first, at most 2 fallbacks.
        // Fixed owner order after the per-host incumbent:
        // a fresh host is google -> cloudflare -> system ->
        // quad9 -> adguard -> dnswatch -> dnssb ->
        // canadianshield. Scores never reorder this chain;
        // only a proven failure demotes the incumbent.
        val order = (listOf(incumbent) +
            CANDIDATES.filter { it != incumbent })
            .distinct()
        var lastError: Exception? = null
        for ((index, candidate) in order.withIndex()) {
            val t0 = System.currentTimeMillis()
            try {
                val ips = resolver(candidate).lookup(hostname)
                if (ips.isEmpty()) throw UnknownHostException(hostname)
                recordScore(
                    host, candidate,
                    System.currentTimeMillis() - t0, true,
                )
                if (index > 0) {
                    // (DNS audit) Incumbent FAILED and this
                    // fallback answered: demote at once. The
                    // old margin/dwell gate kept the dead
                    // incumbent and every lookup paid its
                    // failure first.
                    switchIncumbent(host, candidate)
                } else {
                    val latency = System.currentTimeMillis() - t0
                    val samples =
                        scores[scoreKey(host, candidate)]?.samples ?: 0
                    if (latency >= 800L || samples % 8 == 0) {
                        probeChallenger(host, incumbent)
                    }
                }
                answerCache[host] = ips to System.currentTimeMillis()
                if (answerCache.size > 512) answerCache.clear()
                return ips
            } catch (e: Exception) {
                recordScore(
                    host, candidate,
                    System.currentTimeMillis() - t0, false,
                )
                lastError = e
            }
        }
        throw (lastError as? UnknownHostException)
            ?: UnknownHostException(hostname).initCause(lastError)
    }
}
