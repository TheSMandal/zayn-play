package app.netlify.zaynplay.engine

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * (v1.0.18 P16-03/P16-04) Backup export + the real backup folder.
 * Shared by the manual `backupSave` bridge (ZaynEngine) and the
 * scheduled auto-backup worker (ZaynBackupWorker) so both write the
 * identical format to the identical folder.
 *
 * Format `zaynplay-backup-0.3.0` (was 0.2.0): adds `provHealthDetail`
 * (the 8-field V1.0.17 record — 0.2.0 exported `downloads` and
 * `provHealth` but import ignored them, and never exported the detail
 * at all). Account tokens are deliberately NOT exported — a backup
 * file can be shared, and tokens are secrets (same rule as 0.2.0).
 *
 * Folders (v2.1.12): the three `backupFolder` picker values map to
 * REAL shared storage via MediaStore (Downloads/Zayn Play Backup/
 * or Documents/Zayn Play/) on Android 10+, where the phone's Files
 * app can see them. Before 2.1.12 they mapped to app-specific
 * external dirs (Android/data) that scoped storage hides from file
 * managers — the file was written, but the user could never find it.
 * On Android 9 and below the app-private dir stands (visible to file
 * managers there; no scoped storage). The mapping is documented here,
 * not hidden.
 */
object ZaynBackup {
    const val FORMAT = "zaynplay-backup-0.3.0"
    /** (v1.0.28 item 6) Auto-backup retention: keep the latest 4. */
    const val KEEP_LATEST_BACKUPS = 4
    const val FILE_PREFIX = "zaynplay-backup-"
    // (v2.1.29 E-61) Kept for compat; real files are timestamped.
    const val FILE_NAME = "zaynplay-backup-0.3.0.json"

