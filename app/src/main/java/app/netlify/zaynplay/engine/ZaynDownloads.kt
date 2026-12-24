package app.netlify.zaynplay.engine

import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase C downloads (engine-design.md §5.7, E22–E25).
 *
 * Upstream DownloadManager (2,154 lines) is NOT vendored: it drags R,
 * Toast, MainActivity, RepoLinkGenerator, QualityDataHelper, M3u8Helper2
 * and a foreground service with it. This class implements the same
 * bridge contract with OkHttp directly:
 * - direct file downloads with HTTP Range resume,
 * - HLS: playlist + segments downloaded, local .m3u8 rewritten to the
 *   local segment files (AES-128 key + init map downloaded too),
 * - pause / resume / cancel / retry / delete via a job map + metadata in DataStore,
 * - progress push events throttled to ~2/s,
 * - wifiOnly + dlQuality enforced from settings.
 *
 * Files download into the app's own external Downloads folder
 * (<external-files>/Download/Zayn Play) — writable without any storage
 * permission, and pause/resume/HLS segments keep working exactly as
 * before. (v2.1.33) A finished DIRECT file is then published to the
 * phone's public Download/Zayn Play folder via MediaStore (Android
 * 10+, no permission needed for the app's own files) and the app copy
 * is removed; the entry's path becomes the content URI. HLS downloads
 * stay in the app folder: a playlist + segment folder cannot be
 * played back from MediaStore content URIs (relative segment names
 * do not resolve), so publishing them would break offline play.
 * Pre-Android-10 and publish failures keep the app-folder copy —
 * the download is still done and playable, never lost.
 * Notification channel is Zayn Play branded
 * (app.netlify.zaynplay.downloads); no cloudstream3.* id anywhere.
 *
 * (v1.0.16 P10) Unified versioned download contract (CONTRACT_VERSION):
 * every download event and every downloads() item carries the same shape
 * — v, downloadId (+ id alias), mediaId, title, poster, type,
 * providerName, status, progressPct (+ pct alias, -1 when the total is
 * unknown), downloadedBytes, totalBytes (-1 when unknown), downloadSpeed
 * (bytes/s, 0 when not measurable), sizeMB (finished file size, legacy),
 * path, contentUri (FileProvider URI when the file exists), error /
 * errorDetail, updatedAt, addedAt. No percentage is ever invented when
 * the total is unknown (master rule): the list shows MB downloaded only.
 * Concurrency is capped at MAX_CONCURRENT; further starts stay visibly
 * queued and are pumped when a slot frees. Stale downloading/queued
 * entries left by a killed process are reconciled to paused on start.
 */
