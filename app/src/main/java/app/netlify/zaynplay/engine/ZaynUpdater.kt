package app.netlify.zaynplay.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.lagradost.cloudstream3.app
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import okhttp3.Request
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase C updater (engine-design.md §1.11/§5.10, E29–E30).
 *
 * Re-pointed from recloudstream/cloudstream to TheSMandal/zayn-play.
 *
 * (v1.0.20 P20) Rewritten on release metadata — the v1.0.4–v1.0.19
 * updater was blind to every release since v1.0.12:
 * - version comes from the release `tag_name` (e.g. `v1.0.20`), NEVER
 *   from the asset filename (P20-B1). The asset may be a ZIP
 *   (`application/zip`) or a legacy APK; the versionCode comes from a
 *   `versionCode: N` line in the release body, falling back to the
 *   project convention major*1000 + minor*100 + patch (1.0.20 -> 1020).
 * - ZIP assets are downloaded to cacheDir/ZaynPlay.zip, verified, and
 *   extracted — the single APK inside is what gets installed. The
 *   installer is NEVER fired on ZIP bytes (P20-B2).
 * - (v1.0.25 F) APK assets are picked ABI-aware first
 *   (Build.SUPPORTED_ABIS order, universal fallback; per-ABI
 *   `SHA-256 <abi>:` body lines); the ZIP pick stays as the
 *   legacy fallback for pre-1.0.25 releases.
 * - Pre-install verification (P20-B3), all five, on the downloaded
 *   file AND the extracted APK: SHA-256 vs the asset `digest` field
 *   (ZIP) / the `APK SHA-256:` body line (APK), signing-cert
 *   fingerprint vs the INSTALLED app's own cert (PackageManager
 *   GET_SIGNING_CERTIFICATES — this guarantees update-install
 *   compatibility without hardcoding any fingerprint), package name,
 *   versionCode (== advertised, and > installed for a fresh update),
 *   size vs the asset `size` / Content-Length. Any failure deletes
 *   the file and returns a NAMED error (`verification_failed:<check>`)
 *   — never "up to date", never a fallback to an older release (B4).
 * - The cached APK is bound to the stored update record (B10):
 *   installDownloadedApk verifies it against the record's
 *   versionCode + APK hash before firing; a mismatch is `stale_apk`
 *   and the file is deleted. A verified cached APK is NOT deleted
 *   to be re-downloaded (B9).
 * - Truncated downloads are rejected (B11): written bytes must equal
 *   Content-Length when known, and the file size must equal the
 *   asset size.
 * - (v2.8.2) No system notifications: update found / download
 *   progress / downloaded are shown in-app only (popup, banner,
 *   Update screen). POST_NOTIFICATIONS is not declared.
 *
 * Rules kept from before:
 * - NO debug short-circuit: this build IS a release APK from CI, and
 *   the manual check always runs.
 * - No prerelease flavour: no second package, no pre-release check.
 * - Temp files are ZaynPlay.zip / ZaynPlay.apk (never CloudStream.apk);
 *   install goes through FileProvider app.netlify.zaynplay.provider +
 *   the system installer. No CloudStream name in filename/notification/dialog.
 */