    fun ownerHash(value: String): String =
        if (value.isBlank()) ""
        else if (value.startsWith("sha256:")) value.removePrefix("sha256:")
        else MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun backupFileName(): String =
        FILE_PREFIX + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date()) + ".json"

    fun exportJson(
        context: Context,
        store: EngineStore,
        includeProfilePhoto: Boolean = false,
    ): JSONObject {
        // (v2.1.29 E-07) No cloud identity / profile photo in a
        // shareable file; heavy keys excluded from the snapshot.
        // (v2.1.31 profile-photo regression) The CLOUD snapshot is
        // account-private, not shareable: it MUST carry profilePhoto
        // (as it did before v2.1.29), or a reinstall+login restore
        // has no photo and Home/Settings fall back to the initial.
        // Only the cloud path (backupExport) passes true; the file
        // backup stays stripped.
        val settings = store.settingsSnapshot(includeHeavy = false)
        for (k in listOf(
            "cloudEmail", "cloudName", "cloudMobile", "cloudSex",
            "cloudBirthDate", "cloudLastBackup", "cloudSyncDirtyAt", "profilePhoto",
        )) settings.remove(k)
        if (includeProfilePhoto) {
            settings.put("profilePhoto", store.getSettingString("profilePhoto", ""))
        }
        // (v2.1.29 E-07) Download rows: strip signed URL + headers
        // (cookies/referer) — they are credentials, not backup data.
        val downloads = store.readJsonMap(EngineStore.KEY_DOWNLOADS)
        val dlKeys = downloads.keys()
        while (dlKeys.hasNext()) {
            val row = downloads.optJSONObject(dlKeys.next()) ?: continue
            row.remove("headers")
            row.remove("url")
            row.remove("referer")
        }
        // (v2.1.29 E-07) Health detail: lastError can carry signed URLs.
        val healthDetail = store.readJsonMap("zayn/provHealthDetail")
        val hdKeys = healthDetail.keys()
        while (hdKeys.hasNext()) {
            healthDetail.optJSONObject(hdKeys.next())?.remove("lastError")
        }
        val repos = JSONArray()
        // (v2.9.7 delete-stays-deleted) Export each repo's
        // addedAt (explicit-add time from the side map) so the
        // importing device can compare it against the deletion
        // tombstone — and never export a tombstoned repo whose
        // addedAt is not newer than the tombstone: a stale local
        // copy riding the snapshot is what resurrected deleted
        // repos on other devices. Legacy repos with no addedAt
        // export addedAt=0 (import orders it against the
        // tombstone / legacy snapshot presence).
        val repoTombstones = store.readJsonMap("zayn/repoTombstones")
        val repoAddedAt = store.repoAddedAtMap()
        for (repo in com.lagradost.cloudstream3.plugins.RepositoryManager.getRepositories()) {
            val canonical = com.lagradost.cloudstream3.plugins
                .RepositoryManager.canonicalRepoUrl(repo.url)
            val tombAt = repoTombstones.optLong(canonical, 0L)
            val addedAt = repoAddedAt.optLong(canonical, 0L)
            if (tombAt > 0L && addedAt <= tombAt) continue
            // (v2.1.39 sync audit) icon/description ride too, so a
            // restore can store the full repo record offline
            // instead of re-fetching the manifest at login.
            val row = JSONObject()
                .put("name", repo.name)
                // (v2.10.1 identity split fix) Export the
                // CANONICAL identity url + its repo id — the
                // exact form provOn keys hash. Exporting only
                // the original raw link made the worker hash
                // the raw spelling and mint a phantom repo id
                // beside the real one (30 ON for 15 plugins).
                // The original link rides separately as
                // displayUrl for display/edit; import remembers
                // it without letting it become identity.
                .put("url", canonical)
                .put(
                    "id",
                    "repo-" + MessageDigest.getInstance("SHA-256")
                        .digest(canonical.toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
                        .take(16),
                )
                .put(
                    "displayUrl",
                    com.lagradost.cloudstream3.plugins.RepositoryManager
                        .displayUrlFor(repo.url),
                )
                .put("iconUrl", repo.iconUrl ?: JSONObject.NULL)
                .put("description", repo.description ?: JSONObject.NULL)
            row.put("addedAt", addedAt)
            repos.put(row)
        }
        // Export scrub (top level; bundles scrub in
        // ZaynProfiles.exportDoc): a tombstoned provider must
        // not ride the snapshot ON / in the order / as saved,
        // or the importing device resurrects it and pushes it
        // back. Decisions newer than the tombstone (re-add +
        // toggle) are kept. Copies only — live state is the
        // purge helpers' job, export never mutates it.
        val provOn = store.readJsonMap("zayn/provOn")
        val provOnAt = store.providerDecisionMap()
        store.scrubTombstonedProviderSettings(settings, provOnAt)
        store.scrubTombstonedProviderMaps(provOn, provOnAt)
        val provAutoOff = store.readJsonMap("zayn/provAutoOff")
        val provHealth = store.readJsonMap("zayn/provHealth")
        // autoOff/health rows for a removed provider would
        // re-create its row on import; scrub them on the same
        // decision times (healthDetail already a local copy).
        store.scrubTombstonedProviderMaps(provAutoOff, provOnAt)
        store.scrubTombstonedProviderMaps(provHealth, provOnAt)
        store.scrubTombstonedProviderMaps(healthDetail, provOnAt)
        // Remembered API names of a removed plugin
        // ("<repo>|@<internal>" tombstone) go too.
        val providerApiNames = store.providerApiNamesMap()
        val provTombstones = store.providerTombstones()
        val repoTombRids = store.repoTombstoneRids()
        for (k in providerApiNames.keys().asSequence().toList()) {
            val repoId = k.substringBefore("|", "")
            val internal = k.substringAfter("|", "")
            if (repoId.isNotBlank() && internal.isNotBlank() &&
                (provTombstones.optLong("$repoId|@$internal", 0L) > 0L ||
                    (repoTombRids[repoId] ?: 0L) > 0L)
            ) {
                providerApiNames.remove(k)
            }
        }
        // (v2.7.3 account isolation) Stamp whose data this is, so a
        // restore under a different account can be refused outright.
        val owner = store.dataOwner()
        val cloudEntry = store.accountEntry("cloud")
        // (login-restore fix) The signed-in token identity wins
        // over the local owner marker: a marker carrying a
        // stale half from a previous account used to stamp
        // this account's snapshot with that stale id, and the
        // both-halves import check then refused the snapshot
        // on every later login. The marker is only the
        // fallback for a signed-out file backup.
        val ownerIdValue = cloudEntry?.str("userId", "")?.ifBlank { owner?.str("id", "") ?: "" }
            ?: (owner?.str("id", "") ?: "")
        val ownerEmailValue = cloudEntry?.str("email", "")?.ifBlank {
            owner?.str("email", "") ?: store.getSettingString("cloudEmail", "")
        } ?: (owner?.str("email", "") ?: store.getSettingString("cloudEmail", ""))
        return JSONObject()
            // (v2.9.0 leak audit) Owner stamp is hashed: a shareable
            // backup file must not carry the account email/id in
            // plain text. Import compares hashes (legacy plain
            // stamps from older backups still import).
            .put("ownerIdHash", ownerHash(ownerIdValue))
            .put("ownerEmailHash", ownerHash(ownerEmailValue.lowercase()))
            .put("format", FORMAT)
            .put("app", "Zayn Play")
            .put("version", "0.3.0")
            .put("settings", settings)
            // (v2.9.0 F2) Per-setting change stamps: the import
            // merge compares these against the local stamps so a
            // stale snapshot cannot revert a newer local choice.
            .put("settingsAt", store.settingsAtMap())
            .put("repos", repos)
            .put("provOn", provOn)
            // (v2.1.29 account provider state) Explicit-toggle times
            // next to provOn: latest toggle wins on pull.
            .put("provOnAt", provOnAt)
            .put("provAutoOff", provAutoOff)
            .put("provHealth", provHealth)
            .put("provHealthDetail", healthDetail)
            .put("library", store.readJsonMap(EngineStore.KEY_LIBRARY))
            .put("progress", store.readJsonMap(EngineStore.KEY_PROGRESS))
            .put("downloads", downloads)
            // (v2.1.29 E-06) Custom sites + remembered API names were
            // silently lost on restore.
            .put("customSites", store.customSitesMap())
            // (v2.9.0 F13) Deleted custom sites stay deleted
            // across devices instead of union-merge resurrection.
            .put("customSiteTombstones", store.customSiteTombstones())
            .put("providerApiNames", providerApiNames)
            // (repo-declared suppression) Declared apiNames /
            // hiddenApiNames metadata rides the snapshot so a
            // fresh device suppresses broken inners before its
            // first manifest fetch. providerApiNames above is
            // already filtered to kept inners only.
            .put("declaredApiNames", store.declaredApiNamesMap())
            // (v2.1.36 sub-profiles) All profiles ride the snapshot.
            // Cloud (includeProfilePhoto=true, account-private) keeps
            // PIN hashes + photos so reinstall+login restores locks
            // and pictures; the shareable file backup strips both.
            .put(
                "profiles",
                ZaynProfiles(context, store).exportDoc(
                    includeSecrets = includeProfilePhoto,
                ),
            )
            .put("repoTombstones", store.readJsonMap("zayn/repoTombstones"))
            // (v2.6.4) Removed-provider tombstones travel with the
            // snapshot so other devices/profiles cannot re-seed a
            // provider the manifest no longer lists. Unified
            // prefs store — this used to read through Room,
            // where the key was unknown and always exported {}.
            .put("provTombstones", provTombstones)
            .put("savedAt", System.currentTimeMillis())
        // NOTE: account tokens are deliberately NOT exported — a backup
        // file can be shared, and tokens are secrets.
    }

    /** The real directory for a `backupFolder` picker value. */
    fun resolveFolder(context: Context, folderSetting: String): File {
        return when (folderSetting) {
            "/Download/Zayn Play Backup" -> File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                "Zayn Play Backup",
            )
            "/Documents/Zayn Play" -> File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS),
                "Zayn Play",
            )
            "/Zayn Play/Backup" -> File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                "Zayn Play/Backup",
            )
            else -> File(context.getExternalFilesDir(null), "Backup")
        }
    }

    /**
     * (v2.1.12) Where a `backupFolder` picker value REALLY lands.
     * Android 10+ (scoped storage) hides the old app-private dirs from
     * file managers, so the backup is written to shared storage with
     * MediaStore — no storage permission needed for the app's own
     * files there. The default "/Zayn Play/Backup" lands in shared
     * Downloads under "Zayn Play Backup" (what its label always
     * promised); "Download" the same; "Documents" in real Documents.
     */
    private data class SharedTarget(val uri: Uri, val relativePath: String, val displayFolder: String)

    private fun sharedTarget(folderSetting: String): SharedTarget = when (folderSetting) {
        "/Documents/Zayn Play" -> SharedTarget(
            MediaStore.Files.getContentUri("external"),
            "Documents/Zayn Play/",
            "Documents/Zayn Play",
        )
        // (v2.1.29) Distinct folders: the default lands where its label
        // says, not merged into the Download option's folder.
        "/Zayn Play/Backup" -> SharedTarget(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "Download/Zayn Play/Backup/",
            "Downloads/Zayn Play/Backup",
        )
        else -> SharedTarget(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "Download/Zayn Play Backup/",
            "Downloads/Zayn Play Backup",
        )
    }

    /** What a backup write returns: the file name, where it really went, and its size. */
    data class BackupWrite(
        val fileName: String,
        val displayPath: String,
        val folder: String,
        val bytes: Long,
    )

    /**
     * Write the export JSON into the chosen folder. The file name
     * carries the timestamp so daily/weekly auto-backups do not
     * overwrite each other. Returns where it really went (never a
     * label that promises a folder it did not use).
     */
    fun writeToFolder(context: Context, folderSetting: String, json: JSONObject): BackupWrite {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val fileName = "zaynplay-backup-$stamp.json"
        val bytes = json.toString(2).toByteArray(Charsets.UTF_8)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val target = sharedTarget(folderSetting)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, target.relativePath)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(target.uri, values)
                ?: throw IOException("Could not create the backup file in ${target.displayFolder}")
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IOException("Could not open the backup file for writing")
            } catch (e: Exception) {
                try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                throw e
            }
            // (v1.0.28 item 6) Prune here, at the only write point.
            pruneOldBackups(context, folderSetting)
            return BackupWrite(fileName, "${target.displayFolder}/$fileName", target.displayFolder, bytes.size.toLong())
        }
        // Pre-Android 10: no scoped storage — the app-private dir IS
        // visible to file managers there, so the legacy write stands.
        val dir = resolveFolder(context, folderSetting)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, fileName)
        file.writeText(json.toString(2))
        pruneOldBackups(context, folderSetting)
        return BackupWrite(file.name, file.absolutePath, folderDisplayPath(context, folderSetting), file.length())
    }

    /** (v1.0.28 item 6 / v2.1.12) Keep only the latest [keepLatest]
     * backup JSONs; delete older ones. Only files matching the app's
     * own `zaynplay-backup-*.json` name are ever touched — never user
     * downloads, DB files, provider repos or anything else in the
     * folder. Returns how many were deleted. Also called from
     * cacheClear(). On Android 10+ the prune runs against the shared
     * MediaStore collection (the legacy app-private dir holds only
     * pre-2.1.12 files, pruned the old way below it). */
    fun pruneOldBackups(context: Context, folderSetting: String, keepLatest: Int = KEEP_LATEST_BACKUPS): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return pruneSharedBackups(context, folderSetting, keepLatest)
        return try {
            val dir = resolveFolder(context, folderSetting)
            val files = dir.listFiles { f ->
                f.isFile && f.name.startsWith("zaynplay-backup-") && f.name.endsWith(".json")
            }?.sortedByDescending { it.lastModified() } ?: return 0
            var deleted = 0
            files.drop(keepLatest).forEach { if (it.delete()) deleted++ }
            deleted
        } catch (e: Exception) {
            0
        }
    }

    /** (v2.1.12) Shared-storage prune: query the MediaStore collection
     * for the app's own backup files in this folder, newest first, and
     * delete all but the latest [keepLatest]. The RELATIVE_PATH match
     * is done in code (devices normalise the trailing slash). */
    private fun pruneSharedBackups(context: Context, folderSetting: String, keepLatest: Int): Int {
        return try {
            val target = sharedTarget(folderSetting)
            val resolver = context.contentResolver
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.RELATIVE_PATH,
            )
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
            val args = arrayOf("zaynplay-backup-%.json")
            val rows = mutableListOf<Uri>()
            resolver.query(target.uri, projection, selection, args, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val pathCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                while (c.moveToNext()) {
                    val rel = c.getString(pathCol) ?: ""
                    if (rel != target.relativePath && rel != target.relativePath.trimEnd('/')) continue
                    rows.add(ContentUris.withAppendedId(target.uri, c.getLong(idCol)))
                }
            }
            var deleted = 0
            rows.drop(keepLatest).forEach { uri -> if (resolver.delete(uri, null, null) > 0) deleted++ }
            deleted
        } catch (e: Exception) {
            0
        }
    }

    /** Folder shown to the user: where the file REALLY went — the shared
     * folder on Android 10+, the (visible there) app-private dir below
     * it. Never a picker label that promises a folder it did not use. */
    fun folderDisplayPath(context: Context, folderSetting: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return sharedTarget(folderSetting).displayFolder
        return try {
            resolveFolder(context, folderSetting).absolutePath
        } catch (e: Exception) {
            folderSetting
        }
    }
}