class ZaynDownloads(
    context: Context,
    private val store: EngineStore,
    private val onEvent: (type: String, data: JSONObject) -> Unit,
) {
    // (ultimate opt) Application context only: holding the Activity
    // pinned the whole view hierarchy across recreates. All uses
    // (cacheDir, services, resolver, NEW_TASK intents) are app-safe.
    private val context: Context = context.applicationContext
    companion object {
        const val CHANNEL_ID = "app.netlify.zaynplay.downloads"
        /** (v1.0.16 P10-07) Version of the unified download contract. */
        const val CONTRACT_VERSION = 1
        /** (v1.0.16 P10-08) Default max simultaneous downloads;
            the rest queue. (v2.5.1) The parallelDownloads setting
            (CloudStream parallelDownloads) overrides it live. */
        const val MAX_CONCURRENT = 2
        /** (repo-fix-3 B5) Orphan-sweep recursion bounds: max depth
            below a top-level entry, and max total entries sized in
            one sweep. The download tree is shallow (per-download
            dirs + HLS segment files); the caps only stop a
            pathological tree from recursing unboundedly. Hitting a
            cap undercounts the advisory orphanBytes — orphanSweep
            never deletes anything. */
        private const val ORPHAN_SWEEP_MAX_DEPTH = 8
        private const val ORPHAN_SWEEP_MAX_ENTRIES = 10_000
        /** (v2.11.4 F13) HLS bounds: segment-count cap and
         * identity-manifest write debounce (see downloadHls). */
        private const val MAX_HLS_SEGMENTS = 20_000
        private const val MANIFEST_DEBOUNCE_MS = 2_000L
        private const val MANIFEST_BATCH_SEGMENTS = 32
        /** (v2.1.29 E-19) Foreground-service notification id. */
        const val FGS_NOTIFICATION_ID = 3099

        /** (v2.9.0 F9) Canonical download identity: provider +
         * content path (host/title independent) + season/episode.
         * The old id hashed title+page URL+episodeData, so a
         * healed/localised title or a provider host change
         * minted a duplicate download of the same content, and
         * two providers sharing title+URL collided. */
        fun canonicalDownloadId(
            providerName: String,
            mediaUrl: String,
            season: Int?,
            episode: Int?,
            episodeUrl: String?,
        ): String {
            val base = ZaynLibrary.canonicalContentKey(
                episodeUrl?.takeIf { it.isNotBlank() } ?: mediaUrl,
                providerName,
            )
            val input = base + "|s" + (season ?: -1) + "e" + (episode ?: -1)
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(Charsets.UTF_8))
            return "dl-" + digest.joinToString("") { "%02x".format(it) }
                .take(16)
        }

        /** Identity of a stored row, from its own fields. */
        fun rowCanonicalId(entry: JSONObject): String? {
            val provider = entry.str("providerName", "")
            val media = entry.str("mediaId", "")
                .takeIf { it.isNotBlank() && it != "null" }
                ?: entry.str("episodeUrl", "")
                    .takeIf { it.isNotBlank() && it != "null" }
                ?: return null
            if (provider.isBlank()) return null
            return canonicalDownloadId(
                provider,
                media,
                if (entry.has("season") && !entry.isNull("season")) {
                    entry.optInt("season")
                } else null,
                if (entry.has("episode") && !entry.isNull("episode")) {
                    entry.optInt("episode")
                } else null,
                null,
            )
        }

        /** (v2.1.29 E-19) Notification the FGS shows; reuses the
         * download progress title/text/pct. */
        fun buildFgsNotification(
            context: Context, title: String, text: String, pct: Int,
        ): android.app.Notification {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            val pi = launch?.let {
                android.app.PendingIntent.getActivity(
                    context, 0, it,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                        android.app.PendingIntent.FLAG_IMMUTABLE,
                )
            }
            // The channel must exist for the system to show the
            // mandatory FGS notification; it is never used to post
            // alert notifications (v2.8.2).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
                        as android.app.NotificationManager
                    if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                        nm.createNotificationChannel(
                            android.app.NotificationChannel(
                                CHANNEL_ID, "Zayn Play downloads",
                                android.app.NotificationManager.IMPORTANCE_LOW,
                            ),
                        )
                    }
                } catch (e: Exception) { }
            }
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle("Zayn Play — $title")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            if (pi != null) builder.setContentIntent(pi)
            builder.setProgress(100, pct.coerceIn(0, 100), pct < 0)
            return builder.build()
        }
    }

    // (v2.1.28 Fix 3) Handler: a download job throw must mark the
    // download failed (its own try/catch), never kill the process.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO +
            kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
                EngineLogger.log("downloads", "download job threw ${t.javaClass.simpleName}: ${t.message}")
            },
    )
    private val jobs = ConcurrentHashMap<String, Job>()

    // (v2.1.38) Monotonic queue order: season episodes queued in the
    // same millisecond must still download E1, E2, E3… in order
    // (addedAt ties made pump order arbitrary).
    private val queueSeqCounter =
        java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())

    /** (v1.0.16 P10-15) In-flight OkHttp calls per download, so a pause /
        cancel can interrupt blocking I/O immediately instead of waiting
        for the current chunk/segment to finish. */
    // (v2.1.29 E-04) Concurrent set per download (was plain MutableList).
    private val activeCalls = ConcurrentHashMap<String, MutableSet<Call>>()

    // (v2.1.29 E-20) Launch lock + per-download generation: pause/cancel/
    // delete bump the generation so a stale job can never write status,
    // resurrect a row, or remove a newer job from the map.
    private val launchLock = Any()

    /** (v2.5.1 owner) CloudStream parallelDownloads setting,
        read live so a change applies to the next pump/start. */
    private fun maxConcurrent(): Int =
        store.getSettingString("parallelDownloads", "2").toIntOrNull()
            ?.coerceIn(1, 4) ?: MAX_CONCURRENT
    private val generations = ConcurrentHashMap<String, Long>()
    private fun generationOf(id: String): Long = generations[id] ?: 0L
    private fun bumpGeneration(id: String): Long =
        generations.merge(id, 1L) { a, b -> a + b } ?: 1L

    // (v2.1.29 E-55) Last persisted status+pct per download.
    private val lastStatusWrite = ConcurrentHashMap<String, String>()

    /** (v1.0.16 P10-05) Live byte counters per download, persisted into
        the entry on each throttled progress write. */
    private data class DlProgress(
        var downloadedBytes: Long = 0L,
        var totalBytes: Long = -1L,
        // (v2.1.43) HLS total is measured-estimated (segment average /
        // variant bandwidth x duration) until the last segment lands;
        // the UI shows it with "~" so it never reads as exact.
        var totalEstimated: Boolean = false,
        var speedBps: Long = 0L,
        var updatedAt: Long = 0L,
        var lastBytes: Long = 0L,
        var lastMs: Long = 0L,
    )

    private val progressStates = ConcurrentHashMap<String, DlProgress>()

    init {
        // (v2.8.2) No alert notifications and no notification
        // channel: progress is in-app; only the mandatory
        // foreground-service notification object remains.
        // (v1.0.16 P10-08) A killed process leaves downloading/queued
        // rows with no job behind them; they can never progress, so they
        // become paused (resumable) instead of stuck forever.
        reconcileStale()
    }

    /** (v1.0.16 P10-08) downloading/queued entries with no live job. */
    fun reconcileStale() {
        val map = store.readJsonMap(EngineStore.KEY_DOWNLOADS)
        val keys = map.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val entry = map.optJSONObject(id) ?: continue
            val st = entry.str("status")
            if ((st == "downloading" || st == "queued") && jobs[id] == null) {
                entry.put("status", "paused")
                entry.put("updatedAt", System.currentTimeMillis())
                store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, entry)
            }
        }
    }

    /** (v1.0.16 P10-07) The ONE download item/event shape. `entry` is a
        stored downloads row; the returned object carries every contract
        field plus the V1.0.14 aliases (id/pct/progressPct/error/
        providerName/sizeMB/path) so old readers keep working. */
    fun downloadItem(entry: JSONObject): JSONObject {
        val id = entry.str("id")
        val path = entry.str("path", "")
        // (v1.0.18 P16-13) A row whose file was deleted outside the app
        // is not "done" — flag it so the Downloads screen offers
        // re-download instead of Open (C-15 re-detects on start()).
        val status = entry.str("status", "")
        val fileMissing = (status == "done" || status == "paused") &&
            path.isNotBlank() && !pathExists(path)
        // (v2.1.29 E-42) Live counters only while actually downloading;
        // terminal rows show stored values and zero speed.
        val prog = if (status == "downloading" || status == "queued") progressStates[id] else null
        val downloadedBytes = prog?.downloadedBytes ?: entry.optLong("downloadedBytes", 0L)
        val totalBytes = prog?.totalBytes ?: entry.optLong("totalBytes", -1L)
        val speedBps = if (status == "downloading") {
            prog?.speedBps ?: entry.optLong("downloadSpeed", 0L)
        } else 0L
        // (v2.1.43 download fix) Never surface a negative %: old HLS
        // rows stored -1 forever. When real bytes + a total are known
        // the % is derived from them; done is 100; otherwise the
        // stored value is clamped at 0.
        val storedPct = entry.optInt("progressPct", 0)
        val pct = when {
            status == "done" -> 100
            totalBytes > 0 && downloadedBytes > 0 ->
                ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
            else -> storedPct.coerceIn(0, 100)
        }
        val totalEstimated = prog?.totalEstimated ?: entry.optBoolean("totalEstimated", false)
        // (v1.0.16) episodeUrl is stored as JSONObject.NULL when absent,
        // and optString() would render that as the literal "null" — treat
        // blank/"null" as missing at every step of the fallback chain.
        fun nonNullStr(key: String): String? =
            entry.str(key, "").takeIf { it.isNotBlank() && it != "null" }
        val mediaId = nonNullStr("mediaId") ?: nonNullStr("episodeUrl") ?: entry.str("url", "")
        val contentUri = contentUriFor(path)
        return JSONObject()
            .put("v", CONTRACT_VERSION)
            .put("downloadId", id)
            .put("id", id)
            .put("mediaId", mediaId)
            .put("title", entry.str("title"))
            .put("type", entry.str("type", "movie"))
            .put("poster", entry.str("poster", ""))
            .put("status", entry.str("status"))
            .put("progressPct", pct)
            .put("pct", pct)
            .put("downloadedBytes", downloadedBytes)
            .put("totalBytes", totalBytes)
            .put("totalEstimated", totalEstimated && status != "done")
            .put("downloadSpeed", speedBps)
            .put("error", if (entry.str("status") == "failed") entry.str("error", "download_failed") else entry.str("error", ""))
            .put("errorDetail", entry.str("errorDetail", ""))
            .put("providerName", entry.str("providerName", ""))
            .put("sizeMB", entry.optDouble("sizeMB", 0.0))
            .put("path", path)
            .put("contentUri", contentUri ?: JSONObject.NULL)
            .put("fileMissing", fileMissing)
            .put("updatedAt", entry.optLong("updatedAt", 0L))
            .put("addedAt", entry.optLong("addedAt", 0L))
            // (v2.1.38) Episode/season grouping + chosen server/quality,
            // so Downloads can say exactly what each row is.
            .put("groupTitle", entry.str("groupTitle", ""))
            .put("season", if (entry.has("season") && !entry.isNull("season")) entry.optInt("season") else JSONObject.NULL)
            .put("episode", if (entry.has("episode") && !entry.isNull("episode")) entry.optInt("episode") else JSONObject.NULL)
            .put("episodeName", entry.str("episodeName", ""))
            .put("source", entry.str("source", ""))
            .put("quality", entry.optInt("quality", 0))
            .put("queueSeq", entry.optLong("queueSeq", entry.optLong("addedAt", 0L)))
    }

    /** (v1.0.16 P10-07) Content URI for a downloaded file, via the
        FileProvider already declared in the manifest (authority
        app.netlify.zaynplay.provider); null when there is no file yet. */
    fun contentUriFor(path: String): String? {
        if (path.isBlank()) return null
        // (v2.1.33) Published downloads already ARE content URIs.
        if (isPublicUri(path)) return if (publicSize(path) >= 0) path else null
        val f = File(path)
        if (!f.exists()) return null
        return try {
            FileProvider.getUriForFile(context, "app.netlify.zaynplay.provider", f).toString()
        } catch (e: Exception) {
            null
        }
    }

    /** (v2.1.33) A finished direct download published to the phone's
        public Download/Zayn Play folder is stored as its MediaStore
        content URI in `path`. */
    fun isPublicUri(path: String): Boolean = path.startsWith("content://")

    /** Real size of a published download, or -1 when it is gone
        (deleted outside the app / row no longer ours). */
    fun publicSize(uriStr: String): Long {
        return try {
            context.contentResolver.query(
                Uri.parse(uriStr),
                arrayOf(MediaStore.MediaColumns.SIZE), null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L } ?: -1L
        } catch (e: Exception) {
            -1L
        }
    }

    /** Existence for either storage kind (app file or public URI). */
    fun pathExists(path: String): Boolean =
        if (isPublicUri(path)) publicSize(path) >= 0 else File(path).exists()

    /**
     * (v2.1.33) Publish a finished direct file to the phone's public
     * Download/Zayn Play folder via MediaStore (Android 10+; the app
     * needs no storage permission for its own files there — same
     * mechanism ZaynBackup already uses). The copy is size-verified
     * before the caller removes the app-folder original. Returns the
     * content URI, or null when publishing is unavailable/failed —
     * the caller then keeps the app copy, so a download is never
     * lost to a publish failure.
     */
    fun publishToPublicDownloads(title: String, file: File): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        if (!file.exists() || file.length() <= 0) return null
        val ext = file.extension.lowercase().ifBlank { "mp4" }
        val mime = when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            "ts" -> "video/mp2t"
            "mp3" -> "audio/mpeg"
            "aac" -> "audio/aac"
            else -> "video/mp4"
        }
        val displayName = sanitizeFilename(title.ifBlank { "video" }).ifBlank { "video" } + "." + ext
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Zayn Play/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (e: Exception) {
            null
        } ?: return null
        return try {
            val copied = resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out, 256 * 1024) }
            } ?: throw java.io.IOException("Could not open the Download folder file")
            if (copied != file.length()) {
                throw java.io.IOException("Published copy size mismatch")
            }
            val done = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, done, null, null)
            EngineLogger.log("download", "published $displayName ($copied bytes) to Download/Zayn Play")
            uri.toString()
        } catch (e: Exception) {
            EngineLogger.log("download", "publish failed, keeping app copy: ${e.message}")
            try { resolver.delete(uri, null, null) } catch (_: Exception) {}
            null
        }
    }

    /** (v2.9.0 F9) Re-key inactive rows onto the canonical id.
     * Active jobs keep their id (jobs/files are keyed by it);
     * start() reuses them by identity instead. A partial file
     * is renamed with the row; when the rename fails the old
     * id stands so resume never breaks. Duplicates merge:
     * done/active/newest wins. */
    private fun migrateDownloadIds() {
        try {
            val map = store.readJsonMap(EngineStore.KEY_DOWNLOADS)
            val keys = map.keys().asSequence().toList()
            for (k in keys) {
                if (jobs.containsKey(k)) continue
                val entry = store.mapEntry(EngineStore.KEY_DOWNLOADS, k)
                    ?: continue
                val canonical = rowCanonicalId(entry) ?: continue
                if (canonical == k) continue
                val clash = store.mapEntry(EngineStore.KEY_DOWNLOADS, canonical)
                if (clash != null) {
                    val keepNew = entry.str("status") == "done" &&
                        clash.str("status") != "done" ||
                        entry.optLong("updatedAt", 0L) >
                        clash.optLong("updatedAt", 0L)
                    if (!keepNew) {
                        store.removeMapEntry(EngineStore.KEY_DOWNLOADS, k)
                        continue
                    }
                    if (jobs.containsKey(canonical)) continue
                    store.removeMapEntry(EngineStore.KEY_DOWNLOADS, canonical)
                }
                // Rename the partial/finished app-folder file base.
                val title = sanitizeFilename(entry.str("title", "video"))
                val oldBase = File(downloadDir(), "$title-$k")
                val newBase = File(downloadDir(), "$title-$canonical")
                var renameOk = true
                for (suffix in listOf("", ".part", ".mp4", ".mkv", ".m3u8")) {
                    val from = File(oldBase.path + suffix)
                    if (!from.exists()) continue
                    val to = File(newBase.path + suffix)
                    if (to.exists() || !from.renameTo(to)) {
                        renameOk = false
                    } else if (entry.str("path", "") == from.absolutePath) {
                        entry.put("path", to.absolutePath)
                    }
                }
                if (!renameOk) continue
                entry.put("id", canonical)
                store.putMapEntry(EngineStore.KEY_DOWNLOADS, canonical, entry)
                store.removeMapEntry(EngineStore.KEY_DOWNLOADS, k)
                progressStates.remove(k)?.let { progressStates[canonical] = it }
            }
        } catch (e: Exception) {
            EngineLogger.log("download", "id migration failed ${e.javaClass.simpleName}")
        }
    }

    fun downloads(): JSONObject {
        migrateDownloadIds()
        val map = store.readJsonMap(EngineStore.KEY_DOWNLOADS)
        val entries = mutableListOf<JSONObject>()
        val keys = map.keys()
        while (keys.hasNext()) {
            val entry = map.optJSONObject(keys.next()) ?: continue
            entries.add(entry)
        }
        // (v2.1.38) Queue order first (season episodes in order).
        entries.sortWith(
            compareBy(
                { it.optLong("queueSeq", it.optLong("addedAt", 0L)) },
                { it.optLong("addedAt", 0L) },
            ),
        )
        val arr = JSONArray()
        entries.forEach { arr.put(downloadItem(it)) }
        return JSONObject().put("items", arr)
    }

    /** (v1.0.16 P10-06) Real storage figures for the download dir's
        filesystem (StatFs — never a hardcoded pair of numbers). */
    fun storageInfo(): JSONObject {
        val dir = downloadDir()
        return try {
            val stat = StatFs(dir.absolutePath)
            val total = stat.totalBytes
            val free = stat.freeBytes
            // (v2.1.29 E-42) usedBytes is the whole filesystem — label
            // it honestly and add the downloads folder's own bytes.
            var downloadsBytes = 0L
            dir.listFiles()?.forEach { f ->
                downloadsBytes += if (f.isFile) f.length() else {
                    f.walkTopDown().take(10000).filter { it.isFile }.sumOf { it.length() }
                }
            }
            // (v2.1.33) Published downloads live in the public
            // Download/Zayn Play folder — count their real sizes too.
            val rows = store.readJsonMap(EngineStore.KEY_DOWNLOADS)
            val rowKeys = rows.keys()
            while (rowKeys.hasNext()) {
                val p = rows.optJSONObject(rowKeys.next())?.str("path", "") ?: ""
                if (isPublicUri(p)) {
                    val s = publicSize(p)
                    if (s > 0) downloadsBytes += s
                }
            }
            JSONObject()
                .put("v", CONTRACT_VERSION)
                .put("totalBytes", total)
                .put("freeBytes", free)
                .put("usedBytes", (total - free).coerceAtLeast(0L))
                .put("usedScope", "filesystem")
                .put("downloadsBytes", downloadsBytes)
                // (v2.1.33) Clean folder label for the Downloads
                // screen instead of the long app-private path.
                .put("path", "Download/Zayn Play")
        } catch (e: Exception) {
            JSONObject()
                .put("v", CONTRACT_VERSION)
                .put("totalBytes", -1L)
                .put("freeBytes", -1L)
                .put("usedBytes", -1L)
                .put("path", "Download/Zayn Play")
        }
    }

    /**
     * (v1.0.18 P16-13) Free bytes on the download filesystem, for the
     * start() quota check (ZaynEngine.downloadStart refuses before any
     * byte is written when free space is below MIN_FREE_BYTES).
     */
    fun freeBytes(): Long {
        return try {
            StatFs(downloadDir().absolutePath).freeBytes
        } catch (e: Exception) {
            -1L
        }
    }

    /**
     * (v1.0.18 P16-13) Orphan sweep. Two directions, neither deletes
     * anything by itself:
     * - deadRows: download rows whose files are gone (the file was
     *   deleted outside the app). The row stays; the UI shows
     *   fileMissing and offers re-download.
     * - orphanFiles: files/dirs in the download folder with NO row
     *   (restore dropped the rows in V1.0.17, or a partial download
     *   lost its row). Only these are deletable via orphanDelete —
     *   never a paused download's partial file, which HAS a row.
     */
    fun orphanSweep(): JSONObject {
        val dir = downloadDir()
        val map = store.readJsonMap(EngineStore.KEY_DOWNLOADS)
        val knownPaths = mutableSetOf<String>()
        val deadRows = JSONArray()
        val keys = map.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val entry = map.optJSONObject(id) ?: continue
            val path = entry.str("path", "")
            if (path.isNotBlank()) {
                // (v2.1.33) Published downloads are content URIs in
                // the public Download folder — never app-dir orphans;
                // only the dead-row check applies to them.
                if (!isPublicUri(path)) {
                    knownPaths += File(path).absolutePath
                    // An HLS row points at playlist.m3u8 inside its dir.
                    File(path).parentFile?.let { knownPaths += it.absolutePath }
                }
                val st = entry.str("status", "")
                if ((st == "done" || st == "paused") && !pathExists(path)) {
                    deadRows.put(JSONObject().put("id", id).put("title", entry.str("title", "")))
                }
            }
        }
        val orphanFiles = JSONArray()
        var orphanBytes = 0L
        // (repo-fix-3 B5) Bounded recursion: depth cap + visited-entry
        // cap, symlinks never followed. A huge HLS tree or a symlink
        // loop used to recurse unboundedly (a loop recursed to
        // StackOverflowError). Caps only undercount the advisory
        // orphanBytes — orphanSweep never deletes anything.
        var orphanSizedEntries = 0
        fun dirSize(f: File, depth: Int): Long {
            if (!f.exists()) return 0
            if (orphanSizedEntries >= ORPHAN_SWEEP_MAX_ENTRIES) return 0
            orphanSizedEntries++
            if (java.nio.file.Files.isSymbolicLink(f.toPath())) return 0
            if (f.isFile) return f.length()
            if (depth >= ORPHAN_SWEEP_MAX_DEPTH) return 0
            return f.listFiles()?.sumOf { dirSize(it, depth + 1) } ?: 0
        }
        dir.listFiles()?.forEach { f ->
            if (f.absolutePath !in knownPaths) {
                val bytes = dirSize(f, 0)
                orphanBytes += bytes
                orphanFiles.put(
                    JSONObject().put("name", f.name).put("bytes", bytes)
                        .put("isDir", f.isDirectory),
                )
            }
        }
        return JSONObject()
            .put("deadRows", deadRows)
            .put("orphanFiles", orphanFiles)
            .put("orphanBytes", orphanBytes)
    }

    /**
     * Delete orphan files listed by orphanSweep (files with no row).
     * Names are matched against the download dir only — a name that is
     * not a direct child of the download dir is refused.
     */
    fun orphanDelete(names: JSONArray): JSONObject {
        val dir = downloadDir()
        var deleted = 0
        var freedBytes = 0L
        // (audit W7-11) Shared entry counter for the bounded dirSize
        // below — the same ORPHAN_SWEEP caps as orphanSweep.
        var orphanDeleteSizedEntries = 0
        for (i in 0 until names.length()) {
            val name = names.str(i, "")
            if (name.isBlank() || name.contains("/") || name.contains("..")) continue
            val f = File(dir, name)
            if (!f.exists()) continue
            // (audit W7-11) Bounded exactly like orphanSweep (repo-fix-3
            // B5): depth cap + visited-entry cap, symlinks never
            // followed. This copy used to recurse unboundedly — a
            // symlink loop hit StackOverflowError. The caps only
            // undercount the advisory freedBytes; orphanDelete deletes
            // by name, never by size.
            fun dirSize(x: File, depth: Int): Long {
                if (!x.exists()) return 0
                if (orphanDeleteSizedEntries >= ORPHAN_SWEEP_MAX_ENTRIES) return 0
                orphanDeleteSizedEntries++
                if (java.nio.file.Files.isSymbolicLink(x.toPath())) return 0
                if (x.isFile) return x.length()
                if (depth >= ORPHAN_SWEEP_MAX_DEPTH) return 0
                return x.listFiles()?.sumOf { dirSize(it, depth + 1) } ?: 0
            }
            val bytes = dirSize(f, 0)
            val ok = try {
                if (f.isDirectory) f.deleteRecursively() else f.delete()
            } catch (e: Exception) {
                false
            }
            if (ok) {
                deleted++
                freedBytes += bytes
            }
        }
        return JSONObject().put("deleted", deleted).put("freedBytes", freedBytes)
    }

    fun downloadDir(): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "Download")
        return File(base, "Zayn Play").apply { mkdirs() }
    }

    /** (v2.1.29) wifiOnly gate for resume/retry/pump, not just start. */
    private fun wifiBlocked(): Boolean =
        store.getSettingBoolean("wifiOnly", false) && !isWifi()

    private fun isWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    /**
     * Start a download for a resolved link. Returns the download id, or
     * null when wifiOnly blocks it (the caller turns that into an error).
     * When MAX_CONCURRENT downloads are already running the entry stays
     * visibly queued and is pumped when a slot frees (P10-08).
     */
    fun start(
        id: String,
        link: ExtractorLink,
        title: String,
        type: String,
        poster: String,
        providerName: String,
        episodeUrl: String?,
        // (v2.1.38) Season/episode grouping metadata (optional).
        groupTitle: String = "",
        season: Int? = null,
        episode: Int? = null,
        episodeName: String = "",
    ): String? {
        if (store.getSettingBoolean("wifiOnly", false) && !isWifi()) return null
        // (v2.9.0 F9) Same content under a pre-F9 id: reuse that
        // row (and its partial file) instead of duplicating.
        val identityId = canonicalDownloadId(
            providerName, episodeUrl ?: link.url, season, episode, episodeUrl,
        )
        val effectiveId = if (store.mapEntry(EngineStore.KEY_DOWNLOADS, id) != null) {
            id
        } else {
            val map = store.readJsonMap(EngineStore.KEY_DOWNLOADS)
            var found: String? = null
            val ks = map.keys()
            while (ks.hasNext() && found == null) {
                val k = ks.next()
                val row = map.optJSONObject(k) ?: continue
                if (rowCanonicalId(row) == identityId) found = k
            }
            found ?: id
        }
        @Suppress("NAME_SHADOWING")
        val id = effectiveId
        val existing = store.mapEntry(EngineStore.KEY_DOWNLOADS, id)
        // (v0.2.11) C-15: a "done" entry whose file was deleted outside
        // the app is not done — fall through and re-download it.
        if (existing != null && existing.str("status") == "done") {
            val donePath = existing.str("path", "")
            if (donePath.isNotBlank() && pathExists(donePath)) return id
        }
        // (audit W5-D4) Double-tap start: when a live job already runs
        // for this id, do NOT rewrite the entry back to `queued` — the
        // first job keeps running, and the rewrite only flashed
        // "Queued" and reset the speed accounting (progressStates).
        // Return the existing job's id: the caller's contract
        // ({id, queued:true}) is unchanged, and the second tap is a
        // no-op instead of a competing start.
        if (existing != null && jobs.containsKey(id)) {
            val st = existing.str("status")
            if (st == "downloading" || st == "queued") return id
        }
        // (v2.1.29 E-21) Partial bound to URL+quality: a different link
        // must never resume onto the old partial (corrupt mix).
        val linkChanged = existing != null &&
            (existing.str("url", "") != link.url ||
                existing.optInt("quality", 0) != link.quality)
        if (linkChanged && existing != null) {
            deleteFilesFor(existing)
            progressStates.remove(id)
        }
        val safeTitle = sanitizeFilename(title.ifBlank { "video" })
        val now = System.currentTimeMillis()
        val entry = JSONObject()
            .put("id", id)
            .put("title", title)
            .put("type", type)
            .put("poster", poster)
            .put("status", "queued")
            .put("progressPct", if (linkChanged) 0 else existing?.optInt("progressPct", 0) ?: 0)
            .put("downloadedBytes", if (linkChanged) 0L else existing?.optLong("downloadedBytes", 0L) ?: 0L)
            .put("totalBytes", if (linkChanged) -1L else existing?.optLong("totalBytes", -1L) ?: -1L)
            .put("downloadSpeed", 0L)
            .put("sizeMB", if (linkChanged) 0.0 else existing?.optDouble("sizeMB", 0.0) ?: 0.0)
            .put("path", if (linkChanged) "" else existing?.str("path", "") ?: "")
            .put("url", link.url)
            .put("source", link.source)
            .put("providerName", providerName)
            .put("mediaId", episodeUrl ?: link.url)
            .put("episodeUrl", episodeUrl ?: JSONObject.NULL)
            .put("quality", link.quality)
            .put("isM3u8", link.isM3u8)
            .put("isDash", link.isDash)
            .put("linkType", link.type.name)
            .put("referer", link.referer)
            .put("headers", JSONObject(link.headers))
            .put("addedAt", existing?.optLong("addedAt", now) ?: now)
            .put("updatedAt", now)
            // (v2.1.38) Keep original queue place on resume/retry;
            // new rows take the next sequence (season order).
            .put(
                "queueSeq",
                existing?.optLong("queueSeq", 0L)?.takeIf { it > 0L }
                    ?: queueSeqCounter.incrementAndGet(),
            )
            .put("groupTitle", groupTitle.ifBlank { existing?.str("groupTitle", "") ?: "" })
            .put("season", season ?: existing?.let {
                if (it.has("season") && !it.isNull("season")) it.optInt("season") else null
            } ?: JSONObject.NULL)
            .put("episode", episode ?: existing?.let {
                if (it.has("episode") && !it.isNull("episode")) it.optInt("episode") else null
            } ?: JSONObject.NULL)
            .put("episodeName", episodeName.ifBlank { existing?.str("episodeName", "") ?: "" })
        store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, entry)
        progressStates[id] = DlProgress(
            downloadedBytes = entry.optLong("downloadedBytes", 0L),
            totalBytes = entry.optLong("totalBytes", -1L),
            updatedAt = now,
            lastBytes = entry.optLong("downloadedBytes", 0L),
            lastMs = now,
        )
        maybeLaunch(id)
        return id
    }

    /** (v1.0.16 P10-08) Launch a queued entry when a slot is free;
        otherwise it stays queued (visible, not lost). */
    private fun maybeLaunch(id: String) {
        // (v2.1.29) wifiOnly: blocked stays paused, honestly labelled.
        if (wifiBlocked()) {
            val entry = store.mapEntry(EngineStore.KEY_DOWNLOADS, id) ?: return
            entry.put("status", "paused")
                .put("errorDetail", "Waiting for Wi-Fi (Wi-Fi only is on)")
                .put("updatedAt", System.currentTimeMillis())
            store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, entry)
            pushProgress(id, "paused")
            return
        }
        synchronized(launchLock) {
            if (jobs.containsKey(id)) return
            if (jobs.size >= maxConcurrent()) return
            launchFromEntryLocked(id)
        }
    }

    /** (v2.1.29 E-19) FGS on while any download job is active. */
    private fun updateFgs(title: String = "Zayn Play", pct: Int = -1) {
        if (jobs.isEmpty()) {
            ZaynDownloadService.stop(context)
        } else {
            val firstId = jobs.keys.firstOrNull()
            val entry = firstId?.let { store.mapEntry(EngineStore.KEY_DOWNLOADS, it) }
            val t = entry?.str("title", title) ?: title
            val p = entry?.optInt("progressPct", pct) ?: pct
            ZaynDownloadService.start(
                context, t,
                "Downloading…" + if (p >= 0) " $p%" else "", p,
            )
        }
    }

    /** (v1.0.16 P10-08) Pump queued entries (oldest first) into free slots. */
    private fun pumpQueue() {
        if (wifiBlocked()) return
        synchronized(launchLock) { pumpQueueLocked() }
    }

    private fun pumpQueueLocked() {
        if (jobs.size >= maxConcurrent()) return
        val map = store.readJsonMap(EngineStore.KEY_DOWNLOADS)
        val queued = mutableListOf<Pair<Long, String>>()
        val keys = map.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val entry = map.optJSONObject(id) ?: continue
            if (entry.str("status") == "queued" && jobs[id] == null) {
                // (v2.1.38) Queue sequence, not addedAt ties.
                queued += entry.optLong(
                    "queueSeq", entry.optLong("addedAt", 0L),
                ) to id
            }
        }
        queued.sortedBy { it.first }.forEach { (_, id) ->
            if (jobs.size < maxConcurrent()) launchFromEntryLocked(id)
        }
    }

    /**
     * (v1.0.16 P10-11) Rebuild a download's link from its stored metadata
     * and run it. The stored link TYPE is restored (never re-inferred from
     * the URL suffix — extensionless HLS/DASH URLs would resume down the
     * wrong path as a plain .mp4). Used by resume, retry and the queue pump.
     */
    private fun launchFromEntryLocked(id: String) {
        if (jobs.containsKey(id)) return
        if (wifiBlocked()) return
        val entry = store.mapEntry(EngineStore.KEY_DOWNLOADS, id) ?: return
        val url = entry.str("url")
        if (url.isBlank()) {
            // (v2.1.29 E-06) Imported rows have no URL (stripped): honest
            // paused state instead of a silently stuck queue row.
            entry.put("status", "paused")
                .put("errorDetail", "Download link not in backup — download again")
                .put("updatedAt", System.currentTimeMillis())
            store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, entry)
            return
        }
        val headersObj = entry.optJSONObject("headers")
        val headers = mutableMapOf<String, String>()
        if (headersObj != null) {
            val hk = headersObj.keys()
            while (hk.hasNext()) {
                val k = hk.next()
                headers[k] = headersObj.str(k)
            }
        }
        val storedType = try {
            ExtractorLinkType.valueOf(entry.str("linkType", ""))
        } catch (e: Exception) {
            null
        }
        val fileBase = File(downloadDir(), "${sanitizeFilename(entry.str("title", "video"))}-$id")
        entry.put("status", "queued")
        entry.put("updatedAt", System.currentTimeMillis())
        store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, entry)
        val gen = bumpGeneration(id)
        jobs[id] = scope.launch {
            val link = com.lagradost.cloudstream3.utils.newExtractorLink(
                entry.str("source", "Zayn Play"),
                entry.str("title", "video"),
                url,
                storedType,
            ) {
                referer = entry.str("referer", "")
                quality = entry.optInt("quality", 0)
                this.headers = headers
            }
            runDownload(id, gen, entry, link, fileBase)
        }
    }

    private suspend fun runDownload(
        id: String,
        gen: Long,
        entry: JSONObject,
        link: ExtractorLink,
        fileBase: File,
    ) {
        setStatus(id, "downloading", entry.optInt("progressPct", 0))
        updateFgs(entry.str("title", "Zayn Play"), entry.optInt("progressPct", 0))
        try {
            // (v2.1.29 E-21) DASH refused honestly, never saved as .mp4.
            if (link.isDash || link.type == ExtractorLinkType.DASH ||
                link.url.substringBefore("?").endsWith(".mpd", ignoreCase = true)
            ) {
                throw IllegalStateException("DASH downloads are not supported")
            }
            val (rawPath, sizeMB) = if (link.isM3u8) {
                downloadHls(id, link, fileBase)
            } else {
                downloadFile(id, link, fileBase)
            }
            // (v2.1.33) Finished DIRECT file → publish to the phone's
            // public Download/Zayn Play folder, then remove the app
            // copy. HLS stays in the app folder (segment folder
            // cannot play from MediaStore URIs). Publish failure
            // keeps the app copy — download still done, never lost.
            var path = rawPath
            if (!link.isM3u8 && gen == generationOf(id)) {
                val published = publishToPublicDownloads(entry.str("title", "video"), File(rawPath))
                if (published != null) {
                    if (gen == generationOf(id) &&
                        store.mapEntry(EngineStore.KEY_DOWNLOADS, id) != null
                    ) {
                        File(rawPath).delete()
                        path = published
                    } else {
                        // Deleted while publishing: remove the public
                        // copy too, never resurrect the row.
                        try {
                            context.contentResolver.delete(Uri.parse(published), null, null)
                        } catch (_: Exception) {}
                        return
                    }
                }
            }
            // (v2.1.29 E-12/E-20) Deleted/stale generation: never
            // resurrect the row; drop the just-downloaded files.
            if (gen != generationOf(id)) return
            val cur = store.mapEntry(EngineStore.KEY_DOWNLOADS, id)
            if (cur == null) {
                deleteFilesFor(JSONObject().put("path", path))
                return
            }
            val prog = progressStates[id]
            cur.put("status", "done")
                .put("progressPct", 100)
                .put("downloadedBytes", prog?.downloadedBytes ?: (sizeMB * 1048576.0).toLong())
                .put("totalBytes", prog?.let { if (it.totalBytes > 0) it.totalBytes else (sizeMB * 1048576.0).toLong() } ?: (sizeMB * 1048576.0).toLong())
                .put("downloadSpeed", 0L)
                .put("sizeMB", sizeMB)
                .put("path", path)
                .put("publicUri", if (isPublicUri(path)) path else "")
                .put("updatedAt", System.currentTimeMillis())
            store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, cur)
            notify(id, cur.str("title"), "Download complete", 100, done = true)
            onEvent("downloadDone", downloadItem(cur))
            EngineLogger.log("download", "done $id $sizeMB MB")
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (gen == generationOf(id)) markPaused(id, entry)
            throw e
        } catch (e: Exception) {
            // (v1.0.16 P10-15) A pause/cancel interrupts blocking OkHttp I/O
            // with an IOException, not a CancellationException — but the
            // coroutine itself is cancelled, so this is a pause, not a
            // failure. Never report a user pause as a failed download.
            if (!currentCoroutineContext().isActive) {
                if (gen == generationOf(id)) markPaused(id, entry)
                throw kotlinx.coroutines.CancellationException("paused")
            }
            if (gen != generationOf(id)) return
            // (v1.0.16 P10-03) A delete that already removed the row must
            // not resurrect it as "failed".
            val cur = store.mapEntry(EngineStore.KEY_DOWNLOADS, id)
            if (cur == null) throw e
            val (friendly, raw) = friendlyError(e)
            cur.put("status", "failed").put("error", friendly).put("errorDetail", raw)
            cur.put("downloadSpeed", 0L)
            cur.put("updatedAt", System.currentTimeMillis())
            // Persist byte counters so a retry resumes from the partial file.
            progressStates[id]?.let {
                cur.put("downloadedBytes", it.downloadedBytes)
                cur.put("totalBytes", it.totalBytes)
            }
            store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, cur)
            notify(id, cur.str("title"), "Download failed", cur.optInt("progressPct", 0))
            onEvent("downloadFailed", downloadItem(cur).put("code", "download_failed"))
            EngineLogger.log("download", "failed $id $raw")
        } catch (e: Throwable) {
            // (v2.11.2 F13) An Error (OOM in decode/segment work,
            // NoClassDefFoundError from a plugin extractor) used
            // to kill the job with the row stuck "downloading"
            // forever. Mark it failed honestly, same transition
            // as an Exception; the queue pump in finally runs.
            if (gen == generationOf(id)) {
                try {
                    val cur = store.mapEntry(EngineStore.KEY_DOWNLOADS, id)
                    if (cur != null) {
                        cur.put("status", "failed")
                            .put("error", "Couldn't download — try again")
                            .put(
                                "errorDetail",
                                ZaynLogRedactor.redactText(
                                    "${e.javaClass.simpleName}: ${e.message}",
                                ),
                            )
                            .put("downloadSpeed", 0L)
                            .put("updatedAt", System.currentTimeMillis())
                        progressStates[id]?.let {
                            cur.put("downloadedBytes", it.downloadedBytes)
                            cur.put("totalBytes", it.totalBytes)
                        }
                        store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, cur)
                        notify(id, cur.str("title"), "Download failed", cur.optInt("progressPct", 0))
                        onEvent(
                            "downloadFailed",
                            downloadItem(cur).put("code", "download_failed"),
                        )
                    }
                } catch (_: Throwable) {
                }
            }
            EngineLogger.log(
                "download",
                "failed $id ${e.javaClass.simpleName} (Error)",
            )
        } finally {
            // (v2.1.29 E-20) Identity-checked removal: a stale job never
            // removes a newer job for the same id.
            synchronized(launchLock) {
                if (gen == generationOf(id)) {
                    jobs.remove(id)
                    activeCalls.remove(id)
                    lastPushMsById.remove(id)
                    lastStatusWrite.remove(id)
                    // (v2.1.29 E-42) Terminal: clear live counters unless
                    // paused (resume keeps its byte accounting).
                    val st = store.mapEntry(EngineStore.KEY_DOWNLOADS, id)
                        ?.str("status", "") ?: ""
                    if (st != "paused" && st != "downloading" && st != "queued") {
                        progressStates.remove(id)
                    }
                }
            }
            // (v2.1.29 regression sweep) Pump BEFORE updateFgs: if
            // this was the last active job and a queued download
            // exists, stopping the FGS first then starting the queued
            // job from the background can be rejected on Android 12+,
            // leaving it unprotected. Pumped job keeps the FGS alive.
            pumpQueue()
            updateFgs()
        }
    }

    /** (v1.0.16 P10-15) Shared pause bookkeeping: keep the partial file +
        metadata, never resurrect a deleted row. */
    private fun markPaused(id: String, entry: JSONObject) {
        val cur = store.mapEntry(EngineStore.KEY_DOWNLOADS, id) ?: return
        progressStates[id]?.let {
            cur.put("downloadedBytes", it.downloadedBytes)
            cur.put("totalBytes", it.totalBytes)
            cur.put("downloadSpeed", 0L)
        }
        cur.put("status", "paused")
        cur.put("updatedAt", System.currentTimeMillis())
        store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, cur)
        notify(id, cur.str("title"), "Download paused", cur.optInt("progressPct", 0))
        pushProgress(id, "paused")
    }

    /**
     * (v1.0.16 P10-16) Friendly on-screen message for a download failure;
     * the raw exception text is the second value (kept in the log and in
     * errorDetail, never shown as the headline). Never invent a cause:
     * anything unrecognised stays generic.
     */
    fun friendlyError(e: Exception): Pair<String, String> {
        val raw = ZaynLogRedactor.redactText("${e.javaClass.simpleName}: ${e.message}")
        val msg = e.message ?: ""
        val friendly = when {
            msg.contains("HTTP 403") -> "This server blocked the download (403)"
            msg.contains("HTTP 404") -> "File not found on the server (404)"
            msg.contains("HTTP 429") -> "The server is rate-limiting downloads — try again later"
            msg.contains("HTTP 5") -> "The server failed the download — try again later"
            msg.contains("No space left") || msg.contains("ENOSPC") -> "Not enough storage space"
            e is java.net.SocketTimeoutException -> "Download timed out — check the connection"
            e is java.net.UnknownHostException || e is java.net.ConnectException -> "Couldn't download — check the connection"
            msg.contains("DASH") -> "DASH downloads are not supported"
            msg.contains("live HLS") -> "Live streams cannot be downloaded"
            msg.contains("byte-range HLS") -> "This stream uses byte-range segments and cannot be downloaded"
            msg.contains("separate-audio HLS") -> "This stream has separate audio and cannot be downloaded"
            msg.contains("Not enough storage") -> "Not enough storage space"
            e is java.io.IOException && msg.contains("Canceled") -> "Download stopped"
            else -> "Couldn't download — try again"
        }
        return friendly to raw
    }

    private fun setStatus(id: String, status: String, pct: Int) {
        // (v2.1.29 E-55) Persist only on status/% change.
        val stamp = "$status|$pct"
        if (status == "downloading" && lastStatusWrite[id] == stamp) {
            pushProgress(id, status)
            return
        }
        lastStatusWrite[id] = stamp
        val entry = store.mapEntry(EngineStore.KEY_DOWNLOADS, id) ?: return
        entry.put("status", status).put("progressPct", pct)
        progressStates[id]?.let {
            entry.put("downloadedBytes", it.downloadedBytes)
            entry.put("totalBytes", it.totalBytes)
            entry.put("totalEstimated", it.totalEstimated)
            entry.put("downloadSpeed", it.speedBps)
            entry.put("updatedAt", System.currentTimeMillis())
        }
        store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, entry)
        pushProgress(id, status)
    }

    /** (v1.0.16 P10-05) Speed = bytes written since the last report /
        elapsed wall time. Never derived from the % bar. */
    private fun noteBytes(id: String, downloadedBytes: Long, totalBytes: Long, totalEstimated: Boolean = false) {
        val now = System.currentTimeMillis()
        val st = progressStates.getOrPut(id) { DlProgress() }
        if (st.lastMs > 0 && now > st.lastMs) {
            val dtSec = (now - st.lastMs) / 1000.0
            if (dtSec >= 0.25) {
                val delta = (downloadedBytes - st.lastBytes).coerceAtLeast(0L)
                st.speedBps = (delta / dtSec).toLong()
                st.lastBytes = downloadedBytes
                st.lastMs = now
            }
        } else {
            st.lastBytes = downloadedBytes
            st.lastMs = now
        }
        st.downloadedBytes = downloadedBytes
        st.totalBytes = totalBytes
        st.totalEstimated = totalEstimated
        st.updatedAt = now
    }

    /** (audit W5-D6) Per-download last-push stamps for the ~2/s
        progress throttle. One shared var let a second concurrent
        download (MAX_CONCURRENT = 2) suppress the first's progress
        inside the 500 ms window, so each row updated at ~1/s instead
        of ~2/s. Entries are dropped when the job ends (runDownload
        finally) and on cancel/delete. */
    private val lastPushMsById = ConcurrentHashMap<String, Long>()

    private fun pushProgress(id: String, status: String) {
        val now = System.currentTimeMillis()
        if (status == "downloading") {
            val last = lastPushMsById[id] ?: 0L
            if (now - last < 500) return
            lastPushMsById[id] = now
        }
        val entry = store.mapEntry(EngineStore.KEY_DOWNLOADS, id) ?: return
        onEvent("downloadProgress", downloadItem(entry))
    }

    private fun notify(id: String, title: String, text: String, pct: Int, done: Boolean = false) {
        // (v2.8.2) In-app progress only — no system alert
        // notification is posted (POST_NOTIFICATIONS removed).
        // While downloading, keep the mandatory foreground-service
        // notification current; terminal states need nothing here
        // (the Downloads screen shows the real state).
        if (!done) {
            try { updateFgs(title, pct) } catch (e: Exception) { }
        }
    }

    /** (v2.1.43 audit) Download HTTP client: a clone of the shared
     * baseClient (same dispatcher/pool/cache/DNS) with a 45 s read
     * timeout. The shared client sets no timeouts, so OkHttp's 10 s
     * read default killed any segment/file whose server paused
     * mid-body for longer than that — one slow segment failed the
     * whole download. Cloned per call from the CURRENT baseClient so
     * a Secure-DNS re-init is never pinned to a stale client. */
    private fun downloadClient(): okhttp3.OkHttpClient =
        app.baseClient.newBuilder()
            // (v2.2.7) Strip the Cloudflare killer like the
            // probe/player clients: a download segment answering
            // a bare CF 403 used to block in a WebView solve /
            // cookie replay instead of failing or flowing, and
            // for CNC mirror links it intercepted the plugin's
            // own bypass headers (CloudStream parity).
            .apply {
                interceptors().removeAll {
                    it is com.lagradost.cloudstream3.network.CloudflareKiller
                }
            }
            // (v2.3.0) No shared http_cache for downloads either:
            // a FORCE_CACHE error page must never be served as a
            // segment/manifest (see ZaynPlayer.playerHttpClient).
            .cache(null)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()

    private fun trackCall(id: String, call: Call) {
        activeCalls.computeIfAbsent(id) { ConcurrentHashMap.newKeySet() }.add(call)
    }

    private fun cancelCalls(id: String) {
        activeCalls.remove(id)?.toList()?.forEach { call ->
            try {
                call.cancel()
            } catch (e: Exception) {
            }
        }
    }

    private suspend fun downloadFile(
        id: String,
        link: ExtractorLink,
        fileBase: File,
    ): Pair<String, Double> = withContext(Dispatchers.IO) {
        // (v2.1.29 E-21) Real extension from the URL; an existing partial
        // with a known extension wins so resume keeps its file.
        val knownExts = listOf("mp4", "mkv", "webm", "mov", "avi", "ts", "m4v", "mp3", "aac")
        val urlExt = link.url.substringBefore("?").substringBefore("#")
            .substringAfterLast(".", "").lowercase()
        val ext = if (urlExt in knownExts) urlExt else "mp4"
        val existingPartial = knownExts
            .map { File(fileBase.parentFile, fileBase.name + "." + it) }
            .filter { it.exists() && it.length() > 0 }
            .maxByOrNull { it.length() }
        val outFile = existingPartial ?: File(fileBase.parentFile, fileBase.name + "." + ext)
        var attempt = 0
        while (true) {
            attempt++
            val downloaded = if (outFile.exists()) outFile.length() else 0L
            val request = Request.Builder()
                .url(link.url)
                .apply {
                    ZaynHeaderManager.headersFor(link).forEach { (k, v) -> header(k, v) }
                    if (downloaded > 0) header("Range", "bytes=$downloaded-")
                }
                .build()
            val call = downloadClient().newCall(request)
            trackCall(id, call)
            val response = call.execute()
            // (v2.1.29 E-21) 416 with a partial = already complete.
            if (response.code == 416 && downloaded > 0) {
                val total416 = response.header("Content-Range")
                    ?.substringAfter("*/")?.trim()?.toLongOrNull()
                response.close()
                // (phase2) 416 without a total is not proof of
                // completeness (resource may have shrunk): only a
                // parsed total equal to the partial completes.
                if (total416 != null && total416 == downloaded) {
                    noteBytes(id, downloaded, downloaded)
                    return@withContext outFile.absolutePath to (downloaded / 1048576.0)
                }
                if (attempt >= 2) throw IllegalStateException("HTTP 416")
                outFile.delete()
                continue
            }
            if (!response.isSuccessful && response.code != 206) {
                response.close()
                throw IllegalStateException("HTTP ${response.code}")
            }
            // (v2.1.29 E-21) Verify Content-Range start == resume offset;
            // a lying 206 restarts from zero once instead of corrupting.
            if (downloaded > 0 && response.code == 206) {
                val rangeStart = response.header("Content-Range")
                    ?.substringAfter("bytes ", "")?.substringBefore("-")
                    ?.trim()?.toLongOrNull()
                // (final-opt) A 206 without a parseable Content-Range
                // start is not proof the body begins at the resume
                // offset: appending it could splice two different
                // byte ranges into one corrupt file. Restart from
                // zero once, exactly like a mismatched start.
                if (rangeStart != downloaded) {
                    response.close()
                    if (attempt >= 2) throw IllegalStateException("bad Content-Range")
                    outFile.delete()
                    continue
                }
            }
            val result = response.use {
                val effectiveDownloaded = if (downloaded > 0 && response.code != 206) 0L else downloaded
                var total = (response.header("Content-Length")?.toLongOrNull() ?: -1L)
                    .let { if (it < 0) -1L else it + effectiveDownloaded }
                if (total <= 0) {
                    // (v2.1.43 download fix) Chunked responses carry no
                    // Content-Length, which used to pin the row at
                    // -1% with no total MB. Probe the real size
                    // (HEAD, then a 1-byte Range) before streaming.
                    total = probeTotalBytes(id, link)
                }
                // (v2.1.29 E-21) Quota vs known total.
                if (total > 0) {
                    val free = freeBytes()
                    if (free in 0 until (total - effectiveDownloaded)) {
                        throw IllegalStateException("Not enough storage space")
                    }
                }
                val body = response.body ?: throw IllegalStateException("empty body")
                var written = effectiveDownloaded
                var lastReport = System.currentTimeMillis()
                noteBytes(id, written, total)
                RandomAccessFile(outFile, "rw").use { raf ->
                    if (effectiveDownloaded == 0L) raf.setLength(0)
                    raf.seek(effectiveDownloaded)
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            raf.write(buf, 0, n)
                            written += n
                            // (v2.1.43 audit) Never stream unbounded past
                            // a known total: a server sending far more
                            // than its declared/probed size (wrong file,
                            // endless body) used to fill storage while
                            // the row sat past 100%. 2% margin absorbs
                            // a slightly-off probed total. The partial
                            // stays on disk; a retry re-checks it via
                            // the 416 path instead of trusting it.
                            if (total > 0 && written > total + total / 50) {
                                throw IllegalStateException(
                                    "download exceeded expected size ($written > $total bytes)",
                                )
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 500) {
                                lastReport = now
                                noteBytes(id, written, total)
                                val pct = if (total > 0) ((written * 100) / total).toInt().coerceIn(0, 100) else 0
                                setStatus(id, "downloading", pct)
                                notify(id, fileBase.name, "Downloading… " + if (pct >= 0) "$pct%" else "", pct)
                            }
                        }
                    }
                }
                // (phase2) Final completeness gate: a clean-FIN
                // short body / short 206 must not become a corrupt
                // "done" file. Partial stays for resume.
                if (total > 0 && written != total) {
                    throw IOException("truncated download ($written of $total bytes)")
                }
                outFile.absolutePath to (written / 1048576.0)
            }
            return@withContext result
        }
        @Suppress("UNREACHABLE_CODE")
        throw IllegalStateException("download failed")
    }


    /** (v2.1.43 download fix) Real total size for a direct file whose
     * GET response had no Content-Length: HEAD first, then a 1-byte
     * Range GET whose Content-Range carries the full size. -1 only
     * when the server truly will not say. */
    private fun probeTotalBytes(id: String, link: ExtractorLink): Long {
        fun attempt(method: String, range: Boolean): Long {
            return try {
                val request = Request.Builder()
                    .url(link.url)
                    .method(method, null)
                    .apply {
                        ZaynHeaderManager.headersFor(link).forEach { (k, v) -> header(k, v) }
                        if (range) header("Range", "bytes=0-0")
                    }
                    .build()
                val call = downloadClient().newCall(request)
                trackCall(id, call)
                call.execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) return -1L
                    val rangeTotal = resp.header("Content-Range")
                        ?.substringAfter("/")?.trim()?.toLongOrNull()
                    if (rangeTotal != null && rangeTotal > 0) return rangeTotal
                    if (!range) {
                        val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                        if (len > 0) return len
                    }
                    -1L
                }
            } catch (e: Exception) {
                -1L
            }
        }
        val head = attempt("HEAD", range = false)
        if (head > 0) return head
        return attempt("GET", range = true)
    }

    /**
     * HLS download: fetch the playlist, download every segment (plus the
     * AES key and init map when present) and write a local playlist that
     * points at the local files, so ExoPlayer can play it offline.
     * (v2.1.43 download fix) The old code hard-coded pct=-1 and
     * total=-1 for every HLS download, so the row sat at "-1%" with
     * "135 MB / -" and a dead bar for the whole download (owner
     * screenshot). Now: % is the real segments-done / total-segments,
     * total MB is estimated from measured segment sizes (or variant
     * BANDWIDTH x playlist duration when known) and flagged
     * totalEstimated so the UI shows "~"; downloaded MB counts
     * in-flight segment bytes too. Segments download 6 at a time
     * (was strictly one-by-one) so HLS downloads are far faster;
     * playlist order and resume-skip are unchanged.
     * (v1.0.16 P10-11) Resume skips segments already on disk instead of
     * re-downloading the whole playlist from scratch.
     */
    private suspend fun downloadHls(
        id: String,
        link: ExtractorLink,
        fileBase: File,
    ): Pair<String, Double> = withContext(Dispatchers.IO) {
        val dir = File(fileBase.parentFile, fileBase.name + "_hls").apply { mkdirs() }
        val playlistUrl = link.url
        val playlistText = fetchText(id, playlistUrl, link)
        // (v2.1.43 audit) Variant by the CHOSEN link quality. The old
        // pick was highest BANDWIDTH regardless of link.quality, so a
        // 420p pick silently downloaded the 1080p variant (~2 GB).
        // Now: exact RESOLUTION height first (best encode at that
        // height), else the best height at or below the pick, else
        // the lowest height above it. Quality unknown (<= 0), or no
        // variant carries a RESOLUTION: the LOWEST bandwidth variant —
        // never the highest silently. The chosen variant is logged.
        val lines = playlistText.lines()
        var mediaText = playlistText
        var mediaBase = playlistUrl.substringBeforeLast("/") + "/"
        data class HlsVariant(val url: String, val bandwidth: Long, val height: Int, val audioGroup: String? = null)
        val variants = mutableListOf<HlsVariant>()
        for (i in lines.indices) {
            val l = lines[i].trim()
            if (!l.startsWith("#EXT-X-STREAM-INF")) continue
            // [,:] anchor so AVERAGE-BANDWIDTH is never read as BANDWIDTH.
            val bw = Regex("[,:]BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val height = Regex("RESOLUTION=\\d+x(\\d+)").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            // (ultimate opt) Variant URI may follow blank/comment lines.
            var next = ""
            for (j in i + 1 until lines.size) {
                val cand = lines[j].trim()
                if (cand.isBlank() || (cand.startsWith("#") && !cand.startsWith("#EXT-X-STREAM-INF"))) continue
                if (!cand.startsWith("#")) next = cand
                break
            }
            if (next.isNotBlank()) {
                val audioGroup = Regex("AUDIO=\"([^\"]+)\"").find(l)?.groupValues?.get(1)
                variants.add(HlsVariant(next, bw, height, audioGroup))
            }
        }
        var bestBandwidth = 0L
        var variantId = "media"
        if (variants.isNotEmpty()) {
            val quality = link.quality
            // Lowest known bandwidth (unknown 0 never wins as "lowest"
            // unless every variant's bandwidth is unknown — then the
            // lowest known height, else the first variant).
            fun lowestBandwidth(): HlsVariant =
                variants.filter { it.bandwidth > 0 }.minByOrNull { it.bandwidth }
                    ?: variants.filter { it.height > 0 }.minByOrNull { it.height }
                    ?: variants.first()
            val withHeight = variants.filter { it.height > 0 }
            val chosen = when {
                quality <= 0 || withHeight.isEmpty() -> lowestBandwidth()
                else -> {
                    val exact = withHeight.filter { it.height == quality }
                    val atOrBelow = withHeight.filter { it.height <= quality }
                    when {
                        exact.isNotEmpty() -> exact.maxByOrNull { it.bandwidth }!!
                        atOrBelow.isNotEmpty() ->
                            atOrBelow.maxWithOrNull(
                                compareBy<HlsVariant> { it.height }.thenBy { it.bandwidth },
                            )!!
                        // Lowest height above the pick; at that height
                        // the smallest encode, to limit the overshoot.
                        else -> withHeight.minWithOrNull(
                            compareBy<HlsVariant> { it.height }.thenBy { it.bandwidth },
                        )!!
                    }
                }
            }
            bestBandwidth = chosen.bandwidth
            variantId = "${chosen.height}|${chosen.bandwidth}"
            EngineLogger.log(
                "download",
                "HLS variant chosen quality=$quality height=${chosen.height} bandwidth=${chosen.bandwidth} variants=${variants.size}",
            )
            // (ultimate opt) Separate-audio rendition lives in the MASTER
            // playlist; the old check scanned the variant playlist and
            // never fired, producing silent video-only downloads. Refuse
            // only when the CHOSEN variant references an audio group that
            // has its own URI rendition (muxed audio keeps working).
            val ag = chosen.audioGroup
            if (ag != null && playlistText.lines().any { line ->
                    val s = line.trim()
                    s.startsWith("#EXT-X-MEDIA:") && s.contains("TYPE=AUDIO") &&
                        s.contains("GROUP-ID=\"$ag\"") && s.contains("URI=")
                }
            ) {
                throw IllegalStateException("separate-audio HLS cannot be downloaded")
            }
            val abs = resolveUrl(mediaBase, chosen.url)
            mediaText = fetchText(id, abs, link)
            mediaBase = abs.substringBeforeLast("/") + "/"
        }
        // (v2.1.29 E-13) Refuse shapes we cannot store correctly
        // instead of writing a corrupt "done" playlist.
        if (!mediaText.contains("#EXT-X-ENDLIST")) {
            throw IllegalStateException("live HLS cannot be downloaded")
        }
        if (mediaText.contains("#EXT-X-BYTERANGE") ||
            Regex("#EXT-X-MAP:[^\\n]*BYTERANGE").containsMatchIn(mediaText)
        ) {
            throw IllegalStateException("byte-range HLS cannot be downloaded")
        }
        if (Regex("#EXT-X-MEDIA:[^\\n]*TYPE=AUDIO[^\\n]*URI=").containsMatchIn(mediaText)) {
            throw IllegalStateException("separate-audio HLS cannot be downloaded")
        }
        // ---- Parse first: every file to fetch + the local playlist
        // lines are known before any byte moves, so segments can
        // download in parallel without changing playlist order.
        data class HlsTask(
            val url: String, val file: File, val isSegment: Boolean,
            val segId: ResumeLogic.SegId,
            var etag: String? = null, var lastModified: String? = null,
            var expectedTotal: Long = -1,
            // Cached once at completion/reuse-check: recomputing
            // for every completed segment on every segment
            // completion was O(n^2) file reads+hashes under lock.
            var headTailSha: String = "",
        )
        val out = StringBuilder()
        val tasks = mutableListOf<HlsTask>()
        var segIndex = 0
        var keyIndex = 0
        var mapIndex = 0
        var totalSegments = 0
        var durationSec = 0.0
        // (phase2) Segment identity context.
        var mediaSeq = 0L
        var discSeq = 0L
        var pendingDurationMs = 0L
        var keyCtx = ""
        var mapCtx = ""
        var targetDuration = 0L
        for (raw in mediaText.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF:") -> {
                    val d = line.removePrefix("#EXTINF:")
                        .substringBefore(",").trim().toDoubleOrNull() ?: 0.0
                    durationSec += d
                    pendingDurationMs = (d * 1000).toLong()
                    out.appendLine(line)
                }
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSeq = line.substringAfter(":").trim().toLongOrNull() ?: 0L
                    out.appendLine(line)
                }
                line.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE:") -> {
                    discSeq = line.substringAfter(":").trim().toLongOrNull() ?: 0L
                    out.appendLine(line)
                }
                line == "#EXT-X-DISCONTINUITY" -> {
                    discSeq++
                    out.appendLine(line)
                }
                line.startsWith("#EXT-X-TARGETDURATION:") -> {
                    targetDuration = line.substringAfter(":").trim().toLongOrNull() ?: 0L
                    out.appendLine(line)
                }
                line.startsWith("#EXT-X-KEY") -> {
                    val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1)
                    if (uri != null) {
                        // (v2.1.29 E-13) Per-key file (rotation-safe).
                        val keyName = "key-%d.bin".format(keyIndex++)
                        val keyUrl = resolveUrl(mediaBase, uri)
                        val method = Regex("METHOD=([^,]+)").find(line)?.groupValues?.get(1) ?: ""
                        val iv = Regex("IV=([^,]+)").find(line)?.groupValues?.get(1) ?: ""
                        keyCtx = "key|$method|${ResumeLogic.originPath(keyUrl)}|$iv"
                        tasks.add(HlsTask(keyUrl, File(dir, keyName), false,
                            ResumeLogic.segIdentity(keyIndex - 1, mediaSeq, 0, discSeq, keyCtx, mapCtx, variantId, keyUrl)))
                        out.appendLine(line.replace(uri, keyName))
                    } else {
                        out.appendLine(line)
                    }
                }
                line.startsWith("#EXT-X-MAP") -> {
                    val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1)
                    if (uri != null) {
                        // (v2.1.29 E-13) Per-map file.
                        val mapExt = uri.substringBefore("?").substringAfterLast(".", "mp4")
                            .lowercase().takeIf { it in listOf("mp4", "m4s", "ts") } ?: "mp4"
                        val mapName = "init-%d.%s".format(mapIndex++, mapExt)
                        val mapUrl = resolveUrl(mediaBase, uri)
                        mapCtx = "map|${ResumeLogic.originPath(mapUrl)}"
                        tasks.add(HlsTask(mapUrl, File(dir, mapName), false,
                            ResumeLogic.segIdentity(mapIndex - 1, mediaSeq, 0, discSeq, keyCtx, mapCtx, variantId, mapUrl)))
                        out.appendLine(line.replace(uri, mapName))
                    } else {
                        out.appendLine(line)
                    }
                }
                line.isNotBlank() && !line.startsWith("#") -> {
                    // (v2.1.29 E-13) Real segment extension.
                    val segExt = line.substringBefore("?").substringAfterLast(".", "ts")
                        .lowercase().takeIf { it in listOf("ts", "m4s", "mp4", "aac", "mp3") } ?: "ts"
                    val segFile = File(dir, "seg-%05d.%s".format(segIndex, segExt))
                    val segUrl = resolveUrl(mediaBase, line)
                    tasks.add(HlsTask(segUrl, segFile, true,
                        ResumeLogic.segIdentity(segIndex, mediaSeq + segIndex, pendingDurationMs, discSeq, keyCtx, mapCtx, variantId, segUrl)))
                    out.appendLine(segFile.name)
                    segIndex++
                    totalSegments++
                }
                else -> out.appendLine(line)
            }
        }
        if (totalSegments == 0) throw IllegalStateException("empty HLS playlist")
        // (v2.11.4 F13) Segment-count cap: a hostile/broken
        // playlist with unbounded segment lines grew the task
        // list, manifest and coroutine set without limit.
        // 20,000 segments is ~11 h at 2 s/segment (~22 h at
        // 4 s) — far past any real title; resume identity of
        // playlists under the cap is unchanged.
        if (totalSegments > MAX_HLS_SEGMENTS) {
            throw IllegalStateException(
                "HLS playlist too large ($totalSegments segments)",
            )
        }

        // (phase2) Identity manifest: resume-skip/append only for
        // segments proven to be the same segment of the same encode.
        // Legacy dirs (no manifest) have unprovable identity and are
        // wiped once, never spliced into a re-resolved playlist.
        val manifestFile = File(dir, ".zayn-hls-manifest.json")
        val structureFp = ResumeLogic.sha256Hex(
            listOf(variantId, targetDuration, mediaSeq, discSeq).joinToString("|") +
                tasks.joinToString(";") { it.segId.weak } + "|endlist",
        )
        val oldManifest = try { JSONObject(manifestFile.readText()) } catch (e: Exception) { null }
        val structureSame = oldManifest?.optString("structureFp") == structureFp
        val oldByFile = HashMap<String, JSONObject>()
        oldManifest?.optJSONArray("tasks")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let {
                oldByFile[it.optString("file")] = it
            }
        }
        if (oldManifest == null) {
            dir.listFiles()?.filter { it.name != "playlist.m3u8" }?.forEach { it.delete() }
        } else {
            val keep = tasks.map { it.file.name }.toSet()
            dir.listFiles()?.filter {
                it.name != "playlist.m3u8" && it.name != manifestFile.name &&
                    it.name.removeSuffix(".part") !in keep
            }?.forEach { it.delete() }
        }
        for (task in tasks) {
            val old = oldByFile[task.file.name]
            val oldId = old?.let { ResumeLogic.SegId(it.optString("weak"), it.optString("strong")) }
            val reuse = ResumeLogic.reuseDecision(oldId, task.segId, structureSame)
            val part = File(dir, task.file.name + ".part")
            if (reuse == ResumeLogic.Reuse.DISCARD_REDOWNLOAD) {
                task.file.delete(); part.delete()
            } else if (task.file.exists()) {
                val okComplete = old?.optString("state") == "complete" &&
                    task.file.length() == old.optLong("bytes", -1) &&
                    (old.optLong("expectedTotal", -1) <= 0 ||
                        task.file.length() == old.optLong("expectedTotal")) &&
                    headTailSha(task.file) == old.optString("headTailSha")
                if (okComplete) task.headTailSha = old?.optString("headTailSha") ?: ""
                if (!okComplete) task.file.delete()
            }
            task.etag = old?.optString("etag")?.ifBlank { null }
            task.lastModified = old?.optString("lastModified")?.ifBlank { null }
            task.expectedTotal = old?.optLong("expectedTotal", -1) ?: -1
        }
        fun writeManifest() {
            val arr = JSONArray()
            for (t in tasks) {
                val complete = t.file.exists() && t.file.length() > 0
                arr.put(JSONObject()
                    .put("file", t.file.name)
                    .put("weak", t.segId.weak).put("strong", t.segId.strong)
                    .put("state", if (complete) "complete" else "pending")
                    .put("bytes", if (complete) t.file.length() else 0L)
                    .put("expectedTotal", t.expectedTotal)
                    .put("etag", t.etag ?: "").put("lastModified", t.lastModified ?: "")
                    .put("headTailSha", if (complete) t.headTailSha else ""))
            }
            val tmp = File(dir, ".zayn-hls-manifest.json.tmp")
            tmp.writeText(JSONObject().put("structureFp", structureFp).put("tasks", arr).toString())
            if (!tmp.renameTo(manifestFile)) {
                tmp.copyTo(manifestFile, overwrite = true); tmp.delete()
            }
        }
        writeManifest()

        // ---- Progress state. Bytes already on disk from an earlier
        // (paused) attempt count from the first report — a resume
        // shows its real % immediately instead of restarting at 0.
        val lock = Any()
        // (v2.11.4 F13) Manifest-write debounce: writeManifest()
        // serialises ALL tasks, and it ran under the lock on
        // EVERY segment completion — O(n^2) work that made long
        // HLS downloads slow progressively and look hung. Now
        // at most one write per MANIFEST_DEBOUNCE_MS or per
        // MANIFEST_BATCH_SEGMENTS completions, plus a forced
        // flush when the fetch phase ends for ANY reason
        // (done / failure / pause-cancel, see finally below).
        // Resume identity is preserved: a process death inside
        // the debounce window leaves segment files whose
        // manifest entry still says pending, and the reuse
        // check above already refuses (deletes + re-fetches)
        // any file the manifest does not prove complete — it
        // can never splice unproven bytes, it only re-fetches
        // at most one debounce window of segments.
        var manifestDirty = 0
        var lastManifestWriteMs = System.currentTimeMillis()
        fun writeManifestDebouncedLocked() {
            manifestDirty++
            val now = System.currentTimeMillis()
            if (manifestDirty >= MANIFEST_BATCH_SEGMENTS ||
                now - lastManifestWriteMs >= MANIFEST_DEBOUNCE_MS
            ) {
                try { writeManifest() } catch (e: Exception) { }
                manifestDirty = 0
                lastManifestWriteMs = now
            }
        }
        var completedBytes = 0L
        var segDone = 0
        var segDoneBytes = 0L
        val inflight = ConcurrentHashMap<String, Long>()
        for (task in tasks) {
            if (task.file.exists() && task.file.length() > 0) {
                completedBytes += task.file.length()
                if (task.isSegment) {
                    segDone++
                    segDoneBytes += task.file.length()
                }
            }
        }
        var lastReport = 0L
        fun report(force: Boolean) {
            synchronized(lock) {
                val now = System.currentTimeMillis()
                if (!force && now - lastReport < 400) return
                lastReport = now
                val downloaded = completedBytes + inflight.values.sum()
                // Estimated total: variant BANDWIDTH x duration when
                // the master playlist gave both, else the measured
                // average segment size x segments remaining. Real
                // measured inputs only; flagged estimated for "~".
                val bwEstimate = if (bestBandwidth > 0 && durationSec > 0) {
                    (bestBandwidth * durationSec / 8.0).toLong()
                } else 0L
                val avgEstimate = if (segDone > 0 && segDone < totalSegments) {
                    downloaded + (segDoneBytes / segDone) * (totalSegments - segDone)
                } else 0L
                val estimatedTotal = maxOf(bwEstimate, avgEstimate)
                val total = when {
                    segDone >= totalSegments -> downloaded
                    estimatedTotal > downloaded -> estimatedTotal
                    else -> -1L
                }
                val pct = ((segDone * 100) / totalSegments).coerceIn(0, 100)
                noteBytes(id, downloaded, total, totalEstimated = total > 0 && segDone < totalSegments)
                setStatus(id, "downloading", pct)
                notify(id, fileBase.name, "Downloading… $pct%", pct)
            }
        }
        report(force = true)

        // ---- Fetch missing files 6 at a time. (v2.1.43 audit) A
        // supervisorScope collects failures instead of one segment
        // failure cancelling every other in-flight segment (the old
        // coroutineScope + awaitAll): segments that can finish do,
        // stay on disk, and a retry of the download resume-skips
        // them, re-fetching only the missing ones. Pause/cancel still
        // cancels every tracked OkHttp call, so in-flight segments
        // stop at once (CancellationException is never collected).
        val missing = tasks.filter { !(it.file.exists() && it.file.length() > 0) }
        if (missing.isNotEmpty()) {
            val failures = java.util.Collections.synchronizedList(
                mutableListOf<Pair<HlsTask, Exception>>(),
            )
            // (v2.11.4 F13) Bounded producer: exactly 6 worker
            // coroutines pull the next missing segment from a
            // shared index — the same 6-at-a-time concurrency
            // the old semaphore admitted, but no longer one
            // queued coroutine per missing segment (a 10k-
            // segment playlist queued 10k coroutines before
            // admission). Segment order of completion, failure
            // collection and pause/cancel semantics unchanged.
            val nextMissing = java.util.concurrent.atomic.AtomicInteger(0)
            try {
            supervisorScope {
                (0 until minOf(6, missing.size)).map {
                    async {
                        while (true) {
                            val idx = nextMissing.getAndIncrement()
                            if (idx >= missing.size) break
                            val task = missing[idx]
                            ensureActive()
                            try {
                                val segState = arrayOf(task.etag, task.lastModified,
                                    task.expectedTotal.takeIf { it > 0 }?.toString())
                                try {
                                    downloadToFile(id, task.url, link, task.file, segState) { partBytes ->
                                        inflight[task.file.name] = partBytes
                                        report(force = false)
                                    }
                                } finally {
                                    task.etag = segState[0]
                                    task.lastModified = segState[1]
                                    task.expectedTotal = segState[2]?.toLongOrNull() ?: -1
                                }
                            } catch (e: CancellationException) {
                                synchronized(lock) { inflight.remove(task.file.name) }
                                throw e
                            } catch (e: Exception) {
                                synchronized(lock) { inflight.remove(task.file.name) }
                                failures.add(task to e)
                                report(force = true)
                                continue
                            }
                            // Hash outside the lock, once.
                            task.headTailSha = headTailSha(task.file)
                            synchronized(lock) {
                                inflight.remove(task.file.name)
                                writeManifestDebouncedLocked()
                                completedBytes += task.file.length()
                                if (task.isSegment) {
                                    segDone++
                                    segDoneBytes += task.file.length()
                                }
                            }
                            report(force = true)
                        }
                    }
                }.awaitAll()
            }
            } finally {
                // (v2.11.4 F13) Forced manifest flush however
                // the fetch phase ended (all done, failures, or
                // pause/cancel): on-disk resume state is exact
                // at every stop the user can cause.
                synchronized(lock) {
                    try { writeManifest() } catch (e: Exception) { }
                    manifestDirty = 0
                    lastManifestWriteMs = System.currentTimeMillis()
                }
            }
            if (failures.isNotEmpty()) {
                val first = failures.first().second
                EngineLogger.log(
                    "download",
                    "HLS segments failed ${failures.size}/${missing.size} first=${first.javaClass.simpleName}: ${first.message}",
                )
                throw IllegalStateException(
                    "HLS segment download failed (${failures.size} of ${missing.size}): ${first.message}",
                )
            }
        }
        report(force = true)
        val localPlaylist = File(dir, "playlist.m3u8")
        localPlaylist.writeText(out.toString())
        localPlaylist.absolutePath to (completedBytes / 1048576.0)
    }

    private fun resolveUrl(base: String, rel: String): String {
        if (rel.startsWith("http://") || rel.startsWith("https://")) return rel
        return try {
            java.net.URI(base).resolve(rel).toString()
        } catch (e: Exception) {
            base + rel
        }
    }

    private fun fetchText(id: String, url: String, link: ExtractorLink): String {
        val request = Request.Builder()
            .url(url)
            .apply { ZaynHeaderManager.headersFor(link).forEach { (k, v) -> header(k, v) } }
            .build()
        val call = downloadClient().newCall(request)
        trackCall(id, call)
        call.execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            // (v2.1.29 E-13) Bounded playlist body (5 MB).
            val body = resp.body ?: throw IllegalStateException("empty playlist")
            val src = body.source()
            val buf = okio.Buffer()
            var total = 0L
            while (true) {
                val n = src.read(buf, 64 * 1024)
                if (n == -1L) break
                total += n
                if (total > 5L * 1024 * 1024) throw IllegalStateException("playlist too large")
            }
            return buf.readUtf8()
        }
    }

    /** (phase2) SHA-256 of first+last 64 KiB. */
    private fun headTailSha(file: File): String {
        return try {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val len = file.length()
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(minOf(len, 64L * 1024).toInt())
                raf.readFully(head); md.update(head)
                if (len > 64L * 1024) {
                    raf.seek(len - 64L * 1024)
                    val tail = ByteArray(64 * 1024)
                    raf.readFully(tail); md.update(tail)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) { "" }
    }

    private class OverlapMismatch : IOException("segment overlap mismatch")

    /** (phase2) Resumable fetch of one HLS file into [out] via .part.
     * [state] = [etag, lastModified, expectedTotalString] mutated with
     * learned validators/total for the manifest. Append only with
     * Content-Range proof plus If-Range or 64 KiB overlap proof;
     * short 206 loops; 416 completes only on exact total match. */
    private suspend fun downloadToFile(
        id: String,
        url: String,
        link: ExtractorLink,
        out: File,
        state: Array<String?>,
        onBytes: ((Long) -> Unit)? = null,
    ) {
        var lastError: Exception? = null
        for (attempt in 1..3) {
            currentCoroutineContext().ensureActive()
            try {
                downloadToFileOnce(id, url, link, out, state, onBytes)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) {
                    throw CancellationException("paused")
                }
                lastError = e
                val httpCode = (e as? IllegalStateException)?.message
                    ?.removePrefix("HTTP ")?.toIntOrNull()
                val retryable = e is IOException ||
                    httpCode == 408 || httpCode == 429 ||
                    (httpCode != null && httpCode >= 500)
                if (!retryable || attempt == 3) throw e
                EngineLogger.log(
                    "download",
                    "HLS file ${out.name} attempt $attempt failed (${e.javaClass.simpleName}: ${e.message}) — retrying",
                )
                delay(600L * attempt)
            }
        }
        throw lastError ?: IllegalStateException("segment download failed")
    }

    private fun downloadToFileOnce(
        id: String,
        url: String,
        link: ExtractorLink,
        out: File,
        state: Array<String?>,
        onBytes: ((Long) -> Unit)? = null,
    ) {
        val part = File(out.parentFile, out.name + ".part")
        var freshRestarts = 0
        while (true) {
            val partial = if (part.exists()) part.length() else 0L
            val validator = ResumeLogic.ifRange(state[0], state[1])
            val reqOffset = ResumeLogic.requestOffset(partial, validator != null)
            val overlap = partial - reqOffset
            val tail = if (overlap > 0) {
                RandomAccessFile(part, "r").use { raf ->
                    raf.seek(reqOffset)
                    ByteArray(overlap.toInt()).also { raf.readFully(it) }
                }
            } else ByteArray(0)
            val request = Request.Builder()
                .url(url)
                .apply {
                    ZaynHeaderManager.headersFor(link).forEach { (k, v) -> header(k, v) }
                    if (partial > 0) header("Range", "bytes=$reqOffset-")
                    if (partial > 0 && validator != null) header("If-Range", validator)
                }
                .build()
            val call = downloadClient().newCall(request)
            trackCall(id, call)
            var restartFresh = false
            var complete = false
            try {
                call.execute().use { resp ->
                    val cr = ResumeLogic.parseContentRange(resp.header("Content-Range"))
                    val cl = resp.header("Content-Length")?.toLongOrNull()
                    val expected = state[2]?.toLongOrNull()?.takeIf { it > 0 }
                    when (ResumeLogic.decide(
                        resp.code, reqOffset, cr, cl, expected, state[0], resp.header("ETag"),
                    )) {
                        ResumeLogic.Action.COMPLETE -> complete = true
                        ResumeLogic.Action.RESTART_FRESH -> restartFresh = true
                        ResumeLogic.Action.RETRY -> throw IOException("segment HTTP ${resp.code}")
                        ResumeLogic.Action.FATAL -> throw IllegalStateException("HTTP ${resp.code}")
                        ResumeLogic.Action.REWRITE_200, ResumeLogic.Action.APPEND -> {
                            val rewrite = resp.code == 200 && partial > 0
                            if (cr?.total != null) state[2] = cr.total.toString()
                            else if (resp.code == 200 && cl != null) state[2] = cl.toString()
                            resp.header("ETag")?.let { state[0] = it }
                            resp.header("Last-Modified")?.let { state[1] = it }
                            val body = resp.body ?: throw IOException("empty body")
                            var written = if (rewrite) 0L else partial
                            var overlapLeft = if (rewrite) 0L else overlap
                            RandomAccessFile(part, "rw").use { raf ->
                                if (rewrite) raf.setLength(0)
                                raf.seek(written)
                                body.byteStream().use { input ->
                                    val buf = ByteArray(64 * 1024)
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        var off = 0
                                        if (overlapLeft > 0) {
                                            val take = minOf(overlapLeft, n.toLong()).toInt()
                                            val expect = tail.copyOfRange(
                                                (overlap - overlapLeft).toInt(),
                                                (overlap - overlapLeft).toInt() + take,
                                            )
                                            if (!buf.copyOfRange(0, take).contentEquals(expect)) {
                                                throw OverlapMismatch()
                                            }
                                            overlapLeft -= take; off = take
                                        }
                                        if (off < n) {
                                            raf.write(buf, off, n - off); written += n - off
                                        }
                                        val exp = state[2]?.toLongOrNull() ?: -1L
                                        if (exp > 0 && written > exp) {
                                            throw IOException("segment exceeded expected size")
                                        }
                                        onBytes?.invoke(written)
                                    }
                                }
                            }
                            if (overlapLeft > 0) throw IOException("segment overlap truncated")
                            val exp = state[2]?.toLongOrNull() ?: -1L
                            complete = exp <= 0 || written == exp
                        }
                    }
                }
            } catch (e: OverlapMismatch) {
                restartFresh = true
            }
            if (complete) {
                if (!part.exists() || part.length() == 0L) {
                    throw IOException("empty segment body")
                }
                out.delete()
                if (!part.renameTo(out)) {
                    part.copyTo(out, overwrite = true); part.delete()
                }
                return
            }
            if (restartFresh) {
                if (++freshRestarts > 2) throw IOException("segment range restart loop")
                part.delete(); state[0] = null; state[1] = null; state[2] = null
            }
            // Short range / partial body: loop resumes from .part size.
        }
    }

    /**
     * Pause (cancel, keep partial), resume (re-start from metadata),
     * retry (failed -> restart), cancel (stop + remove entry + partial
     * file), delete. Unknown actions return the current status unchanged.
     */
    fun control(id: String, action: String): JSONObject {
        val entry = store.mapEntry(EngineStore.KEY_DOWNLOADS, id)
            ?: return JSONObject().put("status", JSONObject.NULL)
        return when (action) {
            "pause" -> {
                // (v2.1.29 E-20) Bump generation first: the dying job
                // can no longer write status over this pause.
                synchronized(launchLock) { bumpGeneration(id) }
                cancelCalls(id)
                synchronized(launchLock) { jobs.remove(id) }?.cancel()
                progressStates[id]?.let { it.speedBps = 0L }
                entry.put("status", "paused")
                entry.put("downloadSpeed", 0L)
                entry.put("updatedAt", System.currentTimeMillis())
                store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, entry)
                pushProgress(id, "paused")
                JSONObject().put("status", "paused")
            }
            "resume", "retry" -> {
                if (entry.str("status") == "done") return JSONObject().put("status", "done")
                // (v1.0.16 §3.1) In-flight guard: resuming a download that
                // is already running must NOT launch a second job for the
                // same id (the old code overwrote jobs[id], orphaning the
                // first job, which still wrote the store on completion).
                if (jobs.containsKey(id)) return JSONObject().put("status", entry.str("status"))
                // (v2.1.29) wifiOnly on resume/retry: stays paused.
                if (wifiBlocked()) {
                    entry.put("status", "paused")
                        .put("errorDetail", "Waiting for Wi-Fi (Wi-Fi only is on)")
                        .put("updatedAt", System.currentTimeMillis())
                    store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, entry)
                    pushProgress(id, "paused")
                    return JSONObject().put("status", "paused").put("blocked", "wifi")
                }
                if (action == "retry") {
                    entry.put("error", "")
                    entry.put("errorDetail", "")
                }
                entry.put("status", "queued")
                entry.put("updatedAt", System.currentTimeMillis())
                store.putMapEntry(EngineStore.KEY_DOWNLOADS, id, entry)
                maybeLaunch(id)
                JSONObject().put("status", "queued")
            }
            "cancel", "delete" -> {
                synchronized(launchLock) { bumpGeneration(id) }
                cancelCalls(id)
                synchronized(launchLock) { jobs.remove(id) }?.cancel()
                progressStates.remove(id)
                lastPushMsById.remove(id)
                lastStatusWrite.remove(id)
                deleteFilesFor(entry)
                store.removeMapEntry(EngineStore.KEY_DOWNLOADS, id)
                // (v2.8.2) No alert notification to cancel.
                updateFgs()
                JSONObject().put("status", if (action == "cancel") "cancelled" else "deleted")
            }
            else -> JSONObject().put("status", entry.str("status"))
        }
    }

    /**
     * (v1.0.16 P10-03) Delete the downloaded files for an entry. A direct
     * download is "<base>.mp4"; an HLS download is "<base>_hls/" holding
     * playlist.m3u8 + every segment (the old code deleted only the
     * playlist file and computed a "playlist" base that never exists, so
     * the whole segment directory survived every delete).
     */
    private fun deleteFilesFor(entry: JSONObject) {
        val path = entry.str("path", "")
        // (v2.1.33) Published download: delete the public file via
        // MediaStore (the app owns it, no permission needed).
        if (isPublicUri(path)) {
            try {
                context.contentResolver.delete(Uri.parse(path), null, null)
            } catch (e: Exception) {
            }
            return
        }
        if (path.isBlank()) {
            // (v2.1.29 E-12) Derive partial paths from title+id (the
            // fileBase scheme) — a blank-path partial must not orphan.
            val id = entry.str("id", "")
            if (id.isBlank()) return
            val base = sanitizeFilename(entry.str("title", "video")) + "-" + id
            val dir = downloadDir()
            for (ext in listOf("mp4", "mkv", "webm", "mov", "avi", "ts", "m4v", "mp3", "aac")) {
                File(dir, "$base.$ext").delete()
                File(dir, "$base.$ext.part").delete()
            }
            File(dir, base + "_hls").takeIf { it.isDirectory }?.deleteRecursively()
            return
        }
        try {
            val f = File(path)
            if (f.isDirectory) {
                f.deleteRecursively()
                return
            }
            // HLS: path is "<base>_hls/playlist.m3u8" — the whole
            // directory (segments, key, init map) goes with it.
            if (f.name == "playlist.m3u8" && f.parentFile?.name?.endsWith("_hls") == true) {
                f.parentFile?.deleteRecursively()
                return
            }
            f.delete()
            // Direct download: also drop a sibling "<base>_hls" dir and
            // "<base>.mp4" if either exists (mixed/legacy rows).
            val parent = f.parentFile
            if (parent != null) {
                val base = f.nameWithoutExtension
                File(parent, base + "_hls").takeIf { it.isDirectory }?.deleteRecursively()
                for (ext in listOf("mp4", "mkv", "webm", "mov", "avi", "ts", "m4v", "mp3", "aac")) {
                    File(parent, "$base.$ext").takeIf { it != f }?.delete()
                }
            }
        } catch (e: Exception) {
        }
    }

    /** Local path (or public content URI) of a finished download,
        for the offline player path. */
    fun localPath(id: String): String? {
        val entry = store.mapEntry(EngineStore.KEY_DOWNLOADS, id) ?: return null
        if (entry.str("status") != "done") return null
        // (v0.2.11) C-15: the stored path must still exist.
        return entry.str("path", "").takeIf { it.isNotBlank() && pathExists(it) }
    }

    /** (v1.0.16 P10-01) The stored row for an id (title etc. for Open). */
    fun downloadEntry(id: String): JSONObject? {
        return store.mapEntry(EngineStore.KEY_DOWNLOADS, id)
    }

    fun shutdown() {
        activeCalls.keys.toList().forEach { cancelCalls(it) }
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        ZaynDownloadService.stop(context)
        scope.cancel()
    }
}
