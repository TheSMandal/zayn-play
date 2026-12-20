@file:OptIn(InternalAPI::class)
package com.lagradost.cloudstream3.plugins
import app.netlify.zaynplay.engine.ZaynLogRedactor

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.annotation.WorkerThread
import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.APIHolder.removePluginMapping
import com.lagradost.cloudstream3.AllLanguagesName
import com.lagradost.cloudstream3.AutoDownloadMode
import app.netlify.zaynplay.engine.EngineApp.getKey
import app.netlify.zaynplay.engine.EngineApp.removeKey
import app.netlify.zaynplay.engine.EngineApp.setKey
import app.netlify.zaynplay.engine.EngineLogger
import com.lagradost.cloudstream3.InternalAPI
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.PopupGuard
import com.lagradost.cloudstream3.MainAPI.Companion.settingsForProvider
import app.netlify.zaynplay.engine.EngineEvents.afterPluginsLoadedEvent
import app.netlify.zaynplay.engine.EngineEvents.lastError
import com.lagradost.cloudstream3.PROVIDER_STATUS_DOWN
import com.lagradost.cloudstream3.PROVIDER_STATUS_OK
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.actions.VideoClickAction
import com.lagradost.cloudstream3.actions.VideoClickActionHolder
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.mvvm.debugPrint
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.mvvm.safe
import com.lagradost.cloudstream3.plugins.RepositoryManager.ONLINE_PLUGINS_FOLDER
import com.lagradost.cloudstream3.plugins.RepositoryManager.PREBUILT_REPOSITORIES
import com.lagradost.cloudstream3.plugins.RepositoryManager.downloadPluginToFile
import com.lagradost.cloudstream3.plugins.RepositoryManager.getRepoPlugins
import com.lagradost.cloudstream3.plugins.RepositoryManager.sha256
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.Coroutines.main
import com.lagradost.cloudstream3.utils.ExtractorApi
import app.netlify.zaynplay.engine.sanitizeFilename
import com.lagradost.cloudstream3.utils.extractorApis
import com.lagradost.cloudstream3.utils.txt
import dalvik.system.InMemoryDexClassLoader
import dalvik.system.PathClassLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.nio.ByteBuffer
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.util.Collections
import java.util.WeakHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import java.util.zip.ZipException
import java.util.zip.ZipFile

// Different keys for local and not since local can be removed at any time without app knowing, hence the local are getting rebuilt on every app start
const val PLUGINS_KEY = "PLUGINS_KEY"
const val PLUGINS_KEY_LOCAL = "PLUGINS_KEY_LOCAL"

// Data class for internal storage
@Serializable
data class PluginData(
    @JsonProperty("internalName") @SerialName("internalName") val internalName: String,
    @JsonProperty("url") @SerialName("url") val url: String?,
    @JsonProperty("isOnline") @SerialName("isOnline") val isOnline: Boolean,
    @JsonProperty("filePath") @SerialName("filePath") val filePath: String,
    @JsonProperty("version") @SerialName("version") val version: Int,
) {
    @WorkerThread
    fun toSitePlugin(): SitePlugin {
        return SitePlugin(
            this.filePath,
            PROVIDER_STATUS_OK,
            maxOf(1, version),
            1,
            internalName,
            internalName,
            emptyList(),
            File(this.filePath).name,
            null,
            null,
            null,
            null,
            File(this.filePath).length(),
            // No file hash for local plugins. Local plugins have no use for the hash, and it's expensive to compute.
            null
        )
    }
}

// This is used as a placeholder / not set version
const val PLUGIN_VERSION_NOT_SET = Int.MIN_VALUE

// This always updates
const val PLUGIN_VERSION_ALWAYS_UPDATE = -1

object PluginManager {
    // Prevent multiple writes at once
    val lock = Mutex()

    // (v0.2.7) One lock per plugin file, covering BOTH the download
    // and the load of that file. (v0.2.8 NOTE: the v0.2.7 theory that
    // a concurrent load deleting the file caused the empty DexPathList
    // was REFUTED on-device — v0.2.7 genuinely removed delete-on-fail
    // and still failed the same way. The lock is kept anyway: it
    // serialises download+load per file and costs nothing.)
    // Different files still load in parallel (the boot scan's amap
    // takes a different lock per record). Callers must hold this
    // lock around loadPlugin — loadPlugin itself does NOT take it,
    // because downloadPluginDetailed holds it across download+load
    // and Mutex is not re-entrant. Lock order everywhere:
    // pluginFileLocks[file] -> downloadLocks[file] -> lock; nothing
    // acquired under `lock` ever takes pluginFileLocks, so no cycle.
    private val pluginFileLocks = ConcurrentHashMap<String, Mutex>()

    // (seeall-hang) Gate acquisition/use bounds. Proven hang:
    // a plugin load() spinning in a context unwrap held its
    // boot-semaphore, per-file and dex-gate permits forever;
    // four such loads exhausted every permit and boot never
    // reached markReady. PopupGuard removes that spin, and
    // these bounds are the safety net for any future hung
    // load/download: acquisition waits are capped (queued
    // callers fail honestly with "timeout" instead of queueing
    // behind leaked permits forever) and gate USE is capped
    // by abandonment (below), so the permit is released even
    // when the work itself never returns. Acquisition caps
    // are deliberately generous — a legitimate queue of 15+
    // plugins over 4 permits, each use bounded as below, can
    // wait minutes on a slow phone/network; the use caps are
    // what normally drain the queue. Use caps sit above the
    // inner bounds they contain: dex use covers manifest/dex
    // read + class load + beforeUnload (~30 s) + load()
    // (~30 s) + init/persist; download use covers two
    // download attempts (~45 s each) + dex queue/use.
    private const val DEX_GATE_ACQUIRE_TIMEOUT_MS = 360_000L
    private const val DEX_GATE_USE_TIMEOUT_MS = 75_000L
    private const val DOWNLOAD_GATE_ACQUIRE_TIMEOUT_MS = 360_000L
    private const val DOWNLOAD_GATE_USE_TIMEOUT_MS = 300_000L
    private const val FILE_LOCK_ACQUIRE_TIMEOUT_MS = 480_000L
    private const val BOOT_GATE_ACQUIRE_TIMEOUT_MS = 600_000L