class ZaynUpdater(
    context: Context,
    // (v1.0.4) F3: progress callback (downloadedBytes, totalBytes; total -1 when unknown).
    private val onProgress: (Long, Long) -> Unit = { _, _ -> },
) {
    // (ultimate opt) Application context only: holding the Activity
    // pinned the whole view hierarchy across recreates. All uses
    // (cacheDir, services, resolver, NEW_TASK intents) are app-safe.
    private val context: Context = context.applicationContext

    companion object {
        const val GITHUB_USER = "TheSMandal"
        const val GITHUB_REPO = "zayn-play"
        const val EXPECTED_PACKAGE = "app.netlify.zaynplay"
        private val TAG_REGEX = Regex("""^v?(\d+)\.(\d+)\.(\d+)$""")
        // (v2.1.29 E-23) Anchored to its own metadata line: prose
        // mentioning versionCode can no longer hijack the parse.
        private val VC_BODY_REGEX = Regex("""(?m)^\s*versionCode:\s*(\d+)\s*$""")
        private val APK_SHA_BODY_REGEX = Regex("""APK SHA-256:\s*([0-9a-fA-F]{64})""")
        // (v1.0.25 F) Per-ABI SHA-256 lines in the release body,
        // e.g. `SHA-256 arm64-v8a: <sha>`. The universal APK
        // keeps the legacy `APK SHA-256:` line above. The asset
        // `digest` field is the fallback for APK assets only
        // (for a ZIP asset the digest is the ZIP file's hash
        // and must never stand in for the extracted APK's).
        private val PER_ABI_SHA_BODY_REGEX =
            Regex("""SHA-256\s+(arm64-v8a|armeabi-v7a|x86_64|x86):\s*([0-9a-fA-F]{64})""")
        // (v2.1.27 Fix 5) A release-body line carrying machine metadata
        // the updater itself needs (parsed by VC_BODY_REGEX /
        // APK_SHA_BODY_REGEX / PER_ABI_SHA_BODY_REGEX above). Display
        // code strips these lines so the user only ever sees the real
        // release notes.
        private val CHANGELOG_META_LINE_REGEX =
            Regex("""^(versionCode|APK SHA-256|SHA-256\s+(arm64-v8a|armeabi-v7a|x86_64|x86))\s*:.*$""", RegexOption.IGNORE_CASE)

        /** (v2.1.27 Fix 5) Release notes for display: the GitHub release
         * body minus the machine-metadata lines above. Everything else is
         * kept verbatim — the auto popup and the Update screen show the
         * ACTUAL release notes, never placeholder or hardcoded text. */
        fun cleanChangelog(body: String): String {
            if (body.isBlank()) return ""
            val kept = body.lines().filter { !CHANGELOG_META_LINE_REGEX.matches(it.trim()) }
            return kept.joinToString("\n").trim().replace(Regex("\n{3,}"), "\n\n")
        }
        // (v2.9.0) Update metadata routes + persisted check state.
        private const val MANIFEST_URL =
            "https://github.com/TheSMandal/zayn-play/releases/latest/download/update.json"
        private const val WORKER_HOST = "zayn-play-api.zaynplayofficial.workers.dev"
        private const val WORKER_MANIFEST_URL =
            "https://zayn-play-api.zaynplayofficial.workers.dev/app/update.json"
        private val EXPECTED_ASSET_ABIS =
            listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal")
        private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
        private const val MAX_META_BYTES = 512 * 1024
        private const val MAX_CHANGELOG_CHARS = 20_000
        private const val MAX_APK_BYTES = 250L * 1024 * 1024
        private const val MAX_RETRY_AFTER_SECONDS = 24L * 60 * 60
        private const val SUCCESS_CACHE_MS = 5 * 60_000L
        private const val BACKOFF_BASE_MS = 60_000L
        private const val BACKOFF_MAX_MS = 60 * 60_000L
        private const val UPDATE_META_PREFS = "zayn_update_meta"
        private const val KEY_LAST_GOOD = "lastGood"
        private const val KEY_CHECKED_AT = "checkedAt"
        private const val KEY_HIGHEST_SEEN_VC = "highestSeenVc"
        private const val KEY_RETRY_AT = "retryAt"
        private const val KEY_FAIL_COUNT = "failCount"
        private const val KEY_RETRY_RATE_LIMITED = "retryRateLimited"
        private const val MAX_ZIP_ENTRIES = 50
        private const val MAX_EXTRACTED_BYTES = 250L * 1024 * 1024

        /** (cache audit) Process-wide: a recreated activity builds a
         * new ZaynUpdater while the old instance's download may still
         * be writing cacheDir/ZaynPlay.apk — the stale-file sweep
         * must see that download whichever instance runs it. */
        @Volatile
        var downloadActive: Boolean = false
    }

    /** Installed versionCode for the JS banner gate (v1.0.24 L ITEM 4):
     * engineStatus() exposes it so renderUpdBanner can hide a stored
     * record whose versionCode is already installed. Read fresh from
     * PackageManager on every call — never cached. Verification /
     * checkUpdate untouched. */
    fun installedVersionCode(): Long = installedVersion().first

    private fun installedVersion(): Pair<Long, String> {
        val info: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        return code to (info.versionName ?: "0.0.0")
    }

    private fun versionTuple(v: String): Triple<Int, Int, Int> {
        val parts = v.split(".").map { it.toIntOrNull() ?: 0 }
        return Triple(
            parts.getOrElse(0) { 0 },
            parts.getOrElse(1) { 0 },
            parts.getOrElse(2) { 0 },
        )
    }

    /** Project versionCode convention: 1.0.20 -> 1020. Fallback only;
     * the release body line `versionCode: N` wins when present. */
    private fun derivedVersionCode(tuple: Triple<Int, Int, Int>): Long =
        (tuple.first * 1000 + tuple.second * 100 + tuple.third).toLong()

    private fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private data class ApkInfo(
        val packageName: String,
        val versionCode: Long,
        // (v2.1.29 E-23) Full signer set, not signers[0].
        val certSha256s: Set<String>,
    )

    private fun certSha256sOf(signingInfo: SigningInfo?): Set<String> {
        if (signingInfo == null) return emptySet()
        val out = LinkedHashSet<String>()
        signingInfo.apkContentsSigners?.forEach { out += sha256Hex(it.toByteArray()) }
        try {
            if (signingInfo.hasPastSigningCertificates()) {
                signingInfo.signingCertificateHistory?.forEach { out += sha256Hex(it.toByteArray()) }
            }
        } catch (e: Exception) {
        }
        return out
    }

    /** Read package name + versionCode + signing-cert fingerprint of a
     * downloaded APK file. Null when the file is not a parseable APK. */
    private fun readApkInfo(file: File): ApkInfo? {
        val pm = context.packageManager
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(
                        file.path,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
                } ?: return null
                ApkInfo(info.packageName ?: "", info.longVersionCode, certSha256sOf(info.signingInfo))
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNATURES) ?: return null
                val sigs = info.signatures
                val certs = sigs?.map { sha256Hex(it.toByteArray()) }?.toSet() ?: emptySet()
                @Suppress("DEPRECATION")
                ApkInfo(info.packageName ?: "", info.versionCode.toLong(), certs)
            }
        } catch (e: Exception) {
            null
        }
    }

    /** SHA-256 of the INSTALLED app's own signing cert. The extracted
     * APK's cert must equal this — same cert means Android accepts the
     * update-install; a repack (different cert) is rejected. */
    private fun ownCertSha256s(): Set<String> {
        val pm = context.packageManager
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        context.packageName,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                }
                certSha256sOf(info.signingInfo)
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                val sigs = info.signatures
                sigs?.map { sha256Hex(it.toByteArray()) }?.toSet() ?: emptySet()
            }
        } catch (e: Exception) {
            emptySet()
        }
    }

    /**
     * Verify an APK file. Returns null on pass, else a named error
     * (`verification_failed:<check>`). Checks that need an expected
     * value are skipped when it is absent (<= 0 / null); package,
     * cert and the no-downgrade rule always apply.
     * [requireNewer] is true for a fresh update download (the APK must
     * be newer than installed) and false for an explicit reinstall of
     * an already-downloaded update (same versionCode allowed).
     */
    private fun verifyApk(
        file: File,
        expectedSize: Long = -1,
        expectedSha256: String? = null,
        expectedVersionCode: Long = -1,
        requireNewer: Boolean = true,
    ): String? {
        if (!file.exists() || file.length() <= 0) return "verification_failed:missing"
        if (expectedSize > 0 && file.length() != expectedSize) return "verification_failed:size"
        if (expectedSha256 != null && sha256Hex(file) != expectedSha256.lowercase()) {
            return "verification_failed:sha256"
        }
        val info = readApkInfo(file) ?: return "verification_failed:unparseable"
        if (info.packageName != EXPECTED_PACKAGE) return "verification_failed:package"
        if (expectedVersionCode > 0 && info.versionCode != expectedVersionCode) {
            return "verification_failed:version"
        }
        val (installedCode, _) = installedVersion()
        if (requireNewer && info.versionCode <= installedCode) return "verification_failed:version"
        if (!requireNewer && info.versionCode < installedCode) return "verification_failed:version"
        if (info.certSha256s.isEmpty()) return "verification_failed:cert"
        val own = ownCertSha256s()
        // (v2.1.29 E-23) Any shared signer (rotation-aware) passes.
        if (own.isEmpty() || info.certSha256s.intersect(own).isEmpty()) {
            return "verification_failed:cert"
        }
        return null
    }

    /** (v1.0.25 F) Per-ABI SHA-256 lines from a release body
     * (`SHA-256 <abi>: <sha>`), as abi -> lowercase sha. */
    private fun parsePerAbiSha256(body: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        for (m in PER_ABI_SHA_BODY_REGEX.findAll(body)) {
            out[m.groupValues[1]] = m.groupValues[2].lowercase()
        }
        return out
    }

    // -----------------------------------------------------------------
    // (v2.9.0) Update metadata without the GitHub REST API.
    //
    // Proven cause of the old failures: unauthenticated REST is
    // 60 requests/hour/IP; the 5-minute watcher + manual/resume
    // checks burned it, errors were never cached, status/headers
    // were discarded, and a watcher error cleared the pending
    // popup. Metadata now comes from, in order:
    //   1. the fixed release asset update.json on the latest
    //      release (no API quota, strict schema validation);
    //   2. only on manifest 404/invalid/network: the
    //      releases/latest redirect (no-follow) + releases.atom
    //      entry for that exact tag, asset constructed pinned,
    //      size from HEAD, fail closed without a hash;
    //   3. only if both GitHub routes fail: the Worker mirror
    //      /app/update.json (same strict schema).
    // Download verification below is untouched.
    // -----------------------------------------------------------------

    private data class UpdateMeta(
        val version: String,
        val versionCode: Long,
        val changelog: String,
        val assetName: String,
        val url: String,
        val size: Long,
        val sha256: String,
        val source: String,
    )

    private data class MetaResponse(
        val code: Int,
        val headers: Map<String, String>,
        val body: String?,
    )

    private class MetaFailure(
        val error: String,
        val retryAfterMs: Long? = null,
        val rateLimited: Boolean = false,
    ) : Exception(error)

    private fun metaPrefs() =
        context.getSharedPreferences(UPDATE_META_PREFS, Context.MODE_PRIVATE)

    /** Transport for metadata only: cloned from the current
     * app.baseClient (same DNS/DoH + pool) with CloudflareKiller
     * stripped — a challenge solve must never block an update
     * check — cache disabled (ETag/last-good below replace it),
     * explicit UA/Accept and bounded timeouts. Status and headers
     * are returned, never discarded. Redirects are NOT followed
     * here: the manifest route follows them manually, pinned to
     * GitHub release hosts, so a redirect can never smuggle the
     * metadata (or the APK URL inside it) off GitHub. */
    private fun metaClient() = app.baseClient.newBuilder()
        .apply {
            interceptors().removeAll {
                it is com.lagradost.cloudstream3.network.CloudflareKiller
            }
        }
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun metaRequest(
        url: String,
        accept: String,
        etag: String? = null,
        head: Boolean = false,
    ): MetaResponse {
        val builder = Request.Builder().url(url)
            .header("User-Agent", "ZaynPlay/${installedVersion().second} Android")
            .header("Accept", accept)
        if (!etag.isNullOrBlank()) builder.header("If-None-Match", etag)
        if (head) builder.head()
        try {
            metaClient().newCall(builder.build()).execute().use { resp ->
                val headers = mutableMapOf<String, String>()
                for (name in resp.headers.names()) {
                    resp.header(name)?.let { headers[name.lowercase()] = it }
                }
                val body = if (head) null else resp.body?.let { b ->
                    val bytes = b.byteStream().use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > MAX_META_BYTES) {
                                throw MetaFailure("invalid_update_manifest")
                            }
                        }
                        out.toByteArray()
                    }
                    String(bytes, Charsets.UTF_8)
                }
                return MetaResponse(resp.code, headers, body)
            }
        } catch (e: MetaFailure) {
            throw e
        } catch (e: IOException) {
            throw MetaFailure("network_error")
        }
    }

    /** Retry-After: delta-seconds or HTTP-date, bounded. */
    private fun retryAfterMs(headers: Map<String, String>): Long? {
        val raw = headers["retry-after"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        raw.toLongOrNull()?.let { secs ->
            if (secs in 0..MAX_RETRY_AFTER_SECONDS) return secs * 1000L
            return null
        }
        return try {
            val at = java.time.ZonedDateTime.parse(
                raw,
                java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME,
            ).toInstant().toEpochMilli()
            (at - System.currentTimeMillis())
                .takeIf { it in 0..MAX_RETRY_AFTER_SECONDS * 1000L }
        } catch (e: Exception) {
            null
        }
    }

    private fun httpFailure(resp: MetaResponse): MetaFailure {
        val rate = resp.code == 403 || resp.code == 429
        return MetaFailure(
            error = if (rate) "rate_limited" else "network_error",
            retryAfterMs = retryAfterMs(resp.headers),
            rateLimited = rate,
        )
    }

    /** One metadata GET with ETag revalidation and pinned manual
     * redirects. Returns (body, etag, notModified). Only https
     * github.com / *.githubusercontent.com / the Worker host may
     * be fetched; a redirect anywhere else fails closed. */
    private fun metaGet(
        url: String,
        accept: String,
        useEtag: Boolean = true,
    ): Triple<String?, String?, Boolean> {
        val prefs = metaPrefs()
        val etagKey = "etag:" + sha256Hex(url.toByteArray(Charsets.UTF_8))
        var current = url
        var hops = 0
        while (true) {
            val storedEtag = if (useEtag && hops == 0) prefs.getString(etagKey, null) else null
            val resp = metaRequest(current, accept, storedEtag)
            when {
                resp.code == 304 && storedEtag != null ->
                    return Triple(null, storedEtag, true)
                resp.code in 301..308 -> {
                    val location = resp.headers["location"]
                        ?: throw MetaFailure("network_error")
                    val next = try {
                        java.net.URI(current).resolve(location).toString()
                    } catch (e: Exception) {
                        throw MetaFailure("network_error")
                    }
                    if (!isPinnedMetaUrl(next) || ++hops > 5) {
                        throw MetaFailure("network_error")
                    }
                    current = next
                }
                resp.code == 200 -> {
                    val body = resp.body ?: throw MetaFailure("network_error")
                    val etag = resp.headers["etag"]
                    if (useEtag && hops == 0) {
                        prefs.edit().apply {
                            if (etag.isNullOrBlank()) remove(etagKey)
                            else putString(etagKey, etag)
                        }.apply()
                    }
                    return Triple(body, etag, false)
                }
                resp.code == 404 -> throw MetaFailure("update_manifest_not_found")
                else -> throw httpFailure(resp)
            }
        }
    }

    private fun isPinnedMetaUrl(url: String): Boolean {
        val uri = try { java.net.URI(url) } catch (e: Exception) { return false }
        if (uri.scheme?.lowercase() != "https") return false
        val host = uri.host?.lowercase() ?: return false
        return host == "github.com" ||
            host == "objects.githubusercontent.com" ||
            host == "release-assets.githubusercontent.com" ||
            host == WORKER_HOST
    }

    /** Strict update.json validation. Any deviation = invalid
     * manifest (fallback routes may then try); nothing is
     * repaired, guessed or partially trusted. */
    private fun parseUpdateManifest(text: String, source: String): UpdateMeta {
        fun invalid(): Nothing = throw MetaFailure("invalid_update_manifest")
        val root = try { JSONObject(text) } catch (e: Exception) { invalid() }
        if (root.optInt("schemaVersion", -1) != 1) invalid()
        if (root.str("packageName", "") != EXPECTED_PACKAGE) invalid()
        val version = root.str("version", "")
        val tuple = TAG_REGEX.matchEntire(version)?.let {
            Triple(
                it.groupValues[1].toIntOrNull() ?: invalid(),
                it.groupValues[2].toIntOrNull() ?: invalid(),
                it.groupValues[3].toIntOrNull() ?: invalid(),
            )
        } ?: invalid()
        if (root.str("tag", "") != "v$version") invalid()
        val versionCode = root.optLong("versionCode", -1)
        if (versionCode <= 0 || versionCode != derivedVersionCode(tuple)) invalid()
        if (!root.has("changelog") || root.isNull("changelog")) invalid()
        val changelog = root.str("changelog", "")
        if (changelog.length > MAX_CHANGELOG_CHARS) invalid()
        val assets = root.optJSONArray("assets") ?: invalid()
        if (assets.length() != EXPECTED_ASSET_ABIS.size) invalid()
        val byAbi = mutableMapOf<String, JSONObject>()
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: invalid()
            val abi = a.str("abi", "")
            if (abi !in EXPECTED_ASSET_ABIS || byAbi.put(abi, a) != null) invalid()
            val expectedName = "ZaynPlay-$version-$abi.apk"
            if (a.str("name", "") != expectedName) invalid()
            val expectedUrl =
                "https://github.com/$GITHUB_USER/$GITHUB_REPO/releases/download/v$version/$expectedName"
            if (a.str("url", "") != expectedUrl) invalid()
            val size = a.optLong("size", -1)
            if (size <= 0 || size > MAX_APK_BYTES) invalid()
            val sha = a.str("sha256", "")
            if (!SHA256_REGEX.matches(sha)) invalid()
        }
        if (byAbi.keys != EXPECTED_ASSET_ABIS.toSet()) invalid()
        val chosenAbi = Build.SUPPORTED_ABIS.firstOrNull { it in byAbi } ?: "universal"
        val chosen = byAbi[chosenAbi] ?: invalid()
        return UpdateMeta(
            version = version,
            versionCode = versionCode,
            changelog = changelog,
            assetName = chosen.str("name", ""),
            url = chosen.str("url", ""),
            size = chosen.optLong("size", -1),
            sha256 = chosen.str("sha256", "").lowercase(),
            source = source,
        )
    }

    private fun metaToJson(meta: UpdateMeta): JSONObject = JSONObject()
        .put("version", meta.version)
        .put("versionCode", meta.versionCode)
        .put("changelog", meta.changelog)
        .put("assetName", meta.assetName)
        .put("url", meta.url)
        .put("size", meta.size)
        .put("sha256", meta.sha256)
        .put("source", meta.source)

    private fun metaFromJson(obj: JSONObject): UpdateMeta? {
        val version = obj.str("version", "")
        val versionCode = obj.optLong("versionCode", -1)
        val assetName = obj.str("assetName", "")
        val url = obj.str("url", "")
        val size = obj.optLong("size", -1)
        val sha = obj.str("sha256", "")
        val source = obj.str("source", "")
        if (TAG_REGEX.matchEntire(version) == null || versionCode <= 0 ||
            size <= 0 || !SHA256_REGEX.matches(sha) ||
            assetName.isBlank() ||
            url != "https://github.com/$GITHUB_USER/$GITHUB_REPO/releases/download/v$version/$assetName"
        ) return null
        return UpdateMeta(
            version, versionCode, obj.str("changelog", ""), assetName,
            url, size, sha.lowercase(), source.ifBlank { "cache" },
        )
    }

    /** Same output record shape the UI already consumes, plus
     * `source`. updateAvailable is always recomputed against the
     * installed versionCode, including for cached/304 records. */
    private fun metaRecord(meta: UpdateMeta, installedCode: Long): JSONObject {
        val available = meta.versionCode > installedCode
        val out = JSONObject()
            .put("updateAvailable", available)
            .put("latestVersion", meta.version)
            .put("latestVersionCode", meta.versionCode)
            .put("source", meta.source)
        if (available) {
            out.put("version", meta.version)
                .put("versionCode", meta.versionCode)
                .put("changelog", meta.changelog)
                .put("url", meta.url)
                .put("size", meta.size)
                .put("sha256", meta.sha256)
                .put("apkSha256", meta.sha256)
                .put("isZip", false)
                .put("assetName", meta.assetName)
        }
        return out
    }

    private fun xmlUnescape(text: String): String = text
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: ""
        }
        .replace("&amp;", "&")

    /** Fallback route 2: releases/latest redirect (no-follow)
     * names the tag; releases.atom must contain that exact tag's
     * entry, whose body carries versionCode + per-ABI SHA lines.
     * The asset URL is constructed pinned, size comes from HEAD,
     * and a missing hash fails closed. */
    private fun fetchAtomFallback(): UpdateMeta {
        val latest = metaRequest(
            "https://github.com/$GITHUB_USER/$GITHUB_REPO/releases/latest",
            "text/html",
        )
        val location = latest.headers["location"]
        if (latest.code !in 301..308 || location.isNullOrBlank()) {
            if (latest.code == 403 || latest.code == 429) throw httpFailure(latest)
            throw MetaFailure("network_error")
        }
        val tag = Regex("""/releases/tag/(v\d+\.\d+\.\d+)$""")
            .find(location.trim())?.groupValues?.get(1)
            ?: throw MetaFailure("invalid_update_manifest")
        val version = tag.removePrefix("v")
        val tuple = TAG_REGEX.matchEntire(version)?.let {
            Triple(
                it.groupValues[1].toIntOrNull() ?: 0,
                it.groupValues[2].toIntOrNull() ?: 0,
                it.groupValues[3].toIntOrNull() ?: 0,
            )
        } ?: throw MetaFailure("invalid_update_manifest")

        val (atomText, _, atomNotModified) = metaGet(
            "https://github.com/$GITHUB_USER/$GITHUB_REPO/releases.atom",
            "application/atom+xml, application/xml, text/xml",
        )
        if (atomNotModified || atomText == null) {
            // 304 with no stored atom body to parse: re-read fresh.
            val (fresh, _, _) = metaGet(
                "https://github.com/$GITHUB_USER/$GITHUB_REPO/releases.atom",
                "application/atom+xml, application/xml, text/xml",
                useEtag = false,
            )
            return parseAtomEntry(fresh ?: throw MetaFailure("network_error"), tag, version, tuple)
        }
        return parseAtomEntry(atomText, tag, version, tuple)
    }

    private fun parseAtomEntry(
        atomText: String,
        tag: String,
        version: String,
        tuple: Triple<Int, Int, Int>,
    ): UpdateMeta {
        val entries = Regex("""(?s)<entry>(.*?)</entry>""").findAll(atomText)
            .map { it.groupValues[1] }.toList()
        val entry = entries.firstOrNull { e ->
            Regex("""<id>[^<]*/releases/tag/${Regex.escape(tag)}</id>""").containsMatchIn(e) ||
                e.contains("/releases/tag/$tag\"") ||
                e.contains("/releases/tag/$tag<")
        } ?: throw MetaFailure("invalid_update_manifest")
        val rawContent = Regex("""(?s)<content[^>]*>(.*?)</content>""")
            .find(entry)?.groupValues?.get(1)
            ?: throw MetaFailure("invalid_update_manifest")
        val body = xmlUnescape(rawContent)
            .replace(Regex("""(?i)<br\s*/?>"""), "\n")
            .replace(Regex("""(?s)<[^>]+>"""), "")
        val versionCode = VC_BODY_REGEX.find(body)?.groupValues?.get(1)?.toLongOrNull()
            ?: derivedVersionCode(tuple)
        if (versionCode != derivedVersionCode(tuple)) {
            throw MetaFailure("invalid_update_manifest")
        }
        val chosenAbi = Build.SUPPORTED_ABIS.firstOrNull { it in EXPECTED_ASSET_ABIS }
            ?: "universal"
        val perAbi = parsePerAbiSha256(body)
        val sha = if (chosenAbi == "universal") {
            APK_SHA_BODY_REGEX.find(body)?.groupValues?.get(1)?.lowercase()
        } else {
            perAbi[chosenAbi]
        } ?: throw MetaFailure("missing_apk_hash")
        if (!SHA256_REGEX.matches(sha)) throw MetaFailure("missing_apk_hash")
        val assetName = "ZaynPlay-$version-$chosenAbi.apk"
        val url =
            "https://github.com/$GITHUB_USER/$GITHUB_REPO/releases/download/$tag/$assetName"
        // HEAD (pinned manual redirects) for the real size.
        var current = url
        var hops = 0
        var size = -1L
        while (true) {
            val resp = metaRequest(current, "application/vnd.android.package-archive", head = true)
            when {
                resp.code in 301..308 -> {
                    val next = resp.headers["location"]?.let {
                        try { java.net.URI(current).resolve(it).toString() }
                        catch (e: Exception) { null }
                    } ?: throw MetaFailure("network_error")
                    if (!isPinnedMetaUrl(next) || ++hops > 5) {
                        throw MetaFailure("network_error")
                    }
                    current = next
                }
                resp.code == 200 -> {
                    size = resp.headers["content-length"]?.toLongOrNull() ?: -1L
                    break
                }
                resp.code == 404 -> throw MetaFailure("no_usable_asset")
                else -> throw httpFailure(resp)
            }
        }
        if (size <= 0 || size > MAX_APK_BYTES) throw MetaFailure("no_usable_asset")
        return UpdateMeta(
            version = version,
            versionCode = versionCode,
            changelog = body.trim(),
            assetName = assetName,
            url = url,
            size = size,
            sha256 = sha,
            source = "atom",
        )
    }

    /** Route order: manifest -> atom -> Worker mirror. Fallback
     * only on manifest 404/invalid/network/rate-limit; a valid
     * manifest answer (even "no update") is final. */
    private fun fetchUpdateMeta(lastGood: UpdateMeta?): UpdateMeta {
        var firstFailure: MetaFailure? = null
        try {
            val (text, _, notModified) = metaGet(MANIFEST_URL, "application/json")
            if (notModified) {
                // 304: last-good is still current; caller recomputes
                // updateAvailable against the installed version.
                if (lastGood != null) return lastGood
                val (fresh, _, _) = metaGet(MANIFEST_URL, "application/json", useEtag = false)
                return parseUpdateManifest(
                    fresh ?: throw MetaFailure("network_error"), "manifest",
                )
            }
            return parseUpdateManifest(
                text ?: throw MetaFailure("network_error"), "manifest",
            )
        } catch (e: MetaFailure) {
            firstFailure = e
            EngineLogger.log("updater", "manifest route failed: ${e.error}")
        }
        try {
            return fetchAtomFallback()
        } catch (e: MetaFailure) {
            EngineLogger.log("updater", "atom route failed: ${e.error}")
            if (firstFailure == null) firstFailure = e
            if (e.rateLimited && firstFailure?.rateLimited != true) firstFailure = e
        }
        try {
            val (text, _, notModified) = metaGet(WORKER_MANIFEST_URL, "application/json")
            if (notModified) {
                if (lastGood != null) return lastGood
                val (fresh, _, _) = metaGet(
                    WORKER_MANIFEST_URL, "application/json", useEtag = false,
                )
                return parseUpdateManifest(
                    fresh ?: throw MetaFailure("network_error"), "worker",
                )
            }
            return parseUpdateManifest(
                text ?: throw MetaFailure("network_error"), "worker",
            )
        } catch (e: MetaFailure) {
            EngineLogger.log("updater", "worker route failed: ${e.error}")
            // Honest error priority: a rate limit anywhere (with its
            // Retry-After) outranks a generic network failure; a
            // missing hash outranks both — it is not retryable soon.
            val failures = listOfNotNull(firstFailure, e)
            throw failures.firstOrNull { it.error == "missing_apk_hash" }
                ?: failures.firstOrNull { it.rateLimited }
                ?: e
        }
    }

    // (v2.1.28 Fix 3, kept) One shared check: concurrent callers
    // serialise on one flight. (v2.9.0) The success cache and the
    // failure backoff are persisted device-locally (own
    // SharedPreferences file — never settings sync, never another
    // account's state), so process death cannot reset them into a
    // request storm.
    private val checkMutex = Mutex()

    suspend fun checkUpdate(manual: Boolean = false): JSONObject {
        cleanupStaleUpdateFiles()
        return checkMutex.withLock { checkUpdateLocked(manual) }
    }

    private fun checkUpdateLocked(manual: Boolean): JSONObject {
        val (installedCode, _) = installedVersion()
        val prefs = metaPrefs()
        val now = System.currentTimeMillis()
        val lastGood = prefs.getString(KEY_LAST_GOOD, null)?.let {
            try { metaFromJson(JSONObject(it)) } catch (e: Exception) { null }
        }
        val checkedAt = prefs.getLong(KEY_CHECKED_AT, 0L)
        val retryAt = prefs.getLong(KEY_RETRY_AT, 0L)
        val highestSeen = prefs.getLong(KEY_HIGHEST_SEEN_VC, 0L)

        // Success cache: non-manual checks reuse a fresh last-good
        // for 5 minutes. Manual checks bypass it — but never a
        // rate-limit retryAt.
        if (!manual && lastGood != null && now - checkedAt < SUCCESS_CACHE_MS &&
            checkedAt > 0L
        ) {
            return metaRecord(lastGood, installedCode)
        }
        if (retryAt > now) {
            val rateLimited = prefs.getBoolean(KEY_RETRY_RATE_LIMITED, false)
            if (rateLimited) {
                // Honest wait, never "up to date". A still-valid
                // last-good update stays visible via latest* fields
                // only when it is newer than installed.
                val out = JSONObject()
                    .put("updateAvailable", false)
                    .put("error", if (rateLimited) "rate_limited" else "network_error")
                    .put("retryAt", retryAt)
                if (lastGood != null && lastGood.versionCode > installedCode) {
                    out.put("latestVersion", lastGood.version)
                        .put("latestVersionCode", lastGood.versionCode)
                }
                return out
            }
            // Non-manual inside a network/5xx backoff with a
            // last-good record: serve it (recomputed) instead of
            // hammering; without one, report the honest wait.
            // A manual check may retry a network failure at once.
            if (!manual) {
                if (lastGood != null) return metaRecord(lastGood, installedCode)
                return JSONObject()
                    .put("updateAvailable", false)
                    .put("error", "network_error")
                    .put("retryAt", retryAt)
            }
        }

        val meta = try {
            fetchUpdateMeta(lastGood)
        } catch (e: MetaFailure) {
            val failCount = prefs.getInt(KEY_FAIL_COUNT, 0) + 1
            val backoffMs = e.retryAfterMs ?: minOf(
                BACKOFF_BASE_MS shl minOf(failCount - 1, 6),
                BACKOFF_MAX_MS,
            )
            val newRetryAt = now + backoffMs
            prefs.edit()
                .putInt(KEY_FAIL_COUNT, failCount)
                .putLong(KEY_RETRY_AT, newRetryAt)
                .putBoolean(KEY_RETRY_RATE_LIMITED, e.rateLimited)
                .apply()
            val out = JSONObject()
                .put("updateAvailable", false)
                .put("error", e.error)
                .put("retryAt", newRetryAt)
            if (lastGood != null && lastGood.versionCode > installedCode) {
                out.put("latestVersion", lastGood.version)
                    .put("latestVersionCode", lastGood.versionCode)
            }
            return out
        }

        // Anti-rollback: a route answering with an older version
        // than one already seen (stale mirror, replayed manifest)
        // must never hide the newer update or report up-to-date.
        if (meta.versionCode < highestSeen) {
            EngineLogger.log(
                "updater",
                "rollback refused: route vc=${meta.versionCode} highestSeen=$highestSeen",
            )
            if (lastGood != null && lastGood.versionCode >= highestSeen) {
                prefs.edit().putLong(KEY_CHECKED_AT, now).apply()
                return metaRecord(lastGood, installedCode)
            }
            return JSONObject()
                .put("updateAvailable", false)
                .put("error", "network_error")
                .put("retryAt", now + BACKOFF_BASE_MS)
        }

        prefs.edit()
            .putString(KEY_LAST_GOOD, metaToJson(meta).toString())
            .putLong(KEY_CHECKED_AT, now)
            .putLong(KEY_HIGHEST_SEEN_VC, maxOf(highestSeen, meta.versionCode))
            .putLong(KEY_RETRY_AT, 0L)
            .putInt(KEY_FAIL_COUNT, 0)
            .putBoolean(KEY_RETRY_RATE_LIMITED, false)
            .apply()
        return metaRecord(meta, installedCode)
    }

    /** (cache audit) Delete update files that can never install:
     * a cached APK whose versionCode is already installed (or older,
     * or unparseable — a partial left by process death) and any
     * leftover ZIP (extraction deletes it on success; a survivor is
     * an interrupted download with no resume path). Before this, the
     * ~38 MB APK of the version just installed sat in cacheDir until
     * the NEXT update download, and Clear cache preserved it too.
     * A NEWER cached APK (downloaded, awaiting Install) is kept, and
     * nothing is touched while a download is writing. Reinstall of
     * the current version re-downloads on no_apk (AccountViewModel),
     * so removing the ==installed copy breaks no flow. */
    fun cleanupStaleUpdateFiles() {
        if (downloadActive) return
        try {
            val zipFile = File(context.cacheDir, "ZaynPlay.zip")
            if (zipFile.exists()) zipFile.delete()
            // (phase2) Identity-bound .part + sidecar survive for
            // resume; a sidecar-less partial is garbage.
            if (!File(context.cacheDir, "ZaynPlay.update.json").exists()) {
                File(context.cacheDir, "ZaynPlay.apk.part").delete()
                File(context.cacheDir, "ZaynPlay.zip.part").delete()
            }
            val apkFile = File(context.cacheDir, "ZaynPlay.apk")
            if (!apkFile.exists()) return
            val info = readApkInfo(apkFile)
            val (installedCode, _) = installedVersion()
            if (info == null || info.packageName != EXPECTED_PACKAGE ||
                info.versionCode <= installedCode
            ) {
                if (apkFile.delete()) {
                    EngineLogger.log("updater", "stale cached update APK removed")
                }
            }
        } catch (e: Exception) {
        }
    }

    // (v2.8.2) Update notifications removed: progress and the
    // downloaded state are shown in-app only (Update screen +
    // popup/banner); the updNotify setting still gates the
    // in-app popup in MainActivity.

    /**
     * (v1.0.2) Android 8+ needs the per-app unknown-sources grant before
     * ANY install intent can work — and the V1.0.1 APK did not even declare
     * REQUEST_INSTALL_PACKAGES, so the grant could never be given. Check
     * FIRST (before the ~75 MB download): if the grant is missing, open
     * this app's "Install unknown apps" screen and report
     * install_permission, so the user grants it and taps again instead of
     * downloading for nothing.
     */
    private fun ensureInstallPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            EngineLogger.log("updater", "unknown-sources grant missing — opening Settings")
            val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            // (v2.1.28) Never let a failed Settings launch escape as
            // an unnamed exception (downloadUpdate calls this before
            // its try): report install_permission so the UI shows
            // the honest "grant permission, try again" message.
            try {
                context.startActivity(settingsIntent)
            } catch (e: Exception) {
                EngineLogger.log("updater", "unknown-sources Settings launch failed")
            }
            return false
        }
        return true
    }

    private fun fireInstaller(file: File): JSONObject {
        val uri: Uri = FileProvider.getUriForFile(
            context, "${context.packageName}.provider", file,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            setDataAndType(uri, "application/vnd.android.package-archive")
        }
        context.startActivity(intent)
        return JSONObject().put("started", true)
    }

    /** Extract the single APK from a ZIP. Returns null on success, else
     * a named error. Rejects 0 or >1 APK entries, path-traversal names,
     * >50 entries, and >250 MB extracted total (zip-slip / zip-bomb). */
    private fun extractSingleApk(zipFile: File, outFile: File): String? {
        var apkCount = 0
        var entries = 0
        var totalOut = 0L
        try {
            ZipInputStream(FileInputStream(zipFile)).use { zin ->
                var entry = zin.nextEntry
                while (entry != null) {
                    entries++
                    if (entries > MAX_ZIP_ENTRIES) return "verification_failed:zip_entries"
                    val name = entry.name
                    if (!entry.isDirectory) {
                        if (name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                            return "verification_failed:zip_entries"
                        }
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkCount++
                            if (apkCount > 1) return "verification_failed:zip_entries"
                            outFile.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = zin.read(buf)
                                    if (n < 0) break
                                    totalOut += n
                                    if (totalOut > MAX_EXTRACTED_BYTES) return "verification_failed:zip_entries"
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                    }
                    zin.closeEntry()
                    entry = zin.nextEntry
                }
            }
        } catch (e: Exception) {
            return "verification_failed:zip_entries"
        }
        if (apkCount != 1) return "verification_failed:zip_entries"
        return null
    }

    /**
     * Download the update. ZIP assets go to cacheDir/ZaynPlay.zip,
     * are verified, and the single APK inside is extracted to
     * cacheDir/ZaynPlay.apk; legacy APK assets download straight to
     * the .apk. When [autoInstall] is true (default) the system
     * installer fires at once, as before; when false the file stays
     * for the in-app Install pop-up, which calls [installDownloadedApk].
     * Expected metadata (size/sha256/apkSha256/versionCode) comes from
     * the stored update record; when missing, the newest release is
     * looked up by URL. A verification failure deletes the file and
     * returns a named error — the installer never fires on bad bytes.
     */
    // (v2.1.29 E-22) One update download at a time.
    private val downloadMutex = Mutex()

    // (v2.1.33) Last real download progress, polled by the Update
    // screen (appUpdateProgress arm) so the in-app bar shows the
    // true percentage + bytes, not an indeterminate spinner.
    @Volatile private var lastDownloadedBytes: Long = 0
    @Volatile private var lastTotalBytes: Long = -1
    // downloadActive lives in the companion (cache audit, see there).

    fun downloadProgress(): JSONObject = JSONObject()
        .put("active", downloadActive)
        .put("downloadedBytes", lastDownloadedBytes)
        .put("totalBytes", lastTotalBytes)
        .put("pct", if (lastTotalBytes > 0) ((lastDownloadedBytes * 100) / lastTotalBytes).toInt().coerceIn(0, 100) else -1)

    suspend fun downloadUpdate(
        url: String,
        autoInstall: Boolean = true,
        expectedSize: Long = -1,
        expectedSha256: String? = null,
        expectedVersionCode: Long = -1,
        expectedApkSha256: String? = null,
    ): JSONObject = downloadMutex.withLock {
        try {
            downloadUpdateLocked(url, autoInstall, expectedSize, expectedSha256, expectedVersionCode, expectedApkSha256)
        } finally {
            downloadActive = false
        }
    }

    private suspend fun downloadUpdateLocked(
        url: String,
        autoInstall: Boolean = true,
        expectedSize: Long = -1,
        expectedSha256: String? = null,
        expectedVersionCode: Long = -1,
        expectedApkSha256: String? = null,
    ): JSONObject {
        if (url.isBlank()) return JSONObject().put("started", false)
        // (security/play-protect-audit) The update APK may only come
        // from this project's official GitHub release assets over
        // HTTPS. The SHA-256 + signing-certificate verification
        // below already rejects wrong bytes; this allowlist stops
        // the download leg itself from ever fetching an APK from
        // anywhere else, even if a stored record was tampered with.
        val updateUri = try { Uri.parse(url) } catch (e: Exception) { null }
        val updateHost = updateUri?.host?.lowercase()
        if (updateUri?.scheme?.lowercase() != "https" ||
            (updateHost != "github.com" &&
                updateHost != "objects.githubusercontent.com" &&
                updateHost != "release-assets.githubusercontent.com")
        ) {
            EngineLogger.log("updater", "refused update URL outside official GitHub release hosts")
            return JSONObject().put("started", false)
                .put("error", "verification_failed:insecure_url")
        }
        if (!ensureInstallPermission()) {
            return JSONObject().put("started", false).put("error", "install_permission")
        }
        // Fill missing expectations from the newest release (URL match).
        var expSize = expectedSize
        var expSha = expectedSha256
        var expVc = expectedVersionCode
        var expApkSha = expectedApkSha256
        if (expSize < 0 || expSha == null || expVc < 0 || expApkSha == null) {
            try {
                val meta = checkUpdate()
                if (meta.str("url", "") == url) {
                    if (expSize < 0) expSize = meta.optLong("size", -1)
                    if (expSha == null) expSha = meta.str("sha256", "").ifBlank { null }
                    if (expVc < 0) expVc = meta.optLong("versionCode", -1)
                    if (expApkSha == null) expApkSha = meta.str("apkSha256", "").ifBlank { null }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Lookup is best-effort; the JS-supplied record is primary.
            }
        }
        val isZip = url.substringBefore("?").substringBefore("#").endsWith(".zip", ignoreCase = true)
        // (audit W9-U-B) Fail closed at the download leg too: a ZIP URL
        // with no expected APK hash (no `APK SHA-256:` line in the
        // release body) must never reach verifyApk with a null hash —
        // that would install the extracted APK without any hash check.
        // The checkUpdate gate above normally prevents such a record
        // from existing; this is the enforcement point for
        // direct/legacy callers.
        // (security/play-protect-audit) Fail closed for APK assets
        // too: with neither the asset digest nor the APK hash there
        // is no hash check at all, so refuse instead of relying on
        // the certificate check alone.
        if (!isZip && expSha == null && expApkSha == null) {
            EngineLogger.log("updater", "APK download refused: no SHA-256 in release metadata")
            return JSONObject().put("started", false).put("error", "missing_apk_hash")
        }
        if (isZip && expApkSha == null) {
            EngineLogger.log("updater", "ZIP download refused: no APK SHA-256 in release body")
            return JSONObject().put("started", false).put("error", "missing_zip_hash")
        }
        val apkFile = File(context.cacheDir, "ZaynPlay.apk")
        val zipFile = File(context.cacheDir, "ZaynPlay.zip")
        // (v1.0.20 P20-B9) A verified cached APK for this update is
        // reused, not deleted and re-downloaded on a slow link.
        if (expApkSha != null && expVc > 0 && apkFile.exists()) {
            val reuseErr = verifyApk(
                apkFile,
                expectedSize = -1,
                expectedSha256 = expApkSha,
                expectedVersionCode = expVc,
                requireNewer = false,
            )
            if (reuseErr == null) {
                EngineLogger.log("updater", "cached APK verified for v$expVc — reusing, no re-download")
                // (v2.1.29 E-22) Reuse honours autoInstall + notification
                // exactly like a fresh download.
                if (!autoInstall) {
                    return JSONObject().put("started", true).put("downloaded", true).put("reused", true)
                }
                return try {
                    fireInstaller(apkFile).put("downloaded", true).put("reused", true)
                } catch (e: Exception) {
                    JSONObject().put("started", false).put("downloaded", true)
                        .put("reused", true).put("error", "install_failed")
                }
            }
        }
        // (v1.0.14 P4 rank 8) The target files are declared outside the
        // try so the CancellationException path below can delete the
        // partial download.
        val file = if (isZip) zipFile else apkFile
        // (phase2) Interrupted-download resume: bytes land in
        // <final>.part bound to this exact update identity by a
        // sidecar; installer only ever sees the renamed, verified
        // final file. Cancel/IO failure/process death keep the
        // partial; identity mismatch discards it, never appends.
        val partFile = File(context.cacheDir, file.name + ".part")
        val sidecar = File(context.cacheDir, "ZaynPlay.update.json")
        return try {
            val identity = JSONObject().put("url", url).put("expSize", expSize)
                .put("expSha", expSha ?: "").put("expApkSha", expApkSha ?: "")
                .put("expVc", expVc).put("isZip", isZip)
            val saved = try { JSONObject(sidecar.readText()) } catch (e: Exception) { null }
            val identityMatches = saved != null &&
                listOf("url", "expSize", "expSha", "expApkSha", "expVc", "isZip")
                    .all { saved.opt(it).toString() == identity.opt(it).toString() }
            var etag: String? = null
            var lastMod: String? = null
            if (!identityMatches) {
                partFile.delete(); sidecar.delete()
                // Stale final from a different update must not stay
                // installable while this one downloads.
                apkFile.delete()
            } else {
                etag = saved!!.optString("etag").ifBlank { null }
                lastMod = saved.optString("lastModified").ifBlank { null }
            }
            zipFile.delete()
            apkFile.delete()
            downloadActive = true
            lastDownloadedBytes = if (partFile.exists()) partFile.length() else 0L
            lastTotalBytes = expSize
            try { onProgress(lastDownloadedBytes, expSize) } catch (e: Exception) { }
            downloadResumable(url, partFile, expSize, etag, lastMod) { e, lm ->
                try {
                    sidecar.writeText(
                        JSONObject(identity.toString())
                            .put("etag", e ?: "").put("lastModified", lm ?: "").toString(),
                    )
                } catch (ex: Exception) { }
            }
            // Complete .part only past this point: size+SHA gate
            // BEFORE rename to the installable final name.
            if (!partFile.exists() || partFile.length() <= 0) {
                partFile.delete(); sidecar.delete()
                return JSONObject().put("started", false).put("error", "download_empty")
            }
            if (expSize > 0 && partFile.length() != expSize) {
                partFile.delete(); sidecar.delete()
                return JSONObject().put("started", false)
                    .put("error", "verification_failed:size")
            }
            if (expSha != null && sha256Hex(partFile) != expSha.lowercase()) {
                partFile.delete(); sidecar.delete()
                return JSONObject().put("started", false)
                    .put("error", "verification_failed:sha256")
            }
            file.delete()
            if (!partFile.renameTo(file)) {
                partFile.copyTo(file, overwrite = true); partFile.delete()
            }
            sidecar.delete()
            lastDownloadedBytes = file.length()
            lastTotalBytes = if (expSize > 0) expSize else file.length()
            try { onProgress(lastDownloadedBytes, lastTotalBytes) } catch (e: Exception) { }
            if (isZip) {
                val extractErr = extractSingleApk(zipFile, apkFile)
                if (extractErr != null) {
                    zipFile.delete()
                    apkFile.delete()
                    return JSONObject().put("started", false).put("error", extractErr)
                }
                zipFile.delete()
                val apkErr = verifyApk(
                    apkFile,
                    expectedSize = -1,
                    expectedSha256 = expApkSha,
                    expectedVersionCode = expVc,
                    requireNewer = true,
                )
                if (apkErr != null) {
                    apkFile.delete()
                    return JSONObject().put("started", false).put("error", apkErr)
                }
            } else {
                val apkErr = verifyApk(
                    apkFile,
                    expectedSize = expSize,
                    // Asset digest, else the APK hash line: one of
                    // the two is guaranteed present by the
                    // fail-closed check above.
                    expectedSha256 = expSha ?: expApkSha,
                    expectedVersionCode = expVc,
                    requireNewer = true,
                )
                if (apkErr != null) {
                    apkFile.delete()
                    return JSONObject().put("started", false).put("error", apkErr)
                }
            }
            if (!autoInstall) {
                // (v2.1.28) Verified + waiting for the in-app Install
                // tap: progress notification becomes "downloaded".
                return JSONObject().put("started", true).put("downloaded", true)
            }
            // (v2.1.28) A failed installer launch must not be reported
            // as a failed download (the old catch-all did exactly
            // that): the verified APK stays, the error is named, and
            // the "downloaded" notification points back into the app.
            try {
                fireInstaller(apkFile)
            } catch (e: Exception) {
                EngineLogger.log("updater", "install intent failed after download")
                JSONObject().put("started", false).put("downloaded", true).put("error", "install_failed")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // (phase2) Cancelled: keep .part+sidecar for resume.
            // The partial is never at the installable final path.
            throw e
        } catch (e: Exception) {
            // (phase2) IO failure keeps .part+sidecar for resume;
            // verification failures above delete their own
            // complete-but-wrong file before returning.
            EngineLogger.log("updater", "download failed")
            JSONObject().put("started", false).put("error", "download_failed")
        }
    }

    /** (phase2) Ranged download into [partFile] with the shared
     * ResumeLogic decisions: append only with Content-Range proof
     * plus If-Range or 64 KiB overlap proof; 200 rewrites; short
     * 206 loops; 416 completes only on exact total match; body
     * never streams past the declared asset size. */
    private suspend fun downloadResumable(
        url: String,
        partFile: File,
        expSize: Long,
        etagIn: String?,
        lastModIn: String?,
        onValidators: (String?, String?) -> Unit,
    ) {
        var etag = etagIn
        var lastMod = lastModIn
        var freshRestarts = 0
        val client = app.baseClient.newBuilder()
            .apply {
                interceptors().removeAll {
                    it is com.lagradost.cloudstream3.network.CloudflareKiller
                }
            }
            .cache(null)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
        while (true) {
            currentCoroutineContext().ensureActive()
            val partial = if (partFile.exists()) partFile.length() else 0L
            if (expSize > 0 && partial == expSize) return
            if (expSize > 0 && partial > expSize) {
                partFile.delete()
                if (++freshRestarts > 2) throw IOException("update partial oversized")
                continue
            }
            val validator = ResumeLogic.ifRange(etag, lastMod)
            val reqOffset = ResumeLogic.requestOffset(partial, validator != null)
            val overlap = partial - reqOffset
            val tail = if (overlap > 0) {
                RandomAccessFile(partFile, "r").use { raf ->
                    raf.seek(reqOffset)
                    ByteArray(overlap.toInt()).also { raf.readFully(it) }
                }
            } else ByteArray(0)
            val request = Request.Builder().url(url).apply {
                if (partial > 0) header("Range", "bytes=$reqOffset-")
                if (partial > 0 && validator != null) header("If-Range", validator)
            }.build()
            var restartFresh = false
            var complete = false
            try {
                client.newCall(request).execute().use { resp ->
                    val cr = ResumeLogic.parseContentRange(resp.header("Content-Range"))
                    val cl = resp.header("Content-Length")?.toLongOrNull()
                    when (ResumeLogic.decide(
                        resp.code, reqOffset, cr, cl,
                        expSize.takeIf { it > 0 }, etag, resp.header("ETag"),
                    )) {
                        ResumeLogic.Action.COMPLETE -> complete = true
                        ResumeLogic.Action.RESTART_FRESH -> restartFresh = true
                        ResumeLogic.Action.RETRY ->
                            throw IOException("update HTTP ${resp.code}")
                        ResumeLogic.Action.FATAL ->
                            throw IOException("update HTTP ${resp.code}")
                        ResumeLogic.Action.REWRITE_200, ResumeLogic.Action.APPEND -> {
                            val rewrite = resp.code == 200 && partial > 0
                            resp.header("ETag")?.let { etag = it }
                            resp.header("Last-Modified")?.let { lastMod = it }
                            onValidators(etag, lastMod)
                            val body = resp.body ?: throw IOException("empty body")
                            var written = if (rewrite) 0L else partial
                            var overlapLeft = if (rewrite) 0L else overlap
                            var lastReport = 0L
                            RandomAccessFile(partFile, "rw").use { raf ->
                                if (rewrite) raf.setLength(0)
                                raf.seek(written)
                                body.byteStream().use { input ->
                                    val buf = ByteArray(64 * 1024)
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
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
                                                throw IOException("update overlap mismatch")
                                            }
                                            overlapLeft -= take; off = take
                                        }
                                        if (off < n) {
                                            raf.write(buf, off, n - off); written += n - off
                                        }
                                        if (expSize > 0 && written > expSize) {
                                            throw IOException(
                                                "update download exceeded expected size",
                                            )
                                        }
                                        val now = System.currentTimeMillis()
                                        if (now - lastReport >= 500) {
                                            lastReport = now
                                            lastDownloadedBytes = written
                                            lastTotalBytes = expSize
                                            try { onProgress(written, expSize) } catch (e: Exception) { }
                                        }
                                    }
                                }
                            }
                            if (overlapLeft > 0) throw IOException("update overlap truncated")
                            lastDownloadedBytes = written
                            complete = expSize <= 0 || written == expSize
                        }
                    }
                }
            } catch (e: IOException) {
                if (e.message == "update overlap mismatch") restartFresh = true else throw e
            }
            if (complete) return
            if (restartFresh) {
                if (++freshRestarts > 2) throw IOException("update range restart loop")
                partFile.delete(); etag = null; lastMod = null
                onValidators(null, null)
            }
        }
    }

    /**
     * (v1.0.4) F2: fire the system installer for the already-downloaded
     * update (cacheDir/ZaynPlay.apk). The in-app Install pop-up calls
     * this; "Reinstall" calls it too. (v1.0.20 P20-B10) The cached file
     * is verified against the stored update record (APK hash +
     * versionCode) and the installed cert before firing: a stale file
     * is deleted and reported as `stale_apk` so the UI re-downloads
     * instead of installing the wrong bytes.
     */
    fun installDownloadedApk(
        expectedApkSha256: String? = null,
        expectedVersionCode: Long = -1,
    ): JSONObject {
        if (!ensureInstallPermission()) {
            return JSONObject().put("started", false).put("error", "install_permission")
        }
        // (phase2) No hash/version binding = no install.
        if (expectedApkSha256.isNullOrBlank() || expectedVersionCode <= 0) {
            return JSONObject().put("started", false).put("error", "stale_apk")
        }
        val file = File(context.cacheDir, "ZaynPlay.apk")
        if (!file.exists() || file.length() <= 0) {
            return JSONObject().put("started", false).put("error", "no_apk")
        }
        val err = verifyApk(
            file,
            expectedSize = -1,
            expectedSha256 = expectedApkSha256,
            expectedVersionCode = expectedVersionCode,
            requireNewer = false,
        )
        if (err != null) {
            file.delete()
            // A file that no longer matches the advertised update is
            // stale (re-download); a cert/package/unparseable failure
            // is reported verbatim — it must never install.
            val code = if (err == "verification_failed:size" ||
                err == "verification_failed:sha256" ||
                err == "verification_failed:version"
            ) {
                "stale_apk"
            } else {
                err
            }
            return JSONObject().put("started", false).put("error", code)
        }
        return try {
            val result = fireInstaller(file)
            // (v2.1.28) The system installer owns the flow now; the
            // "downloaded" notification has done its job.
            result
        } catch (e: Exception) {
            // (v2.1.28) Named error, never a bare started:false — the
            // UI must be able to say the install did not start.
            EngineLogger.log("updater", "install intent failed")
            JSONObject().put("started", false).put("error", "install_failed")
        }
    }
}
