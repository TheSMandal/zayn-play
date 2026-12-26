package app.netlify.zaynplay.engine

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.network.WebViewResolver
import com.lagradost.cloudstream3.network.clearSharedHttpCache
import com.lagradost.cloudstream3.network.initClient
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.EpisodeResponse
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.PROVIDER_STATUS_DOWN
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.LoadResponse.Companion.getImdbId
import com.lagradost.cloudstream3.LoadResponse.Companion.getMalId
import com.lagradost.cloudstream3.LoadResponse.Companion.getTMDbId
import com.lagradost.cloudstream3.utils.videoskip.SkipAPI
import com.lagradost.cloudstream3.utils.videoskip.SkipIds
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.plugins.PluginData
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.plugins.PluginWrapper
import com.lagradost.cloudstream3.plugins.RepositoryData
import com.lagradost.cloudstream3.plugins.RepositoryManager
import com.lagradost.cloudstream3.plugins.RepositoryManager.RepoLoadError
import com.lagradost.cloudstream3.plugins.RepositoryManager.RepoPluginsResult
import com.lagradost.cloudstream3.plugins.SitePlugin
import com.lagradost.cloudstream3.utils.CLEARKEY_DRM_UUID
import com.lagradost.cloudstream3.utils.DrmExtractorLink
import com.lagradost.cloudstream3.utils.PLAYREADY_DRM_UUID
import com.lagradost.cloudstream3.utils.WIDEVINE_DRM_UUID
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.HlsPlaylistParser
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.netlify.zaynplay.ui.home.CncTitleResolver
import app.netlify.zaynplay.ui.home.HomeEngine
import app.netlify.zaynplay.ui.home.PosterLoader
import app.netlify.zaynplay.ui.home.SmartDns
import app.netlify.zaynplay.ui.home.TitleEnricher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.Collections
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import okhttp3.Request
import com.lagradost.nicehttp.Requests.Companion.await
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase B: the real bridge dispatcher (engine-design.md §4.3).
 * Phase C adds E12–E25 + E29–E38 (player, downloads, library,
 * accounts, updater, backup, cache, logcat).
 *
 * Implements E1–E11 + E26–E28 over the vendored PluginManager /
 * RepositoryManager / APIRepository. Everything else stays
 * unknown_method (player / downloads / accounts / updater = Phase C).
 *
 * Rules enforced here, not in the UI:
 * - Bridge repo ids are a hash of the repo URL, never the UI's hardcoded
 *   REPOS ids (design §4.3).
 * - Providers of a newly installed repo default OFF. E6 OFF unloads the
 *   plugin (upstream has no disable toggle — isDisabled only reflects
 *   PROVIDER_STATUS_DOWN).
 * - No upstream exception message or stack trace ever reaches the UI:
 *   every failure returns the §4.7 error shape {ok, code, message} with
 *   a fixed message.
 * - All work runs on MainActivity's IO coroutine scope (never main).
 *
 * Phase C notes (see VERIFY-0.2.0-phaseC.md for the full list):
 * - DataStoreHelper (841 lines, Compose-coupled) and DownloadManager
 *   (2,154 lines, R/Toast/MainActivity-coupled) are NOT vendored; the
 *   library/progress/download contracts are implemented in ZaynLibrary /
 *   ZaynDownloads on the same DataStore with the same upstream
 *   bookmark-id derivation.
 * - Audio per link is derived from the link NAME (language words) —
 *   ExtractorLink has no audio-language field (only audioTracks URLs);
 *   audio is null when the provider supplies no name hint.
 * - Speed is MEASURED (TTFB of a ranged HEAD per link, parallel, 3 s
 *   cap) — never invented. A link that cannot be measured ranks after
 *   measured ones.
 */
class ZaynEngine(
    private val activity: Activity,
    private val store: EngineStore,
    private val player: ZaynPlayer,
    private val downloads: ZaynDownloads,
    private val bridgeScope: CoroutineScope,
    private val onEvent: (String, JSONObject) -> Unit = { _, _ -> },
) : HomeEngine {
    // (Phase 6) onStageRect + clearWebViewCache are GONE with the WebView:
    // the player stage is a native TextureView (no JS stage rect), and
    // there is no WebView cache to clear. `playerStage` answers ok as a
    // no-op; `webViewCacheBytes()` returns 0.
    // (cache audit) The old ZaynPosterCache (cacheDir/posters, its own
    // 100 MB OkHttp cache) is GONE: its posterPrefetch bridge had no
    // caller in the native UI and its cache never served the poster
    // loader (PosterLoader owns cacheDir/compose-posters, also
    // 100 MB) — two 100 MB poster caches, one of them dead weight.
    // posterPrefetch now warms PosterLoader itself, and the legacy
    // posters/ folder is deleted once per process (off-main: it can
    // hold up to the old 100 MB cap).
    init {
        if (legacyPosterCacheSwept.compareAndSet(false, true)) {
            bridgeScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val legacy = File(activity.cacheDir, "posters")
                    if (legacy.exists()) legacy.deleteRecursively()
                } catch (e: Exception) {
                }
            }
        }
    }
    private val library = ZaynLibrary(store)
    private val subtitles = ZaynSubtitles()
    private val accounts = ZaynAccounts(store)
    // (v2.1.7) Zayn Play cloud — OTP auth + sync (TRACE-2.1.7):
    // transport + token storage live in ZaynCloud; the token never
    // leaves native code (see ZaynCloud.kt).
    private val cloud = ZaynCloud(store)
    // (v2.1.36) Sub-profiles (swap model — see ZaynProfiles).
    private val profiles = ZaynProfiles(activity, store)

    /** (v2.1.36) Boot profile entry for MainActivity: "home" |
     * "who" | "pin" (+ id). A default-profile auto-switch makes the
     * provider plugins match the new active profile. */
    fun profileBootEntry(): JSONObject {
        val entry = profiles.bootEntry()
        val changed = entry.optJSONArray("changedProviders")
        if (changed != null && changed.length() > 0) {
            restoreProviderPlugins(
                (0 until changed.length()).map { changed.str(it) },
            )
        }
        return entry
    }

    /** (Phase 5A) Synchronous signed-in truth for the native boot login:
     * ZaynCloud.status() reads the encrypted-store token — no HTTP —
     * so MainActivity can decide the boot entry point as soon as the
     * engine exists. For the validated (server-checked) truth see
     * validateCloudSession() below. */
    fun cloudSignedIn(): Boolean =
        try { cloud.status().optBoolean("signedIn", false) } catch (e: Exception) { false }

    /** (audit P2 #43 / W1-3) Proactive session validation at boot:
     * ZaynCloud.status() is blank-only, so an expired/revoked token
     * still counts as signed-in until the first authed call 401s
     * mid-session. Runs one cheap authed GET /me (see
     * ZaynCloud.validateSession): a CONFIRMED 401 signs out
     * proactively; any transport failure or other status keeps the
     * session — a transient network error must never sign the user
     * out. The stored token carries no expiry field, so the server
     * check IS the expiry check. */
    suspend fun validateCloudSession(): Boolean =
        try { cloud.validateSession() } catch (e: Exception) { true }

    /** (v2.7.1 ban popup) One /me/status poll for MainActivity's
     * 15 s ban watcher (see ZaynCloud.accountStatus for outcomes).
     * Blocking HTTP — the caller runs it on its IO scope. */
    fun cloudAccountStatus(): JSONObject =
        try {
            cloud.accountStatus()
        } catch (e: Exception) {
            JSONObject().put("outcome", "unreachable")
        }

    // ---- (v2.7.4 admin remote control) ----

    private val controlPollInFlight = AtomicBoolean(false)

    /**
     * One admin-control poll, driven by MainActivity's 15 s ban
     * watcher on its "active" outcome (never while banned — the
     * session is revoked then and /me/control would 401 anyway).
     * Commands are one-time and version-ordered: fetch
     * GET /me/control?since=<this account's last applied>, apply
     * each newer command exactly once in version order, persist
     * the applied version PER ACCOUNT (EngineStore
     * "zayn/controlApplied", survives sign-out/account switch)
     * after each command, then ack. A later manual change by the
     * user is never overwritten — the version has moved past the
     * command, so it can never fire again. A command that fails
     * (repo add unreachable, invalid setting, unknown type) is
     * still marked applied and acked with a note: retrying it
     * forever would block every later command behind it.
     */
    suspend fun pollAdminControl(
        pushSnapshot: suspend () -> Boolean = { true },
    ): Set<String> {
        val appliedKeys = mutableSetOf<String>()
        if (!controlPollInFlight.compareAndSet(false, true)) return appliedKeys
        // (v2.11.2 F19) Whole-poll timeout: a hung apply/push/ack
        // used to hold the single-flight flag forever, killing
        // Admin control until process restart. On timeout the
        // flag clears (finally), applied versions already
        // persisted stand, and the unapplied remainder retries
        // next poll (every command type is idempotent).
        return try {
            kotlinx.coroutines.withTimeoutOrNull(180_000L) {
                pollAdminControlInner(appliedKeys, pushSnapshot)
            } ?: appliedKeys.also {
                EngineLogger.log("cloud", "control poll timed out — single-flight released")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("cloud", "control poll failed: ${e.javaClass.simpleName}")
            appliedKeys
        } finally {
            controlPollInFlight.set(false)
        }
    }

    private suspend fun pollAdminControlInner(
        appliedKeys: MutableSet<String>,
        pushSnapshot: suspend () -> Boolean,
    ): Set<String> {
        try {
            val email = cloudEmail().lowercase()
            if (email.isBlank() || cloudBannedRecord() != null) return appliedKeys
            // (v2.7.5 admin lock) Reconcile the providersLocked
            // setting (Settings UI + sync mirror) from the
            // per-account lock map: after an account switch the
            // setting was wiped/restored, but the one-time lock
            // command will not fire again for this account.
            store.providersLockedFor(email)?.let { locked ->
                if (store.getSettingBoolean("providersLocked", false) != locked) {
                    store.setSetting("providersLocked", locked)
                    appliedKeys.add("providersLocked")
                }
            }
            store.reconcileProviderConfigSetting()
            // (v2.10.1 ack-after-push) A previous ack that never
            // landed is retried below, AFTER an immediate
            // snapshot push — never before it. The old shape
            // acked first and scheduled a debounced push after,
            // so the server retired the desired-state overlay
            // against a snapshot that did not carry the command
            // yet and the admin view reverted.
            val appliedBefore = store.controlAppliedVersion(email)
            val reply = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                cloud.controlCommands(appliedBefore, email)
            }
            if (reply == null || !reply.optBoolean("ok", false)) {
                // No new commands reachable, but a previous
                // applied version may still owe push + ack.
                if (appliedBefore > store.controlAckedVersion(email) &&
                    pushSnapshot()
                ) {
                    val acked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        cloud.controlAck(appliedBefore, "", email)
                    }
                    if (acked) {
                        store.setControlVersion(email, appliedBefore, acked = true)
                    }
                }
                return appliedKeys
            }
            // Account switched while fetching: these commands are
            // not for whoever is signed in now. Drop them; the
            // next poll fetches with the new account's version.
            if (!cloudEmail().equals(email, ignoreCase = true)) return appliedKeys
            val arr = reply.optJSONArray("commands") ?: return appliedKeys
            // (v2.11.2 F19) Bounded command batch per poll.
            val commands = (0 until minOf(arr.length(), 200))
                .mapNotNull { arr.optJSONObject(it) }
                .sortedBy { it.optLong("version", 0L) }
            var applied = appliedBefore
            val notes = mutableListOf<String>()
            for (cmd in commands) {
                val version = cmd.optLong("version", 0L)
                if (version <= applied) continue
                if (!cloudEmail().equals(email, ignoreCase = true)) return appliedKeys
                val note = applyControlCommand(cmd, email)
                // (v2.7.6 instant apply) Report what changed so
                // MainActivity repaints live UI at once — writing
                // the store alone left Settings/Home/providers
                // showing the old state until an app restart.
                appliedKeys.add(cmd.str("type", ""))
                if (cmd.str("type", "") == "set_setting") {
                    appliedKeys.add(cmd.str("key", ""))
                }
                if (note != null) notes.add("v$version $note")
                if (!store.setControlVersion(email, version, acked = false)) {
                    // Applied but not persisted: do not ack, the
                    // next poll re-fetches and re-applies (every
                    // command type is idempotent) instead of the
                    // server believing a version this device
                    // would forget on restart.
                    EngineLogger.log("cloud", "control v$version applied but version persist failed")
                    return appliedKeys
                }
                applied = version
                EngineLogger.log("cloud", "control applied v$version ${cmd.str("type", "?")}")
            }
            if (applied > store.controlAckedVersion(email)) {
                // Push FIRST, ack only on a confirmed snapshot
                // push. A failed push withholds the ack; the
                // next poll pushes + acks again (commands are
                // never re-applied — applied version persisted).
                val pushed = try {
                    pushSnapshot()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                if (!pushed) {
                    EngineLogger.log("cloud", "control v$applied applied; snapshot push failed — ack withheld")
                } else {
                    val acked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        cloud.controlAck(applied, notes.joinToString("; "), email)
                    }
                    if (acked) {
                        store.setControlVersion(email, applied, acked = true)
                    } else {
                        EngineLogger.log("cloud", "control ack v$applied failed — will retry next poll")
                    }
                }
            }
            return appliedKeys
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("cloud", "control poll failed: ${e.javaClass.simpleName}")
            return appliedKeys
        }
    }


    /** Command issue time (epoch ms) from the server `at`
     * (epoch seconds); 0 when absent. Guards (tombstone / hide)
     * compare against THIS; decision stamps use apply time. */
    private fun controlCmdAtMs(cmd: JSONObject): Long {
        val atSec = cmd.optLong("at", 0L)
        return if (atSec in 1..9_999_999_999L) atSec * 1000L else 0L
    }

    /** (v2.10.1 scoped canonical) Canonical repo id for any URL
     * spelling a command can carry (raw / jsDelivr / github web
     * / bare host): normalize, then hash the canonical identity
     * — never hash the raw spelling (that minted phantom ids
     * the provOn keys never match). A bare shortcode has no
     * canonical URL until resolved: "" (caller must not flip
     * a phantom scope). */
    private fun canonicalRidForUrl(url: String): String {
        val clean = url.trim()
        if (clean.isBlank()) return ""
        findRepo(clean)?.let { return repoId(it.url) }
        val normalized = RepositoryManager.normalizeRepoInputUrl(clean)
        if (normalized.isBlank()) return ""
        if (normalized.matches(Regex("^[A-Za-z0-9!_-]{1,64}$"))) return ""
        return repoId(RepositoryManager.canonicalRepoUrl(normalized))
    }

    /** (v2.10.1 api expansion) Every provOn name one admin
     * provider row stands for. A plugin display name expands
     * to its MainAPI names (snapshot API rows first, then the
     * remembered providerApiNames — CNC Verse -> 7 inners); a
     * single API name stays exact. */
    private fun expansionNamesFor(rid: String, name: String): List<String> {
        // (repo-declared suppression) An Admin command naming a
        // suppressed inner applies to the plugin's kept inners
        // instead — never resurrects the suppressed name.
        if (store.isSuppressedApi(rid, name)) {
            val internal = store.suppressedInternalFor(rid, name)
            val allowed = internal?.let {
                store.allowedApiNames(rid, it)
            } ?: emptyList()
            if (allowed.isNotEmpty()) return allowed
            val remembered = internal?.let {
                store.providerApiNames(rid, it)
            } ?: emptyList()
            if (remembered.isNotEmpty()) return remembered
            return emptyList()
        }
        val repo = findRepo(rid)
        val rows = repo?.let { snapshotRowsFor(it) } ?: emptyList()
        val exactApi = rows.any {
            it.str("name", "") == name &&
                it.str("pluginName", "").isNotBlank() &&
                it.str("pluginName", "") != name
        }
        if (exactApi) return listOf(name)
            .filter { !store.isSuppressedApi(rid, it) }
        val apiRowNames = rows
            .filter {
                it.str("pluginName", "") == name &&
                    it.str("name", "").isNotBlank() &&
                    it.str("name", "") != name
            }
            .map { it.str("name", "") }
            .distinct()
        if (apiRowNames.isNotEmpty()) return apiRowNames
            .filter { !store.isSuppressedApi(rid, it) }
        val internal = rows.firstOrNull {
            it.str("pluginName", "") == name ||
                it.str("internalName", "") == name
        }?.str("internalName", "")?.takeIf { it.isNotBlank() }
        if (internal != null) {
            val remembered = store.providerApiNames(rid, internal)
            if (remembered.isNotEmpty()) return remembered.distinct()
                .filter { !store.isSuppressedApi(rid, it) }
        }
        val byInternal = store.providerApiNames(rid, name)
        if (byInternal.isNotEmpty()) return byInternal.distinct()
            .filter { !store.isSuppressedApi(rid, it) }
        return listOf(name).filter { !store.isSuppressedApi(rid, it) }
    }

    /** (v2.10.1 tombstone skip) Names of [names] that may still
     * apply: a command issued before the repo/provider was
     * deleted must not resurrect it when it finally lands
     * (offline queue replay). A command newer than the
     * tombstone is an explicit re-enable and applies. */
    private fun controlNamesAfterTombstones(
        rid: String,
        names: List<String>,
        cmdAtMs: Long,
    ): List<String> {
        if (cmdAtMs <= 0L) return names
        val repoTombAt = findRepo(rid)?.let { repoTombstoneAt(it.url) }
            ?: store.repoTombstoneRids()[rid] ?: 0L
        if (repoTombAt > cmdAtMs) return emptyList()
        val provTombstones = store.providerTombstones()
        return names.filter { n ->
            provTombstones.optLong("$rid|$n", 0L) <= cmdAtMs
        }
    }

    /** Seed keys for a profile bundle All ON/OFF: existing
     * bundle keys plus every known provider of every repo
     * visible in that bundle (snapshot API rows, remembered
     * API names) — the old shape flipped only keys already in
     * the bundle, so a never-seeded non-active profile stayed
     * OFF under All ON. Scoped to [scopeRid] when given. */
    private fun bundleSeedKeys(
        bundle: JSONObject,
        scopeRid: String,
    ): LinkedHashSet<String> {
        val keys = linkedSetOf<String>()
        val provOn = bundle.optJSONObject("provOn")
        provOn?.keys()?.asSequence()?.filter { it.contains("|") }
            ?.forEach { keys.add(it) }
        val provOnAt = bundle.optJSONObject("provOnAt")
        provOnAt?.keys()?.asSequence()?.filter { it.contains("|") }
            ?.forEach { keys.add(it) }
        val hidden = bundle.optJSONObject("settings")
            ?.optJSONArray("hiddenRepos")
            ?.let { arr -> (0 until arr.length()).map { arr.optString(it) }.toSet() }
            ?: emptySet()
        for (repo in RepositoryManager.getRepositories()) {
            val rid = repoId(repo.url)
            if (scopeRid.isNotBlank() && rid != scopeRid) continue
            if (scopeRid.isBlank() && rid in hidden) continue
            val rows = snapshotRowsFor(repo)
            val pluginNames = rows.map { it.str("pluginName", "") }
                .filter { it.isNotBlank() }.toSet()
            for (row in rows) {
                val rowName = row.str("name", "").trim()
                if (rowName.isBlank()) continue
                // Collapsed plugin row beside its API rows:
                // seed the APIs, not the plugin name.
                if (rowName in pluginNames &&
                    rows.any {
                        it.str("pluginName", "") == rowName &&
                            it.str("name", "") != rowName
                    }
                ) continue
                for (n in expansionNamesFor(rid, rowName)) {
                    keys.add("$rid|$n")
                }
            }
            val apiNames = store.providerApiNamesMap()
            for (k in apiNames.keys().asSequence().toList()) {
                if (!k.startsWith("$rid|")) continue
                val arr = apiNames.optJSONArray(k) ?: continue
                for (i in 0 until arr.length()) {
                    val n = arr.str(i)
                    if (n.isNotBlank()) keys.add("$rid|$n")
                }
            }
        }
        if (scopeRid.isNotBlank()) {
            keys.retainAll { it.startsWith("$scopeRid|") }
        }
        // (repo-declared suppression) All-ON/OFF seeding never
        // includes a suppressed inner, even from old bundle keys.
        keys.retainAll { !store.isSuppressedProviderKey(it) }
        return keys
    }

    /** Apply ONE admin command. @return a short failure note for
     * the ack, or null when it applied cleanly. Never throws
     * (except cancellation): a bad command must not block the
     * versions behind it. */
    private suspend fun applyControlCommand(cmd: JSONObject, email: String): String? {
        return try {
            // (v2.7.7 admin profile control) Commands aimed at a
            // non-active profile edit that profile's stored bundle
            // directly (PIN never blocks the owner). Provider
            // ON/OFF, Preferred Media and clear-history are the
            // per-profile pieces; everything else is account-level
            // and falls through to the normal path below.
            val targetProfile = cmd.str("profile_id", "").trim()
            if (targetProfile.isNotBlank() &&
                targetProfile != profiles.activeProfileId()
            ) {
                val handled = when (cmd.str("type", "")) {
                    "set_provider" -> {
                        val name = cmd.str("name", "").trim()
                        val rawRid = cmd.str("repo_id", "").trim()
                        val rid = canonicalRepoId(rawRid).let {
                            if (it.contains("://") || it.contains("/")) {
                                canonicalRidForUrl(it)
                            } else it
                        }
                        if (name.isBlank() || rid.isBlank() || !cmd.has("on")) false
                        else profiles.adminEditProfile(targetProfile) { bundle ->
                            val provOn = bundle.optJSONObject("provOn")
                                ?: JSONObject().also { bundle.put("provOn", it) }
                            val provOnAt = bundle.optJSONObject("provOnAt")
                                ?: JSONObject().also { bundle.put("provOnAt", it) }
                            // (v2.10.1) Apply-time stamp: the
                            // command-time stamp lost sync merges
                            // against any manual toggle made while
                            // the command queued offline. Guards
                            // still compare command time.
                            val cmdAtMs = controlCmdAtMs(cmd)
                            val applyAtMs = System.currentTimeMillis()
                            val names = controlNamesAfterTombstones(
                                rid, expansionNamesFor(rid, name), cmdAtMs,
                            )
                            for (n in names) {
                                provOn.put("$rid|$n", cmd.optBoolean("on", false))
                                provOnAt.put("$rid|$n", applyAtMs)
                            }
                            if (names.isNotEmpty() && name !in names) {
                                provOn.remove("$rid|$name")
                                provOnAt.remove("$rid|$name")
                            }
                            if (cmd.optBoolean("on", false) &&
                                names.isNotEmpty()
                            ) {
                                unhideInBundleIfNewer(
                                    bundle, setOf(rid), cmdAtMs, applyAtMs,
                                )
                            }
                        }
                    }
                    "set_all_providers" -> {
                        if (!cmd.has("on")) false
                        else profiles.adminEditProfile(targetProfile) { bundle ->
                            val provOn = bundle.optJSONObject("provOn")
                                ?: JSONObject().also { bundle.put("provOn", it) }
                            val provOnAt = bundle.optJSONObject("provOnAt")
                                ?: JSONObject().also { bundle.put("provOnAt", it) }
                            val cmdAtMs = controlCmdAtMs(cmd)
                            val applyAtMs = System.currentTimeMillis()
                            val on = cmd.optBoolean("on", false)
                            val scopeUrl = cmd.str("repo_url", "").trim()
                            val scopeRid = if (scopeUrl.isBlank()) ""
                                else canonicalRidForUrl(scopeUrl)
                            // (v2.10.1) Seed from snapshot +
                            // remembered API names, not only
                            // existing bundle keys.
                            val keys = if (scopeUrl.isNotBlank() &&
                                scopeRid.isBlank()
                            ) {
                                emptySet()
                            } else {
                                bundleSeedKeys(bundle, scopeRid)
                            }
                            for (key in keys) {
                                val kRid = key.substringBefore("|")
                                val kName = key.substringAfter("|")
                                if (controlNamesAfterTombstones(
                                        kRid, listOf(kName), cmdAtMs,
                                    ).isEmpty()
                                ) continue
                                provOn.put(key, on)
                                provOnAt.put(key, applyAtMs)
                            }
                            if (on) {
                                unhideInBundleIfNewer(
                                    bundle,
                                    if (scopeRid.isBlank()) null
                                    else setOf(scopeRid),
                                    cmdAtMs, applyAtMs,
                                )
                            }
                        }
                    }
                    "delete_repo" -> {
                        val url = cmd.str("url", "").trim()
                        if (url.isBlank()) false
                        else profiles.adminEditProfile(targetProfile) { bundle ->
                            val rid = canonicalRidForUrl(url)
                            val settings = bundle.optJSONObject("settings")
                                ?: JSONObject().also { bundle.put("settings", it) }
                            val hidden = settings.optJSONArray("hiddenRepos")
                                ?: JSONArray().also { settings.put("hiddenRepos", it) }
                            var already = false
                            for (i in 0 until hidden.length()) {
                                if (hidden.optString(i) == rid) already = true
                            }
                            if (!already) hidden.put(rid)
                            // (v2.10.1) Apply-time stamps:
                            // hiddenRepos merges by hiddenReposAt
                            // and provOn by provOnAt; command-time
                            // stamps lost against manual changes
                            // made while the command queued.
                            val applyAtMs = System.currentTimeMillis()
                            settings.put("hiddenReposAt", applyAtMs)
                            val provOn = bundle.optJSONObject("provOn")
                            val provOnAt = bundle.optJSONObject("provOnAt")
                                ?: JSONObject().also { bundle.put("provOnAt", it) }
                            if (provOn != null) {
                                val keys = mutableListOf<String>()
                                val itKeys = provOn.keys()
                                while (itKeys.hasNext()) keys.add(itKeys.next())
                                for (k in keys) {
                                    if (k.startsWith("$rid|")) {
                                        provOn.put(k, false)
                                        provOnAt.put(k, applyAtMs)
                                    }
                                }
                            }
                            val order = settings.optJSONArray("providerOrder")
                            if (order != null) {
                                val kept = JSONArray()
                                for (i in 0 until order.length()) {
                                    val k = order.optString(i)
                                    if (!k.startsWith("$rid|")) kept.put(k)
                                }
                                settings.put("providerOrder", kept)
                                // Stamp the scrubbed order (same
                                // merge-loss as hiddenReposAt).
                                settings.put(
                                    "providerOrderAt",
                                    System.currentTimeMillis(),
                                )
                            }
                            // Selected fallback inside this
                            // bundle: first remaining ON provider
                            // (bundle order first), never the
                            // deleted repo's remembered key.
                            if (settings.str("savedProvider", "")
                                    .startsWith("$rid|")
                            ) {
                                val keptOrder = settings
                                    .optJSONArray("providerOrder")
                                val orderList = if (keptOrder == null) {
                                    emptyList()
                                } else {
                                    (0 until keptOrder.length())
                                        .map { keptOrder.optString(it) }
                                }
                                val fallback = provOn?.keys()?.asSequence()
                                    ?.filter { k ->
                                        provOn.optBoolean(k, false) &&
                                            !k.startsWith("$rid|")
                                    }
                                    ?.minByOrNull { k ->
                                        orderList.indexOf(k).let {
                                            if (it == -1) Int.MAX_VALUE
                                            else it
                                        }
                                    } ?: ""
                                settings.put("savedProvider", fallback)
                            }
                        }
                    }
                    else -> false
                }
                if (handled) {
                    when (cmd.str("type", "")) {
                        "set_provider" -> {
                            val rid = canonicalRepoId(cmd.str("repo_id", "").trim())
                            val name = cmd.str("name", "").trim()
                            if (rid.isNotBlank() && name.isNotBlank()) {
                                store.recordAdminProvider(
                                    email, rid, name, cmd.optBoolean("on", false),
                                )
                            }
                        }
                        "set_all_providers" -> if (!cmd.optBoolean("on", false)) {
                            val scopeUrl = cmd.str("repo_url", "").trim()
                            if (scopeUrl.isNotBlank()) {
                                val rid = canonicalRidForUrl(scopeUrl)
                                store.forgetAdminRepo(email, rid)
                            } else {
                                store.clearAdminProviderConfig(email)
                            }
                        } else if (cmd.optBoolean("on", false)) {
                            val scopeUrl = cmd.str("repo_url", "").trim()
                            if (scopeUrl.isNotBlank()) {
                                val rid = canonicalRidForUrl(scopeUrl)
                                store.recordAdminRepo(email, rid)
                            } else {
                                for (repo in RepositoryManager.getRepositories()) {
                                    store.recordAdminRepo(email, repoId(repo.url))
                                }
                            }
                        }
                    }
                    return null
                }
                // Unknown profile / not per-profile: fall through
                // only for account-level settings; provider and
                // history commands must not hit the wrong profile.
                val t = cmd.str("type", "")
                if (t == "set_provider" || t == "set_all_providers" || t == "delete_repo"
                ) return "profile_not_found"
            }
            when (cmd.str("type", "")) {
                "add_repo" -> {
                    val url = cmd.str("url", "").trim()
                    if (url.isBlank()) {
                        "add_repo:missing_url"
                    } else {
                        // The exact user path: shortcode/URL parse,
                        // dedupe, tombstone clear, profile isolation,
                        // background manifest fill.
                        val existedBefore = RepositoryManager.getRepositories().any {
                            RepositoryManager.canonicalRepoUrl(it.url) ==
                                RepositoryManager.canonicalRepoUrl(url)
                        }
                        // (v2.9.7) Carry the command time into
                        // repoAdd: a replayed add older than the
                        // repo's deletion tombstone is skipped
                        // (note in the ack), an explicit newer
                        // admin add proceeds.
                        val atSec = cmd.optLong("at", 0L)
                        val cmdAtMs = if (atSec in 1..9_999_999_999L) {
                            atSec * 1000L
                        } else {
                            0L
                        }
                        val result = withTimeoutOrNull(120_000) {
                            repoAdd(url, explicitAtMs = cmdAtMs)
                        }
                        when {
                            result == null -> "add_repo:timeout"
                            result.optBoolean("ok", false) -> {
                                // (v2.7.5 admin lock) Remember the
                                // repo as admin-added: while locked,
                                // its providers are the ones Home
                                // may show.
                                val rid = result.optJSONObject("data")
                                    ?.optJSONObject("repo")?.str("id", "") ?: ""
                                if (rid.isNotBlank()) {
                                    store.recordAdminRepo(email, rid)
                                    val target = cmd.str("profile_id", "").trim()
                                    if (target.isNotBlank() &&
                                        target != profiles.activeProfileId()
                                    ) {
                                        // Unhide in the target profile;
                                        // a brand-new repo is hidden in
                                        // the active profile too (it was
                                        // added FOR the target), an
                                        // already-shared repo stays.
                                        profiles.adminEditProfile(target) { bundle ->
                                            // (v2.9.7) Unhide in the
                                            // target only when the
                                            // add command is newer
                                            // than that profile's
                                            // delete of the repo.
                                            unhideInBundleIfNewer(
                                                bundle, setOf(rid), cmdAtMs,
                                                System.currentTimeMillis(),
                                            )
                                        }
                                        if (!existedBefore) {
                                            val hidden = store.getSettingStringList(
                                                "hiddenRepos", emptyList(),
                                            )
                                            if (rid !in hidden) {
                                                store.setSetting(
                                                    "hiddenRepos",
                                                    JSONArray(hidden + rid),
                                                )
                                            }
                                        }
                                    }
                                }
                                null
                            }
                            else -> "add_repo:${result.str("code", "failed")}"
                        }
                    }
                }
                "set_provider" -> {
                    val name = cmd.str("name", "").trim()
                    if (name.isBlank() || !cmd.has("on")) {
                        "set_provider:invalid"
                    } else {
                        val on = cmd.optBoolean("on", false)
                        val rawRepoId = cmd.str("repo_id", "").trim()
                        val rid = canonicalRepoId(rawRepoId).let {
                            if (it.contains("://") || it.contains("/")) {
                                canonicalRidForUrl(it)
                            } else it
                        }.ifBlank {
                            repoIdForProviderName(name)
                                ?: store.providerDecisionMap().keys().asSequence()
                                    .firstOrNull { it.substringAfter("|", "") == name }
                                    ?.substringBefore("|")
                                ?: ""
                        }
                        if (rid.isBlank()) {
                            "set_provider:repo_not_found"
                        } else {
                            // (v2.10.1) Apply-time decision stamp
                            // (command time only guards tombstone
                            // / hide): a command-time stamp lost
                            // the sync merge against manual
                            // toggles made while it queued.
                            val cmdAtMs = controlCmdAtMs(cmd)
                            val applyAtMs = System.currentTimeMillis()
                            val names = controlNamesAfterTombstones(
                                rid, expansionNamesFor(rid, name), cmdAtMs,
                            )
                            if (names.isEmpty()) {
                                "set_provider:deleted_after_command"
                            } else {
                                for (n in names) {
                                    store.setProviderOnAt(rid, n, on, applyAtMs)
                                    store.recordAdminProvider(email, rid, n, on)
                                    if (on) {
                                        store.setProviderAutoOff(rid, n, false)
                                    }
                                }
                                if (name !in names) {
                                    store.deleteProviderRow(rid, name)
                                }
                                if (on && findRepo(rid) != null) {
                                    unhideRepoIfNewer(rid, cmdAtMs, applyAtMs)
                                }
                                restoreProviderPlugins(
                                    names.map { "$rid|$it" },
                                )
                                null
                            }
                        }
                    }
                }
                "delete_repo" -> {
                    val url = cmd.str("url", "").trim()
                    if (url.isBlank()) {
                        "delete_repo:missing_url"
                    } else {
                        // (v2.9.7) Capture the canonical id
                        // BEFORE removal: findRepo after the
                        // delete finds nothing and repoId(url)
                        // hashes the raw command spelling, which
                        // can differ from the canonical id the
                        // admin config is keyed by — the config
                        // then survived and re-showed the repo.
                        val ridBefore = canonicalRidForUrl(url)
                        val result = withTimeoutOrNull(60_000) { repoRemove(url) }
                        when {
                            result == null -> "delete_repo:timeout"
                            result.optBoolean("ok", false) -> {
                                // (F11) Deleted repo leaves no
                                // admin config behind. (A
                                // per-profile hide result keeps
                                // the config: the other profile
                                // still has the repo.)
                                val perProfile = result
                                    .optJSONObject("data")
                                    ?.optBoolean("perProfile", false) == true
                                if (!perProfile) {
                                    store.forgetAdminRepo(email, ridBefore)
                                }
                                null
                            }
                            else -> "delete_repo:${result.str("code", "failed")}"
                        }
                    }
                }
                "set_all_providers" -> {
                    if (!cmd.has("on")) {
                        "set_all_providers:invalid"
                    } else {
                        val on = cmd.optBoolean("on", false)
                        val cmdAtMs = controlCmdAtMs(cmd)
                        val applyAtMs = System.currentTimeMillis()
                        val scopeUrl = cmd.str("repo_url", "").trim()
                        // (v2.10.1 scoped canonical) Hash the
                        // canonical identity, never the raw
                        // command spelling.
                        val scopeRid = if (scopeUrl.isBlank()) ""
                            else canonicalRidForUrl(scopeUrl)
                        if (scopeUrl.isNotBlank() && scopeRid.isBlank()) {
                            "set_all_providers:repo_not_found"
                        } else {
                            val keys = linkedSetOf<String>()
                            for (k in store.providerDecisionMap().keys()) {
                                if (k.contains("|")) keys.add(k)
                            }
                            val hiddenRepos = store.hiddenRepoIds()
                            for (repo in RepositoryManager.getRepositories()) {
                                val rid = repoId(repo.url)
                                if (scopeRid.isBlank() && rid in hiddenRepos) {
                                    continue
                                }
                                if (scopeRid.isNotBlank() && rid != scopeRid) {
                                    continue
                                }
                                for (row in snapshotRowsFor(repo)) {
                                    val rowName = row.str("name", "").trim()
                                    if (rowName.isBlank()) continue
                                    for (n in expansionNamesFor(rid, rowName)) {
                                        keys.add("$rid|$n")
                                    }
                                }
                                val apiNames = store.providerApiNamesMap()
                                for (k in apiNames.keys().asSequence().toList()) {
                                    if (!k.startsWith("$rid|")) continue
                                    val arr = apiNames.optJSONArray(k)
                                        ?: continue
                                    for (i in 0 until arr.length()) {
                                        val n = arr.str(i)
                                        if (n.isNotBlank()) keys.add("$rid|$n")
                                    }
                                }
                            }
                            val scopedKeys = if (scopeRid.isBlank()) keys
                                else keys.filter {
                                    it.startsWith("$scopeRid|")
                                }
                            val appliedKeys = mutableListOf<String>()
                            for (key in scopedKeys) {
                                val rid = key.substringBefore("|")
                                val name = key.substringAfter("|")
                                if (rid.isBlank() || name.isBlank()) continue
                                if (controlNamesAfterTombstones(
                                        rid, listOf(name), cmdAtMs,
                                    ).isEmpty()
                                ) continue
                                store.setProviderOnAt(rid, name, on, applyAtMs)
                                store.recordAdminProvider(email, rid, name, on)
                                if (on) {
                                    store.setProviderAutoOff(rid, name, false)
                                    if (findRepo(rid) != null) {
                                        unhideRepoIfNewer(rid, cmdAtMs, applyAtMs)
                                    }
                                }
                                appliedKeys.add(key)
                            }
                            if (on) {
                                if (scopeRid.isNotBlank()) {
                                    store.recordAdminRepo(email, scopeRid)
                                } else {
                                    for (repo in RepositoryManager.getRepositories()) {
                                        store.recordAdminRepo(email, repoId(repo.url))
                                    }
                                }
                            } else if (scopeRid.isNotBlank()) {
                                store.forgetAdminRepo(email, scopeRid)
                            } else {
                                store.clearAdminProviderConfig(email)
                            }
                            restoreProviderPlugins(appliedKeys)
                            null
                        }
                    }
                }
                "set_setting" -> {
                    val key = cmd.str("key", "").trim()
                    // Identity/session bookkeeping is not a user
                    // setting — never remotely writable. Every
                    // other key goes through the EngineStore
                    // whitelist validators (validateSetting is
                    // the same check setSetting runs).
                    val blocked = key != "providersLocked"
                    when {
                        key.isBlank() || !cmd.has("value") -> "set_setting:invalid"
                        blocked -> "set_setting:blocked_key"
                        else -> {
                            val code = store.validateSetting(key, cmd.opt("value"))
                            if (code != null) {
                                "set_setting:$code"
                            } else if (key == "providersLocked") {
                                // (v2.7.5 admin lock) Write the
                                // per-account lock map (enforcement
                                // truth, survives account switch)
                                // plus the setting mirror (Settings
                                // UI hides Providers, sync carries
                                // it). Direct store write: the
                                // bridge settingsSet refuses this
                                // key, so the user can never unlock
                                // themselves. Admin false restores.
                                val locked = cmd.optBoolean("value", false)
                                store.setProvidersLockedFor(
                                    email, locked,
                                    System.currentTimeMillis(),
                                )
                                val err = store.setSetting(key, locked)
                                if (err == null) null else "set_setting:$err"
                            } else {
                                // settingsSet (not the raw store)
                                // so dns/jsdelivr rebuild, backup
                                // reschedule and providerOrderAt
                                // stamping behave exactly as a
                                // manual Settings change.
                                val result = settingsSet(
                                    JSONObject().put("key", key).put("value", cmd.opt("value")),
                                )
                                if (result.optBoolean("ok", false)) null
                                else "set_setting:${result.str("code", "failed")}"
                            }
                        }
                    }
                }
                else -> "unknown_type:${cmd.str("type", "")}"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("cloud", "control command failed: ${e.javaClass.simpleName}")
            "error:${e.javaClass.simpleName}"
        }
    }

    /** (v2.7.1) Persisted banned record {name,email,at} or null —
     * synchronous, no HTTP: the popup shows instantly on reopen. */
    fun cloudBannedRecord(): JSONObject? =
        try { store.accountBannedRecord() } catch (e: Exception) { null }

    fun cloudSetBanned(name: String, email: String) {
        try { store.setAccountBanned(name, email) } catch (e: Exception) { }
    }

    fun cloudClearBanned() {
        try { store.clearAccountBanned() } catch (e: Exception) { }
    }

    /** (v2.7.1) Signed-in account email from the encrypted store
     * ("" when signed out) — survives the cloud* settings being
     * cleared by a reactive 401 path under the ban popup. */
    fun cloudEmail(): String =
        try { cloud.status().str("email", "") } catch (e: Exception) { "" }

    /** (v2.7.1) Real sign-out for the unban path (record already
     * cleared by the caller, so ZaynCloud's banned guard passes). */
    fun cloudSignOutNow() {
        // (v2.7.3) Tag local data with its owner before the token
        // goes, so a different account signing in wipes it first.
        try { store.setDataOwner("", cloudEmail()) } catch (e: Exception) { }
        try { cloud.signOut() } catch (e: Exception) { }
        // (v2.11.4 N5) Sign-out clears poster cookies/memory.
        try { PosterLoader.clearAccountState() } catch (e: Exception) { }
    }
    private val updater = ZaynUpdater(activity) { downloaded, total ->
        onEvent(
            "updateDownloadProgress",
            JSONObject()
                .put("downloadedBytes", downloaded)
                .put("totalBytes", total)
                .put("pct", if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else -1),
        )
    }
    private val subtitleCache = ConcurrentHashMap<String, String>()
    // (v1.0.28 D-F3) Short-TTL resolved-links cache: links() populates
    // it, playInternal() reuses it, so loadLinks runs at most twice per
    // play (links + play) instead of three times (warmLinks is a direct
    // loadLinks and never populates it). 60 s TTL, keyed by (provider,
    // SHA-256 of the loadLinks data). Entries holding signed URLs are
    // never stored (isSignedUrl) — a stale token must never be replayed.
    private data class ResolvedLinksEntry(val resolved: ResolvedLinks, val atMs: Long)
    private val resolvedLinksCache = ConcurrentHashMap<String, ResolvedLinksEntry>()

    // (repo fix §2/§3) Per-provider background load jobs (CloudStream
    // MultiActiveQuery pattern): one job per "repoId|providerName" key.
    // A new toggle SUPERSEDES the previous job for the same key — its
    // download leg is cancelled, the new toggle's state write wins, and
    // the superseded job's completion is ignored (generation-guarded).
    // The state write itself is never cancelled — only the download leg.
    // Jobs run on bridgeScope (the shared engineScope): they are
    // siblings of the bridge call, so they survive the call replying.
    private data class ProviderLoadInfo(
        @Volatile var state: String, // idle|downloading|loading|done|failed
        @Volatile var progress: Float?, // 0..1 while downloading, else null
        @Volatile var total: Long?,
        @Volatile var error: String?,
        @Volatile var jobId: Long,
    )
    private val providerLoadStates = ConcurrentHashMap<String, ProviderLoadInfo>()
    private val providerLoadJobs = ConcurrentHashMap<String, Job>()
    // Provider download+dex loads: total concurrency 4 (boot
    // parity; unbounded fresh-account loads saturated cold
    // start), split 3 background + 1 RESERVED foreground permit.
    // The plain FIFO Semaphore(4) shape made a provider the user
    // just tapped queue behind bulk restore/All-ON jobs — the
    // tap felt stuck while earlier providers downloaded. A
    // manual single toggle and the selected provider (restore)
    // take the reserved permit and start at once; bulk work
    // keeps the other three.
    private val providerLoadGate = Semaphore(3)
    private val providerForegroundGate = Semaphore(1)
    private val providerLoadSeq = AtomicLong(0)
    // Per-key generation: every toggle bumps it; a background task
    // (load job, unload job) acts only while its generation is current.
    private val providerLoadGen = ConcurrentHashMap<String, AtomicLong>()
    // (F15) Legacy name-key -> canonical @internalName key,
    // learned when internalName becomes resolvable, so a job
    // started under the provider name is found/cancelled by
    // later canonical lookups (and vice versa).
    private val providerKeyAliases = ConcurrentHashMap<String, String>()
    // Per-key single-flight on the synchronous write section of
    // providerSetOn (pluginUpdateCheck shape: per-key guard + the
    // dispatch withTimeout): concurrent toggles for the same provider
    // serialise instead of interleaving store writes. A second tap
    // never gets err("busy") — supersede lives on the load job.
    private val providerSetOnLocks = ConcurrentHashMap<String, Mutex>()
    // (repo-fix-3 A5) Per-repo single-flight on repoProviders (same
    // shape as providerSetOnLocks): concurrent fetches for one repo
    // (rebuild + open + retry on a cold cache) serialise on a
    // per-repo Mutex instead of each running a full manifest fetch.
    // The waiter then hits the warm 15-min repoCache, so it returns
    // fast without a second network fetch. Keyed by canonical repo
    // id, so different URL spellings of the same repo share one
    // flight. readDedupMethods membership was NOT the mechanism:
    // dedup is keyed by requestId, and two concurrent JS calls
    // carry different ids, so it could never collapse them (it
    // only replays a cached ok reply to a retried identical id).
    private val repoProvidersLocks = ConcurrentHashMap<String, Mutex>()
    // (v2.1.28 Fix 1) Per-provider single-flight for the feed/search
    // on-demand load rescue: parallel section calls for one provider
    // share one disk-load/download instead of racing the same .cs3.
    private val providerEnsureLocks = ConcurrentHashMap<String, Mutex>()
    @Volatile
    var engineReady: Boolean = false
        private set

    // (v1.0.5 B2) Auto-retry state: the ranked list of the CURRENT play
    // session, so an ExoPlayer error can advance to the next link without
    // a new bridge call. A new play() replaces the session; the session id
    // guards against a late error from an old session retrying.
    /** One definitive child/manifest probe verdict. */
    private data class MirrorProbeResult(
        val valid: Boolean,
        val status: Int,
        val bodyClass: String,
        val cached: Boolean = false,
    )

    private data class ActivePlay(
        @Volatile var ranked: List<RankedLink>,
        @Volatile var index: Int,
        @Volatile var attempts: Int,
        val session: Int,
        // (v1.0.14 G8) Mutable: a retry resumes from the position the
        // failure actually happened at (captured in onPlaybackError),
        // not from the original resume point.
        @Volatile var safeStartSec: Int,
        val subtitleText: String?,
        val subtitleLang: String?,
        val providerSubUrl: String?,
        val title: String,
        // (v1.0.6 R1) The original play() params, so a retry can re-resolve
        // links (fresh loadLinks) when the ranked list is exhausted.
        val params: JSONObject,
        val subtitleHeaders: Map<String, String> = emptyMap(),
        // (v2.11.4 P3) The session's provider subtitles, so the
        // live Sources list serves them (with headers) instead
        // of an always-empty array.
        val providerSubtitles: List<SubtitleFile> = emptyList(),
        // (v1.0.13 P4-B) A fresh re-resolve has already been spent once
        // for a MANIFEST_AUTH failure in this session — never spend it twice.
        @Volatile var authReresolved: Boolean = false,
        // (v1.0.13 P6-B) A fresh re-resolve has already been spent once
        // for a SOURCE_NOT_FOUND / LINK_EXPIRED failure in this session —
        // never spend it twice (never replay the failed URL).
        @Volatile var sourceReresolved: Boolean = false,
        @Volatile var sourceReresolveCount: Int = 0,
        // (v2.1.38 playback-error audit) A fresh re-resolve spent once
        // for a DECODE/UNSUPPORTED failure on the LAST ranked link —
        // a new list may carry a different encode/server.
        @Volatile var decodeReresolved: Boolean = false,
        // (v2.1.45) One delayed fresh re-resolve spent for HTTP 429.
        @Volatile var rateReresolved: Boolean = false,
        // (v2.2.7) ONE fresh re-resolve per incident, all error
        // classes combined. The per-class flags above each
        // allowed their own, and the unguarded routes allowed
        // more, so one incident could restart loadLinks 4+
        // times (mirror probe + bypass each time).
        @Volatile var freshReresolveSpent: Boolean = false,
        // (v2.2.9 Hotstar log) Validated malformed-manifest
        // variant recovery spent once per incident.
        @Volatile var malformedVariantSpent: Boolean = false,
        // (v2.10.0 CNC child rescue) Child-rescue ladder spent
        // once per incident; the shared API-base invalidation
        // extra resolve spent once. Together they kill the
        // same-dead-mirror replay loop: ladder -> (base change
        // only) one resolve -> honest error.
        @Volatile var mirrorRescueSpent: Boolean = false,
        @Volatile var mirrorApiBaseInvalidated: Boolean = false,
        // Exact probe cache for this incident: same URL +
        // same headers is probed ONCE across validate /
        // malformed / ladder / winner cross-checks. Only
        // definitive verdicts are cached (playlist, removed
        // file, 404/410, non-playlist 200); transient HTTP
        // and transport errors are never pinned.
        val mirrorProbeCache:
            MutableMap<String, MirrorProbeResult> =
            ConcurrentHashMap(),
        // Child path -> hosts that answered REMOVED_FILE.
        // Three distinct hosts removed for one path = the
        // file is gone on that mirror family; the ladder
        // fast-fails to the base re-probe instead of probing
        // every variant x transform.
        val mirrorRemovedHosts:
            MutableMap<String, MutableSet<String>> =
            ConcurrentHashMap(),
        // (v2.2.7) Attempt cap frozen at session start: a fresh
        // list replacing `ranked` used to grow the cap with it,
        // so recovery could walk far past the original budget.
        @Volatile var attemptCap: Int = maxOf(ranked.size, 4),
        // (v2.1.12) Tried-URL set: every URL this session has attempted.
        // retryNextLink / reresolveAndRetry skip these, so a re-resolve
        // can never replay a dead URL.
        // (v2.1.29 E-01) Concurrent tried set + retry in-flight guard.
        var triedUrls: MutableSet<String> = ConcurrentHashMap.newKeySet(),
        val retryInFlight: AtomicBoolean = AtomicBoolean(false),
        // (v2.5.9 dropped-retry audit) Set by playRetryLink /
        // same-source recovery when a launched retry actually
        // starts media. launchRetry fails the session honestly
        // if a retry block finishes with this still false while
        // the session is active — a suppressed error with no
        // retry outcome was silent infinite loading.
        @Volatile var retryStartedMedia: Boolean = false,
        // (v2.1.29 seek-error) Bounded same-source recoveries spent on
        // the CURRENT incident, and where that incident happened. A
        // failure after real progress past the last incident is a new
        // incident with a fresh recovery budget (see onPlaybackError).
        @Volatile var sameSourceRetries: Int = 0,
        @Volatile var lastIncidentPosSec: Int = -1,
        // (v2.1.87) Provider API for getVideoInterceptor on retries.
        val api: MainAPI? = null,
        // (v2.1.87 playback audit) Overall recovery deadline: the
        // old chain (stall 30 s + same-source x2 + probe walks +
        // re-resolves) could burn minutes per mirror with no bound.
        // Recovery must finish or fail honestly by this time;
        // real progress / a user seek replenishes it (same places
        // the attempt budget replenishes).
        @Volatile var recoveryDeadlineAtMs: Long =
            System.currentTimeMillis() + 150_000L,
        // (v2.6.1) Progress replenishments spent this session.
        // A mirror that plays ~31 s then stalls earned a fresh
        // budget every cycle and could rotate forever; progress
        // replenishment is now capped (see error hook). An
        // explicit user seek is user intent, not a stall cycle,
        // and is not counted against this cap.
        @Volatile var progressReplenishments: Int = 0,
    )

    // (v2.1.29 E-01) Volatile: player callbacks vs bridge threads.
    @Volatile
    private var activePlay: ActivePlay? = null
    // (v2.1.54) Stored so stop/new-play can cancel recovery: an
    // unstored retry job kept probing after exit and could start
    // the old title with no UI, or overwrite a new play.
    @Volatile private var retryJob: kotlinx.coroutines.Job? = null
    private fun cancelRetry() {
        retryJob?.cancel()
        retryJob = null
    }
    @Volatile
    private var playSessionCounter = 0
    // (v2.1.12) Attempt budget: one try per ranked server — the cap is
    // the CURRENT ranked list's size (floor 2, so a single-link session
    // keeps its one fresh re-resolve from v1.0.6 R1). Attempts only grow,
    // and each play consumes a distinct URL (triedUrls), so the retry
    // loop always terminates: attempts <= max ranked size ever seen.
    // (v2.1.38 playback-error audit) Floor raised 2 -> 4: with one or
    // two ranked links the old floor spent the whole budget on the
    // first failure + one retry, so a transient provider hiccup (or
    // an auth expiry followed by one bad fresh link) went straight to
    // the error overlay while a second fresh resolve would have
    // worked. triedUrls still forbids replaying a dead URL and every
    // play increments attempts, so the loop still always terminates.
    private fun maxPlayAttemptsFor(ap: ActivePlay): Int = ap.attemptCap

    /** (v2.2.7) Tried-link identity: source + quality +
     *  host/path, signed query stripped. A fresh resolve
     *  re-mints the same mirror with a new token — the old
     *  full-URL tried set saw a "new" link and replayed the
     *  same dead mirror. */
    private fun triedIdentity(link: ExtractorLink): String {
        val uri = try { java.net.URI(link.url) } catch (e: Exception) { null }
        val hostPath = if (uri?.host != null) {
            uri.host.lowercase() + (uri.path ?: "")
        } else {
            link.url.substringBefore('?').substringBefore('#')
        }
        return "${link.source}|${link.quality}|$hostPath"
    }
    // (v2.1.12) Per-title failed-URL memory: URLs that died mid-playback,
    // keyed by content key (url + provider + episode), 10 min TTL. A
    // banner Retry re-runs a fresh auto-play — without this it could
    // re-pick a link that died minutes ago. Explicit server picks bypass
    // the memory (the user's choice wins).
    private val failedUrlMemory = ConcurrentHashMap<String, MutableList<Pair<String, Long>>>()
    private val failedUrlTtlMs = 10 * 60 * 1000L
    private fun recordFailedUrl(contentKey: String, url: String) {
        if (contentKey.isBlank() || url.isBlank()) return
        val now = System.currentTimeMillis()
        val list = failedUrlMemory.computeIfAbsent(contentKey) {
            java.util.Collections.synchronizedList(mutableListOf())
        }
        synchronized(list) {
            list.removeAll { now - it.second > failedUrlTtlMs || it.first == url }
            list.add(url to now)
            while (list.size > 32) list.removeAt(0)
        }
        // (v2.1.29 E-34) Bound the memory map itself.
        if (failedUrlMemory.size > 64) {
            failedUrlMemory.keys.take(failedUrlMemory.size - 64)
                .forEach { if (it != contentKey) failedUrlMemory.remove(it) }
        }
    }
    private fun failedUrlsFor(contentKey: String): Set<String> {
        if (contentKey.isBlank()) return emptySet()
        val now = System.currentTimeMillis()
        val list = failedUrlMemory[contentKey] ?: return emptySet()
        synchronized(list) {
            list.removeAll { now - it.second > failedUrlTtlMs }
            if (list.isEmpty()) failedUrlMemory.remove(contentKey)
            return list.map { it.first }.toSet()
        }
    }

    // (v1.0.13 P6-C) Dead-session latch (INVESTIGATION-4 §7.3): set when a
    // play session ends in failure (no retry left, or a fail-fast class);
    // playerControl refuses seek/resume/toggle/rate while it is set, until
    // the next play() arms a new session and clears it.
    @Volatile
    private var playbackFailed: Boolean = false

    // (v2.1.29 seek-error) Class of the failure that ended the last
    // session, so the error overlay can name the real reason instead
    // of repeating "Playback error". Cleared on a new play.
    @Volatile
    private var lastPlaybackErrorClass: String? = null
    // Same-source recovery counters for a play with no retry session
    // (a download): bounded exactly like the streamed path.
    @Volatile private var noSessionSameSourceRetries: Int = 0
    @Volatile private var noSessionLastIncidentPosSec: Int = -1

    // (v1.0.14 CAUSE-2) Last probe skip reason (validator verdict, e.g.
    // "media playlist has no segments"), set by probePlayable() and
    // cleared at the start of each playInternal(). Surfaced in the play
    // rejection's detail slot so the user sees WHY, not just "No playable
    // links found" — and so the log names the failing link's verdict.
    @Volatile
    private var lastProbeSkipReason: String? = null


    // (v1.0.12 §7) Duplicate-play guard: one play() at a time (a new user
    // play supersedes the old one — the old one's activePlay is replaced
    // anyway), plus request-id dedup (a repeated bridge id returns the
    // cached reply) so the c31–c36 residue can never recur.
    private val playMutex = Mutex()
    // (v2.11.2 F12) Play supersede state: a new play tap cancels
    // the previous resolve instead of queueing behind it for the
    // whole 180-480 s budget (one stuck resolve made every later
    // tap do nothing). Generation guards the handoff when the
    // cancelled holder is blocked in non-cooperative plugin code
    // and cannot release the mutex: the new play proceeds after a
    // bounded wait, and the stale holder can no longer install
    // its session over the new one.
    private val playGenerationCounter = java.util.concurrent.atomic.AtomicLong(0)
    @Volatile private var activePlayJob: Job? = null
    // (v1.0.23 D) Mirror-probe warming (TRACE-1.0.23-LOADLINKS §8.1):
    // a background loadLinks on details open populates the provider's
    // shared API-base cache (24 h prefs + process static) BEFORE the
    // play tap, so the play path starts at the otp/player stages. One
    // job per process at most (warmLinksActive single-flight) and one
    // success per process (warmLinksDone); a later details open never
    // launches a duplicate. Warming never holds playMutex and play
    // never waits for it — a tap during warming behaves exactly as
    // today (its own probe), only slower to benefit, never slower
    // than today.
    private val warmLinksActive = AtomicBoolean(false)
    private val warmLinksDone = AtomicBoolean(false)
    // (v2.1.43) Handle so a real play can stop the background warm
    // loadLinks instead of competing with it for the same provider.
    @Volatile private var warmLinksJob: Job? = null

    // (v2.1.74) Details link-prefetch slot: ONE background
    // resolveLinks for the open details page's Play target,
    // TTL 150 s, consumed by the matching foreground play/links
    // call (awaited if still running), cancelled by a mismatched
    // foreground resolve so it never competes with a real play.
    // (v2.5.8 audit) The TTL runs from COMPLETION, not creation:
    // a mirror warm that legitimately takes ~120 s used to leave
    // only ~30 s of usable slot (or none) for the Play tap.
    // completedAtMs is 0 while the warm is still running.
    private data class LinkPrefetchSlot(
        val key: String,
        val providerName: String,
        val repoId: String,
        val url: String,
        val ep: String,
        val createdAtMs: Long,
        val completedAtMs: java.util.concurrent.atomic.AtomicLong,
        val deferred: kotlinx.coroutines.Deferred<Pair<ResolvedLinks?, String?>>,
    ) {
        /** Slot age for TTL/staleness: from completion once the
         * warm has finished, else from creation (still running). */
        fun ageMs(nowMs: Long): Long {
            val done = completedAtMs.get()
            return nowMs - if (done > 0L) done else createdAtMs
        }
        fun isFresh(nowMs: Long): Boolean =
            completedAtMs.get() == 0L || ageMs(nowMs) < 150_000L
    }
    @Volatile private var linkPrefetchSlot: LinkPrefetchSlot? = null
    // (v2.4.3) The warm work tracked independently of the slot:
    // an earlier foreground resolve or player stop can null the
    // slot while the blocking plugin loadLinks keeps running,
    // and the next play then raced it with no handle to join
    // (owner Netflix log 2026-12-18 13:28 — mismatch vs
    // slot-null could not be told apart, both were silent).
    @Volatile private var warmDeferred:
        kotlinx.coroutines.Deferred<Pair<ResolvedLinks?, String?>>? = null
    @Volatile private var warmProviderName: String = ""
    @Volatile private var warmRepoId: String = ""
    // Newest queued warm while one is active: switching title
    // used to drop the new title's warm entirely ("already
    // warming — skipping"), so its Play paid the cold probe.
    // Only the newest queued request survives; it starts when
    // the active warm settles, unless cancelled on exit.
    @Volatile private var queuedWarmParams: JSONObject? = null
    private val warmQueueLock = Any()

    /** Repo identity match: both present must be equal; a
     * blank side is the legacy caller that cannot prove repo
     * identity and keeps the old name+data matching. */
    private fun repoIdentityMatches(a: String, b: String): Boolean =
        a.isBlank() || b.isBlank() || a == b

    private fun linkPrefetchKey(params: JSONObject): String? {
        val data = params.str("episodeData", "").ifBlank { params.str("data", "") }
        if (data.isBlank()) return null
        // Repo identity rides the key when present: the same
        // provider name + same data string from two repos are
        // two different play targets, and the old repo-less key
        // let one repo's warm slot be consumed by the other.
        // Blank repoId stays blank in the key (legacy caller);
        // matching treats blank as unproven, never as equal
        // proof (see repoIdentityMatches).
        return "${params.str("repoId", "")}|" +
            "${params.str("providerName", "")}|" +
            "${params.str("ep", "")}|${sha256Hex16(data)}"
    }
    private var lastPlayRequestId: String? = null
    private var lastPlayResult: JSONObject? = null
    // (v1.0.14 P4 rank 4) Play dedup is BOUNDED: a params hash (the same
    // id with different params is a different play), a 60 s TTL, and
    // ONE-USE — the cached reply is consumed once, then cleared, so a
    // third identical delivery replays for real. The old cache lived
    // forever and ignored the params.
    private var lastPlayParamsHash: Int = 0
    private var lastPlayAtMs: Long = 0L
    // (v1.0.14 P4 rank 4) Bounded generic dedup for idempotent READS
    // only (homeFeed/search/details/repos/library/progressAll/downloads):
    // 64 entries, 60 s TTL, keyed (method, requestId, params hash).
    // NEVER dedup writes — a retried repoAdd/providerSetOn/settingsSet
    // must run again. Only ok replies are cached.
    private val readDedup = LinkedHashMap<String, Pair<Long, JSONObject>>()
    private val readDedupMethods = setOf("homeFeed", "homeFeedSection", "homeFeedSections", "search", "details", "repos", "library", "progressAll", "downloads")

    // (audit W7-6 / P2 #46a) Read-reply dedup, cleared on page reload:
    // the JS _seq restarts at 0 when the page reloads while this cache
    // persists 60 s, so a post-reload call could be served the
    // pre-reload reply. MainActivity.onPageStarted calls
    // clearReadDedup() for every new page load; the cache itself is
    // unchanged otherwise (in-page it is already near-dead: JS ids
    // are unique per call).
    fun clearReadDedup() {
        synchronized(readDedup) { readDedup.clear() }
        EngineLogger.log("bridge", "readDedup cleared on page load")
    }

    // (v1.0.20 P21-B3/B4) Playback-start timing: playInternal records
    // the request start + link-resolve duration; noteFirstFrame() (called
    // from MainActivity when the player fires playerFirstFrame) logs
    // request -> first frame with the resolve split. Logging only — no
    // behaviour change to playback.
    private var lastPlayT0Ms: Long = 0L
    private var lastPlayResolveMs: Long = -1L
    private var lastPlaySession: String = ""
    private var lastPlayTitle: String = ""
    private var firstFrameLoggedForSession: String = ""
    private var mem30sToken: Int = 0

    /** (v1.0.20 P21-B4) One PSS memory sample: PSS + device available
     * memory, epoch-ms timestamped via logPerf. Best-effort; never throws. */
    private fun logMemSample(activityLabel: String) {
        try {
            val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val pssKb = try {
                val infos = am?.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))
                infos?.firstOrNull()?.totalPss ?: -1
            } catch (e: Exception) {
                -1
            }
            @Suppress("DEPRECATION")
            val runtimeMb = Runtime.getRuntime().totalMemory() / (1024 * 1024)
            EngineLogger.logPerf(
                "perf",
                "mem pssMb=${if (pssKb >= 0) pssKb / 1024 else -1} availMb=${memInfo.availMem / (1024 * 1024)} runtimeMb=$runtimeMb activity=$activityLabel",
            )
        } catch (e: Exception) {
            // Memory sampling is best-effort; never break playback/feed.
        }
    }

    /**
     * (v1.0.20 P21-B3) Called by MainActivity when either engine fires
     * playerFirstFrame. Logs request -> first frame for the current play
     * session (once per session), plus a memory sample at first frame
     * and one more 30 s into playback. The first-frame callback proves
     * decoding, not display (v1.0.9) — the ms is request-to-decode time.
     */
    fun noteFirstFrame() {
        // (v2.1.50 click/seek error) A rendered frame proves the
        // session is alive: clear the dead-session latch BEFORE the
        // once-per-session log guard, so a recovery/rebuild that
        // starts playing again can never leave seek/toggle/rate
        // clicks refused with a false "Playback error".
        playbackFailed = false
        lastPlaybackErrorClass = null
        val session = lastPlaySession
        if (session.isEmpty() || session == firstFrameLoggedForSession) return
        firstFrameLoggedForSession = session
        val ms = if (lastPlayT0Ms > 0) System.currentTimeMillis() - lastPlayT0Ms else -1
        EngineLogger.logPerf(
            "perf",
            // (v2.1.29 E-44) No title in logs.
            "player firstFrame session=$session ms=$ms engine=exoplayer resolveMs=$lastPlayResolveMs",
        )
        logMemSample("player")
        val token = ++mem30sToken
        Handler(Looper.getMainLooper()).postDelayed({
            if (token == mem30sToken) logMemSample("player+30s")
        }, 30_000)
    }

    /** (v1.0.20 P21-B4) JS calls this once, when the first feed paints:
     * cold start = onCreate anchor -> first paint. Returns the ms so JS
     * can also log it to the console (which reaches device logcat). */
    private fun perfFirstPaint(): JSONObject {
        val t0 = EngineLogger.coldStartT0Ms
        val ms = if (t0 > 0) SystemClock.elapsedRealtime() - t0 else -1
        EngineLogger.logPerf("perf", "coldStart ms=$ms")
        return ok(JSONObject().put("ms", ms))
    }


    /** (v1.0.12 §8) Current diagnostics session id. */
    fun currentSession(): Int = playSessionCounter

    init {
        // (v1.0.5 B2) ZaynPlayer offers every ExoPlayer error here first.
        // Start a retry when this session has a next ranked link and an
        // attempt left (v2.1.12: one attempt per ranked server, floor 2);
        // otherwise return false and the player fires the usual
        // playerError toast.
        // (v1.0.6 R1) A single-link session has no next link, so the old
        // gate could NEVER retry it (V1.0.5 log: ranked.size==1, "no retry
        // left (attempts=1)"). When the list is exhausted but attempts
        // remain, re-resolve links for a NEW ranked list instead — a retry
        // of the same URL after a transient transport drop is worth it too.
        player.onPlaybackError = errorHook@{ error, stallIntent ->
            // (v2.1.50 click/seek error) A new error being handled
            // means the session was alive (or a rebuild/recovery
            // re-prepared it): the dead-session latch from an
            // earlier final failure must not refuse the user's
            // next seek/toggle/rate click with a manufactured
            // "Playback error" over recovering/playing video.
            // Every final-failure branch below re-latches it.
            playbackFailed = false
            val ap = activePlay
            // (v1.0.13 P4-B, P6-B) Classify the failure once; the class drives
            // both the log line below and the recovery route after it.
            // MANIFEST_MALFORMED -> next link, else fail (P2);
            // MANIFEST_AUTH -> fresh re-resolve once, never the same URL;
            // DECODE_ERROR / UNSUPPORTED_FORMAT -> next ranked link;
            // SOURCE_NOT_FOUND / LINK_EXPIRED -> fresh re-resolve once;
            // DRM_ERROR -> fail fast, no blind retry; OTHER (UNKNOWN)
            // -> the generic next-link / fresh-resolve retry below
            // (v2.1.12: any failure tries the next server);
            // MANIFEST_HTTP / NETWORK / NETWORK_TIMEOUT /
            // PLAYBACK_INTERRUPTED / STALLED -> existing retry below.
            // (v1.0.14 G8) Retries resume from HERE, not from the
            // original resume point: capture the current position (cached
            // fields only — never touch the player off the main thread)
            // and clamp it: within 30 s of the end restarts at 0, same
            // rule as the play-time safeStartSec guard.
            // (v2.1.41 seek-error regression) First error after a
            // user seek: new incident at the seek TARGET, with a
            // fresh bounded budget. Before, replenishment required
            // 30 s of progress past the last incident, so a seek at
            // e.g. 0:12 (or backwards) after start-up retries were
            // spent failed straight to the overlay, and recovery
            // resumed at the stale pre-seek position.
            // (v2.5.9 unbounded-recovery audit) consume returns
            // non-null ONLY for an explicit user seek during
            // playback. Engine-driven prepares (initial resume,
            // retry links, same-source recovery) arm position
            // memory only and can no longer replenish attempts /
            // deadline / triedUrls — that re-arm on every retry
            // cycled mirrors forever behind the opening screen.
            val seekTargetMs = player.consumeSeekAwaitingPlaybackMs()
            if (seekTargetMs != null) {
                if (ap != null) {
                    ap.attempts = 1
                    ap.authReresolved = false
                    ap.sourceReresolved = false
                    ap.decodeReresolved = false
                    ap.rateReresolved = false
                    ap.freshReresolveSpent = false
                ap.malformedVariantSpent = false
                ap.mirrorRescueSpent = false
                ap.mirrorApiBaseInvalidated = false
                ap.mirrorProbeCache.clear()
                ap.mirrorRemovedHosts.clear()
                    ap.attemptCap = maxOf(ap.ranked.size, 4)
                    ap.sameSourceRetries = 0
                    ap.lastIncidentPosSec = -1
                    ap.recoveryDeadlineAtMs =
                        System.currentTimeMillis() + 150_000L
                    val currentId = ap.ranked.getOrNull(ap.index)?.link?.let { triedIdentity(it) }
                    ap.triedUrls.retainAll(setOfNotNull(currentId))
                } else {
                    noSessionSameSourceRetries = 0
                    noSessionLastIncidentPosSec = -1
                }
                EngineLogger.log("player", "recovery budget replenished after user seek targetMs=$seekTargetMs session=${ap?.session ?: 0}")
            }
            if (ap != null) {
                val posMs = seekTargetMs ?: player.positionMs()
                val durMs = player.durationMs()
                val posSec = (posMs / 1000).toInt()
                // (v2.1.64 seek-restart) Near-end restart only when
                // the position is INSIDE the known duration's last
                // 30 s. A position past the duration means the
                // duration is stale/unknown for this link — zeroing
                // there restarted the video from the beginning
                // after a seek error.
                ap.safeStartSec = if (durMs > 0 && posSec >= durMs / 1000 - 30 && posSec <= durMs / 1000) 0 else posSec
                EngineLogger.log("player", "retry resume position posSec=${ap.safeStartSec} session=${ap.session}")
            }
            val errorClass = player.classifyPlaybackError(error)
            // (v2.1.45 MovieBoxIN 429) HTTP 429 is rate limiting, not
            // a transient segment failure: same-source retries and
            // same-host quality hops only burn more quota (log:
            // probe ok, play 429, two same-source 429s, then every
            // quality 429). Route it separately below.
            var httpStatus: Int? = null
            var causeChain: Throwable? = error.cause
            var causeDepth = 0
            while (causeChain != null && causeDepth < 10) {
                if (causeChain is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                    httpStatus = causeChain.responseCode
                    break
                }
                causeChain = causeChain.cause
                causeDepth++
            }
            val rateLimited = httpStatus == 429
            lastPlaybackErrorClass = if (rateLimited) "RATE_LIMITED" else errorClass.name
            // (v2.1.29 seek-error) A failure after sustained successful
            // playback is a NEW incident, not a continuation of the
            // start-up link hunt: the attempt budget used to be
            // session-lifetime, so a transient segment failure on a
            // seek long after the initial retries were spent went
            // straight to the dead-session overlay. Real progress
            // (>=30 s past the last incident) replenishes the budget.
            val incidentPosSec = ((seekTargetMs ?: player.positionMs()) / 1000).toInt()
            // (v2.6.1) Cap progress replenishments at 3 per play
            // session: past that, the spent budget/deadline stand
            // and recovery fails honestly instead of cycling
            // 31 s-stall mirrors forever.
            if (ap != null && ap.lastIncidentPosSec >= 0 &&
                incidentPosSec >= ap.lastIncidentPosSec + 30 &&
                ap.progressReplenishments < 3
            ) {
                ap.progressReplenishments++
                ap.attempts = 1
                ap.authReresolved = false
                ap.sourceReresolved = false
                ap.decodeReresolved = false
                ap.rateReresolved = false
                ap.freshReresolveSpent = false
                ap.malformedVariantSpent = false
                ap.mirrorRescueSpent = false
                ap.mirrorApiBaseInvalidated = false
                ap.mirrorProbeCache.clear()
                ap.mirrorRemovedHosts.clear()
                ap.attemptCap = maxOf(ap.ranked.size, 4)
                ap.sameSourceRetries = 0
                ap.recoveryDeadlineAtMs =
                    System.currentTimeMillis() + 150_000L
                val currentId = ap.ranked.getOrNull(ap.index)?.link?.let { triedIdentity(it) }
                ap.triedUrls.retainAll(setOfNotNull(currentId))
                EngineLogger.log("player", "recovery budget replenished after progress posSec=$incidentPosSec replenishments=${ap.progressReplenishments}/3 session=${ap.session}")
            }
            if (ap == null && noSessionLastIncidentPosSec >= 0 &&
                incidentPosSec >= noSessionLastIncidentPosSec + 30
            ) {
                noSessionSameSourceRetries = 0
            }
            // (v2.1.29 seek-error) Transient classes first recover on
            // the SAME source at the same position (bounded, with a
            // short backoff): seeking into an unbuffered position can
            // fail one segment fetch while the server itself is fine,
            // and switching servers for that loses the chosen
            // server/resolution and often the session. Only when
            // same-source recovery is exhausted does the routing
            // below move to the next server / fresh re-resolve. The
            // failed URL is deliberately NOT recorded yet — recording
            // it here poisoned the fresh re-resolve and the manual
            // Retry for 10 minutes.
            // (v2.1.84) STALLED is deliberately NOT same-source: the
            // watchdog already waited with no progress on this
            // link (dead server, or a decoder that cannot advance
            // this encode), so re-preparing the same link twice
            // only repeats the stall. It routes to the next ranked
            // link / fresh resolve below instead. (v2.5.8 audit)
            // That intent was lost in practice: the synthetic
            // stall timeout classifies NETWORK_TIMEOUT, so
            // mid-play stalls earned up to 2 same-source
            // re-prepares and audio-no-video's skipSameSource was
            // negated. The player now passes stallIntent
            // explicitly; stall recovery's same-source limit is 0
            // below. Genuine transient network errors
            // (stallIntent=false) keep their existing behaviour.
            val transientClass = !rateLimited && (errorClass == ZaynPlayer.PlaybackErrorClass.NETWORK ||
                errorClass == ZaynPlayer.PlaybackErrorClass.NETWORK_TIMEOUT ||
                errorClass == ZaynPlayer.PlaybackErrorClass.MANIFEST_HTTP ||
                errorClass == ZaynPlayer.PlaybackErrorClass.PLAYBACK_INTERRUPTED ||
                errorClass == ZaynPlayer.PlaybackErrorClass.OTHER)
            val sameSourceSpent = if (ap != null) ap.sameSourceRetries else noSessionSameSourceRetries
            // (v2.1.87 playback audit) No 90 s burn per mirror: a
            // pre-first-frame timeout means this mirror is dead or
            // unreachable — go straight to the next mirror instead
            // of re-preparing the same link twice. Other pre-frame
            // transients get ONE same-source try; mid-playback
            // transients keep two (the server proved itself).
            val sameSourceLimit = when {
                // (v2.5.8 audit) Watchdog stall / audio-no-video /
                // first-frame deadline: straight to next link.
                stallIntent -> 0
                incidentPosSec <= 0 &&
                    errorClass ==
                    ZaynPlayer.PlaybackErrorClass.NETWORK_TIMEOUT -> 0
                // (v2.4.6 SonyLIV 502 log 2026-12-18 14:03) The
                // probe already got HTTP 502 on this manifest and
                // the player then got 502 four times before the
                // error surfaced; a same-source re-prepare only
                // repeated the identical 502 round and delayed
                // the fresh re-resolve. Pre-first-frame 5xx on
                // the manifest goes straight to recovery routing
                // (next link / fresh re-resolve). Mid-playback
                // transients keep their same-source budget: that
                // server proved itself.
                incidentPosSec <= 0 &&
                    errorClass ==
                    ZaynPlayer.PlaybackErrorClass.MANIFEST_HTTP &&
                    (httpStatus ?: 0) >= 500 -> 0
                incidentPosSec <= 0 -> 1
                else -> 2
            }
            // (v2.6.1) Same-source recovery respects the overall
            // recovery deadline: it used to run before the
            // deadline branch, so an expired session kept
            // re-preparing past its bound. Past deadline it falls
            // through to the honest deadline failure below.
            if (transientClass && sameSourceSpent < sameSourceLimit && player.currentLink() != null &&
                (ap == null || System.currentTimeMillis() <= ap.recoveryDeadlineAtMs)
            ) {
                val attemptNo = sameSourceSpent + 1
                if (ap != null) {
                    ap.sameSourceRetries = attemptNo
                    ap.lastIncidentPosSec = incidentPosSec
                } else {
                    noSessionSameSourceRetries = attemptNo
                    noSessionLastIncidentPosSec = incidentPosSec
                }
                val recoverPosMs = if (seekTargetMs != null) {
                    seekTargetMs
                } else if (ap != null && ap.safeStartSec > 0) {
                    ap.safeStartSec * 1000L
                } else {
                    val dur = player.durationMs()
                    val pos = player.positionMs()
                    if (dur > 1000 && pos >= dur - 1000) dur - 1000 else pos
                }
                val recoverPlay = player.playWhenReadyAtError()
                EngineLogger.log("player", "recovery errorClass=$errorClass action=same-source attempt=$attemptNo posSec=$incidentPosSec session=${ap?.session ?: 0}")
                val launch: suspend () -> Unit = {
                    delay(700L * attemptNo)
                    if (ap == null || activePlay === ap) {
                        if (player.recoverCurrent(recoverPosMs, recoverPlay)) {
                            ap?.retryStartedMedia = true
                        } else {
                            // Nothing loaded any more: end honestly
                            // instead of leaving a silent dead player.
                            if (ap != null) {
                                if (activePlay === ap) failPlaySession(ap, "same-source recovery found no loaded media")
                            } else {
                                playbackFailed = true
                                onEvent(
                                    "playerError",
                                    JSONObject()
                                        .put("code", "playback_error")
                                        .put("message", "Video could not be played")
                                        .put("errorClass", errorClass.name)
                                        .put("retryable", true),
                                )
                            }
                        }
                    }
                }
                if (ap != null) launchRetryOrFail(ap, stallIntent, launch) else bridgeScope.launch { launch() }
                return@errorHook true
            }
            if (ap != null) ap.lastIncidentPosSec = incidentPosSec
            else noSessionLastIncidentPosSec = incidentPosSec
            // (v1.0.13 P2-B) Log the failure in full: message + cause chain +
            // failing URI, token-redacted — the V1.0.12 log recorded only the
            // errorCodeName, which cannot distinguish top-level-malformed
            // from child-playlist-failed from error-page-body
            // (INVESTIGATION-4 §3.5). (v1.0.13 P4-B) errorClass is
            // appended LAST so the P2 log shape stays an exact
            // substring (gate AJ asserts it).
            val failingUri = if (ap != null) ap.ranked.getOrNull(ap.index)?.link?.url else null
            // (v2.1.12) Remember the dead URL for this title, so a later
            // banner Retry (fresh auto-play) never re-picks it inside
            // the TTL.
            if (failingUri != null && ap != null) {
                try { recordFailedUrl(library.progressKey(ap.params.str("url", ""), ap.params.str("providerName", ""), ap.params.str("ep", "")), failingUri) } catch (e: Exception) {}
            }
            EngineLogger.log(
                "player",
                "playback error ${error.errorCodeName} message=${redactUrlForLog(error.message)} cause=${causeChainForLog(error)} uri=${redactUrlForLog(failingUri)} errorClass=$errorClass",
            )
            // (v2.6.1) Rate-limit routing also respects the
            // recovery deadline (it sat before the deadline
            // branch and could start a delayed fresh resolve
            // past the bound).
            if (rateLimited && ap != null &&
                System.currentTimeMillis() <= ap.recoveryDeadlineAtMs
            ) {
                val currentHost = try { java.net.URI(ap.ranked.getOrNull(ap.index)?.link?.url ?: "").host } catch (e: Exception) { null }
                val otherHost = (ap.index + 1 until ap.ranked.size).any { i ->
                    val h = try { java.net.URI(ap.ranked[i].link.url).host } catch (e: Exception) { null }
                    h != null && !h.equals(currentHost, ignoreCase = true) && triedIdentity(ap.ranked[i].link) !in ap.triedUrls
                }
                when {
                    otherHost && ap.attempts < maxPlayAttemptsFor(ap) -> {
                        EngineLogger.log("player", "recovery errorClass=RATE_LIMITED action=next-host attempts=${ap.attempts} session=${ap.session}")
                        launchRetryOrFail(ap, stallIntent) { retryNextLink(ap, skipHost = currentHost) }
                    }
                    !ap.rateReresolved -> {
                        ap.rateReresolved = true
                        EngineLogger.log("player", "recovery errorClass=RATE_LIMITED action=delayed-fresh-resolve attempts=${ap.attempts} session=${ap.session}")
                        launchRetryOrFail(ap, stallIntent) {
                            delay(10_000)
                            if (activePlay === ap) reresolveAndRetry(ap)
                        }
                    }
                    else -> {
                        if (activePlay === ap) activePlay = null
                        playbackFailed = true
                        EngineLogger.log("player", "recovery errorClass=RATE_LIMITED action=fail attempts=${ap.attempts} session=${ap.session}")
                        false
                    }
                }
            } else if (ap != null &&
                System.currentTimeMillis() > ap.recoveryDeadlineAtMs
            ) {
                // (v2.1.87) Overall recovery deadline spent: fail
                // honestly with Retry instead of another mirror /
                // re-resolve round the user has already waited out.
                if (activePlay === ap) activePlay = null
                playbackFailed = true
                EngineLogger.log("player", "recovery errorClass=$errorClass action=fail reason=deadline attempts=${ap.attempts} session=${ap.session}")
                false
            } else if (ap == null || ap.attempts >= maxPlayAttemptsFor(ap)) {
                // (v1.0.13 P6-B/C) Attempts exhausted: end the session here.
                // Before P6 only failPlaySession cleared activePlay, and this
                // path never took it — the dead session stayed armed and its
                // controls kept silently no-op'ing (INVESTIGATION-4 §7.3).
                // The playerError event is still fired by
                // ZaynPlayer.onPlayerError (false below), which latches the
                // JS banner; the engine latch below refuses further controls.
                if (ap != null && activePlay === ap) activePlay = null
                playbackFailed = true
                EngineLogger.log("player", "recovery errorClass=$errorClass action=fail attempts=${ap?.attempts ?: 0} session=${ap?.session ?: 0}")
                EngineLogger.log("player", "error ${error.errorCodeName} — no retry left (attempts=${ap?.attempts ?: 0} ranked.size=${ap?.ranked?.size ?: 0})")
                false
            } else if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED) {
                // (v1.0.13 P2-B, v1.0.23) MALFORMED: never re-resolve the same provider
                // for the same URL shape — the old loop re-probed and re-played
                // the same class of failure 3x with fresh tokens and no new
                // information (INVESTIGATION-4 §3.7). Spend the attempts on
                // DIFFERENT links instead: next ranked link if one exists,
                // else one fresh re-resolve (v2.1.13 — a new list may carry
                // different URLs). The per-server
                // attempt budget still caps it all.
                val malformedCandidate = ap.ranked.getOrNull(ap.index)
                if (ap.index + 1 < ap.ranked.size) {
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=next-link attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { retryNextLink(ap) }
                } else if (malformedCandidate != null &&
                    isMirrorRescueLink(ap, malformedCandidate.link)
                ) {
                    // (v2.10.0) Malformed child on a mirror link
                    // (all CNC inners, shape-triggered): child
                    // rescue ladder first — alternate hosts +
                    // hd=on + forceOkHttp validated replay —
                    // then base-change-only resolve or honest
                    // error. No same-mirror replay.
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=mirror-child-rescue attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) {
                        mirrorRescueOrFail(ap, ap.ranked, ap.index, malformedCandidate)
                    }
                } else if (!ap.malformedVariantSpent) {
                    // (v2.2.9 Hotstar log) MALFORMED on the ONLY
                    // link: a fresh re-resolve returned the same
                    // identity and dead-ended, and user Retry
                    // replayed the identical (possibly cached)
                    // request. First try validated variants of
                    // the link already in hand — cache-bypass,
                    // WebView cookies + UA, no child-token
                    // re-attach — replaying only a variant whose
                    // manifest fetch actually starts #EXTM3U.
                    ap.malformedVariantSpent = true
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=malformed-variant attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { malformedVariantRetry(ap) }
                } else {
                    // (v2.1.13) MALFORMED on the last link: a fresh re-resolve
                    // may still find a new list (different URLs), so spend
                    // the remaining budget on one instead of failing here.
                    // The attempt budget still caps it all, and
                    // reresolveAndRetry fails the session when nothing
                    // playable comes back.
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=fresh-resolve attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { reresolveAndRetry(ap) }
                }
            } else if (errorClass == ZaynPlayer.PlaybackErrorClass.MANIFEST_AUTH) {
                // (v1.0.13 P4-B) AUTH (401/403 — token/Referer rejected):
                // NEVER retry the same URL, and never spend the attempt on
                // another link from the same resolve batch (same minting
                // time, same rejection). Re-resolve fresh ONCE (new
                // tokens), then fall through to the next ranked link of the
                // fresh list (v2.1.13) instead of failing while ranked
                // links remain. The per-server budget still caps it
                // all: the re-resolve's play counts via playRetryLink,
                // and the top guard stops any further retry.
                // (v2.1.87 playback audit) 401/403 on one mirror is
                // usually that mirror's hotlink/token rule, not the
                // whole batch: try the next untried mirror FIRST
                // (seconds), and only re-resolve fresh (a full
                // loadLinks round) when no mirror is left.
                val hasUntriedMirror = ap.ranked.indices.any { i ->
                    i != ap.index &&
                        triedIdentity(ap.ranked[i].link) !in ap.triedUrls &&
                        !isUnsupportedDrm(ap.ranked[i].link)
                }
                if (hasUntriedMirror) {
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=next-link attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { retryNextLink(ap) }
                } else if (!ap.authReresolved) {
                    ap.authReresolved = true
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=fresh-resolve attempts=${ap.attempts} session=${ap.session}")
                    EngineLogger.log("player", "error ${error.errorCodeName} errorClass=$errorClass — auth rejected, re-resolving fresh once (attempts=${ap.attempts} session=${ap.session})")
                    launchRetryOrFail(ap, stallIntent) { reresolveAndRetry(ap) }
                } else {
                    // (v2.1.13) The fresh re-resolve failed the same way: do
                    // NOT banner while ranked links are still untried — fall
                    // through to the next ranked link with the remaining
                    // budget. The attempt budget still caps it all, and
                    // retryNextLink fails the session when no link is left.
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=next-link attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { retryNextLink(ap) }
                }
            } else if (errorClass == ZaynPlayer.PlaybackErrorClass.DECODE_ERROR ||
                errorClass == ZaynPlayer.PlaybackErrorClass.UNSUPPORTED_FORMAT
            ) {
                // (v1.0.13 P6-B, v1.0.23) DECODE_ERROR / UNSUPPORTED_FORMAT:
                // The retry is the NEXT ranked link
                // (a different encode may decode) — never the same link,
                // and never a re-resolve (a fresh token cannot fix a
                // decoder). Then fail. The per-server budget still caps it.
                if (ap.index + 1 < ap.ranked.size) {
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=next-link attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { retryNextLink(ap) }
                } else if (!ap.decodeReresolved) {
                    // (v2.1.38 playback-error audit) Last ranked link
                    // failed to decode: a fresh re-resolve may return a
                    // different encode or a server missing from the
                    // first batch — spend one resolve on it instead of
                    // failing while the attempt budget remains.
                    ap.decodeReresolved = true
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=fresh-resolve attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { reresolveAndRetry(ap) }
                } else {
                    if (activePlay === ap) activePlay = null
                    playbackFailed = true
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=fail attempts=${ap.attempts} session=${ap.session}")
                    EngineLogger.log("player", "error ${error.errorCodeName} — no retry left (DECODE: no next link, attempts=${ap.attempts} ranked.size=${ap.ranked.size})")
                    false
                }
            } else if (errorClass == ZaynPlayer.PlaybackErrorClass.SOURCE_NOT_FOUND &&
                ap.index + 1 < ap.ranked.size
            ) {
                // (v2.1.84 Movies4u) A 404 is one dead MIRROR, not a
                // dead title: HubCloud-family lists carry several
                // servers for the same file and the first is often
                // gone (PixelServer 404 live-checked 2026-12-18)
                // while FSL mirrors in the SAME list work. The old
                // route re-resolved fresh first, which returned the
                // same dead mirror and burned a full resolve before
                // trying a working server. Spend the attempt on the
                // next ranked mirror; fresh re-resolve stays for
                // LINK_EXPIRED and for a list with nothing left.
                EngineLogger.log("player", "recovery errorClass=$errorClass action=next-link attempts=${ap.attempts} session=${ap.session}")
                launchRetryOrFail(ap, stallIntent) { retryNextLink(ap) }
            } else if (errorClass == ZaynPlayer.PlaybackErrorClass.SOURCE_NOT_FOUND ||
                errorClass == ZaynPlayer.PlaybackErrorClass.LINK_EXPIRED
            ) {
                // (v1.0.13 P6-B) SOURCE_NOT_FOUND / LINK_EXPIRED: the URL
                // itself is dead (404 / 410 / expired auth) — NEVER replay
                // it as-is. Re-resolve fresh ONCE (a new URL, a new token),
                // then fall through to the next ranked link of the fresh
                // list (v2.1.13) instead of failing while links remain.
                val sourceCandidate = ap.ranked.getOrNull(ap.index)
                if (sourceCandidate != null &&
                    isMirrorRescueLink(ap, sourceCandidate.link)
                ) {
                    // (v2.10.0) All-children-dead mirror (master
                    // 200, every child 404, nf/pv/hs alike):
                    // re-resolving re-mints the same dead mirror
                    // deterministically, so ladder alternate
                    // hosts FIRST, then one base-change-only
                    // resolve, else honest error immediately.
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=mirror-child-rescue attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) {
                        mirrorRescueOrFail(ap, ap.ranked, ap.index, sourceCandidate)
                    }
                } else if (!ap.sourceReresolved) {
                    ap.sourceReresolved = true
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=fresh-resolve attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { reresolveAndRetry(ap) }
                } else if (ap.attempts < maxPlayAttemptsFor(ap) &&
                    ap.sourceReresolveCount < 2
                ) {
                    // Owner log 2026-12-20: single-link CNC mirror,
                    // fresh-token same-mirror link also 404 on every
                    // child variant, attempts 2/4 — recovery dead-
                    // ended on the one-resolve-per-incident rule
                    // with budget unspent and no alternate server
                    // ever tried. SOURCE_NOT_FOUND earns a second
                    // fresh resolve (child-validated in
                    // reresolveAndRetry, so a re-minted dead mirror
                    // is rejected before play, not after).
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=extra-fresh-resolve attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) {
                        reresolveAndRetry(ap, allowExtraSourceResolve = true)
                    }
                } else {
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=next-link attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { retryNextLink(ap) }
                }
            } else if (errorClass == ZaynPlayer.PlaybackErrorClass.DRM_ERROR) {
                // (v2.1.38 playback-error audit) DRM used to fail fast,
                // but a DIFFERENT server often serves the same title
                // without DRM: move to the next ranked link (retry
                // probing already skips DRM links), else one fresh
                // re-resolve. Only when nothing else exists does the
                // overlay show — with the DRM reason.
                if (ap.index + 1 < ap.ranked.size) {
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=next-link attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { retryNextLink(ap) }
                } else {
                    EngineLogger.log("player", "recovery errorClass=$errorClass action=fresh-resolve attempts=${ap.attempts} session=${ap.session}")
                    launchRetryOrFail(ap, stallIntent) { reresolveAndRetry(ap) }
                }
            } else if (ap.index + 1 < ap.ranked.size) {
                // (v1.0.13 P4-B / v2.1.12) MANIFEST_HTTP / NETWORK /
                // NETWORK_TIMEOUT / PLAYBACK_INTERRUPTED / STALLED — and,
                // since v2.1.12, OTHER (unclassified): the existing retry
                // — next ranked link, else a fresh re-resolve. DRM_ERROR
                // alone fails fast above.
                EngineLogger.log("player", "recovery errorClass=$errorClass action=next-link attempts=${ap.attempts} session=${ap.session}")
                launchRetryOrFail(ap, stallIntent) { retryNextLink(ap) }
            } else {
                EngineLogger.log("player", "recovery errorClass=$errorClass action=fresh-resolve attempts=${ap.attempts} session=${ap.session}")
                launchRetryOrFail(ap, stallIntent) { reresolveAndRetry(ap) }
            }
        }

    }

    // ExoPlayer is the only engine (v2.1.88: the libmpv fallback
    // was removed at the owner's order to keep the app small;
    // frozen/seek fixes live in ZaynPlayer's extractor, decoder
    // selection and recovery). playActive prepares and plays.
    /** (v2.1.29 E-29) One retry at a time per session; a throwing
     * retry fails the session honestly instead of dying silently.
     * (v2.5.9 dropped-retry audit) Returns false when a retry is
     * already in flight instead of silently dropping the call:
     * the error hook had already suppressed playerError, and a
     * dropped retry left silent infinite loading (watchdog
     * blind while playerError was set). A launched retry also
     * guarantees an outcome: if its block finishes while the
     * session is still active without starting media (early
     * return in a retry path), the session fails honestly
     * instead of stranding behind the opening screen. */
    private fun launchRetry(ap: ActivePlay, block: suspend () -> Unit): Boolean {
        if (!ap.retryInFlight.compareAndSet(false, true)) return false
        ap.retryStartedMedia = false
        player.setRecoveryInFlight(true)
        retryJob = bridgeScope.launch {
            var completed = false
            try {
                block()
                completed = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                EngineLogger.log("player", "retry threw ${t.javaClass.simpleName}")
                if (activePlay === ap) failPlaySession(ap, "retry failed: ${t.javaClass.simpleName}")
            } finally {
                ap.retryInFlight.set(false)
                // Do not clear a newer session's in-flight flag;
                // play()/stopPlayback() clear it on supersede.
                if (activePlay === ap || activePlay == null) {
                    player.setRecoveryInFlight(false)
                }
                if (completed && activePlay === ap && !ap.retryStartedMedia) {
                    failPlaySession(ap, "retry finished without starting media — failing honestly session=${ap.session}")
                }
            }
        }
        return true
    }

    /** (v2.5.9) Launch a recovery retry from the error hook, or
     *  fail honestly when one is already in flight. A duplicate
     *  watchdog stall while recovery is running is the one
     *  honest suppression: the in-flight retry owns the outcome
     *  (launchRetry guarantees play-or-fail), so killing the
     *  session would abort a live probe/re-resolve. A real
     *  player error that cannot launch must never be suppressed
     *  into silence — fail the session and surface the error. */
    private fun launchRetryOrFail(
        ap: ActivePlay,
        stallIntent: Boolean,
        block: suspend () -> Unit,
    ): Boolean {
        if (launchRetry(ap, block)) return true
        if (stallIntent) {
            EngineLogger.log("player", "retry already in flight — stall error suppressed, in-flight recovery owns session=${ap.session}")
            return true
        }
        EngineLogger.log("player", "retry already in flight — failing session honestly instead of suppressing error session=${ap.session}")
        if (activePlay === ap) {
            failPlaySession(ap, "retry could not launch — recovery already in flight session=${ap.session}")
        }
        // failPlaySession already fired playerError; suppress the
        // player's duplicate event.
        return true
    }

    private fun playActive(
        link: ZaynPlayer.PlayLink,
        startAtMs: Long,
        subtitleText: String?,
        subtitleLang: String?,
        subtitleUrl: String?,
        cacheSizeBytes: Long,
        bufferLevel: String = "normal",
        preferredAudioLang: String? = null,
        subtitleHeaders: Map<String, String> = emptyMap(),
    ) {
        // (v1.0.18 P17-02) Subtitle style from Settings, for the
        // ExoPlayer HTML overlay.
        val subtitleStyle = subtitleStyleJson()
        // (v1.0.28 E-F2) Start the off-main SimpleCache build now so
        // ensurePlayer can attach a warmed cache instead of building
        // one on the main thread (first play falls back to direct
        // upstream until the warm build lands — see ZaynPlayer).
        player.warmCache(cacheSizeBytes)
        // (v2.5.5, step 3) Software decoding mode is read here so
        // EVERY caller (normal play, retries, download playback)
        // gets the Settings choice; playActive's signature and its
        // callers are unchanged.
        player.play(link, startAtMs, subtitleText, subtitleLang, subtitleUrl, cacheSizeBytes, bufferLevel, preferredAudioLang, subtitleStyle, store.getSettingString("softwareDecoding", "auto"), subtitleHeaders)
    }

    private fun activeStateSnapshot(): JSONObject = player.stateSnapshot()

    /** (v1.0.22 B) The playing stream's REAL audio/subtitle tracks, from the player (ExoPlayer currentTracks). The JS pickers show only these (+ link audio / provider subtitles as fallback) — never a hardcoded list. */
    private fun playerTracks(): JSONObject = player.tracksSnapshot()

    // (v2.11.2) Provider subtitle headers ride the bridge: a
    // Referer/Cookie/UA-protected subtitle used to fail because
    // SubtitleFile.headers was dropped here. Filtered like link
    // headers (transport-breaking keys removed, bounded count
    // and value length); names/values are the provider's own.
    private fun subtitleHeadersOf(headers: Map<String, String>?): Map<String, String> {
        if (headers.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((k, v) in headers) {
            if (out.size >= 32) break
            val key = k.trim()
            if (key.isEmpty() || v.isBlank() || v.length > 8192) continue
            when (key.lowercase()) {
                "host", "content-length", "accept-encoding", "connection" -> continue
            }
            out[key] = v
        }
        return out
    }

    private fun subtitlesJson(subs: List<SubtitleFile>): JSONArray {
        val arr = JSONArray()
        for (sub in subs) {
            val row = JSONObject()
                .put("lang", sub.lang)
                .put("url", sub.url)
                .put("source", "provider")
            val headers = subtitleHeadersOf(sub.headers)
            if (headers.isNotEmpty()) {
                row.put("headers", JSONObject(headers as Map<*, *>))
            }
            arr.put(row)
        }
        return arr
    }

    /**
     * (v1.0.5 B2) Play one ranked link as a retry: count the attempt,
     * log it, remember the link that actually played, then play it.
     * Shared by retryNextLink (next link in the current list) and
     * reresolveAndRetry (first link of a freshly resolved list).
     */
    private suspend fun playRetryLink(
        ap: ActivePlay,
        ranked: List<RankedLink>,
        next: Int,
        candidate: RankedLink,
        headerOverrides: Map<String, String>? = null,
        bypassDiskCache: Boolean = false,
        disableTokenReattach: Boolean = false,
        forceOkHttp: Boolean = false,
        manifestRewrite: ZaynMirrorRescue.Transform? = null,
        rewriteExcludeUris: Set<String> = emptySet(),
        playUrlOverride: String? = null,
    ) {
        // (v2.1.54) Final identity recheck: probing/resolving above
        // can take minutes, during which the user may exit or start
        // a new play — never start this stale session's media then.
        if (activePlay !== ap) {
            EngineLogger.log("player", "retry abandoned — session superseded session=${ap.session}")
            return
        }
        val link = candidate.link
        ap.ranked = ranked
        ap.index = next
        ap.attempts++
        ap.triedUrls.add(triedIdentity(link))
        EngineLogger.log("player", "retry attempt ${ap.attempts}/${maxPlayAttemptsFor(ap)}: play ${link.source} ${qualityLabel(link.quality)} type=${link.type} url=${redactUrlForLog(link.url)}")
        // (v2.1.12) Tell the UI which server the retry is trying, so the
        // buffer / Server pill / Playing badge stop showing the dead
        // server's name.
        try {
            onEvent(
                "playerRetry",
                JSONObject()
                    .put("source", link.source)
                    .put("qualityLabel", qualityLabel(link.quality))
                    .put("attempt", ap.attempts)
                    .put("total", maxPlayAttemptsFor(ap))
                    .put("session", ap.session)
                    .put("title", ap.title),
            )
        } catch (e: Exception) {}
        if (ap.title.isNotBlank()) {
            putLastLink(
                ap.title,
                library.progressKey(
                    ap.params.str("url", ""),
                    ap.params.str("providerName", ""),
                    ap.params.str("ep", ""),
                ),
                next,
                link.url, link.source, link.quality,
            )
        }
        // (v1.0.12 §8) Retries keep the session id.
        player.diagSessionId = ap.session
        ap.retryStartedMedia = true
        playActive(
            ZaynPlayer.PlayLink(
                url = playUrlOverride ?: link.url,
                source = link.source,
                qualityLabel = qualityLabel(link.quality),
                audio = candidate.audio,
                referer = link.referer,
                headers = headerOverrides ?: ZaynHeaderManager.headersFor(link),
                type = effectiveLinkType(link),
                bypassDiskCache = bypassDiskCache,
                disableTokenReattach = disableTokenReattach,
                forceOkHttp = forceOkHttp,
                manifestRewrite = manifestRewrite,
                rewriteExcludeUris = rewriteExcludeUris,
                maxHeightCap = qualityValue(store.getSettingString("res", "1080p")),
                drm = drmInfoOf(link),
                videoInterceptor = try {
                    ap.api?.getVideoInterceptor(link)
                } catch (e: Exception) {
                    EngineLogger.log("player", "getVideoInterceptor failed ${e.javaClass.simpleName}")
                    null
                },
            ),
            ap.safeStartSec * 1000L,
            ap.subtitleText,
            ap.subtitleLang,
            ap.providerSubUrl,
            cacheSizeBytes(),
            bufferLevel(),
            preferredAudioLang(candidate.audio),
            ap.subtitleHeaders,
        )
    }

    /** Fire the withheld playerError event and end the session. */
    private fun failPlaySession(ap: ActivePlay, reason: String) {
        EngineLogger.log("player", reason)
        // (v2.1.29 E-29) Identity-checked: never clear a newer session.
        if (activePlay === ap) activePlay = null
        // (v1.0.13 P6-C) The session ended in failure — latch the
        // dead-session flag so further controls are refused until the
        // next play().
        playbackFailed = true
        onEvent(
            "playerError",
            JSONObject()
                .put("code", "playback_error")
                .put("message", "Video could not be played")
                .put("errorClass", lastPlaybackErrorClass ?: "OTHER")
                .put("retryable", true),
        )
    }

    /**
     * (v2.2.9 Hotstar log) MALFORMED on the only/last link:
     * diagnose + validated variants of the SAME link, inside
     * the recovery deadline, without another loadLinks (the
     * v2.2.7 single-shot mirror resolve stays). Each variant
     * fetches the manifest first (no-store); only a variant
     * whose body is a real playlist is replayed in the player
     * with that variant's headers/flags. If none validates,
     * fall through to the one fresh re-resolve as before.
     * The diagnosis log (status/content-type/body class) is
     * what distinguishes WAF page vs cookie demand vs child
     * token failure on the next phone log.
     */
    private suspend fun malformedVariantRetry(ap: ActivePlay) {
        if (activePlay !== ap) return
        val candidate = ap.ranked.getOrNull(ap.index)
        if (candidate == null) {
            reresolveAndRetry(ap)
            return
        }
        val link = candidate.link
        val baseHeaders = ZaynHeaderManager.headersFor(link)
        data class Variant(
            val name: String,
            val headers: Map<String, String>,
            val bypassDiskCache: Boolean,
            val disableTokenReattach: Boolean,
        )
        val malformedStartMs = System.currentTimeMillis()
        val probeBudget = java.util.concurrent.atomic.AtomicInteger(24)
        val variants = mutableListOf<Variant>()
        // CloudStream-exact identity first (provider headers
        // only); hd=on is a recovery variant, not the default.
        variants.add(Variant("cache-bypass", baseHeaders, true, false))
        if (ZaynHeaderManager.isMirrorSource(link.source) ||
            ZaynMirrorRescue.isMirrorShapeUrl(link.url)
        ) {
            variants.add(
                Variant(
                    "hd-cookie",
                    ZaynHeaderManager.withMirrorHdCookie(baseHeaders),
                    true, false,
                ),
            )
        }
        // WebView clearance cookies (plugin bypass / killer
        // solve) + WebView UA: cf_clearance is UA-bound, and
        // the player path never read CookieManager before.
        val host = try { java.net.URI(link.url).host } catch (e: Exception) { null }
        val cookieParts = mutableListOf<String>()
        CloudflareKiller.webViewCookiesFor(link.url)
            ?.takeIf { it.isNotBlank() }?.let { cookieParts.add(it) }
        if (host != null) {
            CloudflareKiller.savedCookies[host]
                ?.entries?.joinToString("; ") { "${it.key}=${it.value}" }
                ?.takeIf { it.isNotBlank() }?.let { cookieParts.add(it) }
        }
        val cookieHeader = cookieParts.distinct().joinToString("; ")
        if (cookieHeader.isNotBlank()) {
            val headers = LinkedHashMap(baseHeaders)
            val existing = headers.entries
                .firstOrNull { it.key.equals("cookie", ignoreCase = true) }?.value
            headers["Cookie"] =
                if (existing.isNullOrBlank()) cookieHeader
                else "$existing; $cookieHeader"
            if (cookieHeader.contains("cf_clearance")) {
                WebViewResolver.getWebViewUserAgent()?.let {
                    headers["User-Agent"] = it
                }
            }
            variants.add(Variant("webview-cookies", headers, true, false))
        }
        if (ZaynHeaderManager.isSignedUrl(link.url)) {
            variants.add(Variant("no-token-reattach", baseHeaders, true, true))
        }
        for (variant in variants) {
            if (activePlay !== ap) return
            if (System.currentTimeMillis() > ap.recoveryDeadlineAtMs) break
            val fetch = try {
                fetchManifestText(link, link.url, variant.headers, timeoutMs = 6_000L)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EngineLogger.log(
                    "player",
                    "malformed-variant ${variant.name} fetch failed ${e.javaClass.simpleName}: ${redactUrlForLog(e.message)} session=${ap.session}",
                )
                continue
            }
            val head = fetch.body.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            val isDash = effectiveLinkType(link) == ExtractorLinkType.DASH
            val valid = fetch.status == 200 && !fetch.tooLarge &&
                if (isDash) fetch.body.contains("<MPD") else head.startsWith("#EXTM3U")
            val bodyClass = if (valid) {
                "manifest"
            } else {
                ZaynMirrorRescue.classifyBody(fetch.body, fetch.tooLarge)
                    .name.lowercase()
            }
            val safeHead = redactUrlForLog(
                head.take(80).replace(Regex("[A-Za-z0-9_\\-]{24,}"), "<redacted>"),
            )
            EngineLogger.log(
                "player",
                "malformed-variant ${variant.name} status=${fetch.status} contentType=${fetch.contentType} server=${fetch.server} protocol=${fetch.protocol} cacheHit=${fetch.cacheHit} body=$bodyClass valid=$valid head=$safeHead session=${ap.session}",
            )
            if (bodyClass == "removed_file") {
                // Removed file: no header variant revives it.
                // Fast-fail to the fresh re-resolve instead of
                // probing every remaining variant.
                EngineLogger.log(
                    "player",
                    "malformed-variant removed-file fast fail session=${ap.session}",
                )
                break
            }
            if (valid) {
                // (v2.10.0) A valid master with dead/HTML
                // children is NOT validated (Star Wars shape:
                // Cronet child malformed, OkHttp probe valid).
                // Every variant child must answer 200 #EXTM3U
                // under this variant's headers before replay.
                var childrenValid = true
                if (!isDash) {
                    val (childVariants, _) =
                        ZaynMirrorRescue.childUris(fetch.body, link.url)
                    val droppedCookies =
                        ZaynHeaderManager.clearCookiesForHosts(
                            childVariants.map { hostOf(it) },
                            capturedBeforeMs = malformedStartMs,
                        )
                    if (droppedCookies > 0) {
                        EngineLogger.log(
                            "player",
                            "malformed-variant stale child cookies cleared count=$droppedCookies session=${ap.session}",
                        )
                    }
                    for (child in childVariants.take(8)) {
                        if (!probeRescueCandidate(
                                ap, link, child, variant.headers,
                                "malformed-" + variant.name, probeBudget,
                            ).valid
                        ) {
                            childrenValid = false
                            break
                        }
                    }
                }
                if (!childrenValid) {
                    EngineLogger.log(
                        "player",
                        "malformed-variant ${variant.name} children invalid — not replaying session=${ap.session}",
                    )
                    continue
                }
                // (v2.10.0) Replay probe-identical: OkHttp +
                // disk-cache bypass, never the Cronet singleton
                // that produced the malformed child.
                playRetryLink(
                    ap, ap.ranked, ap.index, candidate,
                    headerOverrides = variant.headers,
                    bypassDiskCache = true,
                    disableTokenReattach = variant.disableTokenReattach,
                    forceOkHttp = true,
                )
                return
            }
        }
        if (activePlay !== ap) return
        EngineLogger.log("player", "malformed-variant none validated — fresh re-resolve session=${ap.session}")
        reresolveAndRetry(ap)
    }

    /** (v2.10.0) Rescue trigger: mirror provider (class or
     * any CNC inner name — Netflix, Prime Video, Hotstar,
     * Disney, Marvel, Star Wars, Pixar share one loadLinks and
     * one dead-child shape) OR the link URL itself carries the
     * mirror CDN shape. Never a single inner's name. */
    private fun isMirrorRescueLink(ap: ActivePlay, link: ExtractorLink): Boolean =
        effectiveLinkType(link) == ExtractorLinkType.M3U8 &&
            (isMirror(ap.api, ap.params.str("providerName", "")) ||
                ZaynHeaderManager.isMirrorSource(link.source) ||
                ZaynMirrorRescue.isMirrorShapeUrl(link.url))

    private fun hostOf(url: String?): String =
        try { java.net.URI(url ?: "").host?.lowercase() ?: "-" } catch (e: Exception) { "-" }

    /** Shared CNC API-base host from the plugin's own prefs
     * (NetflixMirrorPrefs/newtv_api_base, the cache
     * isMirrorApiBaseCold reads). Host only, never logged whole. */
    private fun mirrorApiBaseHost(): String? =
        mirrorApiBaseValue()?.let {
            try { java.net.URI(it).host?.lowercase() } catch (e: Exception) { null }
        }

    private fun mirrorApiBaseValue(): String? = try {
        activity.applicationContext
            .getSharedPreferences("NetflixMirrorPrefs", Context.MODE_PRIVATE)
            .getString("newtv_api_base", null)
            ?.takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    /**
     * Clear the plugin's in-process API-base static. Prefs
     * removal alone cannot: the plugin caches the base in a
     * process static (24 h prefs + static), so the next
     * loadLinks re-minted the SAME dead base while the prefs
     * read back null and the base-change gate passed
     * vacuously — CloudStream, with its own working cached
     * base, played the same title. Only fields whose String
     * value is EXACTLY the old prefs base are cleared
     * (reachable from the API instance, plus a bounded dex
     * scan for mirror/netflix/hotstar classes), so no other
     * plugin state is touched. Returns fields cleared.
     */
    private fun clearPluginApiBaseStatic(
        api: MainAPI?,
        oldBase: String?,
    ): Int {
        if (api == null || oldBase.isNullOrBlank()) return 0
        var cleared = 0
        fun clearField(field: java.lang.reflect.Field, target: Any?) {
            try {
                if (field.type != String::class.java) return
                if (java.lang.reflect.Modifier.isFinal(field.modifiers)) return
                field.isAccessible = true
                if (field.get(target) == oldBase) {
                    field.set(target, null)
                    cleared++
                }
            } catch (e: Exception) {
                // Best-effort: one inaccessible field never
                // blocks the re-probe resolve.
            }
        }
        fun scanClass(cls: Class<*>, target: Any?) {
            var c: Class<*>? = cls
            while (true) {
                // Immutable snapshot: smart-casting the mutable
                // `c` inside the loop is a compile error (it is
                // reassigned below), so bind it once per pass.
                val cur: Class<*> = c ?: break
                if (cur == Any::class.java) break
                for (f in cur.declaredFields) {
                    val isStatic = java.lang.reflect.Modifier
                        .isStatic(f.modifiers)
                    if (isStatic || target != null) {
                        clearField(f, if (isStatic) null else target)
                    }
                }
                c = cur.superclass
            }
        }
        // Reachable objects from the API instance (companion,
        // helper objects), bounded depth + identity visited.
        try {
            val visited = java.util.Collections.newSetFromMap(
                java.util.IdentityHashMap<Any, Boolean>(),
            )
            val queue = ArrayDeque<Pair<Any, Int>>()
            queue.add(api to 0)
            while (queue.isNotEmpty()) {
                val (obj, depth) = queue.removeFirst()
                if (!visited.add(obj)) continue
                scanClass(obj.javaClass, obj)
                if (depth >= 2) continue
                var c: Class<*>? = obj.javaClass
                while (true) {
                    val cur: Class<*> = c ?: break
                    if (cur == Any::class.java) break
                    for (f in cur.declaredFields) {
                        try {
                            if (f.type.isPrimitive) continue
                            f.isAccessible = true
                            val v = f.get(
                                if (java.lang.reflect.Modifier
                                        .isStatic(f.modifiers)
                                ) null else obj,
                            ) ?: continue
                            val name = v.javaClass.name
                            if (name.startsWith("java.") ||
                                name.startsWith("android.") ||
                                name.startsWith("kotlin.") ||
                                name.startsWith("com.lagradost.")
                            ) continue
                            queue.add(v to depth + 1)
                        } catch (e: Exception) {
                        }
                    }
                    c = cur.superclass
                }
            }
        } catch (e: Exception) {
        }
        // Bounded dex scan: the base static may live in a
        // plugin object not reachable from the API instance.
        try {
            val loader = api.javaClass.classLoader
            val pathListField = loader?.javaClass?.superclass
                ?.getDeclaredField("pathList")
            pathListField?.isAccessible = true
            val pathList = pathListField?.get(loader)
            val elementsField = pathList?.javaClass
                ?.getDeclaredField("dexElements")
            elementsField?.isAccessible = true
            val elements = elementsField?.get(pathList) as? Array<*>
            var scanned = 0
            for (element in elements ?: emptyArray<Any>()) {
                val dexFileField = element?.javaClass
                    ?.getDeclaredField("dexFile") ?: continue
                dexFileField.isAccessible = true
                val dexFile = dexFileField.get(element)
                    as? dalvik.system.DexFile ?: continue
                val entries = dexFile.entries()
                while (entries.hasMoreElements() && scanned < 4000) {
                    val className = entries.nextElement()
                    scanned++
                    val lower = className.lowercase()
                    if (!lower.contains("mirror") &&
                        !lower.contains("netflix") &&
                        !lower.contains("hotstar")
                    ) continue
                    try {
                        val cls = Class.forName(className, false, loader)
                        scanClass(cls, null)
                    } catch (e: Throwable) {
                    }
                }
            }
        } catch (e: Exception) {
        }
        return cleared
    }

    /** Invalidate the shared API-base cache ONCE so the next
     * resolve re-probes for a base instead of deterministically
     * re-minting the same dead mirror: prefs AND the plugin
     * static (see clearPluginApiBaseStatic), plus a
     * system-DNS demotion for the dead base/master hosts so
     * the re-probe resolves like CloudStream's plugin
     * traffic, not through Automatic DoH. */
    private fun invalidateMirrorApiBase(
        ap: ActivePlay,
        candidate: RankedLink,
    ) {
        val oldBase = mirrorApiBaseValue()
        val oldBaseHost = mirrorApiBaseHost()
        try {
            activity.applicationContext
                .getSharedPreferences("NetflixMirrorPrefs", Context.MODE_PRIVATE)
                .edit()
                .remove("newtv_api_base")
                .remove("newtv_api_base_timestamp")
                .apply()
        } catch (e: Exception) {
            EngineLogger.log("player", "mirror api-base prefs invalidate failed ${e.javaClass.simpleName}")
        }
        val staticCleared = clearPluginApiBaseStatic(ap.api, oldBase)
        listOfNotNull(oldBaseHost, hostOf(candidate.link.url)
            .takeIf { it != "-" })
            .forEach { SmartDns.demoteHostToSystem(it) }
        EngineLogger.log(
            "player",
            "mirror api-base cache invalidated oldBaseHost=${oldBaseHost ?: "-"} staticCleared=$staticCleared dnsDemoted=system session=${ap.session}",
        )
    }

    /** Exact probe identity: URL + header fingerprint.
     * Header VALUES are hashed, never logged. */
    private fun mirrorProbeKey(
        url: String,
        headers: Map<String, String>,
    ): String {
        val headerFingerprint = headers.entries
            .sortedBy { it.key.lowercase() }
            .joinToString("&") { "${it.key.lowercase()}=${it.value}" }
        return url + "|" + sha256Hex16(headerFingerprint) +
            "|" + headerFingerprint.length
    }

    private fun mirrorPathKey(url: String): String =
        try {
            java.net.URI(url).path ?: url.substringBefore('?')
        } catch (e: Exception) {
            url.substringBefore('?')
        }

    /**
     * One child/manifest probe: 200 + real #EXTM3U body, with
     * body classification logged (playlist / removed_file /
     * html / json / empty / text — never the body). Exact
     * repeats (same URL + headers) are served from the
     * incident cache across validate/malformed/ladder/
     * cross-checks; [budget] caps NETWORK probes and covers
     * cross-checks too (a cap hit is invalid, so an unchecked
     * variant is excluded, never played). Transient HTTP /
     * transport verdicts are not cached.
     */
    private suspend fun probeRescueCandidate(
        ap: ActivePlay,
        link: ExtractorLink,
        url: String,
        headers: Map<String, String>,
        label: String,
        budget: java.util.concurrent.atomic.AtomicInteger,
    ): MirrorProbeResult {
        val key = mirrorProbeKey(url, headers)
        ap.mirrorProbeCache[key]?.let { hit ->
            EngineLogger.log(
                "player",
                "mirror-rescue candidate label=$label host=${hostOf(url)} status=${hit.status} body=${hit.bodyClass} valid=${hit.valid} cached=true session=${ap.session}",
            )
            return hit.copy(cached = true)
        }
        if (budget.getAndDecrement() <= 0) {
            EngineLogger.log(
                "player",
                "mirror-rescue candidate label=$label host=${hostOf(url)} status=probe-cap body=probe_cap valid=false session=${ap.session}",
            )
            return MirrorProbeResult(false, -1, "probe_cap")
        }
        val fetch = try {
            fetchManifestText(link, url, headers, timeoutMs = 5_000L)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log(
                "player",
                "mirror-rescue candidate label=$label host=${hostOf(url)} status=error body=transport ${e.javaClass.simpleName} session=${ap.session}",
            )
            return MirrorProbeResult(false, -1, "transport")
        }
        val bodyClass = ZaynMirrorRescue
            .classifyBody(fetch.body, fetch.tooLarge)
            .name.lowercase()
        val valid = fetch.status == 200 &&
            bodyClass == "playlist"
        val result = MirrorProbeResult(valid, fetch.status, bodyClass)
        val definitive = valid ||
            bodyClass == "removed_file" ||
            fetch.status == 404 || fetch.status == 410 ||
            (fetch.status == 200 && bodyClass != "too_large")
        if (definitive) ap.mirrorProbeCache[key] = result
        if (bodyClass == "removed_file") {
            val hosts = ap.mirrorRemovedHosts.getOrPut(
                mirrorPathKey(url),
            ) {
                java.util.Collections.newSetFromMap(
                    ConcurrentHashMap<String, Boolean>(),
                )
            }
            hosts.add(hostOf(url))
        }
        EngineLogger.log(
            "player",
            "mirror-rescue candidate label=$label host=${hostOf(url)} status=${fetch.status} body=$bodyClass valid=$valid cached=false session=${ap.session}",
        )
        return result
    }

    /**
     * (v2.10.0 CNC child rescue) The escape route the old
     * recovery never had. Master fetched ONCE (probe client,
     * player headers incl. hd=on), variants parsed, and per
     * variant the alternate-host candidate ladder
     * (ZaynMirrorRescue: original, embedded-host strip,
     * known-server map, nm-cdn<->freecdn swap, makhi1/makhi4
     * relay, combos, master-token re-attach, net52.cc referer)
     * is probed 200+#EXTM3U with same path+query+referer.
     * Nothing unvalidated plays. The winner plays forceOkHttp
     * (probe-identical transport) + bypassDiskCache, with the
     * manifest-rewriting DataSource applying the winning
     * transform to every variant/rendition/segment URI and
     * excluding variants proven dead under it — ABR preserved.
     * Returns true when a validated winner started playing.
     */
    private suspend fun mirrorChildRescue(
        ap: ActivePlay,
        ranked: List<RankedLink>,
        index: Int,
        candidate: RankedLink,
    ): Boolean {
        if (activePlay !== ap) return false
        val link = candidate.link
        if (!isMirrorRescueLink(ap, link)) return false
        ap.mirrorRescueSpent = true
        val rescueStartMs = System.currentTimeMillis()
        // One network-probe budget for the WHOLE rescue:
        // ladder + winner cross-checks + renditions. Exact
        // cache hits are free. The old cap counted ladder
        // probes only, so cross-checks repeated unbounded.
        val probeBudget = java.util.concurrent.atomic.AtomicInteger(48)
        // Provider headers only (CloudStream-exact); hd=on
        // is added per-transform in rescueHeaders.
        val baseHeaders = ZaynHeaderManager.headersFor(link)
        val master = try {
            fetchManifestText(link, link.url, baseHeaders, timeoutMs = 6_000L)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log(
                "player",
                "mirror-rescue master fetch failed ${e.javaClass.simpleName} host=${hostOf(link.url)} session=${ap.session}",
            )
            return false
        }
        val masterClass = ZaynMirrorRescue
            .classifyBody(master.body, master.tooLarge)
            .name.lowercase()
        EngineLogger.log(
            "player",
            "mirror-rescue master host=${hostOf(link.url)} status=${master.status} body=$masterClass playlist=${masterClass == "playlist"} source=${link.source} session=${ap.session}",
        )
        if (master.status != 200 || masterClass != "playlist") return false
        val (variants, renditions) = ZaynMirrorRescue.childUris(master.body, link.url)
        // Stale child-host cookies from the failed play must
        // not replay into rescue probes; cookies the fresh
        // master just set are preserved (captured-after).
        val droppedCookies = ZaynHeaderManager.clearCookiesForHosts(
            (variants + renditions).map { hostOf(it) } +
                hostOf(link.url),
            capturedBeforeMs = rescueStartMs,
        )
        if (droppedCookies > 0) {
            EngineLogger.log(
                "player",
                "mirror-rescue stale child cookies cleared count=$droppedCookies session=${ap.session}",
            )
        }
        fun removedFastFail(pathUrl: String): Boolean =
            (ap.mirrorRemovedHosts[mirrorPathKey(pathUrl)]?.size ?: 0) >= 3

        // Media playlist (no variants): ladder the master URL
        // itself and play the validated candidate directly.
        if (variants.isEmpty()) {
            for (cand in ZaynMirrorRescue.candidatesFor(link.url, link.url)) {
                if (activePlay !== ap) return false
                if (System.currentTimeMillis() > ap.recoveryDeadlineAtMs) break
                val headers = rescueHeaders(baseHeaders, cand.transform)
                val probe = probeRescueCandidate(
                    ap, link, cand.url, headers,
                    cand.transform.label, probeBudget,
                )
                if (probe.valid) {
                    EngineLogger.log(
                        "player",
                        "mirror-rescue winner label=${cand.transform.label} host=${hostOf(cand.url)} media-playlist session=${ap.session}",
                    )
                    // Play the validated candidate URL
                    // directly (quality label from the ranked
                    // link); the rewrite transform still maps
                    // absolute segment URIs in its body.
                    playRetryLink(
                        ap, ranked, index, candidate,
                        headerOverrides = headers,
                        bypassDiskCache = true,
                        forceOkHttp = true,
                        manifestRewrite = if (cand.transform.isIdentity) {
                            null
                        } else {
                            cand.transform
                        },
                        playUrlOverride = cand.url,
                    )
                    return true
                }
                if (removedFastFail(cand.url)) {
                    EngineLogger.log(
                        "player",
                        "mirror-rescue removed-file fast fail hosts=${ap.mirrorRemovedHosts[mirrorPathKey(cand.url)]?.size} session=${ap.session}",
                    )
                    return false
                }
            }
            return false
        }

        // Ladder per variant (first variants first; a transform
        // proven on any variant is then checked against every
        // other variant/rendition for the exclusion set).
        // Transform memo across variants: a transform whose
        // host answered REMOVED_FILE for one variant is the
        // same file on the same host for every variant —
        // never re-probe it per variant. Two 404s likewise
        // retire a transform. Exact repeats are cache hits.
        val removedTransforms = mutableSetOf<String>()
        val notFoundTransforms = mutableMapOf<String, Int>()
        for (variant in variants.take(4)) {
            for (cand in ZaynMirrorRescue.candidatesFor(variant, link.url)) {
                if (activePlay !== ap) return false
                if (System.currentTimeMillis() > ap.recoveryDeadlineAtMs) return false
                if (cand.transform.label in removedTransforms) continue
                if ((notFoundTransforms[cand.transform.label] ?: 0) >= 2) continue
                val headers = rescueHeaders(baseHeaders, cand.transform)
                val probe = probeRescueCandidate(
                    ap, link, cand.url, headers,
                    cand.transform.label, probeBudget,
                )
                if (!probe.valid) {
                    if (probe.bodyClass == "removed_file") {
                        removedTransforms.add(cand.transform.label)
                        if (removedFastFail(variant)) {
                            EngineLogger.log(
                                "player",
                                "mirror-rescue removed-file fast fail hosts=${ap.mirrorRemovedHosts[mirrorPathKey(variant)]?.size} session=${ap.session}",
                            )
                            return false
                        }
                    }
                    if (probe.status == 404 || probe.status == 410) {
                        val n = (notFoundTransforms[cand.transform.label] ?: 0) + 1
                        notFoundTransforms[cand.transform.label] = n
                    }
                    continue
                }
                // Winner transform: validate it across every
                // other variant + rendition; dead ones are
                // excluded from the rewritten master so ABR
                // can never pick them.
                val exclude = mutableSetOf<String>()
                var alive = 1
                for (other in variants) {
                    if (other == variant) continue
                    val otherUrl = ZaynMirrorRescue.apply(cand.transform, other, link.url)
                    if (probeRescueCandidate(
                            ap, link, otherUrl, headers,
                            cand.transform.label + ":variant", probeBudget,
                        ).valid
                    ) {
                        alive++
                    } else {
                        exclude.add(other)
                    }
                }
                for (rendition in renditions.take(8)) {
                    val rUrl = ZaynMirrorRescue.apply(cand.transform, rendition, link.url)
                    if (!probeRescueCandidate(
                            ap, link, rUrl, headers,
                            cand.transform.label + ":rendition", probeBudget,
                        ).valid
                    ) {
                        exclude.add(rendition)
                    }
                }
                if (alive == 0) continue
                EngineLogger.log(
                    "player",
                    "mirror-rescue winner label=${cand.transform.label} host=${hostOf(cand.url)} aliveVariants=$alive/${variants.size} excluded=${exclude.size} session=${ap.session}",
                )
                playRetryLink(
                    ap, ranked, index, candidate,
                    headerOverrides = headers,
                    bypassDiskCache = true,
                    forceOkHttp = true,
                    manifestRewrite = if (cand.transform.isIdentity && exclude.isEmpty()) {
                        null
                    } else {
                        cand.transform
                    },
                    rewriteExcludeUris = exclude,
                )
                return true
            }
        }
        EngineLogger.log("player", "mirror-rescue ladder exhausted — no validated candidate session=${ap.session}")
        return false
    }

    private fun rescueHeaders(
        base: Map<String, String>,
        transform: ZaynMirrorRescue.Transform,
    ): Map<String, String> {
        var out: Map<String, String> = if (transform.addHdCookie) {
            ZaynHeaderManager.withMirrorHdCookie(base)
        } else {
            base
        }
        val referer = transform.refererOverride ?: return out
        val mutable = LinkedHashMap(out)
        mutable.keys.removeAll { it.equals("referer", ignoreCase = true) }
        mutable["referer"] = referer
        out = mutable
        return out
    }

    /**
     * (v2.10.0) Ladder, then kill the loop: if no candidate
     * validated, ONE extra resolve only after invalidating the
     * shared API-base cache once, and that resolve may only
     * play if the base host actually changed (checked in
     * reresolveAndRetry). Otherwise honest Playback error
     * immediately — no second same-mirror replay, ever.
     */
    private suspend fun mirrorRescueOrFail(
        ap: ActivePlay,
        ranked: List<RankedLink>,
        index: Int,
        candidate: RankedLink,
    ) {
        if (!ap.mirrorRescueSpent &&
            mirrorChildRescue(ap, ranked, index, candidate)
        ) {
            return
        }
        if (activePlay !== ap) return
        if (!ap.mirrorApiBaseInvalidated &&
            ap.attempts < maxPlayAttemptsFor(ap)
        ) {
            ap.mirrorApiBaseInvalidated = true
            val oldBaseHost = mirrorApiBaseHost()
            invalidateMirrorApiBase(ap, candidate)
            EngineLogger.log(
                "player",
                "mirror-rescue failed — one base-change resolve oldBaseHost=${oldBaseHost ?: "-"} session=${ap.session}",
            )
            reresolveAndRetry(
                ap,
                allowExtraSourceResolve = true,
                requireMirrorBaseChange = true,
                mirrorBaseChangeFrom = oldBaseHost,
            )
            return
        }
        failPlaySession(
            ap,
            "mirror-rescue ladder failed and base-change resolve spent — failing honestly session=${ap.session}",
        )
    }

    /**
     * Recovery-only child-variant validation for a signed
     * mirror HLS link: fetch the master, then EVERY variant
     * playlist (up to 8). (v2.10.0) The old any-variant-alive
     * rule passed a master whose ABR could still pick a dead
     * variant, and an HTML 200 child failed open. Now: true =
     * every checked variant answers 200 #EXTM3U; false = any
     * variant proven dead (404/410, HTML, non-playlist 200 —
     * the caller runs the rescue ladder, which excludes dead
     * variants via rewrite); null = no verdict (transport /
     * master not a playlist / no variants). Every child host/
     * status is logged. Never called on first play, so no
     * signed token is spent pre-play (CloudStream parity:
     * master fetched once, by the player).
     */
    private suspend fun validateMirrorChildren(
        link: ExtractorLink,
        ap: ActivePlay? = null,
    ): Boolean? {
        if (effectiveLinkType(link) != ExtractorLinkType.M3U8) return null
        val validateStartMs = System.currentTimeMillis()
        // Provider headers only (CloudStream-exact identity);
        // hd=on is a rescue variant, not the validation base.
        val headers = ZaynHeaderManager.headersFor(link)
        val master = try {
            fetchManifestText(link, link.url, headers, timeoutMs = 6_000L)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        if (master.status == 404 || master.status == 410) return false
        val masterClass = ZaynMirrorRescue
            .classifyBody(master.body, master.tooLarge)
            .name.lowercase()
        EngineLogger.log(
            "player",
            "mirror-child master host=${hostOf(link.url)} status=${master.status} body=$masterClass",
        )
        if (masterClass == "removed_file") return false
        if (master.status != 200 || masterClass != "playlist") return null
        val (variants, _) = ZaynMirrorRescue.childUris(master.body, link.url)
        if (variants.isEmpty()) return null
        ZaynHeaderManager.clearCookiesForHosts(
            variants.map { hostOf(it) },
            capturedBeforeMs = validateStartMs,
        )
        var sawDead = false
        var sawInconclusive = false
        var removedVariants = 0
        // Exact probes share the incident cache with the
        // ladder/cross-checks when a session is in hand, so
        // validation never re-probes what rescue already did
        // (and vice versa). Budget caps network probes at 8.
        val probeBudget = java.util.concurrent.atomic.AtomicInteger(8)
        for (variant in variants.take(8)) {
            val probe = if (ap != null) {
                probeRescueCandidate(
                    ap, link, variant, headers,
                    "validate-child", probeBudget,
                )
            } else {
                val fetch = try {
                    fetchManifestText(link, variant, headers, timeoutMs = 6_000L)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    EngineLogger.log(
                        "player",
                        "mirror-child host=${hostOf(variant)} status=error body=transport ${e.javaClass.simpleName}",
                    )
                    sawInconclusive = true
                    continue
                }
                val cls = ZaynMirrorRescue
                    .classifyBody(fetch.body, fetch.tooLarge)
                    .name.lowercase()
                MirrorProbeResult(
                    fetch.status == 200 && cls == "playlist",
                    fetch.status, cls,
                )
            }
            EngineLogger.log(
                "player",
                "mirror-child host=${hostOf(variant)} status=${probe.status} body=${probe.bodyClass} alive=${probe.valid}",
            )
            when {
                probe.valid -> Unit
                probe.bodyClass == "removed_file" -> {
                    sawDead = true
                    removedVariants++
                    // Two variants removed = this mint's file
                    // is gone; checking the rest only repeats
                    // the same verdict per variant.
                    if (removedVariants >= 2) break
                }
                probe.status == 404 || probe.status == 410 ->
                    sawDead = true
                // HTML / non-playlist body: proven invalid,
                // never fail-open (v2.10.0 malformed-child fix).
                probe.status == 200 -> sawDead = true
                else -> sawInconclusive = true
            }
        }
        return when {
            sawDead -> false
            sawInconclusive -> null
            else -> true
        }
    }

    /**
     * (v1.0.6 R1) The ranked list is exhausted but attempts remain:
     * re-resolve links (fresh loadLinks via resolveLinks with the original
     * play params) to build a NEW ranked list and retry from it. The
     * re-resolve itself counts as the retry attempt (playRetryLink
     * increments ap.attempts), so the per-server cap still holds. If the
     * re-resolve yields nothing playable, the withheld playerError event
     * is finally fired.
     */
    private suspend fun reresolveAndRetry(
        ap: ActivePlay,
        allowExtraSourceResolve: Boolean = false,
        requireMirrorBaseChange: Boolean = false,
        mirrorBaseChangeFrom: String? = null,
    ) {
        // A newer play() replaces the session — a late error must not
        // restart an old title.
        if (activePlay !== ap) return
        // (v2.2.7) Exactly one fresh re-resolve per incident,
        // every class combined (see freshReresolveSpent). A
        // second request spends itself on untried links already
        // in hand, or fails honestly — never another loadLinks.
        if (ap.freshReresolveSpent && !allowExtraSourceResolve) {
            val hasUntried = ap.ranked.any {
                !isUnsupportedDrm(it.link) && triedIdentity(it.link) !in ap.triedUrls
            }
            if (hasUntried && ap.attempts < maxPlayAttemptsFor(ap)) {
                EngineLogger.log("player", "retry fresh re-resolve already spent — next untried link session=${ap.session}")
                retryNextLink(ap)
            } else {
                failPlaySession(ap, "retry fresh re-resolve already spent — no retry left session=${ap.session}")
            }
            return
        }
        ap.freshReresolveSpent = true
        ap.sourceReresolveCount++
        // (v2.8.9) The one fresh re-resolve gets its own full
        // window: the 150 s deadline runs from session start,
        // so a cold 120 s resolve + stalls left ~nothing for
        // the re-resolve and recovery died before minting.
        // freshReresolveSpent (above) bounds this to once.
        ap.recoveryDeadlineAtMs = maxOf(
            ap.recoveryDeadlineAtMs,
            System.currentTimeMillis() + 150_000L,
        )
        val remainingMs = ap.recoveryDeadlineAtMs - System.currentTimeMillis()
        if (remainingMs <= 0L) {
            failPlaySession(ap, "retry recovery deadline spent before re-resolve session=${ap.session}")
            return
        }
        EngineLogger.log("player", "retry re-resolving links (attempts=${ap.attempts} ranked.size=${ap.ranked.size} session=${ap.session})")
        // (v2.1.82 HDHub4U) Recovery re-resolve collects the FULL
        // mirror list (long grace): the first burst already failed,
        // so cancelling the extractor early again would only return
        // the same dead servers. Bounded by the resolve deadline.
        // (v2.2.7) Mirror recovery uses the same quiet-period
        // collection inside loadLinksEarly; an empty result is
        // final for this incident (the old empty-second-resolve
        // restarted the whole plugin flow again).
        val resolved = withTimeoutOrNull(remainingMs) {
            // Recovery never replays the warm slot: that mint
            // predates the failure (aged/concurrent), while
            // CloudStream mints fresh at play. The slot warm
            // is joined-and-discarded inside resolveLinks so
            // two loadLinks never race one provider.
            resolveLinks(
                ap.params, graceMs = 8_000L,
                bypassLinksCache = true, bypassWarmSlot = true,
            ).first
        }
        if (activePlay !== ap) return
        if (resolved == null || resolved.links.isEmpty()) {
            // Generic single-link recovery (all CNC inners and
            // any other provider): a transient empty fresh
            // resolve earns the same bounded second resolve as
            // a dead-child mint, never an unbounded loop.
            if (!requireMirrorBaseChange && !ap.mirrorRescueSpent &&
                ap.sourceReresolveCount < 2 &&
                ap.attempts < maxPlayAttemptsFor(ap)
            ) {
                EngineLogger.log("player", "retry re-resolve empty — extra fresh resolve session=${ap.session}")
                reresolveAndRetry(ap, allowExtraSourceResolve = true)
                return
            }
            failPlaySession(ap, "retry re-resolve found no links — no retry left (attempts=${ap.attempts} ranked.size=${ap.ranked.size} session=${ap.session})")
            return
        }
        val ranked = rankLinks(resolved.links, ap.params.str("providerName", ""), isMirror(ap.api, ap.params.str("providerName", "")))
        if (ranked.isEmpty()) {
            if (!requireMirrorBaseChange && !ap.mirrorRescueSpent &&
                ap.sourceReresolveCount < 2 &&
                ap.attempts < maxPlayAttemptsFor(ap)
            ) {
                EngineLogger.log("player", "retry re-resolve unplayable — extra fresh resolve session=${ap.session}")
                reresolveAndRetry(ap, allowExtraSourceResolve = true)
                return
            }
            failPlaySession(ap, "retry re-resolve found no playable links — no retry left (attempts=${ap.attempts} ranked.size=${ap.ranked.size} session=${ap.session})")
            return
        }
        if (requireMirrorBaseChange) {
            // The one extra resolve after ladder failure.
            // Only a VERIFIED base-host change (old and new
            // both known, different) earns a second ladder.
            // Null on either side used to pass vacuously and
            // replay the full ladder on the same mint (prefs
            // cleared, plugin static still holding the dead
            // base); same host is the same dead mirror. In
            // both cases the fresh link may still play if its
            // children validate alive below — but no second
            // ladder, no fresh-token replay, no extra resolve.
            val newBaseHost = mirrorApiBaseHost()
            val verifiedChange = mirrorBaseChangeFrom != null &&
                newBaseHost != null &&
                newBaseHost != mirrorBaseChangeFrom
            EngineLogger.log(
                "player",
                "mirror base-change check old=${mirrorBaseChangeFrom ?: "-"} new=${newBaseHost ?: "-"} verifiedChange=$verifiedChange session=${ap.session}",
            )
            if (verifiedChange) {
                ap.mirrorRescueSpent = false
            } else {
                EngineLogger.log(
                    "player",
                    "mirror api base unchanged after invalidation or unverifiable — no second ladder, child validation decides session=${ap.session}",
                )
            }
        }
        var next = 0
        var candidate: RankedLink? = null
        val mirrorRecovery = isMirror(resolved.api, ap.params.str("providerName", ""))
        val probeDeadlineMs = minOf(
            System.currentTimeMillis() + 20_000,
            ap.recoveryDeadlineAtMs,
        )
        // (v2.1.13) Skip already-tried URLs (a fresh resolve usually
        // returns the same URLs) and DRM links without spending a probe;
        // every untried link is probed — the old 3-probe cap left
        // playable links untried. The first playable untried link wins.
        while (next < ranked.size && System.currentTimeMillis() < probeDeadlineMs) {
            val c = ranked[next]
            if (isUnsupportedDrm(c.link)) {
                next++
                continue
            }
            if (triedIdentity(c.link) in ap.triedUrls) {
                next++
                continue
            }
            // (v2.2.7) Mirror: no manifest probe — play the top
            // untried ranked link directly (CloudStream parity).
            if (mirrorRecovery || isMirrorRescueLink(ap, c.link)) {
                // Signed mirror manifests are never probed on
                // first play (token-burn rule), so a master-200 /
                // child-404 dead mirror (owner log) was only
                // discovered by the player. In RECOVERY the link
                // already failed once: validate child variants
                // before replaying a re-minted copy of it.
                val childOk = validateMirrorChildren(c.link, ap)
                if (childOk == false) {
                    EngineLogger.log("player", "retry mirror child variants dead session=${ap.session}")
                    // (v2.10.0) Dead children on a fresh mint:
                    // ladder alternate hosts before skipping —
                    // skipping alone re-resolves the same dead
                    // mirror. Once per incident.
                    if (!ap.mirrorRescueSpent &&
                        mirrorChildRescue(ap, ranked, next, c)
                    ) {
                        return
                    }
                    ap.triedUrls.add(triedIdentity(c.link))
                    next++
                    continue
                }
                candidate = c
                break
            }
            if (probePlayable(c.link, ap.params.str("providerName", ""))) {
                candidate = c
                break
            }
            ap.triedUrls.add(triedIdentity(c.link))
            next++
        }
        if (candidate == null) {
            // (v2.1.64) Deadline fail-open, like initial play: slow
            // probe verdicts on dead same-host links must not abandon
            // untried links — play the first untried one and let
            // ExoPlayer + recovery judge it.
            val untried = ranked.withIndex().firstOrNull { (_, c) ->
                !isUnsupportedDrm(c.link) && triedIdentity(c.link) !in ap.triedUrls
            }
            if (untried != null) {
                next = untried.index
                candidate = untried.value
                EngineLogger.log("player", "retry probe deadline — fail-open on untried link session=${ap.session}")
            }
        }
        if (candidate == null) {
            // (v2.3.0) Fresh-token fallback: triedIdentity strips
            // the signed query, so a re-resolve that re-mints the
            // SAME mirror with a NEW token was skipped as
            // "already tried" — for a single-link mirror (the
            // owner Hotstar log) recovery was dead by
            // construction and Retry replayed the identical
            // failure. Allow the fresh link once when its full
            // URL differs from the failed one. This cannot loop:
            // freshReresolveSpent is already true, so the next
            // failure spends itself on untried links or fails.
            val failedUrl = ap.ranked.getOrNull(ap.index)?.link?.url
            val fresh = ranked.withIndex().firstOrNull { (_, c) ->
                !isUnsupportedDrm(c.link) && c.link.url != failedUrl
            }
            if (fresh != null && ap.attempts < maxPlayAttemptsFor(ap) &&
                // (v2.10.0) After the ladder failed, a fresh
                // token on the same dead mirror is never
                // replayed (same-dead-mint loop kill).
                !ap.mirrorRescueSpent
            ) {
                if (validateMirrorChildren(fresh.value.link, ap) == false) {
                    EngineLogger.log("player", "retry fresh-token mirror child variants dead session=${ap.session}")
                    if (mirrorChildRescue(ap, ranked, fresh.index, fresh.value)) {
                        return
                    }
                    if (!requireMirrorBaseChange &&
                        ap.sourceReresolveCount < 2
                    ) {
                        reresolveAndRetry(ap, allowExtraSourceResolve = true)
                        return
                    }
                } else {
                    next = fresh.index
                    candidate = fresh.value
                    EngineLogger.log("player", "retry fresh-token same-mirror link session=${ap.session}")
                }
            }
        }
        if (candidate == null) {
            // Same bounded extra resolve when every fresh
            // candidate was proven dead (child 404/410), was
            // the identical failed URL, or failed probing.
            // Provider-agnostic: no Netflix/CNC name condition.
            if (!requireMirrorBaseChange && !ap.mirrorRescueSpent &&
                ap.sourceReresolveCount < 2 &&
                ap.attempts < maxPlayAttemptsFor(ap)
            ) {
                EngineLogger.log("player", "retry candidates dead — extra fresh resolve session=${ap.session}")
                reresolveAndRetry(ap, allowExtraSourceResolve = true)
                return
            }
            failPlaySession(ap, "retry re-resolve found no playable link — no retry left (attempts=${ap.attempts} ranked.size=${ap.ranked.size} session=${ap.session})")
            return
        }
        playRetryLink(ap, ranked, next, candidate)
    }

    /**
     * (v1.0.5 B2) Advance the CURRENT session to the next ranked link
     * after an ExoPlayer error. Probing skips unplayable candidates
     * without spending a play attempt; DRM links are skipped too. When
     * no candidate is left, the withheld playerError event is finally
     * fired so the user sees the failure instead of silence.
     */
    private suspend fun retryNextLink(ap: ActivePlay, skipHost: String? = null) {
        // A newer play() replaces the session — a late error must not
        // restart an old title.
        if (activePlay !== ap) return
        var next = ap.index + 1
        var candidate: RankedLink? = null
        // (v2.1.87 playback audit) Walk EVERY untried mirror, not
        // only index+1..end: the probe race can pick index 2 while
        // 0/1 were merely unproven (never tried), and recovery
        // then skipped them forever. Order: after the failed
        // index first, then wrap to the head.
        val walkOrder = (ap.index + 1 until ap.ranked.size).toList() +
            (0..ap.index).toList()
        var walkPos = 0
        // (v2.1.54) Bounded recovery probing: unbounded sequential
        // manifest probes left minutes of buffering with no play.
        val probeDeadlineMs = System.currentTimeMillis() + 15_000
        while (walkPos < walkOrder.size && System.currentTimeMillis() < probeDeadlineMs) {
            next = walkOrder[walkPos]
            walkPos++
            val c = ap.ranked[next]
            if (isUnsupportedDrm(c.link)) continue
            if (triedIdentity(c.link) in ap.triedUrls) continue
            if (skipHost != null) {
                val h = try { java.net.URI(c.link.url).host } catch (e: Exception) { null }
                if (h.equals(skipHost, ignoreCase = true)) continue
            }
            if (!isMirror(ap.api, ap.params.str("providerName", "")) &&
                !probePlayable(c.link, ap.params.str("providerName", ""))
            ) {
                ap.triedUrls.add(triedIdentity(c.link))
                continue
            }
            candidate = c
            break
        }
        if (candidate == null && skipHost == null) {
            // (v2.1.64) Deadline fail-open (see reresolveAndRetry).
            val untried = walkOrder.firstOrNull { i ->
                val c = ap.ranked[i]
                !isUnsupportedDrm(c.link) && triedIdentity(c.link) !in ap.triedUrls
            }
            if (untried != null) {
                next = untried
                candidate = ap.ranked[untried]
                EngineLogger.log("player", "retry probe deadline — fail-open on untried link session=${ap.session}")
            }
        }
        if (candidate == null) {
            // (v2.1.38 playback-error audit) No untried link in THIS
            // list is not the end while attempts remain: auth/source
            // second failures land here with budget left, and a fresh
            // resolve (new tokens, maybe new servers) is exactly what
            // they need. reresolveAndRetry fails the session itself
            // when nothing playable comes back; every play it makes
            // increments attempts, so this cannot loop forever.
            if (ap.attempts < maxPlayAttemptsFor(ap)) {
                EngineLogger.log("player", "retry list exhausted — fresh re-resolve (attempts=${ap.attempts} session=${ap.session})")
                reresolveAndRetry(ap)
            } else {
                failPlaySession(ap, "retry exhausted — no playable link left in session ${ap.session}")
            }
            return
        }
        playRetryLink(ap, ap.ranked, next, candidate)
    }

    fun markReady() {
        engineReady = true
    }

    // ---- entry point (called from MainActivity's IO scope) ----

    // (v1.0.14 P4 rank 5) Bridge version: JS stamps _bv on every call
    // (H BRIDGE_VERSION); a mismatched version is rejected rather than
    // silently misread. Absent _bv is allowed (legacy/internal calls).
    private val bridgeVersion = 1

    // NOTE: no default value here — an overriding function may not specify
    // one; the default lives on HomeEngine.call (the interface).
    override suspend fun call(method: String, params: JSONObject, requestId: String?): JSONObject {
        if (params.has("_bv") && !params.isNull("_bv") && params.optInt("_bv", 1) != bridgeVersion) {
            EngineLogger.log("bridge", "$method bridge_version_mismatch js=${params.optInt("_bv", -1)} native=$bridgeVersion")
            return err("bridge_version_mismatch", "Bridge version mismatch — update the app")
        }
        // (v1.0.14 P4 rank 4) Bounded generic dedup for idempotent reads
        // (see field comment): same method + requestId + params within
        // 60 s returns the cached ok reply. Writes are never cached.
        val dedupKey = if (method in readDedupMethods && requestId != null) {
            // (v2.1.29 E-38) Full params in the key (32-bit hash collided).
            "$method|$requestId|${params}"
        } else null
        if (dedupKey != null) {
            synchronized(readDedup) {
                val cached = readDedup[dedupKey]
                if (cached != null && System.currentTimeMillis() - cached.first <= 60_000) {
                    EngineLogger.log("bridge", "$method dedup request=$requestId — returning cached reply")
                    return JSONObject(cached.second.toString())
                }
                if (cached != null) readDedup.remove(dedupKey)
            }
        }
        return try {
            when (method) {
                "engineStatus" -> ok(engineStatus())
                "repos" -> ok(repos())
                // (repo fix §3) Bound to the JS caps: a hung network stage
                // must fail honestly before the UI gives up (repoAdd 120 s,
                // repoRemove 60 s, providerSetOn 120 s). MainActivity maps
                // the TimeoutCancellationException to a "timeout" reply.
                // (v2.7.5 Providers lock) User-initiated provider
                // management is refused while locked. Synced
                // provider configuration arrives through the
                // account snapshot import, never this dispatch.
                "repoAdd" -> if (store.providersLocked()) {
                    err("providers_locked", "Providers are locked for this account")
                } else {
                    withTimeout(120_000) { repoAdd(params.str("input", "")) }
                }
                "repoRemove" -> if (store.providersLocked()) {
                    err("providers_locked", "Providers are locked for this account")
                } else {
                    withTimeout(60_000) { repoRemove(params.str("repoId", "")) }
                }
                // (repo-fix-3 A5) Bound to the longest JS cap
                // (firstRead 120 s; rebuild uses 30 s): a hung
                // manifest fetch now ENDS natively instead of
                // running past the JS timer with its late reply
                // dropped ("Engine timed out — try again" with no
                // native cancellation). Single-flight lives in
                // repoProviders itself.
                "repoProviders" -> withTimeout(120_000) { repoProviders(params.str("repoId", ""), params.optBoolean("force", false)) }
                "repoRefresh" -> withTimeout(180_000) { repoRefreshAll() }
                // (v2.1.25 Fix 2) Local-first provider list: ON
                // providers from the disk snapshot + live Room state,
                // no network. Home calls this first at cold start so
                // tabs paint without waiting on a manifest fetch; the
                // network repoProviders refresh follows in the
                // background. Pure local reads — no timeout needed.
                "providersLocal" -> ok(providersLocal(params.optBoolean("nsfw", false)))
                // (v2.1.28 Fix 1) Cache-first catalog row list for the
                // Providers screen: last-good snapshot rows joined with
                // live Room ON state, no network — the screen paints
                // instantly and the manifest refresh follows.
                "repoProvidersLocal" -> ok(repoProvidersLocal(params.str("repoId", "")))
                "providerSetOn" -> if (store.providersLocked()) {
                    err("providers_locked", "Providers are locked for this account")
                } else {
                    withTimeout(120_000) {
                        providerSetOn(
                            params.str("repoId", ""),
                            params.str("providerName", ""),
                            params.optBoolean("on", false),
                            // Single manual toggle = foreground;
                            // All-ON / repo-edit bulk = background.
                            foreground = params.optBoolean("foreground", false),
                        )
                    }
                }
                // (repo fix §2) Background load state: polled by the UI
                // (~500 ms) while a provider loads. providerLoadCancel
                // cancels the DOWNLOAD leg only, never the state write.
                "providerLoadState" -> ok(
                    providerLoadState(
                        params.str("repoId", ""),
                        params.str("providerName", ""),
                    )
                )
                "providerLoadCancel" -> ok(
                    providerLoadCancel(
                        params.str("repoId", ""),
                        params.str("providerName", ""),
                    )
                )
                // (v2.1.9) Owner provider control: does this provider have an
                // explicit on/off row yet? The first-sight rule flips a listed
                // provider ON only when it has NO row (never toggled); a row
                // (user-turned-ON/OFF, or a restore wrote it) is respected.
                // Absence of a row is not OFF (v1.0.26 item 6).
                "providerHasRow" -> ok(JSONObject().put("exists", store.hasProviderRow(
                    params.str("repoId", ""),
                    params.str("providerName", ""),
                )))
                // (repo-fix-3 A7) Bound to the JS 180 s cap: a
                // timed-out native download must not keep running
                // and starve the next Test All job. Safe to cancel:
                // the download writes to a ".part" file and only
                // publishes the finished .cs3 by atomic move after
                // size/hash checks (RepositoryManager), so a kill
                // mid-write leaves a resumable partial, never a
                // corrupt .cs3 — and cancellation propagates
                // (never relabelled) through downloadPluginDetailed.
                "providerTest" -> withTimeout(180_000) {
                    providerTest(
                        params.str("repoId", ""),
                        params.str("providerName", ""),
                    )
                }
                "providerHealth" -> ok(JSONObject().put("records", store.providerHealthDetails()))
                "providerHealthRecord" -> providerHealthRecord(params)
                "providerHealthCheck" -> withTimeout(300_000) { providerHealthCheck(params.optBoolean("onlyOn", true)) }
                // (repo-fix-2 §4) repoId is passed by the JS side (the
                // Home tab's key is "repoId|name"); blank means an old
                // caller — fall back to the global lookup. A present
                // repoId scopes the lookup to that repo only and never
                // serves another repo's same-named provider.
                // (audit P2 #50 / W7-15) Native work bounded to the JS
                // 150 s wait: the inner APIRepository cap runs to 480 s,
                // and work past the JS rejection is wasted. Both are
                // cancellable, so the kill is clean (JS timeout cancels
                // the native job). Decision recorded: bound, not accept.
                "homeFeed" -> withTimeout(if (params.str("providerName", "") in APIRepository.OWN_SOLVER_NAMES) 180_000 else 60_000) {
                    homeFeed(
                        params.str("repoId", "").takeIf { it.isNotBlank() },
                        params.str("providerName", ""),
                        params.optInt("page", 1),
                    )
                }
                // (v1.0.14 P7 F5) Per-section feed: one section per call.
                "homeFeedSection" -> withTimeout(if (params.str("providerName", "") in APIRepository.OWN_SOLVER_NAMES) 165_000 else 45_000) {
                    homeFeedSection(
                        params.str("repoId", "").takeIf { it.isNotBlank() },
                        params.str("providerName", ""),
                        params.optInt("page", 1),
                        params.optInt("sectionIndex", 0),
                    )
                }
                "homeFeedSections" -> ok(homeFeedSections(params.str("repoId", "").takeIf { it.isNotBlank() }, params.str("providerName", "")))
                // (audit P1 #15 / W10-1 + W2-S3) Repo-scoped search:
                // the JS side passes repoId in the engineCall params
                // (same key as homeFeed); blank means an old caller —
                // fall back to the global lookup. The all-provider
                // fan-out was already repo-scoped per (repoId, name)
                // pair; only the single-provider leg was global.
                // (v2.1.29 E-38/E-25) Overall search budget cap.
                "search" -> withTimeout(150_000) { search(
                    params.str("query", ""),
                    if (params.has("providerName") && !params.isNull("providerName")) params.str("providerName") else null,
                    params.optInt("page", 1),
                    params.str("repoId", "").takeIf { it.isNotBlank() },
                ) }
                "details" -> withTimeout(if (params.str("providerName", "") in APIRepository.OWN_SOLVER_NAMES) 165_000 else 45_000) { details(
                    params.str("url", ""),
                    params.str("providerName", ""),
                    params.str("repoId", "").takeIf { it.isNotBlank() },
                ) }
                "settingsGet" -> ok(JSONObject().put("settings", store.settingsSnapshot()))
                "settingsSet" -> settingsSet(params)
                "pluginUpdateCheck" -> withTimeout(300_000) {
                    pluginUpdateCheck(
                        params.optBoolean("manual", false),
                        params.optBoolean("force", false),
                    )
                }
                // Fire-and-forget schedule (login completion, app
                // open): persisted pending + coalesced drain, so a
                // force request survives busy/offline/idle.
                "pluginUpdateSchedule" -> ok(
                    schedulePluginUpdateCheck(
                        params.optBoolean("manual", false),
                        params.optBoolean("force", false),
                    ),
                )
                // ---- Phase C: player (E12–E16) ----
                // (audit P2 #50 / W7-13) Native work bounded to the JS
                // 60 s wait: resolveLinks runs to 300 s when the
                // link-timeout setting is 300, and work past the JS
                // rejection is wasted. links IS cancellable, so the
                // kill is clean; the inner legs catch the timeout as an
                // honest "timeout" result. Decision recorded: bound,
                // not accept. play() gets its own 90 s bound below.
                "links" -> withTimeout(playBudgetMs(params)) { links(params) }
                "linksPartial" -> linksPartial(params)
                // (v1.0.23 D) Background mirror-probe warming (see
                // warmLinks): fire-and-forget, replies at once.
                "warmLinks" -> warmLinks(params)
                "warmLinksCancel" -> warmLinksCancel()
                "play" -> play(params, requestId)
                "playerControl" -> playerControl(params, requestId)
                "playerTracks" -> ok(playerTracks())
                "playerAspect" -> playerAspect(params)
                "playerZoom" -> playerZoom(params)
                "playerSwipeOffset" -> playerSwipeOffset(params)
                "playerState" -> ok(activeStateSnapshot())
                "externalPlay" -> withTimeout(outerCapMs(params)) { externalPlay(params) }
                "playerStage" -> playerStage(params)
                // (v2.5.4, step 2) CloudStream video-skip stamps
                // (AniSkip/TheIntroDB/IntroDb) for the existing
                // Skip Intro button. Bounded: three small API
                // calls at most, first non-empty wins.
                "skipStamps" -> withTimeout(30_000) { skipStamps(params) }
                // ---- Phase C: subtitles (E17–E18) ----
                // (audit P2 #37 / W7-8) Bound to the JS 30 s wait: the
                // Addic7ed fetches ride app.get with no timeout (same
                // trickle gap as the manifest). The dispatch cap kills
                // the coroutine; app.get is cancellable.
                "subtitlesSearch" -> withTimeout(30_000) { subtitlesSearch(params) }
                "subtitlesLoad" -> withTimeout(30_000) { subtitlesLoad(params.str("id", "")) }
                // ---- Phase C: library / progress (E19–E21) ----
                "library" -> ok(enrichProviderIcons(library.library()))
                "librarySet" -> librarySet(params)
                "progressGet" -> ok(
                    library.progressGet(
                        params.str("title", ""),
                        params.str("url", ""),
                        params.str("providerName", ""),
                        params.str("ep", ""),
                    ),
                )
                "progressSet" -> ok(
                    library.progressSet(
                        params.str("title", ""),
                        params.optInt("posSec", 0),
                        params.optInt("durSec", 0),
                        params.str("url", ""),
                        params.str("providerName", ""),
                        params.str("poster", ""),
                        params.str("ep", ""),
                        params.str("syn", ""),
                    ),
                )
                "progressAll" -> ok(library.progressAll())
                // (v1.0.25 G) Long-press menu Remove: JS deletes every
                // progress row for one CW item (base + each '<base>#ep:<n>'
                // row) through the existing native clearProgress
                // (content key + legacy title key), one call per row.
                // Same route shape as progressSet — no new protocol.
                "clearProgress" -> {
                    library.clearProgress(
                        params.str("title", ""),
                        params.str("url", ""),
                        params.str("providerName", ""),
                        params.str("ep", ""),
                    )
                    ok(JSONObject().put("cleared", true))
                }
                // (v2.1.39) Remove one CW content under every key/
                // identity variant (blank-url legacy rows included),
                // tombstoned so sync cannot resurrect it.
                "clearProgressContent" -> ok(
                    JSONObject().put(
                        "cleared",
                        library.clearProgressContent(
                            params.str("title", ""),
                            params.str("url", ""),
                            params.str("providerName", ""),
                        ),
                    ),
                )
                // (v2.1.29) Clear ALL progress/CW rows; library untouched.
                "progressClearAll" -> ok(JSONObject().put("cleared", library.clearAllProgress()))
                // ---- Phase C: downloads (E22–E25) ----
                // (repo-fix-3 B5) Bound to the JS 30 s default
                // (engineCall timeoutMs || 30000): a wedged native
                // call now fails as "timeout" instead of relying
                // solely on the JS timer. Limit, stated honestly:
                // these three are synchronous blocking code (Room /
                // StatFs / file walk) with no suspension point
                // inside, so the timeout is delivered when the
                // call returns — a truly wedged blocking call
                // cannot be pre-empted mid-flight by coroutine
                // cancellation. orphanSweep's own work is now
                // finite (depth/file-count caps, no symlinks), so
                // its 30 s bound is real.
                "downloads" -> withTimeout(30_000) { ok(enrichProviderIcons(downloads.downloads())) }
                "storageInfo" -> withTimeout(30_000) { ok(downloads.storageInfo()) }
                "downloadStart" -> withTimeout(outerCapMs(params)) { downloadStart(params) }
                "downloadControl" -> ok(
                    downloads.control(
                        params.str("id", ""),
                        params.str("action", ""),
                    ),
                )
                "downloadOpen" -> downloadOpen(params.str("id", ""))
                // ---- Phase C: updater (E29–E30) ----
                // (audit P2 #37 / W7-8) Bound to the JS 60 s wait: the
                // GitHub releases fetch rides app.get with no timeout
                // (same trickle gap as the manifest).
                "appUpdateCheck" -> withTimeout(60_000) { ok(updater.checkUpdate(params.optBoolean("manual", false))) }
                // (v2.1.29 E-38) Generous bound: a 75 MB APK on a slow
                // link legitimately takes minutes.
                "appUpdateDownload" -> withTimeout(1_800_000) { ok(
                    updater.downloadUpdate(
                        params.str("url", ""),
                        params.optBoolean("autoInstall", true),
                        params.optLong("size", -1),
                        params.str("sha256", "").ifBlank { null },
                        params.optLong("versionCode", -1),
                        params.str("apkSha256", "").ifBlank { null },
                    ),
                ) }
                // (v2.1.33) Real download progress for the Update screen bar.
                "appUpdateProgress" -> ok(updater.downloadProgress())
                "appUpdateInstall" -> ok(
                    updater.installDownloadedApk(
                        params.str("apkSha256", "").ifBlank { null },
                        params.optLong("versionCode", -1),
                    ),
                )
                // ---- Phase C: accounts (E31–E34) ----
                "accountLoginUrl" -> accountLoginUrl(params.str("provider", ""))
                // (audit P2 #50 / W7-14) accountLoginComplete deleted:
                // it was a dead stub that always returned
                // loggedIn:false (no provider key exists, so no login
                // flow can ever complete through it) and the shipped
                // page never calls it (0 hits in zaynplay-app.html).
                // An unknown_method reply is now the honest answer if
                // anything ever calls it again.
                "accountStatus" -> ok(accounts.status())
                "accountLogout" -> ok(accounts.logout(params.str("provider", "")))
                // ---- (v2.1.7) Zayn Play cloud — OTP auth + sync (TRACE-2.1.7) ----
                // The token never leaves native code (ZaynCloud captures it
                // from the verify reply into the encrypted store).
                // (v2.1.29 E-35/E-38) Cloud HTTP on IO + bounded.
                "cloudHttp" -> withTimeout(60_000) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cloud.http(params) }
                }
                "cloudStatus" -> ok(cloud.status())
                "cloudSignOut" -> {
                    val r = cloud.signOut()
                    // (v2.11.4 N5) Sign-out clears poster
                    // cookies/memory (account isolation).
                    try { PosterLoader.clearAccountState() } catch (e: Exception) { }
                    ok(r)
                }
                // (v2.7.3 account isolation) Called right after OTP
                // verify, BEFORE applyUser/restore/upload.
                "accountIsolate" -> ok(accountIsolate(params.str("id", ""), params.str("email", ""), params.optBoolean("adoptIfUnknown", false)))
                "accountMarkOwner" -> {
                    store.setDataOwner(params.str("id", ""), params.str("email", ""))
                    ok(JSONObject().put("marked", true))
                }
                // ---- (v2.1.36) Sub-profiles ----
                // Replies carry {ok, state} (public state only — PIN
                // hashes and bundles never cross into Compose). A
                // switch/delete that changes provider ON/OFF makes
                // the loaded plugins match the new active profile.
                "profilesState" -> ok(JSONObject().put("state", profiles.publicState()))
                "profileCreate" -> ok(
                    profiles.create(
                        params.str("name", ""),
                        params.str("avatar", ""),
                        params.str("photo", ""),
                        params.str("pin", ""),
                    ),
                )
                "profileUpdate" -> ok(
                    profiles.update(
                        params.str("id", ""),
                        params.str("name", ""),
                        params.str("avatar", ""),
                        if (params.has("photo") && !params.isNull("photo")) {
                            params.str("photo", "")
                        } else {
                            null
                        },
                        params.str("pin", ""),
                    ),
                )
                "profileSetPin" -> ok(
                    profiles.setPin(
                        params.str("id", ""),
                        params.str("currentPin", ""),
                        params.str("newPin", ""),
                    ),
                )
                "profileClearPinAfterOtp" -> ok(
                    profiles.clearPinAfterOtp(params.str("id", "")),
                )
                "profileVerifyPin" -> ok(
                    JSONObject().put(
                        "valid",
                        profiles.verifyPin(params.str("id", ""), params.str("pin", "")),
                    ),
                )
                "profileSwitch" -> {
                    val result = profiles.switchTo(
                        params.str("id", ""),
                        params.str("pin", ""),
                    )
                    val changed = result.optJSONArray("changedProviders")
                    if (result.optBoolean("ok", false) && changed != null) {
                        restoreProviderPlugins(
                            (0 until changed.length()).map { changed.str(it) },
                        )
                    }
                    ok(result)
                }
                "profileDelete" -> {
                    val result = profiles.delete(
                        params.str("id", ""),
                        params.str("pin", ""),
                    )
                    val changed = result.optJSONArray("changedProviders")
                    if (result.optBoolean("ok", false) && changed != null) {
                        restoreProviderPlugins(
                            (0 until changed.length()).map { changed.str(it) },
                        )
                    }
                    ok(result)
                }
                "profileSetDefault" -> ok(
                    profiles.setDefault(
                        params.str("id", ""),
                        params.str("pin", ""),
                    ),
                )
                "profileSetAskOnOpen" -> ok(
                    profiles.setAskOnOpen(params.optBoolean("ask", false)),
                )
                // ---- Phase C: backup / cache / log (E35–E38) ----
                "backupExport" -> withTimeout(60_000) { ok(backupExport()) }
                "backupImport" -> withTimeout(120_000) { backupImport(params.str("json", ""), params.str("source", "file")) }
                // (v1.0.18 P16-04) Native backup: JS calls backupSave, the
                // file is written natively into backupFolder. The old
                // blob-click path cannot save in this WebView at all.
                "backupSave" -> withTimeout(60_000) { backupSave() }
                "backupRestore" -> withTimeout(120_000) { backupImport(params.str("json", ""), "file") }
                "cacheClear" -> withTimeout(60_000) { ok(cacheClear()) }
                // (v1.0.18 P16-06) Real cache sizes (never the old 248 MB).
                "cacheSize" -> ok(cacheSize())
                // (v1.0.18 P17-23) Custom sites now persist in Room.
                "customSitesGet" -> ok(JSONObject().put("sites", store.customSitesMap()))
                "customSitesSet" -> customSitesSet(params)
                // (cache audit) Poster prefetch warms the REAL poster
                // cache (PosterLoader memory+disk, 100 MB cap) — the
                // old arm filled a separate 100 MB cache nothing read.
                // Bounded to 30 URLs per call, as before.
                "posterPrefetch" -> withTimeout(60_000) { ok(
                    JSONObject().put(
                        "prefetched",
                        coroutineScope {
                            (params.optJSONArray("urls")?.let { arr ->
                                (0 until arr.length()).map { arr.str(it, "") }
                                    .filter { it.isNotBlank() }.distinct().take(30)
                            } ?: emptyList()).map { url ->
                                async {
                                    if (PosterLoader.load(activity, url) != null) 1 else 0
                                }
                            }.awaitAll().sum()
                        },
                    ),
                ) }
                // (v1.0.18 P17-21) Real settings reset (confirm lives in JS).
                "settingsReset" -> ok(settingsReset())
                // (v1.0.18 P16-13) Orphan download sweep / delete.
                // (repo-fix-3 B5) 30 s bound, as downloads /
                // storageInfo above. The sweep itself is now finite
                // (depth/file-count caps, symlinks skipped in
                // ZaynDownloads), so this bound is real.
                "orphanSweep" -> withTimeout(30_000) { ok(downloads.orphanSweep()) }
                "orphanDelete" -> ok(downloads.orphanDelete(params.optJSONArray("names") ?: JSONArray()))
                "logcat" -> ok(
                    JSONObject().put(
                        "log",
                        EngineLogger.snapshot().takeLast(params.optInt("lines", 200)).joinToString("\n"),
                    ),
                )
                // (fix-audit W8-W12) Surface the in-app crash report:
                // first 8 KB of cacheDir/crashes/latest-crash.txt, or an
                // honest no_crash_report when none exists.
                "crashReport" -> ok(
                    ZaynCrashHandler.readLatestReport(activity)?.let {
                        JSONObject().put("ok", true).put("text", it)
                    } ?: JSONObject().put("ok", false).put("code", "no_crash_report"),
                )
                // (v1.0.20 P21-B5) Dedicated perf-ring dump: epoch-ms
                // perf lines, kept even when the 200-line main ring has
                // scrolled them off.
                "perfLog" -> ok(
                    JSONObject().put(
                        "log",
                        EngineLogger.perfSnapshot().takeLast(params.optInt("lines", 500)).joinToString("\n"),
                    ),
                )
                "perfFirstPaint" -> perfFirstPaint()
                else -> {
                    EngineLogger.log("bridge", "$method -> unknown_method")
                    err("unknown_method", "Unknown method: $method")
                }
            }.also { result ->
                if (dedupKey != null && result.optBoolean("ok", false)) {
                    // (v1.0.28 D-F10) Byte bound: a whole homeFeed /
                    // fan-out search reply can be hundreds of KB, so
                    // 64 count-bounded entries were byte-unbounded.
                    // Replies over ~256 KB are served but not retained.
                    if (result.toString().length <= 262_144) {
                        synchronized(readDedup) {
                            while (readDedup.size >= 64) readDedup.remove(readDedup.keys.first())
                            readDedup[dedupKey] = System.currentTimeMillis() to JSONObject(result.toString())
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            // (v0.2.1-i) A cancelled bridge call must stay cancelled: the
            // old catch-all swallowed it and replied "unknown" instead.
            throw e
        } catch (e: Throwable) {
            // (v2.1.28 Fix 3) Throwable, not just Exception: provider
            // plugins are third-party dex — a NoClassDefFoundError /
            // AbstractMethodError / StackOverflowError from plugin code
            // is an Error, and the old Exception-only catch let it escape
            // the dispatch into the caller's coroutine, killing the whole
            // process (the owner's "app exits by itself"). An engine call
            // must always answer with a named error instead.
            // (v1.0.14 SEEK-TRACE §4a.1) Never swallow the cause again: the
            // V1.0.13 seek toast ("Engine error") hid the real exception.
            // code is now the specific internal_error (was the generic
            // "unknown"); detail carries "method: Class: message" verbatim
            // (existing err() detail slot, v1.0.2); Log.e survives the
            // 200-line EngineLogger ring buffer so device logcat names it.
            // Message stays the generic "Engine error" — no invented
            // friendly wording; the code does not know the cause until the
            // log names it. Latch behaviour unchanged.
            val cause = "${e.javaClass.simpleName}: ${redactUrlForLog(e.message)}"
            EngineLogger.log("bridge", "$method threw $cause")
            // (v2.1.29 E-44) No raw throwable to logcat (signed URLs).
            err("internal_error", "Engine error", "$method: $cause")
        }
    }

    // ---- E1 ----

    private fun engineStatus(): JSONObject = JSONObject()
        // (v2.1.29 E-59) Real installed version, never hardcoded.
        .put(
            "version",
            try {
                activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: ""
            } catch (e: Exception) {
                ""
            },
        )
        // (v1.0.24 L ITEM 4 P0-1) Installed versionCode for the JS
        // banner gate: stored.versionCode > installed, evaluated at
        // paint time. Existing "version" string untouched.
        .put("installedVersionCode", updater.installedVersionCode())
        .put("engineReady", engineReady)
        .put("pluginsLoaded", PluginManager.plugins.size)
        .put("reposInstalled", RepositoryManager.getRepositories().size)
        .put("providersOn", store.providerOnCount())

    // ---- E2 / E3 / E4 ----

    private fun repos(): JSONObject {
        val arr = JSONArray()
        // (v2.1.38 perf) One Room scan for every repo's ON count
        // (was one full providers-table query per repo), and the
        // live-provider source list is read once, not per repo.
        val onCounts = store.providerOnCountsByRepo()
        val liveSources = APIHolder.allProviders.mapNotNull { it.sourcePlugin }
        // (v2.1.38 profile provider delete) Repos deleted in the
        // active profile stay installed for the other profiles but
        // are not listed here.
        val hiddenRepos = store.getSettingStringList("hiddenRepos", emptyList()).toSet()
        for (repo in RepositoryManager.getRepositories()) {
            val id = repoId(repo.url)
            if (id in hiddenRepos) continue
            // (v0.2.1-h) providerCount is LIVE providers (registered
            // MainAPIs from this repo), not downloaded .cs3 files.
            val folder = PluginManager.getPluginSanitizedFileName(repo.url)
            val liveProviders = liveSources.count { it.split('/').contains(folder) }
            // (F5) Known providers = live OR last-good snapshot
            // OR ON rows; a known repo must never read 0 just
            // because its plugins are not loaded right now.
            val snapshotCount = snapshotRowsFor(repo)
                .map { it.str("name", "") }.filter { it.isNotBlank() }
                .distinct().size
            val knownProviders = maxOf(
                liveProviders, snapshotCount, onCounts[id] ?: 0,
            )
            arr.put(
                JSONObject()
                    .put("id", id)
                    .put("catalogueId", catalogueIdOf(repo.url) ?: JSONObject.NULL)
                    .put("name", repo.name)
                    // (v2.9.0) Display/edit the ORIGINAL link,
                    // never the canonical jsDelivr identity.
                    .put("url", RepositoryManager.displayUrlFor(repo.url))
                    .put("iconUrl", repo.iconUrl ?: JSONObject.NULL)
                    .put("description", repo.description ?: JSONObject.NULL)
                    .put("installed", true)
                    .put("providerCount", knownProviders)
                    .put("providersOn", onCounts[id] ?: 0)
            )
        }
        return JSONObject().put("repos", arr)
    }

    // (repo fix §1) Replies BEFORE the plugin-list fan-out: the repo
    // record is stored, the reply carries the repo with an empty
    // providers list, and the caller re-reads providers for just this
    // repo (targeted refresh). The old shape did parseRepository +
    // addRepository + getRepoPlugins (manifest + every plugin list)
    // inside one call, so a slow host hit the 120 s JS cap while the
    // repo was already stored — "add never works" for an installed repo.
    // (v2.1.29 E-41) repoAdd check+add single-flight.
    private val repoAddMutex = Mutex()

    // (v2.2.8 sync) Repo deletion tombstones: canonicalUrl ->
    // deletedAt. Cloud keeps ONE snapshot (old overwritten);
    // resurrection was client union-merge re-adding a repo
    // whose deletion push had not landed, then pushing it back.
    private fun repoTombstones(): JSONObject =
        store.readJsonMap("zayn/repoTombstones")

    private fun writeRepoTombstone(url: String) {
        val map = repoTombstones()
        map.put(RepositoryManager.canonicalRepoUrl(url), System.currentTimeMillis())
        store.writeJsonMap("zayn/repoTombstones", map)
    }

    private fun clearRepoTombstone(url: String) {
        val map = repoTombstones()
        val key = RepositoryManager.canonicalRepoUrl(url)
        if (map.has(key)) {
            map.remove(key)
            store.writeJsonMap("zayn/repoTombstones", map)
        }
    }

    // (v2.9.7 delete-stays-deleted) Per-repo addedAt side map:
    // canonicalUrl -> epoch ms of the last EXPLICIT add (manual
    // repoAdd, a newer admin add_repo, or an import re-add whose
    // snapshot row carried addedAt). This is the only clock a
    // tombstone is ever compared against. The old comparison used
    // the snapshot's savedAt, which is always AFTER the deletion
    // push that carried the tombstone, so the other session kept
    // the repo and its next push resurrected it and cleared the
    // tombstone. Legacy repos (added before this map) have no
    // addedAt: a tombstone always wins over them, and import never
    // stamps them with import time (that would outrank a deletion
    // made elsewhere before the import).
    private fun repoAddedAtMap(): JSONObject =
        store.readJsonMap("zayn/repoAddedAt")

    private fun repoAddedAt(url: String): Long =
        repoAddedAtMap().optLong(RepositoryManager.canonicalRepoUrl(url), 0L)

    private fun stampRepoAddedAt(url: String, atMs: Long) {
        if (atMs <= 0L) return
        val map = repoAddedAtMap()
        val key = RepositoryManager.canonicalRepoUrl(url)
        if (atMs > map.optLong(key, 0L)) {
            map.put(key, atMs)
            store.writeJsonMap("zayn/repoAddedAt", map)
        }
    }

    private fun repoTombstoneAt(url: String): Long =
        repoTombstones().optLong(RepositoryManager.canonicalRepoUrl(url), 0L)

    /** True when a provider decision for [rid] is newer than
     * [tombAt] (the user re-added + toggled after the deletion). */
    private fun hasDecisionNewerThan(rid: String, tombAt: Long): Boolean {
        val decisions = store.providerDecisionMap()
        val keys = decisions.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.startsWith("$rid|") && decisions.optLong(k, 0L) > tombAt) {
                return true
            }
        }
        return false
    }

    private suspend fun repoAdd(
        input: String,
        isolate: Boolean = true,
        explicitAtMs: Long = 0L,
    ): JSONObject =
        repoAddMutex.withLock { repoAddLocked(input, isolate, explicitAtMs) }

    private suspend fun repoAddLocked(
        input: String,
        isolate: Boolean = true,
        explicitAtMs: Long = 0L,
    ): JSONObject {
        if (input.isBlank()) return err("invalid_input", "Enter a repository link or code")
        val url = try {
            // (v2.3.2 repo instant add) Cap the shortcode leg so
            // a stalled shortcode service cannot hold the whole
            // add spinning. URL pastes resolve locally and never
            // wait. (v2.8.6) The cap is 35 s, not 10 s: the
            // shortcode leg now retries once at 15 s per attempt,
            // and the old 10 s cap killed valid shortcodes on a
            // slow first answer ("try again" — owner report).
            // Timeout on a shortcode-shaped input is the same
            // honest error as an unreachable redirector.
            // "" sentinel = parse answered "not found"; null =
            // the 35 s cap fired (only the shortcode leg can).
            // "" sentinel = parse answered "not found"; null pair
            // = the 35 s cap fired (only the shortcode leg can).
            val parsedPair = withTimeoutOrNull(35_000) {
                RepositoryManager.parseRepoUrlWithOriginal(input.trim())
                    ?: ("" to "")
            }
            val parsed = parsedPair?.first
            if (parsedPair != null && parsedPair.second.isNotBlank()) {
                RepositoryManager.rememberOriginalUrl(
                    parsedPair.first, parsedPair.second,
                )
            }
            val compactInput = input.trim().filterNot { it.isWhitespace() }
            if (parsed == null && (compactInput.matches(Regex("^[a-zA-Z0-9!_-]+$")) ||
                    compactInput.contains("cutt.ly/", ignoreCase = true) ||
                    compactInput.contains("py.md/", ignoreCase = true) ||
                    compactInput.startsWith("cloudstreamrepo://", ignoreCase = true) ||
                    compactInput.contains("cs.repo", ignoreCase = true))) {
                return err("shortcode_unreachable", "The shortcode service did not answer — check your connection and try again")
            }
            parsed?.takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RepositoryManager.RepoUrlException) {
            // (repo-fix-2 §9) A paste error is reported specifically
            // (repo_url_not_raw / repo_url_malformed) so the UI can
            // tell him to use the Raw link, instead of a generic
            // "repository not found".
            return err(e.code, e.message ?: "That repository link is not usable")
        } catch (e: Exception) {
            EngineLogger.log("bridge", "repoAdd parseRepoUrl threw")
            null
        } ?: return err("repo_not_found", "Repository not found")
        // (v2.9.7) A replayed admin add_repo older than the repo's
        // deletion tombstone must not resurrect it (fresh device
        // replaying the command log after the user deleted the
        // repo). An explicit newer admin add — and every manual
        // add (explicitAtMs = 0) — proceeds and clears the
        // tombstone below.
        val tombAt = repoTombstoneAt(url)
        if (tombAt > 0L && explicitAtMs in 1..tombAt) {
            EngineLogger.log("bridge", "repoAdd skipped: deleted after command")
            return err(
                "deleted_after_command",
                "Repository was deleted after that command",
            )
        }
        val existing = RepositoryManager.getRepositories()
            .firstOrNull { RepositoryManager.canonicalRepoUrl(it.url) == RepositoryManager.canonicalRepoUrl(url) }
        if (existing != null) {
            // (repo fix §4) A re-add under another spelling merges
            // instead of duplicating. Log both spellings + the hash so
            // a future "chinte pare na" report can be checked, not guessed.
            EngineLogger.log("bridge", "repoAdd already installed ${existing.name} resolvedHost=${runCatching { java.net.URI(url).host }.getOrNull() ?: "?"} id=${repoId(existing.url)}")
            // (v2.1.38 profile provider delete) Re-adding a repo this
            // profile deleted brings it back in this profile.
            clearRepoTombstone(existing.url)
            // Explicit re-add is a fresh add decision for
            // tombstone ordering.
            store.recordRepoAddedAt(
                RepositoryManager.canonicalRepoUrl(existing.url),
                System.currentTimeMillis(),
                overwrite = true,
            )
            unhideRepo(repoId(existing.url))
            // (v2.9.0) A placeholder record that never got its
            // manifest filled heals on re-add instead of staying
            // nameless/photoless forever.
            if (existing.iconUrl.isNullOrBlank()) {
                bridgeScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    healRepoMetadata(existing)
                }
            }
            return ok(repoJsonFast(existing))
        }
        // (v2.1.39 instant repo add) Store the repo and reply
        // IMMEDIATELY; the manifest fetch (name/icon/description +
        // plugin-list warm) runs in the background below. The old
        // shape awaited parseRepository - a network GET with a
        // 30 s timeout - before the reply, so adding by URL sat
        // spinning for the whole fetch (owner: repo add slow, not
        // instant). Placeholder name from the URL; the background
        // fetch replaces it with the manifest name. A manifest
        // that cannot be read leaves the repo stored with an
        // honest error on its providers page (deletable), the
        // same state a repo whose host later dies is in.
        val repo = RepositoryData(null, repoPlaceholderName(url), url, null)
        try {
            RepositoryManager.addRepository(repo)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("bridge", "repoAdd addRepository threw")
            return err("unknown", "Could not save that repository")
        }
        clearRepoTombstone(url)
        store.recordRepoAddedAt(
            RepositoryManager.canonicalRepoUrl(url),
            System.currentTimeMillis(),
            overwrite = true,
        )
        EngineLogger.log("bridge", "repoAdd installed ${repo.name} host=${runCatching { java.net.URI(url).host }.getOrNull() ?: "?"} id=${repoId(url)}")
        // (v2.1.38 profile provider leak) New repo belongs to the
        // profile that added it: hide it in every other profile.
        // Snapshot restore passes isolate=false — bundle hiddenRepos
        // already say which profiles have which repos.
        if (isolate) profiles.hideRepoInOtherProfiles(repoId(url))
        bridgeScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val parsed = RepositoryManager.parseRepository(url)
                if (parsed != null) {
                    val filled = RepositoryData(parsed.iconUrl, parsed.name, url, parsed.description)
                    // (v2.2.1 sync audit + v2.9.7) Deleted while
                    // manifest fetched: do not resurrect. The
                    // check + add is atomic under repoAddMutex
                    // (repoRemove takes the same mutex), and a
                    // tombstone at/after this add's addedAt wins
                    // even if a stale record is still listed.
                    val stillInstalled = repoAddMutex.withLock {
                        val tomb = repoTombstoneAt(url)
                        val present = RepositoryManager.getRepositories().any {
                            RepositoryManager.canonicalRepoUrl(it.url) ==
                                RepositoryManager.canonicalRepoUrl(url)
                        }
                        if (!present || (tomb > 0L && tomb >= repoAddedAt(url))) {
                            false
                        } else {
                            RepositoryManager.addRepository(filled)
                            true
                        }
                    }
                    if (!stillInstalled) return@launch
                    RepositoryManager.getRepoPlugins(filled)
                    EngineLogger.log("bridge", "repoAdd manifest filled ${parsed.name}")
                    // (v2.9.0) Push AFTER the fill: the debounced
                    // push at add time exported the placeholder
                    // (sync poison); the filled name/photo must
                    // reach the account snapshot too.
                    onRepoMetadataFilled?.invoke()
                } else {
                    EngineLogger.log("bridge", "repoAdd manifest unreadable (repo kept)")
                }
            } catch (e: CancellationException) {
                // Engine scope torn down; nothing to do.
            } catch (e: Exception) {
                EngineLogger.log("bridge", "repoAdd background manifest threw")
            }
        }
        return ok(repoJsonFast(repo))
    }

    /** (v2.9.0) Fired after a repo's manifest metadata lands
     * (add fill / heal), so MainActivity can schedule the account
     * snapshot push with the real name/photo instead of the
     * placeholder the add-time debounce exported. */
    var onRepoMetadataFilled: (() -> Unit)? = null

    /** Fired when provider state was healed locally outside an
     * import (manifest reconcile purged a removed provider, a
     * repo delete scrubbed order/saved/bundles/admin, a removed
     * inner provider was purged): MainActivity schedules the
     * debounced account snapshot push so the healed state
     * reaches the account and a stale snapshot cannot resurrect
     * the removed provider on the next pull/restore. Import
     * healing deliberately does NOT fire this — backupImport
     * returns healedProviders and the sync caller owns the
     * push decision there (firing mid-pull could cancel the
     * in-flight push that called the pull). */
    var onProviderStateHealed: (() -> Unit)? = null

    private fun notifyProviderStateHealed() {
        try {
            onProviderStateHealed?.invoke()
        } catch (e: Exception) {
            EngineLogger.log("repo", "onProviderStateHealed threw ${e.javaClass.simpleName}")
        }
    }

    /** (v2.9.0) Heal one placeholder repo record from its live
     * manifest. Never downgrades (RepositoryManager guards),
     * never resurrects a deleted repo. Returns true when the
     * stored record changed. */
    suspend fun healRepoMetadata(repo: RepositoryData): Boolean {
        return try {
            val parsed = RepositoryManager.parseRepository(repo.url) ?: return false
            // (v2.9.7) Check + metadata sync atomic under
            // repoAddMutex; a tombstoned repo is never healed back.
            val (before, after) = repoAddMutex.withLock {
                val tomb = repoTombstoneAt(repo.url)
                if (tomb > 0L && tomb >= repoAddedAt(repo.url)) {
                    return@withLock null to null
                }
                val b = RepositoryManager.getRepositories().firstOrNull {
                    RepositoryManager.canonicalRepoUrl(it.url) ==
                        RepositoryManager.canonicalRepoUrl(repo.url)
                } ?: return@withLock null to null
                RepositoryManager.syncStoredRepoMetadata(repo.url, parsed)
                val a = RepositoryManager.getRepositories().firstOrNull {
                    RepositoryManager.canonicalRepoUrl(it.url) ==
                        RepositoryManager.canonicalRepoUrl(repo.url)
                }
                b to a
            }
            if (before == null) return false
            val changed = before != after
            if (changed) onRepoMetadataFilled?.invoke()
            changed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("repo", "metadata heal failed ${e.javaClass.simpleName}")
            false
        }
    }

    /** (v2.9.0) Boot/catalog heal: every stored repo still
     * missing its manifest photo/name gets one bounded fill
     * attempt. Sequential and best-effort — a dead repo must not
     * delay the others beyond its own fetch timeout. */
    suspend fun healPlaceholderRepos() {
        for (repo in RepositoryManager.getRepositories()) {
            if (repo.iconUrl.isNullOrBlank() || repo.name.isBlank()) {
                healRepoMetadata(repo)
            }
        }
    }

    /** Placeholder repo name from its URL until the manifest
     * lands: the path segment before a .json filename, else the
     * last segment, else the host. */
    private fun repoPlaceholderName(url: String): String {
        val path = url.substringAfter("://", url).substringBefore("?")
        val segments = path.split("/").filter { it.isNotBlank() }
        // jsDelivr: .../owner/repo@main/repo.json -> "repo", not
        // the branch. Raw: .../owner/repo/main/repo.json -> "repo",
        // not "main". A branch segment is never the repo name.
        val branchNames = setOf("main", "master", "develop", "dev", "trunk", "HEAD")
        val name = when {
            segments.size >= 2 && segments.last().endsWith(".json", ignoreCase = true) -> {
                val beforeFile = segments[segments.size - 2].substringBefore("@")
                if (beforeFile in branchNames && segments.size >= 3)
                    segments[segments.size - 3].substringBefore("@")
                else beforeFile
            }
            segments.isNotEmpty() -> segments.last().substringBefore("@").removeSuffix(".json")
            else -> "Repository"
        }
        return name.ifBlank { "Repository" }
    }

    // (repo fix §1) The repoAdd reply shape: the stored repo plus an
    // (initially empty) providers list — providers are filled by the
    // caller's targeted repoProviders refresh, never by a fan-out here.
    private fun repoJsonFast(repo: RepositoryData): JSONObject = JSONObject()
        .put("repo", repoJson(repo))
        .put("providers", JSONArray())

    private fun repoJson(repo: RepositoryData): JSONObject = JSONObject()
        .put("id", repoId(repo.url))
        .put("catalogueId", catalogueIdOf(repo.url) ?: JSONObject.NULL)
        .put("name", repo.name)
        .put("url", RepositoryManager.displayUrlFor(repo.url))
        .put("iconUrl", repo.iconUrl ?: JSONObject.NULL)
        .put("description", repo.description ?: JSONObject.NULL)
        .put("installed", true)

    /** (v2.1.38 profile provider delete) Remove [canonicalId] from
     * the active profile's hidden list (re-add brings it back). */
    private fun unhideRepo(canonicalId: String) {
        val hidden = store.getSettingStringList("hiddenRepos", emptyList())
        if (canonicalId in hidden) {
            store.setSetting("hiddenRepos", JSONArray(hidden - canonicalId))
            // Stamp the unhide so the hiddenRepos merge clock
            // stays honest (a stale stamp lost the merge and
            // the repo hid itself again after sync).
            store.setSetting(
                "hiddenReposAt", System.currentTimeMillis(),
            )
        }
    }

    /** (v2.9.7) Admin set_provider / set_all_providers ON unhides
     * a repo only when the command is NEWER than the hide (per-
     * profile delete). A replayed older ON command must not bring
     * a deleted repo back. atMs <= 0 = no command time carried:
     * the command just arrived, treat it as now. */
    private fun unhideRepoIfNewer(
        canonicalId: String,
        guardAtMs: Long,
        stampAtMs: Long = guardAtMs,
    ) {
        val effectiveAt = if (guardAtMs > 0L) guardAtMs
            else System.currentTimeMillis()
        val hiddenAt = store.getSettingLong("hiddenReposAt", 0L)
        if (effectiveAt > hiddenAt) unhideRepo(canonicalId)
    }

    /** (v2.9.7) Bundle form of [unhideRepoIfNewer] for a
     * non-active profile: remove [canonicalIds] (or every hidden
     * repo when null) from the bundle's hiddenRepos only when
     * the command is newer than the bundle's hiddenReposAt, and
     * stamp the change so the merge clock stays honest. */
    private fun unhideInBundleIfNewer(
        bundle: JSONObject,
        canonicalIds: Collection<String>?,
        guardAtMs: Long,
        stampAtMs: Long = guardAtMs,
    ) {
        val settings = bundle.optJSONObject("settings") ?: return
        val hidden = settings.optJSONArray("hiddenRepos") ?: return
        val hiddenAt = (settings.opt("hiddenReposAt") as? Number)
            ?.toLong() ?: 0L
        val effectiveAt = if (guardAtMs > 0L) guardAtMs
            else System.currentTimeMillis()
        if (effectiveAt <= hiddenAt) return
        val kept = JSONArray()
        var changed = false
        for (i in 0 until hidden.length()) {
            val id = hidden.optString(i)
            if (canonicalIds == null || id in canonicalIds) {
                changed = true
            } else {
                kept.put(id)
            }
        }
        if (changed) {
            settings.put("hiddenRepos", kept)
            settings.put(
                "hiddenReposAt",
                if (stampAtMs > 0L) stampAtMs else effectiveAt,
            )
        }
    }

    private suspend fun repoRemove(repoId: String): JSONObject {
        // (v2.9.7) Cancel this repo's in-flight provider loads
        // BEFORE the mutex (the sweep can wait ~20 s; holding
        // repoAddMutex through it would stall every add), then run
        // the delete itself under repoAddMutex so a pending
        // manifest fill / heal / re-add can never interleave with
        // the removal and resurrect the repo.
        val preRepo = findRepo(repoId)
            ?: return err("repo_not_found", "Repository not found")
        val preCanonicalId = repoId(preRepo.url)
        if (!profiles.repoDeleteIsPerProfile(preCanonicalId)) {
            cancelProviderLoadsForRepo(preCanonicalId)
        }
        return repoAddMutex.withLock { repoRemoveLocked(repoId) }
    }

    private suspend fun repoRemoveLocked(repoId: String): JSONObject {
        val repo = findRepo(repoId) ?: return err("repo_not_found", "Repository not found")
        // State keys use the canonical hash id, not whichever id form the
        // caller passed (catalogue id / hex suffix would miss otherwise).
        val canonicalId = repoId(repo.url)
        // (v2.1.38 profile provider delete) Another profile still
        // has this repo: delete = hide + providers OFF in THIS
        // profile only. The repo/plugins stay installed, the other
        // profile is untouched, and re-adding the repo here brings
        // it back. A real uninstall happens only when no other
        // profile has it (single profile, or all others hid it).
        if (profiles.repoDeleteIsPerProfile(canonicalId)) {
            val hidden = store.getSettingStringList("hiddenRepos", emptyList())
            if (canonicalId !in hidden) {
                store.setSetting("hiddenRepos", JSONArray(hidden + canonicalId))
            }
            // (v2.9.7) Stamp the hide explicitly: hiddenRepos
            // merges across devices by hiddenReposAt, and an
            // unstamped hide lost to any older stamped list,
            // bringing the deleted repo back in this profile.
            store.setSetting("hiddenReposAt", System.currentTimeMillis())
            val changed = store.turnOffRepoProviders(canonicalId)
            val order = store.getSettingStringList("providerOrder", emptyList())
            val keptOrder = order.filter { !it.startsWith("$canonicalId|") }
            if (keptOrder != order) {
                store.setSetting("providerOrder", JSONArray(keptOrder))
                // Stamp the scrubbed order: unstamped, it lost the
                // sync merge to an older stamped list and this
                // repo's slots (and saved provider) resurrected.
                store.setSetting("providerOrderAt", System.currentTimeMillis())
            }
            val savedBefore = store.getSettingString("savedProvider", "")
            if (savedBefore.startsWith("$canonicalId|")) {
                // Selected fallback: first remaining ON provider,
                // never a blank/stale remembered key. Other
                // profiles' bundles keep this repo untouched —
                // per-profile delete is hide-only for them.
                store.setSetting("savedProvider", firstRemainingOnKey())
            }
            if (changed.isNotEmpty()) restoreProviderPlugins(changed)
            notifyProviderStateHealed()
            EngineLogger.log("bridge", "repoRemove hidden in active profile ${repo.name}")
            return ok(JSONObject().put("repoId", canonicalId).put("perProfile", true))
        }
        // (repo-fix-2 §5) clearRepoState runs ONLY when the repo was
        // actually removed. The old finally ran it unconditionally, so
        // a timeout in the pre-delete sweep wiped every ON row while
        // the repo itself stayed installed — the repo came back with
        // all providers OFF (DEL-1).
        var removed = false
        try {
            // (repo fix §6, D5) In-flight provider loads were
            // cancelled + awaited in repoRemove before the mutex:
            // a download finishing after the folder is deleted
            // must not load the orphaned file into memory and
            // resurrect the deleted repo until restart.
            RepositoryManager.removeRepository(activity, repo)
            removed = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("bridge", "repoRemove threw")
            return err("unknown", "Could not remove that repository")
        } finally {
            if (removed) {
                writeRepoTombstone(repo.url)
                // Full provider-state purge: live rows, order
                // (+stamp), saved (+first-remaining-ON fallback),
                // every profile bundle, admin config (all
                // accounts), API names, pin. The old clearRepoState
                // left order/saved/bundle entries behind, so a
                // stale snapshot or profile switch resurrected
                // the deleted repo's providers as Home tabs.
                purgeRepoEverywhere(canonicalId, notify = false)
                store.clearRepoState(canonicalId)
                // (v2.9.7) A real delete also forgets the repo
                // from the admin desired-state config (canonical
                // id captured before removal): a manual delete
                // left providerConfigRepos behind, so the admin
                // view kept showing — and could re-add — a repo
                // the user had deleted. Per-profile hide above
                // deliberately does NOT forget: the other
                // profile still has the repo.
                val email = cloudEmail().lowercase()
                if (email.isNotBlank()) {
                    store.forgetAdminRepo(email, canonicalId)
                }
                // (v2.1.25 Fix 2) Drop this repo's last-good provider
                // snapshot with it, so providersLocal never serves
                // tabs for a removed repo (the arm only iterates
                // installed repos anyway — this is hygiene, not load-
                // bearing).
                try { EngineApp.removeKey("providersSnapshot", canonicalId) } catch (e: Exception) { }
                // Healed state (order/saved/bundles/admin) must
                // reach the account snapshot with the deletion.
                notifyProviderStateHealed()
            }
        }
        EngineLogger.log("bridge", "repoRemove removed ${repo.name}")
        return ok(JSONObject().put("repoId", canonicalId))
    }

    // (repo fix §4) One-off identity migration: fold stored duplicate
    // repos (same canonical URL) into one, re-keying Room rows +
    // providerOrder and moving plugin folders to the canonical id.
    // Runs ONCE, at boot, BEFORE loadAllOnlinePlugins (MainActivity) —
    // a folder move after plugins load would strand in-memory paths.
    // Guarded twice: an in-memory AtomicBoolean (one run per process)
    // and a persisted flag (never re-runs across launches). Every
    // step is idempotent, so a run interrupted mid-way is safe to
    // abandon: the fold is already done on the next launch and the
    // remaining steps find nothing left to do.
    // (repo-fix-2 §9) The flag is set ONLY when every folder move
    // succeeded: a failed move is persisted (repoIdentityMigration-
    // PendingFolds) and retried next boot — the old code set the flag
    // regardless, so a failed move never retried while the Room rows
    // already pointed at the new folder. Each fold also records its
    // old→new repo id in the repoIdRemap setting, so the JS side can
    // rewrite the saved 'zayn-provider' key (E3).
    private val repoIdentityMigrationStarted = AtomicBoolean(false)

    suspend fun migrateRepoIdentity() {
        if (!repoIdentityMigrationStarted.compareAndSet(false, true)) return
        try {
            // (repo-fix-3 A9) Versioned flag: V1 was already set by
            // 99ee6d20's boot (its fold was a no-op under the old
            // canonicalisation), so an upgrade install never
            // re-folded to the new jsDelivr identity. The V2 run
            // re-folds once under the current canonicalisation
            // rules; a set V1 must not skip it. Failed folds are
            // still persisted + retried via
            // repoIdentityMigrationPendingFolds (unchanged), and
            // the fold itself is idempotent (re-key / move / remap
            // are no-ops the second time), so the V2 run can
            // neither wipe nor duplicate repos.
            if (EngineApp.getKey<Boolean>("repoIdentityMigrationV3") == true) return
            // (repo-fix-2 §9) Folds from the store plus folds whose
            // folder move failed on a previous boot (foldDuplicateRepos
            // already rewrote their stored URLs, so a bare re-run
            // would find nothing to fold).
            val folds = RepositoryManager.foldDuplicateRepos() + pendingMigrationFolds()
            if (folds.isEmpty()) {
                EngineApp.setKey("repoIdentityMigrationV3", true)
                return
            }
            var allMovesOk = true
            val failedFolds = mutableListOf<RepositoryManager.RepoFold>()
            val remap = try {
                store.settingsSnapshot(includeHeavy = false).optJSONObject("repoIdRemap") ?: JSONObject()
            } catch (e: Exception) {
                JSONObject()
            }
            for ((old, canonical) in folds) {
                val oldId = repoId(old.url)
                val newId = repoId(canonical.url)
                try {
                    store.rekeyProviderRows(oldId, newId)
                } catch (e: Exception) {
                    EngineLogger.log("repo-migrate", "rekey rows $oldId -> $newId threw ${e.javaClass.simpleName}")
                }
                try {
                    rekeyProviderOrder(oldId, newId)
                } catch (e: Exception) {
                    EngineLogger.log("repo-migrate", "rekey providerOrder $oldId -> $newId threw ${e.javaClass.simpleName}")
                }
                try {
                    store.rekeyCustomSites(oldId, newId)
                } catch (e: Exception) {
                    EngineLogger.log("repo-migrate", "rekey custom sites $oldId -> $newId threw ${e.javaClass.simpleName}")
                }
                try {
                    store.rekeyProviderApiNames(oldId, newId)
                } catch (e: Exception) {
                    EngineLogger.log("repo-migrate", "rekey api names $oldId -> $newId threw ${e.javaClass.simpleName}")
                }
                // (F14) The rest of the identity surface: profile
                // bundles, admin config + tombstones, providers
                // snapshot, live hiddenRepos / savedProvider.
                try {
                    profiles.rekeyRepoId(oldId, newId)
                } catch (e: Exception) {
                    EngineLogger.log("repo-migrate", "rekey profiles $oldId -> $newId threw ${e.javaClass.simpleName}")
                }
                try {
                    store.rekeyAdminAndTombstones(oldId, newId)
                } catch (e: Exception) {
                    EngineLogger.log("repo-migrate", "rekey admin $oldId -> $newId threw ${e.javaClass.simpleName}")
                }
                try {
                    if (oldId != newId) {
                        val oldSnap = EngineApp.getKey<String>(
                            "providersSnapshot", oldId,
                        )
                        val newSnap = EngineApp.getKey<String>(
                            "providersSnapshot", newId,
                        )
                        if (!oldSnap.isNullOrBlank() &&
                            newSnap.isNullOrBlank()
                        ) {
                            EngineApp.setKey(
                                "providersSnapshot", newId, oldSnap,
                            )
                        }
                        if (!oldSnap.isNullOrBlank()) {
                            EngineApp.removeKey("providersSnapshot", oldId)
                        }
                        val hidden = store.getSettingStringList(
                            "hiddenRepos", emptyList(),
                        )
                        if (oldId in hidden) {
                            store.setSetting(
                                "hiddenRepos",
                                JSONArray(
                                    hidden.map {
                                        if (it == oldId) newId else it
                                    }.distinct(),
                                ),
                            )
                        }
                        val saved = store.getSettingString(
                            "savedProvider", "",
                        )
                        if (saved.startsWith("$oldId|")) {
                            store.setSetting(
                                "savedProvider",
                                "$newId|" + saved.substringAfter("|"),
                            )
                        }
                    }
                } catch (e: Exception) {
                    EngineLogger.log("repo-migrate", "rekey snapshot/hidden $oldId -> $newId threw ${e.javaClass.simpleName}")
                }
                val movedOk = try {
                    PluginManager.migrateRepoFolder(activity, old.url, canonical.url)
                } catch (e: Exception) {
                    EngineLogger.log("repo-migrate", "move folder for repo ${repoId(canonical.url)} threw ${e.javaClass.simpleName}")
                    false
                }
                if (!movedOk) {
                    allMovesOk = false
                    failedFolds += RepositoryManager.RepoFold(old, canonical)
                }
                // Record the id change for the JS side even when the
                // move failed: the Room rows were already re-keyed, so
                // the saved Home provider key must follow the new id.
                if (oldId != newId) remap.put(oldId, newId)
            }
            if (remap.length() > 0) {
                store.setSetting("repoIdRemap", remap)?.let {
                    EngineLogger.log("repo-migrate", "repoIdRemap write failed: $it")
                }
            }
            if (allMovesOk) {
                EngineApp.setKey("repoIdentityMigrationV3", true)
                EngineApp.setKey("repoIdentityMigrationPendingFolds", emptyArray<String>())
            } else {
                // (repo-fix-2 §9) Do NOT set the flag: the migration
                // is not done while a folder move failed. The failed
                // folds are persisted and retried next boot; the flag
                // is set only when every move succeeds.
                EngineApp.setKey(
                    "repoIdentityMigrationPendingFolds",
                    failedFolds.map { "${it.old.url}\n${it.canonical.url}" }.toTypedArray(),
                )
                EngineLogger.log("repo-migrate", "folder move failed for ${failedFolds.size} fold(s) — will retry next boot")
            }
            EngineLogger.log("repo-migrate", "folded ${folds.size} duplicate repo record(s) into canonical ids")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("repo-migrate", "migration threw ${e.javaClass.simpleName}")
        }
    }

    /** Folds whose folder move failed on a previous boot, persisted by
     * migrateRepoIdentity for retry (see above). Entries are
     * "oldUrl\ncanonicalUrl" — a repo URL cannot contain a newline.
     * Only the URLs matter on retry: the rows/order were already
     * re-keyed (idempotent no-ops the second time). */
    private fun pendingMigrationFolds(): List<RepositoryManager.RepoFold> {
        val raw = try {
            EngineApp.getKey<Array<String>>("repoIdentityMigrationPendingFolds")
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        return raw.mapNotNull { entry ->
            val parts = entry.split("\n", limit = 2)
            if (parts.size != 2) return@mapNotNull null
            RepositoryManager.RepoFold(
                RepositoryData(null, "", parts[0], null),
                RepositoryData(null, "", parts[1], null),
            )
        }
    }

    /** Re-key providerOrder entries ("repoId|apiName") from a dropped
     * duplicate id to the canonical id, dropping exact duplicates. */
    private fun rekeyProviderOrder(oldRepoId: String, newRepoId: String) {
        if (oldRepoId == newRepoId) return
        val order = store.getSettingStringList("providerOrder", emptyList())
        val rekeyed = order.map { e ->
            if (e.startsWith("$oldRepoId|")) "$newRepoId|" + e.substringAfter("|") else e
        }.distinct()
        if (rekeyed != order) {
            store.setSetting("providerOrder", JSONArray(rekeyed))
        }
    }

    // (repo-fix-2 §5) Cancel every in-flight provider load for one
    // repo and await them under ONE shared deadline, so delete never
    // races a download — and never burns the 60 s repoRemove budget
    // in the sweep. The old shape joined each job sequentially with
    // 35 s per job (2 stuck jobs = 70 s > 60 s cap), so
    // removeRepository never ran while the finally still wiped the
    // ON rows (DEL-1). Jobs are cancelled in ANY phase (not just
    // "downloading"); a job in a non-cooperative dex load() may run
    // on, but its generation is bumped here, so its Room writes are
    // refused by loadJobMayWrite and it cannot resurrect the repo
    // (DEL-2). State writes are never cancelled — none is in flight
    // on this path. Stale load states for the repo are dropped so a
    // later re-add starts clean.
    private suspend fun cancelProviderLoadsForRepo(canonicalId: String) {
        val prefix = "$canonicalId|"
        val jobs = providerLoadJobs.entries
            .filter { it.key.startsWith(prefix) }
            .map { it.key to it.value }
        // Bump every generation for the repo FIRST: any job that
        // survives the sweep (non-cooperative load) is stale from
        // this moment on, whatever it does next.
        val keys = (jobs.map { it.first } + providerLoadStates.keys.filter { it.startsWith(prefix) }).distinct()
        for (key in keys) {
            providerLoadGen.getOrPut(key) { AtomicLong(0) }.incrementAndGet()
        }
        for ((_, job) in jobs) job.cancel()
        // One shared deadline for the whole sweep (~20 s of the 60 s
        // budget), not 35 s per job. Jobs that do not finish in time
        // are left cancelled; removeRepository still starts.
        try {
            withTimeoutOrNull(20_000) {
                jobs.map { it.second }.joinAll()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("bridge", "repoRemove load await threw")
        }
        for (key in providerLoadStates.keys.filter { it.startsWith(prefix) }) {
            providerLoadStates.remove(key)
        }
        for ((key, job) in jobs) providerLoadJobs.remove(key, job)
    }

    // ---- E5 / E6 ----

    private suspend fun repoProviders(repoId: String, force: Boolean = false): JSONObject {
        val repo = findRepo(repoId) ?: return err("repo_not_found", "Repository not found")
        // (v2.2.0 profile isolation) Hidden in active profile = absent.
        if (repoId(repo.url) in store.hiddenRepoIds()) return err("repo_not_found", "Repository not found")
        val lock = repoProvidersLocks.getOrPut(repoId(repo.url)) { Mutex() }
        // A dispatch-timeout kill of a waiter cancels only its wait —
        // the holder's fetch runs on. A kill of the holder releases
        // the lock and the waiter fetches fresh.
        return lock.withLock { repoProvidersLocked(repo, repoId, force) }
    }

    private suspend fun repoProvidersLocked(
        repo: RepositoryData, repoId: String, force: Boolean = false,
    ): JSONObject {
        // (v0.2.1-o) A failed manifest fetch is no longer flattened to
        // "network_error": network / HTTP / parse failures get distinct
        // codes, so the UI never silently shows an empty provider list.
        // (v2.9.4) force = bypass 15-min manifest cache +
        // HTTP cache: Refresh / auto-refresh must see a
        // just-removed provider now, not after TTL.
        return when (val result = RepositoryManager.getRepoPluginsResult(repo, force)) {
            is RepoPluginsResult.Ok -> {
                // (v2.6.5) Fresh manifest = fresh chance to load:
                // clear this repo's ensure-load negative cache.
                clearEnsureFailuresForRepo(repoId(repo.url))
                val providers = providerEntries(repo, result.wrappers)
                // (v2.6.4 removed-provider reconcile) A successful
                // manifest is the truth: providers it no longer lists
                // (UHDmovies, CineFreak) must vanish from Providers +
                // Home. Before, only the snapshot was overwritten —
                // the ON row, remembered names and .cs3 stayed, so
                // providersLocal kept tabbing them and an older cloud
                // snapshot kept resurrecting them. Runs ONLY here, on
                // a successful fetch: offline/failure never wipes.
                var removedCount = 0
                // (v2.9.6) New plugins vs the previous snapshot:
                // Refresh reports added/removed list changes.
                // First-ever load (no snapshot) is not "new".
                val oldInternals = snapshotRowsFor(repo)
                    .map { it.str("internalName", "") }
                    .filter { it.isNotBlank() }.toSet()
                val addedCount = if (oldInternals.isEmpty()) 0 else
                    result.wrappers.map { it.plugin.internalName }
                        .filter { it.isNotBlank() && it !in oldInternals }
                        .distinct().size
                try {
                    removedCount = reconcileRemovedProviders(repo, result.wrappers, providers)
                } catch (e: Exception) {
                    EngineLogger.log("repo", "reconcile removed providers threw ${e.javaClass.simpleName}")
                }
                // (v2.1.25 Fix 2) Persist the last-good provider rows
                // for this repo (disk, SharedPreferences key
                // "providersSnapshot/<repoId>"): the next cold start
                // serves Home tabs from this snapshot via the
                // providersLocal arm instead of waiting on a network
                // manifest fetch. Best-effort — a failed write must
                // never fail the reply. The snapshot's `on` is never
                // trusted at read time: providersLocal re-joins every
                // row with the live Room ON state, so a toggle takes
                // effect even before the next successful fetch.
                try {
                    // (F4) Empty result never overwrites a
                    // non-empty last-good snapshot.
                    val oldRows = snapshotRowsFor(repo)
                    if (providers.length() > 0 || oldRows.isEmpty()) {
                        // (F10) Null/blank icon/mainUrl/lang/
                        // description in a fresh manifest must
                        // not erase known snapshot metadata.
                        val oldByKey = HashMap<String, JSONObject>()
                        for (row in oldRows) {
                            for (k in listOf(
                                row.str("internalName", ""),
                                row.str("name", ""),
                            )) {
                                if (k.isNotBlank()) oldByKey.putIfAbsent(k, row)
                            }
                        }
                        for (i in 0 until providers.length()) {
                            val row = providers.optJSONObject(i) ?: continue
                            val old = oldByKey[row.str("internalName", "")]
                                ?: oldByKey[row.str("name", "")]
                                ?: continue
                            for (field in listOf(
                                "iconUrl", "mainUrl", "lang",
                                "description", "pluginName",
                            )) {
                                if (row.str(field, "").isBlank() &&
                                    old.str(field, "").isNotBlank()
                                ) row.put(field, old.str(field, ""))
                            }
                            val types = row.optJSONArray("types")
                            val oldTypes = old.optJSONArray("types")
                            if ((types == null || types.length() == 0) &&
                                oldTypes != null && oldTypes.length() > 0
                            ) row.put("types", oldTypes)
                        }
                        EngineApp.setKey(
                            "providersSnapshot", repoId(repo.url),
                            providers.toString(),
                        )
                    }
                } catch (e: Exception) {
                }
                // (v2.6.7 repo icon) Reply carries the fresh repo
                // record so the Added Repos card paints the manifest
                // icon/name in the same catalog load, not the next one.
                val freshRepo = RepositoryManager.getRepositories()
                    .firstOrNull { RepositoryManager.canonicalRepoUrl(it.url) == RepositoryManager.canonicalRepoUrl(repo.url) }
                    ?: repo
                ok(
                    JSONObject()
                        .put("repoId", repoId)
                        .put("catalogueId", catalogueIdOf(repo.url) ?: JSONObject.NULL)
                        .put("repo", repoJson(freshRepo))
                        .put("providers", providers)
                        .put("removedCount", removedCount)
                        .put("healedProviders", removedCount)
                        .put("addedCount", addedCount)
                        .put(
                            "tombstonedKeys",
                            JSONArray(
                                store.providerTombstones().keys()
                                    .asSequence()
                                    .filter {
                                        it.contains("|") &&
                                            !it.substringAfter("|")
                                                .startsWith("@")
                                    }.toList(),
                            ),
                        )
                )
            }
            is RepoPluginsResult.Err -> when (result.kind) {
                RepoLoadError.NETWORK -> err("network_error", "Could not reach the repository")
                RepoLoadError.HTTP -> err("http_error", "The repository returned an error")
                RepoLoadError.PARSE -> err("repo_parse_error", "Could not read that repository")
            }
        }
    }

    // ---- provider-state purge helpers (manifest reconcile /
    // repo delete / import tombstone scrub share these) ----
    // Live rows/order/saved/admin/apiNames are EngineStore's
    // half (purgeProviderKeys / purgeRepoProviderState), profile
    // bundles are ZaynProfiles' half; these wrappers call both
    // and add what neither does: providerOrderAt stamp (an
    // unstamped scrubbed order loses the sync merge to an older
    // stamped list and the removed provider's slot resurrects),
    // savedProvider fallback to the first remaining ON provider
    // (clearing to "" left Home on an arbitrary tab and the
    // remembered key pointing at a gone provider), bundle
    // saved/order stamps, providerPin scrub, and the healed
    // callback. Return = entries changed (0 = nothing healed).

    /** First remaining visible ON provider key, stored
     * providerOrder first — the selected-provider fallback. */
    private fun firstRemainingOnKey(exclude: Set<String> = emptySet()): String {
        val hidden = store.hiddenRepoIds()
        val installed = RepositoryManager.getRepositories()
            .map { repoId(it.url) }.toSet()
        val order = store.getSettingStringList("providerOrder", emptyList())
        return store.providerRowsByKey().values
            .filter { row ->
                val rid = row.key.substringBefore("|", "")
                row.on && !row.autoOff && row.key.contains("|") &&
                    row.key !in exclude && rid in installed &&
                    rid !in hidden &&
                    !store.isProviderTombstoned(row.key, row.updatedAt) &&
                    store.adminProviderVisible(
                        rid, row.key.substringAfter("|", ""),
                    )
            }
            .map { it.key }
            .minByOrNull { key ->
                order.indexOf(key).let { if (it == -1) Int.MAX_VALUE else it }
            } ?: ""
    }

    private fun stampProviderOrderIfChanged(before: List<String>): Boolean {
        if (store.getSettingStringList("providerOrder", emptyList()) == before) {
            return false
        }
        store.setSetting("providerOrderAt", System.currentTimeMillis())
        return true
    }

    /** After a purge that took the saved provider, point
     * savedProvider at the first remaining ON provider instead
     * of leaving it blank/stale. [beforeSaved] is the value
     * captured before the purge helpers cleared it. */
    private fun fixSavedProviderAfterPurge(
        beforeSaved: String,
        doomedKeys: Set<String>,
        doomedRepoIds: Set<String> = emptySet(),
    ): Boolean {
        if (beforeSaved.isBlank()) return false
        val hit = beforeSaved in doomedKeys ||
            doomedRepoIds.any { beforeSaved.startsWith("$it|") }
        if (!hit) return false
        val fallback = firstRemainingOnKey(doomedKeys)
        if (store.getSettingString("savedProvider", "") != fallback) {
            store.setSetting("savedProvider", fallback)
        }
        return true
    }

    /** Non-active profile ids whose stored bundle mentions a
     * doomed key/repo (read-only doc inspection, no save), so
     * the bundle fix-up below touches only those profiles. */
    private fun bundleProfilesContaining(
        doomedKeys: Set<String>,
        doomedRepoIds: Set<String> = emptySet(),
    ): List<String> = try {
        val doc = profiles.doc()
        val activeId = doc.str("activeId", "")
        val arr = doc.optJSONArray("profiles")
        val out = mutableListOf<String>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val profile = arr.optJSONObject(i) ?: continue
                val id = profile.str("id", "")
                if (id.isBlank() || id == activeId) continue
                val bundle = profile.optJSONObject("bundle") ?: continue
                var hit = false
                for (section in listOf("provOn", "provOnAt")) {
                    val map = bundle.optJSONObject(section) ?: continue
                    val keys = map.keys()
                    while (keys.hasNext() && !hit) {
                        val k = keys.next()
                        if (k in doomedKeys ||
                            doomedRepoIds.any { k.startsWith("$it|") }
                        ) hit = true
                    }
                }
                val settings = bundle.optJSONObject("settings")
                if (!hit && settings != null) {
                    val saved = settings.str("savedProvider", "")
                    if (saved in doomedKeys ||
                        doomedRepoIds.any { saved.startsWith("$it|") }
                    ) hit = true
                    val order = settings.optJSONArray("providerOrder")
                    if (!hit && order != null) {
                        for (j in 0 until order.length()) {
                            val k = order.str(j)
                            if (k in doomedKeys ||
                                doomedRepoIds.any { k.startsWith("$it|") }
                            ) {
                                hit = true
                                break
                            }
                        }
                    }
                }
                if (hit) out += id
            }
        }
        out
    } catch (e: Exception) {
        emptyList()
    }

    /** Bundle half of stamp+fallback: the bundle purge clears a
     * doomed savedProvider to "" and leaves providerOrderAt
     * unstamped. For profiles that actually held a doomed key,
     * stamp the order and fall back to that bundle's first
     * remaining ON provider (its own order first). The active
     * profile's bundle is recaptured from the healed live
     * stores, so it needs no edit here. */
    private fun fixBundlesAfterPurge(
        profileIds: List<String>,
        doomedKeys: Set<String>,
        doomedRepoIds: Set<String> = emptySet(),
    ) {
        for (id in profileIds) {
            try {
                profiles.adminEditProfile(id) { bundle ->
                    val settings = bundle.optJSONObject("settings")
                        ?: return@adminEditProfile
                    settings.put(
                        "providerOrderAt", System.currentTimeMillis(),
                    )
                    if (settings.str("savedProvider", "").isBlank()) {
                        val provOn = bundle.optJSONObject("provOn")
                        val orderArr = settings.optJSONArray("providerOrder")
                        val order = if (orderArr == null) emptyList() else
                            (0 until orderArr.length()).map { orderArr.str(it) }
                        val onKeys = provOn?.keys()?.asSequence()
                            ?.filter { k ->
                                provOn.optBoolean(k, false) &&
                                    k !in doomedKeys &&
                                    doomedRepoIds.none { k.startsWith("$it|") }
                            }?.toList() ?: emptyList()
                        onKeys.minByOrNull { k ->
                            order.indexOf(k)
                                .let { if (it == -1) Int.MAX_VALUE else it }
                        }?.let { settings.put("savedProvider", it) }
                    }
                }
            } catch (e: Exception) {
                EngineLogger.log(
                    "repo",
                    "bundle purge fix-up threw ${e.javaClass.simpleName}",
                )
            }
        }
    }

    /** providerPin keys for doomed providers (the store purge
     * helpers do not scrub the pin map). Returns entries cut. */
    private fun scrubProviderPin(
        doomedKeys: Set<String>,
        doomedRepoIds: Set<String> = emptySet(),
    ): Int {
      return try {
        val pin = store.settingsSnapshot(includeHeavy = false)
            .optJSONObject("providerPin") ?: return 0
        var removed = 0
        for (k in pin.keys().asSequence().toList()) {
            if (k in doomedKeys ||
                doomedRepoIds.any { k.startsWith("$it|") }
            ) {
                pin.remove(k)
                removed++
            }
        }
        if (removed > 0) store.setSetting("providerPin", pin)
        removed
      } catch (e: Exception) {
        0
      }
    }

    /** Full purge of provider [keys] ("<repoId>|<name>" and
     * "<repoId>|@<internalName>" forms): live rows, order
     * (+stamp), saved (+fallback), bundles, admin config,
     * remembered API names, pin. [tombstone] records removal
     * tombstones (manifest removal / import scrub); a plain
     * repo delete must not tombstone providers. [notify] fires
     * onProviderStateHealed when anything changed — import
     * passes false and reports healedProviders instead. */
    private fun purgeProviderKeysEverywhere(
        keys: Set<String>,
        tombstone: Boolean,
        notify: Boolean,
        purgeBundles: Boolean = true,
    ): Int {
        val doomed = keys.filter { it.contains("|") }.toSet()
        if (doomed.isEmpty()) return 0
        val beforeOrder = store.getSettingStringList("providerOrder", emptyList())
        val beforeSaved = store.getSettingString("savedProvider", "")
        val adminHad = store.getSettingStringList("providerConfigKeys", emptyList())
            .any { it in doomed }
        val apiNamesHad = store.providerApiNamesMap().let { map ->
            // apiNames keys are "<repoId>|<internalName>"; doomed
            // internal keys carry the "@" form.
            doomed.any { map.has(it) || map.has(it.replace("|@", "|")) }
        }
        val bundleProfiles = if (purgeBundles) {
            bundleProfilesContaining(doomed)
        } else {
            emptyList()
        }
        val hadRow = store.purgeProviderKeys(doomed, tombstone)
        val bundleRemoved = if (purgeBundles) {
            profiles.purgeProviderKeysFromBundles(doomed)
        } else {
            0
        }
        val orderChanged = stampProviderOrderIfChanged(beforeOrder)
        val savedFixed = fixSavedProviderAfterPurge(beforeSaved, doomed)
        fixBundlesAfterPurge(bundleProfiles, doomed)
        val pinRemoved = scrubProviderPin(doomed)
        val changed = hadRow.size + bundleRemoved + pinRemoved +
            (if (orderChanged) 1 else 0) + (if (savedFixed) 1 else 0) +
            (if (adminHad) 1 else 0) + (if (apiNamesHad) 1 else 0)
        if (changed > 0 && notify) notifyProviderStateHealed()
        return changed
    }

    /** Full purge of one repo's provider state (global delete
     * only, never the per-profile hide): rows, order (+stamp),
     * saved (+fallback), bundles, admin config, API names, pin.
     * Providers are NOT tombstoned — re-adding the repo must
     * bring its providers back. */
    private fun purgeRepoEverywhere(rid: String, notify: Boolean): Int {
        if (rid.isBlank()) return 0
        val beforeOrder = store.getSettingStringList("providerOrder", emptyList())
        val beforeSaved = store.getSettingString("savedProvider", "")
        val bundleProfiles = bundleProfilesContaining(emptySet(), setOf(rid))
        val removedRows = store.purgeRepoProviderState(rid)
        val bundleRemoved = profiles.purgeRepoFromBundles(rid)
        val orderChanged = stampProviderOrderIfChanged(beforeOrder)
        val savedFixed = fixSavedProviderAfterPurge(
            beforeSaved, emptySet(), setOf(rid),
        )
        fixBundlesAfterPurge(bundleProfiles, emptySet(), setOf(rid))
        val pinRemoved = scrubProviderPin(emptySet(), setOf(rid))
        val changed = removedRows.size + bundleRemoved + pinRemoved +
            (if (orderChanged) 1 else 0) + (if (savedFixed) 1 else 0)
        if (changed > 0 && notify) notifyProviderStateHealed()
        return changed
    }

    /** Cancel in-flight loads for purged providers and drop
     * their load states, so a download finishing after the
     * purge cannot rewrite the row / reload the .cs3. The
     * generation bump refuses Room writes from a job that
     * survives cancellation (same guard as repo delete). */
    private fun cancelPurgedProviderLoads(
        rid: String,
        names: Set<String>,
        internals: Set<String>,
    ) {
        val keys = names.map { "$rid|$it" } + internals.map { "$rid|@$it" }
        for (key in keys) {
            providerLoadGen.getOrPut(key) { AtomicLong(0) }.incrementAndGet()
            cancelProviderLoad(key)
            providerLoadStates.remove(key)
        }
        // Alias keys (name <-> @internal) hold the same job.
        for ((legacy, canonical) in providerKeyAliases.entries.toList()) {
            if (canonical in keys || legacy in keys) {
                providerLoadGen.getOrPut(legacy) { AtomicLong(0) }
                    .incrementAndGet()
                cancelProviderLoad(legacy)
                providerLoadStates.remove(legacy)
            }
        }
    }

    /** Import tombstone scrub: after merging imported
     * removed-provider tombstones (and the snapshot's rows /
     * order / saved / bundles / admin config), purge every
     * tombstoned provider identity still held locally, so the
     * healed state pushed back to the account no longer carries
     * it. Decision-aware: a row/bundle decision NEWER than the
     * tombstone is a re-add + toggle and is kept. Bundles scrub
     * through the decision-aware profile scrub; live state
     * through purgeProviderKeysEverywhere with tombstone=false
     * (the tombstones are already recorded — restamping them
     * to now would outrank a legitimate re-add decision made
     * after the original removal). Returns healed provider
     * count for backupImport's healedProviders field; the
     * caller owns the push decision, so no healed callback. */
    private suspend fun scrubTombstonedProviderState(): Int {
        val tombstones = store.providerTombstones()
        if (tombstones.length() == 0) return 0
        val rowsByKey = store.providerRowsByKey()
        fun decisionAt(key: String): Long = rowsByKey[key]?.updatedAt ?: 0L
        val apiNamesMap = store.providerApiNamesMap()
        fun rememberedNames(rid: String, internal: String): List<String> {
            val arr = apiNamesMap.optJSONArray("$rid|$internal")
                ?: return emptyList()
            return (0 until arr.length()).map { arr.str(it) }
                .filter { it.isNotBlank() }
        }
        val doomed = mutableSetOf<String>()
        val doomedInternalsByRepo = mutableMapOf<String, MutableSet<String>>()
        val tombKeys = tombstones.keys()
        while (tombKeys.hasNext()) {
            val key = tombKeys.next()
            if (!key.contains("|")) continue
            val rid = key.substringBefore("|")
            val name = key.substringAfter("|")
            val tombAt = tombstones.optLong(key, 0L)
            if (tombAt <= 0L) continue
            if (name.startsWith("@")) {
                val internal = name.removePrefix("@")
                // Only purge the internal identity when some
                // local trace of it exists; a bare tombstone
                // with nothing held heals nothing.
                val names = rememberedNames(rid, internal)
                val repo = findRepo(rid)
                val hasCs3 = repo != null &&
                    storedPluginData(repo, internal) != null
                if (names.isNotEmpty() || hasCs3 ||
                    apiNamesMap.has("$rid|$internal")
                ) {
                    doomed += key
                    doomedInternalsByRepo.getOrPut(rid) { mutableSetOf() } +=
                        internal
                }
                for (n in names) {
                    if (decisionAt("$rid|$n") <= tombAt) doomed += "$rid|$n"
                }
            } else if (decisionAt(key) <= tombAt) {
                doomed += key
            }
        }
        // Snapshot identity: rows naming an API of a tombstoned
        // internal that apiNames no longer remembers.
        for (repo in RepositoryManager.getRepositories()) {
            val rid = repoId(repo.url)
            for (row in snapshotRowsFor(repo)) {
                val internal = row.str("internalName", "")
                if (internal.isBlank()) continue
                val tombAt = tombstones.optLong("$rid|@$internal", 0L)
                if (tombAt <= 0L) continue
                for (n in listOf(
                    row.str("name", ""), row.str("pluginName", ""),
                )) {
                    if (n.isNotBlank() && decisionAt("$rid|$n") <= tombAt) {
                        doomed += "$rid|$n"
                    }
                }
            }
        }
        if (doomed.isEmpty()) {
            // Bundles may still hold tombstoned keys the live
            // stores no longer do.
            val bundleRemoved = profiles.scrubTombstonedFromBundles()
            return if (bundleRemoved > 0) 1 else 0
        }
        val bundleProfiles = bundleProfilesContaining(doomed)
        var changed = purgeProviderKeysEverywhere(
            doomed, tombstone = false, notify = false,
            purgeBundles = false,
        )
        changed += profiles.scrubTombstonedFromBundles()
        fixBundlesAfterPurge(bundleProfiles, doomed)
        for ((rid, internals) in doomedInternalsByRepo) {
            val repo = findRepo(rid) ?: continue
            val names = doomed.filter { it.startsWith("$rid|") }
                .map { it.substringAfter("|") }
                .filter { !it.startsWith("@") }.toSet()
            cancelPurgedProviderLoads(rid, names, internals)
            changed += deleteStoredPluginFiles(repo, internals)
        }
        if (changed == 0) return 0
        val identities = doomed.count { !it.substringAfter("|").startsWith("@") } +
            doomedInternalsByRepo.values.sumOf { it.size }
        EngineLogger.log(
            "backup",
            "tombstone scrub healed providers=$identities changed=$changed",
        )
        return if (identities > 0) identities else 1
    }

    /** Delete stored .cs3 files (+ registry entries, unload)
     * for [internals] of [repo]. A file already gone still
     * needs its registry entry dropped — deletePlugin only
     * unregisters when the file deletes, so recreate an empty
     * file for it to delete. Returns files removed. */
    private suspend fun deleteStoredPluginFiles(
        repo: RepositoryData,
        internals: Set<String>,
    ): Int {
        var removed = 0
        for (internal in internals) {
            val data = storedPluginData(repo, internal)
            val file = data?.let { File(it.filePath) }
                ?: PluginManager.getPluginPath(activity, internal, repo.url)
            try {
                if (!file.exists()) {
                    file.parentFile?.mkdirs()
                    file.createNewFile()
                }
                if (PluginManager.deletePlugin(file)) removed++
                else {
                    PluginManager.unloadPlugin(file.absolutePath)
                    if (file.exists() && file.delete()) removed++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EngineLogger.log(
                    "repo",
                    "delete removed plugin $internal threw ${e.javaClass.simpleName}",
                )
            }
        }
        return removed
    }

    /** (v2.6.4) Purge providers a successful manifest no longer
        lists. Identity comes from the OLD snapshot rows (name ->
        internalName) vs the new manifest's internalNames, so a
        multi-API plugin's per-API ON rows are purged with it and a
        renamed provider still in the manifest is never touched.
        Tombstones stop older cloud/profile snapshots resurrecting
        the rows; the .cs3 is unloaded + deleted.
        (v2.9.7 clean-snapshot heal) The snapshot is no longer
        the only identity source: when it was already overwritten
        clean (or a cloud restore re-imported the rows after the
        snapshot healed), absent providers survived as live ON
        rows / order / saved / bundle / admin / apiNames / .cs3
        entries and Home kept tabbing them into provider_not_found.
        A successful NON-EMPTY manifest now also purges every
        absent identity those stores still hold for this repo.
        An empty manifest still purges nothing (upstream accident
        guard), and a failed fetch never reaches here. */
    private suspend fun reconcileRemovedProviders(
        repo: RepositoryData,
        wrappers: List<PluginWrapper>,
        providers: JSONArray,
    ): Int {
        // Empty-manifest guard: an upstream accident returning []
        // must not wipe every installed provider.
        if (wrappers.isEmpty()) return 0
        val rid = repoId(repo.url)
        val manifestInternals = wrappers.map { it.plugin.internalName }
            .filter { it.isNotBlank() }.toSet()
        val manifestNames = mutableSetOf<String>()
        for (w in wrappers) manifestNames += w.plugin.name
        for (i in 0 until providers.length()) {
            providers.optJSONObject(i)?.str("name", "")?.takeIf { it.isNotBlank() }
                ?.let { manifestNames += it }
            providers.optJSONObject(i)?.str("pluginName", "")
                ?.takeIf { it.isNotBlank() }?.let { manifestNames += it }
        }
        // Remembered/loaded API names of manifest plugins are
        // present even when this fetch's rows collapsed to the
        // plugin name (unloaded, unremembered at row-build time):
        // a live ON row under such a name must never purge.
        val apiNamesMap = store.providerApiNamesMap()
        fun rememberedNames(internal: String): List<String> {
            val arr = apiNamesMap.optJSONArray("$rid|$internal")
                ?: return emptyList()
            return (0 until arr.length()).map { arr.str(it) }
                .filter { it.isNotBlank() }
        }
        for (internal in manifestInternals) {
            manifestNames += rememberedNames(internal)
            val data = storedPluginData(repo, internal)
            if (data != null) {
                manifestNames += APIHolder.allProviders
                    .filter { it.sourcePlugin == data.filePath }
                    .map { it.name }
            }
        }
        val oldRows = snapshotRowsFor(repo)
        for (row in oldRows) {
            if (row.str("internalName", "") in manifestInternals) {
                row.str("name", "").takeIf { it.isNotBlank() }
                    ?.let { manifestNames += it }
                row.str("pluginName", "").takeIf { it.isNotBlank() }
                    ?.let { manifestNames += it }
            }
        }
        // Provider is back in the manifest: its tombstone goes.
        store.clearProviderTombstones(
            manifestNames.map { "$rid|$it" } + manifestInternals.map { "$rid|@$it" },
        )
        val purgeInternals = mutableSetOf<String>()
        val purgeNames = mutableSetOf<String>()
        // (1) Snapshot identity: internals the manifest dropped.
        for (row in oldRows) {
            val internal = row.str("internalName", "")
            if (internal.isBlank() || internal in manifestInternals) continue
            purgeInternals += internal
            row.str("name", "").takeIf { it.isNotBlank() }
                ?.let { purgeNames += it }
            row.str("pluginName", "").takeIf { it.isNotBlank() }
                ?.let { purgeNames += it }
        }
        // (2) Remembered API names: internals absent from the
        // manifest (clean snapshot, stale restore) purge with
        // every name they ever expanded to.
        val apiInternalByName = mutableMapOf<String, String>()
        val apiKeys = apiNamesMap.keys()
        while (apiKeys.hasNext()) {
            val k = apiKeys.next()
            if (!k.startsWith("$rid|")) continue
            val internal = k.substringAfter("|")
            val names = rememberedNames(internal)
            for (n in names) apiInternalByName.putIfAbsent(n, internal)
            if (internal !in manifestInternals) {
                purgeInternals += internal
                purgeNames += names
            }
        }
        for (internal in purgeInternals) {
            purgeNames += rememberedNames(internal)
        }
        // (3) Stored .cs3 registry: downloaded plugins whose
        // internalName the manifest no longer lists, plus the
        // API names they registered while loaded.
        val folder = PluginManager.getPluginSanitizedFileName(repo.url)
        val storedAbsent = PluginManager.getPluginsOnline().filter {
            it.filePath.contains("/$folder/") &&
                it.internalName.isNotBlank() &&
                it.internalName !in manifestInternals
        }
        for (data in storedAbsent) {
            purgeInternals += data.internalName
            purgeNames += APIHolder.allProviders
                .filter { it.sourcePlugin == data.filePath }
                .map { it.name }
            purgeNames += rememberedNames(data.internalName)
        }
        // (4) Live rows / order / saved / admin keys for this
        // repo naming a provider the manifest does not list
        // (and no manifest plugin expands to).
        fun noteAbsentName(name: String) {
            if (name.isBlank() || name in manifestNames) return
            purgeNames += name
            apiInternalByName[name]?.takeIf { it !in manifestInternals }
                ?.let { purgeInternals += it }
        }
        for (key in store.providerRowsByKey().keys) {
            if (key.startsWith("$rid|")) noteAbsentName(key.substringAfter("|"))
        }
        for (key in store.getSettingStringList("providerOrder", emptyList())) {
            if (key.startsWith("$rid|")) noteAbsentName(key.substringAfter("|"))
        }
        store.getSettingString("savedProvider", "").takeIf {
            it.startsWith("$rid|")
        }?.let { noteAbsentName(it.substringAfter("|")) }
        for (key in store.getSettingStringList("providerConfigKeys", emptyList())) {
            if (key.startsWith("$rid|")) noteAbsentName(key.substringAfter("|"))
        }
        // (6) Profile bundles: a non-active profile may still
        // hold the absent provider (ON/order/saved) when every
        // live store is already clean — switching to it would
        // resurrect the tab. Read-only doc inspection.
        try {
            val doc = profiles.doc()
            val arr = doc.optJSONArray("profiles")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val bundle = arr.optJSONObject(i)
                        ?.optJSONObject("bundle") ?: continue
                    for (section in listOf("provOn", "provOnAt")) {
                        val map = bundle.optJSONObject(section) ?: continue
                        val keys = map.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            if (k.startsWith("$rid|")) {
                                noteAbsentName(k.substringAfter("|"))
                            }
                        }
                    }
                    val settings = bundle.optJSONObject("settings")
                    if (settings != null) {
                        val order = settings.optJSONArray("providerOrder")
                        if (order != null) {
                            for (j in 0 until order.length()) {
                                val k = order.str(j)
                                if (k.startsWith("$rid|")) {
                                    noteAbsentName(k.substringAfter("|"))
                                }
                            }
                        }
                        settings.str("savedProvider", "").takeIf {
                            it.startsWith("$rid|")
                        }?.let { noteAbsentName(it.substringAfter("|")) }
                    }
                }
            }
        } catch (e: Exception) {
        }
        // A name the manifest still lists (rename / sibling API)
        // is never purged, whatever a stale store says. The same
        // holds for a normalised-equivalent spelling of a listed
        // name/internalName (plugin-name row vs API-name row):
        // identity equivalence is not absence.
        purgeNames.removeAll(manifestNames)
        purgeInternals.removeAll(manifestInternals)
        val manifestNorms = (manifestNames + manifestInternals).map {
            normaliseName(stripProviderSuffix(it))
        }.toSet()
        purgeNames.removeAll {
            normaliseName(stripProviderSuffix(it)) in manifestNorms
        }
        // (repo-declared suppression) A suppressed inner is not a
        // removed provider: its plugin is still in the manifest
        // and suppression migration already purged its state
        // without a tombstone, so lifting the repo metadata
        // brings it back. Never tombstone it here.
        purgeNames.removeAll { store.isSuppressedApi(rid, it) }
        // (5) Tombstoned order/saved entries of OTHER repos: the
        // selected/order state must not keep pointing at a
        // provider another repo's manifest already removed.
        val rowsByKey = store.providerRowsByKey()
        val tombstonedKeys = mutableSetOf<String>()
        for (key in store.getSettingStringList("providerOrder", emptyList())) {
            if (!key.contains("|") || key.startsWith("$rid|")) continue
            val decisionAt = rowsByKey[key]?.updatedAt ?: 0L
            if (store.isProviderTombstoned(key, decisionAt)) {
                tombstonedKeys += key
            }
        }
        store.getSettingString("savedProvider", "").takeIf {
            it.contains("|") && !it.startsWith("$rid|")
        }?.let { key ->
            val decisionAt = rowsByKey[key]?.updatedAt ?: 0L
            if (store.isProviderTombstoned(key, decisionAt)) {
                tombstonedKeys += key
            }
        }
        // Orphan .cs3 files in the repo folder that no manifest
        // plugin owns (download outlived its provider, registry
        // already clean) purge even when nothing else does.
        val expectedCs3 = manifestInternals.map {
            PluginManager.getPluginSanitizedFileName(it) + ".cs3"
        }.toSet()
        val orphanCs3 = try {
            PluginManager.getPluginPath(activity, "probe", repo.url)
                .parentFile?.listFiles()
                ?.filter {
                    it.isFile && it.name.endsWith(".cs3") &&
                        it.name !in expectedCs3
                } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        if (purgeNames.isEmpty() && purgeInternals.isEmpty() &&
            tombstonedKeys.isEmpty() && orphanCs3.isEmpty()
        ) {
            return 0
        }
        cancelPurgedProviderLoads(rid, purgeNames, purgeInternals)
        val doomedKeys = purgeNames.map { "$rid|$it" }.toSet() +
            purgeInternals.map { "$rid|@$it" } + tombstonedKeys
        var changed = purgeProviderKeysEverywhere(
            doomedKeys, tombstone = true, notify = false,
        )
        // .cs3 files: registry entries for absent internals, and
        // orphan files in the repo folder no manifest plugin
        // owns (a download that outlived its provider). A file
        // already gone still needs its registry entry dropped —
        // deletePlugin only unregisters when the file deletes,
        // so recreate an empty file for it to delete.
        var cs3Removed = deleteStoredPluginFiles(repo, purgeInternals)
        for (file in orphanCs3) {
            try {
                if (PluginManager.deletePlugin(file) || file.delete()) {
                    cs3Removed++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
        changed += cs3Removed
        if (changed > 0) notifyProviderStateHealed()
        // Removed count for the Refresh result: distinct purged
        // providers (internals + names no purged internal covers).
        val coveredNames = purgeInternals.flatMap { rememberedNames(it) }.toSet()
        val identityCount = purgeInternals.size +
            purgeNames.count { it !in coveredNames } +
            tombstonedKeys.size
        val removedCount = if (identityCount > 0) identityCount
            else if (cs3Removed > 0) cs3Removed else 0
        EngineLogger.log(
            "repo",
            "reconcile removed providers repo=$rid removed=" +
                "${purgeInternals.joinToString(",")} purgedRows=${purgeNames.size} " +
                "cs3=$cs3Removed changed=$changed",
        )
        return removedCount
    }

    /**
     * (v2.9.4) Repo refresh sweep: force-fetch every repo
     * manifest, reconcile removed providers instantly
     * (ON rows/order/saved/.cs3 purged, tombstoned),
     * overwrite snapshots. ON/order of remaining providers
     * untouched. Honest aggregate for the Refresh button
     * and auto refresh on app/Providers open.
     */
    private suspend fun repoRefreshAll(): JSONObject {
        val hidden = store.hiddenRepoIds()
        var reposOk = 0
        var reposFailed = 0
        var removed = 0
        var added = 0
        for (repo in RepositoryManager.getRepositories()) {
            val id = repoId(repo.url)
            if (id in hidden) continue
            try {
                val r = repoProviders(id, force = true)
                if (r.optBoolean("ok", false)) {
                    reposOk++
                    removed += r.optJSONObject("data")
                        ?.optInt("removedCount", 0) ?: 0
                    added += r.optJSONObject("data")
                        ?.optInt("addedCount", 0) ?: 0
                } else reposFailed++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reposFailed++
            }
        }
        EngineLogger.log(
            "repo",
            "repoRefresh ok=$reposOk failed=$reposFailed removed=$removed",
        )
        return ok(
            JSONObject()
                .put("reposOk", reposOk)
                .put("reposFailed", reposFailed)
                .put("removed", removed)
                .put("added", added),
        )
    }

    /**
     * (v2.1.25 Fix 2) Local-first ON-provider list for Home tabs.
     * Pure local state, no network anywhere on this path:
     *  - repos come from the stored repo list (disk, SharedPreferences);
     *  - provider metadata (name, internalName, lang, mainUrl, types)
     *    comes from the last-good snapshot written by
     *    repoProvidersLocked on every successful manifest fetch;
     *  - ON / autoOff / health are re-read LIVE from the Room rows,
     *    so a toggle (or a repo removal) takes effect immediately,
     *    even before the next successful fetch — the snapshot's own
     *    `on` field is never trusted.
     * An ON pair with no snapshot row (turned ON from a stored .cs3
     * while the manifest never fetched) still gets a degraded row —
     * name + parent, empty lang/mainUrl — so its tab appears instead
     * of vanishing until the next fetch. NSFW-only providers stay
     * hidden while NSFW is off (types from the snapshot; a degraded
     * row has no types to judge by and is shown — its feed is
     * ungated the same way, so no new content is exposed).
     * Row shape matches repoProviders (plus repoId/parent), so the
     * caller parses it with the same code. Order matches
     * fetchProviders: stored providerOrder first, then manifest
     * (repo JSON) order.
     */
    private fun providersLocal(nsfw: Boolean): JSONObject {
        val out = JSONArray()
        // (v2.1.29 E-53) One batched row query for the whole list.
        val rowsByKey = store.providerRowsByKey()
        // Live ON pairs, keyed "repoId|name" — derived from the
        // same batched read (v2.1.38 perf: providerOnPairs() was a
        // second full providers-table scan in the same call).
        val onPairs = rowsByKey.values
            .filter { it.on && it.key.contains("|") }
            // Removed-from-manifest providers never tab, even
            // when a stale ON row survives (clean snapshot /
            // restore race): the tombstone wins unless this
            // row's decision is newer (re-added + toggled).
            // The manifest reconcile purges the row itself;
            // this read path must not resurrect it meanwhile.
            .filter { !store.isProviderTombstoned(it.key, it.updatedAt) }
            .map { it.key.substringBefore("|") to it.key.substringAfter("|") }
            // (repo-declared suppression) Suppressed inners never tab.
            .filter { !store.isSuppressedApi(it.first, it.second) }
            // (v2.7.5 Providers lock) Locked: Home tabs only for
            // configured providers.
            .filter { store.adminProviderVisible(it.first, it.second) }
        val onKeys = onPairs.map { "${it.first}|${it.second}" }.toSet()
        val seen = mutableSetOf<String>()
        // (v2.1.44 profile isolation) repos() already hid these;
        // providersLocal did not, so another profile's repo
        // providers tabbed (and filter-scanned) in this profile.
        val hiddenRepos = store.hiddenRepoIds()
        for (repo in RepositoryManager.getRepositories()) {
            val rid = repoId(repo.url)
            if (rid in hiddenRepos) continue
            // Last-good snapshot for this repo (or none on first launch).
            val snapshotRows: List<JSONObject> = snapshotRowsFor(repo)
            for (row in snapshotRows) {
                val name = row.str("name", "")
                if (name.isBlank()) continue
                val key = "$rid|$name"
                if (key !in onKeys) continue
                if (!seen.add(key)) continue
                if (rowsByKey["$rid|$name"]?.autoOff == true) continue
                if (pluginHasNoApiByInternalName(repo, row.str("internalName", ""))) continue
                val types = (0 until (row.optJSONArray("types")?.length() ?: 0)).map { k ->
                    row.optJSONArray("types")!!.str(k, "")
                }
                // NSFW-only providers stay hidden while NSFW is off (HomeViewModel rule).
                if (types.isNotEmpty() && !nsfw && types.all { it == "NSFW" }) continue
                // The exact Room row is already in rowsByKey (key
                // is in onKeys, which came from those rows) — pass
                // it instead of re-querying per provider.
                out.put(localProviderRow(repo, row, name, rowsByKey[key]))
            }
            // Degraded rows for ON pairs the snapshot never saw.
            for ((pairRepoId, pairName) in onPairs) {
                if (pairRepoId != rid) continue
                val key = "$rid|$pairName"
                if (key in seen) continue
                if (rowsByKey["$rid|$pairName"]?.autoOff == true) continue
                // noApi from the stored .cs3 when it can be found
                // (name-tolerant, same matcher the toggle uses); an
                // unresolvable name is shown, never hidden — the
                // background refresh corrects it.
                val local = localPluginData(repo, pairName)
                // (v2.6.2) Expected-API zero-API keeps its tab
                // (feed repairs / fails honestly); only a true
                // plugin-only plugin stays hidden.
                val noApi = local?.let { (data, apis) ->
                    apis.isEmpty() && PluginManager.plugins.containsKey(data.filePath) &&
                        !providerExpectedApis(repo, pairName, data.internalName)
                } ?: false
                if (noApi) continue
                // (v2.1.28 Fix 1) An ON pair stored under a PLUGIN name
                // whose real MainAPI names are remembered must tab as
                // those APIs, never as the plugin name: a plugin-name
                // tab cannot resolve to one API (multi-API) and shows
                // the "wrong name" until a network refresh expands it.
                // (v2.1.29 multi-API tabs) Remembered names must also
                // resolve when the .cs3 is not on disk yet (just
                // toggled ON, or account-restored apiNames on a fresh
                // device): the snapshot row carries the internalName.
                // Before, local==null skipped expansion and Home got
                // one plugin-named tab ("CNC Verse").
                val rememberedInternal = local?.first?.internalName
                    ?: snapshotRowFor(repo, pairName)?.str("internalName", "")
                        ?.takeIf { it.isNotBlank() }
                val remembered = rememberedInternal?.let {
                    store.providerApiNames(rid, it)
                } ?: emptyList()
                if (remembered.isNotEmpty() && pairName !in remembered) {
                    seen.add(key)
                    for (apiName in remembered) {
                        if (store.isProviderTombstoned(
                                "$rid|$apiName",
                                rowsByKey["$rid|$apiName"]?.updatedAt ?: 0L,
                            )
                        ) continue
                        val apiKey = "$rid|$apiName"
                        if (!seen.add(apiKey)) continue
                        out.put(
                            JSONObject()
                                .put("key", apiKey)
                                .put("repoId", rid)
                                .put("name", apiName)
                                .put("parent", repo.name)
                                .put("internalName", rememberedInternal ?: JSONObject.NULL)
                                .put("pluginName", pairName)
                                .put("lang", JSONObject.NULL)
                                .put("mainUrl", JSONObject.NULL)
                                .put("iconUrl", snapshotRowFor(repo, pairName)?.str("iconUrl", "")?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
                                .put("types", JSONArray())
                                .put("on", true)
                                .put("autoOff", false)
                                .put("health", rowsByKey["$rid|$apiName"]?.health ?: JSONObject.NULL)
                                .put("notLoaded", true)
                                .put("noApi", false)
                        )
                    }
                    continue
                }
                seen.add(key)
                out.put(
                    JSONObject()
                        .put("key", key)
                        .put("repoId", rid)
                        .put("name", pairName)
                        .put("parent", repo.name)
                        .put("internalName", JSONObject.NULL)
                        .put("pluginName", JSONObject.NULL)
                        .put("lang", JSONObject.NULL)
                        .put("mainUrl", JSONObject.NULL)
                        .put("iconUrl", snapshotRowFor(repo, pairName)?.str("iconUrl", "")?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
                        .put("types", JSONArray())
                        .put("on", true)
                        .put("autoOff", false)
                        .put("health", rowsByKey["$rid|$pairName"]?.health ?: JSONObject.NULL)
                        .put("notLoaded", true)
                        .put("noApi", false)
                )
            }
        }
        // (v2.1.46 duplicate providers) Two plugins of one family
        // (MovieBoxProvider + MovieBoxProviderIN, both ON) tabbed as
        // TWO Home providers here while CloudStream shows one: their
        // MainAPI names differ only by the region suffix
        // (MovieBox / MovieBoxIN), so the exact-name dedupe above
        // never merged them, and both tabs loaded the same catalogue
        // (and both were searched). Collapse one family per repo to
        // ONE tab — the region (IN) variant wins, then the higher
        // plugin version — without touching either ON row: turning
        // the winner OFF in the repo list brings the other back.
        // Families whose known mainUrl hosts genuinely differ are
        // different sites and are never merged.
        val deduped = run {
            val all = (0 until out.length()).map { out.optJSONObject(it) }
            val groups = all.groupBy { it.str("repoId", "") + "|" + duplicateProviderStem(it.str("name", "")) }
            val keep = mutableSetOf<JSONObject>()
            for ((_, group) in groups) {
                if (group.size == 1) { keep += group[0]; continue }
                val hosts = group.mapNotNull { row ->
                    val u = row.str("mainUrl", "")
                    if (u.isBlank()) null else try { java.net.URI(u).host?.lowercase() } catch (e: Exception) { null }
                }.toSet()
                if (hosts.size > 1) { keep += group; continue }
                keep += group.sortedWith(
                    compareByDescending<JSONObject> {
                        val n = normaliseName(it.str("name", ""))
                        if (n.endsWith("in") && n.length > duplicateProviderStem(it.str("name", "")).length) 1 else 0
                    }.thenByDescending { it.optInt("version", 0) },
                ).first()
            }
            all.filter { it in keep }
        }
        // (v2.1.68) Stored providerOrder first; unordered keep
        // manifest (repo JSON) order — snapshot rows are in
        // plugins.json order with inner APIs grouped, repos in
        // stored order, and the stable sort preserves both.
        // Default (no arrangement / after reset) = repo order.
        val order = try { store.getSettingStringList("providerOrder", emptyList()) } catch (e: Exception) { emptyList() }
        val rows = deduped
        val sorted = rows.sortedWith(
            compareBy<JSONObject> { order.indexOf(it.str("key", "")).let { idx -> if (idx == -1) Int.MAX_VALUE else idx } },
        )
        val arr = JSONArray()
        for (r in sorted) arr.put(r)
        // Home clears its remembered selected provider when it
        // is tombstoned/absent instead of restoring it forever:
        // ship the tombstone keys (name form only) and the
        // healed savedProvider alongside the tabs.
        val tombstoneMap = store.providerTombstones()
        val tombstonedKeys = JSONArray()
        val tombKeys = tombstoneMap.keys()
        while (tombKeys.hasNext()) {
            val k = tombKeys.next()
            if (k.contains("|") && !k.substringAfter("|").startsWith("@")) {
                tombstonedKeys.put(k)
            }
        }
        return JSONObject()
            .put("providers", arr)
            .put("tombstonedKeys", tombstonedKeys)
            .put(
                "savedProvider",
                store.getSettingString("savedProvider", ""),
            )
    }

    /** (v2.1.28 Fix 1) Snapshot rows for one repo joined with live
     * Room state (on/autoOff/health/loadState re-read, snapshot `on`
     * never trusted). Empty providers + snapshot=false when no
     * manifest fetch ever succeeded for this repo. */
    private fun repoProvidersLocal(repoId: String): JSONObject {
        val repo = findRepo(repoId) ?: return err("repo_not_found", "Repository not found")
        val rid = repoId(repo.url)
        if (rid in store.hiddenRepoIds()) return err("repo_not_found", "Repository not found")
        val rows = snapshotRowsFor(repo)
        // (v2.1.38 perf) One batched Room read for the whole repo:
        // providerRowSnapshot per snapshot row was one query per
        // provider (hundreds on a big repo), plus a full-table
        // scan on every exact-key miss. Lookup semantics are
        // identical to EngineStore.providerRow: exact key first,
        // else a UNIQUE normalised-name match in this repo.
        val rowsByKey = store.providerRowsByKey()
        val byNormalised = HashMap<String, MutableList<ProviderRow>>()
        for ((key, liveRow) in rowsByKey) {
            if (!key.startsWith("$rid|")) continue
            val norm = normaliseName(key.substringAfter("|", key))
            byNormalised.getOrPut(norm) { mutableListOf() }.add(liveRow)
        }
        fun liveRowFor(name: String): ProviderRow? {
            rowsByKey["$rid|$name"]?.let { return it }
            val matches = byNormalised[normaliseName(name)] ?: return null
            return if (matches.size == 1) matches[0] else null
        }
        val out = JSONArray()
        for (row in rows) {
            val name = row.str("name", "")
            if (name.isBlank()) continue
            val live = liveRowFor(name)
            val loadInfo = loadInfoFor(rid, name)
            // (v2.1.39 provider auto-OFF fix) A snapshot plugin-name
            // row outlives its Room row: turning the plugin ON
            // expands to per-API ON rows and DELETES the plugin-name
            // row, so this join found no live row and painted the
            // switch OFF ("ON korlei automatic OFF") until the
            // network catalog landed. If any remembered API of this
            // plugin is ON, the plugin row is ON.
            val rememberedOn = if (live?.on == true) true else {
                val internal = row.str("internalName", "")
                internal.isNotBlank() && name == row.str("pluginName", name) &&
                    store.providerApiNames(rid, internal).any { apiName ->
                        apiName != name && rowsByKey["$rid|$apiName"]?.on == true
                    }
            }
            out.put(JSONObject(row.toString())
                .put("on", live?.on == true || rememberedOn)
                .put("autoOff", live?.autoOff ?: false)
                .put("health", live?.health ?: JSONObject.NULL)
                .put("loadState", loadInfo?.state ?: row.str("loadState", "idle"))
                .put("loadError", loadInfo?.error ?: JSONObject.NULL))
        }
        // (v2.9.0) Degraded ON rows: providers the account has ON
        // but the snapshot never saw (manifest never fetched on
        // this device) still count and show as ON instead of the
        // repo reading 0 providers / 0 ON while ON state exists.
        // Name + ON only — no invented metadata; the network
        // catalog replaces these with full rows when it lands.
        val shownNames = (0 until out.length())
            .mapNotNull { out.optJSONObject(it)?.str("name", "") }
            .toSet()
        for ((key, liveRow) in rowsByKey) {
            if (!key.startsWith("$rid|") || !liveRow.on) continue
            // Tombstoned (removed from manifest) rows never
            // repaint as ON here; reconcile purges them.
            if (store.isProviderTombstoned(key, liveRow.updatedAt)) continue
            val name = key.substringAfter("|")
            if (name.isBlank() || name in shownNames) continue
            if (!store.adminProviderVisible(rid, name)) continue
            out.put(
                JSONObject()
                    .put("name", name)
                    .put("internalName", "")
                    .put("pluginName", name)
                    .put("lang", JSONObject.NULL)
                    .put("version", JSONObject.NULL)
                    .put("status", 0)
                    .put("on", true)
                    .put("autoOff", liveRow.autoOff)
                    .put("loadState", loadInfoFor(rid, name)?.state ?: "idle")
                    .put("loadError", loadInfoFor(rid, name)?.error ?: JSONObject.NULL)
                    .put("health", liveRow.health ?: JSONObject.NULL)
                    .put("healthDetail", JSONObject.NULL)
                    .put("hasSettings", false)
                    .put("mainUrl", JSONObject.NULL)
                    .put("types", JSONArray())
                    .put("iconUrl", JSONObject.NULL)
                    .put("description", JSONObject.NULL)
                    .put("authors", JSONArray())
                    .put("fileSize", JSONObject.NULL)
                    .put("notLoaded", true)
                    .put("noApi", false)
            )
        }
        return JSONObject().put("repoId", rid).put("snapshot", rows.isNotEmpty()).put("providers", out)
    }

    // (v2.1.29 E-53) Parsed snapshot cache keyed by repo + raw content.
    private val snapshotCache = ConcurrentHashMap<String, Pair<String, List<JSONObject>>>()

    /** Last-good snapshot rows for one repo (disk, no network). */
    private fun snapshotRowsFor(repo: RepositoryData): List<JSONObject> = try {
        val rid = repoId(repo.url)
        val raw = EngineApp.getKey<String>("providersSnapshot", rid)
        if (raw.isNullOrBlank()) emptyList()
        else {
            val cached = snapshotCache[rid]
            val rows = if (cached != null && cached.first == raw) cached.second
            else {
                val arr = JSONArray(raw)
                val parsed = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                if (snapshotCache.size > 32) snapshotCache.clear()
                snapshotCache[rid] = raw to parsed
                parsed
            }
            // (repo-declared suppression) A snapshot written before
            // the declaration still carries the suppressed inner's
            // row; it must not tab / count / resolve from here.
            // Filtered at read time (cache keeps the raw rows, so
            // lifting the metadata restores them).
            rows.filter {
                !store.isSuppressedApi(rid, it.str("name", ""))
            }
        }
    } catch (e: Exception) {
        emptyList()
    }

    /** Snapshot row matching a provider name (row name, plugin name
     * or internalName, normalised) — proof the provider exists in
     * this repo without a manifest fetch. */
    private fun snapshotRowFor(repo: RepositoryData, providerName: String): JSONObject? {
        val rows = snapshotRowsFor(repo)
        rows.firstOrNull { it.str("name", "") == providerName }?.let { return it }
        val want = normaliseName(providerName)
        // (v2.1.29 E-39) Ambiguous normalised match = refuse.
        val matches = rows.filter { row ->
            listOf(row.str("name", ""), row.str("pluginName", ""), row.str("internalName", ""))
                .any { it.isNotBlank() && normaliseName(it) == want }
        }
        return if (matches.size == 1) matches[0] else null
    }

    /** (v2.1.75) Stamp each item's real provider icon identity
     * (repo JSON iconUrl + pluginName) from the provider
     * snapshots, matching by provider/api/plugin name across
     * this profile's repos (ON or OFF). Search/Library/Downloads
     * cards previously received only the provider NAME, so the
     * UI could only online-search or show the letter tile
     * (Castle TV "C" in Search, real icon on Home). Additive
     * fields; unknown provider = fields absent, never invented.
     * An ON provider's repo wins a same-name tie. */
    private fun enrichProviderIcons(data: JSONObject): JSONObject {
        try {
            val arr = data.optJSONArray("items") ?: data.optJSONArray("results")
                ?: return data
            if (arr.length() == 0) return data
            val hidden = store.hiddenRepoIds()
            val onKeys = try {
                store.providerRowsByKey().values
                    .filter { it.on }.map { it.key }.toSet()
            } catch (e: Exception) {
                emptySet()
            }
            // (F10) repoId|name -> icon (exact identity first);
            // name -> candidates, used only when unambiguous
            // (one distinct icon, or exactly one ON candidate).
            val byRepoName = HashMap<String, Pair<String, String>>()
            val byName = HashMap<String, MutableList<Triple<String, String, Boolean>>>()
            // (plugin-auto round) name -> identity candidates
            // (repoId, apiName, on) for Library/Downloads rows
            // that carry only a provider name: blank-title
            // enrichment probed with a blank repoId and could
            // resolve the wrong repo's same-named provider.
            // Stamped only when unambiguous (one candidate, or
            // exactly one ON candidate).
            val identityByName =
                HashMap<String, MutableList<Triple<String, String, Boolean>>>()
            for (repo in RepositoryManager.getRepositories()) {
                val rid = repoId(repo.url)
                if (rid in hidden) continue
                for (row in snapshotRowsFor(repo)) {
                    val icon = row.str("iconUrl", "")
                    val plugin = row.str("pluginName", "")
                    val rowName = row.str("name", "")
                    val on = "$rid|$rowName" in onKeys
                    if (rowName.isNotBlank()) {
                        for (k in listOf(rowName, normaliseName(rowName))) {
                            val list = identityByName.getOrPut(k) { mutableListOf() }
                            val cand = Triple(rid, rowName, on)
                            if (cand !in list) list.add(cand)
                        }
                    }
                    if (icon.isBlank()) continue
                    if (rowName.isNotBlank()) {
                        byRepoName["$rid|$rowName"] = icon to plugin
                        byRepoName["$rid|${normaliseName(rowName)}"] =
                            icon to plugin
                    }
                    for (n in listOf(
                        rowName, plugin, row.str("internalName", ""),
                    )) {
                        if (n.isBlank()) continue
                        for (k in listOf(n, normaliseName(n))) {
                            val list = byName.getOrPut(k) { mutableListOf() }
                            val cand = Triple(icon, plugin, on)
                            if (cand !in list) list.add(cand)
                        }
                    }
                }
            }
            if (byName.isEmpty() && identityByName.isEmpty()) return data
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.str("providerName", "").ifBlank { o.str("apiName", "") }
                if (name.isBlank()) continue
                if (o.str("providerIconUrl", "").isBlank()) {
                    val itemRepoId = o.str("repoId", "")
                    val repoHit = if (itemRepoId.isNotBlank()) {
                        byRepoName["$itemRepoId|$name"]
                            ?: byRepoName["$itemRepoId|${normaliseName(name)}"]
                    } else null
                    if (repoHit != null) {
                        o.put("providerIconUrl", repoHit.first)
                        if (repoHit.second.isNotBlank()) {
                            o.put("providerPluginName", repoHit.second)
                        }
                    } else if (itemRepoId.isBlank()) {
                        // Name-only only when unambiguous: one
                        // distinct icon, or exactly one ON.
                        val cands = byName[name]
                            ?: byName[normaliseName(name)]
                        val onCands = cands?.filter { it.third }.orEmpty()
                        val distinctIcons = cands
                            ?.map { it.first }?.distinct().orEmpty()
                        val hit = when {
                            cands.isNullOrEmpty() -> null
                            distinctIcons.size == 1 -> cands[0]
                            onCands.size == 1 -> onCands[0]
                            else -> null
                        }
                        if (hit != null) {
                            o.put("providerIconUrl", hit.first)
                            if (hit.second.isNotBlank()) {
                                o.put("providerPluginName", hit.second)
                            }
                        }
                    }
                }
                if (o.str("repoId", "").isBlank()) {
                    val cands = identityByName[name]
                        ?: identityByName[normaliseName(name)]
                    val onCands = cands?.filter { it.third }.orEmpty()
                    val pick = when {
                        cands == null || cands.isEmpty() -> null
                        onCands.size == 1 -> onCands[0]
                        cands.size == 1 -> cands[0]
                        else -> null // ambiguous: never invent identity
                    }
                    if (pick != null) {
                        o.put("repoId", pick.first)
                        if (o.str("apiName", "").isBlank()) o.put("apiName", pick.second)
                    }
                }
            }
        } catch (e: Exception) {
            // Icon stamping must never break the underlying read.
        }
        return data
    }

    /** One local-arm row: snapshot metadata + live Room state
     *  ([liveRow] from the caller's batched read, v2.1.38 perf). */
    private fun localProviderRow(repo: RepositoryData, snapshotRow: JSONObject, name: String, liveRow: ProviderRow?): JSONObject {
        val rid = repoId(repo.url)
        val row = liveRow
        return JSONObject()
            .put("key", "$rid|$name")
            .put("repoId", rid)
            .put("name", name)
            .put("parent", repo.name)
            .put("internalName", snapshotRow.str("internalName", "").takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("pluginName", snapshotRow.str("pluginName", "").takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("lang", snapshotRow.str("lang", "").takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("mainUrl", snapshotRow.str("mainUrl", "").takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            // (v2.1.65) Original provider icon for the Home icon
            // tiles — carried from the snapshot so cold-start tabs
            // paint the real icon without a manifest fetch.
            .put("iconUrl", snapshotRow.str("iconUrl", "").takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("types", snapshotRow.optJSONArray("types") ?: JSONArray())
            .put("on", true)
            .put("autoOff", row?.autoOff ?: false)
            .put("health", row?.health ?: JSONObject.NULL)
            .put("version", snapshotRow.optInt("version", 0))
            .put("notLoaded", snapshotRow.optBoolean("notLoaded", true))
            .put("noApi", false)
    }

    /**
     * (v2.6.2 StreamPlay) Does this plugin EXPECT MainAPIs?
     * Remembered API names (it registered before) or manifest /
     * snapshot tvTypes (a content provider declares types; a
     * plugin-only plugin like Mega declares none and registers
     * none). Zero-API + expected = broken load (deferred
     * registration never fired / partial load), repaired and
     * failed honestly; zero-API + not expected = plugin-only,
     * stays hidden (noApi), never an error.
     */
    private fun providerExpectedApis(
        repo: RepositoryData,
        providerName: String,
        internalName: String?,
        plugin: SitePlugin? = null,
    ): Boolean {
        if (!plugin?.tvTypes.isNullOrEmpty()) return true
        if (!internalName.isNullOrBlank() &&
            store.providerApiNames(repoId(repo.url), internalName).isNotEmpty()
        ) return true
        val row = snapshotRowFor(repo, providerName)
            ?: internalName?.let { snapshotRowFor(repo, it) }
        val types = row?.optJSONArray("types")
        if (types != null && types.length() > 0) return true
        if (!internalName.isNullOrBlank()) {
            val wrapper = RepositoryManager.lastGoodWrappers(repo.url)
                ?.firstOrNull { it.plugin.internalName == internalName }
            if (!wrapper?.plugin?.tvTypes.isNullOrEmpty()) return true
        }
        return false
    }

    /**
     * (v2.6.2) provider_not_found forensics in one log fragment:
     * internalName, stored .cs3, loaded-map hit, registered API
     * names, remembered names, cached wrapper, and the per-file
     * load failure code/detail — the old bare
     * "homeFeed provider_not_found" line could not distinguish
     * never-downloaded / load-failed / zero-API-deferred, so
     * StreamPlay's cause stayed invisible. No network: the
     * wrapper comes from the last-good cache / snapshot only.
     */
    private fun providerNotFoundDiag(repoId: String?, providerName: String): String {
        val repo = repoId?.takeIf { it.isNotBlank() }?.let { findRepo(it) }
            ?: return "diag=no-repo"
        val local = localPluginData(repo, providerName)
        val snapshot = snapshotRowFor(repo, providerName)
        val internalName = local?.first?.internalName
            ?: snapshot?.str("internalName", "")?.takeIf { it.isNotBlank() }
        val data = local?.first
            ?: internalName?.let { storedPluginData(repo, it) }
        val apiNames = data?.let { d ->
            APIHolder.allProviders.filter { it.sourcePlugin == d.filePath }
                .map { it.name }
        } ?: emptyList()
        val remembered = internalName?.let {
            store.providerApiNames(repoId(repo.url), it)
        } ?: emptyList()
        val wrapper = internalName?.let { internal ->
            RepositoryManager.lastGoodWrappers(repo.url)
                ?.firstOrNull { it.plugin.internalName == internal }
        }
        val loadFailure = data?.let {
            PluginManager.lastLoadFailureFor(it.filePath)
        }
        val expected = providerExpectedApis(repo, providerName, internalName, wrapper?.plugin)
        return "internalName=${internalName ?: "-"} stored=${data != null} " +
            "fileExists=${data?.let { File(it.filePath).exists() } ?: false} " +
            "containsKey=${data?.let { PluginManager.plugins.containsKey(it.filePath) } ?: false} " +
            "apiNames=$apiNames remembered=$remembered expectedApis=$expected " +
            "wrapper=${wrapper?.let { "${it.plugin.name}/${it.plugin.internalName} tvTypes=${it.plugin.tvTypes}" } ?: "none-cached"} " +
            "snapshotPlugin=${snapshot?.str("pluginName", "")?.takeIf { it.isNotBlank() } ?: "-"} " +
            "loadFailure=${loadFailure?.let { "${it.first} detail=${it.second}" } ?: "-"}"
    }

    /** Live noApi check from a stored internalName (local arm): true
     * only when the plugin is loaded in-memory right now yet
     * registers no MainAPI — a Plugin-only plugin. A stored-but-
     * not-loaded plugin is NOT noApi (mirrors pluginHasNoApi, which
     * needs a SitePlugin; this takes the internalName directly).
     * (v2.6.2) Zero-API where APIs are EXPECTED is not noApi:
     * hiding that tab/row made StreamPlay vanish instead of
     * repairing / failing honestly. */
    private fun pluginHasNoApiByInternalName(repo: RepositoryData, internalName: String): Boolean {
        if (internalName.isBlank()) return false
        val data = storedPluginData(repo, internalName) ?: return false
        if (APIHolder.allProviders.any { it.sourcePlugin == data.filePath }) return false
        if (!PluginManager.plugins.containsKey(data.filePath)) return false
        return !providerExpectedApis(repo, internalName, internalName)
    }

    /**
     * (v0.2.1-2) MainAPI-based provider rows. One row per registered
     * MainAPI when the plugin is loaded (name = MainAPI.name,
     * pluginName/internalName = its SitePlugin); exactly ONE row with
     * name = SitePlugin.name and notLoaded=true when it is not loaded.
     * ON/OFF/health state stays keyed by (repoId, row name).
     */
    /** (v0.2.11) Mega: true when the plugin is loaded in-memory right
     * now yet registers no MainAPI — a Plugin-only plugin (its load()
     * does something else, e.g. adding repos). A stored-but-not-loaded
     * plugin is NOT noApi: its APIs simply are not in memory yet. */
    private fun pluginHasNoApi(repo: RepositoryData, p: SitePlugin): Boolean {
        if (apisForPlugin(repo, p).isNotEmpty()) return false
        val data = storedPluginData(repo, p.internalName) ?: return false
        if (!PluginManager.plugins.containsKey(data.filePath)) return false
        // (v2.6.2) Expected-API zero-API is a broken load, not
        // plugin-only: keep the row visible/retryable.
        return !providerExpectedApis(repo, p.name, p.internalName, p)
    }

    // ---- (repo-declared inner suppression) ----
    // Manifest metadata apiNames (whitelist) / hiddenApiNames
    // (denylist) on a SitePlugin suppresses broken inners
    // everywhere without deleting the plugin: live repo declares
    // 9kMovies apiNames=["9kMovies Info"] (Org inner gone),
    // StreamPlay apiNames=["StreamPlay"] (StreamPlay-Anime
    // gone), StreamHub One apiNames=["StreamHub One"]
    // (Cwunchyroll gone). EngineStore owns the persisted
    // declaration + learned suppressed set; this half learns it
    // from every manifest read and purges old state.

    /** Declaration signatures already recorded this process, so
     * apisForPlugin (called per row) does not rewrite prefs. */
    private val declaredSeen = ConcurrentHashMap.newKeySet<String>()

    private fun learnDeclaredApiNames(repo: RepositoryData, p: SitePlugin) {
        val rid = repoId(repo.url)
        val allowed = p.apiNames.orEmpty()
        val hidden = p.hiddenApiNames.orEmpty()
        val signature = "$rid|${p.internalName}|" +
            allowed.joinToString(",") + "|" + hidden.joinToString(",")
        if (!declaredSeen.add(signature)) return
        store.setDeclaredApiNames(rid, p.internalName, allowed, hidden)
    }

    /**
     * Purge suppressed inners' old state exactly once per trace:
     * ON transfers to the kept inners (the plugin was ON), the
     * order slot and saved selection move to the first kept
     * inner (position preserved), then rows / bundles / admin
     * config / pin purge through purgeProviderKeysEverywhere
     * (no tombstone: the plugin stays, and lifting the repo
     * metadata brings the inner back). No trace = no work, so
     * the frequent providerEntries re-reads stay cheap.
     */
    private fun migrateSuppressedInners(
        repo: RepositoryData,
        p: SitePlugin,
        suppressed: List<String>,
        kept: List<String>,
    ) {
        if (suppressed.isEmpty()) return
        val rid = repoId(repo.url)
        val doomedKeys = suppressed.map { "$rid|$it" }.toSet()
        val order = store.getSettingStringList("providerOrder", emptyList())
        val saved = store.getSettingString("savedProvider", "")
        val configKeys = store.getSettingStringList(
            "providerConfigKeys", emptyList(),
        )
        val hasTrace = suppressed.any {
            store.providerRowSnapshot(rid, it) != null
        } || order.any { it in doomedKeys } || saved in doomedKeys ||
            configKeys.any { it in doomedKeys }
        if (!hasTrace) return
        // ON transfer first: a suppressed inner ON means the
        // plugin was ON, so its kept inners stay ON at the same
        // decision time (sync merge keeps the user's decision).
        // (Step1 H2) Transfer ONLY to a kept inner with NO row
        // at all: a kept inner the user explicitly turned OFF
        // has an OFF row, and OFF stays OFF forever — the old
        // shape resurrected it ON at the suppressed row's
        // timestamp and sync propagated that as the decision.
        // No-row is the first-suppression case (the user only
        // ever toggled the plugin/suppressed name), so the tab
        // is still kept there.
        for (name in suppressed) {
            val row = store.providerRowSnapshot(rid, name) ?: continue
            if (!row.on) continue
            for (keptName in kept) {
                if (!store.isProviderOn(rid, keptName) &&
                    store.providerRowSnapshot(rid, keptName) == null
                ) {
                    store.setProviderOnAt(rid, keptName, true, row.updatedAt)
                    store.setProviderAutoOff(rid, keptName, false)
                }
            }
        }
        // Order slot: suppressed key becomes the first kept key
        // in place; duplicates collapse to the earliest slot.
        if (order.any { it in doomedKeys }) {
            val replacement = kept.firstOrNull()?.let { "$rid|$it" }
            val next = mutableListOf<String>()
            for (key in order) {
                val mapped = if (key in doomedKeys) replacement else key
                if (mapped != null && mapped !in next) next += mapped
            }
            if (next != order) {
                store.setSetting("providerOrder", JSONArray(next))
                store.setSetting(
                    "providerOrderAt", System.currentTimeMillis(),
                )
            }
        }
        // Selected: a suppressed selection moves to the kept
        // inner of the same plugin, never to an arbitrary tab.
        if (saved in doomedKeys) {
            store.setSetting(
                "savedProvider",
                kept.firstOrNull()?.let { "$rid|$it" } ?: "",
            )
        }
        cancelPurgedProviderLoads(rid, suppressed.toSet(), emptySet())
        purgeProviderKeysEverywhere(
            doomedKeys, tombstone = false, notify = true,
        )
        EngineLogger.log(
            "repo",
            "declared suppression ${p.internalName}: " +
                "hidden=${suppressed.joinToString(",")} " +
                "kept=${kept.joinToString(",")}",
        )
    }

    /**
     * Learn + enforce one plugin's declaration against every
     * name currently known for it (loaded APIs, snapshot rows,
     * remembered names captured before the declaration landed).
     * Returns the kept names; suppressed state is migrated.
     */
    private fun enforceDeclaredApiNames(
        repo: RepositoryData,
        p: SitePlugin,
        knownNames: List<String>,
    ): List<String> {
        val rid = repoId(repo.url)
        learnDeclaredApiNames(repo, p)
        if (!store.hasDeclaredApiNames(rid, p.internalName)) {
            return knownNames.distinct()
        }
        val kept = store.filterDeclaredApiNames(
            rid, p.internalName, knownNames,
        )
        val suppressed = (knownNames.distinct() - kept.toSet()) +
            store.hiddenApiNames(rid, p.internalName)
                .filter { it !in kept }
        migrateSuppressedInners(repo, p, suppressed.distinct(), kept)
        return kept
    }

    private fun providerEntries(repo: RepositoryData, wrappers: List<PluginWrapper>): JSONArray {
        val arr = JSONArray()
        // (v1.0.5 F) Samim decided 2026-11-27 ("সব দেখাও"): the repo list
        // shows ALL providers, every language. The v0.2.9 Fix G language
        // gate on these rows is REMOVED — it hid 28 of the CNC repo's 47
        // plugins (all 25 Tamil ones included) and the hidden rows could
        // not even be turned ON. His strict-language rule for CONTENT
        // (Home tabs / search) is untouched — only this LIST shows all.
        // (repo-declared suppression) Snapshot rows once, before
        // any declaration in this pass lands.
        val snapshotRowsBefore = snapshotRowsFor(repo)
        for (w in wrappers) {
            val p = w.plugin
            // (repo-declared suppression) Capture known inner
            // names BEFORE the declaration lands (remembered /
            // snapshot names are filtered once it does), then
            // learn + enforce + purge old suppressed state.
            // apisForPlugin below returns kept APIs only, so
            // rows, counts, expansion and ON mirroring all see
            // exactly the declared inners.
            val rid0 = repoId(repo.url)
            val knownBefore = snapshotRowsBefore
                .filter { it.str("internalName", "") == p.internalName }
                .map { it.str("name", "") }
                .filter { it.isNotBlank() } +
                store.providerApiNames(rid0, p.internalName)
            val rawApiNames = apisForPluginRaw(repo, p).map { it.name }
            enforceDeclaredApiNames(repo, p, knownBefore + rawApiNames)
            val apis = apisForPlugin(repo, p)
            // (repo-fix-2 OFF-2 closure) Remember the plugin's MainAPI
            // names while they are known (loaded): a later OFF on the
            // collapsed row needs them when the plugin is unloaded, and
            // the manifest carries no per-API names (SitePlugin has no
            // such field — verified against the live plugins.json).
            if (apis.isNotEmpty()) {
                store.rememberProviderApiNames(repoId(repo.url), p.internalName, apis.map { it.name })
            }
            // (v0.2.11) B F1 migration: a stored ON key under the PLUGIN
            // name (e.g. "Netmirror") is orphaned — no MainAPI has that
            // name. Expand it to the plugin's real MainAPIs (each becomes
            // its own Home tab) and clear the orphan key, so an already
            // broken install heals without remove/reinstall.
            // (repo-fix-2 OFF-2 closure) The clear DELETES the
            // plugin-name row instead of writing it false: a present row
            // with on=false is then unambiguously an explicit OFF
            // written while the plugin was unloaded, so the mirror below
            // can force its per-API rows OFF when the plugin loads again
            // — without ever touching a plugin whose ON state was just
            // expanded. (v2.1.26 Fix 7: a failed load no longer reverts
            // the ON, so a failed-load row stays on=true and this mirror
            // does not fire for it — the row stays ON and retryable.)
            if (apis.isNotEmpty() && p.name !in apis.map { it.name }) {
                val rid = repoId(repo.url)
                val pluginRow = store.providerRowSnapshot(rid, p.name)
                if (pluginRow?.on == true) {
                    // (v2.1.30) Expansion is not a new toggle: keep
                    // the plugin row's decision time on the API rows,
                    // and never resurrect an API whose explicit OFF
                    // is newer than the plugin ON.
                    for (api in apis) {
                        val apiRow = store.providerRowSnapshot(rid, api.name)
                        if (apiRow != null && !apiRow.on &&
                            apiRow.updatedAt > pluginRow.updatedAt
                        ) continue
                        store.setProviderOnAt(rid, api.name, true, pluginRow.updatedAt)
                    }
                    store.deleteProviderRow(rid, p.name)
                    // (v2.7.5 Providers lock) Configured plugin: its
                    // APIs are configured under their real names.
                    if (store.isAdminProviderRecorded(rid, p.name)) {
                        for (api in apis) store.recordAdminProviderCurrent(rid, api.name)
                    }
                } else if (pluginRow != null && !pluginRow.on) {
                    // (v2.1.29 E-11) An API explicitly turned ON after
                    // the plugin OFF row was written wins: delete the
                    // stale plugin row instead of forcing APIs OFF.
                    val newerApiOn = apis.any { api ->
                        val r = store.providerRowSnapshot(rid, api.name)
                        r?.on == true && r.updatedAt > pluginRow.updatedAt
                    }
                    if (newerApiOn) {
                        store.deleteProviderRow(rid, p.name)
                    } else if (apis.any { store.isProviderOn(rid, it.name) }) {
                        for (api in apis) store.setProviderOn(rid, api.name, false)
                    }
                }
            }
            if (apis.isEmpty()) {
                // (v2.1.28 Fix 1) Name stability: when this plugin's
                // MainAPI names are remembered from a previous load,
                // emit one row per API (notLoaded) instead of ONE
                // collapsed plugin-name row. The collapsed row was the
                // "wrong name" the owner saw (plugin name, e.g.
                // MLSBDProvider, instead of the API name, e.g. Mlsbd),
                // its ON state hid the per-API ON rows, and the row
                // renamed itself the moment the plugin loaded — tabs
                // and switches appeared to flip by themselves. A
                // plugin-name ON/OFF row written while unloaded is
                // mirrored onto the APIs here, same rule as the
                // loaded branch above.
                val remembered = store.providerApiNames(repoId(repo.url), p.internalName)
                if (remembered.isNotEmpty() && p.name !in remembered && !pluginHasNoApi(repo, p)) {
                    val rid = repoId(repo.url)
                    val pluginRow = store.providerRowSnapshot(rid, p.name)
                    if (pluginRow?.on == true) {
                        for (apiName in remembered) {
                            val apiRow = store.providerRowSnapshot(rid, apiName)
                            if (apiRow != null && !apiRow.on &&
                                apiRow.updatedAt > pluginRow.updatedAt
                            ) continue
                            store.setProviderOnAt(rid, apiName, true, pluginRow.updatedAt)
                            store.setProviderAutoOff(rid, apiName, false)
                        }
                        store.deleteProviderRow(rid, p.name)
                    } else if (pluginRow != null && !pluginRow.on) {
                        val newerApiOn = remembered.any { apiName ->
                            val r = store.providerRowSnapshot(rid, apiName)
                            r?.on == true && r.updatedAt > pluginRow.updatedAt
                        }
                        if (newerApiOn) {
                            store.deleteProviderRow(rid, p.name)
                        } else if (remembered.any { store.isProviderOn(rid, it) }) {
                            for (apiName in remembered) store.setProviderOn(rid, apiName, false)
                        }
                    }
                    for (apiName in remembered) {
                        arr.put(providerRowJson(repo, p, name = apiName, api = null, notLoaded = true))
                    }
                } else {
                    arr.put(providerRowJson(repo, p, name = p.name, api = null, notLoaded = true, noApi = pluginHasNoApi(repo, p)))
                }
            } else {
                for (api in apis) {
                    arr.put(providerRowJson(repo, p, name = api.name, api = api, notLoaded = false))
                }
            }
        }
        return arr
    }

    private fun providerRowJson(
        repo: RepositoryData,
        p: SitePlugin,
        name: String,
        api: MainAPI?,
        notLoaded: Boolean,
        noApi: Boolean = false,
    ): JSONObject {
        val id = repoId(repo.url)
        // (v1.0.28 D-F9) One Room query per row (was four: on /
        // autoOff / health / healthDetail each queried separately).
        val row = store.providerRowSnapshot(id, name)
        val loadedPlugin = api?.let { loadedPluginFor(it) }
        // (v2.1.26 Fix 7) Last load state for this row ("idle" when no
        // load ever ran for it): a failed ON load is now visible on the
        // row itself (state "failed" + typed loadError) instead of
        // silently flipping the row OFF. The ON stays, so the row is
        // still retryable and the user can turn it OFF deliberately.
        // Read live from providerLoadStates; the providerLoadState
        // bridge method reports the same state while a load is running.
        val loadInfo = loadInfoFor(id, name)
        return JSONObject()
            .put("name", name)
            .put("internalName", p.internalName)
            .put("pluginName", p.name)
            .put("lang", api?.lang ?: p.language ?: JSONObject.NULL)
            .put("version", p.version)
            .put("status", p.status)
            // (v2.7.5 Providers lock) Locked: non-configured
            // providers report OFF so Home's network refresh
            // never tabs them; the stored ON row itself is
            // untouched and returns when the lock lifts.
            .put("on", (row?.on ?: false) && store.adminProviderVisible(id, name))
            .put("autoOff", row?.autoOff ?: false)
            .put("loadState", loadInfo?.state ?: "idle")
            .put("loadError", loadInfo?.error ?: JSONObject.NULL)
            .put("health", row?.health ?: JSONObject.NULL)
            .put("healthDetail", row?.healthDetail?.takeIf { it.isNotBlank() }?.let { raw ->
                try { JSONObject(raw) } catch (e: Exception) { null }
            } ?: JSONObject.NULL)
            .put("hasSettings", (loadedPlugin as? Plugin)?.openSettings != null)
            .put("mainUrl", api?.mainUrl ?: JSONObject.NULL)
            // (v2.1.39 NSFW category) Manifest tvTypes alone missed
            // providers whose manifest omits/misspells the type; the
            // loaded API's supportedTypes is authoritative (incl.
            // NSFW), so union both — repo-detail category counts and
            // filtering (NSFW chip) then match reality.
            .put("types", JSONArray(
                ((p.tvTypes ?: emptyList()) + (api?.supportedTypes?.map { it.name } ?: emptyList()))
                    .map { it.trim() }.filter { it.isNotBlank() }.distinct()
            ))
            // (v0.2.11) Target 16: full provider details, same fields as
            // upstream PluginAdapter rows — original icon, description,
            // authors, version (already) and file size in bytes.
            .put("iconUrl", p.iconUrl ?: JSONObject.NULL)
            .put("description", p.description ?: JSONObject.NULL)
            .put("authors", JSONArray(p.authors))
            .put("fileSize", p.fileSize ?: JSONObject.NULL)
            .put("notLoaded", notLoaded)
            .put("noApi", noApi)
    }

    /** Loaded MainAPIs registered by one SitePlugin (via its stored .cs3),
     * before repo-declared suppression. */
    private fun apisForPluginRaw(repo: RepositoryData, p: SitePlugin): List<MainAPI> {
        val data = storedPluginData(repo, p.internalName) ?: return emptyList()
        return APIHolder.allProviders.filter { it.sourcePlugin == data.filePath }
    }

    /** Loaded MainAPIs of one plugin, repo-declared suppression
     * applied: a suppressed inner is invisible to rows, counts,
     * expansion, health and update reconciliation alike. The
     * declaration is learned here too, so any SitePlugin sighting
     * (toggle, update sweep, ensure-load) enforces it. */
    private fun apisForPlugin(repo: RepositoryData, p: SitePlugin): List<MainAPI> {
        val raw = apisForPluginRaw(repo, p)
        if (raw.isEmpty()) {
            learnDeclaredApiNames(repo, p)
            return raw
        }
        val kept = enforceDeclaredApiNames(repo, p, raw.map { it.name })
        return raw.filter { it.name in kept }
    }

    /**
     * (repo fix §2) Split toggle: the state write replies IMMEDIATELY
     * (optimistic flip — the switch paints in the same tick) and the
     * download + dex load run as a per-provider background job with
     * progress (providerLoadState) and a cancel for any phase
     * (providerLoadCancel). The old shape did manifest fetch → full
     * .cs3 download (up to ~360 s) → dex load → only then the store
     * write, behind a switch that moved only on reply.
     *
     * Per-key single-flight (pluginUpdateCheck shape): concurrent
     * toggles for the same provider serialise on providerSetOnLocks
     * (bounded by the dispatch withTimeout); a second tap never gets
     * err("busy") — it SUPERSEDES the previous load job instead.
     * providerSetOn is deliberately NOT in CANCELLABLE_METHODS (the
     * mid-save-kill lesson stands); only the load job is cancelled,
     * never the state write.
     *
     * Reply: { repoId, providerName, on (effective), autoOff, loadState }
     * where loadState is "downloading" while an ON load job runs and
     * "idle" otherwise.
     */
    /** (v2.1.29 E-26) Canonical provider identity for locks/jobs:
     * plugin internalName when resolvable locally, else the tapped
     * name. API-name and plugin-name taps for one plugin share one
     * lock/job/generation. */
    private fun canonicalProviderKey(repoId: String, providerName: String): String {
        val rid = canonicalRepoId(repoId)
        val repo = findRepo(rid)
        val internal = repo?.let {
            localPluginData(it, providerName)?.first?.internalName
                ?: snapshotRowFor(it, providerName)?.str("internalName", "")
                    ?.takeIf { n -> n.isNotBlank() }
        }
        if (internal == null) {
            // Learned earlier this process: stay canonical.
            return providerKeyAliases["$rid|$providerName"]
                ?: "$rid|$providerName"
        }
        val canonical = "$rid|@$internal"
        val legacy = "$rid|$providerName"
        if (legacy != canonical &&
            providerKeyAliases.put(legacy, canonical) != canonical
        ) {
            // Migrate generation/state/job pointers so the
            // in-flight job under the name key is the same job
            // canonical lookups see. Generation takes the max
            // so a supersede bump on either key stands.
            val legacyGen = providerLoadGen[legacy]?.get() ?: 0L
            val canonGen = providerLoadGen.getOrPut(canonical) {
                AtomicLong(0)
            }
            if (legacyGen > canonGen.get()) canonGen.set(legacyGen)
            providerLoadGen[legacy] = canonGen
            providerLoadStates[legacy]?.let { state ->
                providerLoadStates.putIfAbsent(canonical, state)
            }
            providerLoadJobs[legacy]?.let { job ->
                providerLoadJobs.putIfAbsent(canonical, job)
            }
            if (providerKeyAliases.size > 512) providerKeyAliases.clear()
        }
        return canonical
    }

    private fun loadInfoFor(repoId: String, providerName: String): ProviderLoadInfo? =
        providerLoadStates[canonicalProviderKey(repoId, providerName)]
            ?: providerLoadStates["${canonicalRepoId(repoId)}|$providerName"]

    private suspend fun providerSetOn(repoId: String, providerName: String, on: Boolean, foreground: Boolean = false): JSONObject {
        // (repo fix §4) Canonicalise the id BEFORE the lock key and
        // every Room write: the caller may pass any id form (hash,
        // bare hex, raw URL, catalogue id). The canonical id is the
        // hash of the stored canonical URL — the same id repos()
        // emits — so one repo's Room keys, load jobs and reply all
        // share one spelling. Unknown ids pass through unchanged, so
        // the callee's repo_not_found path still runs.
        val canonicalId = canonicalRepoId(repoId)
        // (repo-declared suppression) A stale row/tab naming a
        // suppressed inner toggles the plugin's kept inners
        // instead — the suppressed name itself never writes.
        if (store.isSuppressedApi(canonicalId, providerName)) {
            val kept = expansionNamesFor(canonicalId, providerName)
            var result: JSONObject? = null
            for (keptName in kept) {
                result = providerSetOn(
                    canonicalId, keptName, on, foreground,
                )
            }
            return result ?: err(
                "provider_not_found", "Provider not found",
            )
        }
        val key = canonicalProviderKey(canonicalId, providerName)
        // (v2.6.5) A toggle is the user's explicit retry: drop any
        // ensure-load negative cache for this provider at once.
        ensureFailures.remove(key)
        ensureFailures.remove("$canonicalId|$providerName")
        // (v2.1.29 E-34) Bound per-provider maps.
        if (providerSetOnLocks.size > 256) providerSetOnLocks.clear()
        if (providerEnsureLocks.size > 256) providerEnsureLocks.clear()
        if (repoProvidersLocks.size > 64) repoProvidersLocks.clear()
        if (providerLoadStates.size > 256) {
            providerLoadStates.entries
                .filter { it.value.state == "idle" || it.value.state == "done" }
                .take(128).forEach { providerLoadStates.remove(it.key) }
        }
        val lock = providerSetOnLocks.getOrPut(key) { Mutex() }
        return lock.withLock { providerSetOnLocked(canonicalId, providerName, on, key, foreground) }
    }

    private suspend fun providerSetOnLocked(repoId: String, providerName: String, on: Boolean, key: String, foreground: Boolean = false): JSONObject {
        val repo = findRepo(repoId) ?: return err("repo_not_found", "Repository not found")
        if (on && repoId(repo.url) in store.hiddenRepoIds()) return err("repo_not_found", "Repository not found")
        // Identify the plugin WITHOUT a network fetch when it is already
        // loaded or downloaded (stored .cs3). Only a never-downloaded
        // provider falls back to findWrapper (manifest fetch, 15-min
        // cache — usually warm). A cold-cache manifest fetch is the only
        // network on the reply path now; the download never is.
        val local = localPluginData(repo, providerName)
        // (v2.1.28 Fix 1) Snapshot-known provider: the last-good
        // manifest rows on disk prove this provider exists in this
        // repo, so the toggle replies instantly (state write now,
        // download in the background job) instead of waiting up to
        // 30 s on a manifest fetch before the switch may move. The
        // background job re-checks status/down against the live
        // manifest and fails honestly there (ON kept, Fix 7).
        val snapshotKnown = local == null && snapshotRowFor(repo, providerName) != null
        // (repo-fix-2 §2) Bound the manifest fetch: an unbounded
        // findWrapper could hold this per-key Mutex for the whole 120 s
        // dispatch budget and starve a queued OFF behind it. 30 s
        // bounds the wait either way — a fetch that has not answered
        // by then is a stuck fetch, not a toggle that must keep
        // waiting; past it the toggle fails honestly instead of
        // hanging the key.
        val wrapper = if (local != null || snapshotKnown) null else try {
            withTimeoutOrNull(30_000) { findWrapper(repo, providerName) }
        } catch (e: CancellationException) {
            // Never launder a cancellation (e.g. the dispatch's own
            // 120 s kill) into a provider_not_found — propagate it.
            throw e
        } catch (e: Exception) {
            null
        }
        // Every toggle bumps the per-key generation; background tasks act
        // only while their generation is current. Bumped BEFORE the
        // not-found check so an OFF for an unknown provider still
        // supersedes an in-flight load for the same key.
        val gen = providerLoadGen.getOrPut(key) { AtomicLong(0) }.incrementAndGet()
        // Supersede: cancel any in-flight load job, whatever phase it
        // is in (repo-fix-2 §3). The state write below stands regardless.
        cancelProviderLoad(key)
        if (local == null && wrapper == null && !snapshotKnown) {
            if (!on) {
                // (repo-fix-2 §2) OFF is network-independent: the
                // provider is unknown locally and the manifest cannot
                // be reached — write OFF for the tapped row and reply
                // on:false instead of erroring provider_not_found.
                // Only ON needs the wrapper. Nothing is loaded to
                // unload (local == null), so no unload job is started.
                store.setProviderOn(repoId, providerName, false)
                providerLoadStates[key] = ProviderLoadInfo("idle", null, null, null, providerLoadSeq.incrementAndGet())
                EngineLogger.log("bridge", "providerSetOn OFF $providerName (unknown locally, no manifest — wrote OFF anyway)")
                return ok(
                    JSONObject()
                        .put("repoId", repoId)
                        .put("providerName", providerName)
                        .put("on", false)
                        .put("autoOff", store.isProviderAutoOff(repoId, providerName))
                        .put("loadState", "idle")
                )
            }
            return err("provider_not_found", "Provider not found")
        }
        // (v2.1.23 Fix 20) Canonical manifest name for the store
        // writes below: a differently-cased tapped name ("hdhub4u")
        // must not create a stale-cased stored key. The matched API
        // name wins when the tap names an API; else the wrapper's
        // plugin name when it normalise-matches the tap; else the
        // tapped name itself (plugin-name toggle of a loaded
        // multi-API plugin — the branch below writes the API names
        // and deletes the plugin row). The lock/load-job `key` stays
        // as-passed.
        val canonicalName: String = run {
            val localApis = local?.second ?: emptyList()
            localApis.firstOrNull { normaliseName(it.name) == normaliseName(providerName) }?.name
                ?: wrapper?.plugin?.name?.takeIf { normaliseName(it) == normaliseName(providerName) }
                ?: providerName
        }
        // Down gate, when the manifest is known. A local-only plugin
        // skips it here — the background job re-checks via the manifest
        // and fails honestly with provider_down (keeping the ON — Fix 7).
        if (on && wrapper != null && wrapper.plugin.status == PROVIDER_STATUS_DOWN) {
            return err("provider_down", "That provider is currently down")
        }
        // Synchronous state write — the reply follows at once.
        val writtenKeys: List<String>
        if (on) {
            val apis = local?.second ?: emptyList()
            // (v2.1.29 multi-API tabs) Symmetric with the OFF branch:
            // resolve remembered per-API names even when the plugin
            // is not loaded yet. The old ON branch expanded only
            // when already loaded, so turning CNC Verse ON wrote a
            // single plugin-name row and Home showed ONE "CNC Verse"
            // tab instead of Netflix/Disney/Prime Video/... until
            // the download finished and something re-read providers.
            val onInternalName = local?.first?.internalName ?: wrapper?.plugin?.internalName
                ?: snapshotRowFor(repo, providerName)?.str("internalName", "")?.takeIf { it.isNotBlank() }
            val rememberedOnApis = if (apis.isEmpty() && onInternalName != null) {
                store.providerApiNames(repoId, onInternalName)
            } else {
                emptyList()
            }
            val onApiNames = if (apis.isNotEmpty()) apis.map { it.name } else rememberedOnApis
            if (onApiNames.isNotEmpty() && canonicalName !in onApiNames) {
                // (v0.2.11 B F1) ON-ing a multi-API plugin ONs each of its
                // MainAPIs and clears the plugin-name key.
                for (apiName in onApiNames) {
                    store.setProviderOn(repoId, apiName, true)
                    store.setProviderAutoOff(repoId, apiName, false)
                }
                // (repo-fix-2 OFF-2 closure) Delete the plugin-name row
                // instead of writing it false, so a present row with
                // on=false stays an unambiguous explicit OFF (see
                // providerEntries).
                store.deleteProviderRow(repoId, canonicalName)
                writtenKeys = onApiNames.map { "$repoId|$it" }
            } else {
                store.setProviderOn(repoId, canonicalName, true)
                store.setProviderAutoOff(repoId, canonicalName, false)
                // (v2.1.29 E-11) Explicit API ON neutralises a stale
                // plugin-name OFF row, or the entries mirror would
                // force this API back OFF on the next refresh.
                val pluginNames = listOfNotNull(
                    wrapper?.plugin?.name,
                    snapshotRowFor(repo, providerName)?.str("pluginName", "")
                        ?.takeIf { it.isNotBlank() },
                    local?.first?.internalName,
                ).distinct()
                for (pn in pluginNames) {
                    if (pn != canonicalName &&
                        store.providerRowSnapshot(repoId, pn)?.on == false
                    ) {
                        store.deleteProviderRow(repoId, pn)
                    }
                }
                writtenKeys = listOf("$repoId|$canonicalName")
            }
            EngineLogger.log("bridge", "providerSetOn ON $providerName")
        } else {
            // (repo-fix-2 OFF-2 closure) Resolve the per-API names even
            // when the plugin is not loaded: loaded MainAPIs first, else
            // the last-known names remembered when the plugin last loaded
            // (the manifest / last-good wrappers carry no per-API names
            // — SitePlugin has no such field, verified against the live
            // plugins.json — so they cannot resolve them). Each per-API
            // row goes OFF alongside the plugin-name row, so the OFF
            // sticks. When no names are known at all, the plugin-name OFF
            // row still lands and the providerEntries mirror finishes
            // the OFF when the plugin loads again.
            val loadedApis = local?.second ?: emptyList()
            val internalName = local?.first?.internalName ?: wrapper?.plugin?.internalName
                ?: snapshotRowFor(repo, providerName)?.str("internalName", "")?.takeIf { it.isNotBlank() }
            val rememberedApis = if (loadedApis.isEmpty() && internalName != null) {
                store.providerApiNames(repoId, internalName)
            } else {
                emptyList()
            }
            val offApis = if (loadedApis.isNotEmpty()) loadedApis.map { it.name } else rememberedApis
            if (offApis.isNotEmpty() && canonicalName !in offApis) {
                // (v2.1.10) Plugin-name OFF turns ALL its MainAPIs OFF.
                for (name in offApis) store.setProviderOn(repoId, name, false)
                store.setProviderOn(repoId, canonicalName, false)
                writtenKeys = offApis.map { "$repoId|$it" } + "$repoId|$canonicalName"
            } else {
                store.setProviderOn(repoId, canonicalName, false)
                writtenKeys = listOf("$repoId|$canonicalName")
            }
            EngineLogger.log("bridge", "providerSetOn OFF $providerName")
        }
        // (v1.0.19 BUG 6) Effective ON for the toggled row: ON-ing a
        // multi-API plugin-name row ONs each real API and clears the
        // plugin-name key, so re-reading that cleared key would report
        // false while the provider is genuinely ON.
        // (v2.1.29 multi-API tabs) Remembered expansion clears the
        // plugin-name key too — writtenKeys names the real APIs.
        val effectiveOn = if (on && writtenKeys.isNotEmpty() &&
            writtenKeys.none { it == "$repoId|$canonicalName" }
        ) {
            writtenKeys.any {
                store.isProviderOn(repoId, it.substringAfter("|", ""))
            }
        } else {
            store.isProviderOn(repoId, canonicalName)
        }
        val loadState: String
        if (on) {
            startProviderLoadJob(repo, repoId, canonicalName, key, gen, writtenKeys, foreground)
            loadState = "downloading"
        } else {
            // No load job for OFF: mark the key idle (clearing any stale
            // failed/done state) and unload the plugin in the background.
            providerLoadStates[key] = ProviderLoadInfo("idle", null, null, null, providerLoadSeq.incrementAndGet())
            startProviderUnloadJob(repo, repoId, canonicalName, key, gen)
            loadState = "idle"
        }
        return ok(
            JSONObject()
                .put("repoId", repoId)
                .put("providerName", providerName)
                .put("on", effectiveOn)
                .put("autoOff", store.isProviderAutoOff(repoId, providerName))
                .put("loadState", loadState)
        )
    }

    /**
     * (repo fix §2) Identify a toggle's plugin from memory/disk, without
     * a manifest fetch: stored .cs3 records for this repo whose
     * internalName (or one of its loaded MainAPIs) matches the row name
     * (exact, trailing-"Provider"-stripped, or normalised). Returns the
     * stored PluginData + its loaded MainAPIs, or null when the provider
     * is unknown locally (caller falls back to findWrapper).
     */
    private fun localPluginData(repo: RepositoryData, providerName: String): Pair<PluginData, List<MainAPI>>? {
        // (repo-declared suppression) A suppressed inner resolves
        // to nothing; its plugin's kept inners resolve normally.
        if (store.isSuppressedApi(repoId(repo.url), providerName)) {
            return null
        }
        val folder = PluginManager.getPluginSanitizedFileName(repo.url)
        // (F15) Exact path segment, not substring: folder "abc"
        // must not match ".../xabc/...".
        val candidates = PluginManager.getPluginsOnline().filter {
            it.filePath.split('/').contains(folder)
        }
        val rid = repoId(repo.url)
        // (v2.1.28 Fix 1) Snapshot name -> internalName: a stored but
        // unloaded multi-API plugin's API name matches neither its
        // internalName nor any loaded API, so the toggle/feed rescue
        // missed the .cs3 sitting on disk and fell to a manifest
        // fetch (or provider_not_found). The snapshot row carries
        // both names; remembered API names cover the same gap.
        val snapshotInternal = snapshotRowFor(repo, providerName)
            ?.str("internalName", "")?.takeIf { it.isNotBlank() }
        val exact = mutableListOf<Pair<PluginData, List<MainAPI>>>()
        val fuzzy = mutableListOf<Pair<PluginData, List<MainAPI>>>()
        for (data in candidates) {
            // (repo-declared suppression) Kept APIs only, so
            // expansion / unload sibling checks / plugin-name
            // fallback never see the suppressed inner.
            val apis = APIHolder.allProviders
                .filter { it.sourcePlugin == data.filePath }
                .filter { !store.isSuppressedApi(rid, it.name) }
            val names = listOf(data.internalName) + apis.map { it.name } +
                store.providerApiNames(rid, data.internalName) +
                listOfNotNull(snapshotInternal?.takeIf { it == data.internalName }?.let { providerName })
            if (names.any { it == providerName }) {
                exact += data to apis
            } else if (names.any {
                    stripProviderSuffix(it).equals(stripProviderSuffix(providerName), ignoreCase = true) ||
                        normaliseName(it) == normaliseName(providerName)
                }
            ) {
                fuzzy += data to apis
            }
        }
        // (v2.1.29 E-39) Exact wins; ambiguous fuzzy = refuse.
        // (F15) Ambiguous EXACT (distinct plugins) also refuses
        // unless the snapshot internalName picks one.
        if (exact.isNotEmpty()) {
            val distinct = exact.distinctBy { it.first.internalName }
            if (distinct.size == 1) return distinct[0]
            return distinct.firstOrNull {
                it.first.internalName == snapshotInternal
            }
        }
        return if (fuzzy.size == 1) fuzzy[0] else null
    }

    // (v1.0.28 D-F2) Hash short-circuit, extracted from the old
    // synchronous providerSetOn: the plugin is already loaded AND the
    // stored .cs3's SHA-256 matches the manifest fileHash.
    private fun alreadyCurrent(repo: RepositoryData, p: SitePlugin): Boolean {
        val stored = storedPluginData(repo, p.internalName) ?: return false
        val manifestHash = p.fileHash
        if (manifestHash.isNullOrBlank()) return false
        if (!PluginManager.plugins.containsKey(stored.filePath)) return false
        val file = File(stored.filePath)
        if (!file.exists()) return false
        return try {
            RepositoryManager.sha256(file) == manifestHash
        } catch (e: Exception) {
            false
        }
    }

    // (repo fix §2) Background load state for one provider. Absent key =
    // idle: nothing is loading, or the load finished before the key was
    // ever polled (the row re-reads state from the bridge instead).
    private fun providerLoadState(repoId: String, providerName: String): JSONObject {
        val info = loadInfoFor(repoId, providerName)
        return JSONObject()
            .put("state", info?.state ?: "idle")
            .put("progress", info?.progress?.toDouble() ?: JSONObject.NULL)
            .put("total", info?.total ?: JSONObject.NULL)
            .put("error", info?.error ?: JSONObject.NULL)
    }

    // (repo-fix-2 §3) Cancel one provider's load job, whatever phase
    // it is in — download leg or dex load. The state write is never
    // cancelled (it already landed). A job in the dex-load phase is
    // NOT interrupted by the old "downloading"-only check, so an OFF
    // mid-load left the job running and its unguarded success path
    // re-ONed the Room rows; cancelling here plus the generation
    // guard on the success path closes that (OFF-1).
    private fun providerLoadCancel(repoId: String, providerName: String): JSONObject {
        val key = canonicalProviderKey(repoId, providerName)
        val legacyKey = "${canonicalRepoId(repoId)}|$providerName"
        val info = providerLoadStates[key] ?: providerLoadStates[legacyKey]
        val job = providerLoadJobs[key] ?: providerLoadJobs[legacyKey]
            ?: providerKeyAliases[legacyKey]?.let { providerLoadJobs[it] }
        val cancelled = if (job != null && job.isActive) {
            job.cancel()
            true
        } else {
            false
        }
        return JSONObject()
            .put("cancelled", cancelled)
            .put("state", info?.state ?: "idle")
    }

    // (repo-fix-2 §3) Cancel a load job in ANY phase, not just the
    // download leg. A job stuck in a non-cooperative dex load()
    // cannot be pre-empted, but its Room writes are
    // generation-guarded (loadJobMayWrite), so cancelling is safe
    // and the superseding toggle's state always wins.
    private fun cancelProviderLoad(key: String) {
        providerLoadJobs[key]?.cancel()
        // (F15) Alias key holds the same job after migration;
        // cancel through it too in case pointers diverged.
        providerKeyAliases[key]?.let { providerLoadJobs[it]?.cancel() }
        for ((legacy, canonical) in providerKeyAliases) {
            if (canonical == key) providerLoadJobs[legacy]?.cancel()
        }
    }

    /** (repo-fix-2 §3) True while a load job may still write: its
     * generation is current (no superseding toggle/delete bumped it)
     * and its repo is still installed. A stale job — superseded by
     * an OFF, or outlived by a delete — must never write Room rows
     * or mark itself done. */
    private fun loadJobMayWrite(key: String, gen: Long, repoId: String): Boolean =
        providerLoadGen[key]?.get() == gen && findRepo(repoId) != null

    // (repo fix §2) Start (or refresh) the per-provider background job
    // for download + dex load. A previous job for the same key is
    // superseded: its download leg was already cancelled by the caller
    // and its completion is ignored via the job-id / generation guards.
    private fun startProviderLoadJob(
        repo: RepositoryData,
        repoId: String,
        providerName: String,
        key: String,
        gen: Long,
        writtenKeys: List<String>,
        foreground: Boolean = false,
    ) {
        val myId = providerLoadSeq.incrementAndGet()
        val info = ProviderLoadInfo("downloading", null, null, null, myId)
        providerLoadStates[key] = info
        // (F15) Mirror under the provider-name key so name-form
        // lookups find this job before internalName resolves.
        val legacyKey = "$repoId|$providerName"
        if (legacyKey != key) {
            providerLoadStates[legacyKey] = info
            providerKeyAliases[legacyKey] = key
        }
        val job = bridgeScope.launch {
            try {
                // Queue for a load permit BEFORE the job budget
                // starts: queued time is not this provider's load
                // time. Foreground (manual toggle / selected
                // provider) takes the reserved permit, never the
                // bulk queue. A superseding toggle cancels the
                // wait like any other phase.
                // Instant path (already loaded / stored .cs3)
                // never queues behind bulk downloads.
                val instantDone = withTimeoutOrNull(35_000) {
                    tryInstantProviderLoad(repo, repoId, providerName, key, gen, info)
                } ?: false
                if (!instantDone) (if (foreground) providerForegroundGate else providerLoadGate).withPermit {
                    // (repo fix §3) The job's own budget: a pathological load
                    // fails honestly instead of running past the UI's patience.
                    withTimeout(100_000) {
                        runProviderLoad(repo, repoId, providerName, key, gen, writtenKeys, info)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                failProviderLoad(key, gen, writtenKeys, info, "timeout", "Load timed out")
            } catch (e: CancellationException) {
                // Superseded / cancelled download leg: the superseding
                // toggle owns the key now — mark idle only if this job
                // is still current, and never revert its state.
                setLoadStateIfCurrent(key, info, "idle", null, null, null)
            } catch (t: Throwable) {
                // (v2.1.29 E-28) Plugin Errors settle state too.
                EngineLogger.log("bridge", "providerSetOn load job threw ${t.javaClass.simpleName}")
                failProviderLoad(key, gen, writtenKeys, info, "load_failed", null)
            } finally {
                // Self-cleaning (MultiActiveQuery pattern): drop the job
                // handle only if it is still this job.
                val self = currentCoroutineContext()[Job]
                if (self != null) {
                    providerLoadJobs.remove(key, self)
                    providerLoadJobs.remove(legacyKey, self)
                }
            }
        }
        providerLoadJobs[key] = job
        if (legacyKey != key) providerLoadJobs[legacyKey] = job
    }

    /** Already-loaded / stored-.cs3 instant path. True when
     * settled (done or superseded); false = needs download. */
    private suspend fun tryInstantProviderLoad(
        repo: RepositoryData,
        repoId: String,
        providerName: String,
        key: String,
        gen: Long,
        info: ProviderLoadInfo,
    ): Boolean {
        // (v2.1.28 Fix 1) Instant path first: a provider that is
        // already loaded, or whose .cs3 is already on disk, turns ON
        // with NO manifest fetch and NO re-download. The old shape
        // re-downloaded the .cs3 on every ON unless the manifest hash
        // matched exactly, so toggling ON was slow and could fail on
        // the network even though the provider was already on the
        // phone ("turn on doesn't take / loads sometimes"). Plugin
        // updates stay with pluginUpdateCheck, as before.
        val localFirst = localPluginData(repo, providerName)
        if (localFirst != null) {
            val (data, apis) = localFirst
            val expectApis = providerExpectedApis(
                repo, providerName, data.internalName,
            )
            // (v2.6.2 StreamPlay) Loaded-but-zero-API where APIs
            // are expected is NOT done (the old containsKey arm
            // made it sticky): repair via loadStoredPlugin
            // (deferred-registration event, then unload+reload
            // once), and fall through to the download repair if
            // still zero. Plugin-only zero-API stays done/hidden.
            if (apis.isNotEmpty() ||
                (PluginManager.plugins.containsKey(data.filePath) && !expectApis)
            ) {
                if (!loadJobMayWrite(key, gen, repoId)) return true
                if (apis.isNotEmpty()) {
                    store.rememberProviderApiNames(repoId, data.internalName, apis.map { it.name })
                    expandLoadedApisCore(repoId, providerName, data.internalName, apis)
                }
                if (!loadJobMayWrite(key, gen, repoId)) return true
                setLoadStateIfCurrent(key, info, "done", null, null, null)
                return true
            }
            if (loadStoredPlugin(data, expectApis)) {
                val loadedApis = APIHolder.allProviders.filter { it.sourcePlugin == data.filePath }
                if (loadedApis.isEmpty() && expectApis) {
                    // Repair could not register an API: download
                    // repair below, never "done".
                    EngineLogger.log(
                        "bridge",
                        "providerSetOn $providerName zero-API after stored repair — download repair " +
                            providerNotFoundDiag(repoId, providerName),
                    )
                } else {
                    if (!loadJobMayWrite(key, gen, repoId)) return true
                    if (loadedApis.isNotEmpty()) {
                        store.rememberProviderApiNames(repoId, data.internalName, loadedApis.map { it.name })
                        expandLoadedApisCore(repoId, providerName, data.internalName, loadedApis)
                    }
                    if (!loadJobMayWrite(key, gen, repoId)) return true
                    setLoadStateIfCurrent(key, info, "done", null, null, null)
                    return true
                }
            }
            // Stored .cs3 would not load (or loaded zero-API):
            // fall through to the manifest download below,
            // which repairs it.
        }
        return false
    }

    private suspend fun runProviderLoad(
        repo: RepositoryData,
        repoId: String,
        providerName: String,
        key: String,
        gen: Long,
        writtenKeys: List<String>,
        info: ProviderLoadInfo,
    ) {
        if (tryInstantProviderLoad(repo, repoId, providerName, key, gen, info)) return
        // Resolve the wrapper (manifest; cache usually warm from the
        // fast path). On failure, fall back to what is on disk: an
        // already-loaded plugin needs no manifest, and a stored .cs3 can
        // be re-downloaded from its stored URL without one.
        val wrapper = try {
            findWrapper(repo, providerName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (wrapper == null) {
            val local = localPluginData(repo, providerName)
            val data = local?.first
            val localApis = local?.second ?: emptyList()
            val expectApis = data?.let {
                providerExpectedApis(repo, providerName, it.internalName)
            } ?: false
            if (data != null && PluginManager.plugins.containsKey(data.filePath) &&
                (localApis.isNotEmpty() || !expectApis)
            ) {
                // (repo-fix-2 §3) Generation-guarded like the failure
                // path: a superseded job must not mark itself done.
                if (!loadJobMayWrite(key, gen, repoId)) return
                setLoadStateIfCurrent(key, info, "done", null, null, null)
                return
            }
            if (data?.url != null) {
                loadFromStoredUrl(repo, repoId, providerName, key, gen, writtenKeys, info, data)
                return
            }
            // (v2.6.2) Name the load failure behind the
            // provider_not_found instead of swallowing it.
            val loadFailure = data?.let {
                PluginManager.lastLoadFailureFor(it.filePath)
            }
            EngineLogger.log(
                "bridge",
                "providerSetOn $providerName provider_not_found (no wrapper) " +
                    providerNotFoundDiag(repoId, providerName),
            )
            failProviderLoad(
                key, gen, writtenKeys, info,
                loadFailure?.first ?: "provider_not_found",
                loadFailure?.second,
            )
            return
        }
        val p = wrapper.plugin
        if (p.status == PROVIDER_STATUS_DOWN) {
            failProviderLoad(key, gen, writtenKeys, info, "provider_down", null)
            return
        }
        val wrapperExpectApis = providerExpectedApis(
            repo, providerName, p.internalName, p,
        )
        if (alreadyCurrent(repo, p) &&
            (apisForPlugin(repo, p).isNotEmpty() || !wrapperExpectApis)
        ) {
            EngineLogger.log("bridge", "providerSetOn $providerName already current (hash match) — skipping download")
            if (!loadJobMayWrite(key, gen, repoId)) return
            setLoadStateIfCurrent(key, info, "done", null, null, null)
            return
        }
        if (alreadyCurrent(repo, p)) {
            // (v2.6.2) Hash-current but zero-API where APIs are
            // expected: re-download+reload repairs it; skipping
            // kept the sticky zero-API state forever.
            EngineLogger.log(
                "bridge",
                "providerSetOn $providerName already current but zero-API — reloading " +
                    providerNotFoundDiag(repoId, providerName),
            )
        }
        val (loaded, failureCode, failureDetail) = try {
            PluginManager.downloadPluginDetailed(
                activity, p.url, p.fileHash, p.internalName, repo.url, true, p.fileSize,
                onProgress = loadProgressCallback(key, info),
                onPhase = loadPhaseCallback(key, info),
            )
        } catch (e: CancellationException) {
            // (v0.2.4) Never launder a cancellation into a failure:
            // a withTimeout kill must propagate as
            // TimeoutCancellationException, not "download_failed".
            throw e
        } catch (e: Exception) {
            EngineLogger.log("bridge", "providerSetOn download threw")
            Triple(false, "download_failed", null)
        }
        if (!loaded) {
            // (v0.2.2) A download that reports false may still have
            // registered the API in-memory — resolve before giving up.
            val alreadyLoaded = resolveApi(providerName, p.internalName, repoId)
                ?: apisForPlugin(repo, p).firstOrNull { it.name == providerName }
            if (alreadyLoaded != null) {
                // (repo-fix-2 §3) OFF-1: the success path had no
                // generation guard while the failure path did, so an
                // OFF mid-load was re-ONed here. Guard both writes.
                if (!loadJobMayWrite(key, gen, repoId)) return
                expandLoadedApis(repo, repoId, providerName, p)
                if (!loadJobMayWrite(key, gen, repoId)) return
                setLoadStateIfCurrent(key, info, "done", null, null, null)
                return
            }
            val code = failureCode ?: "network_error"
            EngineLogger.log("bridge", "providerSetOn $providerName failed: $code detail=$failureDetail")
            failProviderLoad(key, gen, writtenKeys, info, code, failureDetail)
            return
        }
        // (v2.6.2) Download+load succeeded but registered no
        // API where APIs are expected: honest load_no_api
        // failure (ON kept, retryable), never "done" behind a
        // provider_not_found feed. Plugin-only stays done.
        if (apisForPlugin(repo, p).isEmpty() && wrapperExpectApis) {
            EngineLogger.log(
                "bridge",
                "providerSetOn $providerName load_no_api after download " +
                    providerNotFoundDiag(repoId, providerName),
            )
            failProviderLoad(
                key, gen, writtenKeys, info, "load_no_api",
                "loaded with no provider API",
            )
            return
        }
        // (repo-fix-2 §3) OFF-1 / DEL-2: guard the success writes the
        // same way failProviderLoad guards the revert.
        if (!loadJobMayWrite(key, gen, repoId)) return
        expandLoadedApis(repo, repoId, providerName, p)
        EngineLogger.log("bridge", "providerSetOn ON $providerName")
        if (!loadJobMayWrite(key, gen, repoId)) return
        setLoadStateIfCurrent(key, info, "done", null, null, null)
    }

    // (repo fix §2) No-manifest fallback: re-download + load a stored
    // .cs3 from its stored URL (no hash/size to check). Lets an ON
    // succeed offline for an already-downloaded plugin instead of
    // failing on a transient manifest fetch (the old R2 veto).
    private suspend fun loadFromStoredUrl(
        repo: RepositoryData,
        repoId: String,
        providerName: String,
        key: String,
        gen: Long,
        writtenKeys: List<String>,
        info: ProviderLoadInfo,
        data: PluginData,
    ) {
        val pluginUrl = data.url
        if (pluginUrl == null) {
            val loadFailure = PluginManager.lastLoadFailureFor(data.filePath)
            EngineLogger.log(
                "bridge",
                "providerSetOn $providerName provider_not_found (no stored url) " +
                    providerNotFoundDiag(repoId, providerName),
            )
            failProviderLoad(
                key, gen, writtenKeys, info,
                loadFailure?.first ?: "provider_not_found",
                loadFailure?.second,
            )
            return
        }
        val (loaded, failureCode, failureDetail) = try {
            PluginManager.downloadPluginDetailed(
                activity, pluginUrl, null, data.internalName, repo.url, true, null,
                onProgress = loadProgressCallback(key, info),
                onPhase = loadPhaseCallback(key, info),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Triple(false, "download_failed", null)
        }
        if (!loaded) {
            val alreadyLoaded = resolveApi(providerName, data.internalName, repoId)
            if (alreadyLoaded != null) {
                if (!loadJobMayWrite(key, gen, repoId)) return
                setLoadStateIfCurrent(key, info, "done", null, null, null)
                return
            }
            failProviderLoad(key, gen, writtenKeys, info, failureCode ?: "network_error", failureDetail)
            return
        }
        // (v2.6.2) Zero-API where APIs are expected is not done.
        val loadedApis = APIHolder.allProviders.filter {
            it.sourcePlugin == data.filePath
        }
        if (loadedApis.isEmpty() &&
            providerExpectedApis(repo, providerName, data.internalName)
        ) {
            EngineLogger.log(
                "bridge",
                "providerSetOn $providerName load_no_api after stored-url download " +
                    providerNotFoundDiag(repoId, providerName),
            )
            failProviderLoad(
                key, gen, writtenKeys, info, "load_no_api",
                "loaded with no provider API",
            )
            return
        }
        if (loadedApis.isNotEmpty()) {
            store.rememberProviderApiNames(
                repoId, data.internalName, loadedApis.map { it.name },
            )
            expandLoadedApisCore(
                repoId, providerName, data.internalName, loadedApis,
            )
        }
        if (!loadJobMayWrite(key, gen, repoId)) return
        setLoadStateIfCurrent(key, info, "done", null, null, null)
    }

    // (v0.2.11 B F1) ON-ing a multi-API plugin ONs each of its MainAPIs
    // and clears the plugin-name key, so it cannot build an unresolvable
    // Home tab. Extracted from the old synchronous providerSetOn so the
    // background job applies the same expansion after the load lands.
    private fun expandLoadedApis(repo: RepositoryData, repoId: String, providerName: String, p: SitePlugin) {
        // (repo-fix-2 §3) Never expand into a deleted repo: a load job
        // that outlived its repo must not write Room rows for it
        // (DEL-2). The generation half is guarded at the call sites.
        if (findRepo(repoId) == null) return
        val apis = apisForPlugin(repo, p)
        // (v2.1.28 Fix 1) Remember on EVERY successful load, not only
        // the plugin-name expansion branch: the remembered names are
        // what keep rows/tabs name-stable while unloaded.
        if (apis.isNotEmpty()) {
            store.rememberProviderApiNames(repoId, p.internalName, apis.map { it.name })
        }
        expandLoadedApisCore(repoId, providerName, p.internalName, apis, p.name)
    }

    private fun expandLoadedApisCore(
        repoId: String, providerName: String, internalName: String,
        apisIn: List<MainAPI>, pluginName: String? = null,
    ) {
        if (findRepo(repoId) == null) return
        // (repo-declared suppression) Expansion writes kept
        // inners only.
        val apis = apisIn.filter {
            !store.isSuppressedApi(repoId, it.name)
        }
        // (v2.1.29 E-11) API-level ON load: drop a stale plugin OFF row.
        if (pluginName != null && providerName in apis.map { it.name } &&
            store.providerRowSnapshot(repoId, pluginName)?.on == false &&
            store.isProviderOn(repoId, providerName)
        ) {
            store.deleteProviderRow(repoId, pluginName)
        }
        if (apis.isNotEmpty() && providerName !in apis.map { it.name }) {
            // (repo-fix-2 OFF-2 closure) An explicit plugin-name OFF row
            // covers its APIs: a load landing after the OFF must NOT
            // repaint them ON. Force them OFF instead — the OFF was
            // written while the plugin was unloaded, so the per-API rows
            // may still be stale-ON. (The generation guard normally
            // blocks a superseded job; this is the backstop for the
            // check-then-act race and any load that legitimately lands
            // after the OFF.)
            val pluginOffRow = store.providerRowSnapshot(repoId, providerName)
            if (pluginOffRow?.on == false) {
                // (v2.1.29 E-11) Newer explicit API ON beats plugin OFF.
                val newerApiOn = apis.any { api ->
                    val r = store.providerRowSnapshot(repoId, api.name)
                    r?.on == true && r.updatedAt > pluginOffRow.updatedAt
                }
                if (!newerApiOn) {
                    for (api in apis) store.setProviderOn(repoId, api.name, false)
                    EngineLogger.log("bridge", "providerSetOn ON $providerName NOT expanded — explicit OFF row stands")
                    return
                }
                store.deleteProviderRow(repoId, providerName)
            }
            for (api in apis) {
                // (v2.1.30) Restored plugin-name ON expansion keeps
                // the account decision time; a manual toggle deleted
                // the plugin row first, so it stamps now as before.
                // A newer explicit API OFF is never resurrected.
                val apiRow = store.providerRowSnapshot(repoId, api.name)
                if (pluginOffRow?.on == true && apiRow != null && !apiRow.on &&
                    apiRow.updatedAt > pluginOffRow.updatedAt
                ) continue
                store.setProviderOnAt(
                    repoId, api.name, true,
                    if (pluginOffRow?.on == true) pluginOffRow.updatedAt else 0L,
                )
                store.setProviderAutoOff(repoId, api.name, false)
            }
            // (repo-fix-2 OFF-2 closure) Delete the plugin-name row
            // instead of writing it false, so a present row with
            // on=false stays an unambiguous explicit OFF (see
            // providerEntries).
            store.deleteProviderRow(repoId, providerName)
            store.rememberProviderApiNames(repoId, internalName, apis.map { it.name })
            // (v2.7.5 Providers lock) A configured plugin's APIs
            // are configured too, under their real API names.
            if (store.isAdminProviderRecorded(repoId, providerName)) {
                for (api in apis) store.recordAdminProviderCurrent(repoId, api.name)
            }
            EngineLogger.log("bridge", "providerSetOn ON $providerName expanded to ${apis.map { it.name }}")
        }
    }

    private fun loadProgressCallback(key: String, info: ProviderLoadInfo): (Long, Long?) -> Unit = { downloaded, total ->
        if (providerLoadStates[key] === info) {
            info.progress = if (total != null && total > 0) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
            info.total = total
        }
    }

    private fun loadPhaseCallback(key: String, info: ProviderLoadInfo): (String) -> Unit = { phase ->
        if (providerLoadStates[key] === info) info.state = phase
    }

    // Write a load state only while this job still owns the key (a
    // superseding toggle replaces the map entry).
    private fun setLoadStateIfCurrent(key: String, info: ProviderLoadInfo, state: String, progress: Float?, total: Long?, error: String?) {
        if (providerLoadStates[key] !== info) return
        info.state = state
        info.progress = progress
        info.total = total
        info.error = error
    }

    // (v2.1.26 Fix 7) Honest failure WITHOUT the silent auto-OFF: a
    // failed load marks the load state failed with the typed code
    // (readable via providerLoadState and, from v2.1.26, on the row
    // itself — see providerRowJson loadState/loadError) and leaves the
    // user's ON exactly as tapped, so the provider retries on next use
    // (search/feed on-demand load) and the user can turn it OFF
    // deliberately. The old code reverted the optimistic ON here, so
    // tap ON -> job fails -> ON silently reverted. The generation
    // guard stays: a superseded job must never mark a newer toggle's
    // state failed. (writtenKeys is kept for call-site stability.)
    private fun failProviderLoad(key: String, gen: Long, writtenKeys: List<String>, info: ProviderLoadInfo, code: String, detail: String?) {
        if (providerLoadStates[key] !== info) return
        if (providerLoadGen[key]?.get() != gen) return
        info.state = "failed"
        info.progress = null
        info.error = code
        EngineLogger.log("bridge", "providerSetOn load failed $key: $code detail=$detail (ON kept)")
    }

    // (repo fix §2) OFF unloads the plugin in the background — never on
    // the reply path. A superseded ON load is joined first (bounded):
    // unloading under a running load would race the loader. The unload
    // is skipped if a newer toggle owns the key or a sibling API is
    // still ON (same rule as the old synchronous OFF).
    private fun startProviderUnloadJob(repo: RepositoryData, repoId: String, providerName: String, key: String, gen: Long) {
        bridgeScope.launch {
            try {
                val loadJob = providerLoadJobs[key]
                if (loadJob != null) {
                    try {
                        withTimeoutOrNull(35_000) { loadJob.join() }
                    } catch (e: Exception) {
                        EngineLogger.log("bridge", "providerSetOn unload await threw")
                    }
                }
                if (providerLoadGen[key]?.get() != gen) return@launch
                val local = localPluginData(repo, providerName) ?: return@launch
                val (data, apis) = local
                val isPluginNameRow = apis.isNotEmpty() && providerName !in apis.map { it.name }
                if (!isPluginNameRow) {
                    val siblingsOn = apis.any { it.name != providerName && store.isProviderOn(repoId, it.name) }
                    if (siblingsOn) return@launch
                }
                if (providerLoadGen[key]?.get() != gen) return@launch
                try {
                    PluginManager.unloadPlugin(data.filePath)
                } catch (e: Exception) {
                    EngineLogger.log("bridge", "providerSetOn unload threw")
                }
            } catch (e: CancellationException) {
                // Scope torn down; nothing to do.
            } catch (t: Throwable) {
                EngineLogger.log("bridge", "providerSetOn unload job threw ${t.javaClass.simpleName}")
            }
        }
    }

    // ---- E7 / E8 ----

    /**
     * (v0.2.2) Human-readable message for a provider download/load
     * failure code (shown as a toast). The code itself is the stable
     * machine value; the message says what it means.
     */
    private fun providerFailureMessage(code: String, providerName: String): String = when {
        code.startsWith("http_") -> "$providerName: server error (${code.removePrefix("http_")}) — try again"
        code == "download_failed" -> "$providerName: could not download — check the connection and try again"
        // (v0.2.4) These two used to fall through to the bare
        // "Could not download X" else-branch: a slow download killed
        // by a timeout, and a provider the content check could not
        // reach at all, both deserved their own message.
        code == "timeout" -> "$providerName: download timed out on a slow connection — try again"
        code == "network_error" -> "$providerName: could not reach the provider — check the connection and try again"
        code == "download_empty" -> "$providerName: server sent an empty file — try again"
        code == "hash_mismatch" -> "$providerName: download failed its integrity check — try again"
        code == "download_io" -> "$providerName: could not save the file — check storage and try again"
        code == "dex_writable" -> "$providerName: phone refused to load the file (writable dex) — try again"
        code == "load_class_missing" -> "$providerName: file is missing its provider class — the repo file is broken"
        code == "download_incomplete" -> "$providerName: download stopped short of the full file — try again"
        // (v0.2.4) New code: the .cs3 has no manifest.json.
        code == "load_no_manifest" -> "$providerName: file is missing its manifest — the repo file is broken"
        // (v0.2.5) New codes from the direct ZipFile manifest read: the
        // downloaded file is not a zip at all, the plugin file is gone
        // from disk, or its manifest JSON does not parse.
        code == "bad_zip" -> "$providerName: downloaded file is damaged — try again"
        code == "file_missing" -> "$providerName: plugin file is missing — try again"
        code == "bad_manifest" -> "$providerName: file info is unreadable — the repo file is broken"
        code == "load_failed" -> "$providerName: could not load — try again"
        // (v0.2.11) Mega: loaded fine, registers no MainAPI — it adds
        // repositories instead of streaming video.
        code == "plugin_only" -> "$providerName: loaded — adds repositories, no video provider"
        // (v2.6.2) Loaded but registered no API where the
        // manifest/remembered names prove one is expected.
        code == "load_no_api" -> "$providerName: loaded but registered no provider — try again"
        else -> "Could not download $providerName"
    }

    /** (v0.2.2) True when the device has an active network. A health
     * probe or provider test that runs while offline must never be
     * reported as "the provider is broken". */
    private fun isOnline(): Boolean {
        return try {
            val cm = activity.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            // INTERNET only — NOT VALIDATED: on a captive-portal Wi-Fi
            // (this app's own use case) validation can lag while the
            // network already works; a real failure is still reported
            // honestly by the download itself.
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: Exception) {
            true
        }
    }

    /**
     * (v0.2.10) Row reason detail, truncated to the first line
     * (exception + top frame). The detail comes from
     * Resource.Failure.errorString via getStackTracePretty() — the
     * message plus one "File.kt NNN" line per frame — and the row
     * renders it inline after " — ", so the full trace overflowed the
     * row and covered other rows (v0.2.9 screenshots). The FULL trace
     * stays in the EngineLogger (providerTest / firstContentItem log
     * it), so forensics lose nothing — only the row display is
     * shortened. The one exception to "first line only": when the
     * second line is a top frame ("Anichi.kt 171"), keep it — that
     * frame names WHERE it failed, which is the useful half.
     */
    private fun truncateReasonDetail(detail: String?): String? {
        if (detail == null) return null
        val lines = detail.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val first = lines[0]
        if (lines.size < 2) return first
        val second = lines[1]
        return if (second.matches(Regex("^[A-Za-z0-9_.\$]+\\.kt \\d+$"))) {
            "$first; $second"
        } else {
            first
        }
    }

    private suspend fun providerTest(repoIdIn: String, providerName: String): JSONObject {
        val repo = findRepo(repoIdIn) ?: return err("repo_not_found", "Repository not found")
        // (v2.1.29 E-49) Health rows under the canonical repo id.
        val repoId = repoId(repo.url)
        val wrapper = findWrapper(repo, providerName)
            ?: return err("provider_not_found", "Provider not found")
        val p = wrapper.plugin
        // (v2.1.29 E-18) Restore prior loaded state: testing an OFF
        // provider must not leave it loaded behind the user's back.
        val wasLoadedBefore = resolveApi(providerName, p.internalName, repoId) != null ||
            storedPluginData(repo, p.internalName)?.let {
                PluginManager.plugins.containsKey(it.filePath)
            } == true
        suspend fun restoreLoadedState() {
            if (wasLoadedBefore) return
            val anyOn = store.isProviderOn(repoId, providerName) ||
                store.isProviderOn(repoId, p.name) ||
                apisForPlugin(repo, p).any { store.isProviderOn(repoId, it.name) } ||
                store.providerApiNames(repoId, p.internalName)
                    .any { store.isProviderOn(repoId, it) }
            if (anyOn) return
            val data = storedPluginData(repo, p.internalName) ?: return
            try {
                PluginManager.unloadPlugin(data.filePath)
            } catch (t: Throwable) {
                EngineLogger.log("bridge", "providerTest restore unload threw ${t.javaClass.simpleName}")
            }
        }
        // (v0.2.1-5) Never download a Down plugin; report it honestly
        // (extra "down" field, same ok shape — no download attempted).
        if (p.status == PROVIDER_STATUS_DOWN) {
            recordHealth(repoId, providerName, JSONObject().put("load", false).put("linkResolution", false).put("lastError", "down"))
            return ok(
                JSONObject()
                    .put("repoId", repoId)
                    .put("providerName", providerName)
                    .put("load", false)
                    .put("content", false)
                    .put("video", false)
                    .put("down", true)
            )
        }
        // (v0.2.2) Offline is reported as offline — never as three red
        // crosses pretending the provider is broken.
        if (!isOnline()) {
            return ok(
                JSONObject()
                    .put("repoId", repoId)
                    .put("providerName", providerName)
                    .put("load", false)
                    .put("content", false)
                    .put("video", false)
                    .put("error", "offline")
            )
        }
        var load = false
        var content = false
        var feed = false
        var video = false
        var error: String? = null
        // (v0.2.6) Forensic detail threaded from the download+load
        // call (missing class name for load_class_missing); null
        // unless the load step failed. Surfaced verbatim in the row.
        var loadDetail: String? = null
        // (v0.2.9) Fix C: detail from the CONTENT/VIDEO stage (the
        // Failure errorString / loadLinks cause). The row shows
        // (detail ?: loadDetail); the two stages never both fail.
        var detail: String? = null
        // (v0.2.4) The download runs OUTSIDE the 45 s box: on a slow
        // network the .cs3 download gets its full 90 s HTTP budget
        // (2 attempts × 45 s, with resume + retry in
        // downloadPluginToFile), and only the content/video checks are
        // bounded by withTimeout(45_000). The JS side waits 180 s for
        // providerTest (90 s download + 45 s content box + margin). A
        // timeout kill inside the box still lands on the
        // TimeoutCancellationException catch below as an honest error =
        // "timeout".
        var api = resolveApi(providerName, p.internalName, repoId)
        if (api == null) {
            val (downloaded, downloadCode, downloadDetail) = try {
                PluginManager.downloadPluginDetailed(
                    activity, p.url, p.fileHash, p.internalName, repo.url, true, p.fileSize
                )
            } catch (e: CancellationException) {
                // (v0.2.4) A cancellation of the download is not a
                // provider failure: propagate, never relabel.
                throw e
            } catch (e: Exception) {
                EngineLogger.log("bridge", "providerTest download threw")
                Triple(false, "download_failed", null)
            }
            loadDetail = downloadDetail
            // (v0.2.2) Resolve even when the download reports
            // false: the API may already be registered in-memory.
            api = resolveApi(providerName, p.internalName, repoId)
                ?: apisForPlugin(repo, p).firstOrNull { it.name == providerName }
                ?: apisForPlugin(repo, p).firstOrNull()
            // (v0.2.3) Never return load:false with a null error:
            // a download that reports true but still leaves no
            // API registered is a load failure, not a silent one.
            // `downloaded` is kept for the log line only.
            // (v0.2.4) The code is threaded from the download call.
            if (api == null) {
                // (v0.2.11) Mega: a Plugin-only plugin (no MainAPI — e.g.
                // MegaProvider, whose Plugin.load() adds repos) loads
                // SUCCESSFULLY (downloaded=true, no code) yet registers
                // no API. That is not a load failure: report load=true
                // with the distinct plugin_only code so the row shows
                // "loads, adds repos" instead of three red crosses.
                if (downloaded && downloadCode == null &&
                    !providerExpectedApis(repo, providerName, p.internalName, p)
                ) {
                    load = true
                    error = "plugin_only"
                    EngineLogger.log("bridge", "providerTest $providerName: plugin-only (no MainAPI) — loaded OK")
                } else if (downloaded && downloadCode == null) {
                    // (v2.6.2) Zero-API where APIs are expected
                    // is a load failure, not plugin-only.
                    error = "load_no_api"
                    EngineLogger.log(
                        "bridge",
                        "providerTest $providerName load_no_api " +
                            providerNotFoundDiag(repoId, providerName),
                    )
                } else {
                    error = downloadCode ?: "load_failed"
                    EngineLogger.log("bridge", "providerTest $providerName failed: $error (downloaded=$downloaded)")
                }
            }
        }
        val apiForCheck = api
        // (v2.8.9) Honest stage + verdict. Stage budgets are
        // per-stage (feed 25 s, details 25 s, links 45 s per
        // candidate, two candidates) inside a 120 s content
        // box — the old shared 45 s box starved slow-but-real
        // providers into false FAIL. Search is a fallback when
        // the feed yields nothing, a second candidate is tried
        // when the first yields no playable link, and only a
        // plausibly-playable link counts as Video (any callback
        // used to pass). Verdict: PASS / PARTIAL / FAIL /
        // UNKNOWN (transport/timeout/own-solver: not proven
        // broken, health is not stamped fail).
        var stage = if (apiForCheck == null) "load" else "feed"
        var verdict = "UNKNOWN"
        if (apiForCheck != null) {
            try {
                withTimeout(120_000) {
                    error = null
                    detail = null
                    val feedProbe = withTimeoutOrNull(25_000) {
                        feedContentItem(apiForCheck)
                    }
                    load = true
                    feed = feedProbe?.item != null
                    var probe = feedProbe
                    if (probe?.item == null) {
                        stage = "search"
                        val searchProbe = withTimeoutOrNull(25_000) {
                            searchContentItem(apiForCheck, feedProbe?.probeWord)
                        }
                        if (searchProbe?.item != null) probe = searchProbe
                        else if (probe == null) probe = searchProbe
                    }
                    val candidates = listOfNotNull(probe?.item)
                    content = candidates.isNotEmpty()
                    if (probe?.transportFailed == true && !content) {
                        error = "network_error"
                        detail = probe.detail
                    } else if (!content) {
                        error = "no_content"
                        detail = probe?.detail
                    }
                    var linksError: String? = null
                    for (candidate in candidates) {
                        if (video) break
                        stage = "details"
                        val loaded = withTimeoutOrNull(25_000) {
                            APIRepository(apiForCheck).load(candidate.url)
                        }
                        if (loaded is Resource.Failure) {
                            if (error == null) {
                                error = if (loaded.isNetworkError) {
                                    "network_error"
                                } else {
                                    "load_failed"
                                }
                                detail = loaded.errorString
                            }
                            continue
                        }
                        val datas = (loaded as? Resource.Success)?.value
                            ?.let(::loadDataCandidates) ?: emptyList()
                        if (datas.isEmpty()) {
                            if (error == null) error = "no_links"
                            continue
                        }
                        stage = "links"
                        for (data in datas.take(3)) {
                            var gotPlayable = false
                            val links = withTimeoutOrNull(45_000) {
                                APIRepository(apiForCheck).loadLinks(
                                    data, false, { _: SubtitleFile -> },
                                ) { l: ExtractorLink ->
                                    if (isPlausiblyPlayable(l)) {
                                        gotPlayable = true
                                    }
                                }
                            }
                            if (gotPlayable) {
                                video = true
                                break
                            }
                            if (linksError == null) {
                                linksError = links?.error
                                    ?: if (links == null) "timeout" else null
                            }
                        }
                    }
                    // Second candidate via search when the feed
                    // item produced no playable link.
                    if (!video && content && stage == "links") {
                        stage = "search"
                        val alt = withTimeoutOrNull(25_000) {
                            searchContentItem(apiForCheck, feedProbe?.probeWord)
                        }?.item
                        if (alt != null &&
                            candidates.none { it.url == alt.url }
                        ) {
                            stage = "details"
                            val loaded = withTimeoutOrNull(25_000) {
                                APIRepository(apiForCheck).load(alt.url)
                            }
                            val datas = (loaded as? Resource.Success)?.value
                                ?.let(::loadDataCandidates) ?: emptyList()
                            stage = "links"
                            for (data in datas.take(3)) {
                                var gotPlayable = false
                                val links = withTimeoutOrNull(45_000) {
                                    APIRepository(apiForCheck).loadLinks(
                                        data, false, { _: SubtitleFile -> },
                                    ) { l: ExtractorLink ->
                                        if (isPlausiblyPlayable(l)) {
                                            gotPlayable = true
                                        }
                                    }
                                }
                                if (gotPlayable) {
                                    video = true
                                    break
                                }
                                if (linksError == null) {
                                    linksError = links?.error
                                }
                            }
                        }
                    }
                    if (video) {
                        error = null
                        detail = null
                        stage = "done"
                    } else if (content && error == null) {
                        error = "no_links"
                        detail = linksError
                    }
                }
            } catch (e: TimeoutCancellationException) {
                EngineLogger.log("bridge", "providerTest timeout $providerName stage=$stage")
                error = "timeout"
            } catch (e: CancellationException) {
                restoreLoadedState()
                throw e
            } catch (e: Exception) {
                EngineLogger.log("bridge", "providerTest threw stage=$stage")
                error = "network_error"
            }
        }
        val ownSolver = providerName in setOf("MovieLinkBD", "MLSBD")
        verdict = when {
            video || error == "plugin_only" -> "PASS"
            error == "offline" || error == "timeout" ||
                error == "network_error" -> "UNKNOWN"
            ownSolver && load -> "UNKNOWN"
            load && content -> "PARTIAL"
            load -> "PARTIAL"
            else -> "FAIL"
        }
        if (verdict == "UNKNOWN" && ownSolver && load && !video) {
            error = "needs_foreground"
            detail = "Open this provider once so its verify can complete, then test again"
            stage = "verify"
        }
        // (v1.0.17 P15-01) Feed the Part H record: load / data-validation
        // (content) / link-resolution (links found). Stream validation and
        // playback are NOT claimed here — the Test never validates a stream
        // or plays anything. A success clears the last error.
        restoreLoadedState()
        // (v2.8.9) Health detail only on a proven PASS/FAIL;
        // PARTIAL/UNKNOWN (timeout, transport, own-solver)
        // must not stamp a provider broken.
        if (verdict == "PASS" || verdict == "FAIL") {
            recordHealth(repoId, providerName, JSONObject()
                .put("load", load)
                .put("dataValidation", content)
                .put("linkResolution", video)
                .put("verdict", verdict)
                .put("stage", stage)
                .put("lastError", if (error != null) (detail ?: error) else JSONObject.NULL))
        }
        return ok(
            JSONObject()
                .put("repoId", repoId)
                .put("providerName", providerName)
                .put("load", load)
                .put("content", content)
                .put("feed", feed)
                .put("video", video)
                .put("links", video)
                .put("error", error ?: JSONObject.NULL)
                // (v0.2.6) Forensic detail, verbatim (a class name for
                // load_class_missing); the row appends it after the
                // translated reason so the screenshot names WHAT is
                // missing. Null unless the load step failed.
                // (v0.2.9) Fix C: content/video-stage detail rides here
                // too — the row no longer drops forensics by construction.
                // (v0.2.10) Truncated to the first line (+ top frame):
                // the full trace overflowed the row. This .put is the
                // ONLY place detail enters a row, so every surface gets
                // the short form; the full trace stays in the log.
                .put("detail", truncateReasonDetail(detail ?: loadDetail) ?: JSONObject.NULL)
                .put("verdict", verdict)
                .put("stage", stage)
        )
    }

    /** (v1.0.17 P15-01) JS-side playback verdicts: only real playback may
     * set playback success. playback=true stamps playback + the last
     * successful-playback time and the summary "ok"; playback=false
     * records the failure + last error but leaves the summary alone (one
     * bad link is not proof the provider is dead). */
    private fun providerHealthRecord(params: JSONObject): JSONObject {
        val repoId = canonicalRepoId(params.str("repoId", ""))
        val name = params.str("providerName", "")
        if (repoId.isBlank() || name.isBlank()) return err("invalid_input", "Missing provider")
        val update = JSONObject()
        if (params.has("playback") && !params.isNull("playback")) {
            val okPlay = params.optBoolean("playback", false)
            update.put("playback", okPlay)
            if (okPlay) {
                update.put("lastSuccessAtMs", System.currentTimeMillis())
                store.setProviderHealth(repoId, name, "ok")
            }
        }
        if (params.has("lastError") && !params.isNull("lastError")) update.put("lastError", params.str("lastError"))
        if (params.has("playerPrep") && !params.isNull("playerPrep")) update.put("playerPrep", params.optBoolean("playerPrep", false))
        store.updateProviderHealthDetail(repoId, name, update)
        return ok(JSONObject().put("repoId", repoId).put("providerName", name))
    }

    /** (v1.0.17 P15-01/P15-08) Resolve a provider NAME to its repo id for
     * health recording from the play path (which only carries the name).
     * Non-suspend by construction: providerDiag (a plain fun) calls this
     * via recordHealthByName, so the suspend
     * RepositoryManager.getRepoPlugins cannot be used here (it broke CI
     * run 46093356609: "Suspend function 'getRepoPlugins' should be called
     * only from a coroutine or another suspend function"). The live
     * MainAPI set (APIHolder.allProviders) carries sourcePlugin paths,
     * matched against each repo's sanitized folder — the same pattern
     * apisForRepo uses (E:4184). A plugin with no MainAPI cannot produce
     * a play-path provider name, so no plugin-name fallback is needed. */
    private fun repoIdForProviderName(name: String): String? {
        if (store.isSuppressedApiName(name)) return null
        for (api in APIHolder.allProviders) {
            if (api.name != name) continue
            val pluginPath = api.sourcePlugin ?: continue
            for (repo in RepositoryManager.getRepositories()) {
                if (pluginPath.contains("/${PluginManager.getPluginSanitizedFileName(repo.url)}/")) return repoId(repo.url)
            }
        }
        return null
    }

    private fun recordHealthByName(name: String, update: JSONObject) {
        val repoId = repoIdForProviderName(name) ?: return
        store.updateProviderHealthDetail(repoId, name, update)
    }

    private fun recordHealth(repoId: String, name: String, update: JSONObject) =
        store.updateProviderHealthDetail(canonicalRepoId(repoId), name, update)

    /**
     * (v0.2.1-l, v0.2.2) Content check shared by providerTest and
     * healthProbe: the home page when the provider has one, else a
     * search-based check. A provider with hasMainPage=false (or an empty
     * home page) must not fail Content/Video just for having no home
     * page. Returns the first usable SearchResponse found, or null.
     *
     * (v0.2.2) The second value reports TRANSPORT failure: true when the
     * site could not be reached at all (Resource.Failure with
     * isNetworkError, or a thrown exception) as opposed to the site
     * answering with no usable content. Callers must NOT treat a
     * transport failure as "the provider is broken" — that is what
     * auto-offed every provider on a dead network.
     *
     * (v0.2.9) Fix C/D/E: now a Triple — the third value is the Failure
     * errorString, threaded through so the row can name the cause instead
     * of "unknown reason". Cancellation (including the withTimeout kill)
     * is rethrown, never converted to a transport failure (Fix D). The
     * search probe word is a TITLE word, never a genre word (Fix E):
     * homepage-derived title words first, then "over" / "iron" / "guy".
     * AniKoto's search is a title-keyword filter: keyword=movie returns
     * nothing while a title word returns real links.
     */
    // (v0.2.11) C-1: the Content probe is split in two so the test and
    // the Home feed exercise the SAME path. feedContentItem is getMainPage
    // alone (exactly what homeFeed does); searchContentItem is the search
    // fallback, used only for providers with no home page. firstContentItem
    // keeps the old combined behaviour for the health probe.
    private data class ContentProbe(
        val item: SearchResponse?,
        val transportFailed: Boolean,
        val detail: String?,
        val probeWord: String?,
    )

    private suspend fun feedContentItem(api: MainAPI): ContentProbe {
        var transportFailed = false
        var failureDetail: String? = null
        if (!api.hasMainPage) return ContentProbe(null, false, null, null)
        val feed = try {
            APIRepository(api).getMainPage(1)
        } catch (e: CancellationException) {
            // (v0.2.9) Fix D: never launder a cancellation (incl. the
            // withTimeout kill) into a transport failure.
            throw e
        } catch (e: Exception) {
            transportFailed = true
            failureDetail = "${e.javaClass.simpleName}: ${e.message ?: "no message"}".take(200)
            null
        }
        if (feed is Resource.Failure) {
            if (feed.isNetworkError) transportFailed = true
            failureDetail = feed.errorString
        }
        val sections = (feed as? Resource.Success<List<HomePageResponse?>>)?.value
        val probeWord = probeWordFromSections(sections)
        val first = sections
            ?.flatMap { it?.items ?: emptyList() }
            ?.firstOrNull { it.list.isNotEmpty() }
            ?.list?.firstOrNull()
        return ContentProbe(first, transportFailed, failureDetail, probeWord)
    }

    private suspend fun searchContentItem(api: MainAPI, probeWord: String?): ContentProbe {
        var transportFailed = false
        var failureDetail: String? = null
        // (v0.2.11) C-3: try EVERY word unless the failure is a transport
        // failure; a site rejecting one query no longer ends the probe.
        // The failing word is recorded in the detail.
        val words = (listOfNotNull(probeWord) + listOf("over", "iron", "guy")).distinct()
        for (word in words) {
            val res = try {
                APIRepository(api).search(word, 1)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                transportFailed = true
                failureDetail = "$word: ${e.javaClass.simpleName}: ${e.message ?: "no message"}".take(200)
                break
            }
            if (res is Resource.Failure) {
                failureDetail = "$word: ${res.errorString}"
                if (res.isNetworkError) {
                    transportFailed = true
                    break
                }
                continue
            }
            val item = (res as? Resource.Success<SearchResponseList>)?.value?.items?.firstOrNull()
            if (item != null) return ContentProbe(item, false, null, probeWord)
        }
        return ContentProbe(null, transportFailed, failureDetail, probeWord)
    }

    private suspend fun firstContentItem(api: MainAPI): ContentProbe {
        val feedProbe = feedContentItem(api)
        if (feedProbe.item != null) return feedProbe
        // Home page exists but came back empty, or no home page: fall
        // through to the search check instead of failing a working provider.
        val searchProbe = searchContentItem(api, feedProbe.probeWord)
        if (searchProbe.item != null) return searchProbe
        // Keep the feed's transport signal when the search found nothing.
        return ContentProbe(
            null,
            feedProbe.transportFailed || searchProbe.transportFailed,
            searchProbe.detail ?: feedProbe.detail,
            feedProbe.probeWord,
        )
    }

    /**
     * (v0.2.9) Fix E: first usable title word from home-page list names
     * (and item titles, when present). Genre/section words are excluded:
     * they are not title keywords and a title-keyword search for them
     * returns nothing on providers like AniKoto.
     */
    private fun probeWordFromSections(sections: List<HomePageResponse?>?): String? {
        val stop = setOf(
            "movie", "movies", "tv", "series", "anime", "cartoon", "cartoons",
            "documentary", "live", "home", "popular", "trending", "latest",
            "top", "new", "featured", "recommended", "all", "list", "watch",
            "free", "hd", "dubbed", "subbed"
        )
        val words = ArrayList<String>()
        sections?.forEach { section ->
            section?.items?.forEach { list ->
                // (v0.2.11) C-3: unicode letters, not ASCII only — a
                // Bengali/Hindi catalogue yields its own title words.
                words += list.name.split(Regex("""[^\p{L}]+""")).filter { it.length >= 3 }
                list.list.forEach { item ->
                    words += item.name.split(Regex("""[^\p{L}]+""")).filter { it.length >= 3 }
                }
            }
        }
        return words.map { it.lowercase() }.firstOrNull { it !in stop }
    }

    private suspend fun providerHealthCheck(onlyOn: Boolean): JSONObject {
        // Targets are per MainAPI (one per loaded API; one plugin row when
        // not loaded), so a 4-API plugin is probed as 4 providers.
        val targets = mutableListOf<HealthTarget>()
        for (repo in RepositoryManager.getRepositories()) {
            val id = repoId(repo.url)
            val wrappers = try {
                RepositoryManager.getRepoPlugins(repo)
            } catch (e: Exception) {
                null
            } ?: continue
            for (w in wrappers) {
                val apis = apisForPlugin(repo, w.plugin)
                if (apis.isEmpty()) {
                    targets.add(HealthTarget(id, repo, w, w.plugin.name, null))
                } else {
                    for (api in apis) targets.add(HealthTarget(id, repo, w, api.name, api))
                }
            }
        }
        // (v0.2.1-3) onlyOn is honoured: by default only ON providers are
        // probed; onlyOn=false (explicit "check all") also reports OFF
        // providers — but their probes skip network work when the plugin
        // was never downloaded (see healthProbe).
        val filtered = if (onlyOn) {
            targets.filter { store.isProviderOn(it.repoId, it.providerName) }
        } else {
            targets
        }
        val results = JSONArray()
        val autoOff = JSONArray()
        val autoOn = JSONArray()
        // (v1.0.17 P15-07) Bounded pool (4 in flight, design §5.3) instead
        // of sequential chunks, with a 100 s overall cap (inside the JS
        // 120 s wait) and partial results: one hung provider can no longer
        // make the whole sweep report nothing.
        var partial = false
        var deferreds: List<Deferred<JSONObject>> = emptyList()
        try {
            withTimeout(100_000) {
                coroutineScope {
                    val sem = Semaphore(4)
                    val jobs = filtered.map { t ->
                        async {
                            sem.withPermit {
                                // (v2.1.29 E-25) Per-probe Throwable
                                // isolation: one plugin Error never
                                // kills the sweep.
                                try {
                                    healthProbe(t)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (t2: Throwable) {
                                    EngineLogger.log("bridge", "healthProbe threw ${t2.javaClass.simpleName}")
                                    probeJson(t.repoId, t.providerName, null, store.isProviderOn(t.repoId, t.providerName), store.isProviderAutoOff(t.repoId, t.providerName), "")
                                }
                            }
                        }
                    }
                    deferreds = jobs
                    jobs.awaitAll()
                }
            }
        } catch (e: TimeoutCancellationException) {
            partial = true
            EngineLogger.log("bridge", "health sweep timed out — partial results")
        }
        for (d in deferreds) {
            if (!d.isCompleted) continue
            val probe = try { d.getCompleted() } catch (t: Throwable) { continue }
            results.put(probe)
            when (probe.str("change", "")) {
                "off" -> autoOff.put(probe.str("providerName", ""))
                "on" -> autoOn.put(probe.str("providerName", ""))
            }
        }
        return ok(
            JSONObject()
                .put("results", results)
                .put("autoOff", autoOff)
                .put("autoOn", autoOn)
                .put("partial", partial)
        )
    }

    private data class HealthTarget(
        val repoId: String,
        val repo: RepositoryData,
        val wrapper: PluginWrapper,
        val providerName: String,
        val api: MainAPI?,
    )

    /**
     * One health probe. Returns a JSON object with repoId, providerName,
     * health ("ok"/"fail", or null when skipped), on + autoOff (post-probe
     * bridge state, so the UI can sync exactly), and change: "off" when an
     * ON provider failed and was auto-switched off, "on" when a previously
     * auto-off provider recovered, else "".
     *
     * (v0.2.1-3) A provider the probe cannot resolve is NEVER auto-offed:
     * it first attempts a download (like providerTest), and only marks
     * fail after resolution + a real getMainPage/search attempt. A
     * provider that was never downloaded is skipped entirely — no
     * health="fail" stamp, no state change.
     */
    private suspend fun healthProbe(t: HealthTarget): JSONObject {
        val name = t.providerName
        val wasOn = store.isProviderOn(t.repoId, name)
        val wasAutoOff = store.isProviderAutoOff(t.repoId, name)
        val previousHealth = store.providerHealth(t.repoId, name)
        // (v0.2.2) Offline: never stamp a provider "fail", never attempt
        // a doomed download, never auto-off when the device itself has no
        // network. A dead network used to auto-off EVERY provider at once.
        if (!isOnline()) {
            return probeJson(t.repoId, name, previousHealth, wasOn, wasAutoOff, "")
        }
        var api = t.api ?: resolveApi(name, t.wrapper.plugin.internalName, t.repoId)
        if (api == null) {
            if (!wasOn && !wasAutoOff) {
                // Never downloaded, never ON: skip, do not stamp "fail".
                return probeJson(t.repoId, name, previousHealth, wasOn, wasAutoOff, "")
            }
            // Was ON (or auto-off): attempt download first, like providerTest.
            // (v2.1.28 Fix 1) Never download while a toggle load job
            // for this repo is already fetching/loading a plugin: the
            // post-toggle health sweep used to race the toggle's own
            // download of the same .cs3. Skip honestly instead.
            val toggleLoadActive = providerLoadJobs.entries.any {
                it.key.startsWith("${t.repoId}|") && it.value.isActive
            }
            if (toggleLoadActive) {
                return probeJson(t.repoId, name, previousHealth, wasOn, wasAutoOff, "")
            }
            if (t.wrapper.plugin.status != PROVIDER_STATUS_DOWN) {
                val downloaded = try {
                    PluginManager.downloadPlugin(
                        activity, t.wrapper.plugin.url, t.wrapper.plugin.fileHash,
                        t.wrapper.plugin.internalName, t.repo.url, true, t.wrapper.plugin.fileSize
                    )
                } catch (e: CancellationException) {
                    // (v0.2.4) Never launder a cancellation into a
                    // failure: propagate the TimeoutCancellationException.
                    throw e
                } catch (e: Exception) {
                    EngineLogger.log("bridge", "healthProbe download threw")
                    false
                }
                // (v0.2.2) Resolve even when the download reports false:
                // the API may already be registered in-memory.
                api = resolveApi(name, t.wrapper.plugin.internalName, t.repoId)
                    ?: apisForPlugin(t.repo, t.wrapper.plugin).firstOrNull { it.name == name }
                    ?: apisForPlugin(t.repo, t.wrapper.plugin).firstOrNull()
            }
            if (api == null) {
                // Still unresolvable: skip, do not stamp "fail".
                return probeJson(t.repoId, name, previousHealth, wasOn, wasAutoOff, "")
            }
        }
        // (v0.2.1-m) Probe with the provider's own getMainPage timeout,
        // capped sanely at 30 s — not a fixed 15 s that fails
        // slow-but-working providers.
        val probeTimeoutMs = APIRepository.getTimeout(api.getMainPageTimeoutMs)
            .coerceIn(5_000L, 30_000L)
        var healthy = false
        var transportFailed = false
        var loadOk: Boolean? = null
        var probeError: String? = null
        try {
            withTimeout(probeTimeoutMs) {
                val probe = firstContentItem(api)
                healthy = probe.item != null
                transportFailed = probe.transportFailed
                // (v1.0.17 P15-04) Probe "ok" must mean more than "the home
                // page answered": load the first item too, inside the same
                // timeout box, so ok means content actually loads.
                if (probe.item != null && !transportFailed) {
                    val loaded = APIRepository(api).load(probe.item.url)
                    loadOk = (loaded as? Resource.Success<*>) != null
                    if (loaded is Resource.Failure) {
                        if (loaded.isNetworkError) transportFailed = true
                        else probeError = "load_failed"
                    }
                }
                if (loadOk == false) healthy = false
                if (probe.item == null && !transportFailed) probeError = "no_content"
            }
        } catch (e: CancellationException) {
            // (v0.2.9) Fix D: a cancelled probe propagates; only a probe
            // TIMEOUT (not an external cancellation) counts as a transport
            // failure with no state change. withTimeout throws
            // TimeoutCancellationException, a CancellationException — so
            // rethrow when the parent scope itself is cancelled.
            if (!currentCoroutineContext().isActive) throw e
            healthy = false
            transportFailed = true
        } catch (e: Exception) {
            healthy = false
            transportFailed = true
        }
        // (v0.2.2) The site could not be reached at all (transport
        // failure): keep the previous health, change NO state. Only a
        // site that answered with no usable content counts as unhealthy.
        if (transportFailed && !healthy) {
            EngineLogger.log("bridge", "healthProbe $name transport failed — no state change")
            return probeJson(t.repoId, name, previousHealth, wasOn, wasAutoOff, "")
        }
        store.setProviderHealth(t.repoId, name, if (healthy) "ok" else "fail")
        // (v1.0.17 P15-01) Feed the Part H record. Skipped / transport-
        // failed probes return earlier and record nothing (no verdict).
        recordHealth(t.repoId, name, JSONObject()
            .put("load", loadOk ?: JSONObject.NULL)
            .put("dataValidation", healthy)
            .put("lastError", if (healthy) JSONObject.NULL else (probeError ?: "no_content"))
            .put("summary", if (healthy) "ok" else "fail"))
        var change = ""
        // (v0.2.9) Fix F: AUTO-OFF IS REMOVED. Upstream has no auto-off at
        // all, and this probe turned a provider OFF whenever
        // firstContentItem() returned nothing — without ever consulting
        // Load. An unhealthy probe now only stamps health="fail"; the
        // provider stays ON, and the user turns it off if they want. The
        // recovery branch is KEPT: a provider auto-offed by v0.2.8 turns
        // back ON the next time it probes healthy (self-heal).
        if (healthy && wasAutoOff) {
            store.setProviderOn(t.repoId, name, true)
            store.setProviderAutoOff(t.repoId, name, false)
            change = "on"
        }
        return probeJson(
            t.repoId, name,
            if (healthy) "ok" else "fail",
            store.isProviderOn(t.repoId, name),
            store.isProviderAutoOff(t.repoId, name),
            change,
        )
    }

    private fun probeJson(
        repoId: String,
        providerName: String,
        health: String?,
        on: Boolean,
        autoOff: Boolean,
        change: String,
    ): JSONObject = JSONObject()
        .put("repoId", repoId)
        .put("providerName", providerName)
        .put("health", health ?: JSONObject.NULL)
        .put("on", on)
        .put("autoOff", autoOff)
        .put("change", change)

    // ---- E9 / E10 / E11 ----

    /** (v2.1.29) Preferred Media: known type not selected = filtered;
     * unknown type always passes. NSFW follows the same rule. */
    private fun mediaAllowed(item: SearchResponse): Boolean {
        val selected = try {
            store.getSettingStringList("media", emptyList())
        } catch (e: Exception) {
            emptyList()
        }
        if (selected.isEmpty()) return true
        val typeName = item.type?.name ?: return true
        return typeName in selected
    }

    /** (v2.9.2 diagnostic only) Honest feed-failure class for
     * logs: enum (+ HTTP status when the exception itself
     * carries one), never a guessed cause and never a URL,
     * host, token or message. Empty Success stays
     * empty_success — it is NOT labelled Cloudflare/blocked
     * without evidence. Behaviour and UI are unchanged. */
    private fun feedFailureClass(e: Throwable?): String {
        if (e == null) return "resource_failure"
        var cur: Throwable? = e
        var depth = 0
        while (cur != null && depth < 6) {
            val name = cur.javaClass.name.lowercase()
            val msg = (cur.message ?: "").lowercase()
            val http = Regex("""\b(401|403|404|410|429|500|502|503|504)\b""")
                .find(msg)?.groupValues?.get(1)
            when {
                "unknownhost" in name || "no address associated" in msg ->
                    return "dns"
                "ssl" in name || "certificate" in msg -> return "tls"
                "sockettimeout" in name || "timeout" in name ||
                    "timed out" in msg -> return "timeout"
                http != null -> return "http_$http"
                "connectexception" in name || "connection refused" in msg ||
                    "failed to connect" in msg -> return "connect"
                "socketexception" in name || "connection reset" in msg ||
                    "broken pipe" in msg -> return "socket"
                "jsonexception" in name || "parse" in name -> return "parse"
            }
            cur = cur.cause
            depth++
        }
        return "unknown"
    }

    private suspend fun homeFeed(repoId: String?, providerName: String, page: Int): JSONObject {
        // (v1.0.14 P5 F4) Feed-lifecycle logging: start + EVERY return
        // path with elapsed ms + counts, so a slow/empty feed is visible
        // in the log without guessing which provider stalled.
        val hfT0 = System.currentTimeMillis()
        fun hfMs() = System.currentTimeMillis() - hfT0
        EngineLogger.log("bridge", "homeFeed start provider=$providerName repo=${repoId ?: "-"} page=$page")
        // (repo-fix-2 §4) Repo-scoped: resolveApi with a repoId refuses
        // to fall back to another repo's same-named provider, so a
        // miss here is provider_not_found, never a wrong repo's feed.
        // (v2.1.25 Fix 7) Same on-demand load as the global search
        // (Fix 6b): a feed that arrives before the boot plugin load
        // finished must load the provider's stored .cs3 and try again
        // instead of failing the feed. (v2.1.27 Fix 1) The rescue lives
        // in resolveApiWithLoad now (it also covers a tab stored under
        // a plugin name); Home sends repoId, without which the rescue
        // was dead for every Home feed.
        val api = resolveApiWithLoad(repoId, providerName)
            ?: run {
                EngineLogger.log("bridge", "homeFeed provider_not_found provider=$providerName repo=${repoId ?: "-"} ms=${hfMs()} " + providerNotFoundDiag(repoId, providerName))
                return err("provider_not_found", "Provider not found")
            }
        val feed = try {
            APIRepository(api).getMainPage(page.coerceAtLeast(1))
        } catch (e: CancellationException) {
            // (v0.2.11) A P7: a timeout is a timeout, never a network
            // error — rethrow like providerTest/firstContentItem do.
            // (v2.6.1) Terminal line: a cancelled feed used to leave
            // only its start line, so a UI-cap kill was invisible.
            EngineLogger.log("bridge", "homeFeed cancelled provider=$providerName ms=${hfMs()} page=$page")
            throw e
        } catch (e: Exception) {
            EngineLogger.log("bridge", "homeFeed network_error provider=$providerName ms=${hfMs()} class=${feedFailureClass(e)} ${e.javaClass.simpleName}: ${redactUrlForLog(e.message)}")
            return err("network_error", "Could not load the home feed")
        }
        val sections = (feed as? Resource.Success<List<HomePageResponse?>>)?.value
            ?: run {
                EngineLogger.log("bridge", "homeFeed network_error provider=$providerName ms=${hfMs()} class=resource_failure (not Success)")
                return err("network_error", "Could not load the home feed")
            }
        val arr = JSONArray()
        var hasNext = false
        var totalItems = 0
        // (v1.0.23 D) Title diagnostic counters (see loop below).
        var titledItems = 0
        var firstTitleLen = -1
        for ((respIndex, resp) in sections.withIndex()) {
            if (resp == null) continue
            // (v2.11.4 F10) Section-count cap: a provider
            // returning unbounded sections cannot blow up the
            // feed JSON/Compose. 100 is far above real feeds.
            if (arr.length() >= 100) break
            hasNext = hasNext || resp.hasNext
            for (list in resp.items) {
                if (arr.length() >= 100) break
                val items = JSONArray()
                // (v2.1.29 E-58) Cap items per section.
                for (item in list.list.asSequence().filter { mediaAllowed(it) }.take(500)) {
                    if (firstTitleLen < 0) firstTitleLen = item.name.length
                    if (item.name.isNotBlank()) titledItems++
                    items.put(searchItemJson(item, api.mainUrl))
                    totalItems++
                }
                arr.put(
                    JSONObject().put("name", list.name).put("items", items)
                        // (v2.1.34) Raw mainPage index + per-section
                        // hasNext: UI paging must address the exact
                        // section (name-index guessing paged the wrong
                        // category) and know if more pages exist.
                        .put("sectionIndex", if (respIndex in api.mainPage.indices) respIndex else -1)
                        .put("hasNext", resp.hasNext),
                )
            }
        }
        // (v1.0.2) Empty success is a failure (upstream HomeViewModel:
        // "No homepage responses") — an ok feed with zero items must
        // surface as no_content, never render blank. This is the common
        // funnel for every provider: a Cloudflare challenge page parses
        // to zero selectors, so the provider still returns Success with
        // empty lists, and the old code rendered nothing with no error.
        if (totalItems == 0 && page <= 1) {
            EngineLogger.log("bridge", "homeFeed no_content provider=$providerName ms=${hfMs()} class=empty_success sections=${arr.length()}")
            return err("no_content", "No homepage responses")
        }
        // (v2.1.29 E-60) Empty page>1 = end of feed, ok with hasNext=false.
        val effectiveHasNext = if (totalItems == 0) false else hasNext
        EngineLogger.log("bridge", "homeFeed ok provider=$providerName ms=${hfMs()} sections=${arr.length()} items=$totalItems titled=$titledItems firstTitleLen=$firstTitleLen hasNext=$hasNext")
        // (v1.0.20 P21-B4) Home settle = memory sample point; fetchMs is
        // returned so JS can log fetch + render separately (N1).
        logMemSample("home")
        return ok(
            JSONObject()
                .put("provider", JSONObject().put("name", api.name).put("mainUrl", api.mainUrl).put("lang", api.lang))
                .put("sections", arr)
                .put("hasNext", effectiveHasNext)
                .put("fetchMs", hfMs())
        )
    }

    // (v1.0.14 P7 F5) Per-section feed (option (b)): fetch exactly ONE
    // section via APIRepository.getMainPage(page, nameIndex). Same
    // response shape as homeFeed (provider, sections with ONE entry,
    // hasNext) plus sectionIndex + sectionCount so JS can place the
    // rail and know when the feed is complete. Same error contract and
    // same F4 start/end logging per section. An out-of-range index is
    // invalid_input — getMainPage would otherwise silently fall back to
    // fetching ALL sections (AR:154-165), which must never happen here.
    private suspend fun homeFeedSection(repoId: String?, providerName: String, page: Int, sectionIndex: Int): JSONObject {
        val hfT0 = System.currentTimeMillis()
        fun hfMs() = System.currentTimeMillis() - hfT0
        EngineLogger.log("bridge", "homeFeedSection start provider=$providerName repo=${repoId ?: "-"} page=$page sectionIndex=$sectionIndex")
        // (repo-fix-2 §4) Repo-scoped, like homeFeed.
        // (v2.1.25 Fix 7) On-demand load first — see homeFeed.
        // (v2.1.27 Fix 1) Via resolveApiWithLoad (same rescue +
        // plugin-name fallback as homeFeed).
        val api = resolveApiWithLoad(repoId, providerName)
            ?: run {
                EngineLogger.log("bridge", "homeFeedSection provider_not_found provider=$providerName repo=${repoId ?: "-"} ms=${hfMs()} sectionIndex=$sectionIndex " + providerNotFoundDiag(repoId, providerName))
                return err("provider_not_found", "Provider not found")
            }
        if (sectionIndex !in api.mainPage.indices) {
            EngineLogger.log("bridge", "homeFeedSection invalid_input provider=$providerName ms=${hfMs()} sectionIndex=$sectionIndex sectionCount=${api.mainPage.size}")
            return err("invalid_input", "No such section")
        }
        val sectionCount = api.mainPage.size
        val feed = try {
            APIRepository(api).getMainPage(page.coerceAtLeast(1), sectionIndex)
        } catch (e: TimeoutCancellationException) {
            // (v2.6.2 MLSBD/CineFreak) This section's own
            // getMainPage budget expired: a terminal SECTION
            // failure (UI marks it missing, retry/background
            // merge), not a cancellation that kills every other
            // section with it. Only when the OUTER dispatch
            // budget / caller cancelled (context inactive) does
            // the cancellation propagate.
            if (!currentCoroutineContext().isActive) throw e
            EngineLogger.log("bridge", "homeFeedSection timeout provider=$providerName ms=${hfMs()} class=timeout sectionIndex=$sectionIndex")
            return err("timeout", "Section timed out")
        } catch (e: CancellationException) {
            // (v2.6.1) Terminal cancellation line per section: the
            // owner log showed section starts with no ok/error
            // line when the whole-feed UI cap killed them.
            EngineLogger.log("bridge", "homeFeedSection cancelled provider=$providerName ms=${hfMs()} sectionIndex=$sectionIndex")
            throw e
        } catch (e: Exception) {
            EngineLogger.log("bridge", "homeFeedSection network_error provider=$providerName ms=${hfMs()} class=${feedFailureClass(e)} sectionIndex=$sectionIndex ${e.javaClass.simpleName}: ${redactUrlForLog(e.message)}")
            return err("network_error", "Could not load the home feed")
        }
        val sections = (feed as? Resource.Success<List<HomePageResponse?>>)?.value
            ?: run {
                EngineLogger.log("bridge", "homeFeedSection network_error provider=$providerName ms=${hfMs()} class=resource_failure sectionIndex=$sectionIndex (not Success)")
                return err("network_error", "Could not load the home feed")
            }
        val arr = JSONArray()
        var hasNext = false
        var totalItems = 0
        // (v1.0.23 D) Title diagnostic counters (see loop below).
        var titledItems = 0
        var firstTitleLen = -1
        for ((respIndex, resp) in sections.withIndex()) {
            if (resp == null) continue
            // (v2.11.4 F10) Section-count cap: a provider
            // returning unbounded sections cannot blow up the
            // feed JSON/Compose. 100 is far above real feeds.
            if (arr.length() >= 100) break
            hasNext = hasNext || resp.hasNext
            for (list in resp.items) {
                if (arr.length() >= 100) break
                val items = JSONArray()
                // (v2.1.29 E-58) Cap items per section.
                for (item in list.list.asSequence().filter { mediaAllowed(it) }.take(500)) {
                    if (firstTitleLen < 0) firstTitleLen = item.name.length
                    if (item.name.isNotBlank()) titledItems++
                    items.put(searchItemJson(item, api.mainUrl))
                    totalItems++
                }
                arr.put(
                    JSONObject().put("name", list.name).put("items", items)
                        // (v2.1.34) Raw mainPage index + per-section
                        // hasNext: UI paging must address the exact
                        // section (name-index guessing paged the wrong
                        // category) and know if more pages exist.
                        .put("sectionIndex", sectionIndex)
                        .put("hasNext", resp.hasNext),
                )
            }
        }
        if (totalItems == 0 && page <= 1) {
            EngineLogger.log("bridge", "homeFeedSection no_content provider=$providerName ms=${hfMs()} class=empty_success sectionIndex=$sectionIndex sections=${arr.length()}")
            return err("no_content", "No homepage responses")
        }
        val effectiveHasNext = if (totalItems == 0) false else hasNext
        EngineLogger.log("bridge", "homeFeedSection ok provider=$providerName ms=${hfMs()} sectionIndex=$sectionIndex sections=${arr.length()} items=$totalItems titled=$titledItems firstTitleLen=$firstTitleLen hasNext=$hasNext")
        return ok(
            JSONObject()
                .put("provider", JSONObject().put("name", api.name).put("mainUrl", api.mainUrl).put("lang", api.lang))
                .put("sections", arr)
                .put("hasNext", effectiveHasNext)
                .put("sectionIndex", sectionIndex)
                .put("sectionCount", sectionCount)
        )
    }

    // (v1.0.14 P7 F5) Section list: the canonical section order + the
    // sequential flag, so JS can create placeholder rails in the right
    // order and honour a sequential provider's contract BEFORE firing
    // any per-section call. sectionCount <= 1 means "use the whole-feed
    // path" (Disney rule) — JS never routes a single-section provider
    // through homeFeedSection.
    private suspend fun homeFeedSections(repoId: String?, providerName: String): JSONObject {
        // (repo-fix-2 §4) Repo-scoped, like homeFeed.
        // (v2.1.25 Fix 7) On-demand load first — see homeFeed (this
        // became suspend for it; its only caller is the suspend
        // call() dispatch). (v2.1.27 Fix 1) Via resolveApiWithLoad.
        val api = resolveApiWithLoad(repoId, providerName)
            ?: return err("provider_not_found", "Provider not found")
        val arr = JSONArray()
        api.mainPage.forEachIndexed { index, data ->
            arr.put(JSONObject().put("index", index).put("name", data.name).put("data", data.data))
        }
        return JSONObject()
            .put("sections", arr)
            .put("sectionCount", api.mainPage.size)
            .put("sequential", api.sequentialMainPage)
            .put("sequentialDelayMs", api.sequentialMainPageDelay)
    }

    private suspend fun search(query: String, providerName: String?, page: Int, repoId: String? = null): JSONObject {
        if (query.isBlank()) return err("invalid_input", "Enter a search term")
        // (v1.0.20 P21-B2) Fan-out timing: total + per-provider ms.
        val searchT0 = System.currentTimeMillis()
        fun searchMs() = System.currentTimeMillis() - searchT0
        if (providerName != null) {
            // (audit P1 #15) Repo-scoped when the caller sends repoId;
            // null keeps the global fallback for old callers.
            // (v2.1.27 Fix 1/4) Same on-demand load + plugin-name
            // fallback as the feed legs (resolveApiWithLoad): the old
            // bare resolveApi had no rescue at all, so a provider whose
            // plugin failed at boot could never be single-searched.
            // (v2.1.44 profile isolation) A repo hidden in the
            // active profile is not searchable here, even from a
            // stale tab/selection.
            if (repoId != null && repoId in store.hiddenRepoIds()) {
                return err("provider_not_found", "Provider not found")
            }
            // (v2.2.0) Single search only for a provider ON in the
            // active profile (stale selection of another profile).
            if (repoId != null && !store.isProviderOn(repoId, providerName) &&
                store.providerOnPairs().none { it.first == repoId && it.second == providerName }
            ) {
                return err("provider_not_found", "Provider not found")
            }
            if (repoId == null &&
                store.isSuppressedApiName(providerName)
            ) {
                return err("provider_not_found", "Provider not found")
            }
            val api = resolveApiWithLoad(repoId, providerName)
                ?: return err("provider_not_found", "Provider not found")
            val res = try {
                // (v1.0.28 D-F7) Cap the single-provider search at
                // min(provider timeout, 150 s) = the JS wait, so the
                // native job cannot run up to 480 s after JS gave up.
                withTimeout(minOf(APIRepository.getTimeout(api.searchTimeoutMs), 150_000)) {
                    APIRepository(api).search(query, page.coerceAtLeast(1))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EngineLogger.log("bridge", "search threw ${e.javaClass.simpleName}: ${redactUrlForLog(e.message)}")
                return err("network_error", "Search failed")
            }
            val list = (res as? Resource.Success<SearchResponseList>)?.value
                ?: return err("network_error", "Search failed")
            val arr = JSONArray()
            var titledItems = 0
            var firstTitleLen = -1
            for (item in list.items.asSequence().filter { mediaAllowed(it) }.take(500)) {
                if (firstTitleLen < 0) firstTitleLen = item.name.length
                if (item.name.isNotBlank()) titledItems++
                arr.put(searchItemJson(item, api.mainUrl))
            }
            // (v2.1.29 E-44) No search query in logs.
            EngineLogger.logPerf("perf", "search ok ms=${searchMs()} providers=1/1 timedOut=0 items=${arr.length()} titled=$titledItems firstTitleLen=$firstTitleLen")
            return ok(enrichProviderIcons(
                JSONObject()
                    .put("results", arr)
                    .put("hasNext", list.hasNext)
                    .put("partial", false)
                    .put("searchMs", searchMs())
            ))
        }
        // All-provider fan-out over ON providers only, capped concurrency 8,
        // 120 s overall (v0.2.11 C-10: the 15 s cap killed every provider on
        // a slow network before any of them could answer; v2.1.27 Fix 4:
        // the 60 s cap still starved the later providers when MANY are ON).
        // Targets are (repoId, name) pairs — same-named providers in
        // different repos no longer collapse onto the first match.
        val ordered = onProviderPairsOrdered()
        val results = JSONArray()
        val perProvider = JSONArray()
        // (v0.2.1-n) Per-provider resolution failures are surfaced, not
        // silently swallowed as partial=true with zero results.
        val failures = JSONArray()
        var partial = false
        var hasNext = false
        // (v1.0.17 P14-01/P14-02) No more sequential chunks: every provider
        // is one async job under a Semaphore(8) permit, so one slow
        // provider cannot starve later providers, and results are
        // collected per provider from the finished jobs — a timeout keeps
        // what was already fetched instead of discarding the whole
        // in-flight chunk (the V1.0.14 not_attempted fix covered only
        // later chunks). (v2.1.27 Fix 4) The overall cap is 120 s now
        // (was 60 s): with MANY providers ON, 60 s starved the later
        // ones before they ever got a permit.
        // (v2.1.26 Fix 6) One provider's fan-out attempt, shared by the
        // first pass and the retry pass below: resolve (with the v2.1.25
        // Fix 6b on-demand .cs3 load), then search under a per-provider
        // cap. (v2.1.27 Fix 4) The old flat 30 s cap is the proven
        // asymmetry behind "single search works, all search doesn't":
        // a provider answering in 30–120 s works in single search
        // (cap min(provider timeout, 150 s)) but was timed_out here,
        // and the 60 s overall budget shared by ALL ON providers at
        // 8-way concurrency starved the later ones. The cap is now the
        // SAME as single search — min(provider timeout, 150 s) — so a
        // slow provider gets the same patience in both legs; the
        // overall budget below (not this cap) bounds total wall time,
        // and a provider that still hangs frees its permit when the
        // overall budget kills the pass. The result key is "repoId|name":
        // the old bare-name key collapsed same-named providers from
        // different repos onto one map entry, so the later-finishing
        // job's outcome was applied to both pairs — a successful
        // provider's results could be lost entirely, or duplicated. A
        // cancellation from the enclosing overall budget still
        // propagates (never laundered into "error", matching the
        // single-provider leg).
        suspend fun searchOne(
            repoId: String,
            name: String,
            sem: Semaphore,
            started: MutableSet<String>,
        ): Triple<String, Pair<SearchResponseList, String>?, String?> {
            val key = "$repoId|$name"
            return sem.withPermit {
                started.add(key)
                // (v1.0.20 P21-B2) Per-provider fan-out ms.
                val provT0 = System.currentTimeMillis()
                fun provMs() = System.currentTimeMillis() - provT0
                // (v2.1.25 Fix 6b) resolveApi only sees LOADED plugins:
                // a search that arrives before the boot plugin load
                // finished (or after one plugin failed at boot) used to
                // report the provider "unresolved" and contribute
                // nothing. Load its stored .cs3 on demand first (disk
                // only, bounded 30 s), then re-resolve — in parallel
                // with the other providers under the Semaphore(8).
                // (v2.1.27 Fix 1/4) Via resolveApiWithLoad (same rescue
                // + plugin-name fallback as the feed legs).
                val api = resolveApiWithLoad(repoId, name)
                    ?: run {
                        EngineLogger.logPerf("perf", "search provider=$name ms=${provMs()} items=unresolved")
                        return@withPermit Triple(key, null, "unresolved")
                    }
                val res = try {
                    withTimeoutOrNull(minOf(APIRepository.getTimeout(api.searchTimeoutMs), 150_000)) {
                        APIRepository(api).search(query, page.coerceAtLeast(1))
                    } ?: run {
                        EngineLogger.logPerf("perf", "search provider=$name ms=${provMs()} items=timed_out")
                        return@withPermit Triple(key, null, "timed_out")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    EngineLogger.logPerf("perf", "search provider=$name ms=${provMs()} items=error")
                    return@withPermit Triple(key, null, "error")
                }
                val list = (res as? Resource.Success<SearchResponseList>)?.value
                    ?: run {
                        EngineLogger.logPerf("perf", "search provider=$name ms=${provMs()} items=error")
                        return@withPermit Triple(key, null, "error")
                    }
                EngineLogger.logPerf("perf", "search provider=$name ms=${provMs()} items=${list.items.size}")
                // (v2.1.75) Carry mainUrl: the fan-out collect
                // used to call searchItemJson(item) with NO base,
                // so every relative poster URL was dropped to
                // null and bottom-Search cards painted grey.
                Triple(key, list to api.mainUrl, null)
            }
        }
        val started = Collections.synchronizedSet(mutableSetOf<String>())
        // Outcomes by "repoId|name" (see searchOne: never bare name).
        val byKey = mutableMapOf<String, Triple<String, Pair<SearchResponseList, String>?, String?>>()
        fun collectOutcomes(deferreds: List<Deferred<Triple<String, Pair<SearchResponseList, String>?, String?>>>) {
            for (d in deferreds) {
                if (!d.isCompleted) continue
                try {
                    val t = d.getCompleted()
                    byKey[t.first] = t
                } catch (e: Exception) { /* cancelled job: handled below via started */ }
            }
        }
        var deferreds: List<Deferred<Triple<String, Pair<SearchResponseList, String>?, String?>>> = emptyList()
        try {
            withTimeout(120_000) {
                coroutineScope {
                    val sem = Semaphore(8)
                    val jobs = ordered.map { (repoId, name) ->
                        async<Triple<String, Pair<SearchResponseList, String>?, String?>> { searchOne(repoId, name, sem, started) }
                    }
                    deferreds = jobs
                    jobs.awaitAll()
                }
            }
        } catch (e: TimeoutCancellationException) {
            partial = true
            EngineLogger.log("bridge", "search fan-out timed out")
        }
        collectOutcomes(deferreds)
        // (v2.1.26 Fix 6) ONE retry pass for providers that failed
        // transiently (error / timed_out / not_attempted) — a slow
        // network must not silently shrink the result set. (v2.1.27
        // Fix 4) Unresolved providers ARE retried now: the v2.1.26
        // "would just repeat the same disk/manifest work" rationale
        // is wrong when the first attempt raced the boot plugin load —
        // the per-file lock / load job that made the first attempt
        // fail has settled by the retry, so the same attempt can
        // succeed. Bounded at 60 s overall (was 30 s); a retry that
        // still fails keeps its honest reason below.
        val retryKeys = ordered.filter { (repoId, name) ->
            val key = "$repoId|$name"
            val done = byKey[key]
            // A present entry with a null reason is a SUCCESS — it must
            // never fall through to the timed_out/not_attempted default
            // (the Elvis on `?.third` would misread it as missing).
            val reason = if (done != null) done.third
                else if (started.contains(key)) "timed_out" else "not_attempted"
            reason == "error" || reason == "timed_out" || reason == "not_attempted" || reason == "unresolved"
        }
        // (engineering audit) When results are already in hand, do
        // not re-hit providers that just consumed the full first
        // pass (timed_out) and cap the retry wait: finished results
        // must not be held hostage by hanging providers.
        val hasResults = byKey.values.any { it.second != null }
        val effectiveRetryKeys = if (hasResults) {
            retryKeys.filter { (repoId, name) ->
                val done = byKey["$repoId|$name"]
                done != null && done.third != "timed_out"
            }
        } else retryKeys
        // (v2.1.29 E-25) Overall budget: first pass + retry fit ~145 s.
        val retryBudgetMs = (145_000L - searchMs()).coerceIn(0L, if (hasResults) 20_000L else 60_000L)
        if (effectiveRetryKeys.isNotEmpty() && retryBudgetMs > 5_000) {
            EngineLogger.log("bridge", "search fan-out retrying ${effectiveRetryKeys.size} providers")
            var retryDeferreds: List<Deferred<Triple<String, Pair<SearchResponseList, String>?, String?>>> = emptyList()
            try {
                withTimeout(retryBudgetMs) {
                    coroutineScope {
                        val sem = Semaphore(8)
                        val jobs = effectiveRetryKeys.map { (repoId, name) ->
                            async<Triple<String, Pair<SearchResponseList, String>?, String?>> { searchOne(repoId, name, sem, started) }
                        }
                        retryDeferreds = jobs
                        jobs.awaitAll()
                    }
                }
            } catch (e: TimeoutCancellationException) {
                partial = true
                EngineLogger.log("bridge", "search fan-out retry timed out")
            }
            collectOutcomes(retryDeferreds)
        }
        // Collect per provider from finished jobs; unfinished jobs are
        // timed_out (started, in flight) or not_attempted (never started).
        // Every ordered provider lands in perProvider or failures — none
        // vanishes. (v2.1.26 Fix 6) partial is recomputed from the FINAL
        // outcomes (after the retry pass), never carried over from an
        // earlier timeout that the retry then repaired. Lookups are by
        // "repoId|name": same-named providers in different repos are
        // separate entries.
        partial = false
        for ((repoId, name) in ordered) {
            val done = byKey["$repoId|$name"]
            if (done != null) {
                val (_, listAndMain, reason) = done
                val list = listAndMain?.first
                if (list == null) {
                    partial = true
                    failures.put(JSONObject().put("provider", name).put("reason", reason ?: "error"))
                } else {
                    hasNext = hasNext || list.hasNext
                    perProvider.put(JSONObject().put("provider", name).put("count", list.items.size))
                    for (item in list.items.asSequence().filter { mediaAllowed(it) }.take(500)) results.put(searchItemJson(item, listAndMain?.second))
                }
            } else if (started.contains("$repoId|$name")) {
                partial = true
                failures.put(JSONObject().put("provider", name).put("reason", "timed_out"))
            } else {
                partial = true
                failures.put(JSONObject().put("provider", name).put("reason", "not_attempted"))
            }
        }
        // (v1.0.23 D) Title diagnostic for fan-out search: count
        // non-blank titles in the assembled results (presence and
        // lengths only, never the title text).
        var titledSearch = 0
        var firstSearchTitleLen = -1
        for (i in 0 until results.length()) {
            val rt = results.optJSONObject(i)?.str("title", "") ?: ""
            if (firstSearchTitleLen < 0) firstSearchTitleLen = rt.length
            if (rt.isNotBlank()) titledSearch++
        }
        // (v1.0.20 P21-B2) Fan-out totals: settled providers, timed-out
        // count, item count — the numbers the on-phone report needs.
        var timedOut = 0
        for (i in 0 until failures.length()) {
            if (failures.optJSONObject(i)?.str("reason") == "timed_out") timedOut++
        }
        EngineLogger.logPerf(
            "perf",
            "search ok ms=${searchMs()} providers=${perProvider.length()}/${ordered.size} timedOut=$timedOut items=${results.length()} titled=$titledSearch firstTitleLen=$firstSearchTitleLen",
        )
        return ok(enrichProviderIcons(
            JSONObject()
                .put("results", results)
                .put("hasNext", hasNext)
                .put("perProvider", perProvider)
                .put("failures", failures)
                .put("partial", partial)
                .put("searchMs", searchMs())
        ))
    }

    // (v2.5.4, step 2) CloudStream video-skip engine wiring.
    // Details caches each title's sync ids (MAL/IMDb/TMDB) +
    // real TvType; at play time the player asks for stamps and
    // the vendored SkipAPI (AniSkip -> TheIntroDB -> IntroDb,
    // upstream order) answers. No ids / no stamps = empty list,
    // so the existing Skip Intro button simply never appears —
    // real markers only, never faked. A play that skipped
    // Details (Continue Watching) fresh-loads once, bounded,
    // to recover the ids.
    private data class SkipIdEntry(val ids: SkipIds, val type: TvType)
    private val skipIdCache = ConcurrentHashMap<String, SkipIdEntry>()

    private fun rememberSkipIds(providerName: String, url: String, resp: LoadResponse) {
        if (url.isBlank()) return
        val ids = SkipIds(
            malId = runCatching { resp.getMalId() }.getOrNull()?.takeIf { it.isNotBlank() },
            imdbId = runCatching { resp.getImdbId() }.getOrNull()?.takeIf { it.isNotBlank() },
            tmdbId = runCatching { resp.getTMDbId() }.getOrNull()?.takeIf { it.isNotBlank() },
        )
        // (v2.11.4 F10) Bounded: evict wholesale at 256 entries
        // (same pattern as subtitleCache) — ids re-derive on
        // the next Details/play, never a correctness loss.
        if (skipIdCache.size >= 256) skipIdCache.clear()
        skipIdCache["$providerName|$url"] = SkipIdEntry(ids, resp.type)
    }

    private suspend fun skipStamps(params: JSONObject): JSONObject {
        val providerName = params.str("providerName", "")
        val url = params.str("url", "")
        val season = if (params.has("season") && !params.isNull("season")) params.optInt("season") else null
        val episode = if (params.has("episode") && !params.isNull("episode")) params.optInt("episode") else null
        val durationMs = params.optLong("durationMs", 0L)
        val hasNext = params.optBoolean("hasNextEpisode", false)
        var entry = skipIdCache["$providerName|$url"]
        if (entry == null && url.isNotBlank() && providerName.isNotBlank()) {
            val api = resolveApiWithLoad(
                params.str("repoId", "").takeIf { it.isNotBlank() }, providerName,
            )
            if (api != null) {
                val loaded = try {
                    withTimeout(minOf(APIRepository.getTimeout(api.loadTimeoutMs), 30_000)) {
                        APIRepository(api).load(url)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                (loaded as? Resource.Success<LoadResponse>)?.value?.let { resp ->
                    rememberSkipIds(providerName, url, resp)
                    entry = skipIdCache["$providerName|$url"]
                }
            }
        }
        val e = entry
        if (e == null || e.ids.isEmpty || durationMs <= 0L) {
            return ok(JSONObject().put("stamps", JSONArray()))
        }
        val stamps = SkipAPI.videoStamps(
            cacheKey = "$providerName|$url|${season ?: -1}|${episode ?: -1}",
            ids = e.ids,
            type = e.type,
            season = season,
            episode = episode,
            episodeDurationMs = durationMs,
            hasNextEpisode = hasNext,
        )
        val arr = JSONArray()
        for (stamp in stamps) {
            if (stamp.timestamp.endMs <= stamp.timestamp.startMs) continue
            arr.put(
                JSONObject()
                    .put("startMs", stamp.timestamp.startMs)
                    .put("endMs", stamp.timestamp.endMs)
                    .put("type", stamp.timestamp.type.name)
                    .put("source", stamp.source)
                    .put("skipToNextEpisode", stamp.skipToNextEpisode),
            )
        }
        EngineLogger.log("player", "skipStamps provider=$providerName type=${e.type} stamps=${arr.length()}")
        return ok(JSONObject().put("stamps", arr))
    }

    private suspend fun details(url: String, providerName: String, repoId: String? = null): JSONObject {
        if (url.isBlank()) return err("invalid_input", "Missing details link")
        // (audit P1 #15) Repo-scoped when the caller sends repoId;
        // null keeps the global fallback for old callers.
        // (v2.1.29 E-24) On-demand load rescue like feed/search.
        val api = resolveApiWithLoad(repoId, providerName)
            ?: return err("provider_not_found", "Provider not found")
        // (v1.0.14 P4 rank 8) Native 25 s timeout: without it a hung
        // load() holds the bridge until the JS 30 s timer fires, and the
        // native job then finishes into a deleted pending entry.
        // CancellationException is rethrown so MainActivity's cancel path
        // still replies (the M.call timeout reply path).
        val _detailsT0 = System.currentTimeMillis()
        val loaded = try {
            withTimeout(APIRepository.getTimeoutCapped(api.loadTimeoutMs, APIRepository.loadCapFor(api))) { APIRepository(api).load(url) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("bridge", "details threw ${e.javaClass.simpleName}: ${redactUrlForLog(e.message)}")
            return err("network_error", "Could not load details")
        }
        val resp = (loaded as? Resource.Success<LoadResponse>)?.value
            ?: return err("network_error", "Could not load details")
        // (v1.0.23 D) Title diagnostic: does the provider's load()
        // supply a real name (TRACE-1.0.23-TITLE §5.4)? Presence and
        // length only — never the title text, never a URL.
        EngineLogger.log("bridge", "details titleProbe provider=$providerName titlePresent=${resp.name.isNotBlank()} titleLen=${resp.name.length} elapsedMs=${System.currentTimeMillis() - _detailsT0}")
        // (v2.5.4, step 2) Cache the sync ids + real type for
        // the skip-stamp lookup at play time (the play bridge
        // carries only url/provider/season/episode).
        rememberSkipIds(providerName, url, resp)
        return ok(detailsJson(resp, api.mainUrl))
    }

    // ---- E26 / E27 (settingsGet is inline in call(); settingsSet here) ----


    /** Restored/reset DNS + GitHub Proxy must become LIVE at
     * once (flags, poster DNS, secure+insecure clients), not
     * only after restart/manual toggle. */
    private fun resyncNetworkFlags() {
        try {
            EngineApp.syncFlagsFromStore()
            PosterLoader.setDnsMode(EngineApp.dnsMode)
            app.initClient(activity)
            com.lagradost.cloudstream3.insecureApp.initClient(activity, ignoreSSL = true)
        } catch (t: Throwable) {
            EngineLogger.log("bridge", "network flag resync failed: ${t.javaClass.simpleName}")
        }
    }

    private fun settingsSet(params: JSONObject): JSONObject {
        val key = params.str("key", "")
        if (!params.has("value")) {
            return err("invalid_input", "Missing value")
        }
        // (v2.7.5 Providers lock, v2.8.0 sync desired-state) The
        // lock + provider-configuration keys are written only
        // from the account sync snapshot (backupImport, cloud
        // source), never by the user. Provider reorder is
        // provider management too — refused while locked.
        if (key == "providersLocked" || key == "providersLockedAt" ||
            key == "providerConfigKeys" || key == "providerConfigRepos" ||
            key == "providerConfigAt" ||
            (key == "providerOrder" && store.providersLocked())
        ) {
            return err("providers_locked", "Providers are locked for this account")
        }
        val value = params.opt("value")
        val changed = !store.isSettingValueCurrent(key, value)
        return when (val code = store.setSetting(key, value)) {
            null -> {
                // (v2.1.30 provider reorder) An explicit reorder
                // (Select Provider drag, Providers ↑↓ — both write
                // through this arm) stamps its decision time, so the
                // account snapshot can tell a newer arrangement from
                // a stale one on pull. backupImport writes via
                // store.setSetting directly and never restamps.
                // Only a REAL reorder restamps: re-writing the same
                // order bumped providerOrderAt and dirtied sync.
                if (changed && key == "providerOrder") {
                    store.setSetting("providerOrderAt", System.currentTimeMillis())
                }
                if (changed && (key == "jsdelivrProxy" || key == "dns")) {
                    EngineApp.syncFlagsFromStore()
                    PosterLoader.setDnsMode(EngineApp.dnsMode)
                    // (v1.0.19 BUG 1) The DNS mode is baked into baseClient
                    // at build time (RequestsHelper.buildDefaultClient reads
                    // EngineApp.dnsMode once), so a mid-session DNS change
                    // had no network effect until restart. Rebuild the
                    // client here so the new DNS applies at once. The
                    // jsDelivr flag is live-read, but the same rebuild
                    // keeps both paths consistent. A rebuild failure must
                    // never fail the settings write itself.
                    try {
                        app.initClient(activity)
                        com.lagradost.cloudstream3.insecureApp.initClient(activity, ignoreSSL = true)
                    } catch (t: Throwable) {
                        EngineLogger.log("bridge", "HTTP client rebuild failed after $key change: ${t.javaClass.simpleName}")
                    }
                }
                // (v1.0.18 P17-20) A backupFreq/backupFolder change takes
                // effect at once — the next auto-backup uses the new
                // cadence/folder instead of waiting for a restart.
                if (changed && (key == "backupFreq" || key == "backupFolder")) {
                    ZaynBackupScheduler.schedule(activity, store)
                }
                // (plugin-auto round) Switching automatic plugin
                // updates ON makes the app eligible at once
                // (delayed/idle inside the scheduler, silent).
                if (key == "plugAutoUpd" && value == true) {
                    scheduleAutoPluginUpdate("setting-on", force = true)
                }
                ok(JSONObject().put("key", key).put("value", value))
            }
            "unknown_setting" -> err("unknown_setting", "Unknown setting: $key")
            "invalid_value" -> err("invalid_value", "Invalid value for $key")
            // (v2.1.29 E-60) Honest write-failure code passthrough.
            "write_failed" -> err("write_failed", "Could not save $key — storage write failed")
            else -> err(code, "Could not save $key")
        }
    }

    // ---- E28 ----

    // ---- (plugin-auto round) plugin updates: manual + automatic ----
    //
    // Owner order: plugins (including sub-providers) update
    // themselves silently on app open / at a suitable time; the
    // manual Update button remains. Audit found NO auto trigger
    // existed — plugAutoUpd defaulted true and the sweep honoured
    // it, but the sole caller was the manual button.
    //
    // Sweep rules (both paths): only ON + admin-visible providers
    // in non-hidden repos; signed-in and not banned; account /
    // profile generation rechecked before every download; hash
    // equality = up to date regardless of version; a missing
    // stored record / .cs3 for an ON plugin is repaired by
    // download; a failed update keeps the OLD plugin (.prev
    // rollback until the new file loads AND registers APIs);
    // a load-failed hash is stamped so auto never loops on it
    // (manual may retry); OFF plugins are never downloaded or
    // turned ON; sub-provider ON/OFF/order/selected survive a
    // parent update, new inners default OFF, removed inners are
    // purged + tombstoned so sync cannot resurrect them.

    private val pluginUpdateLock = Any()
    private var pluginUpdateDeferred: Deferred<JSONObject>? = null
    private var pluginAutoLoopJob: Job? = null
    private val pluginAutoForce = AtomicBoolean(false)
    private val pluginAutoNudgeActive = AtomicBoolean(false)

    private fun pluginAccountGeneration(): String =
        cloudEmail().lowercase() + "|" + profiles.activeProfileId()

    /**
     * Schedule the silent auto check. Called on app open (boot
     * ready), on every resume, and when plugAutoUpd is switched
     * ON. Single-flight; the periodic loop keeps a long-open app
     * checking at throttle expiry. Silent: no toast, ever.
     */
    @Volatile private var lastRepoAutoRefreshAt = 0L
    private val repoAutoRefreshActive =
        java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * (v2.9.4; v2.11.7 owner order) Auto repo refresh on
     * EVERY app open/resume: force-manifest reconcile
     * (removed providers vanish, added appear OFF) in the
     * background. Only a 60 s floor stops resume-toggling
     * from flooding manifests; the idle wait is bounded
     * (60 s, playback still waited out) so a busy feed can
     * no longer defer the check past app close. Plugin
     * downloads stay with the plugAutoUpd sweep. Silent;
     * Home/Providers repaint via pluginsUpdated.
     */
    fun scheduleAutoRepoRefresh(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastRepoAutoRefreshAt < 60_000L) return
        if (!repoAutoRefreshActive.compareAndSet(false, true)) return
        bridgeScope.launch {
            try {
                delay(3_000L)
                var idleWaitedMs = 0L
                while (TitleEnricher.playbackActive ||
                    ((TitleEnricher.isForegroundBusy() ||
                        TitleEnricher.isForegroundFeedActive()) &&
                        idleWaitedMs < 60_000L)
                ) {
                    delay(5_000L)
                    idleWaitedMs += 5_000L
                }
                if (!cloudSignedIn() || cloudBannedRecord() != null) return@launch
                lastRepoAutoRefreshAt = System.currentTimeMillis()
                EngineLogger.log("repo", "auto repo refresh ($reason)")
                repoRefreshAll()
                onEvent("pluginsUpdated", JSONObject().put("repoRefresh", true))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EngineLogger.log("repo", "auto repo refresh threw ${e.javaClass.simpleName}")
            } finally {
                repoAutoRefreshActive.set(false)
            }
        }
    }

    private val pluginUpdateDrainActive = AtomicBoolean(false)

    /** (v2.11.2) Dead-repo exponential backoff, persisted in the
     * plugin-auto state: 120 s -> 240 s -> 480 s -> 960 s ->
     * 30 min cap on consecutive dead/timeout sweeps, reset on a
     * clean sweep. Pending manual/force intent is preserved —
     * backoff delays the automatic retry, never drops it, and a
     * manual tap wakes the drain immediately (see drain). */
    private fun deadRepoBackoffMs(): Long {
        val state = store.pluginAutoState()
        val streak = state.optInt("deadStreak", 0) + 1
        val delayMs = minOf(
            120_000L shl (streak - 1).coerceAtMost(4),
            30 * 60_000L,
        )
        state.put("deadStreak", streak)
        state.put("nextRetryAt", System.currentTimeMillis() + delayMs)
        store.savePluginAutoState(state)
        EngineLogger.log(
            "plugin-auto",
            "dead-repo backoff streak=$streak retryInMs=$delayMs",
        )
        return delayMs
    }

    private fun resetDeadRepoBackoff() {
        val state = store.pluginAutoState()
        if (state.optInt("deadStreak", 0) != 0) {
            state.put("deadStreak", 0)
            store.savePluginAutoState(state)
        }
    }

    /** Schedule an automatic/manual plugin update check without
     * blocking the caller. The request is persisted first
     * (manual/force OR-merged), then drained coalesced through
     * the staging auto sweep (plugAutoUpd / signed-in / idle /
     * throttle gates in maybeAutoPluginUpdate): busy, offline
     * (dead repos) and process death all keep the force flag
     * until a check actually completes. */
    fun schedulePluginUpdateCheck(manual: Boolean, force: Boolean): JSONObject {
        store.setPluginUpdatePending(manual, force)
        drainPluginUpdatePending(0L)
        return JSONObject().put("queued", true)
    }

    private fun drainPluginUpdatePending(delayMs: Long) {
        if (!pluginUpdateDrainActive.compareAndSet(false, true)) return
        bridgeScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // (v2.11.2) Backoff sleep wakes early for a manual
                // tap: dead-repo backoff delays automatic retries,
                // never an explicit user Refresh/Update.
                var remainingMs = delayMs
                while (remainingMs > 0L) {
                    val step = minOf(remainingMs, 5_000L)
                    delay(step)
                    remainingMs -= step
                    if (remainingMs > 0L &&
                        store.pluginUpdatePending()
                            ?.optBoolean("manual", false) == true
                    ) {
                        break
                    }
                }
                val pending = store.pluginUpdatePending() ?: return@launch
                val manual = pending.optBoolean("manual", false)
                val force = pending.optBoolean("force", false)
                try {
                    if (manual) {
                        pluginUpdateCheck(manual = true, forceFresh = force)
                    } else {
                        // Arm the periodic loop (retry after
                        // offline/dead) and attempt now through
                        // the same eligibility gates; the sweep
                        // itself is single-flight.
                        scheduleAutoPluginUpdate("pending", force = force)
                        maybeAutoPluginUpdate("pending")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    EngineLogger.log(
                        "bridge",
                        "plugin update drain threw ${e.javaClass.simpleName}",
                    )
                }
            } finally {
                pluginUpdateDrainActive.set(false)
            }
        }
    }

    fun scheduleAutoPluginUpdate(reason: String, force: Boolean = false) {
        if (force) {
            pluginAutoForce.set(true)
            // Persisted too: a force request must survive
            // process death before the loop reaches it.
            store.setPluginUpdatePending(manual = false, force = true)
        }
        synchronized(pluginUpdateLock) {
            if (pluginAutoLoopJob?.isActive == true) {
                // Loop is sleeping until throttle expiry; a
                // resume / setting-ON nudge rechecks eligibility
                // soon instead of waiting out the sleep (the
                // sweep itself is single-flight, so a nudge that
                // races the loop joins the same sweep).
                if (pluginAutoNudgeActive.compareAndSet(false, true)) {
                    bridgeScope.launch {
                        try {
                            delay(5_000L)
                            maybeAutoPluginUpdate(reason)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            EngineLogger.log(
                                "plugin-auto",
                                "nudge check threw ${e.javaClass.simpleName}",
                            )
                        } finally {
                            pluginAutoNudgeActive.set(false)
                        }
                    }
                }
                return
            }
            pluginAutoLoopJob = bridgeScope.launch {
                // First check: short delay so it never races
                // boot / login / profile settle / first feed,
                // but still lands while the app is open.
                delay(8_000L)
                while (true) {
                    try {
                        maybeAutoPluginUpdate(reason)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        EngineLogger.log(
                            "plugin-auto",
                            "auto check threw ${e.javaClass.simpleName}",
                        )
                    }
                    // Wake at throttle/retry expiry (bounded
                    // recheck so login / setting flips are seen).
                    val state = store.pluginAutoState()
                    val now = System.currentTimeMillis()
                    val nextAt = maxOf(
                        state.optLong("lastSuccessAt", 0L) + PLUGIN_AUTO_THROTTLE_MS,
                        state.optLong("nextRetryAt", 0L),
                    )
                    delay((nextAt - now).coerceIn(5 * 60_000L, PLUGIN_AUTO_THROTTLE_MS))
                }
            }
        }
    }

    private suspend fun maybeAutoPluginUpdate(reason: String) {
        if (!store.getSettingBoolean("plugAutoUpd", true)) {
            // Automatic updates off: an automatic pending request
            // is obsolete; a manual one still stands.
            val pending = store.pluginUpdatePending()
            if (pending != null && !pending.optBoolean("manual", false)) {
                store.clearPluginUpdatePending()
            }
            return
        }
        if (!cloudSignedIn() || cloudBannedRecord() != null) return
        val state = store.pluginAutoState()
        val now = System.currentTimeMillis()
        val forced = pluginAutoForce.getAndSet(false) ||
            (store.pluginUpdatePending()?.optBoolean("force", false) ?: false)
        // (v2.11.2) A forced automatic retry still respects the
        // dead-repo backoff window; only a manual pending request
        // (explicit user tap) bypasses it.
        if (forced &&
            store.pluginUpdatePending()?.optBoolean("manual", false) != true &&
            state.optInt("deadStreak", 0) > 0 &&
            now < state.optLong("nextRetryAt", 0L)
        ) {
            // Re-arm force so the backoff drain still runs it.
            pluginAutoForce.set(true)
            return
        }
        if (!forced) {
            if (now < state.optLong("nextRetryAt", 0L)) return
            if (now - state.optLong("lastSuccessAt", 0L) < PLUGIN_AUTO_THROTTLE_MS) return
        } else if (now - state.optLong("lastAttemptAt", 0L) < 60_000L) {
            // (v2.11.7) Every-open force, bounded: a check
            // that started under a minute ago already saw
            // the freshest manifest; resume-toggling must
            // not flood repo hosts.
            return
        }
        if (!isOnline()) {
            // Offline precheck: retry in ~30 min, no manifest
            // flood, no success stamp.
            val s = store.pluginAutoState()
            s.put("nextRetryAt", now + PLUGIN_AUTO_RETRY_MS)
            store.savePluginAutoState(s)
            return
        }
        // Suitable time first: wait out playback (always)
        // and details-play taps / feed fan-out (bounded
        // 90 s — v2.11.7 owner order: the check must land
        // on this app open, not defer past close; manifest
        // + small .cs3 downloads after the bound do not
        // race the first feed). Setting / sign-in are
        // rechecked while waiting.
        var idleWaitedMs = 0L
        while (TitleEnricher.playbackActive ||
            ((TitleEnricher.isForegroundBusy() ||
                TitleEnricher.isForegroundFeedActive()) &&
                idleWaitedMs < 90_000L)
        ) {
            if (!store.getSettingBoolean("plugAutoUpd", true) ||
                !cloudSignedIn() || cloudBannedRecord() != null
            ) return
            delay(5_000L)
            idleWaitedMs += 5_000L
        }
        EngineLogger.log("plugin-auto", "auto plugin update check ($reason)")
        pluginUpdateCheck(manual = false, forceFresh = forced)
    }

    /**
     * One sweep, single-flight: a manual tap while an auto sweep
     * runs JOINS it (same result) instead of erroring "busy";
     * an auto trigger while a manual sweep runs joins too.
     */
    // Coverage of the sweep currently in flight, so a stronger
    // request joining it can be persisted instead of lost.
    private var pluginUpdateActiveManual = false
    private var pluginUpdateActiveForce = false

    private suspend fun pluginUpdateCheck(
        manual: Boolean,
        forceFresh: Boolean = false,
    ): JSONObject {
        var joined = false
        var sweepManual = manual
        var sweepForce = forceFresh || manual
        val deferred = synchronized(pluginUpdateLock) {
            val existing = pluginUpdateDeferred
            if (existing != null && existing.isActive) {
                joined = true
                sweepManual = pluginUpdateActiveManual
                sweepForce = pluginUpdateActiveForce
                existing
            } else {
                pluginUpdateActiveManual = manual
                pluginUpdateActiveForce = sweepForce
                val created = bridgeScope.async {
                    withTimeout(if (manual) 280_000L else 900_000L) {
                        pluginUpdateCheckInner(manual, sweepForce)
                    }
                }
                pluginUpdateDeferred = created
                created.invokeOnCompletion {
                    synchronized(pluginUpdateLock) {
                        if (pluginUpdateDeferred === created) {
                            pluginUpdateDeferred = null
                        }
                    }
                }
                created
            }
        }
        if (joined && ((manual && !sweepManual) ||
                (forceFresh && !sweepForce))
        ) {
            // Busy must not lose the request (a manual/force check
            // tapped while an automatic one ran was dropped).
            store.setPluginUpdatePending(manual, forceFresh)
        }
        val result = try {
            deferred.await()
        } catch (e: TimeoutCancellationException) {
            // Timed out is not completed: keep manual/force
            // pending for the retry drain.
            store.setPluginUpdatePending(manual, forceFresh)
            drainPluginUpdatePending(deadRepoBackoffMs())
            throw e
        }
        // Pending bookkeeping against what this sweep covered.
        val data = result.optJSONObject("data")
        val dead = data?.optJSONArray("dead")?.length() ?: 0
        val skipped = data?.optBoolean("skippedAutoCheck", false) ?: false
        val skippedAuth = data?.optBoolean("skippedAuth", false) ?: false
        when {
            dead > 0 -> {
                // Offline / unreachable repos: the check did
                // NOT complete — keep manual/force pending and
                // retry, instead of losing the force flag.
                store.setPluginUpdatePending(sweepManual, sweepForce)
                drainPluginUpdatePending(deadRepoBackoffMs())
            }
            skipped -> {
                val pending = store.pluginUpdatePending()
                if (pending != null &&
                    !pending.optBoolean("manual", false)
                ) {
                    store.clearPluginUpdatePending()
                }
            }
            skippedAuth -> {
                // Signed out / banned: pending stands until a
                // signed-in sweep can actually run.
            }
            else -> {
                // Clean sweep: dead-repo backoff resets.
                resetDeadRepoBackoff()
                // Completed. Clear pending only when this run
                // covered its flags; a stronger request that
                // arrived mid-run stays and drains next.
                val pending = store.pluginUpdatePending()
                if (pending == null ||
                    ((sweepManual || !pending.optBoolean("manual", false)) &&
                        (sweepForce || !pending.optBoolean("force", false)))
                ) {
                    store.clearPluginUpdatePending()
                } else {
                    drainPluginUpdatePending(1_000L)
                }
            }
        }
        return result
    }

    private data class PluginUpdateCandidate(
        val repo: RepositoryData,
        val wrapper: PluginWrapper,
        val onNames: List<String>,
        val selected: Boolean,
        val orderIndex: Int,
        val manifestIndex: Int,
    )

    private suspend fun pluginUpdateCheckInner(
        manual: Boolean,
        forceFresh: Boolean,
    ): JSONObject {
        val updated = JSONArray()
        val dead = JSONArray()
        val failed = JSONArray()
        val deferredList = JSONArray()
        var removedTotal = 0
        fun result(upToDate: Boolean, extra: JSONObject.() -> Unit = {}): JSONObject =
            ok(
                JSONObject()
                    .put("updated", updated)
                    .put("dead", dead)
                    .put("failed", failed)
                    .put("deferred", deferredList)
                    .put("removed", removedTotal)
                    .put("upToDate", upToDate)
                    .apply(extra),
            )
        if (!manual && !store.getSettingBoolean("plugAutoUpd", true)) {
            return result(true) { put("skippedAutoCheck", true) }
        }
        // Signed-in + not banned gate (both paths): provider
        // state is account state; never mutate it signed-out.
        if (!cloudSignedIn() || cloudBannedRecord() != null) {
            return result(false) { put("skippedAuth", true) }
        }
        val generation = pluginAccountGeneration()
        val autoState = store.pluginAutoState()
        autoState.put("lastAttemptAt", System.currentTimeMillis())
        store.savePluginAutoState(autoState)
        val failedHashes = autoState.optJSONObject("failedHashes") ?: JSONObject()
        val hidden = store.hiddenRepoIds()
        val saved = store.getSettingString("savedProvider", "")
        val order = store.getSettingStringList("providerOrder", emptyList())
        val wifiBlocked = store.getSettingBoolean("wifiOnly", false) && !isWifiNetwork()

        // Collect candidates across repos first so ordering is
        // selected-plugin first, then the user's ON order.
        val candidates = mutableListOf<PluginUpdateCandidate>()
        val repoWrappers = mutableMapOf<String, Pair<RepositoryData, List<PluginWrapper>>>()
        for (repo in RepositoryManager.getRepositories()) {
            val id = repoId(repo.url)
            if (id in hidden) continue
            // Auto sweep manifest phase also yields: a feed/
            // Details/play starting mid-sweep pauses manifest
            // network until idle (manual tap proceeds).
            if (!manual) {
                var idleWaitedMs = 0L
                while (TitleEnricher.playbackActive ||
                    ((TitleEnricher.isForegroundBusy() ||
                        TitleEnricher.isForegroundFeedActive()) &&
                        idleWaitedMs < 60_000L)
                ) {
                    if (!store.getSettingBoolean("plugAutoUpd", true)) {
                        return result(false) { put("skippedAutoCheck", true) }
                    }
                    delay(5_000L)
                    idleWaitedMs += 5_000L
                }
            }
            // Force manifest: bypass repo cache AND HTTP cache
            // (RepositoryManager.fetchText forceNetwork) so a
            // just-published update is seen now, not in 15 min.
            val wrappers = when (val r = RepositoryManager.getRepoPluginsResult(repo, true)) {
                is RepoPluginsResult.Ok -> {
                    clearEnsureFailuresForRepo(id)
                    try {
                        removedTotal += reconcileRemovedProviders(
                            repo, r.wrappers, providerEntries(repo, r.wrappers),
                        )
                    } catch (e: Exception) {
                        EngineLogger.log("repo", "update sweep reconcile threw")
                    }
                    r.wrappers
                }
                is RepoPluginsResult.Err -> {
                    dead.put(repo.name)
                    continue
                }
            }
            repoWrappers[id] = repo to wrappers
            wrappers.forEachIndexed { index, w ->
                val p = w.plugin
                val names = (listOf(p.name) +
                    store.providerApiNames(id, p.internalName) +
                    apisForPlugin(repo, p).map { it.name }).distinct()
                val onNames = names.filter {
                    store.isProviderOn(id, it) && store.adminProviderVisible(id, it)
                }
                if (p.status == 0) { // PROVIDER_STATUS_DOWN
                    if (onNames.isEmpty()) {
                        // OFF + down: unload any stored copy (old
                        // behaviour), never download.
                        storedPluginData(repo, p.internalName)?.let { data ->
                            try {
                                PluginManager.unloadPlugin(data.filePath)
                            } catch (e: Exception) {
                                EngineLogger.log("bridge", "pluginUpdateCheck unload threw")
                            }
                        }
                    } else {
                        failed.put(
                            JSONObject().put("providerName", p.name)
                                .put("code", "status_down"),
                        )
                    }
                    return@forEachIndexed
                }
                if (onNames.isEmpty()) return@forEachIndexed
                val selected = saved.isNotBlank() &&
                    names.any { saved == "$id|$it" }
                val orderIndex = names.map { order.indexOf("$id|$it") }
                    .filter { it >= 0 }.minOrNull() ?: Int.MAX_VALUE
                candidates.add(
                    PluginUpdateCandidate(repo, w, onNames, selected, orderIndex, index),
                )
            }
        }
        candidates.sortWith(
            compareByDescending<PluginUpdateCandidate> { it.selected }
                .thenBy { it.orderIndex }
                .thenBy { it.manifestIndex },
        )

        var anyRetryableFailure = dead.length() > 0
        for (cand in candidates) {
            val repo = cand.repo
            val p = cand.wrapper.plugin
            val id = repoId(repo.url)
            // Generation / repo / still-ON recheck before any
            // download: an account/profile switch or a toggle
            // during the sweep must not be overwritten by it.
            if (pluginAccountGeneration() != generation) {
                EngineLogger.log("plugin-auto", "sweep aborted: account/profile changed")
                anyRetryableFailure = true
                break
            }
            if (findRepo(id) == null || id in store.hiddenRepoIds()) continue
            val stillOn = cand.onNames.any {
                store.isProviderOn(id, it) && store.adminProviderVisible(id, it)
            }
            if (!stillOn) continue
            val stored = storedPluginData(repo, p.internalName)
            val file = stored?.let { File(it.filePath) }
                ?: PluginManager.getPluginPath(activity, p.internalName, repo.url)
            val fileHash = p.fileHash?.takeIf { it.isNotBlank() }
            val currentHash = if (file.exists()) {
                try {
                    RepositoryManager.sha256(file)
                } catch (e: Exception) {
                    null
                }
            } else {
                null
            }
            // Hash equality = up to date, regardless of version.
            if (fileHash != null && currentHash == fileHash) continue
            val needsUpdate = stored == null || !file.exists() ||
                p.version > stored.version ||
                (fileHash != null && currentHash != fileHash)
            if (!needsUpdate) continue
            // Failed-hash stamp: auto never loops on a hash that
            // already failed to load; manual may retry it.
            val stampKey = "$id|${p.internalName}"
            if (!manual && fileHash != null &&
                failedHashes.optString(stampKey, "") == fileHash
            ) {
                continue
            }
            if (wifiBlocked) {
                // wifiOnly blocks the .cs3 download (manifest
                // check above already ran); honest deferral.
                deferredList.put(p.name)
                anyRetryableFailure = true
                continue
            }
            // Auto path never reloads the SELECTED plugin: the
            // user may be reading its Home feed with no feed
            // token active, and unload/reload breaks in-flight
            // title/Details calls. It updates on manual Update,
            // or automatically once another provider is selected.
            if (!manual) {
                val savedNow = store.getSettingString("savedProvider", "")
                if (cand.selected || cand.onNames.any { savedNow == "$id|$it" }) {
                    deferredList.put(p.name)
                    anyRetryableFailure = true
                    continue
                }
            }
            // Yield to the user: never download/reload ANY
            // plugin under playback, a details/play tap, or a
            // feed fan-out (poster regression: non-selected
            // reloads and a stale selected flag raced Home).
            // Selected is re-derived live — a provider switched
            // to during the sweep counts as selected. Bounded
            // wait, then honest deferral to the retry sweep.
            fun selectedNow(): Boolean {
                if (cand.selected) return true
                val savedNow = store.getSettingString("savedProvider", "")
                return cand.onNames.any { savedNow == "$id|$it" }
            }
            val yieldDeadline = System.currentTimeMillis() +
                if (selectedNow()) 90_000L else 60_000L
            var yielded = false
            while (TitleEnricher.playbackActive ||
                TitleEnricher.isForegroundBusy() ||
                TitleEnricher.isForegroundFeedActive()
            ) {
                if (System.currentTimeMillis() > yieldDeadline) {
                    yielded = true
                    break
                }
                delay(2_000L)
            }
            if (yielded) {
                deferredList.put(p.name)
                anyRetryableFailure = true
                continue
            }
            // Bulk-load gate: one permit of the shared 3-wide
            // provider-load budget, so a sweep never floods past
            // restore / All-ON loads (selected/manual tap keeps
            // its reserved foreground permit elsewhere).
            val outcome = providerLoadGate.withPermit {
                // Recheck inside the permit, immediately before
                // download/reload: toggle, account switch, or a
                // foreground feed/details/play that started
                // during the yield wait defers this plugin.
                if (pluginAccountGeneration() != generation ||
                    cand.onNames.none {
                        store.isProviderOn(id, it) &&
                            store.adminProviderVisible(id, it)
                    }
                ) {
                    "skipped"
                } else if (TitleEnricher.playbackActive ||
                    TitleEnricher.isForegroundBusy() ||
                    TitleEnricher.isForegroundFeedActive()
                ) {
                    "deferred"
                } else {
                    updateOnePlugin(repo, p, stored, file, manual, failedHashes)
                }
            }
            when {
                outcome == "updated" -> updated.put(
                    JSONObject()
                        .put("repoId", id)
                        .put("providerName", p.name)
                        .put("fromVersion", stored?.version ?: 0)
                        .put("toVersion", p.version),
                )
                outcome == "skipped" -> Unit
                outcome == "deferred" -> {
                    deferredList.put(p.name)
                    anyRetryableFailure = true
                }
                outcome.startsWith("failed:") -> {
                    failed.put(
                        JSONObject().put("providerName", p.name)
                            .put("code", outcome.removePrefix("failed:")),
                    )
                    // Load-failed hashes are stamped (no auto
                    // loop); transport failures retry in ~30 min.
                    val code = outcome.removePrefix("failed:")
                    if (code !in PLUGIN_LOAD_FAILURE_CODES) {
                        anyRetryableFailure = true
                    }
                }
            }
        }

        // Refresh remembered names / snapshot / removed-provider
        // reconcile per fetched repo, then notify the UI
        // silently (tabs + Providers rows; no feed reload, no
        // toast). Only when something actually changed.
        if (updated.length() > 0) {
            for ((id, pair) in repoWrappers) {
                val (repo, wrappers) = pair
                if (id in store.hiddenRepoIds()) continue
                try {
                    val providers = providerEntries(repo, wrappers)
                    reconcileRemovedProviders(repo, wrappers, providers)
                    EngineApp.setKey(
                        "providersSnapshot", id, providers.toString(),
                    )
                } catch (e: Exception) {
                    EngineLogger.log(
                        "plugin-auto",
                        "snapshot refresh threw ${e.javaClass.simpleName}",
                    )
                }
            }
            try {
                onEvent(
                    "pluginsUpdated",
                    JSONObject().put("updated", updated.length()),
                )
            } catch (e: Exception) {
            }
        }

        // Persist scheduling outcome: total/partial retryable
        // failure retries in ~30 min; a clean sweep stamps the
        // 6 h throttle. Manual sweeps stamp too (the check just
        // ran), but never clear a retry the auto path still owes
        // for a dead repo it also saw.
        val endState = store.pluginAutoState()
        endState.put("failedHashes", failedHashes)
        if (anyRetryableFailure) {
            endState.put(
                "nextRetryAt",
                System.currentTimeMillis() + PLUGIN_AUTO_RETRY_MS,
            )
        } else {
            endState.put("lastSuccessAt", System.currentTimeMillis())
            endState.put("nextRetryAt", 0L)
        }
        store.savePluginAutoState(endState)
        EngineLogger.log(
            "plugin-auto",
            "sweep manual=$manual updated=${updated.length()} " +
                "dead=${dead.length()} failed=${failed.length()} " +
                "deferred=${deferredList.length()}",
        )
        return result(
            updated.length() == 0 && dead.length() == 0 &&
                failed.length() == 0 && deferredList.length() == 0,
        )
    }

    /**
     * Download + load one plugin update with .prev rollback.
     * Returns "updated" or "failed:<code>". The old .cs3 is
     * copied aside first and restored + reloaded when the new
     * file fails to load or registers zero APIs where APIs are
     * expected — a bad upstream publish must never break a
     * working provider. Sub-provider state is reconciled only
     * after a successful load with >= 1 API (or a genuinely
     * plugin-only plugin).
     */
    private suspend fun updateOnePlugin(
        repo: RepositoryData,
        p: SitePlugin,
        stored: PluginData?,
        file: File,
        manual: Boolean,
        failedHashes: JSONObject,
    ): String {
        val id = repoId(repo.url)
        val stampKey = "$id|${p.internalName}"
        val oldNames = store.providerApiNames(id, p.internalName)
            .ifEmpty { apisForPlugin(repo, p).map { it.name } }
        val prevFile = File(file.parentFile, file.name + ".prev")
        val hadOld = file.exists()
        if (hadOld) {
            try {
                file.copyTo(prevFile, overwrite = true)
            } catch (e: Exception) {
                EngineLogger.log(
                    "plugin-auto",
                    "prev copy failed ${p.internalName}: ${e.javaClass.simpleName}",
                )
                return "failed:rollback_unavailable"
            }
        }
        val (okUpdate, code, _) = try {
            PluginManager.downloadPluginDetailed(
                activity, p.url, p.fileHash, p.internalName, repo.url, true, p.fileSize,
            )
        } catch (e: CancellationException) {
            // Sweep timeout / teardown mid-download: restore the
            // old plugin before propagating.
            withContext(kotlinx.coroutines.NonCancellable) {
                rollbackPlugin(repo, p, stored, file, prevFile, hadOld)
            }
            throw e
        } catch (e: Exception) {
            EngineLogger.log("bridge", "pluginUpdateCheck download threw")
            Triple(false, "download_failed", null)
        }
        val newApis = if (okUpdate) apisForPlugin(repo, p) else emptyList()
        val expectApis = providerExpectedApis(repo, p.name, p.internalName, p)
        if (!okUpdate || (expectApis && newApis.isEmpty())) {
            val failCode = if (!okUpdate) (code ?: "download_failed") else "load_no_api"
            rollbackPlugin(repo, p, stored, file, prevFile, hadOld)
            // Stamp load-class failures against this exact hash
            // so auto does not loop; transport failures retry.
            if (failCode in PLUGIN_LOAD_FAILURE_CODES) {
                p.fileHash?.takeIf { it.isNotBlank() }?.let {
                    failedHashes.put(stampKey, it)
                }
            }
            return "failed:$failCode"
        }
        // Success: old bytes no longer needed, stamp cleared.
        try {
            prevFile.delete()
        } catch (e: Exception) {
        }
        failedHashes.remove(stampKey)
        if (newApis.isNotEmpty()) {
            reconcileSubProviders(repo, p, oldNames, newApis.map { it.name })
        }
        return "updated"
    }

    /** Restore the .prev .cs3 and reload the old plugin. */
    private suspend fun rollbackPlugin(
        repo: RepositoryData,
        p: SitePlugin,
        stored: PluginData?,
        file: File,
        prevFile: File,
        hadOld: Boolean,
    ) {
        if (!hadOld || !prevFile.exists()) {
            try {
                prevFile.delete()
            } catch (e: Exception) {
            }
            return
        }
        try {
            PluginManager.unloadPlugin(file.absolutePath)
            // The failed file may be read-only (dex rule); make
            // it deletable, then move the old bytes back.
            try {
                file.setWritable(true)
            } catch (e: Exception) {
            }
            file.delete()
            if (!prevFile.renameTo(file)) {
                prevFile.copyTo(file, overwrite = true)
                prevFile.delete()
            }
            val data = PluginData(
                p.internalName,
                stored?.url ?: p.url,
                true,
                file.absolutePath,
                stored?.version ?: 0,
            )
            val reloaded = PluginManager.loadStoredPluginIfNeeded(
                activity, data, expectApis = true,
            )
            EngineLogger.log(
                "plugin-auto",
                "rollback ${p.internalName} reloaded=$reloaded " +
                    "apis=${apisForPlugin(repo, p).size}",
            )
        } catch (e: Exception) {
            EngineLogger.log(
                "plugin-auto",
                "rollback ${p.internalName} threw ${e.javaClass.simpleName}",
            )
        }
    }

    /**
     * Preserve sub-provider state across a parent update.
     * Same-name inners keep ON/OFF/order/selected/health by
     * construction (rows are keyed by name and untouched).
     * A normalised-equivalent rename migrates its row/order/
     * selected; a true rename is removed + new, honestly.
     * New inners get an explicit OFF row (visible in Providers,
     * never auto-ON, and newer than any plugin-name ON row so
     * ON-expansion cannot resurrect them ON). Removed inners
     * are purged from rows/order/selected and tombstoned so a
     * cloud/profile snapshot cannot resurrect them.
     */
    private fun reconcileSubProviders(
        repo: RepositoryData,
        p: SitePlugin,
        oldNames: List<String>,
        newNames: List<String>,
    ) {
        val id = repoId(repo.url)
        store.rememberProviderApiNames(id, p.internalName, newNames)
        // Listed again by the loaded plugin: tombstones go.
        store.clearProviderTombstones(newNames.map { "$id|$it" })
        if (oldNames.isEmpty()) return
        val removed = oldNames.filter { it !in newNames }.toMutableList()
        val added = newNames.filter { it !in oldNames }.toMutableList()
        var order = store.getSettingStringList("providerOrder", emptyList())
        var orderChanged = false
        var saved = store.getSettingString("savedProvider", "")
        // Normalised-equivalent rename migration (unique only).
        for (old in removed.toList()) {
            val matches = added.filter { normaliseName(it) == normaliseName(old) }
            if (matches.size != 1) continue
            val new = matches[0]
            val row = store.providerRowSnapshot(id, old)
            if (row != null) {
                store.setProviderOnAt(id, new, row.on, row.updatedAt)
                store.setProviderAutoOff(id, new, row.autoOff)
                row.health?.let { store.setProviderHealth(id, new, it) }
                store.providerHealthDetail(id, old)?.let {
                    store.updateProviderHealthDetail(id, new, it)
                }
                store.deleteProviderRow(id, old)
            }
            if ("$id|$old" in order) {
                order = order.map { if (it == "$id|$old") "$id|$new" else it }
                orderChanged = true
            }
            if (saved == "$id|$old") saved = "$id|$new"
            removed.remove(old)
            added.remove(new)
            EngineLogger.log(
                "plugin-auto",
                "sub-provider rename migrated $old -> $new (${p.internalName})",
            )
        }
        // Rename migration writes first (order stamped, saved
        // follows the rename), then removed inners purge
        // everywhere: rows, order (+stamp), saved
        // (+first-remaining-ON fallback), bundles, admin, pin,
        // tombstoned, healed callback for the account push.
        // The plugin itself stays in the manifest, so its
        // internalName/apiNames are NOT purged — rememberProvider-
        // ApiNames above already stored the new inner list.
        if (orderChanged) {
            store.setSetting("providerOrder", JSONArray(order))
            store.setSetting("providerOrderAt", System.currentTimeMillis())
        }
        if (saved != store.getSettingString("savedProvider", "")) {
            store.setSetting("savedProvider", saved)
        }
        if (removed.isNotEmpty()) {
            cancelPurgedProviderLoads(id, removed.toSet(), emptySet())
            store.tombstoneProviderKeys(removed.map { "$id|$it" })
            purgeProviderKeysEverywhere(
                removed.map { "$id|$it" }.toSet(),
                tombstone = false, notify = true,
            )
            EngineLogger.log(
                "plugin-auto",
                "sub-providers removed ${removed.joinToString(",")} (${p.internalName})",
            )
        }
        // New inners: explicit OFF, visible, never auto-ON.
        for (name in added) {
            if (store.providerRowSnapshot(id, name) == null) {
                store.setProviderOn(id, name, false)
            }
        }
        if (added.isNotEmpty()) {
            EngineLogger.log(
                "plugin-auto",
                "sub-providers added OFF ${added.joinToString(",")} (${p.internalName})",
            )
        }
    }

    private fun isWifiNetwork(): Boolean = try {
        val cm = activity.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = if (net != null) cm?.getNetworkCapabilities(net) else null
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    } catch (e: Exception) {
        false
    }

    // ---- (v1.0.23 D) CNC mirror-probe warming + cold-probe detection ----
    // TRACE-1.0.23-LOADLINKS (Worker B, dex-verified v116): every CNC
    // mirror provider's loadLinks starts with UtilsKt.resolveApiUrl(),
    // a sequential probe of 25 hard-coded mobidetect* mirrors sharing
    // ONE static + SharedPreferences cache ("NetflixMirrorPrefs" /
    // "newtv_api_base", 24 h). Feeds/details never call it, so the
    // first play after a fresh install pays the whole probe inside
    // the 30 s play budget — and the V1.0.22 retry restarts it from
    // candidate #1. Warming runs that same loadLinks in the background
    // on details open, while the user reads, so the cache is populated
    // before the play tap. The plugin gives no resume hook and no
    // resolve-only entry point, so warming IS a background loadLinks
    // (links discarded, never shown); the retry is left exactly as
    // V1.0.22 wrote it and the warm cache is what makes it moot.

    /** True when this api is one of the CNC mirror providers (dex v116:
     * NetflixMirrorProvider / PrimeVideoMirrorProvider /
     * HotStarMirrorProvider / DisneyStudioProvider, incl. the Marvel /
     * Star Wars / Pixar studio instances, which are the same class).
     * Plugin classes are loaded at runtime, so this matches on class
     * names (walking superclasses for DisneyPlusProvider, which
     * extends DisneyStudioProvider) instead of referencing them. */
    private fun isMirrorProvider(api: MainAPI): Boolean {
        var c: Class<*>? = api::class.java
        while (c != null && c != Any::class.java) {
            val n = c.name
            if (n.contains("MirrorProvider") || n.contains("DisneyStudioProvider")) return true
            c = c.superclass
        }
        return false
    }

    // (v2.2.0) CNC mirror family by provider name — fallback for
    // the class-name match above (a plugin rename/obfuscation
    // would silently drop the mirror budget back to generic
    // 30 s/45 s) and the key the resolveLinks wrapper can check
    // before the api is resolved.
    private fun isMirrorProviderName(name: String): Boolean =
        name in MIRROR_PROVIDER_NAMES

    /** (v2.2.7) ONE mirror test everywhere: plugin class OR
     *  provider name. Before, the killer passthrough, outer
     *  budgets and external/download caps were name-only while
     *  the resolve budget was class-or-name, so a renamed /
     *  re-obfuscated mirror provider got the long resolve
     *  inside a short outer cap with the killer intercepting
     *  its own bypass — intermittent by construction. */
    private fun isMirror(api: MainAPI?, providerName: String): Boolean =
        isMirrorProviderName(providerName) ||
            (api != null && isMirrorProvider(api))

    /** Mirror test from play params before the api is loaded:
     *  name, or the already-loaded api's class (cheap pool
     *  scan, no plugin load). */
    private fun isMirrorParams(params: JSONObject): Boolean {
        val name = params.str("providerName", "")
        if (isMirrorProviderName(name)) return true
        val repoId = params.str("repoId", "").ifBlank { null }
        val api = try {
            resolveApi(name, null, repoId)
        } catch (e: Exception) {
            null
        }
        return api != null && isMirrorProvider(api)
    }

    /** True when the provider's shared API-base cache is absent or
     * stale (the same 24 h rule resolveApiUrl uses: fresh iff
     * now - timestamp < 86_400_000). Reads the plugin's own
     * SharedPreferences on the application context — the same store
     * NetflixMirrorStorage.init() opens. Never throws into the play
     * path: an unreadable store reads as cold. */
    private fun mirrorDiag(providerName: String): Boolean =
        isMirrorProviderName(providerName)

    private fun isMirrorApiBaseCold(): Boolean {
        return try {
            val prefs = activity.applicationContext.getSharedPreferences("NetflixMirrorPrefs", Context.MODE_PRIVATE)
            val base = prefs.getString("newtv_api_base", null)
            val ts = prefs.getLong("newtv_api_base_timestamp", 0L)
            base.isNullOrBlank() || System.currentTimeMillis() - ts >= 86_400_000L
        } catch (e: Exception) {
            true
        }
    }

    /** Fire-and-forget mirror-probe warming for one details page.
     * JS calls this once when the details reply lands, with the
     * title's loadLinks data (first episode data for series, the
     * details data for movies). Only mirror providers are warmed —
     * any other provider has no probe to warm. Runs on bridgeScope,
     * outside playMutex: it must never block a play, and a play tap
     * mid-warm behaves exactly as today. The returned JSON only says
     * whether a job was launched; the outcome is in the log. */
    private fun warmLinks(params: JSONObject): JSONObject {
        // (v2.2.8) Proven first-play cause: CNC cold stages
        // (mirror probe + plugin bypass/otp) are per-process;
        // v2.1.95 disabling this warm moved that 1-2 min onto
        // the Play tap. Narrow revival: mirror providers ONLY,
        // Details open only, once per process. (v2.3.0) The
        // warmed links are kept in the prefetch slot for Play
        // to consume — never discarded and re-minted. Every
        // other provider: background stays OFF exactly as
        // v2.1.95.
        val providerName = params.str("providerName", "")
        if (providerName.isBlank() || !isMirrorParams(params)) {
            return ok(JSONObject().put("warming", false))
        }
        // (v2.3.0 CNC root fix) The warm resolve now goes into
        // the link-prefetch slot and the matching Play CONSUMES
        // it — one loadLinks per play, like CloudStream. Before,
        // warm ran a full loadLinks on the exact play target and
        // DISCARDED the minted links, then Play ran loadLinks a
        // second time (a third on recovery): if the plugin's
        // otp/token mint is one-time or rate-limited, the warm
        // consumed it and the real play got the dead outcome.
        // Once per process still holds (warmLinksDone/Active);
        // every other provider keeps background OFF.
        val prefetchKey = linkPrefetchKey(params)
        if (prefetchKey != null) {
            // (v2.8.9) Warm is per-Details, not once per
            // process: the first title's warm consumed the
            // one-shot, so every later CNC title paid the
            // cold probe on the Play tap. Single-flight +
            // fresh-slot checks below still bound it to one
            // warm at a time for the open title.
            val existing = linkPrefetchSlot
            if (existing != null && existing.key == prefetchKey &&
                existing.isFresh(System.currentTimeMillis())
            ) {
                return ok(JSONObject().put("warming", true))
            }
            if (!warmLinksActive.compareAndSet(false, true)) {
                // Queue the NEWEST request instead of dropping
                // it: it starts when the active warm settles.
                synchronized(warmQueueLock) {
                    queuedWarmParams = JSONObject(params.toString())
                }
                EngineLogger.log("bridge", "warmLinks queued newest provider=$providerName")
                return ok(JSONObject().put("warming", true).put("queued", true))
            }
            existing?.deferred?.cancel()
            val paramsCopy = JSONObject(params.toString())
            val warmT0 = System.currentTimeMillis()
            val warmCompletedAtMs = java.util.concurrent.atomic.AtomicLong(0L)
            val deferred = bridgeScope.async {
                try {
                    val r = resolveLinks(paramsCopy, background = true)
                    val found = r.first?.links?.size ?: 0
                    if (found > 0) warmLinksDone.set(true)
                    EngineLogger.log(
                        "bridge",
                        "warmLinks done provider=$providerName ms=${System.currentTimeMillis() - warmT0} links=$found error=${r.second ?: "-"} slot=true",
                    )
                    r
                } finally {
                    // (v2.5.8 audit) TTL anchor: completion time
                    // (success, failure or cancellation alike, so
                    // a dead warm still ages out of the slot).
                    warmCompletedAtMs.set(System.currentTimeMillis())
                    warmLinksActive.set(false)
                }
            }
            // Cancelled before it ever ran: the finally above
            // may not execute, so clear the flag on completion
            // of any kind.
            deferred.invokeOnCompletion {
                warmCompletedAtMs.compareAndSet(0L, System.currentTimeMillis())
                warmLinksActive.set(false)
                if (warmDeferred === deferred) {
                    warmDeferred = null
                    warmProviderName = ""
                    warmRepoId = ""
                }
                drainQueuedWarm()
            }
            warmDeferred = deferred
            warmProviderName = providerName
            warmRepoId = params.str("repoId", "")
            linkPrefetchSlot = LinkPrefetchSlot(
                key = prefetchKey,
                providerName = providerName,
                repoId = params.str("repoId", ""),
                url = params.str("url", ""),
                ep = params.str("ep", ""),
                createdAtMs = System.currentTimeMillis(),
                completedAtMs = warmCompletedAtMs,
                deferred = deferred,
            )
            EngineLogger.log("bridge", "warmLinks started provider=$providerName slot=true")
            return ok(JSONObject().put("warming", true))
        }
        if (warmLinksDone.get()) {
            EngineLogger.log("bridge", "warmLinks already warmed this process provider=$providerName — skipping")
            return ok(JSONObject().put("warming", false))
        }
        if (!warmLinksActive.compareAndSet(false, true)) {
            synchronized(warmQueueLock) {
                queuedWarmParams = JSONObject(params.toString())
            }
            EngineLogger.log("bridge", "warmLinks queued newest provider=$providerName")
            return ok(JSONObject().put("warming", true).put("queued", true))
        }
        EngineLogger.log("bridge", "warmLinks started provider=$providerName")
        warmLinksJob = bridgeScope.launch {
            val warmT0 = System.currentTimeMillis()
            try {
                // (audit P1 #15) Repo-scoped when the caller sends
                // repoId; null keeps the global fallback for old callers.
                val api = resolveApi(providerName, null, params.str("repoId", "").takeIf { it.isNotBlank() })
                if (api == null) {
                    EngineLogger.log("bridge", "warmLinks provider_not_found provider=$providerName")
                    return@launch
                }
                if (!isMirrorProvider(api)) {
                    EngineLogger.log("bridge", "warmLinks skip provider=$providerName (not a mirror provider — no probe to warm)")
                    return@launch
                }
                val data = resolveLinkData(params, api)
                if (data.isNullOrBlank()) {
                    EngineLogger.log("bridge", "warmLinks no_data provider=$providerName")
                    return@launch
                }
                val warmDataForLinks = normalizeLoadData(data, params.str("title", "")) ?: data
                var warmLinksFound = 0
                // (v2.2.8) Same killer passthrough as real mirror
                // resolve (v2.2.0): warming must not intercept the
                // plugin's own bypass or poison its clearance.
                val result = CloudflareKiller.withLinkResolve(pluginOwnBypass = true) {
                    APIRepository(api).loadLinks(warmDataForLinks, false, {}) { warmLinksFound++ }
                }
                val warmMs = System.currentTimeMillis() - warmT0
                // A returned call means resolveApiUrl finished: ok, or a
                // later-stage error (otp/player) — either way the base
                // is cached. Only "Failed to resolve" means the probe
                // itself found no base, so a later details open may
                // retry warming.
                val probeFailed = result.error?.contains("Failed to resolve") == true
                if (!probeFailed) warmLinksDone.set(true)
                EngineLogger.log("bridge", "warmLinks done provider=$providerName ms=$warmMs ok=${result.ok} links=$warmLinksFound error=${result.error ?: "-"} warmed=${!probeFailed}")
            } catch (e: CancellationException) {
                // Best-effort background job: a cancelled warm (its own
                // 120 s vendored timeout, or a dying scope) is logged
                // and dropped, never rethrown into the bridge — the
                // play path has its own timeouts and never depends on
                // this job.
                EngineLogger.log("bridge", "warmLinks cancelled provider=$providerName ms=${System.currentTimeMillis() - warmT0}")
            } catch (t: Throwable) {
                // (v2.1.29 E-28) Plugin Errors settle warm state too.
                EngineLogger.log("bridge", "warmLinks threw provider=$providerName ${t.javaClass.simpleName}: ${redactUrlForLog(t.message)}")
            } finally {
                warmLinksActive.set(false)
                drainQueuedWarm()
            }
        }
        return ok(JSONObject().put("warming", true))
    }

    /** Start the newest queued warm, if any, once the active
     * warm has settled. The queued request re-enters warmLinks
     * so every identity/single-flight check runs again. */
    private fun drainQueuedWarm() {
        val queued = synchronized(warmQueueLock) {
            val q = queuedWarmParams
            queuedWarmParams = null
            q
        } ?: return
        if (warmLinksActive.get()) {
            // Another warm won the race; keep only the newest.
            synchronized(warmQueueLock) {
                if (queuedWarmParams == null) queuedWarmParams = queued
            }
            return
        }
        warmLinks(queued)
    }

    /** Details exit / provider switch: cancel the queued and
     * active warm and drop the slot, so background loadLinks
     * never competes with the page the user moved to. Play
     * never calls this (it joins/consumes the slot). */
    private fun warmLinksCancel(): JSONObject {
        synchronized(warmQueueLock) { queuedWarmParams = null }
        linkPrefetchSlot?.deferred?.cancel()
        linkPrefetchSlot = null
        warmDeferred?.cancel()
        warmDeferred = null
        warmProviderName = ""
        warmRepoId = ""
        warmLinksJob?.cancel()
        // warmLinksActive is cleared by the warm's own
        // completion: clearing it here would let a new warm
        // start beside a blocking plugin loadLinks that has
        // not noticed its cancellation yet.
        EngineLogger.log("bridge", "warmLinks cancelled on exit/switch")
        return ok(JSONObject().put("cancelled", true))
    }

    // ---- E12–E16: player ----

    /** Resolve the loadLinks input: explicit data/episodeData, else load(url) first. */
    private suspend fun resolveLinkData(params: JSONObject, api: MainAPI): String? {
        val direct = params.str("episodeData", "").ifBlank { params.str("data", "") }
        if (direct.isNotBlank()) return direct
        val url = params.str("episodeUrl", "").ifBlank { params.str("url", "") }
        if (url.isBlank()) return null
        val loaded = try {
            APIRepository(api).load(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val resp = (loaded as? Resource.Success<LoadResponse>)?.value ?: return null
        return episodeDataOf(resp, params)
    }

    /**
     * (v2.1.43 season fix) The loadLinks data for the episode the
     * caller actually asked for. The old fresh-load fallback took
     * loadDataOf() = the FIRST episode of the series, so whenever
     * the direct episode data failed (non-JSON data, or a
     * deserialization error), season 4 episode 1 silently played
     * season 1 episode 1. Now: season+episode params (or the
     * "S<s>E<n>" ep key) select the exact row; if that row is not
     * in the fresh load, return null (honest no_data) instead of
     * playing a different episode. No episode requested (movie /
     * series-level play) keeps the old first-episode behaviour.
     */
    private fun episodeDataOf(resp: LoadResponse, params: JSONObject): String? {
        val epKeyMatch = Regex("^S(\\d+)E(\\d+)$")
            .matchEntire(params.str("ep", ""))
        val wantSeason = if (params.has("season") && !params.isNull("season")) {
            params.optInt("season")
        } else {
            epKeyMatch?.groupValues?.get(1)?.toIntOrNull()
        }
        val wantEpisode = if (params.has("episode") && !params.isNull("episode")) {
            params.optInt("episode")
        } else {
            epKeyMatch?.groupValues?.get(2)?.toIntOrNull()
                ?: params.str("ep", "").removePrefix("E").toIntOrNull()
        }
        if (wantSeason == null && wantEpisode == null) {
            val first = loadDataOf(resp)
            if (first.isNullOrBlank()) {
                EngineLogger.log("bridge", "fresh load has no episode data (empty episode list or blank data)")
            }
            return first
        }
        val all: List<Episode> = when (resp) {
            is TvSeriesLoadResponse -> resp.episodes
            is AnimeLoadResponse -> resp.episodes.values.flatten()
            else -> return loadDataOf(resp)
        }
        val match = all.firstOrNull { e ->
            (wantSeason == null || e.season == wantSeason) &&
                (wantEpisode == null || e.episode == wantEpisode)
        }
        if (match == null) {
            EngineLogger.log(
                "bridge",
                "fresh load has no S${wantSeason}E${wantEpisode} — refusing to play a different episode",
            )
            return null
        }
        return match.data
    }

    /** (v2.6.4 fast-play) The still-running loadLinks job handed
     *  off at the early-play threshold: playback starts on the
     *  links in hand while the SAME single loadLinks call keeps
     *  collecting the remaining servers in the background (never
     *  a second loadLinks). liveLinks/liveSubs are the exact
     *  synchronized lists the plugin callbacks append to. */
    private data class BackgroundCollection(
        val job: kotlinx.coroutines.Deferred<APIRepository.LoadLinksResult>,
        val liveLinks: MutableList<ExtractorLink>,
        val liveSubs: MutableList<SubtitleFile>,
        val api: MainAPI,
        val providerName: String,
        val cacheKey: String,
    )

    @Volatile
    private var backgroundCollection: BackgroundCollection? = null

    private fun cancelBackgroundCollection(reason: String) {
        val bg = backgroundCollection ?: return
        backgroundCollection = null
        if (!bg.job.isCompleted) {
            bg.job.cancel()
            EngineLogger.log("bridge", "fast-play background collection cancelled reason=$reason provider=${bg.providerName}")
        }
    }

    private data class ResolvedLinks(
        val api: MainAPI,
        val links: List<ExtractorLink>,
        val subtitles: List<SubtitleFile>,
        val partial: Boolean,
        val timedOut: Boolean = false,
        val background: BackgroundCollection? = null,
        // (v1.0.23 D) Timeout while the mirror probe was still cold:
        // a distinct cause from a generic timeout (see resolveLinks).
        val coldProbeTimeout: Boolean = false,
        // Minted by the details warm slot vs a fresh play
        // resolve (CloudStream parity diagnostic: a warm
        // mint is aged/concurrent, a CS mint is fresh).
        val fromWarmSlot: Boolean = false,
    )

    // (v0.2.11) C-6/C-7: resolveLinks now returns its failure REASON
    // ("provider_not_found" vs "no_data") instead of a bare null, and the
    // timeout comes from the user's stored Stream-timeout setting (the UI
    // sends timeoutSec when it has one; the setting default is 30 s).
    // A timeout with zero links is flagged timedOut so callers report
    // "timeout" instead of misreporting it as "no_links" (S-5).
    private fun sha256Hex16(s: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }


    // (v2.1.43) Early-play link collection. Proven delay: resolveLinks
    // waited for the provider's WHOLE loadLinks to finish even after
    // playable links had already been emitted — providers that keep
    // resolving more servers/extractors sequentially (or hang on a
    // later stage) held the play for the full 30 s timeout, then the
    // bounded retry repeated it, before erroring or finally playing
    // links that were in hand seconds in. Now: once the first playable
    // link lands, a short grace window collects the alternatives that
    // arrive right behind it (quality/audio choice for ranking), then
    // the remaining extractor work is cancelled and playback proceeds
    // with what was found. If loadLinks finishes inside the grace
    // window its real result (ok/error) is returned unchanged, so
    // fast providers behave exactly as before.
    //
    // (v2.1.43 audit) The first cut ran loadLinks on a DETACHED Job():
    // the outer timeout / user exit never cancelled the extractor, so
    // zombie loadLinks calls accumulated, the bounded retry overlapped
    // them, late callbacks kept mutating foundLinks after the early
    // return, the partial subset was cached as a complete result, and
    // the grace clock started on ANY non-torrent link (DRM / HTML /
    // dead). Now the extractor is a CHILD job (supervisorScope/async
    // in the caller's scope, so parent cancellation propagates to it),
    // callbacks are gated shut before any return, the early return
    // cancels and bounded-joins the child, the result is flagged
    // earlyPartial so callers mark it partial and never cache it as
    // complete, and only a plausibly playable link starts the grace.
    private data class EarlyLoadLinksResult(
        val result: APIRepository.LoadLinksResult,
        val earlyPartial: Boolean,
        val background: BackgroundCollection? = null,
    )

    /** (v2.1.72 SonyLIV) DRM this player can actually play, the
     *  same two shapes upstream CloudStream supports: ClearKey with
     *  a kid+key, or Widevine/PlayReady with a license URL. SonyLIV's
     *  only link is the ClearKey shape; the old blanket DRM skip
     *  made every such title fail with "No playable links found"
     *  (auto) / "This stream uses DRM, which is not supported"
     *  (explicit pick). Unsupported DRM is still skipped/rejected. */
    private fun isSupportedDrm(link: ExtractorLink): Boolean =
        link is DrmExtractorLink && when (link.uuid) {
            CLEARKEY_DRM_UUID -> !link.kid.isNullOrBlank() && !link.key.isNullOrBlank()
            WIDEVINE_DRM_UUID, PLAYREADY_DRM_UUID -> !link.licenseUrl.isNullOrBlank()
            else -> false
        }

    private fun isUnsupportedDrm(link: ExtractorLink): Boolean =
        link is DrmExtractorLink && !isSupportedDrm(link)

    private fun drmInfoOf(link: ExtractorLink): ZaynPlayer.DrmInfo? =
        if (link is DrmExtractorLink && isSupportedDrm(link)) {
            ZaynPlayer.DrmInfo(
                kid = link.kid,
                key = link.key,
                uuid = link.uuid,
                kty = link.kty,
                licenseUrl = link.licenseUrl,
                keyRequestParameters = link.keyRequestParameters,
            )
        } else {
            null
        }

    /** (v2.1.74 all-video-types audit) Effective stream type:
     * providers mislabel types (VIDEO on a .m3u8 URL, M3U8 on a
     * .mp4), and the player forces mime from the type, so a
     * mislabelled manifest/direct link failed outright. A clear
     * URL extension wins; extensionless URLs keep the declared
     * type (the only signal left). */
    private fun effectiveLinkType(link: ExtractorLink): ExtractorLinkType {
        val path = link.url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".m3u8") -> ExtractorLinkType.M3U8
            path.endsWith(".mpd") -> ExtractorLinkType.DASH
            path.endsWith(".mp4") || path.endsWith(".mkv") ||
                path.endsWith(".webm") || path.endsWith(".mov") ||
                path.endsWith(".avi") || path.endsWith(".ts") ||
                path.endsWith(".m4v") || path.endsWith(".3gp") ->
                ExtractorLinkType.VIDEO
            else -> link.type
        }
    }

    /** A link worth starting the early-play grace for: a real stream
     * type or stream URL, never unsupported DRM, never a
     * torrent/magnet, never an obvious web page / text file. */
    private fun isPlausiblyPlayable(link: ExtractorLink): Boolean {
        if (isUnsupportedDrm(link)) return false
        if (link.type == ExtractorLinkType.TORRENT ||
            link.type == ExtractorLinkType.MAGNET
        ) return false
        val path = link.url.substringBefore('?').substringBefore('#').lowercase()
        if (path.endsWith(".txt") || path.endsWith(".html") ||
            path.endsWith(".htm")
        ) return false
        val effective = effectiveLinkType(link)
        return effective == ExtractorLinkType.M3U8 ||
            effective == ExtractorLinkType.DASH ||
            effective == ExtractorLinkType.VIDEO
    }

    private suspend fun loadLinksEarly(
        api: MainAPI,
        data: String,
        foundLinks: MutableList<ExtractorLink>,
        subtitleCallback: (SubtitleFile) -> Unit,
        graceMs: Long = 700L,
        // (v2.2.7) Mirror providers: no 700 ms early-cancel.
        mirror: Boolean = false,
        // (v2.6.4 fast-play) Auto-play only: once enough servers
        // at/below the selected quality are in hand, return and
        // let this same loadLinks keep collecting in background.
        fastPlay: Boolean = false,
        providerName: String = "",
        cacheKey: String = "",
        liveSubs: MutableList<SubtitleFile> =
            java.util.Collections.synchronizedList(mutableListOf()),
        // Download-options streaming: snapshot of links in hand
        // as they arrive, so the sheet paints usable servers
        // immediately instead of after full collection/grace.
        onSnapshot: ((List<ExtractorLink>) -> Unit)? = null,
        callback: (ExtractorLink) -> Unit,
    ): EarlyLoadLinksResult {
        // Callback gate: closed before EVERY return path, so a late
        // extractor callback can never mutate foundLinks/foundSubs
        // after the caller has snapshotted them. The gate check and
        // the callback run under the foundLinks monitor (the same
        // monitor the caller's synchronizedList add and snapshot use),
        // and closing takes that monitor too — no callback can slip
        // between the check and the add.
        // (v2.11.2 F11) Generous collection caps at the callback:
        // a provider/extractor emitting unbounded links/subs grew
        // memory without limit. 512 links / 128 subtitles is far
        // above any real server list; Hindi-first/fast-play and
        // manual completeness inside the cap are unchanged.
        val closed = AtomicBoolean(false)
        fun closeGate() {
            synchronized(foundLinks) { closed.set(true) }
        }
        // Child of the caller's job (NOT detached, NOT supervisorScope):
        // outer timeout / user exit cancels the extractor, but returning
        // early never waits for a plugin stuck in a blocking call.
        // (v2.6.4 fast-play) Auto-play runs it on bridgeScope so the
        // threshold handoff can outlive this resolve; every non-handoff
        // return path below still cancels it explicitly (finally), and
        // a handed-off job is bounded by its own timeout wrapper and
        // cancelled on new play / session end by the watcher.
        var handedOff = false
        val job = if (fastPlay) {
            bridgeScope.async(kotlinx.coroutines.Dispatchers.IO) {
                // (v2.8.9) Background collection keeps the same
                // killer passthrough as the foreground resolve:
                // the wrapper depth dropped when resolveLinks
                // returned, so the handed-off mirror loadLinks
                // suddenly ran through the base killer (cookie
                // replay / clearance expiry) mid-collection.
                CloudflareKiller.withLinkResolve(pluginOwnBypass = mirror) {
                withTimeout(150_000L) {
                    APIRepository(api).loadLinks(
                        data,
                        false,
                        { s -> synchronized(foundLinks) { if (!closed.get() && liveSubs.size < 128) subtitleCallback(s) } },
                        { l -> synchronized(foundLinks) { if (!closed.get() && foundLinks.size < 512) callback(l) } },
                    )
                }
                }
            }
        } else CoroutineScope(currentCoroutineContext()).async {
            APIRepository(api).loadLinks(
                data,
                false,
                { s -> synchronized(foundLinks) { if (!closed.get() && liveSubs.size < 128) subtitleCallback(s) } },
                { l -> synchronized(foundLinks) { if (!closed.get() && foundLinks.size < 512) callback(l) } },
            )
        }
        // (v2.11.2) Fast-play settings read once, not per 100 ms
        // poll (each read parses the stored wrapper JSON).
        val fastCapSetting = qualityValue(store.getSettingString("res", "1080p"))
        val fastAudioPrefs = listOfNotNull(
            audioCodeOf(store.getSettingString("audio1", "हिन्दी")),
            audioCodeOf(store.getSettingString("audio2", "বাংলা")),
            audioCodeOf(store.getSettingString("audio3", "English")),
        ).toSet()
        try {
            var firstPlayableAtMs = 0L
            var firstExactAtMs = 0L
            var lastNewLinkAtMs = 0L
            var lastDistinctCount = 0
            while (!job.isCompleted) {
                // (v2.1.87 playback audit) Duplicates inflated the
                // count and ended collection early with one real
                // mirror repeated: count DISTINCT urls only.
                val playable = synchronized(foundLinks) {
                    foundLinks.filter { isPlausiblyPlayable(it) }
                        .distinctBy { linkIdentityKey(it) }
                }
                val playableCount = playable.size
                if (playableCount > lastDistinctCount) {
                    lastDistinctCount = playableCount
                    lastNewLinkAtMs = System.currentTimeMillis()
                    onSnapshot?.invoke(playable)
                }
                if (playableCount > 0) {
                    val now = System.currentTimeMillis()
                    if (firstPlayableAtMs == 0L) firstPlayableAtMs = now
                    // (v2.1.46 fast play) The fixed 3.5 s grace was
                    // paid on EVERY play whose provider kept working
                    // after emitting links — click, wait, wait, play.
                    // Alternatives that arrive in the first burst are
                    // enough for ranking: 3+ playable links after
                    // 400 ms, or 700 ms at most (manual server list /
                    // download keep the long grace via graceMs).
                    // (v2.1.82 HDHub4U) Direct-file providers
                    // (HDHub4U/HubCloud family) emit mirrors quality
                    // by quality, and the FIRST burst is often only
                    // dead servers (live-checked 2026-12-18:
                    // FuckingFast 403 Cloudflare, GP-DL 429,
                    // Pixeldrain 404) while working mirrors
                    // (FSL/Mega/Buzz) arrive seconds later from the
                    // next qualities. Cancelling at 700 ms kept only
                    // the dead burst, so every probe skipped and the
                    // play failed. When NO manifest link is in hand,
                    // collect until 10 playable links or 4 s —
                    // manifest providers keep the fast grace exactly.
                    // (v2.1.87 playback audit) Fast manifest grace
                    // only for a REAL manifest URL: a direct file
                    // mislabelled M3U8 (extensionless) collapsed
                    // the mirror-collection window to 700 ms and
                    // truncated the working mirrors behind it.
                    val manifestCount = playable.count {
                        val path = it.url.substringBefore('?')
                            .substringBefore('#').lowercase()
                        path.endsWith(".m3u8") || path.endsWith(".mpd")
                    }
                    val hasManifest = manifestCount > 0
                    val directCount = playableCount - manifestCount
                    // (v2.6.2 4K) ONE manifest link must not flip
                    // a direct-file provider onto the 8 s
                    // manifest rule: 4K HDHUB-style providers
                    // emit direct mirrors quality by quality
                    // (working ones seconds after the dead first
                    // burst) plus an occasional manifest, and
                    // the manifest hard cap truncated collection
                    // before the working mirrors arrived.
                    val directCollection =
                        directCount > 0 && manifestCount <= 1
                    val elapsed = now - firstPlayableAtMs
                    // (v2.5.8 audit) graceMs is a FLOOR for the
                    // long-grace callers (manual server list /
                    // download 3.5 s, recovery 8 s): the old
                    // 3-links+400 ms manifest rule (and the
                    // direct-file count/quiet rules) cancelled
                    // the plugin long before their grace, so
                    // those lists were truncated to the first
                    // burst exactly like auto play. Auto play
                    // (700 ms) no longer cancels at 3 links +
                    // 400 ms either: it waits for a 900 ms quiet
                    // window after the last new link (the
                    // existing direct-file quiet value), capped
                    // at 4 s so a trickling provider cannot hold
                    // the play. A provider that simply finishes
                    // exits the loop at once — no added wait.
                    val longGrace = graceMs > 700L
                    val quietMs = now - lastNewLinkAtMs
                    // (v2.6.1) Every early-cancel now requires BOTH
                    // a minimum elapsed collection window AND a
                    // quiet period (mirror already did); the pure
                    // 8-distinct-count cancel and the pure elapsed
                    // caps are gone.
                    // (v2.6.2 4K) Direct-file collection is
                    // mirror-parity: collect to COMPLETION
                    // (CloudStream never cancels loadLinks),
                    // early-exit only on a quiet period. The
                    // v2.6.1 direct rules (3+ after 4 s + 1.5 s
                    // quiet, 12 s hard cap) still truncated
                    // working mirrors arriving after the dead
                    // first burst. The outer resolve leg budget
                    // still bounds a provider that never
                    // finishes. Manifest-dominant providers
                    // keep the manifest rule.
                    // (v2.6.3 audit) The quiet period is 3 s,
                    // not 8 s: 8 s of silence after the last
                    // new link was pure added play-start wait
                    // (ranked fallback + recovery still cover a
                    // dead first pick, and the partial subset
                    // is never cached). A SINGLE direct link
                    // may now early-play after the same 3 s
                    // quiet on the auto-play path; long-grace
                    // callers (manual server list / download /
                    // recovery) still need 2+ so their lists
                    // are not truncated to one mirror.
                    var cancelRule = ""
                    // (v2.6.4 fast-play, owner rule 2026-12-18)
                    // No skip button. Search FIRST for the set
                    // resolution (e.g. 1080p): the moment an
                    // exact-resolution server is in hand, play
                    // (safe mode: if it is alone, wait at most
                    // 800 ms for one backup at/below arriving
                    // imminently, never the full collection).
                    // If the set resolution does not arrive,
                    // lower servers count: 2 lower/unknown
                    // servers play after a brief exact-search
                    // window (1.5 s from first playable, or
                    // 800 ms quiet) so a missing exact
                    // resolution never hangs the play. A single
                    // lower server still plays via the quiet
                    // rules below. Above-cap links NEVER count
                    // (quality cap respected); unknown-quality
                    // manifest links count as lower/backup
                    // (player ABR cap still applies). Remaining
                    // servers keep loading in background and
                    // live-append for recovery/Sources. Auto
                    // quality (no cap): 2 playable servers play.
                    val fastCap = fastCapSetting
                    val exactCount = if (fastCap > 0) playable.count { it.quality == fastCap } else 0
                    val lowerCount = if (fastCap > 0) playable.count { l ->
                        (l.quality in 1 until fastCap) ||
                            l.quality <= 0 ||
                            l.quality == Qualities.Unknown.value
                    } else playableCount
                    val atOrBelow = exactCount + lowerCount
                    if (exactCount > 0 && firstExactAtMs == 0L) {
                        firstExactAtMs = now
                    }
                    val exactReady = exactCount >= 1 &&
                        (lowerCount >= 1 || now - firstExactAtMs >= 800L)
                    val lowerReady = exactCount == 0 && lowerCount >= 2 &&
                        (elapsed >= 1_500L || quietMs >= 800L)
                    val autoReady = fastCap <= 0 && playableCount >= 2
                    // (v2.11.2 language-aware fast-play) The
                    // threshold counted quality only: two
                    // wrong-language servers could trigger play
                    // before a preferred-language server arrived
                    // in background collection, and the
                    // no-switch rule kept the wrong pick. When
                    // EVERY link in hand is KNOWN non-preferred
                    // language (explicit language, none in
                    // audio1/2/3, none unknown), wait one extra
                    // bounded window (1.5 s quiet or 4 s elapsed)
                    // for a preferred/unknown link. Unknown or
                    // preferred in hand = trigger exactly as
                    // before, so providers without language
                    // hints never wait. No skip button, UI
                    // unchanged.
                    val allKnownNonPreferred = fastAudioPrefs.isNotEmpty() &&
                        playable.isNotEmpty() && playable.all { link ->
                            val audio = audioFromName(link.name)
                            audio != null && audio !in fastAudioPrefs
                        }
                    val languageWindowDone = !allKnownNonPreferred ||
                        quietMs >= 1_500L || elapsed >= 4_000L
                    val fastDone = fastPlay && !longGrace &&
                        languageWindowDone &&
                        (exactReady || lowerReady || autoReady)
                    if (fastDone) cancelRule = when {
                        exactReady -> "fast-play-threshold-exact"
                        lowerReady -> "fast-play-threshold-lower"
                        else -> "fast-play-threshold-auto"
                    }
                    val graceDone = fastDone || if (mirror) {
                        // (v2.2.7) CNC Verse intermittent: the
                        // 700 ms manifest grace cancelled the
                        // plugin mid-burst, keeping a partial
                        // first burst and killing the stages
                        // still minting working links — same
                        // title played or stuck by timing.
                        // (v2.3.0) The 2 s quiet cancel still
                        // truncated: a plugin that emits ONE link
                        // then spends >2 s in the next stage was
                        // cancelled mid-burst, leaving the single
                        // (often dead) link from the owner log.
                        // CloudStream never cancels loadLinks.
                        // Now: collect to completion; early-exit
                        // only with 2+ distinct links in hand AND
                        // a quiet period (8 s until v2.6.2, 3 s
                        // from v2.6.3). A single mirror link is
                        // still never a reason to cancel the
                        // plugin (it is often the dead one).
                        (playableCount >= 2 && quietMs >= 3_000L).also {
                            if (it) cancelRule = "mirror-quiet"
                        }
                    } else if (directCollection) {
                        // (v2.6.2) Mirror-parity direct collect:
                        // completion, or links + quiet period.
                        // No elapsed hard cap, no count-only
                        // cancel. (v2.6.3) Quiet 8 s -> 3 s;
                        // auto-play may early-play on a single
                        // direct link after that quiet, long-
                        // grace callers still need 2+.
                        ((playableCount >= 2 ||
                            (playableCount >= 1 && !longGrace)) &&
                            quietMs >= 3_000L).also {
                            if (it) cancelRule = "direct-quiet-3s"
                        }
                    } else if (hasManifest) {
                        if (longGrace) {
                            ((elapsed >= graceMs && quietMs >= 900L).also {
                                if (it) cancelRule = "manifest-long-grace-quiet"
                            }) || (elapsed >= graceMs + 4_000L).also {
                                if (it && cancelRule.isEmpty()) cancelRule = "manifest-long-grace-hard-cap"
                            }
                        } else {
                            ((elapsed >= 1_200L && quietMs >= 900L).also {
                                if (it) cancelRule = "manifest-quiet"
                            }) || (elapsed >= 8_000L).also {
                                if (it && cancelRule.isEmpty()) cancelRule = "manifest-hard-cap"
                            }
                        }
                    } else {
                        // No playable classification left (cannot
                        // happen: playableCount > 0 here and every
                        // playable link is manifest or direct):
                        // mirror-parity collect as the safe rule.
                        (playableCount >= 2 && quietMs >= 3_000L).also {
                            if (it) cancelRule = "direct-quiet-3s"
                        }
                    }
                    if (graceDone) {
                        if (fastPlay && !longGrace) {
                            // Hand the SAME job off: gate stays
                            // OPEN so late callbacks keep appending
                            // to foundLinks/foundSubs; the watcher
                            // in playInternal appends new servers
                            // to the live session + Sources list.
                            handedOff = true
                            val bg = BackgroundCollection(
                                job, foundLinks, liveSubs,
                                api, providerName, cacheKey,
                            )
                            EngineLogger.log("bridge", "fast-play threshold: playing now, remaining servers keep loading in background rule=$cancelRule count=$playableCount exact=$exactCount lower=$lowerCount atOrBelow=$atOrBelow cap=$fastCap elapsedMs=$elapsed provider=$providerName")
                            return EarlyLoadLinksResult(
                                APIRepository.LoadLinksResult(true, null),
                                earlyPartial = true,
                                background = bg,
                            )
                        }
                        closeGate()
                        job.cancel()
                        // Bounded join: give the extractor a moment to
                        // actually stop (so a retry never overlaps it),
                        // but never hang the play on a plugin stuck in
                        // a blocking call — the gate already makes its
                        // late callbacks harmless.
                        val joined = withTimeoutOrNull(700L) { job.join() } != null
                        EngineLogger.log("bridge", "loadLinks early-play: links in hand, remaining extractor work cancelled joined=$joined count=$playableCount elapsedMs=$elapsed quietMs=$quietMs rule=$cancelRule mirror=$mirror manifest=$hasManifest manifestCount=$manifestCount directCount=$directCount")
                        return EarlyLoadLinksResult(
                            APIRepository.LoadLinksResult(true, null),
                            earlyPartial = true,
                        )
                    }
                }
                delay(100)
            }
            val awaited = job.await()
            // (v2.1.55) A provider returning false with no error and
            // zero links was invisible in the log (Castle TV: P4
            // category=no_links errorClass=-, no failure line at
            // all). Name it, so the next log proves which leg died.
            if (!awaited.ok && awaited.error == null) {
                EngineLogger.log("bridge", "loadLinks returned false with no error links=${synchronized(foundLinks) { foundLinks.size }}")
            }
            return EarlyLoadLinksResult(awaited, earlyPartial = false)
        } finally {
            // Outer timeout / user exit: close the gate and cancel the
            // child (parent cancellation already propagates through
            // supervisorScope; this makes the stop explicit and covers
            // the early-return path too).
            if (!handedOff) {
                closeGate()
                if (!job.isCompleted) job.cancel()
            }
        }
    }

    // (v2.1.97) Link resolution is the one context where a bare
    // Cloudflare 403 must trigger the WebView bypass for
    // providers that rely on the host killer. Feed/details/
    // poster traffic outside this wrapper keeps strict
    // marker-only detection (v2.1.94), so content and posters
    // can never be starved by solves.
    // (v2.2.0) CNC mirror family is the exception: the plugin
    // runs its own bypass and CloudStream's base client has no
    // killer intercepting it, so those resolves pass through
    // untouched (pluginOwnBypass) — see CloudflareKiller.
    private suspend fun resolveLinks(
        params: JSONObject,
        repoId: String? = null,
        graceMs: Long = 700L,
        background: Boolean = false,
        bypassLinksCache: Boolean = false,
        fastPlay: Boolean = false,
        onSnapshot: ((List<ExtractorLink>) -> Unit)? = null,
        bypassWarmSlot: Boolean = false,
    ): Pair<ResolvedLinks?, String?> =
        CloudflareKiller.withLinkResolve(
            pluginOwnBypass = isMirrorParams(params),
        ) {
            resolveLinksInner(params, repoId, graceMs, background, bypassLinksCache, fastPlay, onSnapshot, bypassWarmSlot)
        }

    private suspend fun resolveLinksInner(
        params: JSONObject,
        repoId: String? = null,
        graceMs: Long = 700L,
        background: Boolean = false,
        bypassLinksCache: Boolean = false,
        fastPlay: Boolean = false,
        onSnapshot: ((List<ExtractorLink>) -> Unit)? = null,
        bypassWarmSlot: Boolean = false,
    ): Pair<ResolvedLinks?, String?> {
        // (v2.1.74) Consume the details link-prefetch slot when it
        // matches this resolve; a mismatched/expired slot is
        // cancelled so background work never competes with play.
        if (!background) {
            val slot = linkPrefetchSlot
            if (slot != null) {
                val wantKey = linkPrefetchKey(params)
                // (v2.4.3 owner Netflix log 2026-12-18 13:28) The
                // slot missed and foreground ran a SECOND loadLinks
                // concurrently with the warm (warm done 13:28:05
                // links=1 discarded, foreground done 13:28:13
                // links=1, manifest then never started). Exact-key
                // identity included the ep LABEL: warm and play can
                // carry the same loadLinks data under different ep
                // labels (movie warm ep="" vs play ep key, resume
                // vs first-episode label), and the miss silently
                // re-minted. The data hash IS the loadLinks input
                // identity — same provider + same data hash is the
                // same play target whatever the ep label says.
                val wantData = params.str("episodeData", "")
                    .ifBlank { params.str("data", "") }
                val dataHashMatches = wantData.isNotBlank() &&
                    params.str("providerName", "") == slot.providerName &&
                    repoIdentityMatches(params.str("repoId", ""), slot.repoId) &&
                    sha256Hex16(wantData) == slot.key.substringAfterLast('|')
                // Recovery bypass: never consume the warm
                // mint (it predates the failure); the
                // mismatch path below joins-and-discards a
                // same-provider warm so loadLinks never races.
                val matches = if (bypassWarmSlot) {
                    false
                } else if (wantKey != null) {
                    wantKey == slot.key || dataHashMatches
                } else {
                    // No data in hand (fresh-load play): same
                    // provider + page + episode identity only.
                    params.str("providerName", "") == slot.providerName &&
                        repoIdentityMatches(params.str("repoId", ""), slot.repoId) &&
                        params.str("url", "").isNotBlank() &&
                        params.str("url", "") == slot.url &&
                        params.str("ep", "") == slot.ep
                }
                val fresh = slot.isFresh(System.currentTimeMillis())
                linkPrefetchSlot = null
                if (matches && fresh) {
                    val prefetched = try {
                        // (v2.1.92) Never wait unbounded on background
                        // prefetch (owner log: 45-63 s at 90%): 8 s,
                        // then cancel it and resolve fresh foreground.
                        // (v2.3.0) Mirror warm IS the play's one
                        // loadLinks (CloudStream parity): join it
                        // fully instead of cancelling at 45 s and
                        // minting a second time. Bounded by the
                        // 120 s mirror leg / 180 s play budget.
                        val mirrorWait = isMirrorProviderName(slot.providerName)
                        val r = withTimeoutOrNull(if (mirrorWait) 120_000L else 8_000L) { slot.deferred.await() }
                        if (r == null) slot.deferred.cancel()
                        r
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        null
                    }
                    val pre = prefetched?.first
                    // (v2.5.8 audit) Link age from warm
                    // completion (when the links were minted),
                    // not from slot creation.
                    val preAgeMs = slot.ageMs(System.currentTimeMillis())
                    // (v2.1.87 playback audit) A PARTIAL prefetch is
                    // the early dead burst, and signed links age
                    // out: consuming either stale sent play to
                    // mirrors that were already dead. Fresh partial
                    // (<20 s, unsigned) still wins on speed.
                    // (v2.3.0) Mirror slot links are the play's only
                    // mint: discarding them at 60 s forced the
                    // second loadLinks this round removes. They
                    // stay consumable for the slot's 150 s TTL; an
                    // expired token is handled by recovery's
                    // fresh-token re-resolve.
                    val mirrorSlot = isMirrorProviderName(slot.providerName)
                    // (v2.8.9) A signed mirror slot older than
                    // 90 s is stale (token ageing): resolve
                    // fresh instead of playing a dead token.
                    val mirrorSignedStale = pre != null && mirrorSlot &&
                        preAgeMs > 90_000L && pre.links.any {
                            ZaynHeaderManager.isSignedUrl(it.url)
                        }
                    val preStale = mirrorSignedStale || (pre != null && !mirrorSlot && (
                        (pre.partial && preAgeMs > 20_000L) ||
                            (preAgeMs > 60_000L && pre.links.any {
                                ZaynHeaderManager.isSignedUrl(it.url)
                            })
                        ))
                    if (pre != null && pre.links.isNotEmpty() && !preStale) {
                        EngineLogger.log("bridge", "link prefetch consumed provider=${slot.providerName} links=${pre.links.size} partial=${pre.partial} ageMs=$preAgeMs")
                        return pre.copy(fromWarmSlot = true) to prefetched?.second
                    }
                    if (preStale) {
                        EngineLogger.log("bridge", "link prefetch stale (partial/signed ageMs=$preAgeMs) — resolving fresh provider=${slot.providerName}")
                    }
                    EngineLogger.log("bridge", "link prefetch empty — resolving fresh provider=${slot.providerName}")
                } else {
                    // (v2.4.3) Mismatch is no longer silent, and a
                    // same-provider warm is JOINED, never raced:
                    // cancelling the deferred does not stop a
                    // blocking plugin loadLinks (owner log: warm
                    // completed links=1 three seconds after the
                    // "cancel"), so foreground minting in parallel
                    // is two concurrent loadLinks against one
                    // provider — the exact competition v2.1.43
                    // banned, plus a second token mint. Wait for
                    // the warm to finish (bounded by the mirror
                    // leg), discard its links, then resolve once.
                    val sameProvider =
                        params.str("providerName", "") == slot.providerName &&
                            repoIdentityMatches(
                                params.str("repoId", ""), slot.repoId,
                            )
                    EngineLogger.log(
                        "bridge",
                        "link prefetch mismatch provider=${slot.providerName} " +
                            "sameProvider=$sameProvider fresh=$fresh " +
                            "dataHashMatch=$dataHashMatches " +
                            "slotEp=${slot.ep} wantEp=${params.str("ep", "")} bypassWarmSlot=$bypassWarmSlot — " +
                            if (sameProvider) "joining warm before foreground resolve"
                            else "cancelling warm",
                    )
                    if (sameProvider && !slot.deferred.isCompleted) {
                        val joinT0 = System.currentTimeMillis()
                        val joinedWarm = try {
                            withTimeoutOrNull(
                                if (isMirrorProviderName(slot.providerName)) 120_000L else 8_000L,
                            ) { slot.deferred.await() } != null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            true
                        }
                        if (!joinedWarm) slot.deferred.cancel()
                        EngineLogger.log(
                            "bridge",
                            "link prefetch warm joined provider=${slot.providerName} " +
                                "joined=$joinedWarm waitMs=${System.currentTimeMillis() - joinT0}",
                        )
                    } else if (!sameProvider) {
                        slot.deferred.cancel()
                    }
                }
            }
        }
        // (v2.1.43) A real link resolution supersedes background
        // warming: two concurrent loadLinks calls against the same
        // provider (mirror probe / extractor stages) competed for the
        // same server and could push the play past its timeout into
        // the long-wait-then-error the owner reported on some
        // providers. Stop the warm job; this call does the work once.
        // (v2.1.43 audit) Cancel AND bounded-join: cancel alone let
        // the warm loadLinks keep running into this resolution (the
        // exact competition this was meant to stop) until it noticed.
        // The join is bounded so a warm job stuck in a blocking plugin
        // call can never hang the play.
        // (v2.4.3) Orphan warm: slot already taken/nulled (an
        // earlier foreground resolve or player stop) while the
        // warm loadLinks still runs. Same provider => join it
        // before minting again; never two concurrent loadLinks
        // against one provider. Matched/mismatched slot paths
        // above already awaited it, so this only fires when
        // the slot was gone.
        if (!background) {
            val orphan = warmDeferred
            if (orphan != null && !orphan.isCompleted &&
                warmProviderName.isNotBlank() &&
                warmProviderName == params.str("providerName", "") &&
                repoIdentityMatches(params.str("repoId", ""), warmRepoId)
            ) {
                val joinT0 = System.currentTimeMillis()
                EngineLogger.log(
                    "bridge",
                    "link prefetch orphan warm — joining before foreground " +
                        "resolve provider=$warmProviderName",
                )
                val joinedOrphan = try {
                    withTimeoutOrNull(
                        if (isMirrorProviderName(warmProviderName)) 120_000L else 8_000L,
                    ) { orphan.await() } != null
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    true
                }
                if (!joinedOrphan) orphan.cancel()
                EngineLogger.log(
                    "bridge",
                    "link prefetch orphan warm joined provider=$warmProviderName " +
                        "joined=$joinedOrphan waitMs=${System.currentTimeMillis() - joinT0}",
                )
            }
        }
        // (v2.4.3) Legacy warm job only: the slot warm has no
        // warmLinksJob, so the old condition logged a false
        // "warmLinks cancelled joined=true" while the slot warm
        // kept running into the foreground resolve (owner log
        // 2026-12-18 13:28). Slot warm is consumed/joined above.
        if (!background && warmLinksJob?.isActive == true) {
            val warm = warmLinksJob
            warm?.cancel()
            val joined = warm == null ||
                withTimeoutOrNull(2_000L) { warm.join() } != null
            EngineLogger.log("bridge", "warmLinks cancelled — real link resolution started joined=$joined")
        }
        val providerName = params.str("providerName", "")
        // (audit P1 #15) Repo-scoped when the caller sends repoId
        // (links dispatch passes it); null keeps the global fallback
        // for play / downloadStart, which do not send one.
        val repoIdEff = repoId ?: params.str("repoId", "").ifBlank { null }
        // (v2.1.64 MovieBox) Play leg parity: feed/search/details
        // resolve via resolveApiWithLoad (on-demand plugin load +
        // plugin-name fallback) and honour repoId; play used bare
        // resolveApi and dropped the repoId buildPlayParams sent, so
        // an unloaded/plugin-named/wrong-repo provider showed content
        // everywhere yet failed only at play (provider_not_found).
        val api = resolveApiWithLoad(repoIdEff, providerName) ?: return null to "provider_not_found"
        // (v2.5.8 audit) Anchor the resolve deadline AFTER the
        // plugin load: it used to start before resolveApiWithLoad,
        // so a cold plugin load ate the whole budget and legMs()
        // could shrink to ~1 ms before loadLinks even ran.
        val resolveStartMs = System.currentTimeMillis()
        var resolvedApi: MainAPI = api
        // (v1.0.23 D) Cold-probe classification (TRACE-1.0.23-LOADLINKS
        // §2a/§8.3): for a CNC mirror provider with no fresh cached API
        // base, a timeout means the play died inside the provider's
        // mirror-probe loop before anything was cached — a distinct
        // cause from a generic timeout. Read once, at play start.
        val coldProbe = isMirror(api, providerName) && isMirrorApiBaseCold()
        if (mirrorDiag(providerName)) EngineLogger.log("bridge", "mirror resolve start provider=$providerName coldProbe=$coldProbe")
        // (v1.0.13 P2-C P1) Provider Loaded.
        providerDiag("P1", "Provider Loaded", "provider=$providerName", providerName)
        // (v2.1.74) TOTAL resolve deadline, scaling with the
        // timeout setting: default 30 s setting -> 45 s total for
        // ALL legs combined (the old per-leg timeouts stacked to
        // many minutes). Every leg below is capped by the
        // remaining budget via legMs().
        val settingSecEarly = parseSeconds(store.getSettingString("timeout", "30s"))
        val mirror = isMirror(api, providerName)
        // CloudStream parity for mirror: no fast-play early
        // start while loadLinks keeps minting in background
        // (concurrent plugin traffic can rotate the session
        // the playing link was minted under; CloudStream
        // collects, then plays). Mirror collection rules in
        // loadLinksEarly still bound the wait.
        val effectiveFastPlay = fastPlay && !mirror
        // (v2.1.98) Mirror foreground budget must cover the whole
        // job in ONE leg. Owner log v2.1.97: api base was cached
        // (<24 h) so coldProbe was false and the play got the
        // generic 30 s leg / 45 s deadline — links=0 at 45 s
        // every time. Background warming that used to absorb
        // this is OFF (v2.1.95 owner order).
        // (v2.2.0) CloudStream gives loadLinks one uninterrupted
        // 120 s inner timeout with no leg/deadline/retry caps.
        // Zayn's 60 s leg still cut the plugin's own sequential
        // mirror probe + bypass + otp/player stages in half, so
        // the mirror leg floor is now 100 s inside a 150 s
        // resolve deadline (outer play budget raised to match
        // in playBudgetMs / dispatch caps).
        // (v2.3.0) Leg floor 100 -> 120 s = CloudStream's exact
        // inner timeout; a cold chain CloudStream lets finish at
        // 110 s died here with zero links. Background mirror
        // (the Details warm slot, now consumed by Play) gets the
        // same 150 s deadline as foreground.
        // (v2.6.1) The 120 s leg floor now covers EVERY foreground
        // resolve, not only mirror: upstream gives loadLinks one
        // uninterrupted 120 s, while a direct-file scraper here
        // got the 30 s setting as its leg inside a 45 s deadline
        // and was cancelled mid-scrape, then restarted by the
        // bounded retry — burning the same hosts twice. The user
        // timeout setting stays a floor-raiser (a larger setting
        // still wins); the default 30 s no longer cuts a direct
        // scraper at 30 s. Background warm keeps its short bound
        // (it must never compete with foreground; an empty warm
        // resolves fresh in the foreground at the full budget).
        val timeoutSecEarly = params.optInt("timeoutSec", settingSecEarly).coerceIn(1, 300)
            .let { if (background && !mirror) minOf(it, 15) else maxOf(it, 120) }
        val resolveDeadlineAtMs = resolveStartMs +
            (timeoutSecEarly * 1_500L).coerceIn(10_000L, 450_000L)
                .let { if (background && !mirror) minOf(it, 20_000L) else maxOf(it, 150_000L) }
        fun legMs(): Long = minOf(
            timeoutSecEarly * 1000L,
            resolveDeadlineAtMs - System.currentTimeMillis(),
        ).coerceAtLeast(1L)
        val data = withTimeoutOrNull(legMs()) { resolveLinkData(params, api) }
            ?: return null to "no_data"
        // (v1.0.28 D-F3) Short-TTL cache: links() populated this entry
        // <60 s ago for the same provider + data — reuse it instead of
        // running loadLinks a third time for the same play.
        // (v2.1.29 E-34) Repo-scoped cache key.
        // (v2.1.43 season fix) Episode identity rides in the cache
        // key too: a provider whose episode data string is identical
        // across seasons must not serve season 1's links for
        // season 4 inside the TTL.
        val linksCacheKey = "${repoIdEff ?: ""}|$providerName|" +
            "${params.str("ep", "")}|${sha256Hex16(data)}"
        // (v2.4.6 SonyLIV 502 log 2026-12-18 14:03) Recovery's
        // "fresh re-resolve" hit this 60 s cache and got back
        // the identical dead link (log: fresh-resolve ->
        // resolveLinks cache hit -> same .mpd -> no playable
        // link), and a manual Retry inside the TTL replayed it
        // again. A bypass resolve (recovery, or a new play for
        // a title with a recently failed URL) evicts the entry
        // and mints for real; the fresh result re-populates
        // the cache below on success.
        if (bypassLinksCache) {
            resolvedLinksCache.remove(linksCacheKey)
            EngineLogger.log("bridge", "resolveLinks cache bypass (fresh resolve) provider=$providerName")
        } else {
            resolvedLinksCache[linksCacheKey]?.let { entry ->
                if (System.currentTimeMillis() - entry.atMs < 60_000) {
                    EngineLogger.log("bridge", "resolveLinks cache hit provider=$providerName")
                    return entry.resolved to null
                } else {
                    resolvedLinksCache.remove(linksCacheKey)
                }
            }
        }
        val dataSource = when {
            params.str("episodeData", "").isNotBlank() -> "episodeData"
            params.str("data", "").isNotBlank() -> "data"
            else -> "fresh"
        }
        var playTitle = params.str("title", "")
        // (v2.8.9) Blank-title repair: a CNC card whose name
        // never healed reached loadLinks with title="" and
        // {"id"} data; normalizeLoadData rightly refuses to
        // inject a blank, so the plugin died on
        // MissingKotlinParameterException("title") and play
        // returned zero links. Fetch the REAL title from the
        // plugin's own backend (post.php, ~0.5 s) before
        // loadLinks; non-CNC / already-titled plays skip it.
        if (playTitle.isBlank() && mirror) {
            val idData = params.str("episodeData", "")
                .ifBlank { params.str("data", "") }
                .ifBlank { params.str("url", "") }
            val repaired = try {
                withTimeoutOrNull(7_000L) {
                    CncTitleResolver.titleForNames(
                        providerName, api.name, idData,
                        params.str("poster", ""),
                    )
                } ?: ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ""
            }
            if (repaired.isNotBlank()) {
                playTitle = repaired
                EngineLogger.log("bridge", "play title repaired from CNC backend provider=$providerName")
            }
        }
        val pageUrl = params.str("episodeUrl", "").ifBlank { params.str("url", "") }
        // (v1.0.13 P2-C P2) LoadData Completed. (v1.0.22 D ITEM 10 /
        // spec §5) P2 now also records the validation inputs — data
        // source, title presence and URL presence — so the
        // "shape=id / titlePresent=false" signature is visible here
        // instead of being inferred from a later line.
        providerDiag("P2", "LoadData Completed", "shape=${loadDataShape(data)} kind=${loadDataKind(data)} len=${data.length} source=$dataSource titlePresent=${playTitle.isNotBlank()} urlPresent=${pageUrl.isNotBlank()}", providerName)
        val timeoutSec = timeoutSecEarly
        // (v2.1.29 E-02) Callbacks may fire from plugin threads.
        val foundLinks = java.util.Collections.synchronizedList(mutableListOf<ExtractorLink>())
        val foundSubs = java.util.Collections.synchronizedList(mutableListOf<SubtitleFile>())
        var partial = false
        var timedOut = false
        var linksError: String? = null
        var loadLinksOk = false
        // (v1.0.14 C11) How many loadLinks attempts actually ran (0/1/2):
        // P4 logs it so "loadLinks never ran" is visible without
        // inferring it from absent lines.
        var loadLinksAttempts = 0
        // (v2.1.64) A fallback-leg timeout is recorded here, not in
        // timedOut: timedOut gates the remaining legs, so one slow
        // leg must not cancel the legs that could still play.
        var legTimedOut = false
        var bgCollection: BackgroundCollection? = null
        // (v1.0.13 P2-A) Universal data adapter: normalize Id JSON to
        // LoadData JSON BEFORE loadLinks (see normalizeLoadData) — the
        // Id-parse runs before any fresh load, so a fresh load returning
        // the SAME title-less data can no longer kill the play
        // (INVESTIGATION-4 §4.4 fallback gap).
        val normalized = normalizeLoadData(data, playTitle)
        if (normalized != null) {
            EngineLogger.log("bridge", "loadData normalized shape=id source=$dataSource titlePresent=${playTitle.isNotBlank()}")
        }
        // Data that is not JSON at all (a plain URL) is never passed to
        // loadLinks as a raw URL (v1.0.5 E1) — it goes to the fresh-load
        // path below instead. When no fresh-load path exists (no page URL
        // at all) the direct attempt stays as the last resort.
        val skipDirectLoadLinks = normalized == null && !isJsonObject(data) && pageUrl.isNotBlank()
        if (skipDirectLoadLinks) {
            EngineLogger.log("bridge", "loadData non-JSON data — skipping direct loadLinks, using fresh-load path shape=${loadDataShape(data)} source=$dataSource")
        }
        val dataForLinks = normalized ?: data
        try {
            withTimeout(legMs()) {
                // (v0.2.9) Fix C: loadLinks now returns its cause.
                if (!skipDirectLoadLinks) {
                    loadLinksAttempts++
                    val early = loadLinksEarly(api, dataForLinks, foundLinks, { s -> foundSubs += s }, graceMs, mirror, effectiveFastPlay, providerName, linksCacheKey, liveSubs = foundSubs, onSnapshot = onSnapshot) { l -> foundLinks += l }
                    val linksResult = early.result
                    if (linksResult.ok) {
                        loadLinksOk = true
                    } else {
                        partial = foundLinks.isEmpty()
                        linksError = linksResult.error
                        linksResult.error?.let { EngineLogger.log("bridge", "resolveLinks loadLinks failed: $it") }
                        if (isDeserializationError(linksError)) logDataShapeOnFailure(dataForLinks, dataSource)
                    }
                    // (v2.1.43 audit) Early-play subset is partial:
                    // honest in the links reply, never cached complete.
                    if (early.earlyPartial) partial = true
                            early.background?.let { bgCollection = it }
                }
            }
        } catch (e: TimeoutCancellationException) {
            partial = true
            timedOut = true
        }
        // (v1.0.22 D ITEM 10 / spec §4) One bounded retry of the
        // DIRECT loadLinks attempt when it timed out with zero links:
        // a provider's loadLinks is several sequential network stages
        // (Netflix net52.cc: cached base resolution + player.php +
        // extractor resolution — The Mentalist S7 E1) and on a slow
        // link it can legitimately exceed one 30 s window while still
        // progressing. The retry gets ONE fresh withTimeout(timeoutSec)
        // window, the SAME data and callbacks, sequentially — never a
        // duplicate concurrent request. It runs only when timeoutSec
        // <= 30, so the worst case (30 + 30 = 60 s) still fits the JS
        // 'play' wait (90 s) and the JS 'links' waits (60 s). On
        // retry success the timeout flags are cleared so callers
        // report the links, not a stale timeout; on a second timeout
        // the honest timeout stands. No Thread.sleep, no unlimited
        // waiting, no invented data.
        // (v2.1.98) No identical retry for mirror providers: the
        // single 60 s leg already covers solve+probe, and a retry
        // only restarts the probe / blocks on the solve lock.
        // (v2.6.1) With the 120 s foreground leg floor this
        // identical-restart retry can no longer fire in the
        // foreground (timeoutSec is never <= 30 there): a leg that
        // already ran the full upstream budget is not restarted
        // against the same hosts. The guard stays for any future
        // short-leg caller.
        if (!background && !mirror && timedOut && foundLinks.isEmpty() && !loadLinksOk && timeoutSec <= 30 &&
            resolveDeadlineAtMs - System.currentTimeMillis() > 3_000L) {
            EngineLogger.log("bridge", "resolveLinks direct loadLinks timed out after ${timeoutSec}s — one bounded retry windowMs=${legMs()}")
            timedOut = false
            partial = false
            try {
                withTimeout(legMs()) {
                    if (!skipDirectLoadLinks) {
                        loadLinksAttempts++
                        val early = loadLinksEarly(api, dataForLinks, foundLinks, { s -> foundSubs += s }, graceMs, mirror, effectiveFastPlay, providerName, linksCacheKey, liveSubs = foundSubs, onSnapshot = onSnapshot) { l -> foundLinks += l }
                        val retryResult = early.result
                        if (retryResult.ok) {
                            loadLinksOk = true
                            linksError = null
                        } else {
                            partial = foundLinks.isEmpty()
                            linksError = retryResult.error
                            retryResult.error?.let { EngineLogger.log("bridge", "resolveLinks retry loadLinks failed: $it") }
                            if (isDeserializationError(linksError)) logDataShapeOnFailure(dataForLinks, dataSource)
                        }
                        if (early.earlyPartial) partial = true
                            early.background?.let { bgCollection = it }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                partial = true
                timedOut = true
            }
        }
        // (v2.1.64 MovieBox regression) Non-JSON data (MovieBox
        // dataUrl shape): the RAW attempt is the proven working
        // path and must run FIRST, as it did before v2.1.55. The
        // v2.1.55 forced-fresh leg ran before it: an unbounded
        // forced load() could eat the whole play budget, and a
        // fresh-leg timeout set timedOut, which gated the raw
        // attempt off entirely — MovieBox stopped playing.
        if (skipDirectLoadLinks && foundLinks.isEmpty() && !timedOut) {
            EngineLogger.log("bridge", "resolveLinks raw-dataUrl attempt first — trying loadLinks(dataUrl)")
            try {
                withTimeout(legMs()) {
                    loadLinksAttempts++
                    val early = loadLinksEarly(api, dataForLinks, foundLinks, { s -> foundSubs += s }, graceMs, mirror, effectiveFastPlay, providerName, linksCacheKey, liveSubs = foundSubs, onSnapshot = onSnapshot) { l -> foundLinks += l }
                    val rawResult = early.result
                    if (rawResult.ok && foundLinks.isNotEmpty()) {
                        loadLinksOk = true
                        linksError = null
                    } else {
                        linksError = rawResult.error
                        rawResult.error?.let { EngineLogger.log("bridge", "resolveLinks raw loadLinks failed: $it") }
                    }
                    if (early.earlyPartial) partial = true
                            early.background?.let { bgCollection = it }
                }
            } catch (e: TimeoutCancellationException) {
                partial = true
                timedOut = true
            }
        }
        // (v1.0.6 D1) The provider's own LoadData JSON can be missing a
        // required field (Disney: MissingKotlinParameterException "title") —
        // the provider's load() produced it seconds earlier, so stale data
        // is not the cause. Fall back ONCE to a fresh load(url) ->
        // loadDataOf(resp) (for a series: the FIRST episode's data, which
        // normally carries a title) and retry loadLinks with that data. (v2.1.43 season fix: fresh data is the REQUESTED episode via episodeDataOf, not the first episode.)
        // (v1.0.13 P2-A) The fallback also runs when the direct loadLinks
        // was skipped for non-JSON data (skipDirectLoadLinks) — the fresh
        // load IS the path for that data.
        // (v2.1.55 Castle no_links) It also runs on ANY zero-link
        // outcome that did not time out — including loadLinks
        // returning false (or true) with zero links and no error,
        // which previously got no retry at all and reported a bare
        // no_links. And the fresh load FORCES a reload: the 10-minute
        // APIRepository cache otherwise returns the identical
        // response (owner log: P1->P2 in 6 ms, fresh data == data,
        // fallback skipped, raw attempt repeated the same dead
        // dataUrl three plays in a row), so an expired signed
        // dataUrl could never regenerate.
        val rateLimitedError = linksError?.let {
            it.contains("429") || it.contains("Too Many Requests", ignoreCase = true) ||
                it.contains("rate limit", ignoreCase = true)
        } == true
        // (v2.1.64 MovieBox) Never expand a rate-limited zero into
        // forced-load + fresh + pageUrl legs: each extra hit deepens
        // the 429 (MovieBoxIN is documented 429-prone, v2.1.45).
        val zeroLinkFailure = foundLinks.isEmpty() && !timedOut && !rateLimitedError && pageUrl.isNotBlank()
        // (v2.2.7) Mirror single-shot: a zero-link mirror resolve
        // used to restart loadLinks up to 4x (fresh-load, pageUrl,
        // family), each restart re-running the plugin's mirror
        // probe + own bypass inside a shrinking budget — the
        // intermittent stuck-loading. CloudStream runs loadLinks
        // once; so does a mirror provider here. Non-mirror
        // cascades are unchanged.
        // (v2.8.9) Mirror gets ONE fresh-load fallback on a
        // missing-title/deserialize/zero-link outcome (the
        // single-shot rule above still bars the pageUrl/family
        // cascade): fresh load() returns the provider's real
        // LoadData with title, which is exactly what the
        // blank-card play was missing.
        if (((linksError != null && isDeserializationError(linksError) && !timedOut) || (skipDirectLoadLinks && !timedOut && !rateLimitedError && foundLinks.isEmpty()) || zeroLinkFailure)) {
            if (pageUrl.isNotBlank()) {
                var freshData = try {
                    // (v2.1.64) Bounded by the stream timeout: the
                    // forced load previously had only the provider
                    // loadTimeout (default 120 s) and could starve
                    // every later leg of the play budget.
                    val loaded = withTimeoutOrNull(legMs()) {
                        APIRepository(api).load(pageUrl, forceReload = true)
                    }
                    val resp = (loaded as? Resource.Success<LoadResponse>)?.value
                    // (v2.6.0 owner-log diagnostic) The HDHub4U
                    // log showed freshPresent=false with no reason:
                    // load failure, empty episode list and blank
                    // episode data were indistinguishable. Name it.
                    if (resp == null) {
                        val why = if (loaded is Resource.Failure) {
                            redactUrlForLog(loaded.errorString)
                        } else {
                            "timeout-or-null"
                        }
                        EngineLogger.log("bridge", "resolveLinks forced fresh load failed why=$why")
                    } else {
                        val epCount = when (resp) {
                            is TvSeriesLoadResponse -> resp.episodes.size
                            is AnimeLoadResponse -> resp.episodes.values.sumOf { it.size }
                            else -> -1
                        }
                        EngineLogger.log("bridge", "resolveLinks forced fresh load ok type=${resp.type} episodes=$epCount")
                    }
                    // (v2.1.43 season fix) Exact requested episode,
                    // never loadDataOf's first-episode default.
                    if (resp != null) episodeDataOf(resp, params) else null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                val freshNormalizedPre = freshData?.let {
                    normalizeLoadData(it, playTitle)
                }
                if (freshData != null && freshData.isNotBlank() &&
                    (freshData != data ||
                        (freshNormalizedPre != null && freshNormalizedPre != data))
                ) {
                    if (skipDirectLoadLinks) {
                        EngineLogger.log("bridge", "resolveLinks non-JSON data — retrying loadLinks with fresh load() data")
                    } else if (linksError != null && isDeserializationError(linksError)) {
                        EngineLogger.log("bridge", "resolveLinks deserialization failure — retrying loadLinks with fresh load() data")
                    } else {
                        EngineLogger.log("bridge", "resolveLinks zero links — retrying loadLinks with forced fresh load() data")
                    }
                    // (v1.0.13 P2-A) The fresh data can be Id JSON too —
                    // normalize it before the retry, same as the direct data.
                    val freshNormalized = normalizeLoadData(freshData, playTitle)
                    if (freshNormalized != null) {
                        EngineLogger.log("bridge", "loadData normalized shape=id source=fresh titlePresent=${playTitle.isNotBlank()}")
                        freshData = freshNormalized
                    }
                    val retryLinks = java.util.Collections.synchronizedList(mutableListOf<ExtractorLink>())
                    val retrySubs = java.util.Collections.synchronizedList(mutableListOf<SubtitleFile>())
                    try {
                        withTimeout(legMs()) {
                            loadLinksAttempts++
                            val early = loadLinksEarly(api, freshData, retryLinks, { s -> retrySubs += s }, graceMs, mirror, effectiveFastPlay, providerName, linksCacheKey, liveSubs = retrySubs, onSnapshot = onSnapshot) { l -> retryLinks += l }
                            val retryResult = early.result
                            if (retryResult.ok && retryLinks.isNotEmpty()) {
                                synchronized(foundLinks) {
                                    foundLinks.clear()
                                    foundLinks += retryLinks.toList()
                                }
                                synchronized(foundSubs) {
                                    foundSubs.clear()
                                    foundSubs += retrySubs.toList()
                                }
                                partial = false
                                linksError = null
                                loadLinksOk = true
                            } else if (retryResult.ok) {
                                // (v2.1.55) Ok-but-empty fresh retry must
                                // never clear links already in hand.
                                EngineLogger.log("bridge", "resolveLinks fresh retry ok but zero links — keeping original result")
                            } else {
                                retryResult.error?.let { EngineLogger.log("bridge", "resolveLinks fallback loadLinks failed: $it") }
                                if (isDeserializationError(retryResult.error)) logDataShapeOnFailure(freshData, "fresh")
                            }
                            if (early.earlyPartial) partial = true
                            early.background?.let { bgCollection = it }
                        }
                    } catch (e: TimeoutCancellationException) {
                        partial = true
                        legTimedOut = true
                    }
                } else {
                    // (v2.1.55) Name the no-new-data outcome instead of
                    // silently falling through (the Castle log gap).
                    EngineLogger.log("bridge", "resolveLinks forced fresh load produced no new data sameAsData=${freshData == data} freshPresent=${!freshData.isNullOrBlank()}")
                }
            }
        }
        // (v1.0.14 C11) MovieBox shape: the direct attempt was skipped
        // for non-JSON data and the fresh-load fallback could not produce
        // different data (same dataUrl), so NO loadLinks attempt has run
        // at all — zero attempts by construction, hence links=0. Attempt
        // ONCE with the raw dataUrl itself (the V1.0.12 behaviour): the
        // provider's loadLinks decides whether a raw URL works. The raw
        // URL is passed as the loadLinks INPUT, never fabricated into
        // LoadData JSON (the v1.0.5 E1 rule is kept). If the provider also
        // returns nothing for it, the log then shows the failure and the
        // provider owns it.
        if (skipDirectLoadLinks && loadLinksAttempts == 0 && !loadLinksOk && foundLinks.isEmpty() && !timedOut) {
            EngineLogger.log("bridge", "resolveLinks raw-dataUrl attempt — fresh load produced no new data, trying loadLinks(dataUrl)")
            try {
                withTimeout(legMs()) {
                    loadLinksAttempts++
                    val early = loadLinksEarly(api, dataForLinks, foundLinks, { s -> foundSubs += s }, graceMs, mirror, effectiveFastPlay, providerName, linksCacheKey, liveSubs = foundSubs, onSnapshot = onSnapshot) { l -> foundLinks += l }
                    val rawResult = early.result
                    if (rawResult.ok) {
                        loadLinksOk = true
                    } else {
                        linksError = rawResult.error
                        rawResult.error?.let { EngineLogger.log("bridge", "resolveLinks raw loadLinks failed: $it") }
                    }
                    if (early.earlyPartial) partial = true
                            early.background?.let { bgCollection = it }
                }
            } catch (e: TimeoutCancellationException) {
                partial = true
                timedOut = true
            }
        }
        // (v2.1.55 Castle no_links) Last resort, MOVIE only: every
        // data-based attempt returned zero links, so try the title's
        // own page URL as the loadLinks input once. Some providers
        // parse the id back out of the page URL inside loadLinks and
        // reject the bare dataUrl their load() emitted. Never for a
        // series/episode play — a series page URL could resolve to
        // the wrong episode. Bounded like every other attempt, and
        // only on the already-failing path.
        val isEpisodePlay = params.str("ep", "").isNotBlank() ||
            (params.has("season") && !params.isNull("season")) ||
            (params.has("episode") && !params.isNull("episode")) ||
            params.str("type", "").equals("series", ignoreCase = true)
        if (!mirror && foundLinks.isEmpty() && !timedOut && !rateLimitedError && !isEpisodePlay &&
            pageUrl.isNotBlank() && pageUrl != data && pageUrl != dataForLinks
        ) {
            EngineLogger.log("bridge", "resolveLinks pageUrl last-resort attempt — trying loadLinks(pageUrl)")
            try {
                withTimeout(legMs()) {
                    loadLinksAttempts++
                    val early = loadLinksEarly(api, pageUrl, foundLinks, { s -> foundSubs += s }, graceMs, mirror, effectiveFastPlay, providerName, linksCacheKey, liveSubs = foundSubs, onSnapshot = onSnapshot) { l -> foundLinks += l }
                    val pageResult = early.result
                    if (pageResult.ok && foundLinks.isNotEmpty()) {
                        loadLinksOk = true
                        linksError = null
                    } else {
                        pageResult.error?.let { EngineLogger.log("bridge", "resolveLinks pageUrl loadLinks failed: $it") }
                    }
                    if (early.earlyPartial) partial = true
                            early.background?.let { bgCollection = it }
                }
            } catch (e: TimeoutCancellationException) {
                partial = true
                timedOut = true
            }
        }
        // (v2.1.64 MovieBox) Family fallback: duplicate collapse
        // (v2.1.46) forces ONE variant (MovieBoxIN wins by name) and
        // removes the other from Home/search with no fallback — if
        // the winner's loadLinks fails (its documented 429 family),
        // the working variant was never tried and the title simply
        // did not play. On a zero-link outcome, try ONE stem sibling
        // from the same repo pool: fresh load(pageUrl) on the
        // sibling (its own data, requested episode via
        // episodeDataOf), then its loadLinks. Bounded like every leg.
        if (!mirror && foundLinks.isEmpty() && !timedOut && pageUrl.isNotBlank()) {
            val stem = duplicateProviderStem(providerName)
            val pool = if (repoIdEff != null) apisForRepo(repoIdEff)
                else APIHolder.allProviders.filter {
                    !store.isSuppressedApiName(it.name)
                }
            val sibling = pool.firstOrNull {
                it.name != api.name && duplicateProviderStem(it.name) == stem
            }
            if (sibling != null) {
                EngineLogger.log("bridge", "resolveLinks family fallback — ${api.name} gave no links, trying sibling ${sibling.name}")
                try {
                    val sibData = withTimeoutOrNull(legMs()) {
                        val loaded = APIRepository(sibling).load(pageUrl, forceReload = true)
                        val resp = (loaded as? Resource.Success<LoadResponse>)?.value
                        if (resp != null) episodeDataOf(resp, params) else null
                    }
                    if (!sibData.isNullOrBlank()) {
                        val sibNormalized = normalizeLoadData(sibData, playTitle) ?: sibData
                        val sibLinks = java.util.Collections.synchronizedList(mutableListOf<ExtractorLink>())
                        val sibSubs = java.util.Collections.synchronizedList(mutableListOf<SubtitleFile>())
                        withTimeout(legMs()) {
                            loadLinksAttempts++
                            val early = loadLinksEarly(sibling, sibNormalized, sibLinks, { s -> sibSubs += s }, graceMs, isMirror(sibling, sibling.name), fastPlay, providerName, linksCacheKey, liveSubs = sibSubs) { l -> sibLinks += l }
                            if (early.result.ok && sibLinks.isNotEmpty()) {
                                synchronized(foundLinks) { foundLinks.clear(); foundLinks += sibLinks.toList() }
                                synchronized(foundSubs) { foundSubs.clear(); foundSubs += sibSubs.toList() }
                                partial = early.earlyPartial
                                linksError = null
                                loadLinksOk = true
                                resolvedApi = sibling
                                EngineLogger.log("bridge", "resolveLinks family fallback succeeded via ${sibling.name} links=${sibLinks.size}")
                            } else {
                                early.result.error?.let { EngineLogger.log("bridge", "resolveLinks family fallback loadLinks failed: $it") }
                            }
                        }
                    }
                } catch (e: TimeoutCancellationException) {
                    partial = true
                    legTimedOut = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    EngineLogger.log("bridge", "resolveLinks family fallback failed: ${e.javaClass.simpleName}")
                }
            }
        }
        if (foundLinks.isEmpty() && legTimedOut) timedOut = true
        // (v1.0.13 P2-C P3) LoadLinks Completed — only when a loadLinks call
        // actually returned ok (direct or fallback).
        if (loadLinksOk && foundLinks.isNotEmpty()) {
            providerDiag("P3", "LoadLinks Completed", "links=${foundLinks.size} partial=$partial", providerName)
        }
        // (v1.0.13 P2-C P4) Extractor Completed — the extraction result as
        // assembled (links + subtitles), whatever the outcome.
        // (v1.0.22 D ITEM 10 / spec §5) P4 now also carries the
        // extraction duration and the failure category, so "timed out
        // after N ms" is distinguishable from "completed with zero
        // links" without reading the log around it.
        // (v1.0.23 D) A timeout with no error string is the
        // TimeoutCancellationException path (APIRepository rethrows it,
        // so linksError was never set and P4 printed errorClass=-).
        // Record the honest cause: a cold mirror probe gets its own
        // class, anything else the generic timeout class. This runs
        // AFTER every attempt (direct + bounded retry + fallbacks), so
        // a retry that returned a real error keeps that error, and a
        // retry that succeeded clears it — the timeout / error /
        // no_links categories stay distinct (playback-pipeline rule).
        if (timedOut && linksError == null) {
            linksError = if (coldProbe) "ProviderMirrorProbeTimeout: provider mirror probe timed out (no cached API base)"
            else "TimeoutCancellationException: loadLinks timed out after ${timeoutSec}s"
        }
        val resolveDurationMs = System.currentTimeMillis() - resolveStartMs
        val failCategory = when {
            // (v2.1.55) Ok-but-empty is no_links, never "ok".
            loadLinksOk && foundLinks.isNotEmpty() -> "ok"
            timedOut && coldProbe -> "mirror_probe_timeout"
            timedOut -> "timeout"
            linksError != null -> "error"
            foundLinks.isEmpty() -> "no_links"
            else -> "unknown"
        }
        val failErrorClass = linksError?.substringBefore(':') ?: "-"
        providerDiag("P4", "Extractor Completed", "links=${foundLinks.size} subs=${foundSubs.size} loadLinksAttempts=$loadLinksAttempts durationMs=$resolveDurationMs category=$failCategory errorClass=$failErrorClass", providerName)
        // (v1.0.17 P15-01) Link-resolution verdict for the play path.
        // (v2.1.74) A speculative background prefetch never records
        // a failure verdict; the consumed/fresh foreground resolve
        // records the real one.
        if (providerName.isNotBlank() && !(background && foundLinks.isEmpty())) {
            val upd = JSONObject().put("linkResolution", foundLinks.isNotEmpty()).put("dataValidation", true)
            if (foundLinks.isEmpty()) upd.put("lastError", linksError ?: "no_links")
            recordHealthByName(providerName, upd)
        }
        // (v2.1.29 E-02) Snapshot: late callbacks cannot mutate the
        // list ranking/playback is reading.
        val linksSnapshot = synchronized(foundLinks) { foundLinks.toList() }
        val subsSnapshot = synchronized(foundSubs) { foundSubs.toList() }
        bgCollection?.let { backgroundCollection = it }
        val resolved = ResolvedLinks(resolvedApi, linksSnapshot, subsSnapshot, partial, timedOut, background = bgCollection, coldProbeTimeout = timedOut && coldProbe && linksSnapshot.isEmpty() && !loadLinksOk)
        // (v1.0.28 D-F3) Populate the cache only on a real success with
        // no signed URL among the links (a signed token must never be
        // served from cache to a later play). (v2.1.43 audit) Never
        // cache a partial result: an early-play subset cached as
        // complete hid the servers that had not arrived yet from
        // every later play inside the TTL.
        if (loadLinksOk && !partial && linksSnapshot.isNotEmpty() && linksSnapshot.none { ZaynHeaderManager.isSignedUrl(it.url) }) {
            if (resolvedLinksCache.size > 32) {
                resolvedLinksCache.keys.take(resolvedLinksCache.size - 32)
                    .forEach { resolvedLinksCache.remove(it) }
            }
            resolvedLinksCache[linksCacheKey] = ResolvedLinksEntry(resolved, System.currentTimeMillis())
        }
        return resolved to null
    }

    /** (v1.0.6 D1) loadLinks errors that mean the provided `data` JSON
     * could not be deserialized (its shape, not the network): the error
     * string is "<SimpleName>: <message>" from APIRepository.loadLinks. */
    private fun isDeserializationError(msg: String?): Boolean {
        if (msg == null) return false
        return msg.contains("MissingKotlinParameterException") ||
            msg.contains("JsonMappingException") ||
            msg.contains("JsonParseException") ||
            msg.contains("MismatchedInputException") ||
            msg.contains("InvalidDefinitionException") ||
            msg.contains("JsonProcessingException")
    }

    // (v1.0.13 P2-A) Universal data adapter helpers. The provider's loadLinks
    // parses `data` as LoadData (id + title, both required), but some
    // providers emit Id JSON ({"id":"..."}) with no title — and loadLinks
    // only ever USES the id (INVESTIGATION-4 §4.1). Never let a missing
    // UNUSED field fail link resolution.
    /** Shape label for a data string: "loaddata" (has a non-null title),
     * "id" (has a non-null id but no title), "other" (anything else). */
    private fun loadDataShape(data: String): String {
        val obj = try {
            JSONObject(data)
        } catch (e: Exception) {
            return "other" // not a JSON object (plain URL, malformed JSON)
        }
        return when {
            !obj.isNull("title") -> "loaddata"
            !obj.isNull("id") -> "id"
            else -> "other"
        }
    }

    /** (v2.1.55) Coarse kind of a non-JSON data string for the P2
     * diagnostic — kind and length only, never the content: a plain
     * URL, a bare numeric id, a JSON array, or anything else. The
     * Castle TV log showed shape=other with no way to tell which. */
    private fun loadDataKind(data: String): String {
        val t = data.trim()
        return when {
            t.startsWith("http://") || t.startsWith("https://") -> "url"
            t.isNotEmpty() && t.all { it.isDigit() } -> "numeric"
            t.startsWith("[") -> "array"
            isJsonObject(t) -> "object"
            else -> "other"
        }
    }

    /** True when `data` parses as a JSON object — tells a plain URL apart
     * from LoadData/Id JSON. (A try-parse, not a brace-literal test: the
     * gate counts braces naively, string literals included.) */
    private fun isJsonObject(data: String): Boolean {
        return try {
            JSONObject(data)
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Normalize a data string to LoadData JSON, or null to leave it as-is:
     * LoadData JSON passes through; Id JSON gets "title" injected from the
     * play params (when the play title is non-blank — a blank title is
     * never injected, see below); non-JSON data (a plain URL) and JSON with BOTH
     * id and title missing are left alone — a raw URL is never passed to
     * loadLinks as a fake LoadData, and an id is never invented.
     */
    private fun normalizeLoadData(data: String, title: String): String? {
        val obj = try {
            JSONObject(data)
        } catch (e: Exception) {
            return null // not JSON at all (plain URL) or malformed: fresh-load path
        }
        if (!obj.isNull("title")) return null // already LoadData shape
        if (obj.isNull("id")) return null // neither id nor title: no id to use
        // (v1.0.22 D ITEM 10 / spec §2) Do NOT inject a BLANK title:
        // {"id": "...", "title": ""} is still invalid for providers
        // whose LoadData requires a non-blank title, and it hides the
        // real "title missing" state. Return null so the original
        // provider data flows to the deserialization-error fallback
        // path instead of a fabricated title.
        if (title.isBlank()) return null
        val normalized = JSONObject()
        for (key in obj.keys()) normalized.put(key, obj.get(key))
        normalized.put("title", title)
        return normalized.toString()
    }

    /** (v1.0.13 P2-A) First ~200 chars of a data string for the failure log —
     * ONLY when it is a JSON object with no token-like content (no "?", no
     * "::", no "in="). Anything else returns null: the log then carries just
     * the shape label, never a URL with a signed query. */
    private fun dataShapeSnippet(data: String): String? {
        try {
            JSONObject(data)
        } catch (e: Exception) {
            return null // not a JSON object: never snippet a URL
        }
        if (data.contains("?") || data.contains("::") || data.contains("in=")) return null
        return data.take(200)
    }

    /** (v1.0.13 P2-A) Log the data shape on a deserialization failure, plus
     * which source supplied the data (episodeData vs data vs fresh load). */
    private fun logDataShapeOnFailure(data: String, source: String) {
        // (v2.1.29 E-44) Shape only — never raw data in the log.
        EngineLogger.log(
            "bridge",
            "loadData deserialization failed shape=${loadDataShape(data)} source=$source len=${data.length}",
        )
    }

    // (v1.0.13 P2-B) Redact signed-token query values before logging a URL:
    // `in=<redacted>` — never log a live token (INVESTIGATION-4 §3.5).
    // (v1.0.28 item 9) Delegates to the ONE shared redactor
    // (ZaynLogRedactor): all token/signature/key-like query params,
    // not just `in=` — the old copy lived in two files and missed them.
    private fun redactUrlForLog(url: String?): String = ZaynLogRedactor.redactUrl(url)

    /** (v1.0.13 P2-B) Cause chain of a playback error, token-redacted, at most 5 deep. */
    private fun causeChainForLog(error: Throwable): String {
        val parts = mutableListOf<String>()
        var c = error.cause
        var depth = 0
        while (c != null && depth < 5) {
            parts += "${c.javaClass.simpleName}: ${redactUrlForLog(c.message)}"
            c = c.cause
            depth++
        }
        return if (parts.isEmpty()) "none" else parts.joinToString(" <- ")
    }

    /** (v1.0.13 P2-B) Age in ms of a ::(<epoch-seconds>):: token segment in
     * a URL, or null when the URL carries no such token. Never logs the token. */
    private fun tokenAgeMs(url: String?): Long? {
        if (url.isNullOrBlank()) return null
        val epochSec = Regex("[?&]in=[^&]*::(\\d{9,11})::").find(url)
            ?.groupValues?.get(1)?.toLongOrNull()
            ?: Regex("::(\\d{9,11})::").find(url)
                ?.groupValues?.get(1)?.toLongOrNull()
            ?: return null
        return System.currentTimeMillis() - epochSec * 1000L
    }

    /** (v1.0.13 P2-B) "tokenAgeMs=<ms>" when the URL carries an epoch token, else "". */
    private fun tokenAgeSuffix(url: String?): String {
        val age = tokenAgeMs(url) ?: return ""
        return " tokenAgeMs=$age"
    }

    // (v1.0.13 P3-A) Manifest-validation cache, keyed by the EXACT URL
    // instance: a re-resolve mints a new token, hence a new key, so a
    // cached failure can never poison a fresh URL. BOTH passes and
    // failures are cached — a retry that re-probes the same URL must not
    // re-fetch (and re-burn) it. Bounded: cleared past 64 entries.
    private val manifestValidationCache =
        ConcurrentHashMap<String, Pair<ManifestValidation, Long>>()
    // (v1.0.13 P3-A) Largest manifest the validator will read (2 MB):
    // a real HLS/DASH manifest is kilobytes (Castle TV's is 67 KB).
    private val maxManifestBytes = 2 * 1024 * 1024

    /** (v1.0.13 P3-A) Outcome of validating one manifest link. `ok` is
     * true only when the REAL parser validated the full manifest;
     * `reason` names the failure (token-redacted) for the probe log. */
    private data class ManifestValidation(
        val ok: Boolean,
        val manifestType: String, // "HLS" / "DASH" / "direct"
        val isMultivariant: Boolean,
        val childrenChecked: Int,
        val reason: String? = null,
    )

    /** (v1.0.13 P3-A) One child-playlist check outcome: how many children
     * were fetched, and the first failure (token-redacted), if any. */
    private data class ChildCheckResult(
        val checked: Int,
        val failure: String?,
    )

    /** (v1.0.13 P3-A) One manifest fetch: HTTP status, content type, full
     * body text, and whether the body exceeded [maxManifestBytes]. */
    private data class ManifestFetch(
        val status: Int,
        val contentType: String,
        val body: String,
        val tooLarge: Boolean,
        // (v2.3.0) Diagnosis: which server answered, over which
        // protocol, and whether OkHttp served it from cache —
        // distinguishes cache replay vs WAF page vs DNS edge in
        // one phone log line.
        val server: String = "-",
        val protocol: String = "-",
        val cacheHit: Boolean = false,
    )

    // (v1.0.13 P3-C) Last link whose headers were built, for the
    // per-provider isolation check in validateManifestLink.
    @Volatile
    private var lastHeaderSource: String? = null
    @Volatile
    private var lastHeaders: Map<String, String> = emptyMap()
    private val diagWriteAt = ConcurrentHashMap<String, Long>()
    // (v2.1.29 E-32) Last ranked identities per content, for explicit
    // server-pick validation (url|source|quality|name per index).
    private val lastRankedIdentities =
        ConcurrentHashMap<String, Pair<Long, List<List<String>>>>()

    // (v2.2.7) Manual/Sources handoff: the resolved+ranked list
    // the user is looking at, reused by the explicit pick that
    // follows instead of resolving loadLinks a second (or
    // third) time for the same title — each restart re-ran the
    // mirror probe/bypass and could return a different list
    // than the one picked from. Short TTL: signed links age.
    private data class ManualStash(
        val resolved: ResolvedLinks,
        val ranked: List<RankedLink>,
        val atMs: Long,
    )
    private val manualStash = ConcurrentHashMap<String, ManualStash>()

    // Live download-options snapshots while a streaming links()
    // resolve is still collecting (see linksPartial).
    private val liveLinkSnapshots =
        ConcurrentHashMap<String, List<ExtractorLink>>()

    private fun stashKey(params: JSONObject): String = library.progressKey(
        params.str("url", ""), params.str("providerName", ""),
        params.str("ep", ""),
    ).ifBlank { params.str("title", "") }

    private fun stashRanked(
        params: JSONObject,
        ranked: List<RankedLink>,
        resolved: ResolvedLinks? = null,
    ) {
        val key = stashKey(params)
        if (key.isBlank()) return
        if (lastRankedIdentities.size > 32) lastRankedIdentities.clear()
        lastRankedIdentities[key] = System.currentTimeMillis() to ranked.map {
            listOf(it.link.url, it.link.source, it.link.quality.toString(), it.link.name)
        }
        if (resolved != null && ranked.isNotEmpty()) {
            if (manualStash.size > 16) manualStash.clear()
            manualStash[key] = ManualStash(resolved, ranked, System.currentTimeMillis())
        }
    }

    /** (v1.0.13 P2-C) Provider-side diagnostics P1–P7, same field shape as
     * the L1–L12 player events (diag <code> <name> session=... engine=...
     * ts=...). NOTE: P1–P6 fire during resolve/rank/probe, before the new
     * play's session id is fixed at play time, so on the INITIAL play they
     * carry the previous session's counter; P7 (after playActive) carries
     * the new one. Correlate P1–P6 by ts. */
    private fun providerDiag(code: String, name: String, note: String = "", providerName: String = "") {
        EngineLogger.log(
            "player",
            "diag $code $name session=$playSessionCounter engine=exoplayer " +
                "ts=${System.currentTimeMillis()}" +
                if (note.isNotEmpty()) " $note" else "",
        )
        // (v1.0.17 P15-01/P15-08) Feed the Part H record from the play
        // path. Only VERIFIED stream validation counts (P6): fail-open /
        // signed-direct notes say UNVERIFIED and set nothing. P2/P4/P5
        // only move lastStage — their verdicts are recorded where the
        // outcome is known (resolveLinks / P3).
        if (providerName.isNotBlank()) {
            // (v2.1.29 E-49) Throttle diag health writes: same stage
            // for same provider within 30 s is not rewritten.
            val diagKey = "$providerName|$code"
            val nowMs = System.currentTimeMillis()
            val lastMs = diagWriteAt[diagKey] ?: 0L
            if (nowMs - lastMs < 30_000 && code != "P6" && code != "P7") return
            if (diagWriteAt.size > 128) diagWriteAt.clear()
            diagWriteAt[diagKey] = nowMs
            val update = JSONObject().put("lastStage", code)
            when (code) {
                "P1" -> update.put("load", true)
                "P3" -> update.put("linkResolution", true)
                "P6" -> if (note.startsWith("VERIFIED")) update.put("streamValidation", true)
                "P7" -> update.put("playerPrep", true)
            }
            recordHealthByName(providerName, update)
        }
    }

    /**
     * (v1.0.18 P17-07, G-11) The timeout parser lied: "Instant" fell
     * through to the 30 s default (the opposite of instant) and
     * "Unlimited" also became 30 s. Exact table: Instant -> 1 s,
     * Unlimited -> 300 s (the documented cap, never 30), N s -> N.
     */
    private fun parseSeconds(raw: String): Int = when {
        raw.contains("Instant", ignoreCase = true) -> 1
        raw.contains("Unlimited", ignoreCase = true) -> 300
        else -> Regex("""(\d+)""").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 30
    }

    private fun qualityLabel(q: Int): String = when (q) {
        Qualities.P2160.value -> "4K"
        Qualities.P1440.value -> "2K"
        Qualities.Unknown.value, 0 -> ""
        else -> "${q}p"
    }

    /**
     * (v2.1.15) Numeric height of a preferred-resolution label ("4K" ->
     * 2160, "1080p" -> 1080); 0 when Auto / unset / unparsable, so the
     * ladder below stays inert for it.
     */
    private fun qualityValue(label: String): Int = when (label) {
        "4K" -> Qualities.P2160.value
        "2K" -> Qualities.P1440.value
        "Auto", "" -> 0
        else -> label.removeSuffix("p").toIntOrNull() ?: 0
    }

    /**
     * (v2.1.15) Ladder rung of a link height, highest first: 2160 -> 6,
     * 1440 -> 5, 1080 -> 4, 720 -> 3, 480 -> 2, 360 -> 1, anything lower
     * (144p/240p) or unknown -> 0. Deliberately tiny (1..6): it orders
     * resolutions inside a language tier without ever crossing one.
     */
    private fun ladderRank(q: Int): Int = when {
        q >= 2160 -> 6
        q >= 1440 -> 5
        q >= 1080 -> 4
        q >= 720 -> 3
        q >= 480 -> 2
        q >= 360 -> 1
        else -> 0
    }

    /**
     * Audio language from the link NAME (language words). ExtractorLink
     * has no audio-language field (only audioTracks URLs, no language),
     * so this is null when the provider supplies no name hint — the
     * ranking then falls through to speed, honestly.
     */
    private fun audioFromName(name: String): String? {
        val n = name.lowercase()
        // (v2.11.4 P4) Dual/multi-audio names carry no single
        // language. Otherwise the EARLIEST language word wins
        // (Blast names put the language first: "Hindi English
        // 1080p" is Hindi), matched on word boundaries so a
        // substring inside another word never classifies.
        if (Regex("""\b(dual|multi)[\s\-]*audio\b""").containsMatchIn(n)) return null
        val langs = listOf(
            "english" to "en", "hindi" to "hi", "bengali" to "bn", "bangla" to "bn",
            "tamil" to "ta", "telugu" to "te", "malayalam" to "ml", "marathi" to "mr",
            "gujarati" to "gu", "urdu" to "ur", "kannada" to "kn", "odia" to "or",
            "punjabi" to "pa", "japanese" to "ja", "korean" to "ko", "spanish" to "es",
            "french" to "fr", "german" to "de", "portuguese" to "pt", "russian" to "ru",
            "arabic" to "ar", "turkish" to "tr",
        )
        var bestIdx = Int.MAX_VALUE
        var bestCode: String? = null
        for ((word, code) in langs) {
            val idx = Regex("""\b""" + word + """\b""").find(n)?.range?.first ?: continue
            if (idx < bestIdx) { bestIdx = idx; bestCode = code }
        }
        return bestCode
    }

    /** Settings store audio as display names (English / বাংলা); map to codes. */
    private fun audioCodeOf(name: String): String? {
        val code = when (name.trim()) {
            "English" -> "en"
            "Hindi", "हिन्दी" -> "hi"
            "Bengali", "বাংলা" -> "bn"
            "Telugu", "తెలుగు" -> "te"
            "Marathi", "मराठी" -> "mr"
            "Tamil", "தமிழ்" -> "ta"
            "Gujarati", "ગુજરાતી" -> "gu"
            "Urdu", "اردو" -> "ur"
            "Kannada", "ಕನ್ನಡ" -> "kn"
            "Odia", "ଓଡ଼ିଆ" -> "or"
            "Malayalam", "മലയാളം" -> "ml"
            "Punjabi", "ਪੰਜਾਬੀ" -> "pa"
            "Assamese" -> "as"
            "Maithili" -> "mai"
            "Nepali" -> "ne"
            "Sanskrit" -> "sa"
            "Kashmiri" -> "ks"
            "Konkani" -> "kok"
            "Dogri" -> "doi"
            "Bodo" -> "brx"
            "Santali" -> "sat"
            "Sindhi" -> "sd"
            "Manipuri" -> "mni"
            "none" -> null
            else -> null
        }
        if (code != null) return code
        val trimmed = name.trim()
        return if (trimmed.matches(Regex("[a-z]{2,3}(-[a-z]+)?"))) trimmed else null
    }

    private data class RankedLink(
        val link: ExtractorLink,
        val score: Int,
        val ttfbMs: Long?,
        val audio: String?,
    )

    /**
     * Smart-Streams ranking (design §4.6, v1.0.4 FINAL order 17:33):
     * language 1st, quality 2nd, speed 3rd. The language tier dominates
     * the score (audio1 +10000, audio2 +5000, audio3 +2500); quality match adds +100;
     * then MEASURED server-only TTFB ascending. Unmeasured links rank
     * after measured ones at the same score. Nothing is invented.
     * (v1.0.5 B1/B4) Unplayable links are filtered / penalised BEFORE the
     * pick, so the PARSING_CONTAINER_UNSUPPORTED stub can no longer win
     * the Auto pick: .txt URLs are dropped outright, Unknown-quality
     * links lose 50 and non-manifest (non-M3U8/non-DASH) links lose 50,
     * below the +100 quality tier — a playable alternative always wins.
     * The FINAL order itself is unchanged.
     */
    /** (F16) Exact playable identity of a link. */
    private fun linkIdentityKey(link: ExtractorLink): String {
        val headers = link.headers.entries
            .sortedBy { it.key.lowercase() }
            .joinToString("&") { "${it.key.lowercase()}=${it.value}" }
        val audioTracks = link.audioTracks.joinToString(",") { it.url }
        val drm = if (link is DrmExtractorLink) {
            "drm:${link.uuid}:${link.licenseUrl ?: ""}:" +
                "${link.kid ?: ""}"
        } else {
            link.javaClass.simpleName
        }
        return listOf(
            link.url,
            link.type.name,
            audioFromName(link.name) ?: "",
            link.referer,
            headers,
            link.extractorData ?: "",
            audioTracks,
            drm,
        ).joinToString("|")
    }

    private suspend fun rankLinks(
        links: List<ExtractorLink>,
        providerName: String = "",
        // (v2.2.7) Mirror: no TTFB HEAD burst either — extra
        // pre-play fetches on signed/rate-limited mirror links
        // only burned tokens/quota before the real play.
        mirror: Boolean = false,
        measureSpeed: Boolean = true,
    ): List<RankedLink> {
        val resPref = store.getSettingString("res", "1080p")
        // (v1.0.18 P17-05) srcPrio "speed": TTFB-first WITHIN the
        // language tier (a Hindi link never loses to a faster Tamil
        // one — the language tier still dominates, only the quality
        // tier is dropped). "quality" (default) keeps the old order.
        val srcPrioSpeed = store.getSettingString("srcPrio", "quality") == "speed"
        val a1 = audioCodeOf(store.getSettingString("audio1", "हिन्दी"))
        val a2 = audioCodeOf(store.getSettingString("audio2", "বাংলা"))
        // (v1.0.19 REQ1) Third audio language; "none" maps to null
        // via audioCodeOf, so a user-picked None contributes nothing.
        // (v1.0.27) Default is "English", not "none".
        val a3 = audioCodeOf(store.getSettingString("audio3", "English"))
        val playable = links.filter { link ->
            if (link.type == ExtractorLinkType.TORRENT || link.type == ExtractorLinkType.MAGNET) return@filter false
            // (v1.0.5 B1) A .txt URL is a playlist stub / error marker, not
            // a stream (AllMovieLand's .txt returns the 2-byte body "11"
            // without its token). Drop it before ranking.
            val path = link.url.substringBefore('?').substringBefore('#')
            if (path.endsWith(".txt", ignoreCase = true)) {
                EngineLogger.log("player", "rankLinks dropped .txt link ${link.source} ${redactUrlForLog(link.url)}")
                return@filter false
            }
            // ExtractorLinkType has only VIDEO / M3U8 / DASH besides the
            // two dropped above, so every surviving type is a playable
            // container — there is no further type to drop.
            true
        }
        // (v2.1.87 playback audit) Duplicate mirrors (same URL
        // emitted per quality/audio pass) inflated the ranked
        // list, the attempt budget and the probe walk, crowding
        // out real alternatives. One entry per URL, best quality.
        // (F16) Dedupe by exact playable identity, not URL
        // alone: same URL with a different audio variant,
        // headers/referer, type, extractorData, audio tracks
        // or DRM shape is a different playable choice and must
        // survive. Within an exact group, best quality stands.
        val deduped = playable.groupBy { linkIdentityKey(it) }
            .values.map { group ->
                group.maxByOrNull { it.quality } ?: group.first()
            }
        // (v2.1.15) Numeric preferred height, for the resolution ladder
        // below (0 = Auto/unset: no ladder, fastest-wins as before).
        val prefH = qualityValue(resPref)
        val scored = deduped.map { link ->
            var score = 0
            val ql = qualityLabel(link.quality)
            val audio = audioFromName(link.name)
            if (audio != null && audio == a1) score += 10000
            else if (audio != null && a2 != null && audio == a2) score += 5000
            else if (audio != null && a3 != null && audio == a3) score += 2500
            if (resPref != "Auto" && ql.isNotEmpty() && ql == resPref) score += 100
            // (v2.1.15) Resolution ladder (only when a resolution is set,
            // and only for KNOWN qualities — ql empty means Unknown/0,
            // and Unknown.value is 400, so a raw numeric compare would
            // misread it as 400p). Below the setting the rungs order
            // descending (720p before 480p) so the first playable link
            // is the BEST playable at or below the setting, not the
            // fastest; above the setting a link is demoted below every
            // at-or-below link of its tier (-200 + rung, still inside
            // the tier) — never excluded, so a playable 4K still plays
            // when nothing at or below is playable instead of failing.
            if (resPref != "Auto" && prefH > 0 && ql.isNotEmpty()) {
                if (link.quality < prefH) score += ladderRank(link.quality)
                else if (link.quality > prefH) score += ladderRank(link.quality) - 200
            }
            // (v1.0.5 B4) Penalise, never hide: an Unknown-quality link
            // (the V1.0.4 erroring pick had no quality at all) and a
            // non-manifest link each lose 50 when a playable alternative
            // exists. Below the quality tier, above the TTFB tiebreak.
            if (ql.isEmpty()) score -= 50
            val effective = effectiveLinkType(link)
            if (effective != ExtractorLinkType.M3U8 && effective != ExtractorLinkType.DASH) score -= 50
            // (v2.1.84 codec audit) Codec-aware tiebreak inside the
            // language tier: software HEVC/AV1 decoding (nextlib,
            // v2.5.5) is far slower than hardware and only a
            // fallback in the default mode, so an
            // HEVC Main10 / AV1 encode depends entirely on the
            // phone's hardware decoder and can sit frozen on
            // marginal hardware while the same title's x264
            // encode plays. Direct-file providers name the codec
            // in the link (live-checked Movies4u 2026-12-18:
            // "720p.10Bit...HEVC.x265" beside "720p...x264"), so
            // demote HEVC/AV1/VP9/10-bit-named links below AVC at
            // the same tier — never exclude them: with no AVC
            // alternative the HEVC link still wins and plays.
            // A named 4K direct file is likewise demoted under
            // Auto (huge file, hardest decode); an explicit 4K
            // resolution setting keeps its ladder untouched.
            val codecName = (link.name + " " + link.source).lowercase()
            if (codecName.contains("hevc") || codecName.contains("x265") ||
                codecName.contains("h265") || codecName.contains("10bit") ||
                codecName.contains("10-bit") || codecName.contains("av1") ||
                codecName.contains("vp9")
            ) score -= 25
            if (resPref == "Auto" &&
                codecName.contains("2160p")
            ) score -= 25
            link to (score to audio)
        }
        // Measure TTFB for the top 8 by score. (v2.6.1) Back to
        // 8 from 16: a 16-wide HEAD burst against one host family
        // is exactly the traffic shape that trips rate limits
        // before play, and mirrors past 8 rank by score/arrival
        // and are still probed in the retry walk. A single
        // candidate needs no measurement.
        val topScored = scored.sortedByDescending { it.second.first }.take(5)
        val top = topScored.map { it.first } // (engineering audit) dispatcher caps 5/host; 8 queued inside their own timeout
        // (ultimate opt) Skip the HEAD burst when TTFB cannot change
        // the ranking: quality mode sorts score-then-ttfb, so with all
        // scores distinct the order is already final. Speed mode sorts
        // by language tier first, so it needs a duplicate tier.
        // (v2.9.1 speed) The duplicate check now covers only the
        // measured top 5, not every link: duplicates below the
        // top 5 cannot change the outcome (only top-5 links get
        // a TTFB; an unmeasured link ranks after measured ones
        // at the same score/tier either way, and distinct
        // top-5 scores/tiers are already final), yet the old
        // all-links check fired a 5-wide HEAD burst for them.
        val needsTtfb = if (srcPrioSpeed) {
            topScored.map { when { it.second.first >= 10000 -> 3; it.second.first >= 5000 -> 2; it.second.first >= 2500 -> 1; else -> 0 } }
                .let { it.size != it.toSet().size }
        } else {
            topScored.map { it.second.first }.let { it.size != it.toSet().size }
        }
        val ttfb = if (mirror || !measureSpeed || top.size <= 1 || !needsTtfb) emptyMap() else measureTtfb(top)
        val ranked = scored.map { (link, scoreAudio) ->
            RankedLink(link, scoreAudio.first, ttfb[link], scoreAudio.second)
        }.sortedWith(
            if (srcPrioSpeed) {
                compareByDescending<RankedLink> {
                    // Language tier only: a1 (10000+) > a2 (5000+)
                    // > a3 (2500+, v2.11.4 P5) > none.
                    when {
                        it.score >= 10000 -> 3
                        it.score >= 5000 -> 2
                        it.score >= 2500 -> 1
                        else -> 0
                    }
                }
                    .thenBy { it.ttfbMs ?: Long.MAX_VALUE }
                    .thenByDescending { it.score }
            } else {
                compareByDescending<RankedLink> { it.score }
                    .thenBy { it.ttfbMs ?: Long.MAX_VALUE }
            },
        )
        // (v1.0.13 P2-C P5) Stream Resolved.
        if (ranked.isNotEmpty()) {
            providerDiag("P5", "Stream Resolved", "links=${ranked.size}", providerName)
        }
        return ranked
    }

    /** (audit #48) Default User-Agent for direct-OkHttp probe /
     * manifest requests: they send only the provider's headers, and
     * a provider that omits UA sends none at all (OkHttp adds no
     * default UA). Added ONLY when the provider's headers carry no
     * user-agent (case-insensitive) — a provider-supplied UA is
     * never overridden. app.get() paths already send one
     * (Requests defaultHeaders), so they are untouched. */
    private fun Request.Builder.withDefaultUserAgent(headers: Map<String, String>): Request.Builder {
        if (headers.keys.none { it.equals("user-agent", ignoreCase = true) }) {
            header("User-Agent", USER_AGENT)
        }
        return this
    }

    /**
     * (v2.1.87 playback audit) Probe/validator HTTP client with a
     * hard call timeout. Blocking body reads defeated coroutine
     * cancellation (coroutineScope waited cancelled children whose
     * read() sat in the socket for the full 10 s read timeout),
     * so probe deadlines were fiction. callTimeout cancels the
     * socket itself; read/connect are bounded too. Session
     * cookies ride along (see ZaynHeaderManager.cookieInterceptor).
     */
    private fun probeClient(timeoutMs: Long, parityNetwork: Boolean = false) =
        com.lagradost.cloudstream3.app.baseClient.newBuilder()
            .apply { interceptors().removeAll { it is com.lagradost.cloudstream3.network.CloudflareKiller } }
            // (v2.3.0) Same isolation as the player client: no
            // shared http_cache (a FORCE_CACHE error page must
            // never be served to a probe/variant fetch), and
            // system DNS for mirror/signed links (CloudStream
            // Cronet parity; default DoH can pick a blocked
            // edge). See ZaynPlayer.playerHttpClient.
            .cache(null)
            .apply { if (parityNetwork) dns(okhttp3.Dns.SYSTEM) } // (v2.5.7) system resolver, IPv6+IPv4 as CloudStream
            .connectTimeout(minOf(timeoutMs, 5_000L), java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            .addInterceptor(ZaynHeaderManager.cookieInterceptor)
            .build()

    private suspend fun measureTtfb(links: List<ExtractorLink>): Map<ExtractorLink, Long?> {
        return coroutineScope {
            links.map { link ->
                async {
                    // Signed URLs are never fetched before play (a
                    // fetch could burn a single-use token). DRM
                    // links are likewise never HEAD-probed
                    // (v2.6.1 SonyLIV parity bundle).
                    if (link is DrmExtractorLink && isSupportedDrm(link)) {
                        EngineLogger.log("player", "ttfb skipped DRM link ${link.source} url=${redactUrlForLog(link.url)}")
                        link to null
                    } else if (ZaynHeaderManager.isSignedUrl(link.url)) {
                        EngineLogger.log("player", "ttfb skipped signed URL ${link.source} url=${redactUrlForLog(link.url)}")
                        link to null
                    } else {
                        val ms = try {
                            // (v2.1.87 playback audit) HEAD, not a
                            // ranged GET: TTFB + probe + play were
                            // three GETs on the same link, and the
                            // ranged GETs can burn one-time links
                            // whose token is not recognised as
                            // signed. HEAD measures the server
                            // without spending the body. A server
                            // that refuses HEAD ranks unmeasured —
                            // the probe race still proves it.
                            withTimeout(200) {
                                val probeHeaders = ZaynHeaderManager.headersFor(link)
                                val req = Request.Builder().url(link.url)
                                    .head()
                                    .apply { probeHeaders.forEach { (k, v) -> header(k, v) } }
                                    .withDefaultUserAgent(probeHeaders)
                                    .build()
                                probeClient(200).newCall(req).await().use {
                                    it.body?.close()
                                    // A fast 429/403 is not a fast server.
                                    if (it.code >= 400) return@use null
                                    (it.receivedResponseAtMillis - it.sentRequestAtMillis)
                                        .coerceAtLeast(0)
                                }
                            }
                        } catch (e: Exception) {
                            null
                        }
                        link to ms
                    }
                }
            }.awaitAll().toMap()
        }
    }

    /**
     * (v1.0.13 P3-A) Probe = full-manifest validation for manifest links.
     * The v1.0.7 2KB head check could not see a malformed body past byte
     * 2048 or a bad child playlist, and ExoPlayer rejected links the probe
     * passed (INVESTIGATION-4 §3.2). The picked link must now pass the
     * real validator (validateManifestLink) before it is played; the head
     * check survives only as a pre-filter inside the validator. A manifest
     * that fails validation is skipped and the P2 retry policy moves to
     * the next ranked link / other engine — it is NEVER sent to the player.
     * Fail-OPEN only when validation itself is unavailable (transport
     * error/timeout): no verdict exists then, and ExoPlayer + the retry
     * are the backstop. Non-manifest (direct video) links keep the old
     * cheap ranged probe — there is no manifest to parse.
     * (v1.0.13 P3-B) Signed URLs are never burned by a TTFB/2KB pre-fetch:
     * the validator's single full-manifest fetch is the ONLY pre-play
     * fetch of that URL, and its result is cached per URL instance, so a
     * retry that re-probes the same URL does not fetch (or burn) it again.
     */
    /**
     * (v2.1.87 playback audit) Tri-state probe verdict. The old
     * Boolean conflated "proven working" with "not proven dead":
     * a signed link returned true INSTANTLY (no fetch at all) and
     * beat a genuinely proven mirror in the probe race, and a
     * fail-open timeout looked identical to a validated manifest.
     * PROVEN = real manifest parsed / real video magic seen.
     * UNPROVEN = no verdict (signed, timeout, transport) — playable
     * candidate, but never beats a PROVEN one. DEAD = verdict.
     */
    private enum class ProbeVerdict { PROVEN, UNPROVEN, DEAD }

    private suspend fun probePlayable(link: ExtractorLink, providerName: String = ""): Boolean =
        probeVerdict(link, providerName) != ProbeVerdict.DEAD

    private suspend fun probeVerdict(link: ExtractorLink, providerName: String = ""): ProbeVerdict {
        // (v2.6.1 SonyLIV parity bundle) A supported-DRM link is
        // never probed: upstream CloudStream sends it straight to
        // the player, and a manifest validation fetch here only
        // spends the token/session the player then needs.
        // UNPROVEN (never beats a proven link, never DEAD).
        if (link is DrmExtractorLink && isSupportedDrm(link)) {
            EngineLogger.log("player", "probe skipped DRM link (no pre-play fetch) ${link.source} url=${redactUrlForLog(link.url)}")
            providerDiag("P6", "Stream Validated", "UNVERIFIED-by-code drm-skip source=${link.source}", providerName)
            return ProbeVerdict.UNPROVEN
        }
        val effective = effectiveLinkType(link)
        val isManifest = effective == ExtractorLinkType.M3U8 ||
            effective == ExtractorLinkType.DASH
        // (v2.6.1) A signed MANIFEST is never validation-fetched
        // either — same token-burn rule signed direct links
        // already had. The player fetches it once, for real;
        // a dead signed manifest surfaces as a player error and
        // recovery moves on, instead of the probe spending the
        // one good fetch. UNPROVEN, never DEAD.
        if (isManifest && ZaynHeaderManager.isSignedUrl(link.url)) {
            EngineLogger.log("player", "probe unproven signed manifest (no pre-play fetch) ${link.source} url=${redactUrlForLog(link.url)}")
            providerDiag("P6", "Stream Validated", "UNVERIFIED-by-code signed-manifest source=${link.source}", providerName)
            return ProbeVerdict.UNPROVEN
        }
        if (isManifest) {
            val validated = validateManifestLink(link)
            if (validated == null) {
                EngineLogger.log("player", "probe unproven (validation unavailable, fail-open) ${link.source} url=${redactUrlForLog(link.url)}${tokenAgeSuffix(link.url)}")
                providerDiag("P6", "Stream Validated", "UNVERIFIED-by-code validation-unavailable source=${link.source}", providerName)
                return ProbeVerdict.UNPROVEN
            }
            if (!validated.ok) {
                lastProbeSkipReason = validated.reason
                EngineLogger.log("player", "probe skipped ${link.source} url=${redactUrlForLog(link.url)} (${validated.reason})")
                return ProbeVerdict.DEAD
            }
            EngineLogger.log("player", "probe ok ${link.source} url=${redactUrlForLog(link.url)}${tokenAgeSuffix(link.url)}")
            providerDiag("P6", "Stream Validated", "VERIFIED type=${validated.manifestType} multivariant=${validated.isMultivariant} childrenChecked=${validated.childrenChecked} source=${link.source}", providerName)
            return ProbeVerdict.PROVEN
        }
        if (ZaynHeaderManager.isSignedUrl(link.url)) {
            // No pre-play fetch of a signed direct link — and that
            // is UNPROVEN, not the instant "true" that used to win
            // the probe race over proven mirrors.
            EngineLogger.log("player", "probe unproven signed URL (no pre-play fetch) ${link.source} url=${redactUrlForLog(link.url)}")
            providerDiag("P6", "Stream Validated", "UNVERIFIED-by-code signed-direct source=${link.source}", providerName)
            return ProbeVerdict.UNPROVEN
        }
        return try {
            withTimeout(2500) {
                val probeHeaders = ZaynHeaderManager.headersFor(link)
                val req = Request.Builder().url(link.url)
                    .apply { probeHeaders.forEach { (k, v) -> header(k, v) } }
                    .withDefaultUserAgent(probeHeaders)
                    // One ranged GET that actually carries the magic
                    // bytes (the old Range 0-0 + read-2048 relied on
                    // the server ignoring the range).
                    .header("Range", "bytes=0-2047").build()
                probeClient(2500).newCall(req).await().use { resp ->
                    val head = ByteArray(2048)
                    var headLen = 0
                    resp.body?.byteStream()?.use { stream ->
                        while (headLen < head.size) {
                            val r = stream.read(head, headLen, head.size - headLen)
                            if (r == -1) break
                            headLen += r
                        }
                    }
                    val ct = (resp.header("Content-Type") ?: "").lowercase()
                    val totalLen: Long? = if (resp.code == 206) {
                        resp.header("Content-Range")?.substringAfter('/', "")?.toLongOrNull()
                    } else {
                        resp.header("Content-Length")?.toLongOrNull()
                    }
                    val magic = videoMagicName(head, headLen)
                    // (v2.2.7) Transient/auth HTTP = UNPROVEN
                    // (see validateManifestLink), never DEAD.
                    // (v2.6.2 4K) 416/404-on-probe likewise:
                    // the ranged probe itself earns them from
                    // direct-file hosts (range refused / token
                    // spent by the TTFB+probe fetches) while the
                    // player's own GET succeeds in CloudStream,
                    // which never probes. A DEAD verdict here
                    // discarded every working mirror. UNPROVEN
                    // keeps the link playable behind proven ones;
                    // other probe verdicts are unchanged.
                    if (resp.code == 401 || resp.code == 403 ||
                        resp.code == 404 || resp.code == 416 ||
                        resp.code == 429 || resp.code >= 500
                    ) {
                        EngineLogger.log("player", "probe unproven HTTP ${resp.code} ${link.source} url=${redactUrlForLog(link.url)}")
                        return@use ProbeVerdict.UNPROVEN
                    }
                    val reason = when {
                        resp.code !in 200..299 && resp.code != 206 ->
                            "HTTP ${resp.code}"
                        headLen == 0 -> "empty body"
                        // (v2.1.87) Magic beats headers: an HTML/JSON
                        // error page served as 200 (any content
                        // type) is dead, and real video bytes
                        // served as text/html are alive.
                        magic == "html" -> "HTML error page body"
                        magic == "json" -> "JSON error body"
                        magic != null -> null
                        ct.startsWith("text/html") -> "content-type text/html"
                        ct.startsWith("text/plain") -> "content-type text/plain"
                        ct.startsWith("application/json") ->
                            "content-type application/json"
                        totalLen != null && totalLen in 1..2 ->
                            "stub body ($totalLen bytes)"
                        // Unknown magic + a video-ish content type:
                        // unproven, not dead (obscure containers).
                        ct.startsWith("video/") ||
                            ct.startsWith("application/octet-stream") ||
                            ct.startsWith("application/x-matroska") ||
                            ct.isEmpty() -> null
                        else -> "unrecognised body content-type $ct"
                    }
                    when {
                        reason != null -> {
                            lastProbeSkipReason = reason
                            EngineLogger.log("player", "probe skipped ${link.source} url=${redactUrlForLog(link.url)} ($reason)")
                            ProbeVerdict.DEAD
                        }
                        magic != null -> {
                            EngineLogger.log("player", "probe ok ${link.source} magic=$magic url=${redactUrlForLog(link.url)}${tokenAgeSuffix(link.url)}")
                            providerDiag("P6", "Stream Validated", "VERIFIED direct-video magic=$magic source=${link.source}", providerName)
                            ProbeVerdict.PROVEN
                        }
                        else -> {
                            EngineLogger.log("player", "probe unproven ${link.source} ct=$ct url=${redactUrlForLog(link.url)}")
                            ProbeVerdict.UNPROVEN
                        }
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            if (!currentCoroutineContext().isActive) throw e
            EngineLogger.log("player", "probe timed out (unproven, fail-open) ${link.source}")
            ProbeVerdict.UNPROVEN
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("player", "probe failed (unproven, fail-open) ${link.source}: ${redactUrlForLog(e.message)}")
            ProbeVerdict.UNPROVEN
        }
    }

    /**
     * (v2.1.87 playback audit) Container magic from the first
     * bytes. Returns the container name, "html"/"json" for error
     * bodies, or null when unrecognised. The old probe read 2 KB
     * and never looked at them — an HTML 200 passed as video.
     */
    private fun videoMagicName(head: ByteArray, len: Int): String? {
        if (len <= 0) return null
        fun startsWith(vararg bytes: Int): Boolean {
            if (len < bytes.size) return false
            for (i in bytes.indices) {
                if (head[i].toInt() and 0xFF != bytes[i]) return false
            }
            return true
        }
        fun asciiAt(offset: Int, text: String): Boolean {
            if (len < offset + text.length) return false
            for (i in text.indices) {
                if (head[offset + i].toInt().toChar() != text[i]) return false
            }
            return true
        }
        // Text bodies first (error pages / mislabelled manifests).
        val textHead = String(
            head, 0, minOf(len, 512), Charsets.UTF_8,
        ).trimStart('\uFEFF', ' ', '\t', '\r', '\n').lowercase()
        when {
            textHead.startsWith("<!doctype html") ||
                textHead.startsWith("<html") -> return "html"
            textHead.startsWith("#extm3u") -> return "hls-manifest"
            textHead.startsWith("{") || textHead.startsWith("[") ->
                return "json"
        }
        return when {
            asciiAt(4, "ftyp") -> "mp4"
            startsWith(0x1A, 0x45, 0xDF, 0xA3) -> "matroska/webm"
            asciiAt(0, "RIFF") -> "riff/avi"
            asciiAt(0, "FLV") -> "flv"
            asciiAt(0, "OggS") -> "ogg"
            startsWith(0x30, 0x26, 0xB2, 0x75) -> "asf/wmv"
            asciiAt(0, ".RMF") -> "rm"
            startsWith(0x00, 0x00, 0x01, 0xBA) ||
                startsWith(0x00, 0x00, 0x01, 0xB3) -> "mpeg-ps"
            // MPEG-TS sync byte, confirmed at the next packet.
            len > 188 && head[0].toInt() and 0xFF == 0x47 &&
                head[188].toInt() and 0xFF == 0x47 -> "mpeg-ts"
            asciiAt(0, "ID3") -> "mp3"
            else -> null
        }
    }

    /**
     * (v1.0.13 P3-A) Full-manifest validator for the PICKED link. Fetches
     * the FULL manifest (no Range) and validates it with a REAL parser:
     * the vendored HlsPlaylistParser (the Media3 HLS parser port already
     * in this codebase, used by M3u8Helper — no new parser library) for
     * HLS, Media3's DashManifestParser (media3-exoplayer-dash, already a
     * dependency) for DASH. Returns null ONLY when validation itself was
     * unavailable (transport error/timeout) — the caller fails open
     * then; any other outcome is a verdict (ok or not) and is cached per
     * URL instance. A parse failure means the link is unplayable: the
     * parser's message is logged (token-redacted) and the link is
     * skipped — never sent to the player.
     */
    private suspend fun validateManifestLink(link: ExtractorLink): ManifestValidation? {
        val url = link.url
        val headers = ZaynHeaderManager.headersFor(link)
        // (v2.1.29 E-33) Cache key includes headers; TTL 5 min ok /
        // 60 s failure (live manifests must not be pinned).
        val cacheKey = url + "|" + headers.toSortedMap().toString().hashCode()
        manifestValidationCache[cacheKey]?.let { (cached, atMs) ->
            // (v2.2.7) A transient-HTTP failure cached by an
            // older path is never served as DEAD.
            if (!cached.ok && cached.reason?.let {
                    Regex("HTTP (401|403|404|416|429|5\\d\\d)\\b").containsMatchIn(it)
                } == true
            ) {
                manifestValidationCache.remove(cacheKey)
                return@let
            }
            val ttl = if (cached.ok) 300_000L else 60_000L
            if (System.currentTimeMillis() - atMs < ttl) {
                EngineLogger.log("player", "manifest validation cached ok=${cached.ok} source=${link.source} url=${redactUrlForLog(url)}")
                return cached
            }
            manifestValidationCache.remove(cacheKey)
        }
        // (v1.0.13 P3-C) Per-provider isolation check against the last
        // link's headers (only across providers — same-provider links
        // legitimately share headers). A violation is logged, never
        // blocking: the headers sent are still built only from this link.
        if (lastHeaderSource != null && lastHeaderSource != link.source &&
            !ZaynHeaderManager.isIsolated(headers, lastHeaders)
        ) {
            EngineLogger.log("player", "header isolation WARNING source=${link.source} shares Referer/headers with $lastHeaderSource — headers still built only from this link")
        }
        lastHeaderSource = link.source
        lastHeaders = headers
        val result = try {
            validateManifestFetch(link, headers)
        } catch (e: TimeoutCancellationException) {
            // Own fetch bound -> unavailable (fail open). An outer
            // timeout/cancel leaves the context inactive: propagate.
            if (!currentCoroutineContext().isActive) throw e
            EngineLogger.log("player", "manifest validation timeout source=${link.source} url=${redactUrlForLog(url)}")
            null
        } catch (e: CancellationException) {
            // (stability audit) Never launder a cancellation into
            // "validation unavailable" (which fails open into play).
            throw e
        } catch (e: Exception) {
            EngineLogger.log("player", "manifest validation unavailable source=${link.source}: ${redactUrlForLog(e.message)}")
            null
        }
        // (v2.2.7) 401/403/429/5xx is UNPROVEN, not DEAD: those
        // are token/hotlink/rate-limit/transient answers a probe
        // (different headers, no cookies) can earn while the
        // player itself would succeed. (v2.6.2) 404/416-on-probe
        // joins them: the probe fetch itself can earn both from
        // a host the player plays fine (CloudStream never
        // probes), so neither is a verdict. See probeVerdict.
        // Caching them as a 60 s
        // DEAD verdict rejected every candidate and failed the
        // play. Return null (fail-open) and cache nothing.
        if (result != null && !result.ok &&
            result.reason?.let {
                Regex("HTTP (401|403|404|416|429|5\\d\\d)\\b").containsMatchIn(it)
            } == true
        ) {
            EngineLogger.log("player", "manifest probe unproven (transient HTTP) source=${link.source} reason=${result.reason}")
            return null
        }
        if (result != null) {
            if (manifestValidationCache.size >= 64) {
                manifestValidationCache.keys.take(32)
                    .forEach { manifestValidationCache.remove(it) }
            }
            manifestValidationCache[cacheKey] = result to System.currentTimeMillis()
        }
        return result
    }

    /**
     * (v1.0.13 P3-A) Fetch the full manifest and run the verdict checks
     * in order: size cap, HTTP status, HTML error page, head pre-filter,
     * then the real parser. Throws on transport error (caller fails
     * open); every other outcome is a ManifestValidation verdict.
     * No Range header is sent here — the validator reads the FULL
     * manifest, and a ranged fetch would be a second pre-play fetch
     * that could burn a single-use token (P3-B).
     */
    private suspend fun validateManifestFetch(
        link: ExtractorLink,
        headers: Map<String, String>,
    ): ManifestValidation {
        val url = link.url
        val effective = effectiveLinkType(link)
        val typeName = if (effective == ExtractorLinkType.DASH) "DASH" else "HLS"
        val fetch = fetchManifestText(link, url, headers)
        if (fetch.tooLarge) {
            return ManifestValidation(false, typeName, false, 0, "manifest exceeds 2 MB")
        }
        if (fetch.status != 200) {
            return ManifestValidation(false, typeName, false, 0, "manifest HTTP ${fetch.status} contentType=${fetch.contentType}")
        }
        val head = fetch.body.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        // (v1.0.13 P3-A, v1.0.14 C6) HTML error pages must NEVER reach the
        // player — but prefer the BODY over the header: a CDN serving a
        // genuine manifest as text/html (misconfigured origin) must not
        // be rejected on the header alone when the body starts #EXTM3U
        // (or contains <MPD). The head pre-filter below still rejects a
        // body that is actually HTML, so this cannot let an error page
        // through. Both the content-type and the body head are logged.
        val bodyClass = ZaynMirrorRescue
            .classifyBody(fetch.body, fetch.tooLarge)
            .name.lowercase()
        if (bodyClass == "removed_file") {
            return ManifestValidation(
                false, typeName, false, 0,
                "file removed body=removed_file status=${fetch.status}",
            )
        }
        val bodyLooksManifest = if (effective == ExtractorLinkType.DASH) fetch.body.contains("<MPD") else head.startsWith("#EXTM3U")
        if ((fetch.contentType.startsWith("text/html") && !bodyLooksManifest) ||
            head.startsWith("<html", ignoreCase = true) ||
            head.startsWith("<!doctype html", ignoreCase = true)
        ) {
            return ManifestValidation(false, typeName, false, 0, "HTML error page status=${fetch.status} contentType=${fetch.contentType} head=${redactUrlForLog(head.take(120))}")
        }
        // The 2KB head check survives ONLY as a cheap pre-filter: a body
        // that fails it is rejected before the real parser runs; a body
        // that passes it is still fully parsed below.
        val headBytes = fetch.body.toByteArray(Charsets.UTF_8)
        if (!isValidManifest(effective, headBytes, minOf(headBytes.size, 2048))) {
            return ManifestValidation(false, typeName, false, 0, "not a valid M3U8/DASH manifest")
        }
        return when (effective) {
            ExtractorLinkType.DASH -> validateDash(link, url, fetch.body)
            else -> validateHls(link, url, fetch.body, headers)
        }
    }

    /**
     * (v1.0.13 P3-A) Fetch one manifest URL in full (no Range), with the
     * link's headers from the header manager and Cache-Control: no-store
     * for signed URLs (P3-B). The body is capped at [maxManifestBytes].
     */
    private suspend fun fetchManifestText(
        link: ExtractorLink,
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long = 4000,
    ): ManifestFetch {
        return withTimeout(timeoutMs) {
            val req = Request.Builder().url(url)
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .withDefaultUserAgent(headers)
                .apply {
                    // (v1.0.13 P3-B) Signed URLs: never serve a manifest
                    // fetch from cache, and never store one — a cacheable
                    // error response must not be replayed to the player.
                    ZaynHeaderManager.cacheControlFor(url)?.let {
                        header("Cache-Control", "no-cache, no-store")
                    }
                }
                .build()
            probeClient(
                timeoutMs,
                parityNetwork = ZaynHeaderManager.needsParityNetwork(link.source, url),
            ).newCall(req).await().use { resp ->
                val ct = (resp.header("Content-Type") ?: "").lowercase()
                val buf = ByteArray(maxManifestBytes + 1)
                var len = 0
                resp.body?.byteStream()?.use { stream ->
                    while (len < buf.size) {
                        val r = stream.read(buf, len, buf.size - len)
                        if (r == -1) break
                        len += r
                    }
                }
                val tooLarge = len > maxManifestBytes
                ManifestFetch(
                    resp.code,
                    ct,
                    buf.copyOf(minOf(len, maxManifestBytes)).decodeToString(),
                    tooLarge,
                    server = resp.header("Server") ?: "-",
                    protocol = resp.protocol.toString(),
                    cacheHit = resp.cacheResponse != null,
                )
            }
        }
    }

    // (v1.0.13 P7 fix-forward D-1, v1.0.14 C4) EXTINF duration shape.
    // Media3's own vendored parser accepts a missing comma and whitespace
    // before the comma (HlsPlaylistParser.kt:108 REGEX_MEDIA_DURATION =
    // "#EXTINF:([\\d\\.]+)\\b" — no comma required), so D-1 must not
    // reject those shapes: "#EXTINF:10" and "#EXTINF:10 ," are valid.
    // Still rejected: non-numeric durations ("#EXTINF:abc," — the shape
    // D-1 was built for), negative durations, a space after the colon,
    // and multi-dot numbers — none of which the Media3 regex accepts.
    private val extinfLineRegex = Regex("^#EXTINF:\\d+(\\.\\d+)?\\s*(,|$)")

    /**
     * (v1.0.13 P7 fix-forward D-1, v1.0.14 C4) MINIMAL media-playlist
     * structural check: every `#EXTINF:` line must be
     * `#EXTINF:<number>` with an optional comma — integer and float
     * durations are both valid (`#EXTINF:10,`, `#EXTINF:10.0,`,
     * `#EXTINF:10` and `#EXTINF:10 ,` pass per Media3's own
     * REGEX_MEDIA_DURATION; `#EXTINF:abc,` fails). No other structural
     * rule is checked here — no segment count, no ENDLIST, no
     * duration-range check. HlsPlaylistParser.parse returns null for
     * non-multivariant input (there is no media-playlist parse entry
     * point in the vendored parser), so this line check is the coverage
     * for media playlists. Used by the validateHls media branch and by
     * checkChildPlaylists for media children. Returns the failure reason
     * (naming the offending line), or null when every EXTINF line is
     * well-formed.
     */
    private fun malformedExtinfLine(text: String): String? {
        val bad = text.lines().firstOrNull { line ->
            val t = line.trim()
            t.startsWith("#EXTINF:") && !extinfLineRegex.containsMatchIn(t)
        } ?: return null
        return "media playlist has malformed EXTINF line: ${bad.trim()}"
    }

    /**
     * (v1.0.13 P3-A) HLS validation with the REAL parser. A media
     * playlist must carry segments; a multivariant playlist is parsed by
     * HlsPlaylistParser (throws ParserException on a malformed tag — e.g.
     * #EXT-X-STREAM-INF with no following line — exactly the shapes
     * Media3 rejects as PARSING_MANIFEST_MALFORMED) and its variant +
     * rendition child playlists are then probed too (L2).
     */
    private suspend fun validateHls(
        link: ExtractorLink,
        url: String,
        body: String,
        headers: Map<String, String>,
    ): ManifestValidation {
        val text = body.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        // (v1.0.14 CAUSE-2/C1) Trim each line before matching, exactly as
        // the D-2 child check already does: a master playlist whose
        // #EXT-X-STREAM-INF lines carry leading whitespace was
        // misclassified here as a segment-less MEDIA playlist and falsely
        // rejected with "media playlist has no segments" — while the same
        // body passed the child check. Classification must agree.
        // (v1.0.14 C5) I-frame-only is NOT multivariant here: the parser
        // gate (HlsPlaylistParser.parse, HP:1719-1725) only enters the
        // multivariant branch on TAG_STREAM_INF ("#EXT-X-STREAM-INF"),
        // so an I-frame-only master was called multivariant by this
        // check and non-multivariant by the parser. It now falls to the
        // media branch and fails the segment check honestly (no segments,
        // no playable variants).
        val isMultivariant = text.lines().any {
            it.trim().startsWith("#EXT-X-STREAM-INF")
        }
        if (!isMultivariant) {
            if (!text.contains("#EXTINF") && !text.contains("#EXT-X-TARGETDURATION")) {
                // (v1.0.14 CAUSE-2/C1) Manifest fingerprint: the 04:10 log
                // proved the verdict but not what the CDN actually returned
                // (#EXTM3U head passed, yet no segments). Byte length,
                // line count, first tag lines, and the three presence
                // booleans decide TRUE-empty vs misclassified-master
                // without re-fetching an expired token. The validator is
                // RIGHT to reject a segment-less body (RFC 8216 media
                // playlists must carry #EXTINF); this line proves which
                // shape it was.
                val tagLines = text.lines().filter { it.trim().startsWith("#") }.take(10)
                EngineLogger.log(
                    "player",
                    "validateHls no segments source=${link.source} bytes=${text.length} lines=${text.lines().size} streamInf=${text.lines().any { it.contains("#EXT-X-STREAM-INF") }} extinf=${text.contains("#EXTINF")} targetDuration=${text.contains("#EXT-X-TARGETDURATION")} tags=[${redactUrlForLog(tagLines.joinToString(" | "))}]",
                )
                return ManifestValidation(false, "HLS", false, 0, "media playlist has no segments")
            }
            // (v1.0.13 P7 fix-forward D-1) The presence check above cannot
            // see a malformed EXTINF line late in the playlist — run the
            // minimal structural check before passing the link.
            malformedExtinfLine(text)?.let { reason ->
                return ManifestValidation(false, "HLS", false, 0, reason)
            }
            return ManifestValidation(true, "HLS", false, 0)
        }
        val parsed = try {
            HlsPlaylistParser.parse(url, body)
        } catch (e: Exception) {
            // The parser's message names the failing tag/line — log it
            // (token-redacted) so the next failure is self-diagnosing.
            return ManifestValidation(false, "HLS", true, 0, "parser: ${redactUrlForLog(e.message)}")
        }
        if (parsed == null) {
            return ManifestValidation(false, "HLS", true, 0, "parser returned no multivariant playlist")
        }
        if (parsed.variants.isEmpty()) {
            return ManifestValidation(false, "HLS", true, 0, "multivariant playlist has no variants")
        }
        // Child playlists: variant URLs + audio/subtitle/video rendition
        // URLs, with the top-level token re-attached (L2) — relative
        // resolution drops the query, so a child fetched without the
        // token would 404 on a CDN that requires it.
        val variantUrls = LinkedHashSet<String>()
        parsed.variants.forEach { variantUrls += reattachToken(url, it.url.toString()) }
        val childUrls = LinkedHashSet<String>(variantUrls)
        (parsed.audios + parsed.subtitles + parsed.videos).forEach { rendition ->
            rendition.url?.let { childUrls += reattachToken(url, it.toString()) }
        }
        // (v2.1.29 E-33) Only variant failures fail the link; a dead
        // rendition/subtitle child is a warning.
        val checked = checkChildPlaylists(link, headers, childUrls.toList(), variantUrls)
        if (checked.failure != null) {
            return ManifestValidation(false, "HLS", true, checked.checked, checked.failure)
        }
        return ManifestValidation(true, "HLS", true, checked.checked)
    }

    /**
     * (v1.0.13 P3-A) DASH validation with Media3's real parser
     * (media3-exoplayer-dash, already a dependency — no new library):
     * DashManifestParser throws ParserException on a malformed MPD,
     * exactly the error ExoPlayer would raise at play time.
     */
    @OptIn(UnstableApi::class)
    private fun validateDash(link: ExtractorLink, url: String, body: String): ManifestValidation {
        return try {
            DashManifestParser().parse(
                Uri.parse(url),
                ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)),
            )
            ManifestValidation(true, "DASH", false, 0)
        } catch (e: Exception) {
            ManifestValidation(false, "DASH", false, 0, "parser: ${redactUrlForLog(e.message)}")
        }
    }

    /**
     * (v1.0.13 P3-A/L2) Re-attach the top-level URL's query (the signed
     * token) to a resolved child URL that carries none. RFC 3986 drops
     * the query on relative resolution, so a child resolved from a
     * signed master URL loses `?in=...` unless it is put back here —
     * before fetch AND before play (ExoPlayer resolves the same way, so
     * the played manifest's children need the token too; that is a
     * Phase 4 MediaSource concern, logged here for the next phase).
     * NOTE (v1.0.13 P4-A): ZaynHeaderManager.reattachToken is the SAME
     * rule, verbatim, for ExoPlayer's own child/segment requests at
     * play time — the two MUST stay identical.
     */
    private fun reattachToken(topUrl: String, childUrl: String): String {
        if (childUrl.contains("?")) return childUrl
        // (v2.1.29 E-48) Same-host only (mirrors ZaynHeaderManager).
        val topHost = try { java.net.URI(topUrl).host } catch (e: Exception) { null }
        val childHost = try { java.net.URI(childUrl).host } catch (e: Exception) { null }
        if (childHost != null && topHost != null &&
            !childHost.equals(topHost, ignoreCase = true)
        ) return childUrl
        val query = topUrl.substringAfter("?", "").substringBefore("#")
        if (query.isEmpty()) return childUrl
        val hashIdx = childUrl.indexOf('#')
        return if (hashIdx >= 0) {
            childUrl.substring(0, hashIdx) + "?" + query + childUrl.substring(hashIdx)
        } else {
            "$childUrl?$query"
        }
    }

    /**
     * (v1.0.13 P3-A/L2) Probe every child playlist of a multivariant
     * manifest (fetched in parallel, 5 s each, at most 8 — a master
     * playlist rarely declares more). A child that 404s, returns HTML,
     * is not an M3U8 manifest, or has no segments makes the whole link
     * unplayable: the link is skipped and the P2 retry moves on. (P7
     * fix-forward D-2) A child that declares variants is ALSO run through
     * HlsPlaylistParser, and a media child through the minimal EXTINF
     * check (D-1) — the status/head/segment checks alone let a malformed
     * child through to ExoPlayer. The child URI is logged token-redacted,
     * with its status.
     */
    private suspend fun checkChildPlaylists(
        link: ExtractorLink,
        headers: Map<String, String>,
        childUrls: List<String>,
        variantUrls: Set<String> = childUrls.toSet(),
    ): ChildCheckResult = coroutineScope {
        val toCheck = childUrls.take(8)
        if (childUrls.size > toCheck.size) {
            EngineLogger.log("player", "manifest children capped source=${link.source} checked=${toCheck.size} total=${childUrls.size}")
        }
        val results = toCheck.map { childUrl ->
            async {
                try {
                    val fetch = fetchManifestText(link, childUrl, headers, timeoutMs = 2500)
                    // (v1.0.14 C3) A child that is itself a multivariant
                    // master declares STREAM-INF — it must reach the D-2
                    // parser branch below, not die on the segment-presence
                    // check first (masters have no segments by nature).
                    // The no-segments arm is skipped for such children.
                    val childDeclaresVariants = fetch.body.lines().any {
                        it.trim().startsWith("#EXT-X-STREAM-INF") ||
                            it.trim().startsWith("#EXT-X-I-FRAME-STREAM-INF")
                    }
                    // (v2.5.8 audit) A valid #EXTM3U body wins
                    // over a text/html content-type (top-level
                    // parity, validateManifestFetch): the old
                    // order rejected genuine playlists from
                    // misconfigured origins on the header alone.
                    val childBodyIsManifest = fetch.body
                        .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                        .startsWith("#EXTM3U")
                    val childBodyClass = ZaynMirrorRescue
                        .classifyBody(fetch.body, fetch.tooLarge)
                        .name.lowercase()
                    EngineLogger.log(
                        "player",
                        "child host=${hostOf(childUrl)} status=${fetch.status} body=$childBodyClass source=${link.source}",
                    )
                    val basicFailure = when {
                        childBodyClass == "removed_file" ->
                            "child ${redactUrlForLog(childUrl)} file removed body=removed_file status=${fetch.status}"
                        fetch.status != 200 ->
                            "child ${redactUrlForLog(childUrl)} HTTP ${fetch.status} contentType=${fetch.contentType}"
                        fetch.contentType.startsWith("text/html") &&
                            !childBodyIsManifest ->
                            "child ${redactUrlForLog(childUrl)} HTML error page status=${fetch.status}"
                        !childBodyIsManifest ->
                            "child ${redactUrlForLog(childUrl)} not an M3U8 manifest"
                        !childDeclaresVariants && !fetch.body.contains("#EXTINF") && !fetch.body.contains("#EXT-X-TARGETDURATION") ->
                            run {
                                // (v1.0.14 CAUSE-2/C1) Manifest fingerprint,
                                // same shape as the top level (see
                                // validateHls note): length, line count,
                                // first tag lines, presence booleans.
                                val tagLines = fetch.body.lines().filter { it.trim().startsWith("#") }.take(10)
                                EngineLogger.log(
                                    "player",
                                    "child no segments source=${link.source} child=${redactUrlForLog(childUrl)} bytes=${fetch.body.length} lines=${fetch.body.lines().size} streamInf=${fetch.body.lines().any { it.contains("#EXT-X-STREAM-INF") }} extinf=${fetch.body.contains("#EXTINF")} targetDuration=${fetch.body.contains("#EXT-X-TARGETDURATION")} tags=[${redactUrlForLog(tagLines.joinToString(" | "))}]",
                                )
                                "child ${redactUrlForLog(childUrl)} media playlist has no segments"
                            }
                        else -> null
                    }
                    if (basicFailure != null) {
                        // (v2.5.8 audit) Transient/auth child HTTP
                        // (401/403/429/5xx) is marked, not fatal
                        // by itself — see the fatal selection
                        // below. Top level already treats these
                        // as UNPROVEN, never DEAD.
                        // (v2.6.2) 404/416 child answers are
                        // probe-earned too — transient, and
                        // validateManifestLink converts a
                        // no-variant-ok outcome to UNPROVEN.
                        val transientChild = fetch.status == 401 ||
                            fetch.status == 403 || fetch.status == 404 ||
                            fetch.status == 416 || fetch.status == 429 ||
                            fetch.status >= 500
                        return@async basicFailure to transientChild
                    }
                    // (v1.0.13 P7 fix-forward D-2) The checks above never
                    // parse the child body — a master + malformed child
                    // passed validation while ExoPlayer rejected it. Parse
                    // children that declare variants with the real parser;
                    // a throw fails the child (parser message, redacted).
                    // Media children get the same minimal structural check
                    // as the validateHls media branch (D-1).
                    val body = fetch.body
                    if (body.lines().any {
                            it.trim().startsWith("#EXT-X-STREAM-INF") ||
                                it.trim().startsWith("#EXT-X-I-FRAME-STREAM-INF")
                        }
                    ) {
                        try {
                            HlsPlaylistParser.parse(childUrl, body)
                        } catch (e: Exception) {
                            return@async ("child ${redactUrlForLog(childUrl)} parser: ${redactUrlForLog(e.message)}" to false)
                        }
                        // parse() returns null only for non-multivariant
                        // input, which the STREAM-INF check above excludes;
                        // a null here is not a failure.
                        null to false
                    } else {
                        malformedExtinfLine(body)?.let { reason ->
                            "child ${redactUrlForLog(childUrl)} $reason" to false
                        } ?: (null to false)
                    }
                } catch (e: Exception) {
                    // (v1.0.14 C2) Fail-OPEN on transient child failures:
                    // a 5 s timeout / transport error on one child (often
                    // an unselected rendition) must not kill a playable
                    // link — ExoPlayer only fetches the variant it plays.
                    // Verdict failures (HTTP/HTML/parser/D-1 above) stay
                    // fail-closed. A real cancellation is never swallowed.
                    when {
                        e is TimeoutCancellationException -> {
                            EngineLogger.log("player", "child unchecked transient (timeout) source=${link.source} child=${redactUrlForLog(childUrl)}")
                            null to true
                        }
                        e is kotlinx.coroutines.CancellationException -> throw e
                        e is java.io.IOException -> {
                            EngineLogger.log("player", "child unchecked transient (transport) source=${link.source} child=${redactUrlForLog(childUrl)} reason=${redactUrlForLog(e.message)}")
                            null to true
                        }
                        else -> "child ${redactUrlForLog(childUrl)} fetch failed: ${redactUrlForLog(e.message)}" to false
                    }
                }
            }
        }.awaitAll()
        // Rendition failures are non-fatal (see validateHls).
        // (v2.5.8 audit) A transient variant-child failure
        // (401/403/429/5xx) is non-fatal when another variant
        // checked OK — ExoPlayer plays one variant, and the
        // probe's headers/cookies earning a transient refusal on
        // one rendition must not kill a proven link. When NO
        // variant is OK the transient failure stays the verdict,
        // and validateManifestLink converts it to UNPROVEN
        // (fail-open), exactly like a top-level transient.
        val checked = toCheck.zip(results)
        val anyVariantOk = checked.any { (child, result) ->
            child in variantUrls && result.first == null
        }
        val fatal = checked
            .firstOrNull { (child, result) ->
                result.first != null && child in variantUrls &&
                    !(result.second && anyVariantOk)
            }
            ?.second?.first
        val transientNonFatal = checked.any { (child, result) ->
            result.first != null && result.second &&
                child in variantUrls && anyVariantOk
        }
        if (transientNonFatal) {
            EngineLogger.log("player", "manifest variant child transient failure (non-fatal, another variant ok) source=${link.source}")
        }
        val nonFatal = checked
            .firstOrNull { (child, result) -> result.first != null && child !in variantUrls }
        if (nonFatal != null) {
            EngineLogger.log("player", "manifest rendition child failed (non-fatal) source=${link.source}")
        }
        ChildCheckResult(toCheck.size, fatal)
    }

    /**
     * (v1.0.7) Validate the head of a manifest body: an M3U8 playlist
     * starts with #EXTM3U; a DASH manifest contains <MPD (after the XML
     * declaration). A leading BOM / whitespace is tolerated. Anything
     * else (empty body, JSON error, HTML, truncated playlist) is not a
     * valid manifest.
     */
    private fun isValidManifest(type: ExtractorLinkType, head: ByteArray, headLen: Int): Boolean {
        val text = head.copyOf(headLen).decodeToString()
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return when (type) {
            ExtractorLinkType.M3U8 -> text.startsWith("#EXTM3U")
            ExtractorLinkType.DASH -> text.contains("<MPD")
            else -> true
        }
    }

    private fun linkJson(r: RankedLink, index: Int): JSONObject {
        val l = r.link
        return JSONObject()
            .put("index", index)
            .put("source", l.source)
            .put("name", l.name)
            .put("url", l.url)
            .put("quality", l.quality)
            .put("qualityLabel", qualityLabel(l.quality))
            .put("type", l.type.name)
            .put("referer", l.referer)
            .put("headers", JSONObject(l.headers))
            .put("audio", r.audio ?: JSONObject.NULL)
            .put("ttfbMs", r.ttfbMs ?: JSONObject.NULL)
    }

    /** (v2.6.4 fast-play) Watch a handed-off background
     *  collection during playback: every newly arrived server is
     *  ranked (no TTFB burst — playback bandwidth first; per-host
     *  HTTP limits already apply inside the plugin's requests)
     *  and appended to the live session ranked list, so recovery
     *  can use it and the Sources panel updates live via the
     *  sourcesUpdated event. Ends when the job completes, the
     *  session is superseded, or playback stops. On completion
     *  the full list may populate the links cache (never the
     *  partial subset, never signed URLs). */
    private fun watchBackgroundCollection(ap: ActivePlay, bg: BackgroundCollection) {
        if (backgroundCollection !== bg) cancelBackgroundCollection("superseded")
        backgroundCollection = bg
        bridgeScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // (v2.11.2 F11) Incremental known-set + size check:
            // the watcher used to rebuild the known set and
            // re-serialise the whole ranked list on every append
            // batch (O(n^2)). Ranked appends are capped at the
            // same 512 collection bound.
            val known = ap.ranked.map { linkIdentityKey(it.link) }.toMutableSet()
            var lastSeenSize = -1
            while (true) {
                if (activePlay !== ap) {
                    if (backgroundCollection === bg) cancelBackgroundCollection("session-ended")
                    return@launch
                }
                val live = synchronized(bg.liveLinks) { bg.liveLinks.toList() }
                if (live.size == lastSeenSize && !bg.job.isCompleted) {
                    kotlinx.coroutines.delay(700L)
                    continue
                }
                lastSeenSize = live.size
                val fresh = live.filter {
                    isPlausiblyPlayable(it) && linkIdentityKey(it) !in known
                }.distinctBy { linkIdentityKey(it) }
                    .take((512 - ap.ranked.size).coerceAtLeast(0))
                if (fresh.isNotEmpty()) {
                    val rankedFresh = rankLinks(
                        fresh, bg.providerName,
                        isMirror(bg.api, bg.providerName),
                        measureSpeed = false,
                    )
                    if (activePlay === ap && rankedFresh.isNotEmpty()) {
                        ap.ranked = ap.ranked + rankedFresh
                        ap.attemptCap = maxOf(ap.attemptCap, ap.ranked.size)
                        rankedFresh.forEach { known.add(linkIdentityKey(it.link)) }
                        stashRanked(ap.params, ap.ranked)
                        val arr = JSONArray()
                        for ((i, r) in ap.ranked.withIndex()) arr.put(linkJson(r, i))
                        EngineLogger.log("bridge", "fast-play background servers appended +${rankedFresh.size} total=${ap.ranked.size} provider=${bg.providerName}")
                        try {
                            onEvent(
                                "sourcesUpdated",
                                JSONObject()
                                    .put("links", arr)
                                    .put("url", ap.params.str("url", ""))
                                    .put("providerName", ap.params.str("providerName", ""))
                                    .put("ep", ap.params.str("ep", "")),
                            )
                        } catch (e: Exception) {}
                    }
                }
                if (bg.job.isCompleted) break
                kotlinx.coroutines.delay(700L)
            }
            val result = try { bg.job.await() } catch (e: Exception) { null }
            if (backgroundCollection === bg) backgroundCollection = null
            val all = synchronized(bg.liveLinks) { bg.liveLinks.toList() }
            EngineLogger.log("bridge", "fast-play background collection done ok=${result?.ok} links=${all.size} provider=${bg.providerName}")
            if (result?.ok == true && all.isNotEmpty() &&
                all.none { ZaynHeaderManager.isSignedUrl(it.url) }
            ) {
                val subs = synchronized(bg.liveSubs) { bg.liveSubs.toList() }
                resolvedLinksCache[bg.cacheKey] = ResolvedLinksEntry(
                    ResolvedLinks(bg.api, all, subs, partial = false),
                    System.currentTimeMillis(),
                )
            }
        }
    }

    /** Options collected so far by a streaming links() resolve.
     * Source/quality/type only — no ranking/TTFB work; the final
     * links() reply remains authoritative. */
    private fun linksPartial(params: JSONObject): JSONObject {
        val snap = liveLinkSnapshots[stashKey(params)] ?: emptyList()
        val arr = JSONArray()
        for ((i, l) in snap.withIndex()) {
            arr.put(
                JSONObject()
                    .put("index", i)
                    .put("source", l.source)
                    .put("name", l.name)
                    .put("quality", l.quality)
                    .put("qualityLabel", qualityLabel(l.quality))
                    .put("type", l.type.name),
            )
        }
        return ok(JSONObject().put("links", arr).put("partial", true))
    }

    // (v2.8.9) Real HLS variant heights per source, cached by
    // manifest URL hash (10 min). A CNC/NewTV server is ONE
    // HLS master link whose quality field is a single number
    // (or Unknown), so the download sheet showed one fixed
    // quality that could not be changed although the master
    // really carries 480/720/1080 variants. Expansion reads
    // the master's own RESOLUTION list — every row offered is
    // a real variant, nothing invented.
    private val hlsVariantCache =
        ConcurrentHashMap<String, Pair<List<Int>, Long>>()

    private suspend fun hlsVariantHeights(link: ExtractorLink): List<Int> {
        val key = sha256Hex16(link.url)
        hlsVariantCache[key]?.let { (heights, at) ->
            if (System.currentTimeMillis() - at < 10 * 60_000L) return heights
        }
        val heights = try {
            val fetch = fetchManifestText(
                link, link.url, ZaynHeaderManager.headersFor(link), timeoutMs = 4_000L,
            )
            if (fetch.status !in 200..299) emptyList()
            else Regex("RESOLUTION=\\d+x(\\d+)")
                .findAll(fetch.body)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .filter { it in 144..4320 }
                .distinct().sortedDescending().toList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        if (hlsVariantCache.size > 64) hlsVariantCache.clear()
        hlsVariantCache[key] = heights to System.currentTimeMillis()
        return heights
    }

    /** Append one option row per real HLS variant height for
     * each source's first M3U8 link (bounded: 6 sources). */
    private suspend fun appendHlsVariantOptions(
        arr: JSONArray,
        ranked: List<RankedLink>,
    ) {
        val firstHlsBySource = ranked.map { it.link }
            .filter {
                it.type == ExtractorLinkType.M3U8 ||
                    it.url.substringBefore('?')
                        .endsWith(".m3u8", ignoreCase = true)
            }
            .distinctBy { it.source }
            .take(6)
        if (firstHlsBySource.isEmpty()) return
        val heightsBySource = coroutineScope {
            firstHlsBySource.map { link ->
                async { link.source to hlsVariantHeights(link) }
            }.awaitAll()
        }
        for ((source, heights) in heightsBySource) {
            for (h in heights) {
                arr.put(
                    JSONObject()
                        .put("index", arr.length())
                        .put("source", source)
                        .put("name", source)
                        .put("quality", h)
                        .put("qualityLabel", qualityLabel(h))
                        .put("type", "M3U8")
                        .put("variant", true),
                )
            }
        }
    }

    private suspend fun links(params: JSONObject): JSONObject {
        // (v2.6.4 fast-play) Sources for the CURRENT play serves
        // the live session list — including servers the background
        // collection appended during playback — instead of a
        // second loadLinks against the same provider.
        val apLive = activePlay
        if (apLive != null && apLive.ranked.isNotEmpty() &&
            stashKey(params) == stashKey(apLive.params)
        ) {
            val arr = JSONArray()
            for ((i, r) in apLive.ranked.withIndex()) arr.put(linkJson(r, i))
            return ok(JSONObject().put("links", arr).put("subtitles", subtitlesJson(apLive.providerSubtitles)).put("partial", backgroundCollection != null))
        }
        // (audit P1 #15) Repo-scoped when the caller sends repoId;
        // blank keeps the global fallback for old callers.
        val streamKey = if (params.optBoolean("streamOptions", false)) {
            stashKey(params).also { k ->
                if (liveLinkSnapshots.size > 16) liveLinkSnapshots.clear()
                liveLinkSnapshots[k] = emptyList()
            }
        } else null
        val (resolved, reason) = resolveLinks(
            params,
            params.str("repoId", "").takeIf { it.isNotBlank() },
            graceMs = 3_500L,
            onSnapshot = streamKey?.let { k ->
                { snap: List<ExtractorLink> -> liveLinkSnapshots[k] = snap }
            },
        )
        if (resolved == null) {
            return if (reason == "no_data") err("no_data", "This title has no playable data")
            else err("provider_not_found", "Provider not found")
        }
        if (resolved.links.isEmpty()) {
            // (v1.0.23 D) Cold mirror probe: the provider was still
            // finding its server when the play budget ran out — say so
            // instead of the generic timeout, so a retry that would
            // fail identically is not presented as "try again".
            return if (resolved.coldProbeTimeout) err("mirror_probe_timeout", "The provider is still finding its server — try again in a moment")
            else if (resolved.timedOut) err("timeout", "Loading the links timed out — try again")
            else err("no_links", "No playable links found")
        }
        val ranked = rankLinks(resolved.links, params.str("providerName", ""), isMirror(resolved.api, params.str("providerName", "")))
        stashRanked(params, ranked, resolved)
        if (ranked.isEmpty()) {
            // (v0.2.11) C-8: links existed but all were torrent/magnet.
            return err("torrent_only", "This provider only has torrent links, which are not supported")
        }
        val arr = JSONArray()
        for ((i, r) in ranked.withIndex()) arr.put(linkJson(r, i))
        // (v2.8.9) Download sheet: expand each HLS master's
        // real variant heights as selectable qualities.
        if (params.optBoolean("streamOptions", false)) {
            appendHlsVariantOptions(arr, ranked)
        }
        // (v2.11.4 P3) Same header-carrying shape as play/manual.
        return ok(JSONObject().put("links", arr).put("subtitles", subtitlesJson(resolved.subtitles)).put("partial", resolved.partial))
    }

    // (v1.0.12 §7) Serialized entry point: one play() at a time, and a
    // repeated bridge request id returns the cached reply. The bridge id is
    // threaded through call() from MainActivity; nextEp calls play() with a
    // null id (no bridge id exists for an internal re-play).
    /** (v2.1.54) One coherent play/links budget from the stored
     *  stream-timeout (timeoutSec 1..300): two resolve legs plus
     *  probing headroom, floor 90 s. */
    private fun playBudgetMs(params: JSONObject): Long {
        val timeoutSec = params.optInt("timeoutSec", 30).coerceIn(1, 300)
        // (v2.6.1) Every foreground resolve now has the 120 s leg
        // floor inside a >=150 s deadline (mirror parity for
        // direct scrapers too), so the outer budget is that
        // deadline + a 30 s ranking/probe reserve for ALL
        // providers — the old 90/120 s outer cap would have cut
        // the new deadline off. A larger user setting scales it
        // exactly like the resolve deadline (1.5x, capped 450 s).
        val effectiveSec = maxOf(timeoutSec, 120)
        val resolveDeadlineMs =
            (effectiveSec * 1_500L).coerceIn(150_000L, 450_000L)
        return resolveDeadlineMs + 30_000L
    }

    /** (v2.2.0, widened v2.6.1) Dispatch cap for
     * externalPlay/downloadStart: same deadline+reserve shape
     * as playBudgetMs; 90 s cut the resolve deadline off. */
    private fun outerCapMs(params: JSONObject): Long =
        playBudgetMs(params)

    private suspend fun play(params: JSONObject, requestId: String? = null): JSONObject {
        // (v1.0.14 P4 rank 4) Bounded one-use dedup (see field comment):
        // same id + same params within 60 s returns the cached reply
        // ONCE; the cache is then cleared.
        if (requestId != null && requestId == lastPlayRequestId && lastPlayResult != null &&
            System.currentTimeMillis() - lastPlayAtMs <= 60_000 &&
            params.toString().hashCode() == lastPlayParamsHash
        ) {
            val cached = lastPlayResult!!
            lastPlayRequestId = null
            lastPlayResult = null
            EngineLogger.log("player", "play dedup request=$requestId — returning cached reply (one-use, consumed)")
            return cached
        }
        // (audit P2 #36 / W7-4) Native bound matching the 90 s JS
        // wait: resolveLinks runs to 300 s when the link-timeout
        // setting is 300, and play is NOT cancellable from JS — a
        // stuck play used to hold playMutex past the JS rejection and
        // queue every later play behind it. The kill releases the
        // mutex (withLock releases on cancellation) and surfaces as
        // the MainActivity "timeout" reply. Default-safe today
        // (30 s -> worst 60 s < 90 s); the bound holds at 300.
        // (v2.1.54) Budget follows the user's stream-timeout
        // setting: the fixed 90 s killed slow-but-valid resolves
        // (default path alone can take 60 s resolve + probing, and
        // "Unlimited" 300 s could never resolve past 90 s).
        val generation = playGenerationCounter.incrementAndGet()
        val previousJob = activePlayJob
        if (previousJob != null && previousJob.isActive) {
            EngineLogger.log(
                "player",
                "play supersedes previous resolve generation=$generation",
            )
            previousJob.cancel()
        }
        val job = bridgeScope.async(kotlinx.coroutines.Dispatchers.IO) {
            withTimeout(playBudgetMs(params)) {
                // Bounded mutex wait: normally the cancelled
                // holder releases at once. A holder blocked in
                // non-cooperative plugin code cannot; after 5 s
                // this (latest-generation) play proceeds without
                // the mutex rather than queueing for minutes.
                val acquired = withTimeoutOrNull(5_000L) {
                    playMutex.lock()
                    true
                } ?: false
                try {
                    playInternal(params, requestId, generation)
                } finally {
                    if (acquired) playMutex.unlock()
                }
            }
        }
        activePlayJob = job
        val result = try {
            job.await()
        } catch (e: CancellationException) {
            // Superseded by a newer play tap (or outer timeout):
            // honest reply for this request, never a hang. Outer
            // cancellation of THIS caller still propagates.
            if (generation != playGenerationCounter.get()) {
                return err("superseded", "Superseded by a newer play request")
            }
            throw e
        } finally {
            if (activePlayJob === job) activePlayJob = null
        }
        if (requestId != null && generation == playGenerationCounter.get()) {
            lastPlayRequestId = requestId
            lastPlayResult = result
            lastPlayParamsHash = params.toString().hashCode()
            lastPlayAtMs = System.currentTimeMillis()
        }
        return result
    }

    // (v1.0.12 §7) One log line on every early return, so the next log can
    // classify a play that died before playActive (the c31–c36 residue).
    private fun reject(code: String, message: String, requestId: String?, detail: String? = null): JSONObject {
        cancelBackgroundCollection("play-rejected")
        EngineLogger.log("player", "play rejected $code request=${requestId ?: "?"}${if (detail != null) " detail=$detail" else ""}")
        return err(code, message, detail)
    }

    private suspend fun playInternal(
        params: JSONObject,
        requestId: String? = null,
        generation: Long = -1L,
    ): JSONObject {
        // No engine guard: ExoPlayer is the only engine, so a
        // persisted engine value naming the removed player is never read
        // (the setting no longer exists — EngineStore rejects it as
        // unknown_setting). Routing happens in playActive() below; link
        // resolution, probe, ranking and auto-retry above it are
        // engine-independent and untouched.
        lastProbeSkipReason = null
        // (v2.1.43 audit) A NEW play clears the previous session's
        // dead-session latch NOW, at resolve start — it used to clear
        // only after a link was picked, so a seek/resume tapped while
        // this play was still resolving hit the OLD session's latch
        // and manufactured a false "Playback error" overlay over the
        // loading screen. If this play is rejected, its own error
        // reply tells the user; the old latch must not speak for it.
        playbackFailed = false
        lastPlaybackErrorClass = null
        // (v2.1.54) The old session stops owning recovery/controls
        // NOW, not after this resolve: its retry job is cancelled
        // and a late error from it can no longer resurrect it.
        cancelRetry()
        cancelBackgroundCollection("new-play")
        activePlay = null
        val mode = params.str("mode", store.getSettingString("mode", "auto"))
        val titleForLog = params.str("title", "")
        val linkIndexForLog = if (params.has("linkIndex") && !params.isNull("linkIndex")) params.optInt("linkIndex", -1) else -1
        EngineLogger.log("player", "play request ${requestId ?: "?"} linkIndex=$linkIndexForLog mode=$mode")
        // (v1.0.20 P21-B3) First-frame timing anchor: request start +
        // link-resolve duration; noteFirstFrame() completes the pair.
        val playT0 = System.currentTimeMillis()
        lastPlayT0Ms = playT0
        lastPlaySession = requestId ?: "play-$playT0"
        lastPlayTitle = titleForLog
        lastPlayResolveMs = -1L
        // (v2.2.7) Explicit server pick with a fresh manual
        // stash: play from the exact list the user saw, no
        // second loadLinks. Identity (linkUrl/source/quality)
        // is still validated below against this list.
        val stashHit = if (linkIndexForLog >= 0) {
            manualStash[stashKey(params)]?.takeIf { stash ->
                System.currentTimeMillis() - stash.atMs < 90_000L &&
                    stash.ranked.isNotEmpty() &&
                    // Identity must be in the stashed list; a
                    // pick from an older list resolves fresh
                    // instead of failing stale against this one.
                    params.str("linkUrl", "").let { want ->
                        want.isBlank() || stash.ranked.any { it.link.url == want }
                    }
            }
        } else {
            null
        }
        val resolved: ResolvedLinks
        val ranked: List<RankedLink>
        if (stashHit != null) {
            EngineLogger.log("player", "manual pick reuses stashed resolve links=${stashHit.ranked.size} ageMs=${System.currentTimeMillis() - stashHit.atMs}")
            resolved = stashHit.resolved
            ranked = stashHit.ranked
            lastPlayResolveMs = 0L
        } else {
            // (v2.4.6) A title whose URL just failed (recorded
            // for 10 min) must mint fresh on the next auto play
            // instead of replaying the 60 s resolved-links cache
            // entry holding that dead link (SonyLIV 502 log:
            // manual Retry 2 s after failure = cache hit, same
            // .mpd, same 502). Explicit server picks keep the
            // cache: the user's choice wins.
            val titleFailedRecently = linkIndexForLog < 0 &&
                failedUrlsFor(
                    library.progressKey(
                        params.str("url", ""),
                        params.str("providerName", ""),
                        params.str("ep", ""),
                    ),
                ).isNotEmpty()
            val (resolvedOrNull, reason) = resolveLinks(
                params,
                bypassLinksCache = titleFailedRecently,
                // (v2.6.4 fast-play) Auto play only — manual
                // server list / explicit pick / download keep
                // collecting to completion exactly as before.
                fastPlay = mode == "auto" && linkIndexForLog < 0,
            )
            lastPlayResolveMs = System.currentTimeMillis() - playT0
            if (resolvedOrNull == null) {
                return if (reason == "no_data") reject("no_data", "This title has no playable data", requestId)
                else reject("provider_not_found", "Provider not found", requestId)
            }
            if (resolvedOrNull.links.isEmpty()) {
                // (v1.0.23 D) Cold mirror probe — distinct cause, see links().
                return if (resolvedOrNull.coldProbeTimeout) reject("mirror_probe_timeout", "The provider is still finding its server — try again in a moment", requestId)
                else if (resolvedOrNull.timedOut) reject("timeout", "Loading the links timed out — try again", requestId)
                else reject("no_links", "No playable links found", requestId)
            }
            resolved = resolvedOrNull
            ranked = rankLinks(resolved.links, params.str("providerName", ""), isMirror(resolved.api, params.str("providerName", "")))
        }
        if (ranked.isEmpty()) return reject("torrent_only", "This provider only has torrent links, which are not supported", requestId)
        // (v2.1.12) Banner-Retry gap: filter URLs this title failed on
        // within the last 10 min — auto picks only (an explicit server
        // pick is the user's choice; the manual list shows everything).
        // Never filter everything away: if every link failed, keep the
        // full list (the retry tries them again rather than failing
        // with "no links").
        val contentKeyForFailed = library.progressKey(params.str("url", ""), params.str("providerName", ""), params.str("ep", ""))
        val failedForTitle = failedUrlsFor(contentKeyForFailed)
        val rankedFiltered = if (failedForTitle.isEmpty()) ranked else {
            val kept = ranked.filter { it.link.url !in failedForTitle }
            if (kept.isNotEmpty()) kept else ranked
        }
        val linkIndex = if (params.has("linkIndex") && !params.isNull("linkIndex")) params.optInt("linkIndex", -1) else -1
        if (mode == "manual" && linkIndex < 0) {
            stashRanked(params, ranked, resolved)
            val arr = JSONArray()
            for ((i, r) in ranked.withIndex()) arr.put(linkJson(r, i))
            return ok(JSONObject().put("links", arr).put("manual", true).put("subtitles", subtitlesJson(resolved.subtitles)))
        }
        // (v2.1.29 E-32) Explicit pick by identity, not bare index:
        // params identity wins, else the stashed ranked list the user
        // actually saw. A stale pick is an honest error, never an
        // auto-pick of a different server.
        var explicitIndex = false
        var pickedIdx = -1
        var reusedPick = false
        if (linkIndex >= 0) {
            val contentKey0 = library.progressKey(
                params.str("url", ""), params.str("providerName", ""),
                params.str("ep", ""),
            ).ifBlank { params.str("title", "") }
            val stash = lastRankedIdentities[contentKey0]
                ?.takeIf { System.currentTimeMillis() - it.first < 600_000 }
                ?.second?.getOrNull(linkIndex)
            val wantUrl = params.str("linkUrl", "").ifBlank { stash?.getOrNull(0) ?: "" }
            val wantSource = params.str("linkSource", "").ifBlank { stash?.getOrNull(1) ?: "" }
            val wantQuality = if (params.has("linkQuality") && !params.isNull("linkQuality")) {
                params.optInt("linkQuality", -1).takeIf { it >= 0 }
            } else {
                stash?.getOrNull(2)?.toIntOrNull()
            }
            val found = when {
                wantUrl.isNotBlank() -> ranked.indexOfFirst { it.link.url == wantUrl }
                wantSource.isNotBlank() -> ranked.indexOfFirst {
                    it.link.source == wantSource &&
                        (wantQuality == null || it.link.quality == wantQuality)
                }
                linkIndex in ranked.indices -> linkIndex
                else -> -1
            }
            if (found < 0) {
                return reject(
                    "stale_server",
                    "That server is no longer available — pick again",
                    requestId,
                )
            }
            explicitIndex = true
            pickedIdx = found
        }
        val playRanked = if (explicitIndex) ranked else rankedFiltered
        if (!explicitIndex) {
            // (v2.1.29) Reuse: prefer the last-played link within the
            // reuse window, validated + probed first.
            val title0 = params.str("title", "")
            val contentKey0 = library.progressKey(
                params.str("url", ""), params.str("providerName", ""),
                params.str("ep", ""),
            )
            if (store.getSettingBoolean("reuse", true) && title0.isNotBlank()) {
                val last = lastLinkEntry(title0, contentKey0)
                val durH = parseHours(store.getSettingString("reuseDur", "24h"))
                if (last != null &&
                    System.currentTimeMillis() - last.optLong("atMs", 0) < durH * 3600_000L
                ) {
                    val lastUrl = last.str("url", "")
                    val lastSource = last.str("source", "")
                    val lastQuality = last.optInt("quality", -1)
                    val reuseIdx = when {
                        lastUrl.isNotBlank() ->
                            playRanked.indexOfFirst { it.link.url == lastUrl }
                        lastSource.isNotBlank() -> playRanked.indexOfFirst {
                            it.link.source == lastSource && it.link.quality == lastQuality
                        }
                        else -> -1
                    }
                    if (reuseIdx >= 0 && !isUnsupportedDrm(playRanked[reuseIdx].link) &&
                        (isMirror(resolved.api, params.str("providerName", "")) ||
                            probePlayable(playRanked[reuseIdx].link, params.str("providerName", "")))
                    ) {
                        pickedIdx = reuseIdx
                        reusedPick = true
                    }
                }
            }
            // (v1.0.5 B1) Probe the candidates BEFORE playing (Auto
            // only — an explicit server pick is the user's choice; a bad
            // explicit pick is handled by the auto-retry instead). The
            // first candidate that looks playable wins.
            // (v2.1.15) Probe EVERY ranked link, not just the top 3: the
            // resolution ladder puts the playable link 4th or lower
            // whenever the preferred (and faster) links are unplayable,
            // and the old cap failed the play with "No playable links
            // found" while a playable link sat untried — the same walk
            // the retry chain already does (retryNextLink /
            // reresolveAndRetry probe every untried link).
            // (v2.1.29 E-33) Probe top-N with a time budget; the retry
            // chain still walks the rest on playback error.
            // (v2.2.7) Mirror: skip TTFB (rankLinks) and the
            // manifest probe entirely — play the top ranked
            // link directly, like CloudStream and like manual
            // picks already did. Probing signed mirror links
            // burned tokens and its 403/429 verdicts rejected
            // playable candidates (intermittent stuck).
            if (pickedIdx < 0 &&
                isMirror(resolved.api, params.str("providerName", ""))
            ) {
                pickedIdx = playRanked.indexOfFirst { !isUnsupportedDrm(it.link) }
                if (pickedIdx >= 0) {
                    EngineLogger.log("player", "mirror probe skipped — top ranked link idx=$pickedIdx source=${playRanked[pickedIdx].link.source}")
                    // CloudStream-parity diagnostic: everything
                    // that could make Zayn's mint differ from
                    // CloudStream's on the same phone, in one
                    // line — plugin class, cached base host,
                    // master host, warm-slot mint or fresh,
                    // header keys + cookie NAMES (never
                    // values), referer host, DNS mode.
                    val pickedLink = playRanked[pickedIdx].link
                    val pickedHeaders =
                        ZaynHeaderManager.headersFor(pickedLink)
                    val cookieNames = pickedHeaders.entries
                        .firstOrNull {
                            it.key.equals("cookie", ignoreCase = true)
                        }?.value?.split(';')
                        ?.map { it.substringBefore('=').trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.joinToString(",") ?: "-"
                    EngineLogger.log(
                        "player",
                        "mirror-parity provider=${params.str("providerName", "")} apiClass=${resolved.api.javaClass.simpleName} baseHost=${mirrorApiBaseHost() ?: "-"} masterHost=${hostOf(pickedLink.url)} fromWarmSlot=${resolved.fromWarmSlot} partial=${resolved.partial} links=${playRanked.size} headerKeys=${pickedHeaders.keys.sorted().joinToString(",")} cookieNames=$cookieNames refererHost=${hostOf(pickedLink.referer)} dnsMode=${EngineApp.dnsMode}",
                    )
                }
            }
            val probeDeadline = System.currentTimeMillis() + 20_000
            var probes = 0
            var firstUnprobedIdx = -1
            // (v2.1.46 fast play) Probe the top candidates in
            // PARALLEL (each capped, fail-open): sequential probing
            // paid every dead/slow server's full manifest fetch
            // (up to 7 s) before trying the next, so play started
            // seconds after the click. Highest-ranked playable
            // still wins; the walk below covers the rest.
            val probedHead = mutableSetOf<Int>()
            if (pickedIdx < 0) {
                val headIdx = playRanked.indices
                    .filter { !isUnsupportedDrm(playRanked[it].link) }
                    .take(4)
                if (headIdx.isNotEmpty()) {
                    probedHead += headIdx
                    probes += headIdx.size
                    // (v2.1.74) Probe-head RACE, 800 ms: awaitAll
                    // waited for the slowest of the top 4 (3 s cap)
                    // even when a playable verdict was already in.
                    // Highest-ranked playable among verdicts that
                    // land inside the race wins; at the deadline
                    // with probes still pending and no playable
                    // verdict, fail open on the highest-ranked
                    // not-proven-dead candidate (the retry chain
                    // walks the rest on error). All-dead verdicts
                    // fall through to the sequential walk below.
                    // (v2.1.87 playback audit) Probe race on
                    // VERDICTS, not booleans: a PROVEN mirror beats
                    // a pending/unproven higher candidate after an
                    // 800 ms grace for that candidate to prove
                    // itself; the old race fail-opened the pending
                    // (often dead) first mirror at 800 ms and a
                    // signed link's instant "true" beat proven
                    // mirrors. Bound is 2.5 s: proven > unproven >
                    // pending, highest rank inside each class.
                    // Jobs run on bridgeScope and are cancelled,
                    // never joined: blocking probe reads must not
                    // hold the pick hostage (probeClient's
                    // callTimeout bounds them anyway).
                    val raceStartMs = System.currentTimeMillis()
                    val jobs = headIdx.map { i ->
                        i to bridgeScope.async {
                            withTimeoutOrNull(3_000L) {
                                probeVerdict(
                                    playRanked[i].link,
                                    params.str("providerName", ""),
                                )
                            } ?: ProbeVerdict.UNPROVEN
                        }
                    }
                    fun verdictOf(i: Int): ProbeVerdict? {
                        val job = jobs.first { it.first == i }.second
                        if (!job.isCompleted) return null
                        return try {
                            job.getCompleted()
                        } catch (t: Throwable) {
                            ProbeVerdict.DEAD
                        }
                    }
                    var pick = -1
                    while (true) {
                        val elapsedMs =
                            System.currentTimeMillis() - raceStartMs
                        val proven = headIdx.firstOrNull {
                            verdictOf(it) == ProbeVerdict.PROVEN
                        }
                        if (proven != null) {
                            val higherPending = headIdx
                                .filter { it < proven }
                                .any { verdictOf(it) == null }
                            if (!higherPending || elapsedMs >= 250L) {
                                pick = proven
                                break
                            }
                        }
                        val allDone = headIdx.all { verdictOf(it) != null }
                        if (allDone) {
                            pick = proven ?: headIdx.firstOrNull {
                                verdictOf(it) == ProbeVerdict.UNPROVEN
                            } ?: -1
                            break
                        }
                        if (elapsedMs >= 900L) {
                            pick = proven ?: headIdx.firstOrNull {
                                verdictOf(it) == ProbeVerdict.UNPROVEN
                            } ?: headIdx.firstOrNull {
                                verdictOf(it) == null
                            } ?: -1
                            break
                        }
                        delay(25L)
                    }
                    jobs.forEach { it.second.cancel() }
                    if (pick >= 0) {
                        EngineLogger.log(
                            "player",
                            "probe race pick idx=$pick verdict=${verdictOf(pick)} elapsedMs=${System.currentTimeMillis() - raceStartMs}",
                        )
                    }
                    pickedIdx = pick
                }
            }
            for (i in playRanked.indices) {
                if (pickedIdx >= 0) break
                if (i in probedHead) continue // already probed in parallel above
                val c = playRanked[i]
                if (isUnsupportedDrm(c.link)) continue
                if (probes >= 12 || System.currentTimeMillis() > probeDeadline) {
                    // (v2.1.43) Remember the first candidate the probe
                    // budget never reached — it must not be reported
                    // as "no playable links" below.
                    if (firstUnprobedIdx < 0) firstUnprobedIdx = i
                    break
                }
                probes++
                if (probePlayable(c.link, params.str("providerName", ""))) {
                    pickedIdx = i
                    break
                }
                EngineLogger.log("player", "play skipped unplayable pick ${c.link.source} ${redactUrlForLog(c.link.url)}")
            }
            if (pickedIdx < 0 && firstUnprobedIdx >= 0) {
                // (v2.1.43) Proven gap: the probe cap/deadline stopped
                // the walk with untried candidates remaining, and the
                // play then errored "No playable links found" after a
                // long wait although a playable link sat untried.
                // Fail open on the first untried candidate exactly
                // like a validation-unavailable probe; the playback
                // retry chain still walks the rest on error.
                pickedIdx = firstUnprobedIdx
                EngineLogger.log("player", "play probe budget spent — failing open on untried candidate ${playRanked[pickedIdx].link.source}")
            }
            if (pickedIdx < 0) {
                // (v1.0.14 CAUSE-2) Say WHY: the validator's verdict (e.g.
                // "media playlist has no segments") rides in detail, so
                // the toast names the cause instead of the generic line.
                // engineErrText appends detail verbatim (SEEK-TRACE §4b).
                return if (lastProbeSkipReason != null) {
                    reject("playback_error", "No playable links found", requestId, lastProbeSkipReason)
                } else {
                    reject("playback_error", "No playable link found — the best links look like web pages, not video", requestId)
                }
            }
        }
        val picked = playRanked[pickedIdx]
        val link = picked.link
        if (isUnsupportedDrm(link)) {
            return reject("playback_error", "This stream uses DRM, which is not supported", requestId)
        }
        // (v1.0.12 §7) Same title + same explicit link while that session is
        // already loaded: return ok with the existing session instead of
        // re-preparing. Auto re-plays (linkIndex -1) and other-server picks
        // never match, and an ended session (hasActiveMedia false) replays.
        val title = params.str("title", "")
        val ap0 = activePlay
        if (explicitIndex && ap0 != null && ap0.title == title && ap0.index == pickedIdx &&
            ap0.ranked.getOrNull(ap0.index)?.link?.url == ranked.getOrNull(pickedIdx)?.link?.url &&
            player.hasActiveMedia()
        ) {
            EngineLogger.log("player", "play dedup same title+link session=${ap0.session} request=${requestId ?: "?"} — returning existing session")
            val existing = ap0.ranked[ap0.index]
            return ok(
                JSONObject()
                    .put("playing", true)
                    .put(
                        "link",
                        JSONObject()
                            .put("source", existing.link.source)
                            .put("qualityLabel", qualityLabel(existing.link.quality))
                            .put("audio", existing.audio ?: JSONObject.NULL),
                    )
                    .put("reused", true),
            )
        }
        // (v1.0.18 P17-09) Reuse is content-keyed (url + provider +
        // episode), never bare-title.
        val contentKey = library.progressKey(
            params.str("url", ""),
            params.str("providerName", ""),
            params.str("ep", ""),
        )
        var reused = reusedPick
        // (v1.0.14 G1c) An explicit startAtSec (even 0) from the UI is
        // authoritative — JS always sends it now, so a "start at 0"
        // decision can no longer fall through to a stored position. The
        // fallback below only fires for callers that omit the key, and it
        // is content-keyed too (url + provider + episode), never bare-title.
        // (v1.0.18 P17-08) resume=false forces startAtSec 0 even for an
        // explicit startAtSec: the setting is the user's word, and the
        // resume prompt is not shown when resume is off, so no legitimate
        // caller sends a resume position in that state. (V1.0.14 G1c's
        // explicit-startAtSec authority applies while resume is ON.)
        val startAtSec = when {
            !store.getSettingBoolean("resume", true) -> 0
            params.has("startAtSec") -> params.optInt("startAtSec", 0)
            title.isNotBlank() ->
                library.progressGet(
                    title,
                    params.str("url", ""),
                    params.str("providerName", ""),
                    params.str("ep", ""),
                ).optInt("posSec", 0)
            else -> 0
        }
        // (v1.0.4) Never seek past the saved end of THIS title: a stale
        // resume (e.g. another title's 23 min) used to seek past the end,
        // which ended playback at once ("starts at 23 min then cuts").
        val savedDurSec = library.progressGet(
            title,
            params.str("url", ""),
            params.str("providerName", ""),
            params.str("ep", ""),
        ).optInt("durSec", 0)
        val safeStartSec = if (startAtSec > 0 && savedDurSec > 0 && startAtSec >= savedDurSec - 30) 0 else startAtSec
        // (v1.0.18 P17-03) subLang "Off" used to fall through to "bn"
        // (audioCodeOf("Off") returns null -> ?: "bn"), so subtitles
        // still showed. Off now suppresses every subtitle input.
        val subLangOff = store.getSettingString("subLang", "বাংলা") == "Off"
        val subLangCode = if (subLangOff) null else audioCodeOf(store.getSettingString("subLang", "বাংলা")) ?: "bn"
        // (v1.0.18 P17-02) subFilter: only subtitles in the chosen language
        // may be picked — the preferred-language pick AND the fallback.
        val filterCode = store.getSettingString("subFilter", "All").let { if (it == "All") null else audioCodeOf(it) }
        // (v1.0.22 B) In-player subtitle pick (JS curSubSel, via playParamsFor) beats the Settings pick: a provider URL rides as the subtitle, Off suppresses every subtitle input (including a downloaded text). No pick -> Settings behaviour unchanged.
        val subUrlOverride = if (params.has("subtitleUrl") && !params.isNull("subtitleUrl")) params.str("subtitleUrl") else null
        val subOffOverride = params.optBoolean("subtitleOff", false)
        val providerSub = if (subOffOverride || subUrlOverride != null) null else resolved.subtitles.firstOrNull { (it.langTag == subLangCode || it.lang == subLangCode) && (filterCode == null || it.langTag == filterCode || it.lang == filterCode) }
            ?: if (subOffOverride || subUrlOverride != null) null else resolved.subtitles.firstOrNull { filterCode == null || it.langTag == filterCode || it.lang == filterCode }
        val subtitleText = if (subOffOverride) null else if (params.has("subtitleText") && !params.isNull("subtitleText")) params.str("subtitleText") else null
        val subtitleLang = if (subOffOverride) null else if (params.has("subtitleLang")) params.str("subtitleLang") else subLangCode
        val subtitleUrl = subUrlOverride ?: providerSub?.url
        // (v2.11.2) Headers for whichever subtitle was picked:
        // the provider's own for an auto pick, the bridge-carried
        // ones for an in-player pick. Off/text picks carry none.
        val subtitleHeaders = if (subOffOverride || subtitleText != null) {
            emptyMap()
        } else if (subUrlOverride != null) {
            val raw = params.optJSONObject("subtitleHeaders")
            val map = LinkedHashMap<String, String>()
            if (raw != null) {
                val keys = raw.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    map[k] = raw.optString(k, "")
                }
            }
            subtitleHeadersOf(map)
        } else {
            subtitleHeadersOf(providerSub?.headers)
        }
        val playLink = ZaynPlayer.PlayLink(
            url = link.url,
            source = link.source,
            qualityLabel = qualityLabel(link.quality),
            audio = picked.audio,
            referer = link.referer,
            headers = ZaynHeaderManager.headersFor(link),
            type = effectiveLinkType(link),
            maxHeightCap = qualityValue(store.getSettingString("res", "1080p")),
            drm = drmInfoOf(link),
            // (v2.1.87) The provider's video interceptor, finally
            // called (it never was anywhere in this app).
            videoInterceptor = try {
                resolved.api.getVideoInterceptor(link)
            } catch (e: Exception) {
                EngineLogger.log("player", "getVideoInterceptor failed ${e.javaClass.simpleName}")
                null
            },
        )
        // (v1.0.13 P2-B T1) Log PlayLink.url (token-redacted) at construction:
        // the V1.0.12 log showed the probe validating one token and the player
        // preparing another (INVESTIGATION-4 §3.6 T1) — with the URL logged at
        // construction, buildMediaItem and prepare, a second play path (if one
        // exists) becomes visible.
        EngineLogger.log("player", "playLink constructed url=${redactUrlForLog(link.url)} source=${link.source}${tokenAgeSuffix(link.url)}")
        // (v1.0.12 §7/§8) The session id is fixed BEFORE playActive so the
        // players' diagnostics carry it, and so the session the retry guard
        // reads is the one that just started.
        playSessionCounter++
        val session = playSessionCounter
        player.diagSessionId = session
        // (v2.1.54) Arm the session BEFORE starting media, so an
        // instant error's recovery hook sees this session, not null.
        // (v2.11.2 F12) A superseded resolve must never install
        // its session over the newer play's.
        if (generation >= 0 && generation != playGenerationCounter.get()) {
            EngineLogger.log(
                "player",
                "play superseded before session install generation=$generation",
            )
            return err("superseded", "Superseded by a newer play request")
        }
        val newActivePlay = ActivePlay(playRanked, pickedIdx, 1, session, safeStartSec, subtitleText, subtitleLang, subtitleUrl, title, params, subtitleHeaders = subtitleHeaders, providerSubtitles = resolved.subtitles, triedUrls = ConcurrentHashMap.newKeySet<String>().apply { add(triedIdentity(link)) }, api = resolved.api)
        activePlay = newActivePlay
        // (v2.6.4 fast-play) Remaining servers keep loading in
        // the background during playback and append live.
        resolved.background?.let { watchBackgroundCollection(newActivePlay, it) }
        playActive(playLink, safeStartSec * 1000L, subtitleText, subtitleLang, subtitleUrl, cacheSizeBytes(), bufferLevel(), preferredAudioLang(picked.audio), subtitleHeaders)
        // (v1.0.13 P2-C P7) Player Selected.
        providerDiag("P7", "Player Selected", "engine=exoplayer", params.str("providerName", ""))
        // (v2.1.12) Arm the auto-retry session (attempt 1 of
        // ranked.size, floor 2) and name the picked link (URL + type +
        // quality) in the log. The tried-set starts with the picked URL.
        // (v1.0.13 P6-C) A new play clears the dead-session latch from any
        // earlier failed session — the new session owns the controls now.
        playbackFailed = false
        lastPlaybackErrorClass = null
        EngineLogger.log("player", "play ${link.source} ${qualityLabel(link.quality)} type=${link.type} url=${redactUrlForLog(link.url)} session=$session${tokenAgeSuffix(link.url)}")
        if (title.isNotBlank()) {
            putLastLink(title, contentKey, pickedIdx, link.url, link.source, link.quality)
            // (v1.0.16 P11-01) Playing NEVER auto-adds to the Library:
            // the master prompt's rule is explicit-bookmark ONLY. The old
            // library.markWatching call here is deleted; Continue Watching
            // is built from the progress store instead (JS buildCW).
        }
        // extractorVerifierJob while playing, where the provider implements it.
        val extractorData = link.extractorData
        if (extractorData != null) {
            bridgeScope.launch {
                try {
                    APIRepository(resolved.api).extractorVerifierJob(extractorData)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    EngineLogger.log("player", "verifier job ended ${t.javaClass.simpleName}")
                }
            }
        }
        return ok(
            JSONObject()
                .put("playing", true)
                .put(
                    "link",
                    JSONObject()
                        .put("source", link.source)
                        .put("qualityLabel", qualityLabel(link.quality))
                        .put("audio", picked.audio ?: JSONObject.NULL),
                )
                .put("reused", reused)
                .put("subtitles", subtitlesJson(resolved.subtitles)),
        )
    }

    /**
     * (v1.0.18 P17-08, G-11) The reuse-duration parser ignored the
     * unit: "7d" parsed as 7 HOURS. Exact table: "7d" -> 168 hours,
     * "24h" -> 24, "12h" -> 12, a bare number is hours.
     */
    private fun parseHours(raw: String): Long {
        val num = Regex("""(\d+)""").find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: return 24L
        return if (raw.contains('d')) num * 24L else num
    }

    /**
     * (v1.0.18 P17-09, G-11) The cache-size parser ignored the unit:
     * "1 GB" became 1 MB. Exact table: "1 GB" -> 1073741824 bytes,
     * "250 MB" -> 250 MB. The RESULT is clamped to 16–2048 MB (the old
     * code clamped the raw number, so "1 GB" would have clamped to 1).
     */
    private fun cacheSizeBytes(): Long {
        val raw = store.getSettingString("bufDisk", "100 MB")
        val num = Regex("""(\d+)""").find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 100L
        val mb = if (raw.contains("GB", ignoreCase = true)) num * 1024L else num
        // (v2.1.90) Hard cap 64 MB: old 500 MB/1 GB choices plus
        // poster+http caches pushed app cache past 700 MB.
        return mb.coerceIn(16, 64) * 1024L * 1024L
    }

    /**
     * (v1.0.18 P17-02) Subtitle style as one JSON object: the
     * ExoPlayer HTML overlay reads the values from Settings.
     * (v1.0.23) The removed player's sub-* options are gone with it.
     */
    private fun subtitleStyleJson(): JSONObject = JSONObject()
        .put("subColor", store.getSettingString("subColor", "সাদা"))
        .put("subStyle", store.getSettingString("subStyle", "outline"))
        .put("subSize", store.getSettingString("subSize", "medium"))
        .put("subPosV", store.getSettingString("subPosV", "bottom"))
        .put("subPosH", store.getSettingString("subPosH", "center"))

    /**
     * (v1.0.18 P17-09) The reuse/last-link key is the CONTENT key
     * (url + provider + episode), never the bare title: two different
     * titles, and two episodes of one series, must not share a reuse
     * window. One-time legacy adoption: a row stored under the bare
     * title in V1.0.17 moves to the content key on first read, and the
     * title-keyed row is removed so it can never be read again.
     */
    private fun lastLinkEntry(title: String, contentKey: String): JSONObject? {
        store.mapEntry(EngineStore.KEY_LAST_LINK, contentKey)?.let { return it }
        if (title.isBlank() || title == contentKey) return null
        val legacy = store.mapEntry(EngineStore.KEY_LAST_LINK, title) ?: return null
        store.putMapEntry(EngineStore.KEY_LAST_LINK, contentKey, legacy)
        store.removeMapEntry(EngineStore.KEY_LAST_LINK, title)
        return legacy
    }

    private fun putLastLink(
        title: String, contentKey: String, linkIndex: Int,
        url: String = "", source: String = "", quality: Int = 0,
    ) {
        store.putMapEntry(
            EngineStore.KEY_LAST_LINK,
            contentKey,
            JSONObject().put("linkIndex", linkIndex)
                .put("url", url).put("source", source).put("quality", quality)
                .put("atMs", System.currentTimeMillis()),
        )
        if (title.isNotBlank() && title != contentKey) {
            store.removeMapEntry(EngineStore.KEY_LAST_LINK, title)
        }
    }

    /** (v1.0.4) Buffering level (Settings > Playback > Buffering). */
    private fun bufferLevel(): String = store.getSettingString("buffer", "normal")

    /**
     * (v1.0.4) NO-SWITCH rule: ExoPlayer's own track selector used to pick
     * the manifest's default audio (e.g. Tamil) mid-play even though the
     * picked link was Hindi. Pin the selector to the picked link's
     * language, else the preferred-audio setting.
     */
    private fun preferredAudioLang(linkAudio: String?): String? {
        if (linkAudio != null) return linkAudio
        return audioCodeOf(store.getSettingString("audio1", "हिन्दी"))
    }

    private suspend fun playerControl(params: JSONObject, requestId: String? = null): JSONObject {
        val action = params.str("action", "")
        // (v1.0.7) Log the action on every call: the V1.0.6 log recorded
        // playerControl ids only, so whether the 4x "first frame rendered"
        // re-fires were seeks or surface re-attachment was unknowable.
        // (v1.0.14 SEEK-TRACE §4a.2) Log the seek value so the log can
        // correlate a thrown seek with its target.
        EngineLogger.log("player", "playerControl $action" + if (action == "seek") " value=${params.optDouble("value")}" else "")
        // (v1.0.13 P6-C) Dead-session latch (INVESTIGATION-4 §7.3): after a
        // fatal error the session is over — seek/resume/toggle/rate would
        // silently no-op on the dead player, so refuse them with
        // playback_error until the next play() clears the flag.
        // Volume/mute stay live (harmless on a dead session).
        if (playbackFailed && (action == "seek" || action == "resume" || action == "toggle")) {
            EngineLogger.log("player", "playerControl $action rejected — dead session (playback_error)")
            return err("playback_error", "Video could not be played", lastPlaybackErrorClass)
        }
        // (v2.1.43 audit) Seek/resume with NO media loaded and no dead
        // session means a play is still resolving (or none started):
        // that is not a playback error. ZaynPlayer.control refuses it
        // with an error snapshot, which the UI turned into the
        // "Playback error" overlay over the loading screen. Answer
        // with the plain state snapshot instead — a harmless no-op
        // until media exists. (Rate is NOT intercepted: the saved
        // default speed is applied during resolve on purpose.)
        if ((action == "seek" || action == "resume") && player.currentLink() == null) {
            // (v2.1.54) Queue the drag target instead of dropping
            // it: prepareAndPlay applies it once media exists.
            if (action == "seek") {
                player.queueSeekSec(params.optDouble("value", 0.0))
            }
            EngineLogger.log("player", "playerControl $action queued — no media loaded yet (resolving)")
            return ok(JSONObject().put("state", activeStateSnapshot()))
        }
        // (v2.1.29 seek-error) Manual Retry for a play with no stream
        // params to re-resolve (a download): re-prepare the same
        // source at the same position and clear the dead-session
        // latch. Streamed plays retry through a fresh play() from
        // MainActivity (fresh links, fastest server) instead.
        if (action == "retry") {
            val posMs = player.positionMs()
            if (!player.recoverCurrent(posMs, true)) {
                return err("playback_error", "Video could not be played", lastPlaybackErrorClass)
            }
            playbackFailed = false
            noSessionSameSourceRetries = 0
            return ok(JSONObject().put("state", activeStateSnapshot()))
        }
        return when (action) {
            "toggle", "pause", "resume", "seek", "rate", "volume", "mute", "volumeBoost" -> {
                val value = if (params.has("value") && !params.isNull("value")) params.optDouble("value") else null
                val state = player.control(action, value)
                ok(JSONObject().put("state", state))
            }
            // (v1.0.28 E-F1) Release decoders/buffers on player exit:
            // stop() + clearMediaItems() via the existing
            // stopPlayback(); the player instance + SimpleCache stay,
            // so the next play stays cheap. Called from JS
            // exitPlayerCleanup() (pipActive guard lives there).
            "stop" -> {
                // (v2.1.54) Exit ends the session: cancel recovery
                // and clear ownership so nothing resurrects after.
                // (v2.1.92) Also cancel background resolve/warm:
                // they kept running 45 s+ after stop and competed
                // with the next play (owner log overlaps).
                linkPrefetchSlot?.deferred?.cancel(); linkPrefetchSlot = null
                synchronized(warmQueueLock) { queuedWarmParams = null }
                warmDeferred?.cancel(); warmDeferred = null
                warmProviderName = ""; warmRepoId = ""
                warmLinksJob?.cancel()
                cancelRetry()
                cancelBackgroundCollection("stop")
                activePlay = null
                player.stopPlayback()
                ok(JSONObject().put("state", activeStateSnapshot()))
            }
            "setSubtitle" -> {
                val text = if (params.has("text") && !params.isNull("text")) params.str("text") else null
                player.setSubtitleText(text, params.str("lang", ""))
                ok(JSONObject().put("state", activeStateSnapshot()))
            }
            // (v1.0.22 B) In-player audio/subtitle picks, applied to the CURRENT stream (no re-play). setAudio/setSubtitleTrack select a manifest track by id (or language); setSubtitleUrl attaches a provider subtitle URL; setSubtitleOff clears every subtitle. A pick the KNOWN inventory contradicts is refused (invalid_input) instead of silently keeping the old track; with no inventory yet the pick is accepted and the JS confirm loop (playerTracks re-query) verifies the selected track.
            "setAudio" -> {
                val ok2 = player.setAudioTrack(params.str("trackId", ""), params.str("lang", ""))
                if (ok2) ok(JSONObject().put("state", activeStateSnapshot())) else err("invalid_input", "That audio track is not available")
            }
            "setSubtitleTrack" -> {
                val ok2 = player.setSubtitleTrack(params.str("trackId", ""), params.str("lang", ""))
                if (ok2) ok(JSONObject().put("state", activeStateSnapshot())) else err("invalid_input", "That subtitle track is not available")
            }
            // (v2.1.29 quality) Resolution pick: trackId "v:g:t" pins
            // that rendition; blank = Auto (adaptive under link cap).
            "setQuality" -> {
                val ok2 = player.setVideoTrack(params.str("trackId", ""))
                if (ok2) ok(JSONObject().put("state", activeStateSnapshot())) else err("invalid_input", "That resolution is not available")
            }
            "setSubtitleUrl" -> {
                val url = params.str("url", "")
                if (url.isBlank()) return err("invalid_input", "No subtitle URL")
                val rawHeaders = params.optJSONObject("headers")
                val headerMap = LinkedHashMap<String, String>()
                if (rawHeaders != null) {
                    val keys = rawHeaders.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        headerMap[k] = rawHeaders.optString(k, "")
                    }
                }
                player.setSubtitleUrl(
                    url, params.str("lang", ""), subtitleHeadersOf(headerMap),
                )
                ok(JSONObject().put("state", activeStateSnapshot()))
            }
            "setSubtitleOff" -> {
                player.setSubtitleOff()
                ok(JSONObject().put("state", activeStateSnapshot()))
            }
            "nextEp", "prevEp" -> {
                // Episode switch is driven by play with the episode's data.
                // (v1.0.14 P4 rank 10) The outer bridge id is passed in as
                // a derived id ("<id>/nextEp") so the internal re-play is
                // logged + deduped against the outer call, not as an
                // unrelated anonymous play.
                val epData = params.str("episodeData", "")
                if (epData.isBlank()) return err("invalid_input", "No next episode")
                val playParams = JSONObject(params.toString())
                playParams.put("data", epData)
                play(playParams, if (requestId != null) "$requestId/$action" else null)
            }
            else -> err("invalid_input", "Unknown player action")
        }
    }

    // (v1.0.22 C ITEM 7) Aspect ratio for the player: the page's CSS
    // classes only restyle the DOM poster/img — the native TextureView
    // needs the player to stretch/crop/fit the frame itself. The page
    // also re-reports the stage rect (playerStage) sized to the new
    // frame, so the view and the player agree on the target aspect.
    private fun playerAspect(params: JSONObject): JSONObject {
        val ratio = params.str("ratio", "fit").ifBlank { "fit" }
        // (v2.3.5) explicit=true only from the resize button; the
        // saved-mode restore omits it, so it cannot cancel the
        // portrait-only horizontal fill.
        val ok = player.setAspectRatio(ratio, params.optBoolean("explicit", false))
        return if (ok) ok(JSONObject().put("ratio", ratio))
        else err("invalid_input", "Unknown aspect ratio")
    }

    // (v2.1.53 pinch zoom) Absolute pinch factor (1..3) from the
    // native player's two-finger gesture; the player clamps and
    // applies it over the current aspect frame.
    private fun playerZoom(params: JSONObject): JSONObject {
        val scale = params.optDouble("scale", 1.0).toFloat()
        val applied = player.setUserZoom(scale)
        return ok(JSONObject().put("scale", applied.toDouble()))
    }

    // (TEST-D2 portrait swipe) Follow-finger episode swipe on the
    // native TextureView: {offsetPx} tracks the drag,
    // {animateToPx, durationMs, springBack} slides out on commit
    // or springs back on cancel. Translation only — the aspect
    // transform and playback are untouched.
    private fun playerSwipeOffset(params: JSONObject): JSONObject {
        if (params.has("animateToPx")) {
            player.animateSwipeOffsetPx(
                params.optDouble("animateToPx", 0.0).toFloat(),
                params.optLong("durationMs", 240L),
                params.optBoolean("springBack", false),
            )
        } else {
            player.setSwipeOffsetPx(params.optDouble("offsetPx", 0.0).toFloat())
        }
        return ok(JSONObject())
    }

    private suspend fun externalPlay(params: JSONObject): JSONObject {
        val appName = params.str("app", store.getSettingString("extApp", "VLC"))
        val pkg = when (appName) {
            "MX Player" -> "com.mxtech.videoplayer.ad"
            "JustPlayer" -> "com.brouken.player"
            "VLC" -> "org.videolan.vlc"
            // (v2.1.29 E-31) Unknown app: honest error, not silent VLC.
            else -> return err("invalid_input", "Unknown external player: $appName")
        }
        val installed = try {
            activity.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
        if (!installed) return err("app_not_installed", "$appName is not installed")
        val (resolved, reason) = resolveLinks(params)
        if (resolved == null) {
            return if (reason == "no_data") err("no_data", "This title has no playable data")
            else err("provider_not_found", "Provider not found")
        }
        val ranked = rankLinks(resolved.links, params.str("providerName", ""), isMirror(resolved.api, params.str("providerName", "")))
        // (v2.1.29 E-31) Probe like auto play; first playable wins.
        var picked: RankedLink? = null
        var probes = 0
        val mirrorExternal = isMirror(resolved.api, params.str("providerName", ""))
        for (c in ranked) {
            if (c.link is DrmExtractorLink) continue
            if (mirrorExternal) {
                picked = c
                break
            }
            if (probes >= 8) break
            probes++
            if (probePlayable(c.link, params.str("providerName", ""))) {
                picked = c
                break
            }
        }
        if (picked == null) {
            return if (ranked.any { it.link is DrmExtractorLink } && ranked.all { it.link is DrmExtractorLink }) {
                err("playback_error", "This stream uses DRM, which is not supported")
            } else {
                err("no_links", "No playable links found")
            }
        }
        val pickedLink = picked.link
        return try {
            val headers = LinkedHashMap(ZaynHeaderManager.headersFor(pickedLink))
            if (headers.keys.none { it.equals("Referer", ignoreCase = true) } &&
                !pickedLink.referer.isNullOrBlank()
            ) {
                headers["Referer"] = pickedLink.referer
            }
            // (v2.1.99 owner) Network removed: external player
            // gets the direct stream URL + headers, as before.
            // DRM links were already skipped above.
            val playUrl = pickedLink.url
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(playUrl), "video/*")
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // (v2.1.29 E-31) Headers extras (common forms).
                val referer = headers.entries.firstOrNull {
                    it.key.equals("Referer", ignoreCase = true)
                }?.value ?: pickedLink.referer
                if (!referer.isNullOrBlank()) putExtra("Referer", referer)
                headers.entries.firstOrNull {
                    it.key.equals("Cookie", ignoreCase = true)
                }?.value?.let { putExtra("Cookie", it) }
                headers.entries.firstOrNull {
                    it.key.equals("User-Agent", ignoreCase = true)
                }?.value?.let { putExtra("User-Agent", it) }
                if (headers.isNotEmpty()) {
                    // MX Player style: alternating name/value array.
                    putExtra(
                        "headers",
                        headers.flatMap { listOf(it.key, it.value) }.toTypedArray(),
                    )
                }
            }
            activity.startActivity(intent)
            ok(JSONObject().put("launched", true))
        } catch (e: Exception) {
            err("app_not_installed", "$appName could not be opened")
        }
    }

    private fun playerStage(params: JSONObject): JSONObject {
        // (Phase 6) No-op: the native player stage is a TextureView, not
        // a JS stage rect — nothing to report.
        return ok(JSONObject().put("received", true))
    }

    // ---- E17–E18: subtitles ----

    private suspend fun subtitlesSearch(params: JSONObject): JSONObject {
        val title = params.str("title", "")
        if (title.isBlank()) return err("invalid_input", "Missing title")
        val lang = params.str("lang", "en").ifBlank { "en" }
        val year = if (params.has("year") && !params.isNull("year")) params.optInt("year", 0).takeIf { it > 0 } else null
        val rows = try {
            subtitles.searchAddic7ed(title, year, lang)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("subs", "search failed")
            return err("network_error", "Subtitle search failed")
        }
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            // (v1.0.28 D-F12) Bounded to 64 like manifestValidationCache
            // (was: entries added, never evicted, for the process life).
            if (subtitleCache.size >= 64) subtitleCache.clear()
            subtitleCache[row.str("id")] = row.str("url")
        }
        return ok(JSONObject().put("subtitles", rows))
    }

    private suspend fun subtitlesLoad(id: String): JSONObject {
        if (id.startsWith("opensubtitles|") || id.startsWith("subdl|")) {
            return err("auth_failed", "Subtitle download needs an account login first")
        }
        // (v2.1.29 E-47) Only a cached id, or an Addic7ed URL itself.
        val cached = subtitleCache[id]
        val url = cached ?: id.takeIf {
            val host = try { java.net.URI(it).host?.lowercase() } catch (e: Exception) { null }
            host == "www.addic7ed.com" || host == "addic7ed.com"
        } ?: ""
        if (url.isBlank()) return err("invalid_input", "Unknown subtitle")
        val text = try {
            subtitles.loadAddic7ed(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return err("network_error", "Could not download that subtitle")
        return ok(JSONObject().put("text", text))
    }

    // ---- E19–E21: library / progress ----

    private fun librarySet(params: JSONObject): JSONObject {
        // (v0.2.11) C-16: playback-end calls librarySet with the bookmark
        // id only ({id, status}); resolve by id instead of dropping it.
        val libId = params.str("id", "")
        if (libId.isNotBlank()) {
            return ok(library.librarySetById(libId, params.str("status", "")))
        }
        return ok(
            library.librarySet(
                params.str("url", ""),
                params.str("providerName", ""),
                params.str("status", ""),
                params.str("title", ""),
                params.str("type", "movie"),
                params.str("poster", ""),
                params.str("year", ""),
                params.str("syn", ""),
            ),
        )
    }

    // ---- E22–E25: downloads ----

    private suspend fun downloadStart(params: JSONObject): JSONObject {
        val title = params.str("title", "")
        val url = params.str("url", "")
        if (title.isBlank() || url.isBlank()) return err("invalid_input", "Missing title or link")
        // Explicit server pick from the download sheet: start
        // from the exact ranked list the user just saw (fresh
        // stash, same rule Play uses) instead of resolving
        // load()+loadLinks+grace a second time. Stale/missing/
        // mismatched stash falls back to a normal resolve.
        val wantServerEarly = params.str("server", "")
        val stash = if (wantServerEarly.isNotBlank()) {
            manualStash[stashKey(params)]?.takeIf { st ->
                System.currentTimeMillis() - st.atMs < 90_000L &&
                    st.ranked.any { it.link.source == wantServerEarly }
            }
        } else null
        val resolved: ResolvedLinks?
        val rankedAll: List<RankedLink>
        val liveSnap = if (stash == null && wantServerEarly.isNotBlank()) {
            liveLinkSnapshots[stashKey(params)]?.takeIf { snap ->
                snap.any { it.source == wantServerEarly && isPlausiblyPlayable(it) }
            }
        } else null
        if (stash != null) {
            EngineLogger.log("bridge", "downloadStart reusing sheet stash links=${stash.ranked.size}")
            resolved = stash.resolved
            rankedAll = stash.ranked
        } else if (liveSnap != null) {
            // Early confirm from streamed options: start from
            // the links already in hand, no second resolve.
            EngineLogger.log("bridge", "downloadStart reusing streamed snapshot links=${liveSnap.size}")
            resolved = null
            rankedAll = rankLinks(
                liveSnap, params.str("providerName", ""),
                mirror = false, measureSpeed = false,
            )
        } else {
            val (r, reason) = resolveLinks(params, graceMs = 3_500L)
            if (r == null) {
                return if (reason == "no_data") err("no_data", "This title has no playable data")
                else err("provider_not_found", "Provider not found")
            }
            resolved = r
            rankedAll = rankLinks(r.links, params.str("providerName", ""), isMirror(r.api, params.str("providerName", "")))
        }
        if (rankedAll.isEmpty()) return err("no_links", "No downloadable links found")
        // (v2.1.38) Explicit server choice (movie download sheet):
        // honour it exactly — if that server has no downloadable
        // link now, say so instead of silently using another.
        val wantServer = params.str("server", "")
        val ranked = if (wantServer.isNotBlank()) {
            val fromServer = rankedAll.filter { it.link.source == wantServer }
            if (fromServer.isEmpty()) {
                return err("no_links", "No downloadable links on $wantServer")
            }
            fromServer
        } else {
            rankedAll
        }
        // (v2.1.38) Explicit quality choice beats the dlQuality setting.
        val wantQ = params.str("quality", "").ifBlank {
            store.getSettingString("dlQuality", "Auto")
        }
        // (v2.11.4 P2) DRM is in-app only, never a download.
        // An explicit server pick that is DRM-only errors
        // honestly; Auto/quality ranking filters DRM out so a
        // downloadable alternative is never blocked by a
        // DRM-first pick.
        val downloadable = ranked.filter { it.link !is DrmExtractorLink }
        if (downloadable.isEmpty()) {
            return err("playback_error", "This stream uses DRM, which is not supported")
        }
        val pool = downloadable
        // (v2.1.29) Nearest-quality ladder: exact, else best
        // at-or-below, else lowest above. Unknown quality last.
        val picked = if (wantQ != "Auto") {
            val wantH = qualityValue(wantQ)
            val known = pool.filter { qualityLabel(it.link.quality).isNotEmpty() }
            known.firstOrNull { it.link.quality == wantH }
                ?: known.filter { it.link.quality < wantH }
                    .maxByOrNull { it.link.quality }
                ?: known.filter { it.link.quality > wantH }
                    .minByOrNull { it.link.quality }
                ?: pool.first()
        } else {
            pool.first()
        }
        // (v2.11.4 P2) Check DRM on the ORIGINAL picked link
        // before any quality clone below (the clone is a plain
        // ExtractorLink and would strip the DRM type).
        if (picked.link is DrmExtractorLink) {
            return err("playback_error", "This stream uses DRM, which is not supported")
        }
        // (v2.8.9) Honour the chosen quality inside an HLS
        // master: the sheet now offers real variant heights,
        // but the picked master link still carries its single
        // quality field, and the download variant picker keys
        // off link.quality — a 480p pick silently downloaded
        // the 1080p variant. Clone with the chosen height
        // (never mutate the stashed/play link).
        val link = if (wantQ != "Auto" && qualityValue(wantQ) > 0 &&
            (picked.link.type == ExtractorLinkType.M3U8 ||
                picked.link.url.substringBefore('?')
                    .endsWith(".m3u8", ignoreCase = true)) &&
            picked.link.quality != qualityValue(wantQ)
        ) {
            @Suppress("DEPRECATION")
            ExtractorLink(
                source = picked.link.source,
                name = picked.link.name,
                url = picked.link.url,
                referer = picked.link.referer,
                quality = qualityValue(wantQ),
                headers = picked.link.headers,
                extractorData = picked.link.extractorData,
                type = picked.link.type,
                audioTracks = picked.link.audioTracks,
            )
        } else {
            picked.link
        }
        if (link is DrmExtractorLink) {
            return err("playback_error", "This stream uses DRM, which is not supported")
        }
        if (link.type == ExtractorLinkType.TORRENT || link.type == ExtractorLinkType.MAGNET) {
            return err("no_links", "Torrent downloads are not supported")
        }
        // (v2.1.29 E-21) DASH refused honestly.
        if (link.isDash || link.type == ExtractorLinkType.DASH ||
            link.url.substringBefore("?").endsWith(".mpd", ignoreCase = true)
        ) {
            return err("no_links", "DASH downloads are not supported")
        }
        // (v1.0.18 P16-13) Quota: refuse BEFORE any byte is written when
        // free space is below the 100 MB floor (a download that fills the
        // disk mid-write corrupts the file AND the device). The error
        // names the floor so the UI can say it plainly.
        val freeBytes = downloads.freeBytes()
        if (freeBytes in 0 until 100L * 1024L * 1024L) {
            return err("storage_full", "Not enough free space to download (need 100 MB free)")
        }
        // (v1.0.16 P10-13) Stronger download id: SHA-256 of title + page
        // URL + episode data (when a series episode is chosen), first 16
        // hex chars, keeping the "dl-" prefix. The old 32-bit hashCode id
        // could collide across different title+URL pairs and silently
        // overwrite the other download's entry/file.
        // (v2.9.0 F9) Canonical identity (provider + content
        // path + season/episode): title/host changes no longer
        // duplicate the download. episodeData still separates
        // episodes whose URL/season/episode are absent.
        val seasonParam = if (params.has("season") && !params.isNull("season")) {
            params.optInt("season")
        } else null
        val episodeParam = if (params.has("episode") && !params.isNull("episode")) {
            params.optInt("episode")
        } else null
        val id = if (seasonParam == null && episodeParam == null &&
            params.str("episodeData", "").isNotBlank() &&
            params.str("episodeUrl", "").isBlank()
        ) {
            val idInput = ZaynLibrary.canonicalContentKey(
                url, params.str("providerName", ""),
            ) + "|" + params.str("episodeData", "")
            val idDigest = MessageDigest.getInstance("SHA-256")
                .digest(idInput.toByteArray(Charsets.UTF_8))
            "dl-" + idDigest.joinToString("") { "%02x".format(it) }.take(16)
        } else {
            ZaynDownloads.canonicalDownloadId(
                params.str("providerName", ""),
                url,
                seasonParam,
                episodeParam,
                params.str("episodeUrl", "").ifBlank { null },
            )
        }
        val started = downloads.start(
            id,
            link,
            title,
            params.str("type", "movie"),
            params.str("poster", ""),
            params.str("providerName", ""),
            params.str("episodeUrl", "").ifBlank { null },
            groupTitle = params.str("groupTitle", ""),
            season = if (params.has("season") && !params.isNull("season")) {
                params.optInt("season")
            } else null,
            episode = if (params.has("episode") && !params.isNull("episode")) {
                params.optInt("episode")
            } else null,
            episodeName = params.str("episodeName", ""),
        )
        if (started == null) {
            return err("download_failed", "Wi-Fi only downloads are on — connect to Wi-Fi to download")
        }
        return ok(JSONObject().put("id", started).put("queued", true))
    }

    private fun downloadOpen(id: String): JSONObject {
        val entry = downloads.downloadEntry(id)
        val path = downloads.localPath(id) ?: return err("download_failed", "Download not found")
        val isM3u8 = path.endsWith(".m3u8")
        // (v2.1.29 E-30) A download play owns no retry session: clear
        // the previous title's session + latch so an error here never
        // retries the previous title.
        activePlay = null
        playbackFailed = false
        lastPlaybackErrorClass = null
        noSessionSameSourceRetries = 0
        noSessionLastIncidentPosSec = -1
        val link = ZaynPlayer.PlayLink(
            // (v2.1.33) Published downloads play from their public
            // Download-folder content URI; app-folder files as before.
            url = if (path.startsWith("content://")) path
                else Uri.fromFile(File(path)).toString(),
            source = "Downloads",
            qualityLabel = "",
            audio = null,
            referer = "",
            headers = emptyMap(),
            type = if (isM3u8) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO,
            isLocalFile = true,
        )
        // (v1.0.12 §8) Attribute the download play to the current session
        // (no new session is armed for a download open).
        player.diagSessionId = playSessionCounter
        playActive(link, 0, null, null, null, cacheSizeBytes())
        // (v1.0.16 P10-01) The old reply ({launched:true} only) made the
        // JS handler wait for a `playing` flag that was never sent, so the
        // tap did nothing visible while playback had already started
        // behind the Downloads screen. Reply playing:true + the title so
        // the UI can navigate to the player and name the title.
        return ok(
            JSONObject()
                .put("launched", true)
                .put("playing", true)
                .put("title", entry?.str("title", "") ?: ""),
        )
    }

    // ---- E31–E34: accounts ----

    private fun accountLoginUrl(provider: String): JSONObject {
        if (provider !in ZaynAccounts.PROVIDERS) return err("invalid_input", "Unknown account")
        // Key-gated: no client key exists in the repo for any provider.
        EngineLogger.log("accounts", "loginUrl $provider gated (no key)")
        return err("auth_failed", "Login is not available yet")
    }

    // ---- E35–E38: backup / cache / log ----

    // (v1.0.18 P16-04) Format 0.3.0 adds provHealthDetail; tokens are
    // still never exported. The JSON is built by ZaynBackup so the
    // manual save and the scheduled worker write the identical file.
    /** Same account: keep local data. Proven different account:
     * wipe local account data first, so restore merges only the
     * new account's snapshot and a 404 upload can never send the
     * previous account's photo / providers / library into the new
     * account. A MISSING owner marker never wipes by itself (that
     * destroyed the same account's repos on logout/login when the
     * marker write had been lost); it adopts, unless stored
     * cloudEmail evidence proves a different account. */
    private suspend fun accountIsolate(id: String, email: String, adoptIfUnknown: Boolean = false): JSONObject {
        val owner = store.dataOwner()
        val ownerId = owner?.str("id", "") ?: ""
        val ownerEmail = owner?.str("email", "") ?: ""
        val loginEmail = email.lowercase()
        // "unknown@local" (signed-out file restore) is no marker.
        val markerKnown = owner != null &&
            ((ownerId.isNotBlank() && ownerId != "unknown") ||
                (ownerEmail.isNotBlank() && ownerEmail != "unknown@local"))
        // (F7) A conflicting half is NOT same: id match must not
        // override a different email (or vice versa). A blank
        // half matches by the other half and merge-fills.
        fun ownerMatches(stored: String, plain: String): Boolean =
            stored.isNotBlank() && plain.isNotBlank() &&
                (stored == plain || stored == "sha256:" + ZaynBackup.ownerHash(plain))
        val idOk = id.isBlank() || ownerId.isBlank() ||
            ownerId == "unknown" || ownerMatches(ownerId, id)
        val emailOk = loginEmail.isBlank() || ownerEmail.isBlank() ||
            ownerEmail == "unknown@local" ||
            ownerMatches(ownerEmail, loginEmail)
        val anyMatch = ownerMatches(ownerId, id) ||
            ownerMatches(ownerEmail, loginEmail)
        val same = markerKnown && idOk && emailOk && anyMatch
        if (same) {
            store.setDataOwner(id, email)
            return JSONObject().put("wiped", false)
        }
        // Cold start already signed in with a legacy install (no
        // owner marker yet): the live token proves this device's
        // data is this account's — adopt it, never wipe it.
        if (owner == null && adoptIfUnknown) {
            store.setDataOwner(id, email, replace = true)
            return JSONObject().put("wiped", false)
        }
        // Proven different account: a comparable marker field
        // disagrees. Only this wipes — strict isolation for data
        // whose owner is known.
        val provenDifferent = markerKnown &&
            ((id.isNotBlank() && ownerId.isNotBlank() &&
                ownerId != "unknown" && !ownerMatches(ownerId, id)) ||
                (loginEmail.isNotBlank() && ownerEmail.isNotBlank() &&
                    ownerEmail != "unknown@local" &&
                    !ownerMatches(ownerEmail, loginEmail)))
        if (!provenDifferent) {
            // Missing/unknown marker (legacy install, sign-out
            // before the central marker, marker write lost): a
            // missing marker is NOT proof of a different account,
            // and wiping here destroyed the same account's repos
            // on logout/login. Secondary evidence: a stored
            // cloudEmail from the previous session that disagrees
            // IS proof of a different account and still wipes.
            val storedEmail = store.getSettingString("cloudEmail", "")
                .lowercase()
            if (storedEmail.isBlank() || loginEmail.isBlank() ||
                storedEmail == loginEmail
            ) {
                store.setDataOwner(id, email)
                return JSONObject().put("wiped", false)
            }
        }
        val hadData = store.hasLocalAccountData() ||
            RepositoryManager.getRepositories().isNotEmpty()
        if (owner != null || hadData) {
            for (repo in RepositoryManager.getRepositories().toList()) {
                try { RepositoryManager.removeRepository(activity, repo) } catch (e: Exception) {}
            }
            store.wipeAccountData()
        }
        // (login-restore fix) Replace, never merge: the wiped
        // device now holds THIS account's data, and a blank id
        // (cold-start isolate) must not inherit the previous
        // account's id into the marker (see EngineStore).
        store.setDataOwner(id, email, replace = true)
        return JSONObject().put("wiped", owner != null || hadData)
    }

    private fun backupExport(): JSONObject {
        // (v2.7.3) Never upload local data under a different account.
        val owner = store.dataOwner()
        val cloudEntry = store.accountEntry("cloud")
        val tokenEmail = cloudEntry?.str("email", "") ?: ""
        val tokenId = cloudEntry?.str("userId", "") ?: ""
        // (F7) Fail closed: signed in with NO owner marker, or
        // either half conflicting, never uploads. (Login/cold
        // start isolate sets the marker before restore/upload.)
        if ((tokenEmail.isNotBlank() || tokenId.isNotBlank()) &&
            (owner == null ||
                (owner.str("email", "").isNotBlank() && tokenEmail.isNotBlank() &&
                    owner.str("email", "") != tokenEmail.lowercase() &&
                    owner.str("email", "") != "sha256:" + ZaynBackup.ownerHash(tokenEmail.lowercase())) ||
                (owner.str("id", "").isNotBlank() && tokenId.isNotBlank() &&
                    owner.str("id", "") != tokenId &&
                    owner.str("id", "") != "sha256:" + ZaynBackup.ownerHash(tokenId)))
        ) {
            EngineLogger.log("backup", "export refused: local data owner != signed-in account")
            return JSONObject().put("json", "").put("fileName", ZaynBackup.backupFileName())
        }
        // Cloud-sync snapshot only (sole caller: AccountViewModel
        // cloudBackupNow) — account-private, so the profile photo
        // rides along and survives reinstall+login. The shareable
        // file backup (backupSave) keeps it stripped.
        val json = ZaynBackup.exportJson(activity, store, includeProfilePhoto = true)
        // (v2.1.8) Cloud auto-sync fix: compact JSON, not pretty. Pretty is
        // 1.44x compact, so a ~728 KB compact snapshot already trips the
        // Worker 1 MB cap (MAX_SNAPSHOT_BYTES) with a silent 413. The
        // "json" string is parsed by the JS/Drive paths either way — only
        // the size changes. Local file (ZaynBackup.kt) and Drive upload
        // (ZaynDrive.kt) keep their pretty form: no cap there, out of scope.
        return JSONObject().put("json", json.toString()).put("fileName", ZaynBackup.backupFileName())
    }

    /**
     * (v1.0.18 P16-04) The NATIVE backup save: JS calls backupSave,
     * the file is written natively into the chosen backupFolder, and
     * the toast fires ONLY on a confirmed write (path + bytes named).
     * The old blob-click path could never save in this WebView.
     */
    private fun backupSave(): JSONObject {
        val json = ZaynBackup.exportJson(activity, store)
        val folder = store.getSettingString("backupFolder", "/Zayn Play/Backup")
        return try {
            // (v2.1.12) The write lands in shared storage (MediaStore);
            // the reply carries where it REALLY went, and the folder is
            // persisted so the Settings card shows it after a restart.
            val written = ZaynBackup.writeToFolder(activity, folder, json)
            store.setSetting("lastBackup", written.fileName)
            store.setSetting("lastBackupFolder", written.folder)
            ok(
                JSONObject()
                    .put("fileName", written.fileName)
                    .put("path", written.displayPath)
                    .put("folder", written.folder)
                    .put("bytes", written.bytes),
            )
        } catch (e: Exception) {
            EngineLogger.log("backup", "backupSave failed: ${e.javaClass.simpleName}: ${redactUrlForLog(e.message)}")
            err("backup_failed", "Could not write the backup file")
        }
    }

    /**
     * (v1.0.18 P16-04) Import, rewritten: library/progress/downloads
     * MERGE by id (newest updatedAt wins; nothing on the device is
     * lost) instead of the old wholesale replace; downloads and BOTH
     * health maps are actually restored (0.2.0 import ignored them);
     * unknown (removed-schema) keys are skipped + counted, NOT an
     * error; (v2.1.12 F3) an invalid value for a known key is likewise
     * skipped + counted — it never fails the whole import. Accepts
     * 0.3.0 and 0.2.0, plus the legacy 0.1.7 shape.
     */
    private suspend fun backupImport(jsonText: String, source: String = "file"): JSONObject =
        // Applying already-synced state must not mark the snapshot
        // dirty: that made every restore schedule a push-back of
        // the state it had just pulled, forever.
        store.suppressSyncDirtySuspend {
            backupImportInner(jsonText, source)
        }

    private suspend fun backupImportInner(jsonText: String, source: String = "file"): JSONObject {
        val json = try {
            JSONObject(jsonText)
        } catch (e: Throwable) {
            // (v2.11.4 F22) Deeply nested JSON can overflow the
            // parser stack (StackOverflowError, not Exception).
            return err("invalid_backup", "That file is not a Zayn Play backup")
        }
        val format = json.str("format", "")
        if (format != ZaynBackup.FORMAT && format != "zaynplay-backup-0.2.0" && !json.has("installed")) {
            return err("invalid_backup", "That file is not a Zayn Play backup")
        }
        // (v2.7.3 account isolation) Cross-account restore is
        // refused BEFORE anything merges: photo, details,
        // providers, library, settings, profiles, progress —
        // nothing from another account may enter this one.
        // Cloud snapshots are keyed server-side to the signed-in
        // account, so a legacy cloud snapshot (no owner stamp) is
        // trusted; a legacy FILE has no provable owner and is
        // refused while signed in.
        val snapOwnerId = json.str("ownerId", "")
        val snapOwnerEmail = json.str("ownerEmail", "").lowercase()
        val snapOwnerIdHash = json.str("ownerIdHash", "")
        val snapOwnerEmailHash = json.str("ownerEmailHash", "")
        val cloudEntry = store.accountEntry("cloud")
        val curId = cloudEntry?.str("userId", "") ?: ""
        val curEmail = (cloudEntry?.str("email", "") ?: "").lowercase()
        val hasOwner = snapOwnerId.isNotBlank() || snapOwnerEmail.isNotBlank() ||
            snapOwnerIdHash.isNotBlank() || snapOwnerEmailHash.isNotBlank()
        if (hasOwner && (curId.isNotBlank() || curEmail.isNotBlank())) {
            // (F7) Both halves must agree where both are known;
            // one matching half never overrides a conflict.
            val idConflict = curId.isNotBlank() &&
                ((snapOwnerId.isNotBlank() && snapOwnerId != curId) ||
                    (snapOwnerIdHash.isNotBlank() &&
                        snapOwnerIdHash != ZaynBackup.ownerHash(curId)))
            val emailConflict = curEmail.isNotBlank() &&
                ((snapOwnerEmail.isNotBlank() && snapOwnerEmail != curEmail) ||
                    (snapOwnerEmailHash.isNotBlank() &&
                        snapOwnerEmailHash != ZaynBackup.ownerHash(curEmail)))
            val anyMatch = (snapOwnerId.isNotBlank() && snapOwnerId == curId) ||
                (snapOwnerEmail.isNotBlank() && snapOwnerEmail == curEmail) ||
                (snapOwnerIdHash.isNotBlank() &&
                    snapOwnerIdHash == ZaynBackup.ownerHash(curId)) ||
                (snapOwnerEmailHash.isNotBlank() &&
                    snapOwnerEmailHash == ZaynBackup.ownerHash(curEmail))
            // (login-restore fix) A CLOUD snapshot is stored
            // server-side under this account's user_id, so one
            // matching half proves it is this account's own
            // snapshot even when the other half conflicts — that
            // conflict is the stale-id stamp a mixed owner
            // marker exported (see EngineStore.setDataOwner),
            // and refusing it bricked every later login restore
            // with no self-heal. Accept + re-tag below + the
            // push-back re-stamps it correctly. A FILE backup
            // has no server keying, so it stays both-halves
            // strict, and a cloud snapshot matching NEITHER half
            // is still refused.
            val cloudHeal = source == "cloud" && anyMatch
            if (!anyMatch || (!cloudHeal && (idConflict || emailConflict))) {
                EngineLogger.log("backup", "restore refused: snapshot belongs to a different account")
                return err("account_mismatch", "This backup belongs to a different account and cannot be restored here")
            }
            if (cloudHeal && (idConflict || emailConflict)) {
                EngineLogger.log("backup", "cloud snapshot owner stamp conflict healed (one half matches)")
            }
        }
        if (!hasOwner && source != "cloud" && curEmail.isNotBlank()) {
            EngineLogger.log("backup", "restore refused: legacy backup with no owner while signed in")
            return err("account_mismatch", "This backup does not say which account it belongs to, so it cannot be restored while signed in")
        }
        // Tag local data with its owner so a later different-account
        // sign-in wipes it first (signed-out file restore included).
        // (login-restore fix) Replace in every arm: tagging the
        // imported data must not merge a stale half from the
        // previous marker into this account's identity.
        when {
            curEmail.isNotBlank() || curId.isNotBlank() ->
                store.setDataOwner(curId, curEmail, replace = true)
            hasOwner -> store.setDataOwner(
                snapOwnerId.ifBlank {
                    if (snapOwnerIdHash.isBlank()) "" else "sha256:$snapOwnerIdHash"
                },
                snapOwnerEmail.ifBlank {
                    if (snapOwnerEmailHash.isBlank()) "" else "sha256:$snapOwnerEmailHash"
                },
                replace = true,
            )
            source == "cloud" && curEmail.isNotBlank() ->
                store.setDataOwner(curId, curEmail, replace = true)
            curEmail.isBlank() ->
                store.setDataOwner("unknown", "unknown@local", replace = true)
        }
        // Validate settings FIRST: nothing is applied until the whole
        // file's known keys check out.
        val settingsObj = if (json.has("settings")) json.optJSONObject("settings") else null
        val invalidKeys = JSONArray()
        var unknownKeys = 0
        if (settingsObj != null) {
            val keys = settingsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                when (store.validateSetting(k, settingsObj.opt(k))) {
                    null -> Unit
                    "unknown_setting" -> unknownKeys++
                    else -> invalidKeys.put(k)
                }
            }
        }
        // (v2.1.12 F3) One bad key must not fail the whole import:
        // invalid keys are skipped (and counted) instead of rejecting
        // the backup — a single stale value used to wipe a whole
        // restore. Unknown keys were already skipped, not an error.
        if (invalidKeys.length() > 0) {
            EngineLogger.log("backup", "backupImport skipping ${invalidKeys.length()} invalid setting(s): ${(0 until invalidKeys.length()).joinToString(", ") { invalidKeys.str(it) }}")
        }
        // (v2.2.8 sync) Merge incoming repo tombstones (max
        // deletedAt wins) before the repo union below. The local
        // pre-merge map is kept: a local deletion NEWER than the
        // snapshot's own tombstone must still win over a legacy
        // untimestamped snapshot listing the repo.
        val localTombstonesBefore = repoTombstones()
        val incomingTombstones = json.optJSONObject("repoTombstones")
        if (incomingTombstones != null) {
            val local = repoTombstones()
            val tKeys = incomingTombstones.keys()
            while (tKeys.hasNext()) {
                val k = tKeys.next()
                val at = incomingTombstones.optLong(k, 0L)
                if (at > local.optLong(k, 0L)) local.put(k, at)
            }
            store.writeJsonMap("zayn/repoTombstones", local)
        }
        // (v2.6.4) Same max-wins merge for removed-provider
        // tombstones, BEFORE provider decisions merge below, so a
        // snapshot carrying both the tombstone and a stale ON row
        // cannot resurrect the removed provider.
        val incomingProvTombstones = json.optJSONObject("provTombstones")
        if (incomingProvTombstones != null) {
            store.mergeProviderTombstones(incomingProvTombstones)
        }
        val snapshotSavedAt = json.optLong("savedAt", 0L)
        // Providers healed by this import (synced repo deletions
        // + tombstone scrub): returned as healedProviders so the
        // sync caller pushes the healed state back instead of
        // re-healing the same stale snapshot on every pull.
        var healedProviders = 0
        var restoredRepos = 0
        var reposFailed = 0
        val reposArr = if (json.has("repos")) json.optJSONArray("repos") else null
        // (v2.9.7) Repo union + synced-deletion under
        // repoAddMutex: a concurrent manual add/delete or
        // manifest fill must not interleave with the import and
        // resurrect a repo the import just removed (or remove
        // one it just added).
        repoAddMutex.lock()
        try {
        if (reposArr != null) {
            for (i in 0 until reposArr.length()) {
                val r = reposArr.optJSONObject(i) ?: continue
                val url = r.str("url", "")
                if (url.isBlank()) continue
                // (v2.9.7 delete-stays-deleted) The tombstone is
                // compared ONLY against the repo's own addedAt
                // (snapshot row, or this device's side map) —
                // never against snapshotSavedAt: a deletion push
                // always saves AFTER its tombstone, so the old
                // savedAt comparison kept the repo on the other
                // session and its next push resurrected it and
                // cleared the tombstone. A re-add after the
                // deletion carries addedAt > tombAt and wins,
                // clearing the tombstone. Legacy rows lose
                // except the narrow legacy-presence case below.
                val canonicalUrl = RepositoryManager.canonicalRepoUrl(url)
                val tombAt = repoTombstoneAt(url)
                val incomingAddedAt = r.optLong("addedAt", 0L)
                val addedAt = incomingAddedAt
                val effectiveAddedAt = maxOf(incomingAddedAt, repoAddedAt(url))
                // Legacy snapshots carry addedAt=0 and savedAt=0:
                // repo presence in the SAME snapshot as its
                // tombstone wins (that snapshot proves the repo
                // existed after that deletion), unless a newer
                // LOCAL tombstone proves a later deletion here.
                // savedAt alone never wins: a deletion push saves
                // AFTER its tombstone (v2.9.7 resurrection).
                val incomingTombAt =
                    incomingTombstones?.optLong(canonicalUrl, 0L) ?: 0L
                val localTombAt =
                    localTombstonesBefore.optLong(canonicalUrl, 0L)
                val legacyPresenceWins = addedAt <= 0L &&
                    snapshotSavedAt <= 0L &&
                    incomingTombAt > 0L &&
                    localTombAt <= incomingTombAt
                val repoWins = (addedAt > tombAt) ||
                    effectiveAddedAt > tombAt ||
                    hasDecisionNewerThan(repoId(url), tombAt) ||
                    legacyPresenceWins
                if (tombAt > 0L && !repoWins) {
                    // Tombstone wins: skip the union re-add, and
                    // remove a stale local copy too (unless a
                    // provider decision newer than the tombstone
                    // proves a local re-add + toggle).
                    val localRepo = RepositoryManager.getRepositories()
                        .firstOrNull {
                            RepositoryManager.canonicalRepoUrl(it.url) ==
                                RepositoryManager.canonicalRepoUrl(url)
                        }
                    if (localRepo != null) {
                        val localRid = repoId(localRepo.url)
                        if (hasDecisionNewerThan(localRid, tombAt)) {
                            clearRepoTombstone(url)
                            stampRepoAddedAt(url, System.currentTimeMillis())
                        } else {
                            try {
                                RepositoryManager.removeRepository(
                                    activity, localRepo,
                                )
                                // Full purge (order+stamp, saved
                                // fallback, bundles, admin,
                                // apiNames), not rows alone.
                                purgeRepoEverywhere(localRid, notify = false)
                                healedProviders++
                                store.clearRepoState(localRid)
                                val email = cloudEmail().lowercase()
                                if (email.isNotBlank()) {
                                    store.forgetAdminRepo(email, localRid)
                                }
                                try {
                                    EngineApp.removeKey(
                                        "providersSnapshot", localRid,
                                    )
                                } catch (e: Exception) { }
                                EngineLogger.log(
                                    "backup",
                                    "tombstoned repo removed on import",
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                EngineLogger.log(
                                    "backup",
                                    "tombstoned repo removal failed: " +
                                        e.javaClass.simpleName,
                                )
                            }
                            continue
                        }
                    } else {
                        continue
                    }
                }
                if (tombAt > 0L && repoWins) {
                    clearRepoTombstone(url)
                }
                // Import re-add: remember the snapshot's addedAt
                // (never import time — a legacy row stamped now
                // would outrank a deletion made elsewhere).
                if (incomingAddedAt > 0L) {
                    stampRepoAddedAt(url, incomingAddedAt)
                }
                // (v2.10.1) Identity url is canonical; the
                // original link rides as displayUrl (legacy
                // snapshots carried it as url itself). Remember
                // it for display/edit only — never identity.
                RepositoryManager.rememberOriginalUrl(
                    RepositoryManager.canonicalRepoUrl(url),
                    r.str("displayUrl", "").ifBlank { url },
                )
                if (legacyPresenceWins && tombAt > 0L) {
                    // Minimal ordering stamp: wins over THIS
                    // tombstone, loses to any later deletion.
                    // Never import time (that would outrank a
                    // deletion made elsewhere before the import).
                    store.recordRepoAddedAt(canonicalUrl, tombAt + 1L)
                }
                if (RepositoryManager.getRepositories().any {
                        RepositoryManager.canonicalRepoUrl(it.url) ==
                            RepositoryManager.canonicalRepoUrl(url)
                    }
                ) {
                    // (v2.9.0) Existing repo: merge/heal from the
                    // snapshot instead of skipping — a placeholder
                    // local record takes the snapshot's real
                    // name/photo/original link, and the merge
                    // guard never downgrades good local metadata.
                    try {
                        RepositoryManager.addRepository(
                            RepositoryData(
                                r.strOrNull("iconUrl"),
                                r.str("name", ""),
                                url,
                                r.strOrNull("description"),
                            ),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        EngineLogger.log("backup", "backupImport repo heal failed: ${e.javaClass.simpleName}")
                    }
                    restoredRepos++
                    continue
                }
                // (v2.1.39 sync audit) Store the repo record
                // DIRECTLY from the snapshot (name + url ride it) —
                // never gate restore on a live manifest fetch.
                // repoAdd() parseRepository()s first, so one failed
                // fetch at login left the repo uninstalled while the
                // import still reported ok; the debounced push-back
                // then overwrote the account snapshot WITHOUT the
                // repo, and every later clear+login had no repo to
                // restore (owner: providers missing, re-add by
                // hand). The manifest is fetched lazily by the
                // normal provider paths. isolate=false semantics
                // stand: bundle hiddenRepos say which profiles see
                // this repo, so nothing is hidden here.
                try {
                    RepositoryManager.addRepository(
                        RepositoryData(
                            r.strOrNull("iconUrl"),
                            r.str("name", ""),
                            url,
                            r.strOrNull("description"),
                        ),
                    )
                    restoredRepos++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reposFailed++
                    EngineLogger.log("backup", "backupImport repo store failed: ${e.javaClass.simpleName}")
                }
            }
        }
        // (v2.8.0 sync desired-state + v2.9.7) A repo deleted
        // from the account snapshot (absent from the incoming
        // repo list, with a tombstone) is removed on this
        // device too — the union above only ever added repos,
        // so a synced deletion never landed locally. Cloud
        // source only; a repo still listed in the snapshot
        // (per-profile hide) is untouched here. The old arm
        // also required the tombstone to be at/after the save, which a
        // deletion push can never satisfy (it saves after its
        // own tombstone), so the deletion never landed and
        // this device pushed the repo back. Now: absent +
        // tombstone removes the local copy unless this device
        // re-added it after the deletion (addedAt > tombAt)
        // or toggled a provider after it (newer decision) —
        // either keeps the repo and clears the tombstone.
        if (source == "cloud" && reposArr != null) {
            val incomingUrls = (0 until reposArr.length())
                .mapNotNull { reposArr.optJSONObject(it)?.str("url", "") }
                .filter { it.isNotBlank() }
                .map { RepositoryManager.canonicalRepoUrl(it) }
                .toSet()
            for (repo in RepositoryManager.getRepositories().toList()) {
                val canonical = RepositoryManager.canonicalRepoUrl(repo.url)
                if (canonical in incomingUrls) continue
                val tombAt = repoTombstones().optLong(canonical, 0L)
                if (tombAt <= 0L) continue
                val rid = repoId(repo.url)
                if (repoAddedAt(repo.url) > tombAt ||
                    hasDecisionNewerThan(rid, tombAt)
                ) {
                    clearRepoTombstone(repo.url)
                    if (repoAddedAt(repo.url) <= tombAt) {
                        stampRepoAddedAt(
                            repo.url, System.currentTimeMillis(),
                        )
                    }
                    continue
                }
                try {
                    RepositoryManager.removeRepository(activity, repo)
                    purgeRepoEverywhere(rid, notify = false)
                    healedProviders++
                    store.clearRepoState(rid)
                    // (v2.9.7) Synced deletion also leaves the
                    // admin desired-state config, so the admin
                    // view cannot show or re-add it.
                    val email = cloudEmail().lowercase()
                    if (email.isNotBlank()) {
                        store.forgetAdminRepo(email, rid)
                    }
                    try {
                        EngineApp.removeKey("providersSnapshot", rid)
                    } catch (e: Exception) { }
                    EngineLogger.log("backup", "synced repo deletion applied locally")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    EngineLogger.log("backup", "synced repo deletion failed: ${e.javaClass.simpleName}")
                }
            }
        }
        } finally {
            repoAddMutex.unlock()
        }
        // Legacy 0.1.7 format: {installed, provOn, pb, theme, lang}.
        if (format != ZaynBackup.FORMAT && format != "zaynplay-backup-0.2.0") {
            val legacyProvOn = json.optJSONObject("provOn")
            // (v2.1.29 account provider state) Timestamped decision
            // merge; legacy snapshots carry no times, so existing
            // local rows keep their value and missing keys are taken
            // (the old keep-local outcome, without the whole-map
            // write that reset absent rows).
            if (legacyProvOn != null) {
                val applied = store.mergeProviderDecisionsApplied(
                    legacyProvOn, json.optJSONObject("provOnAt"),
                )
                healedProviders += scrubTombstonedProviderState()
                restoreProviderPlugins(applied)
            } else {
                healedProviders += scrubTombstonedProviderState()
            }
            resyncNetworkFlags()
            return ok(
                JSONObject().put("restored", true)
                    .put("reposInstalled", restoredRepos)
                    .put("healedProviders", healedProviders),
            )
        }
        // (profile isolation fix) A snapshot carrying a profiles
        // document must never merge its top-level profile-scoped
        // data (provider ON/OFF, library, progress, profile
        // settings) into whichever profile is active here — that
        // leaked the exporting profile's providers/library into a
        // new empty profile. Per-profile bundles merge in
        // mergeImported below; account-level data still merges.
        val hasProfilesDoc =
            (json.optJSONObject("profiles")?.optJSONArray("profiles")?.length() ?: 0) > 0
        // (v2.2.0) Pre-profiles snapshot must not merge profile data
        // into whichever profile is active in a multi-profile install.
        val skipProfileData = hasProfilesDoc || profiles.count() > 1
        var settingsApplied = 0
        var settingsSkippedInvalid = 0
        var settingsSkippedStale = 0
        if (settingsObj != null) {
            val invalidSet = (0 until invalidKeys.length()).map { invalidKeys.str(it) }.toSet()
            // (v2.1.30 provider reorder) providerOrder merges by
            // explicit-reorder time (providerOrderAt), like provOnAt
            // for ON/OFF: the latest arrangement wins and a stale
            // pull never scrambles a newer local one. A fresh device
            // (no local order) takes the account order fully — even
            // from a pre-v2.1.30 snapshot with no timestamp. An old
            // snapshot pulled over an existing local arrangement
            // (timestamp 0 both sides) keeps the local order.
            val localOrder = store.getSettingStringList("providerOrder", emptyList())
            val localOrderAt = store.getSettingLong("providerOrderAt", 0L)
            val incomingOrderAt = (settingsObj.opt("providerOrderAt") as? Number)?.toLong() ?: 0L
            // (v2.1.68) An empty local order with a timestamp is a
            // deliberate reset to default, not "no arrangement":
            // it must also win over a stale pull, or the old
            // arrangement resurrects before the reset pushes.
            val keepLocalOrder = settingsObj.has("providerOrder") &&
                (localOrder.isNotEmpty() || localOrderAt > 0L) &&
                incomingOrderAt <= localOrderAt
            val keys = settingsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k in invalidSet) { settingsSkippedInvalid++; continue }
                if (keepLocalOrder && (k == "providerOrder" || k == "providerOrderAt")) continue
                if (skipProfileData && k in ZaynProfiles.PROFILE_SETTING_KEYS) continue
                // (v2.8.0 sync desired-state) The lock + provider
                // configuration never ride the generic settings
                // loop: they apply below, cloud source only and
                // stamp-guarded, so a file restore can neither
                // lock nor unlock the account and a stale pull
                // cannot revert the synced configuration.
                if (k == "providersLocked" || k == "providersLockedAt" ||
                    k == "providerConfigKeys" || k == "providerConfigRepos" ||
                    k == "providerConfigAt"
                ) continue
                // (F1/F2) Per-setting timestamp guard: a stale
                // snapshot must not revert a newer local change
                // (theme/DNS/order/photo...). Incoming stamp =
                // settingsAt[key], legacy fallback = snapshot
                // savedAt; no local stamp = fresh device, take it.
                val incomingAt = json.optJSONObject("settingsAt")
                    ?.optLong(k, 0L)?.takeIf { it > 0L } ?: snapshotSavedAt
                val localAt = store.settingChangedAt(k)
                if (localAt > 0L && incomingAt > 0L && localAt > incomingAt) {
                    settingsSkippedStale++
                    continue
                }
                val applied = store.withoutSettingsStamp {
                    store.setSetting(k, settingsObj.opt(k))
                }
                if (applied == null) {
                    settingsApplied++
                    if (incomingAt > 0L) {
                        store.stampSettingChangedAt(k, incomingAt)
                    }
                }
            }
        }
        // (v2.8.0 sync desired-state) Lock + allowed-provider
        // configuration from the account snapshot, cloud source
        // only. Stamp guards live in applySyncedProviderConfig:
        // no stamp (legacy snapshot) = no change, stale stamp =
        // no change, file restore = never.
        if (source == "cloud" && settingsObj != null) {
            fun stringList(key: String): List<String>? =
                settingsObj.optJSONArray(key)?.let { arr ->
                    (0 until arr.length()).map { arr.str(it) }.filter { it.isNotBlank() }
                }
            store.applySyncedProviderConfig(
                locked = if (settingsObj.has("providersLocked")) {
                    settingsObj.optBoolean("providersLocked", false)
                } else null,
                lockedAt = (settingsObj.opt("providersLockedAt") as? Number)?.toLong() ?: 0L,
                keys = stringList("providerConfigKeys"),
                repos = stringList("providerConfigRepos"),
                configAt = (settingsObj.opt("providerConfigAt") as? Number)?.toLong() ?: 0L,
            )
        }
        // (v2.1.29 account provider state) ON/OFF merges by explicit
        // decision time (provOnAt): latest toggle wins, a stale pull
        // never resurrects OFF or kills ON, a fresh device takes the
        // account state fully. autoOff is health bookkeeping, not a
        // user decision — an imported autoOff=true must never hide a
        // provider that is ON after the decision merge (both Home
        // paths skip autoOff rows, so a stale snapshot blanked Home).
        // (repo-declared suppression) Declared metadata lands
        // BEFORE decision/apiNames merges, so a snapshot carrying
        // a suppressed inner cannot resurrect it on a fresh
        // device; its ON transfers to the kept inners instead.
        store.mergeDeclaredApiNames(json.optJSONObject("declaredApiNames"))
        val appliedDecisions = if (skipProfileData) {
            emptyList()
        } else {
            store.mergeProviderDecisionsApplied(
                json.optJSONObject("provOn"),
                json.optJSONObject("provOnAt"),
            )
        }
        val provOnMerged = appliedDecisions.size
        val provAutoOffMerged = if (skipProfileData) {
            0
        } else {
            mergeProviderMap(
                "zayn/provAutoOff",
                filterAutoOffForOnProviders(json.optJSONObject("provAutoOff")),
                snapshotSavedAt,
            )
        }
        val provHealthMerged = mergeProviderMap(
            "zayn/provHealth", json.optJSONObject("provHealth"), snapshotSavedAt,
        )
        val provHealthDetailMerged = mergeProviderMap(
            "zayn/provHealthDetail", json.optJSONObject("provHealthDetail"), snapshotSavedAt,
        )
        val libraryMerged = if (skipProfileData) 0 else
            mergeRowMap(EngineStore.KEY_LIBRARY, json.optJSONObject("library"))
        val progressMerged = if (skipProfileData) 0 else
            mergeRowMap(EngineStore.KEY_PROGRESS, json.optJSONObject("progress"))
        val downloadsMerged = mergeRowMap(EngineStore.KEY_DOWNLOADS, json.optJSONObject("downloads"))
        // (v2.1.29 E-06) Custom sites union-merge (never delete local)
        // + remembered API names.
        val customSitesMerged = mergeCustomSites(
            json.optJSONObject("customSites"),
            json.optJSONObject("customSiteTombstones"),
            snapshotSavedAt,
        )
        val apiNamesMerged = store.mergeProviderApiNames(json.optJSONObject("providerApiNames"))
        // (v2.1.36 sub-profiles) Merge the profiles document (old
        // snapshots have none — existing data stays the first
        // profile). On a fresh device this adopts the account's
        // profiles and applies the default profile's bundle, which
        // supersedes the top-level merge above (same data, profile
        // form). Changed provider keys join the restore below.
        val profileChanged = profiles.mergeImported(json.optJSONObject("profiles"))
        // Tombstone scrub/reconcile: whatever the snapshot (or
        // this device) still held for removed providers — live
        // rows, order, saved, bundles, admin, apiNames, .cs3 —
        // is purged now, before restore loads anything, and
        // counted in healedProviders for the push-back.
        healedProviders += scrubTombstonedProviderState()
        // (v2.1.30 restore consistency) Make the restored ON/OFF
        // REAL on this device (install/load ON, unload applied OFF)
        // — after apiNames merge, which the load resolution needs.
        restoreProviderPlugins(appliedDecisions + profileChanged)
        // Settings mirror of the provider configuration, in
        // case the import landed while another account's mirror
        // was showing (account switch).
        store.reconcileProviderConfigSetting()
        resyncNetworkFlags()
        return ok(
            JSONObject()
                .put("restored", true)
                .put("reposInstalled", restoredRepos)
                .put("reposFailed", reposFailed)
                .put("settingsApplied", settingsApplied)
                .put("settingsSkippedUnknown", unknownKeys)
                .put("settingsSkippedInvalid", settingsSkippedInvalid)
                .put("settingsSkippedStale", settingsSkippedStale)
                .put("provOnMerged", provOnMerged)
                .put("provAutoOffMerged", provAutoOffMerged)
                .put("provHealthMerged", provHealthMerged)
                .put("provHealthDetailMerged", provHealthDetailMerged)
                .put("libraryMerged", libraryMerged)
                .put("progressMerged", progressMerged)
                .put("downloadsMerged", downloadsMerged)
                .put("customSitesMerged", customSitesMerged)
                .put("apiNamesMerged", apiNamesMerged)
                .put("healedProviders", healedProviders),
        )
    }

    /**
     * Merge one row map (library / progress / downloads) by id: the
     * backup row wins only when it is newer (updatedAt); a row the
     * backup does not have stays untouched. Returns merged count.
     */
    /**
     * (v2.1.30 restore consistency) A restore used to merge only the
     * ON/OFF rows: on a fresh install the Home tabs appeared (ON
     * pairs drive them) but no plugin was installed or loaded, so
     * tapping a tab could not load content, and the Providers page
     * showed OFF whenever the ON row was stored under a MainAPI name
     * while the unloaded plugin's row still carried the plugin name.
     * Make the restore REAL, in the background, with the exact load
     * job a manual ON toggle starts (download + dex load + per-API
     * expansion + remembered names) — without rewriting the decision
     * rows, so their account timestamps stand. Every ON pair whose
     * plugin is not loaded gets a job (not only newly-applied keys:
     * a pull that applied nothing on a wiped device must still
     * install). Symmetrically, an applied OFF whose plugin is still
     * loaded is unloaded (the unload job itself refuses while a
     * sibling API is ON). Already-loaded ON providers are untouched,
     * so a same-device logout/login restore downloads nothing.
     */
    private fun restoreProviderPlugins(appliedKeys: List<String>) {
        bridgeScope.launch {
            try {
                val unloaded = mutableSetOf<String>()
                for (k in appliedKeys) {
                    val rid = k.substringBefore("|", "")
                    val name = k.substringAfter("|", "")
                    if (rid.isBlank() || name.isBlank()) continue
                    if (store.isProviderOn(rid, name)) continue
                    val repo = findRepo(rid) ?: continue
                    if (localPluginData(repo, name) == null) continue
                    val key = canonicalProviderKey(rid, name)
                    if (!unloaded.add(key)) continue
                    val gen = providerLoadGen.getOrPut(key) { AtomicLong(0) }.incrementAndGet()
                    cancelProviderLoad(key)
                    startProviderUnloadJob(repo, rid, name, key, gen)
                }
                val started = mutableSetOf<String>()
                // (phase3 fresh-account) Selected provider first,
                // like boot load order: with the 4-permit load gate
                // above, launch order decides who downloads first,
                // and the first Home feed needs the selected one.
                // A tombstoned selected provider is not the
                // foreground hope any more: first remaining ON
                // takes the foreground permit instead.
                val rawSelectedKey = store.getSettingString("savedProvider", "")
                val decisionAt = store.providerDecisionMap()
                val selectedKey = if (rawSelectedKey.isNotBlank() &&
                    store.isProviderTombstoned(
                        rawSelectedKey,
                        decisionAt.optLong(rawSelectedKey, 0L),
                    )
                ) "" else rawSelectedKey
                val onPairs = store.providerOnPairs()
                    .sortedBy { (rid, name) ->
                        if ("$rid|$name" == selectedKey) 0 else 1
                    }
                for ((rid, name) in onPairs) {
                    val repo = findRepo(rid) ?: continue
                    // Removed-from-manifest providers are never
                    // reinstalled by a restore, even when a stale
                    // ON row survived the import scrub (decision
                    // newer than the tombstone = re-added, loads).
                    if (store.isProviderTombstoned(
                            "$rid|$name",
                            decisionAt.optLong("$rid|$name", 0L),
                        )
                    ) continue
                    if (store.isProviderAutoOff(rid, name)) continue
                    if (resolveApi(name, null, rid) != null) continue
                    val key = canonicalProviderKey(rid, name)
                    if (!started.add(key)) continue
                    if (providerLoadJobs[key]?.isActive == true) continue
                    val gen = providerLoadGen.getOrPut(key) { AtomicLong(0) }.incrementAndGet()
                    cancelProviderLoad(key)
                    EngineLogger.log("bridge", "restore install ON provider $name")
                    // Selected provider = foreground permit; a
                    // blank savedProvider (brand-new account)
                    // makes the first ON provider foreground.
                    val isForeground = if (selectedKey.isNotBlank()) {
                        "$rid|$name" == selectedKey
                    } else {
                        started.size == 1
                    }
                    startProviderLoadJob(repo, rid, name, key, gen, listOf("$rid|$name"), isForeground)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                EngineLogger.log("bridge", "restoreProviderPlugins threw ${t.javaClass.simpleName}")
            }
        }
    }

    /** (F13) Custom-site signature: repo-scoped identity. */
    private fun customSiteSig(key: String, site: JSONObject): String =
        key + "|" + site.str("name", "").trim().lowercase() + "|" +
            site.str("url", "").trim().lowercase().trimEnd('/')

    /**
     * (F13) Custom sites merge with deletion tombstones: a
     * deleted site must not resurrect from a stale snapshot,
     * and a re-added site (addedAt after the tombstone) wins
     * and clears it. Legacy sites without addedAt use the
     * snapshot save time as their age bound.
     */
    private fun mergeCustomSites(
        incoming: JSONObject?,
        incomingTombstones: JSONObject? = null,
        snapshotSavedAt: Long = 0L,
    ): Int {
        val tombstones = store.customSiteTombstones()
        var tombChanged = false
        if (incomingTombstones != null) {
            val tk = incomingTombstones.keys()
            while (tk.hasNext()) {
                val k = tk.next()
                val at = incomingTombstones.optLong(k, 0L)
                if (at > tombstones.optLong(k, 0L)) {
                    tombstones.put(k, at)
                    tombChanged = true
                }
            }
        }
        val current = store.customSitesMap()
        var merged = 0
        var changed = false
        // Local sites deleted elsewhere (tombstone newer than
        // their addedAt) are removed here too.
        val localKeys = current.keys().asSequence().toList()
        for (k in localKeys) {
            val cur = current.optJSONArray(k) ?: continue
            val out = JSONArray()
            for (i in 0 until cur.length()) {
                val site = cur.optJSONObject(i) ?: continue
                val tombAt = tombstones.optLong(customSiteSig(k, site), 0L)
                val addedAt = site.optLong("addedAt", 0L)
                if (tombAt > 0L && tombAt >= addedAt && addedAt > 0L) {
                    changed = true
                    continue
                }
                if (tombAt > 0L && addedAt == 0L &&
                    snapshotSavedAt > 0L && tombAt >= snapshotSavedAt &&
                    incoming != null
                ) {
                    // Legacy local row + a snapshot that knows
                    // the deletion and does not carry the site
                    // newer: deletion stands.
                    val incArr = incoming.optJSONArray(k)
                    var carried = false
                    if (incArr != null) {
                        for (j in 0 until incArr.length()) {
                            val incSite = incArr.optJSONObject(j) ?: continue
                            if (customSiteSig(k, incSite) ==
                                customSiteSig(k, site)
                            ) carried = true
                        }
                    }
                    if (!carried) {
                        changed = true
                        continue
                    }
                }
                out.put(site)
            }
            if (out.length() != cur.length()) current.put(k, out)
        }
        if (incoming != null) {
            val keys = incoming.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val inc = incoming.optJSONArray(k) ?: continue
                val seen = HashSet<String>()
                val out = JSONArray()
                val cur = current.optJSONArray(k)
                if (cur != null) {
                    for (i in 0 until cur.length()) {
                        val site = cur.optJSONObject(i) ?: continue
                        if (seen.add(customSiteSig(k, site))) out.put(site)
                    }
                }
                for (i in 0 until inc.length()) {
                    val site = inc.optJSONObject(i) ?: continue
                    val name = site.str("name", "")
                    val url = site.str("url", "")
                    if (name.isBlank() || url.isBlank()) continue
                    val sig = customSiteSig(k, site)
                    val tombAt = tombstones.optLong(sig, 0L)
                    val addedAt = site.optLong("addedAt", 0L)
                    if (tombAt > 0L) {
                        val effectiveAdded =
                            if (addedAt > 0L) addedAt else snapshotSavedAt
                        if (tombAt >= effectiveAdded) continue
                        // Re-added after deletion: wins, clears.
                        tombstones.remove(sig)
                        tombChanged = true
                    }
                    if (seen.add(sig)) {
                        out.put(site)
                        merged++
                        changed = true
                    }
                }
                current.put(k, out)
            }
        }
        if (changed) store.setCustomSites(current)
        if (tombChanged) store.writeCustomSiteTombstones(tombstones)
        return merged
    }

    private fun mergeRowMap(key: String, incoming: JSONObject?): Int {
        if (incoming == null) return 0
        var merged = 0
        val keys = incoming.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val rawEntry = incoming.optJSONObject(k) ?: continue
            // (v2.1.29 E-06) Validate row shapes; normalise downloads.
            val newEntry = JSONObject(rawEntry.toString())
            when (key) {
                EngineStore.KEY_LIBRARY -> {
                    val status = newEntry.str("status", "")
                    if (newEntry.str("url", "").isBlank() ||
                        newEntry.str("title", "").isBlank() ||
                        status !in setOf(
                            "watching", "plantowatch", "completed", "added",
                            "onhold", "dropped",
                        )
                    ) continue
                }
                EngineStore.KEY_PROGRESS -> {
                    val pos = newEntry.opt("posSec")
                    val dur = newEntry.opt("durSec")
                    if (pos !is Number || dur !is Number ||
                        pos.toInt() < 0 || dur.toInt() < 0 ||
                        pos.toInt() > 7 * 24 * 3600 || dur.toInt() > 7 * 24 * 3600
                    ) continue
                }
                EngineStore.KEY_DOWNLOADS -> {
                    val st = newEntry.str("status", "")
                    if (st == "downloading" || st == "queued") {
                        newEntry.put("status", "paused")
                    } else if (st == "done") {
                        val path = newEntry.str("path", "")
                        // (v2.1.33) Published downloads are content
                        // URIs — File.exists() would wrongly pause them.
                        if (path.isBlank() || !downloads.pathExists(path)) {
                            newEntry.put("status", "paused")
                            newEntry.put(
                                "errorDetail",
                                "Downloaded file not on this phone — download again",
                            )
                        }
                    } else if (st !in setOf("paused", "failed", "done")) {
                        continue
                    }
                }
            }
            // (F8/F9) Canonical identity on import: an old-id
            // row from another device must merge into the same
            // canonical row, not duplicate beside it.
            val canonicalKey = when (key) {
                EngineStore.KEY_LIBRARY, EngineStore.KEY_PROGRESS -> {
                    val url = newEntry.str("url", "")
                    val provider = newEntry.str("providerName", "")
                        .ifBlank { newEntry.str("provider", "") }
                    if (url.isNotBlank()) {
                        val epSuffix = k.substringAfterLast("|ep:", "")
                            .takeIf { it != k && it.isNotBlank() }
                        val base = ZaynLibrary.bookmarkId(url, provider).toString()
                        if (epSuffix != null) "$base|ep:$epSuffix" else base
                    } else k
                }
                EngineStore.KEY_DOWNLOADS ->
                    ZaynDownloads.rowCanonicalId(newEntry) ?: k
                else -> k
            }
            if (canonicalKey != k) newEntry.put("id", canonicalKey)
            val oldEntry = store.mapEntry(key, canonicalKey)
            val newAt = newEntry.optLong("updatedAt", 0L)
            val oldAt = oldEntry?.optLong("updatedAt", 0L) ?: 0L
            // (v2.1.39) A local Remove tombstone for the same content
            // (any key variant: legacy/title/blank-url) blocks a
            // stale incoming progress row from resurrecting the CW
            // card, even when this exact key is absent locally.
            if (key == EngineStore.KEY_PROGRESS &&
                newEntry.optInt("posSec", 0) > 0 &&
                !newEntry.optBoolean("deleted", false)
            ) {
                val local = store.readJsonMap(EngineStore.KEY_PROGRESS)
                val lk = local.keys()
                var blocked = false
                while (lk.hasNext() && !blocked) {
                    val row = local.optJSONObject(lk.next()) ?: continue
                    if (!row.optBoolean("deleted", false)) continue
                    if (row.optLong("updatedAt", 0L) < newAt) continue
                    val sameUrl = newEntry.str("url", "").isNotBlank() &&
                        row.str("url", "") == newEntry.str("url", "")
                    val sameBlankTitle = newEntry.str("url", "").isBlank() &&
                        row.str("url", "").isBlank() &&
                        row.str("title", "").isNotBlank() &&
                        row.str("title", "") == newEntry.str("title", "")
                    if ((sameUrl || sameBlankTitle) &&
                        row.str("ep", "") == newEntry.str("ep", "")
                    ) {
                        blocked = true
                    }
                }
                if (blocked) continue
            }
            // Identical row: no Room rewrite (every pull used to
            // re-upsert every library/progress row it carried).
            if (oldEntry != null &&
                store.canonicalJson(oldEntry) == store.canonicalJson(newEntry)
            ) continue
            if (oldEntry == null || newAt >= oldAt) {
                store.putMapEntry(key, canonicalKey, newEntry)
                merged++
            }
        }
        return merged
    }

    /**
     * Merge one provider map (provOn / provAutoOff / provHealth /
     * provHealthDetail): backup keys overlay the existing map, keys
     * the backup does not have stay. Returns merged count.
     */
    private fun mergeProviderMap(
        key: String,
        incoming: JSONObject?,
        snapshotSavedAt: Long = 0L,
    ): Int {
        if (incoming == null) return 0
        val merged = JSONObject(store.readJsonMap(key).toString())
        // (F18) Health freshness: detail rows carry updatedAtMs;
        // a stale snapshot must not overlay newer local health /
        // autoOff state. Legacy snapshot (no savedAt) keeps the
        // old overlay behaviour only where no local detail is
        // newer than the incoming detail.
        val localDetail = if (key == "zayn/provHealthDetail") merged
            else store.readJsonMap("zayn/provHealthDetail")
        var count = 0
        val keys = incoming.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (key == "zayn/provHealthDetail") {
                val incAt = incoming.optJSONObject(k)
                    ?.optLong("updatedAtMs", 0L) ?: 0L
                val localAt = merged.optJSONObject(k)
                    ?.optLong("updatedAtMs", 0L) ?: 0L
                if (localAt > incAt && localAt > 0L) continue
            } else if (snapshotSavedAt > 0L) {
                val localAt = localDetail.optJSONObject(k)
                    ?.optLong("updatedAtMs", 0L) ?: 0L
                if (localAt > snapshotSavedAt) continue
            }
            if (store.canonicalJson(merged.opt(k)) ==
                store.canonicalJson(incoming.opt(k))
            ) continue
            merged.put(k, incoming.opt(k))
            count++
        }
        if (count > 0) store.writeJsonMap(key, merged)
        return count
    }

    /**
     * (v2.1.29 account provider state) Drop imported autoOff=true
     * for providers that are ON locally (after the decision merge):
     * autoOff is stale health bookkeeping, and both Home provider
     * paths skip autoOff rows — importing it hid ON providers and
     * left Home on "No provider selected".
     */
    private fun filterAutoOffForOnProviders(incoming: JSONObject?): JSONObject? {
        if (incoming == null) return null
        val out = JSONObject()
        val keys = incoming.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val repoId = k.substringBefore("|", "")
            val name = k.substringAfter("|", "")
            if (incoming.optBoolean(k, false) && repoId.isNotBlank() && name.isNotBlank() &&
                store.isProviderOn(repoId, name)
            ) {
                out.put(k, false)
            } else {
                out.put(k, incoming.opt(k))
            }
        }
        return out
    }

    /** Size of a file or directory tree (bytes). Shared by cacheClear / cacheSize.
     * (audit P2 #46c / W7-11) Bounded: max depth 16, max 20,000
     * entries, symlinks never followed — a symlink loop used to
     * recurse until StackOverflowError. A cut-off subtree counts
     * as 0 for the part below the cut (logged once per call site
     * only via the caller's own log line); the total stays a
     * lower bound, never an invented number. */
    private fun dirSize(f: File): Long = dirSizeBounded(f, 0, IntArray(1))

    private fun dirSizeBounded(f: File, depth: Int, seen: IntArray): Long {
        if (!f.exists()) return 0
        if (seen[0] >= 20_000 || depth > 16) return 0
        seen[0]++
        if (f.isFile) return f.length()
        return try {
            if (java.nio.file.Files.isSymbolicLink(f.toPath())) return 0
            f.listFiles()?.sumOf { dirSizeBounded(it, depth + 1, seen) } ?: 0
        } catch (e: Exception) {
            0
        }
    }

    private fun deleteContents(f: File) {
        f.listFiles()?.forEach {
            try {
                if (it.isDirectory) it.deleteRecursively() else it.delete()
            } catch (e: Exception) {
            }
        }
    }

    /**
     * (Phase 6) The WebView part of this doc is history: cacheClear no
     * longer clears any WebView cache (there is none) and freedMB is
     * the re-measured cacheDir delta alone. The webView* reply fields
     * stay (0/false) for shape stability.
     * (v1.0.18 P16-06) cacheClear used to clear the WebView cache too
     * (via MainActivity's UI-thread callback) and the poster prefetch
     * cache, and reports the REAL freed MB measured before/after —
     * never the old hardcoded 248 MB.
     * (v1.0.28 item 4) FIXED double-count: posterBytes used to be added
     * on top of dirSize(cacheDir), which already includes posters/ —
     * before/after are now dirSize(cacheDir) alone, and freedMB counts
     * only the WebView HTTP-cache portion (Cache/ + Code Cache/), not
     * the whole app_webview dir (Local Storage, databases, GPUCache are
     * storage, not cache, and are never cleared here).
     * (v1.0.28 item 6) Safe cleanup: only disposable cache is deleted —
     * never user downloads, the Room DB, provider repos/extensions,
     * account data, settings, or a downloaded update APK/ZIP awaiting
     * install (ZaynPlay.apk/.zip are preserved when present; the updater
     * itself removes them on stale/failed verification or after
     * install). Old auto-backup JSONs are pruned to the latest 4.
     * Stale .tmp and .partial files under cacheDir are deleted with the
     * rest of the disposable cache in this same manual clear.
     */
    /** (cache audit) The extractor WebViews (WebViewResolver) DO leave
     * a Chromium cache under app_webview — the old "no WebView, always
     * 0" claim was wrong for that path, and Clear cache never touched
     * it. Only the disposable cache subdirs count/are cleared here;
     * Local Storage / IndexedDB / cookies (captcha + session state)
     * are storage, not cache, and stay. */
    private fun webViewCacheDirs(): List<File> {
        val root = File(activity.applicationInfo.dataDir, "app_webview")
        return listOf(
            File(root, "Cache"), File(root, "Code Cache"), File(root, "GPUCache"),
            File(root, "Default/Cache"), File(root, "Default/Code Cache"),
            File(root, "Default/GPUCache"),
            File(root, "Default/Service Worker/CacheStorage"),
        )
    }

    private fun webViewCacheBytes(): Long =
        webViewCacheDirs().sumOf { dirSize(it) }

    private fun clearWebViewCacheDirs() {
        webViewCacheDirs().forEach {
            try {
                if (it.exists()) it.deleteRecursively()
            } catch (e: Exception) {
            }
        }
    }

    /** Delete disposable cache contents, preserving a downloaded update
     * APK/ZIP awaiting install (item 6: never delete active updater
     * files) and the live OkHttp cache dirs (compose-posters +
     * http_cache are evicted via their Cache instances in cacheClear;
     * deleting their folders under the live clients corrupts their
     * journals — the old code deleted compose-posters exactly that
     * way). The legacy posters/ dir is NOT preserved: nothing reads
     * it any more. Everything else under cacheDir is disposable. */
    private fun deleteCacheContents(f: File) {
        f.listFiles()?.forEach {
            try {
                if (it.isFile && (it.name == "ZaynPlay.apk" || it.name == "ZaynPlay.zip")) return@forEach
                // (v2.1.29 E-17 + cache audit) Preserve crash reports,
                // the live HTTP/poster caches (evicted above), and
                // in-use subtitle files.
                if (it.isDirectory && (it.name == "crashes" || it.name == "http_cache" || it.name == "compose-posters")) return@forEach
                if (it.isFile && (it.name == "zp-sub.vtt" || it.name == "zp-sub.srt")) return@forEach
                if (it.isDirectory) it.deleteRecursively() else it.delete()
            } catch (e: Exception) {
            }
        }
    }

    private suspend fun cacheClear(): JSONObject {
        val cacheDir = activity.cacheDir
        val extCache = activity.externalCacheDir
        val posterBytesBefore = dirSize(File(cacheDir, "compose-posters"))
        val webViewBytesBefore = webViewCacheBytes()
        val before = dirSize(cacheDir) + (extCache?.let { dirSize(it) } ?: 0) + webViewBytesBefore
        // Release the player first (its SimpleCache lives in cacheDir).
        // (audit P2 #46b / W7-10) The clearCache callback wait is
        // bounded at 10 s: a callback that never fires used to leave
        // the bridge call unanswered (JS times out at 30 s, the
        // native job lingers). A timeout logs and the clear carries
        // on without the player's bytes — the rest of the clear is
        // still real work, not a reason to fail the whole call.
        val cacheCleared = withTimeoutOrNull(10_000) {
            kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
                player.clearCache { cont.resume(Unit) }
            }
        }
        if (cacheCleared == null) {
            EngineLogger.log("cache", "cacheClear player.clearCache callback timed out after 10 s — continuing without it")
        }
        // (cache audit) Evict the two live OkHttp caches through
        // their Cache instances (journal-safe) and drop the extractor
        // WebView cache dirs. Before this, Clear cache preserved
        // http_cache untouched, deleted compose-posters under its
        // live Cache, and never touched app_webview at all.
        PosterLoader.clearDiskCache()
        clearSharedHttpCache()
        clearWebViewCacheDirs()
        // (cache audit) A stale (already-installed) update APK is
        // disposable too; a newer one awaiting Install is kept.
        updater.cleanupStaleUpdateFiles()
        try {
            ZaynBackup.pruneOldBackups(activity, store.getSettingString("backupFolder", "/Zayn Play/Backup"))
        } catch (e: Exception) {
        }
        deleteCacheContents(cacheDir)
        if (extCache != null) deleteCacheContents(extCache)
        val after = dirSize(cacheDir) + (extCache?.let { dirSize(it) } ?: 0) + webViewCacheBytes()
        val freedMB = ((before - after).coerceAtLeast(0)) / 1048576.0
        EngineLogger.log("cache", "cleared ${"%.1f".format(freedMB)} MB")
        return JSONObject()
            .put("freedMB", freedMB)
            .put("webViewCleared", true)
            .put("webViewMB", webViewBytesBefore / 1048576.0)
            .put("posterBytes", posterBytesBefore)
    }

    /**
     * (v1.0.18 P16-06) Real cache sizes, for the Settings cache page.
     * (v1.0.28 item 4) FIXED double-count: cacheMB is dirSize(cacheDir)
     * alone — posterMB is a SUB-ITEM of it, never added on top (the old
     * code added posterBytes on top, and the JS summed cacheMB +
     * posterMB). webViewMB is still the whole app_webview dir for the
     * old display, but `areas` now breaks it into webviewCache (HTTP
     * cache) vs webviewStorage (Local Storage / databases / GPUCache).
     * (v1.0.28 item 5) Phase 1D per-area breakdown, measured without
     * double-counting: every byte under cacheDir appears in exactly one
     * of exoplayer / posters / http_cache / subtitle / updater /
     * otherCache; the remaining areas live outside cacheDir. Field
     * names are the contract with the JS renderer — keep them exactly.
     */
    private fun cacheSize(): JSONObject {
        val cacheDir = activity.cacheDir
        val webViewDir = File(activity.applicationInfo.dataDir, "app_webview")
        val dataDir = File(activity.applicationInfo.dataDir)
        // (v2.1.29 E-54) Single walk of cacheDir, bucketed by child.
        var exoBytes = 0L
        var posterBytes = 0L
        var httpCacheBytes = 0L
        var subtitleBytes = 0L
        var updaterBytes = 0L
        var cacheDirBytes = 0L
        cacheDir.listFiles()?.forEach { child ->
            val bytes = dirSize(child)
            cacheDirBytes += bytes
            when (child.name) {
                "exoplayer" -> exoBytes = bytes
                // (cache audit) The real poster cache is
                // compose-posters; it used to fall into otherCache
                // (never shown) while the Posters row measured only
                // the dead legacy posters/ dir. Legacy bytes count
                // here too until the sweep removes them.
                "compose-posters", "posters" -> posterBytes += bytes
                "http_cache" -> httpCacheBytes = bytes
                "zp-sub.vtt", "zp-sub.srt" -> subtitleBytes += bytes
                "ZaynPlay.apk", "ZaynPlay.zip" -> updaterBytes += bytes
            }
        }
        val otherCacheBytes = (cacheDirBytes - exoBytes - posterBytes - httpCacheBytes - subtitleBytes - updaterBytes).coerceAtLeast(0)
        val externalCacheBytes = activity.externalCacheDir?.let { dirSize(it) } ?: 0
        val webviewCacheBytes = webViewCacheBytes()
        val webviewStorageBytes = (dirSize(webViewDir) - webviewCacheBytes).coerceAtLeast(0)
        val dbBytes = dirSize(File(dataDir, "databases"))
        val pluginsBytes = dirSize(File(activity.filesDir, RepositoryManager.ONLINE_PLUGINS_FOLDER))
        val downloadsBytes = try {
            dirSize(downloads.downloadDir())
        } catch (e: Exception) {
            0L
        }
        val backupsBytes = try {
            val legacyDirs = listOf(
                "/Download/Zayn Play Backup", "/Documents/Zayn Play", "/Zayn Play/Backup",
            ).sumOf { dirSize(ZaynBackup.resolveFolder(activity, it)) }
            // (v2.1.29 E-43) Shared-storage backups via MediaStore.
            var shared = 0L
            try {
                val uri = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
                activity.contentResolver.query(
                    uri,
                    arrayOf(android.provider.MediaStore.MediaColumns.SIZE),
                    android.provider.MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                    arrayOf("%Zayn Play%"),
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) shared += cursor.getLong(0)
                }
            } catch (e: Exception) {
            }
            legacyDirs + shared
        } catch (e: Exception) {
            0L
        }
        val cacheBytes = cacheDirBytes + externalCacheBytes
        val areas = JSONObject()
            .put("exoplayer", exoBytes)
            .put("posters", posterBytes)
            .put("http_cache", httpCacheBytes)
            .put("subtitle", subtitleBytes)
            .put("updater", updaterBytes)
            .put("otherCache", otherCacheBytes)
            .put("externalCache", externalCacheBytes)
            .put("webviewCache", webviewCacheBytes)
            .put("webviewStorage", webviewStorageBytes)
            .put("db", dbBytes)
            .put("plugins", pluginsBytes)
            .put("downloads", downloadsBytes)
            .put("backups", backupsBytes)
        return JSONObject()
            .put("cacheMB", cacheBytes / 1048576.0)
            .put("webViewMB", dirSize(webViewDir) / 1048576.0)
            .put("posterMB", posterBytes / 1048576.0)
            .put("posterBytes", posterBytes)
            .put("areas", areas)
            // (cache audit) Shape kept; the counters belonged to the
            // removed dead poster cache and are honestly zero now.
            .put("posterStats", JSONObject()
                .put("hits", 0L)
                .put("misses", 0L)
                .put("evicted", 0L)
                .put("bytesDownloaded", 0L))
            .put("exoStats", JSONObject().put("cacheBytes", exoBytes))
    }

    private fun fileBytes(f: File): Long = if (f.exists() && f.isFile) f.length() else 0L

    /** (v1.0.18 P17-23) Persist custom sites (Room) from the clone page. */
    private fun customSitesSet(params: JSONObject): JSONObject {
        val sites = params.optJSONObject("sites")
            ?: return err("invalid_input", "Missing sites")
        // (F13) Validate shape, diff against current under the
        // store lock-step: removed sites write tombstones (so a
        // stale snapshot cannot resurrect them), added sites
        // clear tombstones and stamp addedAt. Arbitrary JSON
        // never replaces the map blindly.
        val now = System.currentTimeMillis()
        val clean = JSONObject()
        val keys = sites.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val arr = sites.optJSONArray(k) ?: continue
            val out = JSONArray()
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val site = arr.optJSONObject(i) ?: continue
                val name = site.str("name", "").trim()
                val url = site.str("url", "").trim()
                if (name.isBlank() || url.isBlank()) continue
                val row = JSONObject(site.toString())
                if (row.optLong("addedAt", 0L) <= 0L) {
                    row.put("addedAt", now)
                }
                if (seen.add(customSiteSig(k, row))) out.put(row)
            }
            clean.put(k, out)
        }
        val current = store.customSitesMap()
        val tombstones = store.customSiteTombstones()
        var tombChanged = false
        fun sigsOf(map: JSONObject): Set<String> {
            val out = HashSet<String>()
            val ks = map.keys()
            while (ks.hasNext()) {
                val k = ks.next()
                val arr = map.optJSONArray(k) ?: continue
                for (i in 0 until arr.length()) {
                    val site = arr.optJSONObject(i) ?: continue
                    out.add(customSiteSig(k, site))
                }
            }
            return out
        }
        val newSigs = sigsOf(clean)
        for (sig in sigsOf(current)) {
            if (sig !in newSigs) {
                tombstones.put(sig, now)
                tombChanged = true
            }
        }
        for (sig in newSigs) {
            if (tombstones.has(sig)) {
                tombstones.remove(sig)
                tombChanged = true
            }
        }
        store.setCustomSites(clean)
        if (tombChanged) store.writeCustomSiteTombstones(tombstones)
        return ok(JSONObject().put("sites", store.customSitesMap()))
    }

    /** (v1.0.18 P17-21) Real settings reset: settings only, never the
        library/progress/downloads. The confirm lives in JS. */
    private fun settingsReset(): JSONObject {
        val reset = store.resetSettingsToDefaults()
        // (v2.1.29 E-05) Re-apply side effects of reset values.
        try {
            EngineApp.syncFlagsFromStore()
            PosterLoader.setDnsMode(EngineApp.dnsMode)
            app.initClient(activity)
            com.lagradost.cloudstream3.insecureApp.initClient(activity, ignoreSSL = true)
        } catch (t: Throwable) {
            EngineLogger.log("bridge", "reset client rebuild failed: ${t.javaClass.simpleName}")
        }
        try {
            ZaynBackupScheduler.schedule(activity, store)
        } catch (t: Throwable) {
            EngineLogger.log("bridge", "reset backup schedule failed: ${t.javaClass.simpleName}")
        }
        return JSONObject().put("reset", reset).put("reload", true)
    }

    // ---- mapping helpers ----

    /** (v2.1.34) A provider string that is a real value, or null:
     * blank and the literal "null" some providers emit are absent,
     * never a title/value to display. */
    private fun realStrOrNull(v: String?): String? =
        v?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("null", ignoreCase = true) &&
                // A provider's literal "Untitled" is a blank title:
                // treating it as real blocked healing/enrichment.
                !it.equals("Untitled", ignoreCase = true)
        }

    /**
     * (v2.1.34) Extract a REAL title from a provider url/data string
     * that is itself JSON (LoadData/Id-style payloads many providers
     * pass as the item url: {"title":…,"url":…} and nested variants).
     * This is the source fix for feeds full of "Untitled": providers
     * such as CNC/MovieBox-style feeds return a blank SearchResponse
     * name with a real poster+url, and the title was sitting inside
     * that url JSON all along — the UI then had to run a full
     * provider load() per blank card to recover it. Only JSON title
     * fields count; a title is NEVER invented from a URL slug or a
     * poster filename. Returns null when the string is not JSON or
     * carries no real title field.
     */
    private fun titleFromDataString(s: String?, reject: String? = null): String? {
        var t = s?.trim() ?: return null
        if (t.length > 512 * 1024) return null
        // Some providers URL-encode the JSON payload (%7B…%7D):
        // decode once so its real title is still recovered.
        if (t.startsWith("%7B", ignoreCase = true) || t.startsWith("%5B", ignoreCase = true)) {
            t = try {
                java.net.URLDecoder.decode(t, "UTF-8").trim()
            } catch (e: Exception) {
                return null
            }
        }
        if (!t.startsWith("{") && !t.startsWith("[")) return null
        val found = try {
            if (t.startsWith("{")) titleFromJsonObject(JSONObject(t), 0)
            else titleFromJsonValue(JSONArray(t), 0)
        } catch (e: Exception) {
            null
        }
        // A payload whose only "name" is the provider/site name is
        // not a title — every card would read as the provider.
        if (found != null && reject != null && found.equals(reject.trim(), ignoreCase = true)) {
            return null
        }
        return found
    }

    private fun titleFromJsonValue(v: Any?, depth: Int): String? = when (v) {
        is JSONObject -> titleFromJsonObject(v, depth)
        is JSONArray -> {
            // (v2.11.4 F22) Arrays count toward the depth cap:
            // nested arrays used to recurse unbounded.
            var found: String? = null
            if (depth < 4) {
            var i = 0
            while (found == null && i < minOf(v.length(), 3)) {
                found = titleFromJsonValue(v.opt(i), depth + 1)
                i++
            }
            }
            found
        }
        // Stringified JSON nested inside a field ({"data":"{…}"}).
        is String -> if (depth < 4) titleFromDataString(v) else null
        else -> null
    }

    private fun titleFromJsonObject(o: JSONObject, depth: Int): String? {
        // Title fields in priority order, at this level first.
        for (key in listOf("title", "name", "originalTitle", "engName", "original_name", "japName")) {
            when (val v = o.opt(key)) {
                is String -> {
                    val t = realStrOrNull(v)
                    // A URL or a bare numeric id in a name field is
                    // not a title.
                    if (t != null && !t.contains("://") && !t.all { it.isDigit() }) return t
                }
                // AniList-style title object:
                // {"title":{"english":…,"romaji":…,"native":…}}.
                is JSONObject -> {
                    for (sub in listOf("english", "romaji", "userPreferred", "native", "original")) {
                        realStrOrNull(v.opt(sub) as? String)?.let { return it }
                    }
                }
                else -> Unit
            }
        }
        // Alternate names are real provider-supplied titles too.
        val synonyms = o.optJSONArray("synonyms")
        if (synonyms != null) {
            for (i in 0 until synonyms.length()) {
                realStrOrNull(synonyms.opt(i) as? String)?.let { return it }
            }
        }
        if (depth >= 4) return null
        // Recurse only into known container shapes — never into
        // arbitrary objects, so a cast/genre/season "name" nested
        // in the payload can never be mistaken for the title.
        for (key in listOf(
            "data", "item", "result", "movie", "show", "series",
            "anime", "media", "info", "details", "content", "entry",
            "post", "video", "loadData",
        )) {
            titleFromJsonValue(o.opt(key), depth + 1)?.let { return it }
        }
        return null
    }

    /**
     * (v2.1.34) Poster URL normalisation at the source. Providers
     * hand back relative ("/img/x.jpg", "img/x.jpg") and
     * protocol-relative ("//cdn/x.jpg") poster URLs that the image
     * loader cannot fetch (OkHttp rejects non-absolute URLs) — those
     * cards painted the grey placeholder forever. Resolve against
     * the provider mainUrl; blank/"null" stays absent.
     */
    private fun normalizePosterUrl(url: String?, mainUrl: String?): String? {
        // (v2.1.75) Providers also hand back HTML-escaped
        // (&amp;), quoted and space-bearing poster URLs; OkHttp
        // rejects/404s those as-is and the card stayed grey.
        val u = realStrOrNull(url)?.trim()
            ?.trim('"', '\'')
            ?.replace("&amp;", "&")
            ?.replace(" ", "%20")
            ?: return null
        if (u.startsWith("data:")) return u
        if (u.startsWith("//")) return "https:$u"
        if (u.startsWith("http://") || u.startsWith("https://")) return u
        // (v2.11.2) Real relative resolution (root-relative,
        // path-relative, ../) against the provider mainUrl;
        // non-http(s) schemes are never fetched. No base = null.
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(u)) return null
        val base = realStrOrNull(mainUrl) ?: return null
        if (!base.startsWith("http://") && !base.startsWith("https://")) return null
        return try {
            java.net.URL(java.net.URL(base), u).toString()
        } catch (e: Exception) {
            val trimmed = base.trimEnd('/')
            if (u.startsWith("/")) trimmed + u else "$trimmed/$u"
        }
    }

    /** (v2.1.75) Real poster from a JSON url/data payload (the
     * same LoadData-style string titleFromDataString reads):
     * providers that return a blank posterUrl often carry the
     * poster inside that payload. Provider-supplied fields only
     * — never a guessed CDN path. */
    private fun posterFromDataString(s: String?): String? {
        var t = s?.trim() ?: return null
        if (t.length > 512 * 1024) return null
        if (t.startsWith("%7B", ignoreCase = true) || t.startsWith("%5B", ignoreCase = true)) {
            t = try {
                java.net.URLDecoder.decode(t, "UTF-8").trim()
            } catch (e: Exception) {
                return null
            }
        }
        if (!t.startsWith("{") && !t.startsWith("[")) return null
        return try {
            if (t.startsWith("{")) posterFromJsonObject(JSONObject(t), 0)
            else posterFromJsonValue(JSONArray(t), 0)
        } catch (e: Exception) {
            null
        }
    }

    /** (v2.2.6) Backdrop-only twin of [posterFromDataString]:
     * only backdrop/backgroundPosterUrl keys count, so a card
     * poster is never mislabelled as the wide backdrop. */
    private fun backdropFromDataString(s: String?): String? {
        var t = s?.trim() ?: return null
        if (t.length > 512 * 1024) return null
        if (t.startsWith("%7B", ignoreCase = true) || t.startsWith("%5B", ignoreCase = true)) {
            t = try {
                java.net.URLDecoder.decode(t, "UTF-8").trim()
            } catch (e: Exception) {
                return null
            }
        }
        if (!t.startsWith("{") && !t.startsWith("[")) return null
        return try {
            if (t.startsWith("{")) backdropFromJsonObject(JSONObject(t), 0)
            else backdropFromJsonValue(JSONArray(t), 0)
        } catch (e: Exception) {
            null
        }
    }

    private fun backdropFromJsonValue(v: Any?, depth: Int): String? = when (v) {
        is JSONObject -> backdropFromJsonObject(v, depth)
        is JSONArray -> {
            // (v2.11.4 F22) Arrays count toward the depth cap:
            // nested arrays used to recurse unbounded.
            var found: String? = null
            if (depth < 4) {
            var i = 0
            while (found == null && i < minOf(v.length(), 3)) {
                found = backdropFromJsonValue(v.opt(i), depth + 1)
                i++
            }
            }
            found
        }
        is String -> if (depth < 4) backdropFromDataString(v) else null
        else -> null
    }

    private fun backdropFromJsonObject(o: JSONObject, depth: Int): String? {
        for (key in listOf("backdrop", "backgroundPosterUrl", "backgroundPoster")) {
            val v = realStrOrNull(o.opt(key) as? String)
            if (v != null && (v.startsWith("http") || v.startsWith("/") ||
                    v.startsWith("data:") ||
                    listOf(".jpg", ".jpeg", ".png", ".webp", ".gif")
                        .any { v.lowercase().contains(it) })
            ) return v
        }
        if (depth >= 4) return null
        for (key in listOf(
            "data", "item", "result", "movie", "show", "series",
            "anime", "media", "info", "details", "content", "entry",
            "post", "video", "loadData",
        )) {
            backdropFromJsonValue(o.opt(key), depth + 1)?.let { return it }
        }
        return null
    }

    private fun posterFromJsonValue(v: Any?, depth: Int): String? = when (v) {
        is JSONObject -> posterFromJsonObject(v, depth)
        is JSONArray -> {
            // (v2.11.4 F22) Arrays count toward the depth cap:
            // nested arrays used to recurse unbounded.
            var found: String? = null
            if (depth < 4) {
            var i = 0
            while (found == null && i < minOf(v.length(), 3)) {
                found = posterFromJsonValue(v.opt(i), depth + 1)
                i++
            }
            }
            found
        }
        is String -> if (depth < 4) posterFromDataString(v) else null
        else -> null
    }

    private fun posterFromJsonObject(o: JSONObject, depth: Int): String? {
        for (key in listOf(
            "poster", "posterUrl", "poster_url", "image", "img",
            "thumbnail", "thumb", "cover", "backdrop", "backgroundPosterUrl",
        )) {
            val v = realStrOrNull(o.opt(key) as? String)
            // A poster field must look like an image reference,
            // not a title that wandered into the wrong key.
            if (v != null && (v.startsWith("http") || v.startsWith("/") ||
                    v.startsWith("data:") ||
                    listOf(".jpg", ".jpeg", ".png", ".webp", ".gif")
                        .any { v.lowercase().contains(it) })
            ) return v
        }
        if (depth >= 4) return null
        for (key in listOf(
            "data", "item", "result", "movie", "show", "series",
            "anime", "media", "info", "details", "content", "entry",
            "post", "video", "loadData",
        )) {
            posterFromJsonValue(o.opt(key), depth + 1)?.let { return it }
        }
        return null
    }

    private fun posterHeadersJson(headers: Map<String, String>?): JSONObject {
        val o = JSONObject()
        for ((k, v) in headers ?: emptyMap()) {
            if (k.isNotBlank() && v.isNotBlank()) o.put(k, v)
        }
        return o
    }

    private fun searchItemJson(r: SearchResponse, mainUrl: String? = null): JSONObject {
        val year = when (r) {
            is MovieSearchResponse -> r.year
            is TvSeriesSearchResponse -> r.year
            // (v2.1.34) Anime year was dropped (only Movie/Tv carried).
            is AnimeSearchResponse -> r.year
            else -> null
        }
        val otherName = (r as? AnimeSearchResponse)?.otherName
        // (v2.1.34) Blank/"null" provider name: recover the real
        // title from the url JSON (or the anime otherName) at the
        // source instead of shipping a blank the UI must enrich
        // with a full load() per card. Still blank only when the
        // provider genuinely supplies no title anywhere.
        val title = realStrOrNull(r.name)
            ?: titleFromDataString(r.url, r.apiName)
            ?: realStrOrNull(otherName)
            ?: ""
        return JSONObject()
            .put("id", "${r.apiName}|${r.url}")
            .put("title", title)
            .put("type", r.type?.name ?: JSONObject.NULL)
            .put(
                "poster",
                normalizePosterUrl(
                    r.posterUrl?.takeIf { realStrOrNull(it) != null }
                        ?: posterFromDataString(r.url),
                    mainUrl,
                ) ?: JSONObject.NULL,
            )
            // (v2.1.34) Provider poster headers (Referer etc.) were
            // dropped, so hotlink-protected posters 403'd.
            .put("posterHeaders", posterHeadersJson(r.posterHeaders))
            // (v2.2.6) Wide backdrop when the provider's data
            // payload already carries one, so Details can start
            // the hero at tap time. Absent = null, never guessed.
            .put(
                "backgroundPoster",
                normalizePosterUrl(backdropFromDataString(r.url), mainUrl)
                    ?: JSONObject.NULL,
            )
            .put("year", year ?: JSONObject.NULL)
            .put("rating", r.score?.toDouble(10) ?: JSONObject.NULL)
            .put("url", r.url)
            .put("apiName", r.apiName)
            // (v2.1.34) Real fields previously dropped: search
            // quality label (HD/Cam/FourK/…) and anime otherName.
            .put("quality", r.quality?.name ?: JSONObject.NULL)
            .put("otherName", realStrOrNull(otherName) ?: JSONObject.NULL)
    }

    private fun episodeJson(
        e: Episode,
        dub: String? = null,
        mainUrl: String? = null,
    ): JSONObject = JSONObject()
        .put("data", e.data)
        .put("name", e.name ?: JSONObject.NULL)
        .put("season", e.season ?: JSONObject.NULL)
        .put("episode", e.episode ?: JSONObject.NULL)
        // (v2.11.2) Episode posters resolve relative URLs against
        // the provider mainUrl like every other poster path.
        .put("posterUrl", normalizePosterUrl(e.posterUrl, mainUrl) ?: JSONObject.NULL)
        .put("score", e.score?.toDouble(10) ?: JSONObject.NULL)
        .put("description", e.description ?: JSONObject.NULL)
        .put("date", e.date ?: JSONObject.NULL)
        .put("runTime", e.runTime ?: JSONObject.NULL)
        // (v1.0.16 P12-07) Anime dub status, carried per episode instead
        // of flattened away: "subbed" | "dubbed" | absent (unknown).
        .put("dub", dub ?: JSONObject.NULL)

    private fun detailsJson(resp: LoadResponse, mainUrl: String? = null): JSONObject {
        val episodes = JSONArray()
        val seasonNames = JSONArray()
        var data: Any? = JSONObject.NULL
        when (resp) {
            is MovieLoadResponse -> data = resp.dataUrl
            is LiveStreamLoadResponse -> data = resp.dataUrl
            is TvSeriesLoadResponse -> {
                data = resp.url
                // (v2.11.4 F10) Generous caps: 5000 episodes is
                // far beyond real long series; only a hostile/
                // broken payload ever reaches them.
                for (e in resp.episodes.asSequence().take(5000)) {
                    episodes.put(episodeJson(e, mainUrl = mainUrl))
                }
                // (v1.0.16 P12-01) Season display names, when the provider
                // supplies them (MainAPI TvSeriesLoadResponse.seasonNames).
                for (s in (resp.seasonNames ?: emptyList()).asSequence().take(500)) {
                    seasonNames.put(
                        JSONObject()
                            .put("season", s.season)
                            .put("name", s.name ?: JSONObject.NULL)
                            .put("displaySeason", s.displaySeason ?: JSONObject.NULL),
                    )
                }
            }
            is AnimeLoadResponse -> {
                data = resp.url
                for ((dubStatus, list) in resp.episodes) {
                    val dub = when (dubStatus.name) {
                        "Dubbed" -> "dubbed"
                        "Subbed" -> "subbed"
                        else -> null
                    }
                    for (e in list.asSequence().take(5000 - episodes.length())) {
                        episodes.put(episodeJson(e, dub, mainUrl))
                    }
                }
            }
            else -> data = resp.url
        }
        val recs = JSONArray()
        for (r in (resp.recommendations ?: emptyList()).asSequence().take(100)) {
            recs.put(searchItemJson(r, mainUrl))
        }
        val cast = JSONArray()
        // (v1.0.16 P12-06) Cast photos + roles were dropped by the old
        // names-only bridge; carry them (null image = initials placeholder
        // in the UI, never a broken image or an invented face).
        for (a in (resp.actors ?: emptyList()).asSequence().take(200)) {
            cast.put(
                JSONObject()
                    .put("name", a.actor.name)
                    // (v2.11.2) Cast photos resolve relative URLs too.
                    .put(
                        "image",
                        normalizePosterUrl(a.actor.image, mainUrl) ?: JSONObject.NULL,
                    )
                    .put("role", a.roleString ?: a.role?.name ?: JSONObject.NULL),
            )
        }
        // (v2.1.34) Blank/"null" LoadResponse name: recover the
        // real title from the url / dataUrl JSON, then the anime
        // engName/japName/synonyms — the same source fix as
        // searchItemJson, so a details/enrichment reply is not
        // blank-titled when the provider did supply a title.
        val anime = resp as? AnimeLoadResponse
        val title = realStrOrNull(resp.name)
            ?: titleFromDataString(resp.url, resp.apiName)
            ?: titleFromDataString(data as? String, resp.apiName)
            ?: realStrOrNull(anime?.engName)
            ?: realStrOrNull(anime?.japName)
            ?: anime?.synonyms?.firstNotNullOfOrNull { realStrOrNull(it) }
            ?: ""
        val showStatus = when (resp) {
            is TvSeriesLoadResponse -> resp.showStatus
            is AnimeLoadResponse -> resp.showStatus
            else -> null
        }
        val nextAiring = (resp as? EpisodeResponse)?.nextAiring
        val synonyms = JSONArray()
        for (s in (anime?.synonyms ?: emptyList()).asSequence().take(200)) {
            realStrOrNull(s)?.let { synonyms.put(it) }
        }
        return JSONObject()
            .put("title", title)
            .put("type", resp.type.name)
            .put(
                "poster",
                normalizePosterUrl(
                    resp.posterUrl?.takeIf { realStrOrNull(it) != null }
                        ?: posterFromDataString(resp.url)
                        ?: posterFromDataString(data as? String),
                    mainUrl,
                ) ?: JSONObject.NULL,
            )
            .put("posterHeaders", posterHeadersJson(resp.posterHeaders))
            .put("year", resp.year ?: JSONObject.NULL)
            .put("rating", resp.score?.toDouble(10) ?: JSONObject.NULL)
            .put("plot", resp.plot ?: JSONObject.NULL)
            .put("duration", resp.duration ?: JSONObject.NULL)
            .put("tags", JSONArray((resp.tags ?: emptyList<String>()).take(200)))
            .put("cast", cast)
            .put("episodes", episodes)
            .put("seasonNames", seasonNames)
            .put("recommendations", recs)
            .put("trailer", resp.trailers.firstOrNull()?.extractorUrl ?: JSONObject.NULL)
            .put("data", data ?: JSONObject.NULL)
            .put("apiName", resp.apiName)
            // (v2.1.34) Real LoadResponse fields previously dropped
            // by the bridge. Blank/"null" strings read as absent.
            .put("backgroundPosterUrl", normalizePosterUrl(resp.backgroundPosterUrl, mainUrl) ?: JSONObject.NULL)
            .put("logoUrl", normalizePosterUrl(resp.logoUrl, mainUrl) ?: JSONObject.NULL)
            .put("contentRating", realStrOrNull(resp.contentRating) ?: JSONObject.NULL)
            .put("comingSoon", resp.comingSoon)
            .put("showStatus", showStatus?.name ?: JSONObject.NULL)
            .put(
                "nextAiring",
                if (nextAiring == null) {
                    JSONObject.NULL
                } else {
                    JSONObject()
                        .put("episode", nextAiring.episode)
                        .put("season", nextAiring.season ?: JSONObject.NULL)
                        .put("unixTime", nextAiring.unixTime)
                },
            )
            .put("synonyms", synonyms)
            // (v2.5.4, step 2) Real sync ids for skip stamps.
            .put("malId", runCatching { resp.getMalId() }.getOrNull()?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("imdbId", runCatching { resp.getImdbId() }.getOrNull()?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("tmdbId", runCatching { resp.getTMDbId() }.getOrNull()?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("engName", realStrOrNull(anime?.engName) ?: JSONObject.NULL)
            .put("japName", realStrOrNull(anime?.japName) ?: JSONObject.NULL)
    }

    /** The loadLinks input for a LoadResponse (movie / episode / live). */
    private fun loadDataOf(resp: LoadResponse): String? = when (resp) {
        is MovieLoadResponse -> resp.dataUrl
        is LiveStreamLoadResponse -> resp.dataUrl
        is TvSeriesLoadResponse -> resp.episodes.firstOrNull()?.data
        is AnimeLoadResponse -> resp.episodes.values.firstOrNull()?.firstOrNull()?.data
        else -> resp.url
    }

    /** (v0.2.11) C-5: up to the first 3 episodes' data for the test. */
    private fun loadDataCandidates(resp: LoadResponse): List<String> = when (resp) {
        is MovieLoadResponse -> listOfNotNull(resp.dataUrl)
        is LiveStreamLoadResponse -> listOfNotNull(resp.dataUrl)
        is TvSeriesLoadResponse -> resp.episodes.take(3).mapNotNull { it.data }
        is AnimeLoadResponse -> resp.episodes.values.take(3).mapNotNull { it.firstOrNull()?.data }
        else -> listOfNotNull(resp.url)
    }

    // ---- lookup helpers ----

    /**
     * (v0.2.1-4) Repo lookup accepts every id form the UI can hold:
     * the URL-hash id ("repo-" + first 16 hex of SHA-256(url)), a catalogue
     * id (e.g. "netmirror"), a bare 16-hex suffix, or the raw URL itself.
     * Native keys are ONLY URL hashes — the catalogue map exists solely so
     * a catalogue id resolves to its URL (and so responses can carry the
     * catalogue id alongside the hash id).
     */
    private fun findRepo(repoId: String): RepositoryData? {
        if (repoId.isBlank()) return null
        val repos = RepositoryManager.getRepositories()
        // (repo fix §4) Canonical-URL match first: a caller holding
        // any spelling of a stored URL (trailing slash, scheme/host
        // case, shortcode-resolved form, raw-vs-jsDelivr) finds the
        // stored repo instead of missing it and minting a second
        // identity for it.
        val canonical = RepositoryManager.canonicalRepoUrl(repoId)
        repos.firstOrNull { RepositoryManager.canonicalRepoUrl(it.url) == canonical }?.let { return it }
        repos.firstOrNull { it.url == repoId }?.let { return it }
        repos.firstOrNull { repoId(it.url) == repoId }?.let { return it }
        CATALOGUE_URL_BY_ID[repoId]?.let { url ->
            repos.firstOrNull { it.url == url }?.let { return it }
        }
        val hex = repoId.removePrefix("repo-")
        if (hex.length == 16 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            repos.firstOrNull { repoId(it.url) == "repo-${hex.lowercase()}" }?.let { return it }
        }
        return null
    }

    /** (repo fix §4) The canonical id for any id form the UI can
     * hold (hash, bare hex, raw URL, catalogue id): the hash of the
     * STORED (canonical) URL, i.e. the id repos() emits. Unknown ids
     * pass through unchanged so the caller's error path still runs.
     * repoId() itself is untouched — the hash is fine, its
     * uncanonical input was the bug. */
    private fun canonicalRepoId(input: String): String =
        findRepo(input)?.let { repoId(it.url) } ?: input

    private fun catalogueIdOf(url: String): String? = CATALOGUE_ID_BY_URL[url]

    private suspend fun findWrapper(repo: RepositoryData, providerName: String): PluginWrapper? {
        // (repo fix §4) A manifest fetch must never veto a toggle:
        // when the fetch fails, fall back to the last-good cached
        // plugin list (kept past the 15-min TTL) so an installed repo
        // still resolves offline. A genuinely empty list (repo with
        // no plugins) is NOT null and never falls back — stale rows
        // must not resurrect removed providers.
        // (audit P0 #1 remainder / W7-3) The fetch leg is bounded at
        // 30 s here, inside findWrapper, so EVERY caller is bounded:
        // providerTest's bare call was the missing leg (fix-repo3
        // bounded the dispatch at 180 s and the manifest fetch at
        // 30 s, but a stalled getRepoPlugins could still eat the
        // whole 180 s). A timeout returns null exactly like the
        // catch path below, so it falls back to lastGoodWrappers.
        // providerSetOn's own 30 s wrap and the load job's call are
        // unchanged in behaviour — the inner bound is the same value.
        val wrappers = try {
            withTimeoutOrNull(30_000) { RepositoryManager.getRepoPlugins(repo) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: RepositoryManager.lastGoodWrappers(repo.url) ?: return null
        // (v0.2.1-2) Match by SitePlugin name first, then by MainAPI name
        // (repo-scoped, via the resolve fallback chain): a row for one of
        // NetMirror's four MainAPIs must find the Netmirror wrapper.
        wrappers.firstOrNull { it.plugin.name == providerName }?.let { return it }
        // (v2.1.23 Fix 20) Name-tolerant: a differently-cased/spaced/
        // punctuated name ("hdhub4u" vs manifest "HDhub4u") must find
        // the NOT-LOADED wrapper too — resolveApi below only covers
        // LOADED plugins, so without this the toggle fails with
        // provider_not_found.
        val want = normaliseName(providerName)
        // (v2.1.29 E-39) Refuse ambiguous normalised matches.
        val byName = wrappers.filter { normaliseName(it.plugin.name) == want }
        if (byName.size == 1) return byName[0]
        if (byName.size > 1) return null
        val byInternal = wrappers.filter { normaliseName(it.plugin.internalName) == want }
        if (byInternal.size == 1) return byInternal[0]
        if (byInternal.size > 1) return null
        // (v2.1.28 Fix 1) API name of an unloaded multi-API plugin:
        // neither plugin name nor internalName matches it, and
        // resolveApi only sees loaded plugins — the snapshot /
        // remembered names map it back to its plugin wrapper, so a
        // never-downloaded ON provider can still download on feed.
        val snapshotInternal = snapshotRowFor(repo, providerName)
            ?.str("internalName", "")?.takeIf { it.isNotBlank() }
        if (snapshotInternal != null) {
            wrappers.firstOrNull { it.plugin.internalName == snapshotInternal }?.let { return it }
        }
        val rid = repoId(repo.url)
        val byApi = wrappers.filter { w ->
            store.providerApiNames(rid, w.plugin.internalName)
                .any { normaliseName(it) == want }
        }
        if (byApi.size == 1) return byApi[0]
        if (byApi.size > 1) return null
        val api = resolveApi(providerName, null, repoId(repo.url)) ?: return null
        val filePath = api.sourcePlugin ?: return null
        return wrappers.firstOrNull { w ->
            storedPluginData(repo, w.plugin.internalName)?.filePath == filePath
        }
    }

    private fun storedPluginData(repo: RepositoryData, internalName: String): PluginData? {
        val folder = PluginManager.getPluginSanitizedFileName(repo.url)
        return PluginManager.getPluginsOnline().firstOrNull {
            it.internalName == internalName && it.filePath.contains("/$folder/")
        }
    }

    /**
     * (v0.2.1-1) Resolve a provider's MainAPI. The old code matched ONLY
     * SitePlugin.name against MainAPI.name, so a plugin whose name differs
     * from its APIs (NetMirror: one SitePlugin "Netmirror" registering four
     * MainAPIs — Netflix, Disney Plus, Hotstar, Prime Video) could never
     * resolve. Fallback chain, in order — repo-scoped (to this repo's
     * loaded APIs) whenever repoId is known, global otherwise:
     * (a) exact MainAPI.name; (b) exact internalName (via the stored
     * .cs3 for that internalName); (c) internalName minus a trailing
     * "Provider" suffix, case-insensitive (as upstream loadSinglePlugin
     * does); (d) normalised comparison (lowercase, strip spaces / + / - / .).
     * The 2-arg overload keeps the existing call sites working.
     */
    private fun resolveApi(providerName: String, internalName: String?): MainAPI? =
        resolveApi(providerName, internalName, null)

    private fun resolveApi(providerName: String, internalName: String?, repoId: String?): MainAPI? {
        // Repo-scoped pool when the repo is known; global pool otherwise.
        // A known repo with nothing loaded resolves to nothing — falling
        // back to another repo's same-named provider would be wrong.
        // (repo-declared suppression) Suppressed inners never
        // resolve, repo-scoped or global.
        val pool: List<MainAPI> = if (repoId != null) apisForRepo(repoId)
            else APIHolder.allProviders.filter {
                !store.isSuppressedApiName(it.name)
            }
        if (repoId != null && store.isSuppressedApi(repoId, providerName)) {
            return null
        }
        // (a) exact MainAPI.name.
        pool.firstOrNull { it.name == providerName }?.let { return it }
        if (!internalName.isNullOrBlank()) {
            // (b) exact internalName -> stored .cs3 -> its MainAPIs.
            apiForInternalName(internalName, pool)?.let { return it }
            // (c) internalName minus a trailing "Provider" suffix.
            val stripped = stripProviderSuffix(internalName)
            if (!stripped.equals(internalName, ignoreCase = true)) {
                pool.firstOrNull { it.name.equals(stripped, ignoreCase = true) }?.let { return it }
            }
            // (d) normalised comparison against the internalName.
            val byInternal = pool.filter { normaliseName(it.name) == normaliseName(internalName) }
            if (byInternal.size == 1) return byInternal[0]
            if (byInternal.size > 1) return null
        }
        // (d) normalised comparison against the provider name.
        // (v2.1.29 E-39) Ambiguous = refuse, never first-wins.
        val byName = pool.filter { normaliseName(it.name) == normaliseName(providerName) }
        if (byName.size == 1) return byName[0]
        if (byName.size > 1) return null
        // Legacy fallback: upstream's own name map (global only).
        if (repoId == null && !store.isSuppressedApiName(providerName)) {
            return APIHolder.getApiFromNameNull(providerName)
        }
        return null
    }

    private fun normaliseName(s: String): String =
        s.lowercase().replace(Regex("[\\s+\\-.]"), "")

    /** (v2.1.46) Family stem for duplicate-provider collapse:
     * normalised name minus trailing region/plugin suffixes, so
     * MovieBox, MovieBoxIN and MovieBoxProviderIN share one stem.
     * Only ever used to merge rows when BOTH variants are ON in
     * the same repo — a lone provider is never renamed or hidden. */
    private fun duplicateProviderStem(name: String): String {
        var stem = normaliseName(name)
        var changed = true
        while (changed) {
            changed = false
            for (suffix in listOf("provider", "india", "in")) {
                if (stem.length > suffix.length + 2 && stem.endsWith(suffix)) {
                    stem = stem.dropLast(suffix.length)
                    changed = true
                }
            }
        }
        return stem
    }

    /**
     * (v2.1.25 Fix 6b / Fix 7) Load one ON provider's stored .cs3 when
     * resolveApi cannot see it yet, so a global search (or a Home
     * feed) that arrives before the boot plugin load finished — or
     * after one plugin failed at boot — still reaches that provider
     * instead of reporting it unresolved / not-found. Disk first, no
     * download, no network unless step (3) needs it:
     * (1) the toggle's own matcher (internalName, or a loaded API
     *     name) finds the stored .cs3;
     * (2) a multi-API plugin, not loaded: the API name is not its
     *     internalName ("Netflix" vs "Netmirror"), so (1) cannot find
     *     it — the last-known API names remembered while it was loaded
     *     (providerApiNames, disk) map the API name back to its
     *     internalName;
     * (3) never loaded (no remembered names): resolve via the
     *     manifest (bounded 30 s inside findWrapper, last-good
     *     fallback) and load the stored .cs3 it names.
     * The v2.1.23 Fix-20 name-tolerant matching is untouched — this
     * only loads what those matchers find. Bounded at 30 s per
     * provider (load() itself is bounded the same inside loadPlugin);
     * false means "nothing stored to load" or "the load failed" — the
     * caller reports unresolved / not-found, never hangs. Cancellation
     * propagates: a withTimeout kill of the enclosing search/feed must
     * stay a timeout, not a silent unresolved. Callers re-resolve
     * after a true return.
     */
    // (v2.1.29 E-26) In-flight ensure downloads, joined not duplicated.
    // (v2.6.2) Triple, not Boolean: the download/load failure
    // code+detail must reach the log instead of collapsing to
    // provider_not_found.
    private val ensureDownloads =
        ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Triple<Boolean, String?, String?>>>()

    // (v2.6.5 perf) Ensure-load failure negative cache: a provider
    // whose .cs3 will not load/download used to re-run the whole
    // ensure path (stored load up to 30 s + manifest + download wait
    // up to 50 s) on EVERY feed/search/details resolve. A failure is
    // now remembered for 60 s and resolves fail fast with the same
    // provider_not_found; a toggle (providerSetOn) or a successful
    // repo manifest refresh clears it at once, and if the plugin
    // loads meanwhile resolveApi finds it before ensure is reached,
    // so a heal is never masked. Keyed by canonicalProviderKey.
    private val ensureFailures = ConcurrentHashMap<String, Long>()

    private fun clearEnsureFailuresForRepo(canonicalId: String) {
        val prefix = "$canonicalId|"
        ensureFailures.keys.filter { it.startsWith(prefix) }
            .forEach { ensureFailures.remove(it) }
    }

    private suspend fun ensureProviderPluginLoaded(repoId: String?, providerName: String): Boolean {
        if (repoId.isNullOrBlank()) return false
        val key = canonicalProviderKey(repoId, providerName)
        ensureFailures[key]?.let { failedAt ->
            if (SystemClock.elapsedRealtime() - failedAt < 60_000L) return false
            ensureFailures.remove(key, failedAt)
        }
        val lock = providerEnsureLocks.getOrPut(key) { Mutex() }
        val loaded = lock.withLock {
            // Recheck inside the lock: queued callers must not
            // each re-run a full ensure after the first one
            // succeeded or failed (negative cache was only
            // checked before queueing).
            val failedAt = ensureFailures[key]
            when {
                failedAt != null &&
                    SystemClock.elapsedRealtime() - failedAt < 60_000L -> false
                resolveApi(providerName, null, repoId) != null -> true
                else -> ensureProviderPluginLoadedLocked(repoId, providerName)
            }
        }
        if (loaded) {
            ensureFailures.remove(key)
        } else if (findRepo(repoId) != null) {
            // Repo-not-found is not cached: adding the repo must heal
            // immediately, not after 60 s.
            if (ensureFailures.size > 256) ensureFailures.clear()
            ensureFailures[key] = SystemClock.elapsedRealtime()
        }
        return loaded
    }

    private suspend fun ensureProviderPluginLoadedLocked(repoId: String?, providerName: String): Boolean {
        if (repoId.isNullOrBlank()) return false
        val repo = findRepo(repoId) ?: return false
        val local = localPluginData(repo, providerName)
        if (local != null) {
            if (local.second.isNotEmpty()) return true
            // (v2.6.2) Zero-API where APIs are expected is not
            // loaded: loadStoredPlugin fires the deferred-
            // registration event / unload+reloads once, and
            // returns false if still zero so the download
            // repair below runs.
            val expectApis = providerExpectedApis(
                repo, providerName, local.first.internalName,
            )
            if (loadStoredPlugin(local.first, expectApis)) {
                return APIHolder.allProviders.any {
                    it.sourcePlugin == local.first.filePath
                } || !expectApis
            }
            // Stored .cs3 would not load (or loaded zero-API):
            // fall through to the manifest download repair
            // below instead of failing every feed until a
            // re-toggle.
        } else {
            storedPluginDataForApiName(repo, providerName)?.let {
                // Remembered API names prove APIs are expected.
                if (loadStoredPlugin(it, expectApis = true)) return true
            }
        }
        val wrapper = try {
            findWrapper(repo, providerName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (wrapper != null) {
            val data = storedPluginData(repo, wrapper.plugin.internalName)
            val wrapperExpectApis = providerExpectedApis(
                repo, providerName, wrapper.plugin.internalName, wrapper.plugin,
            )
            if (data != null && loadStoredPlugin(data, wrapperExpectApis)) {
                return apisForPlugin(repo, wrapper.plugin).isNotEmpty() ||
                    !wrapperExpectApis
            }
            // (v2.1.28 Fix 1) ON means loadable: a provider whose
            // .cs3 was never downloaded (or would not load from
            // disk) used to fail every feed with provider_not_found
            // until the user re-toggled it. Download + load it now,
            // in bridgeScope so a feed timeout does not kill the
            // download halfway — the next tap then finds it loaded.
            // Bounded wait; the caller re-resolves after a true.
            if (wrapper.plugin.status == PROVIDER_STATUS_DOWN) return false
            val plugin = wrapper.plugin
            // (v2.1.29 E-26) Single-flight: join an in-flight download
            // for this plugin instead of starting a second .cs3 fetch.
            val dlKey = canonicalProviderKey(repoId, providerName)
            val job = ensureDownloads.computeIfAbsent(dlKey) {
                bridgeScope.async {
                    try {
                        PluginManager.downloadPluginDetailed(
                            activity, plugin.url, plugin.fileHash, plugin.internalName,
                            repo.url, true, plugin.fileSize,
                        )
                    } catch (t: Throwable) {
                        Triple(false, "download_failed", t.javaClass.simpleName)
                    } finally {
                        ensureDownloads.remove(dlKey)
                    }
                }
            }
            val downloadResult = try {
                withTimeoutOrNull(50_000) { job.await() }
            } catch (e: CancellationException) {
                throw e
            }
            val downloaded = downloadResult?.first == true
            if (!downloaded) {
                EngineLogger.log(
                    "bridge",
                    "ensure download failed provider=$providerName " +
                        "code=${downloadResult?.second ?: "timeout"} " +
                        "detail=${downloadResult?.third} " +
                        providerNotFoundDiag(repoId, providerName),
                )
            }
            if (downloaded) {
                val apis = apisForPlugin(repo, plugin)
                if (apis.isNotEmpty()) {
                    store.rememberProviderApiNames(repoId(repo.url), plugin.internalName, apis.map { it.name })
                    return true
                }
                // (v2.6.2) Download+load "succeeded" with zero
                // APIs where APIs are expected: not done. The
                // caller reports provider_not_found with the
                // enriched diag instead of resolving nothing
                // behind a success.
                if (!wrapperExpectApis) return true // plugin-only
                EngineLogger.log(
                    "bridge",
                    "ensure download zero-API provider=$providerName " +
                        "expectedApis=$wrapperExpectApis " +
                        providerNotFoundDiag(repoId, providerName),
                )
                return false
            }
            return resolveApi(providerName, plugin.internalName, repoId) != null
        }
        return false
    }

    /** Bounded disk load of one stored .cs3 (see ensureProviderPluginLoaded).
     * (v2.6.2) [expectApis] threads the zero-API repair: a
     * loaded/stored plugin that registers no API where APIs are
     * expected returns false here so the caller repairs via
     * download instead of treating zero-API as done. */
    private suspend fun loadStoredPlugin(
        data: PluginData,
        expectApis: Boolean = false,
    ): Boolean {
        return try {
            withTimeoutOrNull(30_000) {
                PluginManager.loadStoredPluginIfNeeded(activity, data, expectApis)
            } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * (v2.1.27 Fix 1 / Fix 4) Resolve a provider's MainAPI with the
     * on-demand stored-.cs3 load, in ONE place. homeFeed /
     * homeFeedSection / homeFeedSections / single search / fan-out
     * searchOne all shared the same 3-line pattern, and the
     * single-search leg had no rescue at all. Steps, in order:
     * (1) resolveApi as today (exact / internalName / normalised);
     * (2) on-demand load via ensureProviderPluginLoaded, then
     *     re-resolve — the v2.1.25 Fix 6b / Fix 7 rescue. It was DEAD
     *     for Home: Home never sent repoId, so
     *     ensureProviderPluginLoaded(null, …) returned false on its
     *     first line, and every provider whose plugin was not loaded
     *     at tap time (boot load failure, missed download, feed
     *     arriving before the boot load finished) failed Home with
     *     provider_not_found while the same provider could heal in
     *     global search. Home now sends repoId (HomeViewModel /
     *     BrowseViewModel fetchFeed);
     * (3) plugin-name fallback: a tab/row stored under a PLUGIN name
     *     (collapsed row, e.g. a multi-API plugin such as CNC Verse)
     *     matches no MainAPI name, so (1)+(2) still fail even though
     *     the plugin IS loaded. localPluginData finds the stored .cs3
     *     and its loaded APIs: exactly one API is unambiguous — return
     *     it. More than one is ambiguous (never guess which service
     *     the tab meant): expand the plugin-name ON row into its
     *     per-API rows (the same expandLoadedApis the toggle uses, so
     *     the next provider refresh shows real per-API tabs) and
     *     return null — the current call still reports
     *     provider_not_found / unresolved, honestly, instead of a
     *     wrong provider's feed.
     * Null means "no API could be resolved for this name"; callers
     * keep reporting provider_not_found / unresolved as today.
     */
    private suspend fun resolveApiWithLoad(repoId: String?, providerName: String): MainAPI? {
        resolveApi(providerName, null, repoId)?.let { return it }
        if (ensureProviderPluginLoaded(repoId, providerName)) {
            resolveApi(providerName, null, repoId)?.let { return it }
        }
        // (3) Plugin-name fallback over the stored plugin's loaded APIs.
        // Repo-scoped when the repo is known; every repo when it is not
        // (old global callers) — localPluginData is folder-scoped per
        // repo, so the scan stays exact.
        val repos = if (repoId.isNullOrBlank()) RepositoryManager.getRepositories().toList()
            else listOfNotNull(findRepo(repoId))
        for (repo in repos) {
            val apis = localPluginData(repo, providerName)?.second ?: continue
            if (apis.size == 1) return apis[0]
            if (apis.size > 1) {
                // Multi-API plugin under its plugin name: expand the ON
                // row (needs the SitePlugin; bounded manifest fetch
                // inside findWrapper, last-good fallback) and fail this
                // call honestly — the next provider refresh shows
                // per-API tabs.
                val rid = repoId(repo.url)
                try {
                    findWrapper(repo, providerName)?.let { expandLoadedApis(repo, rid, providerName, it.plugin) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                }
                EngineLogger.log("bridge", "resolveApiWithLoad $providerName is a multi-API plugin name — expanded rows, current call unresolved")
                return null
            }
            // Stored but nothing loaded (the ensure step already tried
            // and failed): another repo may still hold a loaded copy.
        }
        return null
    }

    /** Stored .cs3 for one repo whose remembered MainAPI names include
     * [providerName] (normalised match, Fix-20 rule). The manifest /
     * last-good wrappers carry no per-API names, so this persisted map
     * is the only disk source for the API-name → internalName mapping
     * of an unloaded multi-API plugin. */
    private fun storedPluginDataForApiName(repo: RepositoryData, providerName: String): PluginData? {
        val rid = repoId(repo.url)
        val folder = PluginManager.getPluginSanitizedFileName(repo.url)
        val want = normaliseName(providerName)
        val matches = PluginManager.getPluginsOnline()
            .filter { it.filePath.contains("/$folder/") }
            .filter { data ->
                store.providerApiNames(rid, data.internalName).any { normaliseName(it) == want }
            }
        return if (matches.size == 1) matches[0] else null
    }

    private fun stripProviderSuffix(s: String): String =
        if (s.endsWith("provider", ignoreCase = true)) s.dropLast("provider".length) else s

    /** Loaded MainAPIs of one repo (by .cs3 path inside the repo folder). */
    private fun apisForRepo(repoId: String): List<MainAPI> {
        val repo = findRepo(repoId) ?: return emptyList()
        val folder = PluginManager.getPluginSanitizedFileName(repo.url)
        return APIHolder.allProviders
            .filter { it.sourcePlugin?.contains("/$folder/") == true }
            .filter { !store.isSuppressedApi(repoId, it.name) }
    }

    /** The MainAPI registered by the stored .cs3 for an internalName. */
    private fun apiForInternalName(internalName: String, pool: List<MainAPI>): MainAPI? {
        val datas = PluginManager.getPluginsOnline().filter { it.internalName == internalName }
        for (d in datas) {
            pool.firstOrNull { it.sourcePlugin == d.filePath }?.let { return it }
        }
        return null
    }

    /** The loaded Plugin instance for an api, if its .cs3 is loaded. */
    private fun loadedPluginFor(api: MainAPI): Plugin? {
        // registerMainAPI sets api.sourcePlugin to the plugin's .cs3 path,
        // which is exactly the key of PluginManager.plugins.
        val path = api.sourcePlugin ?: return null
        return PluginManager.plugins[path] as? Plugin
    }

    /** (v2.1.68) Provider keys in manifest (repo JSON) order:
     * repos in stored order, snapshot rows in plugins.json order
     * with inner APIs grouped. The default order everywhere. */
    private fun manifestKeyOrder(): List<String> {
        val out = mutableListOf<String>()
        val hidden = store.hiddenRepoIds()
        for (repo in RepositoryManager.getRepositories()) {
            val rid = repoId(repo.url)
            if (rid in hidden) continue
            for (row in snapshotRowsFor(repo)) {
                val name = row.str("name", "")
                if (name.isNotBlank()) out.add("$rid|$name")
            }
        }
        return out.distinct()
    }

    /** ON provider display names: stored providerOrder first, then manifest order. */
    // (v2.1.12) The stored order holds provider KEYS ("repoId|apiName")
    // — the JS writes keys, not bare names. Match a stored entry by key
    // first (its name part); a bare name still matches (legacy entries
    // written before keys existed). (v2.1.68) Unordered providers
    // follow in manifest order; A–Z only for names no snapshot knows.
    private fun onProviderNamesOrdered(): List<String> {
        val on = store.providerOnNames()
        val order = store.getSettingStringList("providerOrder", emptyList())
        val orderedNames = order.map { it.substringAfter('|', it) }
        val manifestNames = manifestKeyOrder().map { it.substringAfter('|', it) }
        val ordered = orderedNames.filter { it in on }.distinct() +
            manifestNames.filter { it in on && it !in orderedNames }.distinct() +
            (on - orderedNames.toSet() - manifestNames.toSet()).sorted()
        return ordered
    }

    /** (v0.2.11) C-10: ON providers as (repoId, name) pairs, same order. */
    private fun onProviderPairsOrdered(): List<Pair<String, String>> {
        val pairs = store.providerOnPairs()
        val order = store.getSettingStringList("providerOrder", emptyList())
        // (v2.1.12) Match each stored entry by full key first
        // ("repoId|apiName"), falling back to a bare-name match for
        // legacy entries. (v2.1.68) Unordered pairs follow in
        // manifest order; A–Z only when no snapshot knows them.
        val keyOf: (Pair<String, String>) -> String = { it.first + "|" + it.second }
        val ordered = order.mapNotNull { e ->
            pairs.firstOrNull { keyOf(it) == e } ?: pairs.firstOrNull { it.second == e }
        }.distinct()
        val manifestIndex = manifestKeyOrder().withIndex().associate { (i, k) -> k to i }
        val rest = (pairs - ordered.toSet()).sortedWith(
            compareBy<Pair<String, String>> { manifestIndex[keyOf(it)] ?: Int.MAX_VALUE }
                .thenBy { it.second.lowercase() },
        )
        // (v2.1.46 duplicate providers) Same family collapse as
        // Home tabs: searching both MovieBox and MovieBoxIN ran
        // the same catalogue twice and doubled every result.
        // Region (IN) variant wins; ON rows are untouched.
        val seenStems = mutableSetOf<String>()
        val winners = mutableSetOf<Pair<String, String>>()
        for ((rid, name) in ordered + rest) {
            val stemKey = rid + "|" + duplicateProviderStem(name)
            if (!seenStems.add(stemKey)) continue
            val family = (ordered + rest).filter {
                it.first == rid && duplicateProviderStem(it.second) == duplicateProviderStem(name)
            }
            winners += family.firstOrNull {
                val n = normaliseName(it.second)
                n.endsWith("in") && n.length > duplicateProviderStem(it.second).length
            } ?: family.first()
        }
        return (ordered + rest).filter { it in winners }
    }

    companion object {
        // (plugin-auto round) Auto plugin-update cadence: check
        // at most every 6 h on open/resume/periodic; a retryable
        // failure (offline, dead repo, deferred) retries ~30 min.
        private const val PLUGIN_AUTO_THROTTLE_MS = 6 * 60 * 60_000L
        private const val PLUGIN_AUTO_RETRY_MS = 30 * 60_000L
        /** Download/load failure codes that prove THIS hash is
         * bad (stamp it, no auto loop) vs transport failures. */
        private val PLUGIN_LOAD_FAILURE_CODES = setOf(
            "hash_mismatch", "load_failed", "load_class_missing",
            "load_no_manifest", "dex_writable", "load_no_api",
            "download_empty", "download_incomplete",
        )
        /** (cache audit) Legacy cacheDir/posters sweep: once/process. */
        private val legacyPosterCacheSwept = AtomicBoolean(false)

        /** (v2.2.0) CNC Verse inner providers (plugin-own bypass). */
        private val MIRROR_PROVIDER_NAMES = setOf(
            "Netflix", "Prime Video", "Hotstar", "Disney",
            "Marvel", "Star Wars", "Pixar",
        )

        fun repoId(url: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }
            return "repo-" + hex.take(16)
        }

        /**
         * (v0.2.11) Target 15 — NO repos by default: the baked catalogue
         * is REMOVED (it superseded the 2026-11-25 "take ALL repos"
         * approach and the v0.2.1/v0.2.10 catalogue work). A fresh
         * install has zero repos; repos exist only after the user adds
         * one manually by shortcode/URL (repoAdd -> parseRepoUrl).
         * findRepo() still resolves installed repos by URL and by hash
         * id; catalogueIdOf() now always returns null.
         */
        private val CATALOGUE_REPOS: List<Pair<String, String>> = listOf()
        private val CATALOGUE_URL_BY_ID: Map<String, String> = CATALOGUE_REPOS.toMap()
        private val CATALOGUE_ID_BY_URL: Map<String, String> =
            CATALOGUE_REPOS.associate { (id, url) -> url to id }
    }

    private fun ok(data: JSONObject): JSONObject =
        JSONObject().put("ok", true).put("data", data)

    private fun err(code: String, message: String, detail: String? = null): JSONObject {
        // (v1.0.2) Optional raw detail (e.g. the exception behind a
        // load_failed) so the UI can name it verbatim — the toggle toast
        // appends e.detail, exactly like the Test row already does.
        val obj = JSONObject().put("ok", false).put("code", code).put("message", message)
        if (detail != null) obj.put("detail", detail)
        return obj
    }
}