    // Gate work runs detached so a use timeout can release
    // the permit while the work is still running: a coroutine
    // timeout cannot pre-empt a blocking, non-cooperative
    // plugin load() (busy-spin / stuck native call), and
    // withTimeoutOrNull/withPermit only release after the
    // block returns — exactly the permit leak above. The
    // abandoned work is NOT cancelled: it runs to its natural
    // end (registering + persisting on success, cleaning up
    // on failure), and the same file is quarantined until it
    // finishes, so a retry cannot race its registrations or
    // its .part writes. The token identifies the abandoned
    // operation to itself: an abandoned download that later
    // reaches its loadPlugin call is allowed through, while
    // every other caller for that file fails fast. Caller
    // cancellation while awaiting also quarantines (the work
    // continues detached; registration is not ON/OFF state).
    private val detachedLoadScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private class GateOpToken(val filePath: String) :
        AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<GateOpToken>
    }

    private class AbandonedOp(
        val token: GateOpToken,
        val deferred: Deferred<*>,
    )

    private val abandonedOps = ConcurrentHashMap<String, AbandonedOp>()

    private fun quarantineAbandoned(
        filePath: String,
        token: GateOpToken,
        deferred: Deferred<*>,
    ) {
        val op = AbandonedOp(token, deferred)
        abandonedOps.putIfAbsent(filePath, op)
        deferred.invokeOnCompletion { abandonedOps.remove(filePath, op) }
    }

    /** True when an abandoned op for [filePath] is still
     * running and the caller is not that op itself. */
    private suspend fun isQuarantined(filePath: String): Boolean {
        val op = abandonedOps[filePath] ?: return false
        if (!op.deferred.isActive) return false
        val current = currentCoroutineContext()[GateOpToken]
        return current == null || current.filePath != filePath ||
            current !== op.token
    }

    private class GateResult<T>(val value: T)

    /** Acquire with a bound; false on acquisition timeout.
     * Cancellation while queued propagates and takes no
     * permit (Semaphore.acquire is cancellation-safe). */
    private suspend fun Semaphore.acquireWithTimeout(timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) { acquire(); true } ?: false

    /**
     * Run [block] under this gate with bounded acquisition
     * and bounded use. On either timeout [onTimeout] supplies
     * the result ("acquisition" / "use"); on use timeout the
     * permit is released and the still-running work is
     * quarantined per file (see above). Block exceptions and
     * caller cancellation propagate unchanged.
     */
    private suspend fun <T> Semaphore.withPermitTimeout(
        label: String,
        filePath: String,
        acquireTimeoutMs: Long,
        useTimeoutMs: Long,
        onTimeout: (phase: String) -> T,
        block: suspend () -> T,
    ): T {
        if (!acquireWithTimeout(acquireTimeoutMs)) {
            EngineLogger.log(
                "load",
                "$label gate acquisition timed out after ${acquireTimeoutMs}ms " +
                    "file=${File(filePath).name} (failing honestly, no permit taken)",
            )
            return onTimeout("acquisition")
        }
        try {
            val token = GateOpToken(filePath)
            val deferred = detachedLoadScope.async(token) { GateResult(block()) }
            val result = try {
                withTimeoutOrNull(useTimeoutMs) { deferred.await() }
            } catch (e: CancellationException) {
                quarantineAbandoned(filePath, token, deferred)
                throw e
            }
            if (result == null) {
                quarantineAbandoned(filePath, token, deferred)
                EngineLogger.log(
                    "load",
                    "$label gate use timed out after ${useTimeoutMs}ms " +
                        "file=${File(filePath).name}: permit released, hung work " +
                        "abandoned, same-file retry quarantined until it finishes",
                )
                return onTimeout("use")
            }
            return result.value
        } finally {
            release()
        }
    }

    /**
     * Per-file lock with bounded acquisition: a holder is
     * itself bounded by the gate use caps above, so this is
     * the backstop that keeps a queued boot/toggle caller
     * from waiting forever behind a leaked holder. On
     * timeout [onTimeout] supplies the caller's result.
     */
    private suspend fun <T> withPluginFileLock(
        file: File,
        onTimeout: () -> T,
        block: suspend () -> T,
    ): T {
        val fileLock = pluginFileLocks.getOrPut(file.absolutePath) { Mutex() }
        withTimeoutOrNull(FILE_LOCK_ACQUIRE_TIMEOUT_MS) {
            fileLock.lock()
            true
        } ?: run {
            EngineLogger.log(
                "load",
                "plugin file lock acquisition timed out after " +
                    "${FILE_LOCK_ACQUIRE_TIMEOUT_MS}ms file=${file.name}",
            )
            return onTimeout()
        }
        try {
            return block()
        } finally {
            fileLock.unlock()
        }
    }

    // (scaling) Process-wide bounds for plugin download + dex
    // load, enforced HERE so every caller is bounded — boot
    // scan, All-ON instant path (which bypasses the engine's
    // providerLoadGate), update sweep, feed rescue, health
    // probe. Before, only some callers gated: All-ON with
    // stored .cs3 files ran every dex load at once, and
    // loadAllLocalPlugins amap'd unbounded. Permits match the
    // existing budgets (boot semaphore 4; engine 3 bulk + 1
    // reserved foreground = 4), so a foreground/selected load
    // is never queued behind more bulk work than today, while
    // total concurrent dex-in-RAM + load() work is capped.
    // Lock order: downloadGate -> pluginFileLocks -> dexGate.
    // Nothing holding dexGate takes downloadGate/file locks
    // (loadPlugin only unloads + registers + persists), so no
    // cycle. Cancellation while queued releases the queue slot
    // and takes no permit, superseded toggles stay cheap.
    // (seeall-hang) Both gates run through withPermitTimeout:
    // bounded acquisition + abandonment-bounded use, so a
    // hung load/download can no longer leak permits and
    // deadlock boot or the toggle/update paths.
    private val pluginDownloadGate = Semaphore(4)
    private val pluginDexGate = Semaphore(4)

    // (scaling) MainAPIs whose init() already ran. loadPlugin
    // used to call APIHolder.initAll() after EVERY load —
    // O(plugins x APIs) init() calls at boot / All-ON, each
    // re-applying the same clone-site override. init() is
    // idempotent and per-API, so only newly registered APIs
    // need it. Weak keys: unloaded APIs are not pinned.
    private val initDoneApis: MutableSet<MainAPI> =
        Collections.synchronizedSet(
            Collections.newSetFromMap(WeakHashMap<MainAPI, Boolean>()),
        )

    // (seeall-hang) Serialises initNewApis: parallel loads
    // each call it at the end of loadPlugin, and the bare
    // initDoneApis.add() claim let a second caller return
    // (and its caller start using the API) while the first
    // was still inside api.init(); concurrent init() calls
    // and apiMap resets also raced. The monitor is re-entrant
    // (an init() that loads another plugin on the same thread
    // cannot self-deadlock), the provider list is snapshotted
    // under its own lock, and init() runs WITHOUT the
    // allProviders lock so registration during init cannot
    // deadlock against add/removePluginMapping. init() is
    // the upstream clone-site override — trivial work that
    // initAll() already ran serially — so serialising costs
    // nothing measurable; a hung init() is contained by the
    // dex-gate use timeout of the load that called this.
    private val initNewApisLock = Any()

    /** init() only APIs not yet initialised (optionally only
     * one plugin file's). Preserves initAll's apiMap reset so
     * a name changed by an override is re-indexed lazily.
     * Returns only after every claimed init() has finished. */
    private fun initNewApis(filePath: String? = null) {
        synchronized(initNewApisLock) {
            var changed = false
            val snapshot = APIHolder.allProviders.withLock {
                APIHolder.allProviders.toList()
            }
            for (api in snapshot) {
                if (filePath != null && api.sourcePlugin != filePath) continue
                if (initDoneApis.add(api)) {
                    try {
                        api.init()
                    } catch (t: Throwable) {
                        EngineLogger.log("load", "api init threw ${api.name} ${t.javaClass.simpleName}")
                    }
                    changed = true
                }
            }
            if (changed) APIHolder.apiMap = null
        }
    }

    // (v0.2.2) Last download / load failure, as a stable code the bridge
    // reports to the UI instead of a generic "network_error". Codes:
    // download_failed | http_<code> | download_empty | hash_mismatch |
    // download_io | dex_writable | load_class_missing | load_failed.
    // Read immediately after downloadPlugin/loadPlugin returns false;
    // a success clears the matching slot.
    @Volatile
    var lastDownloadError: String? = null
        private set

    @Volatile
    var lastLoadError: String? = null
        private set

    // (v0.2.6) FORENSIC DETAIL for the last load failure: the
    // identifying text of the cause, verbatim — for
    // NoClassDefFoundError / ClassNotFoundException this is the
    // missing class's binary name (e.g.
    // "com.lagradost.cloudstream3.CommonActivity"), for anything
    // else "<ExceptionSimpleName>: <message>". A bare code
    // ("load_class_missing") cannot be fixed; the bridge threads
    // this detail through downloadPluginDetailed so the row/toast
    // can name WHAT is missing. Read it in the same call chain as
    // the result (same pattern as lastLoadError); null on success.
    // The full forensics (file size / SHA-256 / magic / plugin class
    // name) go to EngineLogger on the same failure.
    @Volatile
    var lastLoadDetail: String? = null
        private set

    // (v2.6.2 StreamPlay) Per-file load failure, keyed by .cs3
    // path: the process-wide lastLoadError/lastLoadDetail slots
    // above are overwritten by every concurrent load, so a feed
    // that failed provider_not_found could not name WHY its
    // plugin never registered an API. loadPlugin records its
    // (code, detail) here on every failure return and clears it
    // on success; the bridge threads it into the
    // provider_not_found log line.
    private val loadFailureByFile =
        ConcurrentHashMap<String, Pair<String, String?>>()

    fun lastLoadFailureFor(filePath: String): Pair<String, String?>? =
        loadFailureByFile[filePath]

    private fun recordLoadFailure(filePath: String, code: String?, detail: String?) {
        if (code != null) loadFailureByFile[filePath] = code to detail
    }

    /** MainAPIs currently registered by one .cs3 path. */
    fun apiCountFor(filePath: String): Int =
        APIHolder.allProviders.count { it.sourcePlugin == filePath }

    /**
     * (v2.6.2 StreamPlay) Fire the upstream
     * MainActivity.afterPluginsLoadedEvent shim. Proven cause:
     * StreamPlay (and kin) defer MainAPI registration to this
     * callback; the shim existed but was never invoked, so the
     * plugin loaded with zero APIs, the zero-API state was
     * sticky (plugins map hit = "already loaded"), and every
     * feed reported provider_not_found. Upstream fires it after
     * every plugin batch; here: after the boot online+local
     * load (MainActivity, before markReady) and after every
     * successful download+load / stored-plugin load below.
     * Observer-isolated (Event.invoke guards each observer);
     * APIHolder.initAll() runs after so APIs registered inside
     * a callback still get their init()/clone-site overrides.
     */
    fun fireAfterPluginsLoadedEvent(source: String) {
        try {
            val observers = MainActivity.afterPluginsLoadedEvent.size
            MainActivity.afterPluginsLoadedEvent.invoke(false)
            try {
                // Only APIs registered inside a callback are new;
                // re-initAll() here re-ran init() on every API
                // after every single-plugin load.
                initNewApis()
            } catch (t: Throwable) {
                EngineLogger.log("load", "initNewApis after afterPluginsLoadedEvent threw ${t.javaClass.simpleName}")
            }
            EngineLogger.log(
                "load",
                "afterPluginsLoadedEvent fired source=$source observers=$observers apis=${APIHolder.allProviders.size}",
            )
        } catch (t: Throwable) {
            EngineLogger.log("load", "afterPluginsLoadedEvent fire failed source=$source ${t.javaClass.simpleName}")
        }
    }

    /**
     * (v2.6.2) Remove every trace of a FAILED load attempt:
     * partial MainAPI/extractor/action registrations plus the
     * plugins/classLoaders/urlPlugins map entries — but only
     * entries still pointing at THIS instance, so a concurrent
     * good load of the same file is never evicted. Non-suspend
     * (no beforeUnload): the catch path may run on a cancelled
     * coroutine, where a suspend cleanup would throw at once.
     * The old shape left the instance in `plugins` when load()
     * threw after insertion, so containsKey read "loaded"
     * forever with zero/partial APIs and no retry ever ran.
     */
    private fun cleanupFailedLoad(filePath: String, instance: BasePlugin?) {
        if (instance == null) return
        try {
            APIHolder.apis.filter { api -> api.sourcePlugin == filePath }.forEach {
                removePluginMapping(it)
            }
            APIHolder.allProviders.withLock {
                APIHolder.allProviders.removeAll { provider -> provider.sourcePlugin == filePath }
            }
            extractorApis.withLock {
                extractorApis.removeAll { provider -> provider.sourcePlugin == filePath }
            }
            VideoClickActionHolder.allVideoClickActions.withLock {
                VideoClickActionHolder.allVideoClickActions.removeAll { action -> action.sourcePlugin == filePath }
            }
            synchronized(classLoaders) {
                classLoaders.values.removeIf { v -> v === instance }
            }
            synchronized(plugins) {
                if (plugins[filePath] === instance) plugins.remove(filePath)
            }
            synchronized(urlPlugins) {
                urlPlugins.values.removeIf { v -> v === instance }
            }
            EngineLogger.log("load", "cleaned failed load ${File(filePath).name} (maps + partial registrations removed)")
        } catch (t: Throwable) {
            EngineLogger.log("load", "cleanupFailedLoad threw ${t.javaClass.simpleName}")
        }
    }

    const val TAG = "PluginManager"


    /**
     * Store data about the plugin for fetching later
     * */
    private suspend fun setPluginData(data: PluginData) {
        lock.withLock {
            if (data.isOnline) {
                val plugins = getPluginsOnline()
                // (scaling) Unchanged record = no whole-list
                // rewrite. Boot loads every stored plugin and
                // each load persisted the ENTIRE PLUGINS_KEY
                // JSON again (O(N^2) bytes written per boot /
                // All-ON), even though nothing changed.
                if (plugins.any { it == data }) return@withLock
                val newPlugins = plugins.filter { it.filePath != data.filePath } + data
                setKey(PLUGINS_KEY, newPlugins)
                pluginsOnlineMemo = null
            } else {
                val plugins = getPluginsLocal()
                if (plugins.any { it == data }) return@withLock
                setKey(PLUGINS_KEY_LOCAL, plugins.filter { it.filePath != data.filePath } + data)
            }
        }
    }

    private suspend fun deletePluginData(data: PluginData?) {
        if (data == null) return
        lock.withLock {
            if (data.isOnline) {
                val plugins = getPluginsOnline().filter { it.url != data.url }
                setKey(PLUGINS_KEY, plugins)
                pluginsOnlineMemo = null
            } else {
                val plugins = getPluginsLocal().filter { it.filePath != data.filePath }
                setKey(PLUGINS_KEY_LOCAL, plugins)
            }
        }
    }

    suspend fun deleteRepositoryData(repositoryPath: String) {
        lock.withLock {
            val plugins = getPluginsOnline().filter {
                !it.filePath.contains(repositoryPath)
            }
            val file = File(repositoryPath)
            safe {
                if (file.exists()) file.deleteRecursively()
            }
            setKey(PLUGINS_KEY, plugins)
            pluginsOnlineMemo = null
        }
    }

    /**
     * (repo fix §4) Move a dropped duplicate repo's downloaded plugins
     * into the canonical repo's folder and re-point their stored
     * records (PLUGINS_KEY) at the new paths. Called once per fold by
     * the identity migration, at boot BEFORE any plugin is loaded, so
     * no in-memory path can go stale. Per-file and best-effort: a
     * file whose move fails keeps its old path in PLUGINS_KEY (the
     * plugin still loads from where it is); a missing source file is
     * treated as already moved. On a file-name collision the higher
     * stored version wins; a tie keeps the canonical folder's file.
     * Partial downloads (.part) never survive a move — the next
     * download restarts from byte 0. The dropped folder is removed
     * only once no .cs3 remains in it.
     */
    /** Move a repo's downloaded .cs3 files from the old-URL folder to
     * the canonical-URL folder (identity migration step).
     * @return true when every file moved (or there was nothing to
     * move); false when at least one .cs3 failed to move — the caller
     * (migrateRepoIdentity) must NOT mark the migration done then, and
     * retries the fold next boot. A failed file keeps its record
     * pointing at the old path, so the plugin still loads from there.
     * (repo-fix-2 §9) */
    suspend fun migrateRepoFolder(context: Context, oldRepoUrl: String, newRepoUrl: String): Boolean {
        val oldFolder = getPluginSanitizedFileName(oldRepoUrl)
        val newFolder = getPluginSanitizedFileName(newRepoUrl)
        if (oldFolder == newFolder) return true
        val extensionsDir = File(context.filesDir, ONLINE_PLUGINS_FOLDER)
        val oldDir = File(extensionsDir, oldFolder)
        if (!oldDir.exists()) return true
        val newDir = File(extensionsDir, newFolder)
        var failed = 0
        lock.withLock {
            val plugins = getPluginsOnline().toMutableList()
            fun recordFor(path: String) = plugins.firstOrNull { it.filePath == path }
            var moved = 0
            var kept = 0
            val files = try { oldDir.listFiles()?.toList() ?: emptyList() } catch (_: Exception) { emptyList() }
            for (file in files) {
                if (!file.isFile) continue
                if (!file.name.endsWith(".cs3")) {
                    if (file.name.endsWith(".part") || file.name.endsWith(".part.sha256")) {
                        try { file.delete() } catch (_: Exception) { }
                    }
                    continue
                }
                val oldPath = file.absolutePath
                val newPath = File(newDir, file.name).absolutePath
                val oldRec = recordFor(oldPath)
                val newRec = recordFor(newPath)
                try {
                    if (newRec == null) {
                        newDir.mkdirs()
                        if (!file.renameTo(File(newPath))) throw IllegalStateException("rename failed")
                        if (oldRec != null) plugins[plugins.indexOf(oldRec)] = oldRec.copy(filePath = newPath)
                        moved++
                    } else if ((oldRec?.version ?: 0) > newRec.version) {
                        // Dropped spelling holds the newer plugin: it wins.
                        try { File(newPath).delete() } catch (_: Exception) { }
                        newDir.mkdirs()
                        if (!file.renameTo(File(newPath))) throw IllegalStateException("rename failed")
                        plugins.remove(newRec)
                        if (oldRec != null) plugins[plugins.indexOf(oldRec)] = oldRec.copy(filePath = newPath)
                        moved++
                    } else {
                        // Canonical folder's file wins; drop the duplicate.
                        try { file.delete() } catch (_: Exception) { }
                        if (oldRec != null) plugins.remove(oldRec)
                        kept++
                    }
                } catch (e: Exception) {
                    // Keep the record pointing at the old path: the file
                    // is still there, so the plugin still loads.
                    failed++
                    EngineLogger.log("repo-migrate", "could not move ${file.name}: ${e.javaClass.simpleName}")
                }
            }
            setKey(PLUGINS_KEY, plugins)
            pluginsOnlineMemo = null
            val remaining = try { oldDir.listFiles()?.any { it.isFile && it.name.endsWith(".cs3") } ?: false } catch (_: Exception) { true }
            if (!remaining) {
                try { oldDir.deleteRecursively() } catch (_: Exception) { }
            }
            EngineLogger.log("repo-migrate", "folder $oldFolder -> $newFolder: moved=$moved kept=$kept failed=$failed")
        }
        return failed == 0
    }

    /**
     * Deletes all generated oat files which will force Android to recompile the dex extensions.
     * This might fix unrecoverable SIGSEGV exceptions when old oat files are loaded in a new app update.
     */
    fun deleteAllOatFiles(context: Context) {
        File("${context.filesDir}/${ONLINE_PLUGINS_FOLDER}").listFiles()?.forEach { repo ->
            repo.listFiles { file -> file.name == "oat" && file.isDirectory }?.forEach { file ->
                val success = file.deleteRecursively()
                Log.i(TAG, "Deleted oat directory: ${file.absolutePath} Success=$success")
            }
        }
    }


    // (v1.0.28 D-F8) Memoized plugin list, same pattern as
    // RepositoryManager.getRepositories: getPluginsOnline() re-parsed
    // the whole plugins JSON array per call (once per provider row).
    // Invalidated on every setKey(PLUGINS_KEY, ...) below.
    @Volatile
    private var pluginsOnlineMemo: Array<PluginData>? = null

    fun getPluginsOnline(): Array<PluginData> {
        pluginsOnlineMemo?.let { return it }
        synchronized(this) {
            pluginsOnlineMemo?.let { return it }
            val plugins = getKey<Array<PluginData>>(PLUGINS_KEY) ?: emptyArray()
            pluginsOnlineMemo = plugins
            return plugins
        }
    }

    fun getPluginsLocal(): Array<PluginData> {
        return getKey<Array<PluginData>>(PLUGINS_KEY_LOCAL) ?: emptyArray()
    }

    private val CLOUD_STREAM_FOLDER =
        Environment.getExternalStorageDirectory().absolutePath + "/Zayn Play/"

    private val LOCAL_PLUGINS_PATH = CLOUD_STREAM_FOLDER + "plugins"

    var currentlyLoading: String? = null

    // Maps filepath to plugin
    val plugins: MutableMap<String, BasePlugin> =
        LinkedHashMap<String, BasePlugin>()

    // Maps urls to plugin
    val urlPlugins: MutableMap<String, BasePlugin> =
        LinkedHashMap<String, BasePlugin>()

    private val classLoaders: MutableMap<ClassLoader, BasePlugin> =
        HashMap<ClassLoader, BasePlugin>()

    var loadedLocalPlugins = false
        private set

    var loadedOnlinePlugins = false
        private set

    private suspend fun maybeLoadPlugin(context: Context, file: File) {
        val name = file.name
        if (file.extension == "zip" || file.extension == "cs3") {
            withPluginFileLock(
                file,
                onTimeout = {
                    Triple(false, "timeout", "plugin file lock acquisition timed out")
                },
            ) {
                loadPlugin(
                    context,
                    file,
                    PluginData(name, null, false, file.absolutePath, PLUGIN_VERSION_NOT_SET)
                )
            }
        } else {
            Log.i(TAG, "Skipping invalid plugin file: $file")
        }
    }


    // Helper class for updateAllOnlinePluginsAndLoadThem
    data class OnlinePluginData(
        val savedData: PluginData,
        val onlineData: PluginWrapper,
    ) {
        val isOutdated =
            onlineData.plugin.version > savedData.version || onlineData.plugin.version == PLUGIN_VERSION_ALWAYS_UPDATE
        val isDisabled = onlineData.plugin.status == PROVIDER_STATUS_DOWN

        fun validOnlineData(context: Context): Boolean {
            return getPluginPath(
                context,
                savedData.internalName,
                onlineData.repositoryData.url
            ).absolutePath == savedData.filePath
        }
    }

    // var allCurrentOutDatedPlugins: Set<OnlinePluginData> = emptySet()

    suspend fun loadSinglePlugin(context: Context, apiName: String): Boolean {
        return (getPluginsOnline().firstOrNull {
            // Most of the time the provider ends with Provider which isn't part of the api name
            it.internalName.replace("provider", "", ignoreCase = true) == apiName
        }
            ?: getPluginsLocal().firstOrNull {
                it.internalName.replace("provider", "", ignoreCase = true) == apiName
            })?.let { savedData ->
            // OnlinePluginData(savedData, onlineData)
            withPluginFileLock(File(savedData.filePath), onTimeout = { false }) {
                val ok = loadPlugin(
                    context,
                    File(savedData.filePath),
                    savedData
                ).first
                // (v2.6.2) Deferred registration (StreamPlay).
                if (ok) fireAfterPluginsLoadedEvent("single-load:${savedData.internalName}")
                ok
            }
        } ?: false
    }

    // (v2.6.2) Zero-API repair throttle: file identity
    // (path|size|mtime) -> last unload+reload attempt ms. A
    // plugin that still registers no API after one repair must
    // not be unload+reloaded on every feed tap; the caller
    // falls through to the download repair / honest failure,
    // and a changed file (update) repairs again at once.
    private val zeroApiRepairAt = ConcurrentHashMap<String, Long>()

    /**
     * (v2.1.25 Fix 6b / Fix 7) Load one STORED plugin on demand — e.g.
     * a global search or a Home feed that arrives before the boot load
     * finished, or after one plugin failed at boot. Disk only: the
     * .cs3 must already be stored (PluginData from getPluginsOnline());
     * no manifest fetch, no download. No-op (true) when the plugin is
     * already loaded — unlike loadPlugin, which unloads + reloads.
     * Serialised per file on the SAME lock the boot load uses, so a
     * concurrent boot load of the same file finishes first and this
     * becomes a no-op instead of a second load (and its load() +
     * APIHolder registration are complete before the lock releases,
     * so the caller can resolve the API right after). Every wait
     * here is bounded (file-lock acquisition, dex-gate
     * acquisition/use with abandonment — see the gate bounds
     * above), so a hung load cannot deadlock the boot caller
     * holding its boot permit.
     *
     * (v2.6.2 StreamPlay) [expectApis]: the caller knows this
     * plugin should register MainAPIs (remembered API names /
     * manifest tvTypes). A loaded-but-zero-API plugin is then
     * NOT "done": the old containsKey no-op made that state
     * sticky forever (deferred registration never fired, feed =
     * provider_not_found). Repair once: fire
     * afterPluginsLoadedEvent (deferred registration may just
     * be waiting), and if still zero, unload + reload once
     * (throttled per file identity). Returns false when still
     * zero-API so the caller can run its download repair /
     * honest load_no_api failure. With [expectApis] false
     * (plugin-only plugins, boot batch) zero-API stays a
     * successful load — hidden, never an error.
     * [fireEvent] false only for the boot batch, which fires
     * once after online+local instead of per plugin.
     */
    suspend fun loadStoredPluginIfNeeded(
        context: Context,
        data: PluginData,
        expectApis: Boolean = false,
        fireEvent: Boolean = true,
    ): Boolean {
        return withPluginFileLock(File(data.filePath), onTimeout = { false }) {
            // (seeall-hang) An abandoned hung load/download of
            // this file is still running detached: never race
            // it with a zero-API unload+reload or a second
            // load. If it already registered what the caller
            // needs, that is a success; otherwise fail fast
            // (boot/toggle proceeds, retry after it finishes).
            if (isQuarantined(data.filePath)) {
                val ready = plugins.containsKey(data.filePath) &&
                    (!expectApis || apiCountFor(data.filePath) > 0)
                EngineLogger.log(
                    "load",
                    "stored plugin ${data.internalName} quarantined " +
                        "(abandoned hung load/download still running) ready=$ready",
                )
                return@withPluginFileLock ready
            }
            if (plugins.containsKey(data.filePath)) {
                if (!expectApis || apiCountFor(data.filePath) > 0) {
                    return@withPluginFileLock true
                }
                // Zero-API where APIs are expected: deferred
                // registration first (cheap), then one
                // unload+reload.
                EngineLogger.log(
                    "load",
                    "zero-API loaded plugin ${data.internalName} (apis expected) — firing afterPluginsLoadedEvent",
                )
                fireAfterPluginsLoadedEvent("zero-api-repair:${data.internalName}")
                if (apiCountFor(data.filePath) > 0) return@withPluginFileLock true
                val file = File(data.filePath)
                val identity = "${data.filePath}|${file.length()}|${file.lastModified()}"
                val now = System.currentTimeMillis()
                val lastRepair = zeroApiRepairAt[identity] ?: 0L
                if (now - lastRepair < 10 * 60_000L) {
                    EngineLogger.log(
                        "load",
                        "zero-API repair throttled ${data.internalName} (repaired ${(now - lastRepair) / 1000}s ago, still no API)",
                    )
                    return@withPluginFileLock false
                }
                zeroApiRepairAt[identity] = now
                if (zeroApiRepairAt.size > 128) {
                    zeroApiRepairAt.entries
                        .filter { now - it.value >= 10 * 60_000L }
                        .forEach { zeroApiRepairAt.remove(it.key) }
                }
                EngineLogger.log(
                    "load",
                    "zero-API repair ${data.internalName}: unload + reload once",
                )
                unloadPlugin(data.filePath)
                val (ok, code, detail) = loadPlugin(context, file, data)
                if (!ok) {
                    EngineLogger.log(
                        "load",
                        "zero-API repair reload failed ${data.internalName}: $code detail=$detail",
                    )
                    return@withPluginFileLock false
                }
                if (fireEvent) {
                    fireAfterPluginsLoadedEvent("zero-api-reload:${data.internalName}")
                }
                val apis = apiCountFor(data.filePath)
                EngineLogger.log(
                    "load",
                    "zero-API repair done ${data.internalName} apis=$apis",
                )
                return@withPluginFileLock apis > 0
            }
            val (ok, code, detail) = loadPlugin(context, File(data.filePath), data)
            if (!ok) {
                EngineLogger.log(
                    "load",
                    "stored plugin load failed ${data.internalName}: $code detail=$detail",
                )
                return@withPluginFileLock false
            }
            if (fireEvent) {
                fireAfterPluginsLoadedEvent("stored-load:${data.internalName}")
            }
            if (expectApis && apiCountFor(data.filePath) == 0) {
                EngineLogger.log(
                    "load",
                    "stored plugin loaded zero-API ${data.internalName} (apis expected) — caller repairs",
                )
                return@withPluginFileLock false
            }
            true
        }
    }

    @Throws
    private fun assertNonRecursiveCallstack() {
        if (Thread.currentThread().stackTrace.any {
                it.methodName == "loadPlugin" || it.methodName == "loadPluginGated"
            }) {
            throw Error("You tried to call a function that will recursively call loadPlugin, this will cause crashes or memory leaks. Do not do this, there is better ways to implement the feature than reloading plugins. Are you sure you read the compile error or docs?")
        }
    }

    /**
     * Use updateAllOnlinePluginsAndLoadThem
     *
     * DO NOT USE THIS IN A PLUGIN! It may case an infinite recursive loop lagging or crashing everyone's devices.
     * If you use it from a plugin, do not expect a stable jvmName, SO DO NOT USE IT!
     */
    @Suppress("FunctionName")
    @InternalAPI
    @Throws
    suspend fun ___DO_NOT_CALL_FROM_A_PLUGIN_loadAllOnlinePlugins(context: Context) {
        assertNonRecursiveCallstack()

        // Load plugins fast, but cap concurrency: each load holds
        // whole dex bytes in RAM; unbounded parallel load spikes
        // memory/CPU at boot and starves the first feed.
        val loadGate = Semaphore(4)
        (getPluginsOnline()).toList().amap { pluginData ->
          // (seeall-hang) Bounded boot-gate acquisition: the
          // load itself is bounded by the dex-gate use cap,
          // so this only fires if permits leak some other
          // way — then skip this plugin instead of deadlocking
          // the whole boot batch behind it.
          if (!loadGate.acquireWithTimeout(BOOT_GATE_ACQUIRE_TIMEOUT_MS)) {
              EngineLogger.log(
                  "load",
                  "boot online load gate acquisition timed out, " +
                      "skipping ${pluginData.internalName}",
              )
              return@amap Triple(
                  false, "timeout", "boot load gate acquisition timed out",
              )
          }
          try {
            withPluginFileLock(
                File(pluginData.filePath),
                onTimeout = {
                    Triple(false, "timeout", "plugin file lock acquisition timed out")
                },
            ) {
                loadPlugin(
                    context,
                    File(pluginData.filePath),
                    pluginData
                )
            }
          } finally {
            loadGate.release()
          }
        }
        loadedOnlinePlugins = true
        // (v2.6.2) Batch done: deferred registration fires
        // once, as upstream (StreamPlay).
        fireAfterPluginsLoadedEvent("load-all-online")
    }

    /**
     * @param forceReload see afterPluginsLoadedEvent, basically a way to load all local plugins
     * and reload all pages even if they are previously valid
     *
     * DO NOT USE THIS IN A PLUGIN! It may case an infinite recursive loop lagging or crashing everyone's devices.
     * If you use it from a plugin, do not expect a stable jvmName, SO DO NOT USE IT!
     */
    @Suppress("FunctionName")
    @InternalAPI
    @Throws
    suspend fun ___DO_NOT_CALL_FROM_A_PLUGIN_loadAllLocalPlugins(context: Context, forceReload: Boolean) {
        assertNonRecursiveCallstack()

        val dir = File(LOCAL_PLUGINS_PATH)

        if (!dir.exists()) {
            val res = dir.mkdirs()
            if (!res) {
                Log.w(TAG, "Failed to create local directories")
                // We have tried to load local plugins, but exit early.
                // This needs to be true to prevent the downloader waiting for plugins.
                loadedLocalPlugins = true
                return
            }
        }

        val sortedPlugins = dir.listFiles()
        // Always sort plugins alphabetically for reproducible results

        Log.d(TAG, "Files in '${LOCAL_PLUGINS_PATH}' folder: ${sortedPlugins?.size}")

        // Use app-specific external files directory and copy the file there.
        // We have to do this because on Android 14+, it otherwise gives SecurityException
        // due to dex files and setReadOnly seems to have no effect unless it it here.
        val pluginDirectory = File(context.getExternalFilesDir(null), "plugins")
        if (!pluginDirectory.exists()) {
            pluginDirectory.mkdirs() // Ensure the plugins directory exists
        }

        // Make sure all local plugins are fully refreshed.
        removeKey(PLUGINS_KEY_LOCAL)

        // (scaling) Bounded like the online boot scan: local
        // plugins amap'd unbounded (every dex in RAM at once).
        val localLoadGate = Semaphore(4)
        sortedPlugins?.sortedBy { it.name }?.amap { file ->
          // (seeall-hang) Bounded boot-gate acquisition, as
          // the online boot scan: a hung copy/load holds its
          // permit only until the inner bounds fire, and a
          // leaked permit skips later files instead of
          // deadlocking boot.
          if (!localLoadGate.acquireWithTimeout(BOOT_GATE_ACQUIRE_TIMEOUT_MS)) {
              EngineLogger.log(
                  "load",
                  "boot local load gate acquisition timed out, skipping ${file.name}",
              )
              return@amap
          }
          try {
            try {
                val destinationFile = File(pluginDirectory, file.name)

                // Only copy the file if the destination file doesn't exist or if it
                // has been modified (check file length and modification time).
                if (!destinationFile.exists() ||
                    destinationFile.length() != file.length() ||
                    destinationFile.lastModified() != file.lastModified()
                ) {

                    // Copy the file to the app-specific plugin directory
                    file.copyTo(destinationFile, overwrite = true)

                    // After copying, set the destination file's modification time
                    // to match the source file. We do this for performance so that we
                    // can check the modification time and not make redundant writes.
                    destinationFile.setLastModified(file.lastModified())
                }

                // Load the plugin after it has been copied
                maybeLoadPlugin(context, destinationFile)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to copy the file")
                logError(t)
            }
          } finally {
            localLoadGate.release()
          }
        }

        loadedLocalPlugins = true
        afterPluginsLoadedEvent.invoke(forceReload)
    }

    /** @return true if safe mode is enabled in any possible way. */
    fun isSafeMode(): Boolean {
        return checkSafeModeFile() || lastError != null
    }

    /**
     * This can be used to override any extension loading to fix crashes!
     * @return true if safe mode file is present
     **/
    fun checkSafeModeFile(): Boolean {
        return safe {
            val folder = File(CLOUD_STREAM_FOLDER)
            if (!folder.exists()) return@safe false
            val files = folder.listFiles { _, name ->
                name.equals("safe", ignoreCase = true)
            }
            files?.any()
        } ?: false
    }

    /**
     * @return True if successful, false if not
     * */
    // (v0.2.5) First 4 bytes of a file as hex, for forensics
    // ("504b0304" = PK\x03\x04, a real zip). "empty" when the file has
    // no bytes, "?" when it cannot be read at all.
    private fun fileMagicHex(file: File): String {
        return try {
            val bytes = ByteArray(4)
            val n = file.inputStream().use { it.read(bytes) }
            if (n <= 0) "empty"
            else bytes.take(n).joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            "?"
        }
    }

    // (v0.2.5) Read a plugin's manifest DIRECTLY from its .cs3 zip with
    // java.util.zip.ZipFile, instead of
    // PathClassLoader.getResourceAsStream("manifest.json").
    //
    // Proven cause of the v0.2.4 "file is missing its manifest" failure:
    // the real .cs3 files ARE valid zips containing manifest.json at the
    // root (verified byte-for-byte live, SHA matches the repo manifest,
    // Range-resume reconstruction verified), and the app's download
    // returns a SHA-verified file — yet the classloader lookup returned
    // null on the phone for every provider. That lookup goes through
    // DexPathList / ClassPathURLStreamHandler and is device/ART
    // dependent; a direct ZipFile read is deterministic and does not
    // depend on it. The loader in loadPlugin below only loads the
    // plugin class — on API 26+ from the dex bytes in memory (see
    // loadPlugin), on older APIs from the file path.
    //
    // Returns null (and sets lastLoadError/lastError + logs forensics:
    // size, SHA-256, magic bytes, zip entries) when the file is missing,
    // is not a zip, has no manifest.json, or the manifest JSON does not
    // parse. (v0.2.7) The file is LEFT in place on failure — it is
    // never deleted here. The v0.2.5/v0.2.6 deletes were the proven
    // cause of the empty DexPathList: a concurrent load could delete
    // the file between another load's manifest read and its
    // PathClassLoader construction (upstream deletes nothing on load
    // failure). The next test re-downloads fresh anyway.
    private fun readPluginManifest(file: File, fileName: String): BasePlugin.Manifest? {
        if (!file.exists()) {
            lastLoadError = "file_missing"
            lastError = "Failed to load plugin $fileName"
            EngineLogger.log("load", "file missing: ${file.name}")
            Log.e(TAG, "Failed to load plugin $fileName: file missing")
            return null
        }
        val fileSha by lazy { try { sha256(file) } catch (_: Throwable) { "?" } }
        val zip: ZipFile = try {
            ZipFile(file)
        } catch (e: ZipException) {
            val magic = fileMagicHex(file)
            lastLoadError = "bad_zip"
            lastError = "Failed to load plugin $fileName"
            EngineLogger.log(
                "load",
                "bad zip ${file.name}: size=${file.length()} sha=$fileSha magic=$magic (${ZaynLogRedactor.redactText(e.message)})"
            )
            Log.e(TAG, "Failed to load plugin $fileName: not a zip (magic=$magic)", e)
            return null
        } catch (e: IOException) {
            val magic = fileMagicHex(file)
            lastLoadError = "bad_zip"
            lastError = "Failed to load plugin $fileName"
            EngineLogger.log(
                "load",
                "bad zip ${file.name}: size=${file.length()} sha=$fileSha magic=$magic (${e.javaClass.simpleName} ${ZaynLogRedactor.redactText(e.message)})"
            )
            Log.e(TAG, "Failed to load plugin $fileName: cannot open zip (magic=$magic)", e)
            return null
        }
        return zip.use { z ->
            val entry = z.getEntry("manifest.json")
            if (entry == null) {
                val entries = z.entries().toList().joinToString(",") { it.name }
                lastLoadError = "load_no_manifest"
                lastError = "Failed to load plugin $fileName"
                EngineLogger.log(
                    "load",
                    "no manifest in ${file.name}: size=${file.length()} sha=$fileSha entries=[$entries]"
                )
                Log.e(TAG, "Failed to load plugin $fileName: No manifest found (entries: $entries)")
                null
            } else {
                try {
                    z.getInputStream(entry).use { stream ->
                        InputStreamReader(stream).use { reader ->
                            parseJson<BasePlugin.Manifest>(reader.readText())
                        }
                    }
                } catch (e: Exception) {
                    lastLoadError = "bad_manifest"
                    lastError = "Failed to load plugin $fileName"
                    EngineLogger.log("load", "bad manifest in ${file.name}: ${e.javaClass.simpleName} ${ZaynLogRedactor.redactText(e.message)}")
                    Log.e(TAG, "Failed to load plugin $fileName: bad manifest", e)
                    // (v0.2.7) A manifest that does not parse can never
                    // load — but the file is NOT deleted here (see the
                    // header comment): deleting it raced concurrent
                    // loads of the same file.
                    null
                }
            }
        }
    }

    // (v0.2.8) Read classes.dex bytes out of the .cs3 with ZipFile —
    // the same mechanism as readPluginManifest, already proven to
    // work on his phone (the manifest read succeeds there). Returns
    // null (setting lastLoadError / lastLoadDetail + logging
    // forensics) when the entry is missing or unreadable.
    // (v2.6.2 multidex) ALL classes*.dex entries, in dex order
    // (classes.dex, classes2.dex, ...): a multidex plugin whose
    // provider classes live in classes2.dex loaded only its
    // first dex here and failed verification / registered
    // nothing, while PathClassLoader (upstream) sees every dex
    // in the zip. InMemoryDexClassLoader takes the whole array.
    private fun readDexBuffers(file: File, fileName: String): List<ByteArray>? {
        return try {
            ZipFile(file).use { z ->
                val dexEntries = z.entries().toList()
                    .filter { entry ->
                        val name = entry.name
                        name.startsWith("classes") && name.endsWith(".dex") &&
                            name.removePrefix("classes").removeSuffix(".dex")
                                .all { it.isDigit() }
                    }
                    .sortedBy { entry ->
                        entry.name.removePrefix("classes").removeSuffix(".dex")
                            .toIntOrNull() ?: 1
                    }
                if (dexEntries.isEmpty()) {
                    lastLoadError = "load_no_dex"
                    lastLoadDetail = "classes.dex missing from ${file.name}"
                    lastError = "Failed to load plugin $fileName"
                    EngineLogger.log("load", "no classes.dex in ${file.name}")
                    Log.e(TAG, "Failed to load plugin $fileName: no classes.dex entry")
                    null
                } else {
                    if (dexEntries.size > 1) {
                        EngineLogger.log(
                            "load",
                            "multidex ${file.name}: ${dexEntries.joinToString(",") { it.name }}",
                        )
                    }
                    dexEntries.map { entry ->
                        z.getInputStream(entry).use { it.readBytes() }
                    }
                }
            }
        } catch (e: Throwable) {
            lastLoadError = "load_failed"
            lastLoadDetail = "${e.javaClass.simpleName}: ${e.message ?: "no message"}"
                .replace('\n', ' ').take(200)
            lastError = "Failed to load plugin $fileName"
            EngineLogger.log("load", "read classes.dex failed ${file.name}: ${e.javaClass.simpleName} ${ZaynLogRedactor.redactText(e.message)}")
            Log.e(TAG, "Failed to read classes.dex from $fileName", e)
            null
        }
    }

    // (v0.2.7) Returns (ok, code, detail): the load result together
    // with the exact failure code and forensic detail, threaded
    // through the return value instead of the process-wide
    // lastLoadError/lastLoadDetail slots — those slots are shared by
    // every concurrent load, so a different plugin's load could
    // overwrite them between loadPlugin returning and the caller
    // reading them. Callers MUST hold withPluginFileLock(file) around
    // this call (see the lock above); loadPlugin does not take it
    // itself. The slots are still written (forensics/logging) but no
    // caller reads them for a result any more.
    internal suspend fun loadPlugin(
        context: Context,
        file: File,
        data: PluginData,
    ): Triple<Boolean, String?, String?> {
        // (seeall-hang) A previous hung load/download of this
        // file was abandoned and is still running detached:
        // fail fast instead of racing its registrations (the
        // abandoned op itself is allowed through, so an
        // abandoned download can still finish its load).
        if (isQuarantined(file.absolutePath)) {
            val detail =
                "previous load/download of ${data.internalName} still running " +
                    "after timeout; retry quarantined until it finishes"
            recordLoadFailure(file.absolutePath, "timeout", detail)
            EngineLogger.log("load", "load quarantined ${data.internalName}: $detail")
            return Triple(false, "timeout", detail)
        }
        // (scaling) One dex-load permit per load, whoever the
        // caller is (see pluginDexGate). Already-loaded no-op
        // paths never reach here (loadStoredPluginIfNeeded
        // checks the map first), so instant ON stays instant.
        // (seeall-hang) Bounded acquisition + abandonment-
        // bounded use: a hung load() releases its dex permit
        // (and its caller releases the file/boot permits)
        // instead of deadlocking every later load.
        return pluginDexGate.withPermitTimeout(
            label = "dex",
            filePath = file.absolutePath,
            acquireTimeoutMs = DEX_GATE_ACQUIRE_TIMEOUT_MS,
            useTimeoutMs = DEX_GATE_USE_TIMEOUT_MS,
            onTimeout = { phase ->
                val detail = "plugin dex gate $phase timed out for ${data.internalName}"
                recordLoadFailure(file.absolutePath, "timeout", detail)
                Triple(false, "timeout", detail)
            },
        ) { loadPluginGated(context, file, data) }
    }

    private suspend fun loadPluginGated(context: Context, file: File, data: PluginData): Triple<Boolean, String?, String?> {
        val fileName = file.nameWithoutExtension
        // A stale detail from an earlier load must never leak into
        // this call's result (manifest failures below set a code but
        // no detail of their own).
        lastLoadDetail = null
        val filePath = file.absolutePath
        currentlyLoading = fileName
        Log.i(TAG, "Loading plugin: $data")
        // (v0.2.6) Declared outside the try so the catch can name
        // the plugin class in the forensic log line.
        var pluginClassName: String? = null
        // (v2.6.2) The instance once constructed, so the catch
        // can remove its map entries + partial registrations
        // (cleanupFailedLoad) instead of leaving a sticky
        // zero/partial-API "loaded" plugin behind.
        var pluginInstanceRef: BasePlugin? = null
        // (v0.2.9) Fix G: set when the old version is evicted below, so
        // the catch knows this load was a RELOAD (see there).
        var evictedOldVersion = false

        return try {
            // In case of Android 14+ then: ART refuses a WRITABLE dex
            // file ("Writable dex file ... is not allowed",
            // SecurityException). The old code only LOGGED a failed
            // setReadOnly() and loaded anyway, so every plugin failed
            // with no diagnosable cause on a device where the chmod did
            // not take. (v0.2.2) Verify the file is really read-only
            // now; if setReadOnly() did not take, retry with an explicit
            // chmod 0400; if it is STILL writable, fail here with the
            // true code (dex_writable) instead of letting ART throw.
            try {
                if (!file.setReadOnly() || file.canWrite()) {
                    try {
                        android.system.Os.chmod(file.absolutePath, 256 /* 0400 */)
                    } catch (_: Throwable) {
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to set dex as read-only")
                logError(t)
            }
            if (file.canWrite()) {
                lastLoadError = "dex_writable"
                lastError = "Failed to load plugin $fileName"
                EngineLogger.log("load", "dex still writable, refusing load: ${file.name}")
                Log.e(TAG, "Refusing to load writable dex file: ${file.name}")
                recordLoadFailure(filePath, "dex_writable", null)
                currentlyLoading = null
                return Triple(false, "dex_writable", null)
            }

            // (v0.2.5) The manifest is read directly from the zip (see
            // readPluginManifest); the loader below (v0.2.8: in-memory
            // dex on API 26+, PathClassLoader below) only loads the
            // plugin class.
            val manifest = readPluginManifest(file, fileName) ?: run {
                // (v0.2.7) A file that fails the manifest read can
                // never load — but it is NOT deleted (see
                // readPluginManifest): deleting it here raced
                // concurrent loads of the same file and produced the
                // empty DexPathList. The next test re-downloads
                // fresh; the startup scan just fails this record.
                recordLoadFailure(filePath, lastLoadError, lastLoadDetail)
                currentlyLoading = null
                return Triple(false, lastLoadError, null)
            }
            pluginClassName = manifest.pluginClassName

            // (v0.2.7) The file was verified by readPluginManifest
            // above, but another actor (a repo removal, an explicit
            // uninstall) could have removed it since. Never build a
            // loader on a missing path: PathClassLoader silently
            // yields an empty DexPathList and loadClass then throws
            // a misleading ClassNotFoundException. Fail here with
            // the true code instead.
            if (!file.exists() || file.length() == 0L) {
                lastLoadError = "file_missing"
                lastError = "Failed to load plugin $fileName"
                EngineLogger.log("load", "file vanished before loader: ${file.name}")
                Log.e(TAG, "Failed to load plugin $fileName: file vanished before loader")
                recordLoadFailure(filePath, "file_missing", null)
                currentlyLoading = null
                return Triple(false, "file_missing", null)
            }

            // (v0.2.8) IN-MEMORY dex load. Proven on his phone: v0.2.7
            // still failed with an empty DexPathList even though the
            // file exists, is non-empty, hash-valid and ZipFile opens
            // it fine (the manifest read succeeds) — so ART's
            // DexPathList / DexFile.loadDex file-opening step drops
            // the element below our code. PathClassLoader silently
            // drops unopenable path elements, so bypass that step
            // entirely: read classes.dex bytes with ZipFile (the
            // same mechanism already proven to work on his phone)
            // and hand them to InMemoryDexClassLoader, which never
            // opens a file path. The .cs3 contains only manifest.json
            // + classes.dex (no native libs), so there is no .so
            // concern, and no oat files are written. API 26+ only —
            // below 26 fall back to the PathClassLoader path. The
            // exact ART-level step that fails is still unproven;
            // this is a bypass, not a proven root-cause fix.
            val loader: ClassLoader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val dexBuffers = readDexBuffers(file, fileName) ?: run {
                    recordLoadFailure(filePath, lastLoadError, lastLoadDetail)
                    currentlyLoading = null
                    return Triple(false, lastLoadError, lastLoadDetail)
                }
                // (v2.6.2) Every dex in the .cs3, not just
                // classes.dex (multidex plugins).
                InMemoryDexClassLoader(
                    dexBuffers.map { ByteBuffer.wrap(it) }.toTypedArray(),
                    context.classLoader,
                )
            } else {
                PathClassLoader(filePath, context.classLoader)
            }

            val name: String = manifest.name ?: "NO NAME".also {
                Log.d(TAG, "No manifest name for ${data.internalName}")
            }
            val version: Int = manifest.version ?: PLUGIN_VERSION_NOT_SET.also {
                Log.d(TAG, "No manifest version for ${data.internalName}")
            }

            @Suppress("UNCHECKED_CAST")
            val pluginClass: Class<*> =
                loader.loadClass(manifest.pluginClassName) as Class<out BasePlugin?>
            val pluginInstance: BasePlugin =
                pluginClass.getDeclaredConstructor().newInstance() as BasePlugin
            pluginInstanceRef = pluginInstance

            // (v0.2.1-k) The old version is unloaded ONLY now — after the
            // new plugin has been constructed from the new file. A new
            // plugin that fails to instantiate (bad dex / manifest / class)
            // never evicts the working old one. (Full "unload after the new
            // load() succeeds" is impossible with same-path registration:
            // old and new share one sourcePlugin path, so unloading the old
            // after the new load() would also remove the new APIs. The file
            // on disk is already the new version at this point, so the old
            // version is unrecoverable regardless.)
            if (plugins.containsKey(filePath)) {
                Log.i(TAG, "Plugin $name already loaded, reloading from new file")
                unloadPlugin(filePath)
                evictedOldVersion = true
            }

            pluginInstance.filename = file.absolutePath
            if (manifest.requiresResources) {
                Log.d(TAG, "Loading resources for ${data.internalName}")
                // based on https://stackoverflow.com/questions/7483568/dynamic-resource-loading-from-other-apk
                val assets = AssetManager::class.java.getDeclaredConstructor().newInstance()
                val addAssetPath =
                    AssetManager::class.java.getMethod("addAssetPath", String::class.java)
                addAssetPath.invoke(assets, file.absolutePath)

                @Suppress("DEPRECATION")
                (pluginInstance as? Plugin)?.resources = Resources(
                    assets,
                    context.resources.displayMetrics,
                    context.resources.configuration
                )
            }
            synchronized(plugins) {
                plugins[filePath] = pluginInstance
            }
            synchronized(classLoaders) {
                classLoaders[loader] = pluginInstance
            }
            synchronized(urlPlugins) {
                urlPlugins[data.url ?: filePath] = pluginInstance
            }
            if (pluginInstance is Plugin) {
                // (v1.0.21) Donation suppression, prong 1 of 2 — starve
                // the Activity: plugin load() gets the application
                // context, never the Activity. Proven from the plugin
                // dexes (CastleTvProvider.cs3, 2026-11-28): the CNC
                // donation manager stores its dialog Activity ONLY via
                // DonationManager.setActivity(context) in load(), as a
                // safe `as? AppCompatActivity` cast into a WeakReference;
                // with a non-Activity context the cast yields null, the
                // reference is never set, and checkAndShow() returns at
                // once (no dialog, no crash, no stats fetch). The same
                // load() call is the funnel for every load path
                // (loadAllOnline/Local, loadSinglePlugin), so starving
                // it here covers all of them; MainActivity keeps passing
                // the Activity (its loadAll* calls also need it for
                // getExternalFilesDir), and loadPlugin derives the
                // application context itself.
                // Fallback for plugins that NEED the Activity: a sweep
                // of all 834 live .cs3 dexes found 30 plugins whose
                // load() hard-casts the context (`context as
                // AppCompatActivity`, first statement or later — e.g.
                // zzikozz WiflixPlugin, 9 CNC plugins); those throw
                // ClassCastException on the application context and
                // would otherwise fail to load (load_failed). On exactly
                // that exception — and no other — drop whatever the
                // failed attempt registered (same three blocks
                // unloadPlugin uses, plus VideoClickActions, so the
                // retry cannot double-register a MainAPI) and retry
                // once with the original context. A second throw falls
                // through to the catch below as load_failed, as today.
                // Plugins that safe-cast (`as?`, 51 dexes) load fine
                // with a null stored activity — their settings screen
                // null-checks it (verified: PlavioHD, CineVood).
                // (repo fix §3) Bound plugin load() to ~30 s so one bad
                // plugin cannot hold the per-file Mutex forever.
                // withTimeoutOrNull contains the kill: on timeout it
                // returns null, and the explicit TimeoutException throw
                // below is caught by the outer catch and mapped to
                // load_failed with this detail (never rethrown), so the
                // boot scan and other callers keep their Triple contract.
                // TimeoutException (java.util.concurrent) is used because
                // kotlinx TimeoutCancellationException's constructor is
                // internal in this coroutines version and cannot be
                // constructed; it is also deliberately NOT a
                // CancellationException, so no caller can mistake this
                // load timeout for coroutine cancellation. A load() that
                // blocks without suspending cannot be pre-empted — the
                // bound bites when load() suspends/cooperates (the common
                // network case).
                // (v2.6.3 MLSBD) Allowlist exception to the
                // application-context starvation above: MLSBD's
                // own captcha solver shows an AlertDialog from
                // the context stored at load(), which can never
                // show on an application context (BadToken /
                // no window), so its feed/play stayed stuck.
                // Load ONLY MLSBDProvider (exact internalName)
                // with the real Activity when the caller passed
                // one; every other plugin keeps the starved
                // application context exactly as before. The
                // MainActivity donation-fragment backstop still
                // suppresses any donation dialog this enables.
                val activityContextPlugins = setOf(
                    "mlsbd", "movielinkbd", "cinevood", "nepu",
                    "animeworldindia", "multimovies",
                )
                fun normalizedName(raw: String?): String = (raw ?: "")
                    .lowercase()
                    .replace(Regex("[^a-z0-9]"), "")
                    .removeSuffix("provider")
                val normalizedPluginName = normalizedName(data.internalName)
                // Generic Donate/Telegram/Announcer suppression
                // for EVERY provider (PopupGuard): every plugin
                // except the captcha-solver allowlist above loads
                // with a sanitized wrapper whose
                // applicationContext is a delegating dummy
                // Application (not the real one). An announcer /
                // donation module in ANY plugin (proven shape:
                // com.allforu.Announcer.init(context) in
                // MicroTV/HindiDrama registering Application
                // lifecycle callbacks, then showing a Telegram/
                // Donate AlertDialog from getMainPage) therefore
                // never receives the Activity and its
                // registration is swallowed, while resources/
                // prefs/files/services delegate to the real app
                // context, so registration, feed, search,
                // details and loadLinks are unchanged. The
                // captcha allowlist keeps the real Activity
                // exactly as before; CNC/Phisher/Raghav donation
                // starvation is subsumed (still no Activity at
                // load, CommonActivity gate + fragment backstop
                // behind it).
                val captchaActivityLoad =
                    normalizedPluginName in activityContextPlugins &&
                        context is Activity
                val loadContext = if (captchaActivityLoad) {
                    EngineLogger.log(
                        "load",
                        "plugin ${data.internalName} loaded with Activity context (own captcha solver allowlist)",
                    )
                    context
                } else {
                    PopupGuard.sanitizedLoadContext(context.applicationContext)
                }
                val loadFinished = withTimeoutOrNull(30_000) {
                    try {
                        pluginInstance.load(loadContext)
                    } catch (e: ClassCastException) {
                        // Hard-cast load() plugins (30 proven
                        // dexes, incl. 9 CNC) still retry once
                        // with the real context so registration
                        // never breaks; the dummy Application
                        // satisfies an
                        // `applicationContext as Application`
                        // cast, so a ClassCast here is a hard
                        // Activity cast. A donation/announcer
                        // module in such a plugin then holds the
                        // Activity, so the MainActivity fragment
                        // backstop (class/tag/content signals)
                        // and the CommonActivity gate are the
                        // layers that suppress its popup.
                        APIHolder.apis.filter { api -> api.sourcePlugin == filePath }.forEach {
                            removePluginMapping(it)
                        }
                        APIHolder.allProviders.withLock {
                            APIHolder.allProviders.removeAll { provider -> provider.sourcePlugin == filePath }
                        }
                        extractorApis.withLock {
                            extractorApis.removeAll { provider -> provider.sourcePlugin == filePath }
                        }
                        VideoClickActionHolder.allVideoClickActions.withLock {
                            VideoClickActionHolder.allVideoClickActions.removeAll { action -> action.sourcePlugin == filePath }
                        }
                        EngineLogger.log(
                            "load",
                            "plugin ${data.internalName} hard-casts load context to Activity, retrying load() with it"
                        )
                        pluginInstance.load(context)
                    }
                    true
                } ?: false
                if (!loadFinished) throw TimeoutException("plugin load() timed out after 30 s")
            } else {
                val loadFinished = withTimeoutOrNull(30_000) {
                    pluginInstance.load()
                    true
                } ?: false
                if (!loadFinished) throw TimeoutException("plugin load() timed out after 30 s")
            }
            // (v0.2.6) NOTE: the catch below also covers this load()
            // call, not just loadClass(): a NoClassDefFoundError
            // thrown while the plugin's own load() runs (e.g. its
            // provider class resolves a missing host type during
            // verification) lands here as load_class_missing with
            // the missing class in lastLoadDetail.
            // (v0.2.1-g) Apply MainAPI.init() / clone-site overrides to the
            // freshly registered APIs (APIHolder.initAll was never called).
            // (scaling) Only this file's new APIs — initAll()
            // re-ran init() on every loaded API per load.
            initNewApis(filePath)
            // (v0.2.1-j) Persist the PluginData ONLY after a successful
            // load. The old code persisted before load() ran, leaving a
            // stored-but-unloaded record when load() threw.
            setPluginData(data.copy(version = version))
            Log.i(TAG, "Loaded plugin ${data.internalName} successfully")
            // (v2.6.2) API count on every load: a zero here is
            // either a plugin-only plugin or deferred
            // registration waiting on afterPluginsLoadedEvent —
            // the next log line (event fired / zero-API repair)
            // tells which, instead of a bare provider_not_found.
            EngineLogger.log(
                "load",
                "loaded ${data.internalName} v$version apis=${apiCountFor(filePath)}",
            )
            loadFailureByFile.remove(filePath)
            lastLoadError = null
            lastLoadDetail = null
            currentlyLoading = null
            Triple(true, null, null)
        } catch (e: Throwable) {
            // (v0.2.2) Map the failure to a stable code so the UI can say
            // WHY the plugin did not load, instead of a silent false.
            lastLoadError = when (e) {
                is SecurityException -> "dex_writable"
                is ClassNotFoundException -> "load_class_missing"
                is NoClassDefFoundError -> "load_class_missing"
                else -> "load_failed"
            }
            // (v0.2.6) FORENSIC DETAIL: for the two class-missing
            // failures the exception message IS the missing class's
            // binary name (NoClassDefFoundError) or the class that
            // could not be found (ClassNotFoundException) — that
            // name is what the next screenshot must show. For any
            // other failure keep "<SimpleName>: <message>" (capped,
            // single-line) so the row/toast stays readable. The
            // EngineLogger line carries the full forensics: file
            // size / SHA-256 / magic / plugin class name.
            lastLoadDetail = when (e) {
                is ClassNotFoundException,
                is NoClassDefFoundError -> e.message?.takeIf { it.isNotBlank() }
                    ?: pluginClassName
                    ?: e.javaClass.simpleName
                else -> "${e.javaClass.simpleName}: ${e.message ?: "no message"}"
                    .replace('\n', ' ').take(200)
            }
            val fileSha by lazy { try { sha256(file) } catch (_: Throwable) { "?" } }
            EngineLogger.log(
                "load",
                "load failed ${data.internalName}: $lastLoadError detail=${lastLoadDetail} " +
                    "pluginClass=$pluginClassName size=${file.length()} sha=$fileSha magic=${fileMagicHex(file)}"
            )
            Log.e(TAG, "Failed to load $file: ${Log.getStackTraceString(e)}")
            lastError = "Failed to load plugin $fileName"
            recordLoadFailure(filePath, lastLoadError, lastLoadDetail)
            // (v2.6.2) A load that threw after insertion left the
            // instance in `plugins` (containsKey = "loaded")
            // with zero/partial APIs — sticky, never retried.
            // Remove its maps + partial registrations so the
            // next attempt really reloads.
            cleanupFailedLoad(filePath, pluginInstanceRef)
            // (v0.2.7) The file is NOT deleted on failure any more
            // (see readPluginManifest): deleting it raced concurrent
            // loads of the same file and produced the empty
            // DexPathList. The next test re-downloads fresh.
            // (v0.2.9) Fix G: a failed reload used to leave a STALE
            // PluginData record: the stored record still points at this
            // file, but the file on disk is now the NEW version that just
            // failed to load, and the old version was already evicted
            // (and its bytes overwritten on disk by the download). The
            // boot scan would retry the broken file forever while the UI
            // showed the provider as installed. The previous file cannot
            // be re-loaded (its bytes are gone), so delete the stale
            // record when the old version was evicted, or when the
            // failure proves the file itself can never load
            // (load_class_missing / dex_writable). A merely transient
            // load() failure keeps its record for the next retry.
            if (evictedOldVersion || lastLoadError == "load_class_missing" || lastLoadError == "dex_writable") {
                try {
                    deletePluginData(data)
                    EngineLogger.log(
                        "load",
                        "deleted stale record for ${data.internalName} after failed load ($lastLoadError)"
                    )
                } catch (_: Throwable) {
                }
            }
            currentlyLoading = null
            Triple(false, lastLoadError, lastLoadDetail)
        }
    }

    // (repo fix §3) Suspend: beforeUnload() is bounded (~30 s, see
    // below) so one bad plugin cannot hold the per-file Mutex — or a
    // repo delete — forever. All callers are suspend (loadPlugin,
    // deletePlugin, removeRepository, the providerSetOn unload job).
    suspend fun unloadPlugin(absolutePath: String) {
        Log.i(TAG, "Unloading plugin: $absolutePath")
        val plugin = plugins[absolutePath]
        if (plugin == null) {
            Log.w(TAG, "Couldn't find plugin $absolutePath")
            return
        }

        try {
            // (repo fix §3) Bound to ~30 s: runInterruptible interrupts
            // the thread on timeout, so a beforeUnload() that blocks
            // gets interrupted instead of stalling the caller forever.
            // A timeout logs and the unload proceeds — the plugin is
            // being dropped either way.
            val finished = withTimeoutOrNull(30_000) {
                runInterruptible { plugin.beforeUnload() }
                true
            } ?: false
            if (!finished) {
                EngineLogger.log("load", "beforeUnload timed out $absolutePath after 30 s")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to run beforeUnload $absolutePath: ${Log.getStackTraceString(e)}")
        }

        // remove all registered apis
        APIHolder.apis.filter { api -> api.sourcePlugin == plugin.filename }.forEach {
            removePluginMapping(it)
        }

        APIHolder.allProviders.withLock {
            APIHolder.allProviders.removeAll { provider -> provider.sourcePlugin == plugin.filename }
        }

        extractorApis.withLock {
            extractorApis.removeAll { provider -> provider.sourcePlugin == plugin.filename }
        }

        VideoClickActionHolder.allVideoClickActions.withLock {
            VideoClickActionHolder.allVideoClickActions.removeAll { action -> action.sourcePlugin == plugin.filename }
        }

        synchronized(classLoaders) {
            classLoaders.values.removeIf { v -> v == plugin }
        }

        synchronized(plugins) {
            plugins.remove(absolutePath)
        }

        synchronized(urlPlugins) {
            urlPlugins.values.removeIf { v -> v == plugin }
        }
    }

    /**
     * Spits out a unique and safe filename based on name.
     * Used for repo folders (using repo url) and plugin file names (using internalName)
     * */
    fun getPluginSanitizedFileName(name: String): String {
        return sanitizeFilename(
            name,
            true
        ) + "." + name.hashCode()
    }

    /**
     * This should not be changed as it is used to also detect if a plugin is installed!
     **/
    fun getPluginPath(
        context: Context,
        internalName: String,
        repositoryUrl: String
    ): File {
        val folderName = getPluginSanitizedFileName(repositoryUrl) // Guaranteed unique
        val fileName = getPluginSanitizedFileName(internalName)
        return File("${context.filesDir}/${ONLINE_PLUGINS_FOLDER}/${folderName}/$fileName.cs3")
    }

    suspend fun downloadPlugin(
        activity: Activity,
        pluginUrl: String,
        pluginHash: String?,
        internalName: String,
        repositoryUrl: String,
        loadPlugin: Boolean,
        expectedFileSize: Long? = null,
    ): Boolean {
        return downloadPluginDetailed(
            activity, pluginUrl, pluginHash, internalName, repositoryUrl, loadPlugin, expectedFileSize
        ).first
    }

    /**
     * (v0.2.4) Typed download+load: the success flag together with the
     * exact failure code (null on success), so callers use the code from
     * this call instead of reading the process-wide lastDownloadError /
     * lastLoadError slots after the fact. Same codes downloadPlugin
     * already set on those slots (http_<code> | timeout |
     * download_failed | download_empty | hash_mismatch | download_io |
     * dex_writable | load_class_missing | load_no_manifest |
     * load_failed). The Boolean downloadPlugin overloads above delegate
     * here, so behaviour for existing callers is unchanged.
     * (v0.2.6) Now a Triple: the third value is the forensic detail
     * (null on success) — for load_class_missing the missing class
     * name, for download errors the typed detail. expectedFileSize
     * is the repo manifest's SitePlugin.fileSize, checked by the
     * downloader when present (see downloadPluginToFile).
     */
    suspend fun downloadPluginDetailed(
        activity: Activity,
        pluginUrl: String,
        pluginHash: String?,
        internalName: String,
        repositoryUrl: String,
        loadPlugin: Boolean,
        expectedFileSize: Long? = null,
        // (repo fix §2) Progress + phase callbacks for the toggle's
        // background load: onProgress(downloadedBytes, totalBytes?) as
        // the .cs3 arrives; onPhase("loading") when the download is done
        // and the dex load starts. Null for callers that show no
        // progress (health probe, test, update check).
        onProgress: ((downloadedBytes: Long, totalBytes: Long?) -> Unit)? = null,
        onPhase: ((phase: String) -> Unit)? = null,
    ): Triple<Boolean, String?, String?> {
        val file = getPluginPath(activity, internalName, repositoryUrl)
        return downloadPluginDetailed(activity, pluginUrl, pluginHash, internalName, file, loadPlugin, expectedFileSize, onProgress, onPhase)
    }

    suspend fun downloadPlugin(
        activity: Activity,
        pluginUrl: String,
        pluginHash: String?,
        internalName: String,
        file: File,
        loadPlugin: Boolean,
        expectedFileSize: Long? = null,
    ): Boolean {
        return downloadPluginDetailed(
            activity, pluginUrl, pluginHash, internalName, file, loadPlugin, expectedFileSize
        ).first
    }

    suspend fun downloadPluginDetailed(
        activity: Activity,
        pluginUrl: String,
        pluginHash: String?,
        internalName: String,
        file: File,
        loadPlugin: Boolean,
        expectedFileSize: Long? = null,
        onProgress: ((downloadedBytes: Long, totalBytes: Long?) -> Unit)? = null,
        onPhase: ((phase: String) -> Unit)? = null,
    ): Triple<Boolean, String?, String?> {
        // (seeall-hang) A previous hung download/load of this
        // file was abandoned and is still running detached
        // (possibly still writing the .part): fail fast
        // instead of racing it. The abandoned op itself never
        // re-enters here, so no self-quarantine.
        if (isQuarantined(file.absolutePath)) {
            val detail =
                "previous download/load of $internalName still running " +
                    "after timeout; retry quarantined until it finishes"
            lastDownloadError = "timeout"
            EngineLogger.log("download", "download quarantined $internalName: $detail")
            return Triple(false, "timeout", detail)
        }
        // (scaling) Bound concurrent .cs3 downloads process-
        // wide (see pluginDownloadGate); queued callers hold
        // no file lock yet, so a queued duplicate re-checks
        // already-current inside the lock and skips.
        // (seeall-hang) Bounded acquisition + abandonment-
        // bounded use, as the dex gate: a hung download/load
        // releases its permit instead of deadlocking every
        // later toggle/update. An abandoned download may
        // still invoke onProgress/onPhase late; both are
        // progress hints, never state.
        return pluginDownloadGate.withPermitTimeout(
            label = "download",
            filePath = file.absolutePath,
            acquireTimeoutMs = DOWNLOAD_GATE_ACQUIRE_TIMEOUT_MS,
            useTimeoutMs = DOWNLOAD_GATE_USE_TIMEOUT_MS,
            onTimeout = { phase ->
                lastDownloadError = "timeout"
                Triple(
                    false, "timeout",
                    "plugin download gate $phase timed out for $internalName",
                )
            },
        ) {
            // (v0.2.7) Hold the per-file lock across the whole
            // download+load: no other load of this file (boot scan,
            // health probe, another test) can interleave, and no load
            // can delete the file out from under another load.
            withPluginFileLock(
                file,
                onTimeout = {
                    lastDownloadError = "timeout"
                    Triple(
                        false, "timeout",
                        "plugin file lock acquisition timed out for $internalName",
                    )
                },
            ) {
                downloadPluginDetailedLocked(activity, pluginUrl, pluginHash, internalName, file, loadPlugin, expectedFileSize, onProgress, onPhase)
            }
        }
    }

    private suspend fun downloadPluginDetailedLocked(
        activity: Activity,
        pluginUrl: String,
        pluginHash: String?,
        internalName: String,
        file: File,
        loadPlugin: Boolean,
        expectedFileSize: Long? = null,
        onProgress: ((downloadedBytes: Long, totalBytes: Long?) -> Unit)? = null,
        onPhase: ((phase: String) -> Unit)? = null,
    ): Triple<Boolean, String?, String?> {
        try {
            // Already-current recheck inside the per-file lock:
            // a queued duplicate (background load job vs
            // foreground ensure) must not re-download and
            // re-load the identical .cs3 the first caller just
            // installed. Hash equality is the proof.
            if (loadPlugin && !pluginHash.isNullOrBlank() && file.exists() &&
                plugins.containsKey(file.absolutePath) &&
                try { sha256(file) == pluginHash } catch (_: Throwable) { false }
            ) {
                EngineLogger.log("download", "plugin already current, skip re-download $internalName")
                return Triple(true, null, null)
            }
            Log.d(TAG, "Downloading plugin: $pluginUrl to ${file.absolutePath}")
            // The plugin file needs to be salted with the repository url hash as to allow multiple repositories with the same internal plugin names
            // (v0.2.2) Typed result: the exact failure code is kept in
            // lastDownloadError instead of collapsing to false.
            val downloaded = downloadPluginToFile(activity, pluginUrl, file, pluginHash, expectedFileSize, onProgress)
            val newFile = when (downloaded) {
                is RepositoryManager.PluginDownloadResult.Ok -> downloaded.file
                is RepositoryManager.PluginDownloadResult.Err -> {
                    lastDownloadError = downloaded.code
                    EngineLogger.log("download", "downloadPlugin failed $internalName: ${downloaded.code} — ${downloaded.detail}")
                    return Triple(false, downloaded.code, downloaded.detail)
                }
            }
            lastDownloadError = null
            // (v0.2.7) deleteAllOatFiles used to run here, between
            // the download and the load — an extra filesystem
            // mutation on the plugin tree inside the window, which
            // upstream never does (it only runs on app-version
            // change). ART already invalidates a stale oat when the
            // dex changes, so the call is removed from this path.

            val data = PluginData(
                internalName,
                pluginUrl,
                true,
                newFile.absolutePath,
                PLUGIN_VERSION_NOT_SET
            )

            return if (loadPlugin) {
                // (v0.2.1-k) Do NOT unload the old version here: loadPlugin
                // unloads it itself, only after the new plugin has been
                // constructed from the new file (see loadPlugin).
                // (v0.2.7) loadPlugin returns its own (ok, code,
                // detail) — the process-wide slots are no longer
                // read for a result (a concurrent load of another
                // plugin could overwrite them).
                // (repo fix §2) The download is done: the dex load
                // starts now.
                try { onPhase?.invoke("loading") } catch (_: Exception) { }
                val (ok, loadCode, loadDetail) = loadPlugin(
                    activity,
                    newFile,
                    data
                )
                // (v2.6.2 StreamPlay) Deferred registration:
                // fire after every successful download+load,
                // before the caller checks/expands APIs.
                if (ok) {
                    fireAfterPluginsLoadedEvent("download-load:$internalName")
                }
                Triple(ok, if (ok) null else (loadCode ?: "load_failed"), if (ok) null else loadDetail)
            } else {
                setPluginData(data)
                Triple(true, null, null)
            }
        } catch (e: CancellationException) {
            // (v0.2.4) Never launder a cancellation into
            // "download_failed": a withTimeout kill must propagate as
            // TimeoutCancellationException to the caller.
            throw e
        } catch (e: Exception) {
            lastDownloadError = "download_failed"
            EngineLogger.log("download", "downloadPlugin threw $internalName: ${e.javaClass.simpleName} ${ZaynLogRedactor.redactText(e.message)}")
            logError(e)
            return Triple(false, "download_failed", "${e.javaClass.simpleName}: ${e.message ?: "no message"}")
        }
    }

    suspend fun deletePlugin(file: File): Boolean {
        val list =
            (getPluginsLocal() + getPluginsOnline()).filter { it.filePath == file.absolutePath }

        return try {
            if (File(file.absolutePath).delete()) {
                unloadPlugin(file.absolutePath)
                list.forEach { deletePluginData(it) }
                return true
            }
            false
        } catch (e: Exception) {
            false
        }
    }

}

