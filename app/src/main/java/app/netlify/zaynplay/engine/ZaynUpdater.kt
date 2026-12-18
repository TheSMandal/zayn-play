package app.netlify.zaynplay.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.lagradost.cloudstream3.app
import java.io.File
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
 * - When an update is found, a real system notification is posted
 *   once per version (F7 remainder), reusing the NotificationCompat
 *   pattern from ZaynDownloads; POST_NOTIFICATIONS is already
 *   declared in the manifest and posting is best-effort.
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
    private val context: Context,
    // (v1.0.4) F3: progress callback (downloadedBytes, totalBytes; total -1 when unknown).
    private val onProgress: (Long, Long) -> Unit = { _, _ -> },
) {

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
        // (v1.0.25 F) Release asset names (renamed by the
        // assembly coordinator from the CI split outputs):
        // ZaynPlay-1.0.25-<abi>.apk / ZaynPlay-1.0.25-universal.apk.
        // x86_64 precedes x86 so the shorter token can never
        // match the longer name.
        private val SUPPORTED_ABI_TOKENS =
            listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        private const val UPDATE_CHANNEL_ID = "app.netlify.zaynplay.updates"
        private const val UPDATE_NOTIF_ID = 3200
        // (v2.1.28) Download-progress notification id — separate from
        // the update-found one so progress never replaces it.
        private const val DOWNLOAD_NOTIF_ID = 3201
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

    /**
     * (v1.0.25 F) ABI-aware asset selection — pure logic, no
     * Android calls except the [deviceAbis] passed in (normally
     * `Build.SUPPORTED_ABIS`, most-preferred first).
     * 1. Walk the device ABIs IN ORDER; the first ABI whose asset
     *    (`ZaynPlay-1.0.25-<abi>.apk`, matched by the `-<abi>.apk`
     *    name suffix) exists wins.
     * 2. Else the universal APK (`-universal.apk`).
     * 3. Else null — the caller falls through to the unchanged
     *    legacy ZIP / single-APK picks (old ZIP-only releases).
     * ZIP assets never match here (the `.apk` suffix check
     * excludes them); matching is by name suffix, not
     * `content_type`.
     */
    private fun selectApkAsset(assets: JSONArray, deviceAbis: Array<String>): JSONObject? {
        for (abi in deviceAbis) {
            for (j in 0 until assets.length()) {
                val a = assets.optJSONObject(j) ?: continue
                if (a.str("name", "").endsWith("-$abi.apk", ignoreCase = true)) return a
            }
        }
        for (j in 0 until assets.length()) {
            val a = assets.optJSONObject(j) ?: continue
            if (a.str("name", "").endsWith("-universal.apk", ignoreCase = true)) return a
        }
        return null
    }

    /** (v1.0.25 F) The ABI token of a per-ABI asset name, or null
     * for the universal asset / anything else. */
    private fun abiTokenOfAsset(name: String): String? {
        for (abi in SUPPORTED_ABI_TOKENS) {
            if (name.endsWith("-$abi.apk", ignoreCase = true)) return abi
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

    /** (v1.0.20 P20-B1/B4) Check github.com/TheSMandal/zayn-play/releases
     * for a newer release. Version from `tag_name`, never the asset
     * filename; the newest non-prerelease release is the ONLY candidate
     * — no fallback to an older release. The result ALWAYS carries
     * `latestVersion`/`latestVersionCode` when a newest release was
     * seen, so the UI can display it instead of a bare false; failures
     * carry a named `error` and are never reported as "up to date". */
    // (v2.1.28 Fix 3) One shared check: the Home banner, the launch
    // popup and the Update screen each ran their own full GitHub
    // releases fetch per cold start (2-3 unauthenticated calls;
    // 60/hr/IP limit — rate-limiting then failed ALL of them).
    // Concurrent callers now serialise on one flight, and a
    // successful non-manual result is reused for 5 minutes (v2.7.2 update-popup watcher). A
    // manual check (Settings -> Update button) always fetches
    // fresh; it still joins an in-flight flight instead of
    // starting a parallel fetch. Errors are never cached.
    private val checkMutex = Mutex()
    @Volatile private var cachedCheck: JSONObject? = null
    @Volatile private var cachedCheckAtMs: Long = 0L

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

    suspend fun checkUpdate(manual: Boolean = false): JSONObject {
        cleanupStaleUpdateFiles()
        if (!manual) {
            cachedCheck?.let {
                if (System.currentTimeMillis() - cachedCheckAtMs < 5 * 60_000L) {
                    return JSONObject(it.toString())
                }
            }
        }
        return checkMutex.withLock {
            if (!manual) {
                cachedCheck?.let {
                    if (System.currentTimeMillis() - cachedCheckAtMs < 5 * 60_000L) {
                        return@withLock JSONObject(it.toString())
                    }
                }
            }
            val result = checkUpdateLocked()
            if (result.str("error", "").isBlank()) {
                cachedCheck = JSONObject(result.toString())
                cachedCheckAtMs = System.currentTimeMillis()
            }
            result
        }
    }

    private suspend fun checkUpdateLocked(): JSONObject {
        val (installedCode, installedName) = installedVersion()
        val releasesText = try {
            app.get(
                url = "https://api.github.com/repos/$GITHUB_USER/$GITHUB_REPO/releases?per_page=5",
                headers = mapOf("Accept" to "application/vnd.github.v3+json"),
            ).text
        } catch (e: Exception) {
            EngineLogger.log("updater", "releases fetch failed")
            return JSONObject()
                .put("updateAvailable", false)
                .put("error", "network_error")
        }
        val releases = try {
            JSONArray(releasesText)
        } catch (e: Exception) {
            // (v0.2.11) C-14: a GitHub rate-limit returns a JSON object,
            // not an array — report it, never silent "up to date".
            val errCode = if (releasesText.contains("rate limit", ignoreCase = true)) "rate_limited" else "network_error"
            return JSONObject().put("updateAvailable", false).put("error", errCode)
        }
        // Newest non-prerelease release by tag tuple.
        var newest: JSONObject? = null
        var newestTuple = Triple(0, 0, 0)
        for (i in 0 until releases.length()) {
            val rel = releases.optJSONObject(i) ?: continue
            if (rel.optBoolean("prerelease", false)) continue
            val tag = rel.str("tag_name", "")
            val m = TAG_REGEX.matchEntire(tag.trim()) ?: continue
            val tuple = Triple(
                m.groupValues[1].toIntOrNull() ?: 0,
                m.groupValues[2].toIntOrNull() ?: 0,
                m.groupValues[3].toIntOrNull() ?: 0,
            )
            val newer = tuple.first > newestTuple.first ||
                (tuple.first == newestTuple.first && tuple.second > newestTuple.second) ||
                (tuple.first == newestTuple.first && tuple.second == newestTuple.second && tuple.third > newestTuple.third)
            if (newest == null || newer) {
                newest = rel
                newestTuple = tuple
            }
        }
        if (newest == null) {
            return JSONObject().put("updateAvailable", false).put("error", "no_usable_asset")
        }
        val remoteName = "${newestTuple.first}.${newestTuple.second}.${newestTuple.third}"
        val body = newest.str("body", "")
        val remoteVc = VC_BODY_REGEX.find(body)?.groupValues?.get(1)?.toLongOrNull()
            ?: derivedVersionCode(newestTuple)
        // (v1.0.25 F) apkSha256 is resolved AFTER asset selection
        // below — it depends on which asset was chosen (per-ABI
        // line, legacy line, or asset digest for APK assets).
        // Usable asset: ABI-aware APK pick first (below), else the
        // legacy ZIP container, else a legacy APK. No usable asset
        // on the NEWEST release is an error, not a reason to offer
        // an older release (downgrade vector).
        val assets = newest.optJSONArray("assets")
        var asset: JSONObject? = null
        var isZip = false
        // (v1.0.25 F) ABI-aware pick FIRST: the APK matching this
        // device (Build.SUPPORTED_ABIS order), else the universal
        // APK. When no APK asset matches (old ZIP-only releases)
        // the unchanged ZIP / legacy-APK picks below still run --
        // the earlier structure is not disturbed.
        if (assets != null) {
            asset = selectApkAsset(assets, Build.SUPPORTED_ABIS)
        }
        if (asset == null && assets != null) {
            for (j in 0 until assets.length()) {
                val a = assets.optJSONObject(j) ?: continue
                if (a.str("content_type") == "application/zip" &&
                    a.str("name").endsWith(".zip", ignoreCase = true)
                ) {
                    asset = a
                    isZip = true
                    break
                }
            }
            if (asset == null) {
                for (j in 0 until assets.length()) {
                    val a = assets.optJSONObject(j) ?: continue
                    if (a.str("content_type") == "application/vnd.android.package-archive" &&
                        a.str("name").endsWith(".apk", ignoreCase = true)
                    ) {
                        // (v2.1.24 U-M0-D4) Legacy single-APK fallback must
                        // not offer another ABI's split: skip an asset whose
                        // name carries a per-ABI suffix (-<abi>.apk) that is
                        // not this device's ABI. Assets with no ABI suffix
                        // (legacy single APK) and the universal APK still pass.
                        val token = abiTokenOfAsset(a.str("name", ""))
                        if (token != null && !Build.SUPPORTED_ABIS.any { it.equals(token, ignoreCase = true) }) continue
                        asset = a
                        isZip = false
                        break
                    }
                }
            }
        }
        if (asset == null) {
            return JSONObject()
                .put("updateAvailable", false)
                .put("latestVersion", remoteName)
                .put("latestVersionCode", remoteVc)
                .put("error", "no_usable_asset")
        }
        val digest = asset.str("digest", "").removePrefix("sha256:")
        val chosenAbi = if (!isZip) abiTokenOfAsset(asset.str("name", "")) else null
        // (v1.0.25 F) APK hash for the CHOSEN file. Per-ABI asset:
        // its `SHA-256 <abi>:` body line, else the asset `digest`
        // (GitHub's own SHA-256 of the uploaded file -- for an APK
        // asset that IS the file's hash). Universal / legacy APK:
        // the `APK SHA-256:` body line, else the digest. ZIP: the
        // body line ONLY, as before -- the ZIP digest is the ZIP
        // file's hash and must never stand in for the extracted
        // APK's hash.
        val apkSha256 = when {
            isZip -> APK_SHA_BODY_REGEX.find(body)?.groupValues?.get(1)?.lowercase()
            chosenAbi != null -> parsePerAbiSha256(body)[chosenAbi]?.lowercase()
                ?: asset.str("digest", "").removePrefix("sha256:").lowercase().takeIf { it.isNotBlank() }
            else -> APK_SHA_BODY_REGEX.find(body)?.groupValues?.get(1)?.lowercase()
                ?: asset.str("digest", "").removePrefix("sha256:").lowercase().takeIf { it.isNotBlank() }
        }
        // (audit W9-U-B) Fail closed: a ZIP release whose body has no
        // `APK SHA-256:` line would otherwise install with NO hash
        // check — verifyApk skips the hash when expectedSha256 is null
        // (:257-259). A ZIP's asset `digest` is the ZIP file's hash
        // and must never stand in for the extracted APK's, so there is
        // no fallback: report a named error instead of an installable
        // record. Only gates an actual update (remoteVc >
        // installedCode); an up-to-date install reports normally below.
        if (isZip && apkSha256 == null && remoteVc > installedCode) {
            return JSONObject()
                .put("updateAvailable", false)
                .put("latestVersion", remoteName)
                .put("latestVersionCode", remoteVc)
                .put("error", "missing_zip_hash")
        }
        val available = remoteVc > installedCode
        val out = JSONObject()
            .put("updateAvailable", available)
            .put("latestVersion", remoteName)
            .put("latestVersionCode", remoteVc)
        if (available) {
            out.put("version", remoteName)
            out.put("versionCode", remoteVc)
            out.put("changelog", body)
            out.put("url", asset.str("browser_download_url", ""))
            out.put("size", asset.optLong("size", -1))
            if (digest.isNotBlank()) out.put("sha256", digest.lowercase())
            if (apkSha256 != null) out.put("apkSha256", apkSha256)
            out.put("isZip", isZip)
            out.put("assetName", asset.str("name", ""))
            notifyUpdateFound(remoteName)
        }
        return out
    }

    /** (v1.0.20 F7 remainder) Post a real system notification the first
     * time a version is found; once per version, best-effort (no
     * permission = silently skipped, never a crash).
     * (v2.1.27 Fix 6) The "Update notifications" toggle (Settings →
     * Backup & Restore) gates this: off means no unsolicited update
     * alerts — no system notification here, and no launch auto popup
     * (MainActivity.maybeShowUpdatePopup reads the same setting). A
     * manual check (Settings → Update) still shows everything
     * in-app, and the Home banner still shows. */
    private fun notifyUpdateFound(version: String) {
        if (!updateNotificationsEnabled()) return
        try {
            val prefs = context.getSharedPreferences("zayn_updater", Context.MODE_PRIVATE)
            if (prefs.getString("notified_version", "") == version) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    UPDATE_CHANNEL_ID,
                    "Zayn Play updates",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { description = "New Zayn Play versions" }
                manager.createNotificationChannel(channel)
            }
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            val pending = launch?.let {
                PendingIntent.getActivity(
                    context, 0, it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            // (v1.0.27 item 2, M6) Notification in the selected app language:
            // appLang is stored via settingsSet (native)
            // as the language NAME ("English"/"Bengali"/...) in the
            // DataStore settings wrapper "zayn/settings/appLang". Bengali
            // is the only non-English translation that exists in the app
            // for this text, so every other language falls back to English
            // (the app's own forward-fallback rule) -- never invent one.
            val appLangName = try {
                ZaynPrefsStore.get(context).getWrapper("zayn/settings/appLang")
                    ?.let { JSONObject(it).str("v", "English") } ?: "English"
            } catch (e: Exception) { "English" }
            val isBn = appLangName == "Bengali"
            val builder = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
                .setContentTitle(if (isBn) "Zayn Play v$version এসেছে" else "Zayn Play v$version is here")
                .setContentText(if (isBn) "নতুন ভার্সন ডাউনলোড করতে অ্যাপটি খুলুন" else "Open the app to download the new version")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setAutoCancel(true)
            if (pending != null) builder.setContentIntent(pending)
            manager.notify(UPDATE_NOTIF_ID, builder.build())
            prefs.edit().putString("notified_version", version).apply()
        } catch (e: Exception) {
            // Notifications are best-effort (e.g. POST_NOTIFICATIONS denied).
        }
    }

    /** (v2.1.27 Fix 6) Read the `updNotify` setting the way the
     *  appLang read below does: the DataStore settings wrapper
     *  "zayn/settings/updNotify", JSON `{"v": <bool>}`. Missing or
     *  unreadable = ON (the EngineStore default): a broken read must
     *  never silence update alerts. */
    private fun updateNotificationsEnabled(): Boolean {
        return try {
            ZaynPrefsStore.get(context).getWrapper("zayn/settings/updNotify")
                ?.let { JSONObject(it).optBoolean("v", true) } ?: true
        } catch (e: Exception) {
            true
        }
    }

    /** (v2.1.28) Bengali-or-English for updater notifications — the
     *  same rule as notifyUpdateFound (Bengali is the only translated
     *  text that exists; every other language falls back to English). */
    // (v2.1.29 E-55) Cached lang parse + channel creation.
    @Volatile private var langCacheRaw: String? = null
    @Volatile private var langCacheBn: Boolean = false
    @Volatile private var channelEnsured: Boolean = false

    private fun appLangIsBn(): Boolean {
        return try {
            val raw = ZaynPrefsStore.get(context).getWrapper("zayn/settings/appLang")
            if (raw == langCacheRaw) return langCacheBn
            val bn = raw?.let { JSONObject(it).str("v", "English") } == "Bengali"
            langCacheRaw = raw
            langCacheBn = bn
            bn
        } catch (e: Exception) {
            false
        }
    }

    private fun updateNotificationManager(): NotificationManager {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!channelEnsured && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            channelEnsured = true
            val channel = NotificationChannel(
                UPDATE_CHANNEL_ID,
                "Zayn Play updates",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "New Zayn Play versions" }
            manager.createNotificationChannel(channel)
        }
        return manager
    }

    /**
     * (v2.1.28) Visible download progress. The onProgress callback
     * already fired every 500 ms, but its only consumer was the
     * engine event "updateDownloadProgress", which MainActivity
     * routes solely to the player ViewModel — no UI ever showed it,
     * so the owner could not tell the update was downloading. This
     * ongoing notification carries the real percentage + MB on the
     * same channel/pattern as notifyUpdateFound; the Update screen
     * shows a progress bar while `downloading` is true. Best-effort:
     * no POST_NOTIFICATIONS grant = silently skipped, never a crash,
     * and the download itself is unaffected.
     */
    private fun notifyDownloadProgress(written: Long, total: Long) {
        try {
            val isBn = appLangIsBn()
            val pct = if (total > 0) ((written * 100) / total).toInt().coerceIn(0, 100) else -1
            fun mb(bytes: Long) = String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
            val builder = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
                .setContentTitle(if (isBn) "আপডেট ডাউনলোড হচ্ছে" else "Downloading update")
                .setContentText(
                    if (pct >= 0) "$pct% • ${mb(written)} / ${mb(total)}"
                    else mb(written),
                )
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            if (pct >= 0) builder.setProgress(100, pct, false)
            else builder.setProgress(0, 0, true)
            updateNotificationManager().notify(DOWNLOAD_NOTIF_ID, builder.build())
        } catch (e: Exception) {
            // Progress notification is best-effort.
        }
    }

    /** (v2.1.28) Download finished + verified, waiting for the user
     *  to tap Install in the app (autoInstall=false): replace the
     *  progress notification with a tappable "downloaded" one so the
     *  install step is discoverable even outside the Update screen. */
    private fun notifyDownloadDone() {
        try {
            val isBn = appLangIsBn()
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            val pending = launch?.let {
                PendingIntent.getActivity(
                    context, 1, it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            val builder = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
                .setContentTitle(if (isBn) "আপডেট ডাউনলোড হয়েছে" else "Update downloaded")
                .setContentText(
                    if (isBn) "ইনস্টল করতে Zayn Play খুলুন — Settings → Update → এখন ইনস্টল করুন"
                    else "Open Zayn Play to install — Settings → Update → Install now",
                )
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setAutoCancel(true)
            if (pending != null) builder.setContentIntent(pending)
            updateNotificationManager().notify(DOWNLOAD_NOTIF_ID, builder.build())
        } catch (e: Exception) {
            // Best-effort, like notifyUpdateFound.
        }
    }

    /** (v2.1.28) Clear the progress notification on failure/cancel/
     *  installer-fire so a stale "downloading" bar never sticks. */
    private fun cancelDownloadNotification() {
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(DOWNLOAD_NOTIF_ID)
        } catch (e: Exception) {
            // Best-effort.
        }
    }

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
                    notifyDownloadDone()
                    return JSONObject().put("started", true).put("downloaded", true).put("reused", true)
                }
                cancelDownloadNotification()
                return try {
                    fireInstaller(apkFile).put("downloaded", true).put("reused", true)
                } catch (e: Exception) {
                    notifyDownloadDone()
                    JSONObject().put("started", false).put("downloaded", true)
                        .put("reused", true).put("error", "install_failed")
                }
            }
        }
        // (v1.0.14 P4 rank 8) The target files are declared outside the
        // try so the CancellationException path below can delete the
        // partial download.
        val file = if (isZip) zipFile else apkFile
        return try {
            // Delete stale update files first (a verified APK was already
            // returned above, so anything left here is stale or unverified).
            context.cacheDir.listFiles()
                ?.filter { it.name.startsWith("ZaynPlay") && (it.extension == "apk" || it.extension == "zip") }
                ?.forEach { it.delete() }
            // (v2.1.28) Progress visible from the first moment, not
            // only after the first 500 ms chunk report.
            downloadActive = true
            lastDownloadedBytes = 0
            lastTotalBytes = expSize
            notifyDownloadProgress(0, expSize)
            val resp = app.get(url)
            try {
            val body = resp.body
            if (!resp.isSuccessful || body == null) {
                cancelDownloadNotification()
                return JSONObject().put("started", false).put("error", "download_failed")
            }
            // (v1.0.4) F3: stream in 64 KB chunks and report progress (throttled to 500 ms, like video downloads) instead of one blocking copyTo with no feedback.
            val total = try { body.contentLength() } catch (e: Exception) { -1L }
            var written = 0L
            var lastReport = 0L
            file.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        // (v2.1.29 E-22) Cancellation stops the copy.
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 500) {
                            lastReport = now
                            lastDownloadedBytes = written
                            lastTotalBytes = total
                            try { onProgress(written, total) } catch (e: Exception) { }
                            // (v2.1.28) Same 500 ms cadence drives the
                            // visible progress notification.
                            notifyDownloadProgress(written, total)
                        }
                    }
                }
            }
            lastDownloadedBytes = written
            lastTotalBytes = total
            try { onProgress(written, total) } catch (e: Exception) { }
            notifyDownloadProgress(written, total)
            // (v1.0.20 P20-B11) A truncated non-empty download must fail
            // here, not later at the system installer with no message.
            if (!file.exists() || file.length() <= 0) {
                file.delete()
                cancelDownloadNotification()
                return JSONObject().put("started", false).put("error", "download_empty")
            }
            if (total >= 0 && written != total) {
                file.delete()
                cancelDownloadNotification()
                return JSONObject().put("started", false).put("error", "verification_failed:truncated")
            }
            if (expSize > 0 && file.length() != expSize) {
                file.delete()
                cancelDownloadNotification()
                return JSONObject().put("started", false).put("error", "verification_failed:size")
            }
            if (expSha != null && sha256Hex(file) != expSha.lowercase()) {
                file.delete()
                cancelDownloadNotification()
                return JSONObject().put("started", false).put("error", "verification_failed:sha256")
            }
            if (isZip) {
                val extractErr = extractSingleApk(zipFile, apkFile)
                if (extractErr != null) {
                    zipFile.delete()
                    apkFile.delete()
                    cancelDownloadNotification()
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
                    cancelDownloadNotification()
                    return JSONObject().put("started", false).put("error", apkErr)
                }
            } else {
                val apkErr = verifyApk(
                    apkFile,
                    expectedSize = expSize,
                    expectedSha256 = expSha,
                    expectedVersionCode = expVc,
                    requireNewer = true,
                )
                if (apkErr != null) {
                    apkFile.delete()
                    cancelDownloadNotification()
                    return JSONObject().put("started", false).put("error", apkErr)
                }
            }
            if (!autoInstall) {
                // (v2.1.28) Verified + waiting for the in-app Install
                // tap: progress notification becomes "downloaded".
                notifyDownloadDone()
                return JSONObject().put("started", true).put("downloaded", true)
            }
            cancelDownloadNotification()
            // (v2.1.28) A failed installer launch must not be reported
            // as a failed download (the old catch-all did exactly
            // that): the verified APK stays, the error is named, and
            // the "downloaded" notification points back into the app.
            try {
                fireInstaller(apkFile)
            } catch (e: Exception) {
                EngineLogger.log("updater", "install intent failed after download")
                notifyDownloadDone()
                JSONObject().put("started", false).put("downloaded", true).put("error", "install_failed")
            }
            } finally {
                // (v2.1.29 E-22) Close the HTTP body on every path.
                try { resp.okhttpResponse.close() } catch (e: Exception) { }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // (v1.0.14 P4 rank 8) A cancelled download must stay cancelled
            // (the old catch-all swallowed it and replied "not started")
            // and must not leave a partial file behind for
            // installDownloadedApk to fire later.
            file.delete()
            apkFile.delete()
            cancelDownloadNotification()
            throw e
        } catch (e: Exception) {
            EngineLogger.log("updater", "download failed")
            cancelDownloadNotification()
            JSONObject().put("started", false).put("error", "download_failed")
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
            cancelDownloadNotification()
            result
        } catch (e: Exception) {
            // (v2.1.28) Named error, never a bare started:false — the
            // UI must be able to say the install did not start.
            EngineLogger.log("updater", "install intent failed")
            JSONObject().put("started", false).put("error", "install_failed")
        }
    }
}
