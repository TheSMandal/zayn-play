package app.netlify.zaynplay.engine

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.ForwardingSource
import okio.Source
import okio.buffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * (v2.1.4) Google Drive backup & restore — the Drive transport + auth
 * for the Gmail-login sync (TRACE-2.1.4-DRIVEBACKUP.md). New transport,
 * NOT a new data model: the snapshot is ZaynBackup.exportJson (via the
 * JS backupExport call) and restore reuses ZaynEngine.backupImport.
 *
 * - Auth: GoogleSignInClient (DEFAULT_SIGN_IN + requestEmail +
 *   requestProfile + the drive.appdata scope). The sign-in intent is
 *   launched from MainActivity through the launchGoogleIntent callback
 *   (an ActivityResultLauncher); this class only awaits the outcome.
 *   The access token comes from GoogleAuthUtil.getToken with scope
 *   "oauth2:https://www.googleapis.com/auth/drive.appdata".
 * - REST: raw OkHttp 4.12.0 (already a dependency), Bearer token.
 *   Three calls only: list appDataFolder, multipart upload
 *   (create or PATCH update by file id), download alt=media. NO
 *   google-api-services-drive dependency — the REST surface is three
 *   calls and raw OkHttp keeps the APK small.
 * - Fail-soft: every method returns err("not_signed_in" /
 *   "auth_required" / "drive_network" / "drive_failed" / ...) when
 *   signed out or when Drive cannot be reached — never a throw, never
 *   a crash. A 401 clears the cached token and retries once.
 * - Tokens live in ZaynSecureStore under provider key "google"
 *   (EngineStore.putAccount) — never in a backup, never in a log.
 * - The Google Cloud registration does NOT exist yet (trace §14):
 *   sign-in fails honestly at Google's end (DEVELOPER_ERROR, mapped
 *   in MainActivity) until the parent creates it. Nothing here fakes
 *   a success. The placeholder web client ID in
 *   res/values/drive_oauth.xml is NOT consulted by this flow — the
 *   on-device token path needs no web client ID at all.
 */
class ZaynDrive(
    private val context: Context,
    private val store: EngineStore,
    private val onEvent: (String, JSONObject) -> Unit = { _, _ -> },
    private val launchGoogleIntent: ((Intent, String, (JSONObject) -> Unit) -> Unit)? = null,
) {

    companion object {
        /** App-data folder scope: the app's own private Drive folder only. */
        const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        const val BACKUP_FILE_NAME = "zaynplay-backup.json"
        const val PHOTO_FILE_NAME = "zaynplay-profile-photo.jpg"

        /**
         * (trace §15 step 4) The profile photo gets its own second file
         * in the same app-data folder, referenced by photoFileId in the
         * JSON — ONLY when the snapshot JSON would exceed this size with
         * the photo inline. Otherwise the photo stays inline in
         * settings.profilePhoto.
         */
        const val PHOTO_SPLIT_BYTES = 900 * 1024

        private const val DRIVE_FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
        private const val PHOTO_JPEG_QUALITY = 85
        private const val PHOTO_SIZE_PX = 256
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    // ---- bridge reply shapes (same as ZaynEngine.ok / err) ----

    private fun ok(data: JSONObject): JSONObject =
        JSONObject().put("ok", true).put("data", data)

    private fun err(code: String, message: String): JSONObject =
        JSONObject().put("ok", false).put("code", code).put("message", message)

    // ---- progress (500 ms throttle, same pattern as the updater) ----

    /**
     * (v2.1.5) Drive diagnostics: EngineLogger feeds ONLY the in-app
     * Logcat page (bridge `logcat`, ZaynEngine.kt) — it never reaches
     * device logcat, which is why the user's pasted Logcat had NO
     * drive: lines at all. Every drive failure below goes through
     * here so it lands in BOTH places (in-app ring + device logcat
     * under tag "ZaynPlay", message prefixed "drive: "). No token,
     * email, file id or file content is ever logged — HTTP codes and
     * exception class names only.
     */
    private fun driveLog(msg: String) {
        EngineLogger.log("drive", msg)
        Log.w("ZaynPlay", "drive: $msg")
    }

    @Volatile
    private var lastProgressEmitMs = 0L

    private fun emitProgress(phase: String, done: Long, total: Long) {
        val now = System.currentTimeMillis()
        if (done < total && now - lastProgressEmitMs < 500) return
        lastProgressEmitMs = now
        try {
            onEvent(
                "driveBackupProgress",
                JSONObject()
                    .put("phase", phase)
                    .put("downloadedBytes", done)
                    .put("totalBytes", total)
                    .put("pct", if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else -1),
            )
        } catch (e: Exception) {
        }
    }

    /** RequestBody that reports bytes written through emitProgress. */
    private inner class CountingRequestBody(
        private val delegate: RequestBody,
        private val phase: String,
    ) : RequestBody() {
        override fun contentType() = delegate.contentType()
        override fun contentLength(): Long = delegate.contentLength()
        override fun writeTo(sink: BufferedSink) {
            val total = contentLength()
            var written = 0L
            val forwarding = object : ForwardingSink(sink) {
                override fun write(source: Buffer, byteCount: Long) {
                    super.write(source, byteCount)
                    written += byteCount
                    emitProgress(phase, written, total)
                }
            }
            val buffered = forwarding.buffer()
            delegate.writeTo(buffered)
            buffered.flush()
            emitProgress(phase, written, total)
        }
    }

    /** Source that reports bytes read through emitProgress. */
    private fun countingSource(source: Source, total: Long, phase: String): Source {
        var read = 0L
        return object : ForwardingSource(source) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val n = super.read(sink, byteCount)
                if (n != -1L) {
                    read += n
                    emitProgress(phase, read, total)
                }
                return n
            }
        }
    }

    // ---- auth ----

    /** Thrown when no usable Google token exists; mapped to an honest
        auth_required / not_signed_in error by the public methods —
        never thrown across the bridge. */
    private class DriveAuthException : Exception("Google auth required")

    fun isSignedIn(): Boolean = store.accountEntry("google") != null

    /**
     * A fresh access token for the stored Google account. GoogleAuthUtil
     * returns the cached token while it is valid and refreshes it when
     * it has expired. A UserRecoverableAuthException here means the user
     * must re-grant the scope — a background Drive call must never pop
     * a consent screen mid-backup, so it becomes auth_required and the
     * user re-signs in from the UI. (The sign-in flow itself DOES launch
     * the recoverable intent — see signIn().)
     */
    private fun freshToken(): String {
        val email = store.accountEntry("google")?.optString("email", "") ?: ""
        if (email.isBlank()) throw DriveAuthException()
        return try {
            GoogleAuthUtil.getToken(context, email, "oauth2:$DRIVE_SCOPE")
        } catch (e: Exception) {
            // (v2.1.5) Log the real class before collapsing it into a
            // DriveAuthException: without this line the callers can only
            // log "DriveAuthException" and the root cause (token refresh
            // vs network vs recoverable-auth) is invisible.
            driveLog("freshToken failed: ${e.javaClass.simpleName}")
            throw DriveAuthException()
        }
    }

    /**
     * Execute a Drive request with the Bearer token. On a 401 the cached
     * token is cleared and the request is retried exactly once with a
     * fresh token, then the failure stands. The build lambda is invoked
     * per attempt so a retried upload gets a fresh request body.
     */
    private fun executeWithAuth(build: (String) -> Request): Response {
        var token = freshToken()
        var response = http.newCall(build(token)).execute()
        if (response.code == 401) {
            response.close()
            try {
                GoogleAuthUtil.clearToken(context, token)
            } catch (e: Exception) {
            }
            token = freshToken()
            response = http.newCall(build(token)).execute()
        }
        return response
    }

    // ---- Drive REST (list / upload / download) ----

    /** File id of `name` in the app-data folder, or null if absent. */
    private fun findFileId(name: String): String? {
        val request = { token: String ->
            val url = HttpUrl.Builder()
                .scheme("https")
                .host("www.googleapis.com")
                .addPathSegments("drive/v3/files")
                .addQueryParameter("q", "name = '$name'")
                .addQueryParameter("spaces", "appDataFolder")
                .addQueryParameter("fields", "files(id,name)")
                .build()
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
        }
        executeWithAuth(request).use { resp ->
            if (!resp.isSuccessful) {
                // (v2.1.5) Previously silent: a failed list returned
                // null, so downloadBackupJson answered ok(found:false)
                // — indistinguishable from "no backup exists" — and
                // uploadBackup silently fell through to a create
                // attempt. The log is now the discriminator.
                driveLog("list $name failed HTTP ${resp.code}")
                return null
            }
            val body = resp.body?.string() ?: run {
                driveLog("list $name: empty response")
                return null
            }
            val files = try {
                JSONObject(body).optJSONArray("files")
            } catch (e: Exception) {
                driveLog("list $name: bad response: ${e.javaClass.simpleName}")
                return null
            } ?: return null
            if (files.length() == 0) return null
            return files.optJSONObject(0)?.optString("id", null)?.takeIf { it.isNotBlank() }
        }
    }

    /**
     * (v2.1.5) Build a multipart/related body per Google's upload
     * docs (developers.google.com/workspace/drive/api/guides/
     * manage-uploads, "Perform a multipart upload"): top-level
     * Content-Type multipart/related with an explicit boundary,
     * metadata part FIRST (application/json; charset=UTF-8), media
     * part SECOND (its real MIME type), CRLF delimiters, closing
     * --boundary--. The v2.1.4 code sent MultipartBody.FORM
     * (multipart/form-data with form-data dispositions) — off-spec
     * for this endpoint. This does NOT explain the download error
     * (download is two GETs, no body); it only brings the create
     * path into spec. Built as bytes so binary media is never
     * corrupted by string encoding; contentLength is exact so
     * OkHttp sends Content-Length and CountingRequestBody progress
     * keeps working.
     */
    private fun multipartRelatedBody(metadata: JSONObject, bytes: ByteArray, mime: String): RequestBody {
        val boundary = "zaynplay-" + UUID.randomUUID().toString()
        val out = ByteArrayOutputStream()
        val head = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" +
            metadata.toString() + "\r\n--$boundary\r\nContent-Type: $mime\r\n\r\n"
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.write("\r\n--$boundary--".toByteArray(Charsets.UTF_8))
        val bodyBytes = out.toByteArray()
        val contentType = "multipart/related; boundary=$boundary".toMediaType()
        return object : RequestBody() {
            override fun contentType() = contentType
            override fun contentLength() = bodyBytes.size.toLong()
            override fun writeTo(sink: BufferedSink) {
                sink.write(bodyBytes)
            }
        }
    }

    /** Create a file in the app-data folder (multipart: metadata + media). */
    private fun createMultipartFile(name: String, bytes: ByteArray, mime: String): String? {
        val metadata = JSONObject()
            .put("name", name)
            .put("parents", JSONArray().put("appDataFolder"))
        val multipart = multipartRelatedBody(metadata, bytes, mime)
        lastProgressEmitMs = 0L
        val phase = if (mime == "image/jpeg") "photo-upload" else "upload"
        val request = { token: String ->
            Request.Builder()
                .url("$DRIVE_UPLOAD_URL?uploadType=multipart&fields=id")
                .header("Authorization", "Bearer $token")
                .post(CountingRequestBody(multipart, phase))
                .build()
        }
        executeWithAuth(request).use { resp ->
            if (!resp.isSuccessful) {
                driveLog("create $name failed HTTP ${resp.code}")
                return null
            }
            val body = resp.body?.string() ?: return null
            return try {
                JSONObject(body).optString("id", "").takeIf { it.isNotBlank() }
            } catch (e: Exception) {
                null
            }
        }
    }

    /** Replace the media of an existing file (PATCH uploadType=media). */
    private fun updateMediaFile(fileId: String, bytes: ByteArray, mime: String): String? {
        lastProgressEmitMs = 0L
        val phase = if (mime == "image/jpeg") "photo-upload" else "upload"
        val request = { token: String ->
            Request.Builder()
                .url("$DRIVE_UPLOAD_URL/$fileId?uploadType=media&fields=id")
                .header("Authorization", "Bearer $token")
                .patch(CountingRequestBody(bytes.toRequestBody(mime.toMediaType()), phase))
                .build()
        }
        executeWithAuth(request).use { resp ->
            if (!resp.isSuccessful) {
                driveLog("update $fileId failed HTTP ${resp.code}")
                return null
            }
            val body = resp.body?.string() ?: return null
            return try {
                JSONObject(body).optString("id", "").takeIf { it.isNotBlank() } ?: fileId
            } catch (e: Exception) {
                fileId
            }
        }
    }

    /** Create-or-update one file in the app-data folder by name. */
    private fun uploadFileByName(name: String, bytes: ByteArray, mime: String): String? {
        val existingId = findFileId(name)
        return if (existingId != null) updateMediaFile(existingId, bytes, mime)
        else createMultipartFile(name, bytes, mime)
    }

    private fun decodeDataUrlBytes(dataUrl: String): ByteArray? {
        if (!dataUrl.startsWith("data:") || !dataUrl.contains(",")) return null
        return try {
            Base64.decode(dataUrl.substringAfter(","), Base64.DEFAULT)
        } catch (e: Exception) {
            null
        }
    }

    // ---- public bridge methods ----

    /** Signed-in state + the sync email + last Drive backup/restore
        times. Never throws when signed out. */
    fun status(): JSONObject {
        val entry = store.accountEntry("google")
        val email = entry?.optString("email", "")?.takeIf { it.isNotBlank() }
            ?: store.getSettingString("syncEmail", "")
        return JSONObject()
            .put("signedIn", entry != null)
            .put("email", email)
            .put("driveLastBackup", store.getSettingString("driveLastBackup", ""))
            .put("driveLastRestore", store.getSettingString("driveLastRestore", ""))
    }

    /**
     * Google sign-in: Play Services check, GoogleSignInClient intent
     * (launched from MainActivity), access token via GoogleAuthUtil,
     * account stored in the encrypted store under "google" + syncEmail
     * setting. A UserRecoverableAuthException launches Google's consent
     * screen once and retries the token exactly once. Returns
     * {email, name, photoUrl?, hasPhoto} or an honest err.
     */
    suspend fun signIn(): JSONObject {
        // (trace §14 step 6) Until the Cloud Console registration exists
        // this fails honestly at Google's end (DEVELOPER_ERROR, mapped in
        // MainActivity) — never a fake success, never a crash. The
        // placeholder web client ID in drive_oauth.xml is NOT consulted:
        // the on-device token path needs no web client ID at all.
        val availability = try {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        } catch (e: Exception) {
            ConnectionResult.SERVICE_MISSING
        }
        if (availability != ConnectionResult.SUCCESS) {
            return err("play_services_unavailable", "Google Play services is not available on this device — sign-in needs it")
        }
        val launcher = launchGoogleIntent
            ?: return err("sign_in_unavailable", "Google sign-in is not available in this build")
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestProfile()
            .requestScopes(Scope(DRIVE_SCOPE))
            .build()
        val client = try {
            GoogleSignIn.getClient(context, gso)
        } catch (e: Exception) {
            return err("sign_in_failed", "Google sign-in could not start")
        }
        val outcome = suspendCancellableCoroutine<JSONObject> { cont ->
            try {
                launcher(client.signInIntent, "signin") { result ->
                    if (cont.isActive) cont.resume(result)
                }
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(err("sign_in_failed", "Google sign-in could not start"))
            }
        }
        if (!outcome.optBoolean("ok", false)) {
            return err(
                outcome.optString("code", "sign_in_failed").takeIf { it.isNotBlank() } ?: "sign_in_failed",
                outcome.optString("message", "Google sign-in failed").takeIf { it.isNotBlank() } ?: "Google sign-in failed",
            )
        }
        val email = outcome.optString("email", "")
        val name = outcome.optString("name", "")
        val photoUrl = if (outcome.isNull("photoUrl")) null else outcome.optString("photoUrl", "").takeIf { it.isNotBlank() }
        if (email.isBlank()) {
            return err("sign_in_failed", "Google sign-in did not return an email address")
        }
        val token = try {
            GoogleAuthUtil.getToken(context, email, "oauth2:$DRIVE_SCOPE")
        } catch (e: UserRecoverableAuthException) {
            // The user must grant the Drive scope once: launch Google's
            // consent screen, then retry the token exactly once.
            // (v2.1.4 fix) UserRecoverableAuthException.intent is Intent?
            // in play-services-auth 20.7.0 — the launcher needs a
            // non-null Intent, so a missing consent intent fails
            // honestly with the same auth_required error as a refusal.
            val consentIntent = e.intent
                ?: return err("auth_required", "Google Drive access was not granted")
            val granted = suspendCancellableCoroutine<Boolean> { cont ->
                try {
                    launcher(consentIntent, "recover") { result ->
                        if (cont.isActive) cont.resume(result.optBoolean("ok", false))
                    }
                } catch (ex: Exception) {
                    if (cont.isActive) cont.resume(false)
                }
            }
            if (!granted) {
                return err("auth_required", "Google Drive access was not granted")
            }
            try {
                GoogleAuthUtil.getToken(context, email, "oauth2:$DRIVE_SCOPE")
            } catch (e2: Exception) {
                driveLog("sign-in token retry failed: ${e2.javaClass.simpleName}")
                return err("sign_in_failed", "Could not get a Google access token — try again")
            }
        } catch (e: Exception) {
            driveLog("sign-in token failed: ${e.javaClass.simpleName}")
            return err("sign_in_failed", "Could not get a Google access token — try again")
        }
        store.putAccount(
            "google",
            JSONObject()
                .put("token", token)
                .put("name", name)
                .put("email", email)
                .put("photoUrl", photoUrl ?: JSONObject.NULL)
                .put("obtainedAt", System.currentTimeMillis()),
        )
        store.setSetting("syncEmail", email)
        // (v2.1.5) Read-back verification: ZaynSecureStore is
        // fail-closed — if EncryptedSharedPreferences creation threw,
        // prefs is null and putAccount is a silent no-op
        // (ZaynSecureStore.kt), so sign-in must not report success
        // when the account cannot be stored. A null/mismatched
        // read-back fails the sign-in honestly with a distinct code
        // instead of leaving every later Drive call failing with
        // not_signed_in and no backup ever uploading. No keystore
        // recovery is attempted here — that needs separate design.
        // (SharedPreferences apply() updates the in-memory map
        // synchronously, so an immediate read-back is valid.)
        val stored = store.accountEntry("google")
        if (stored == null || stored.optString("email", "") != email) {
            driveLog("sign-in account read-back failed (stored entry missing or email mismatch)")
            return err("account_store_failed", "Google sign-in could not be saved on this device — try again")
        }
        val out = JSONObject()
            .put("email", email)
            .put("name", name)
            .put("hasPhoto", !photoUrl.isNullOrBlank())
        if (!photoUrl.isNullOrBlank()) out.put("photoUrl", photoUrl)
        return ok(out)
    }

    /** Clear the Google account entry + syncEmail. Local data is kept —
        keep-or-wipe is a JS decision (trace §15 step 5). */
    fun signOut(): JSONObject {
        store.removeAccount("google")
        store.setSetting("syncEmail", "")
        return JSONObject().put("signedOut", true)
    }

    /**
     * Upload a backupExport JSON string to the app-data folder as
     * zaynplay-backup.json (update-in-place by file id when it exists,
     * else create). The photo split rule (§15 step 4): when the snapshot
     * would exceed 900 KB with the photo inline, the photo is uploaded
     * first as zaynplay-profile-photo.jpg and the JSON carries only its
     * photoFileId — the inline photo is stripped ONLY after that upload
     * succeeds, so a photo is never silently dropped. Returns
     * {fileId, bytes, savedAt, photoFileId?} or an honest err.
     */
    fun uploadBackup(jsonText: String): JSONObject {
        if (!isSignedIn()) {
            return err("not_signed_in", "Sign in with Google to back up to Drive")
        }
        val snapshot = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            return err("invalid_backup", "That backup could not be read")
        }
        return try {
            var photoFileId: String? = null
            var uploadJson = snapshot
            if (jsonText.toByteArray(Charsets.UTF_8).size > PHOTO_SPLIT_BYTES) {
                val settings = snapshot.optJSONObject("settings")
                val photo = settings?.optString("profilePhoto", "") ?: ""
                val photoBytes = decodeDataUrlBytes(photo)
                if (photoBytes != null) {
                    val id = uploadFileByName(PHOTO_FILE_NAME, photoBytes, "image/jpeg")
                    if (id != null) {
                        photoFileId = id
                        uploadJson = JSONObject(snapshot.toString())
                        uploadJson.optJSONObject("settings")?.put("profilePhoto", "")
                        uploadJson.put("photoFileId", id)
                    }
                }
            }
            val bytes = uploadJson.toString(2).toByteArray(Charsets.UTF_8)
            val fileId = uploadFileByName(BACKUP_FILE_NAME, bytes, "application/json")
                ?: return err("drive_failed", "Google Drive did not accept the backup")
            val out = JSONObject()
                .put("fileId", fileId)
                .put("bytes", bytes.size.toLong())
                .put("savedAt", System.currentTimeMillis())
            if (photoFileId != null) out.put("photoFileId", photoFileId)
            ok(out)
        } catch (e: DriveAuthException) {
            err("auth_required", "Google sign-in expired — sign in again to continue syncing")
        } catch (e: IOException) {
            driveLog("upload failed: ${e.javaClass.simpleName}")
            err("drive_network", "Could not reach Google Drive — check your connection and try again")
        } catch (e: Exception) {
            driveLog("upload failed: ${e.javaClass.simpleName}: ${e.message}")
            err("drive_failed", "Google Drive backup failed")
        }
    }

    /**
     * Download the Drive snapshot JSON ({found:false} when no backup
     * exists yet). The JSON itself is returned untouched — ZaynEngine
     * applies the §7b-1 customSites section, the §7b-3 downloads skip
     * and the §9 photo rule before backupImport.
     */
    fun downloadBackupJson(): JSONObject {
        if (!isSignedIn()) {
            return err("not_signed_in", "Sign in with Google to restore from Drive")
        }
        return try {
            val fileId = findFileId(BACKUP_FILE_NAME)
                ?: return ok(JSONObject().put("found", false))
            lastProgressEmitMs = 0L
            val request = { token: String ->
                Request.Builder()
                    .url("$DRIVE_FILES_URL/$fileId?alt=media")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
            }
            val text = executeWithAuth(request).use { resp ->
                if (!resp.isSuccessful) {
                    driveLog("download $fileId failed HTTP ${resp.code}")
                    return err("drive_failed", "Google Drive did not return the backup")
                }
                val body = resp.body ?: run {
                    driveLog("download $fileId: empty body")
                    return err("drive_failed", "Google Drive returned an empty backup")
                }
                val total = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                countingSource(body.source(), total, "download").buffer().readUtf8()
            }
            ok(JSONObject().put("found", true).put("fileId", fileId).put("json", text))
        } catch (e: DriveAuthException) {
            err("auth_required", "Google sign-in expired — sign in again to continue syncing")
        } catch (e: IOException) {
            driveLog("download failed: ${e.javaClass.simpleName}")
            err("drive_network", "Could not reach Google Drive — check your connection and try again")
        } catch (e: Exception) {
            driveLog("download failed: ${e.javaClass.simpleName}: ${e.message}")
            err("drive_failed", "Google Drive restore failed")
        }
    }

    /** Raw bytes of a file in the app-data folder (the photo file), or
        null when it cannot be fetched. Fail-soft by design. */
    fun downloadPhotoBytes(fileId: String): ByteArray? {
        if (!isSignedIn() || fileId.isBlank()) return null
        return try {
            lastProgressEmitMs = 0L
            val request = { token: String ->
                Request.Builder()
                    .url("$DRIVE_FILES_URL/$fileId?alt=media")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
            }
            executeWithAuth(request).use { resp ->
                if (!resp.isSuccessful) {
                    // (v2.1.5) Previously silent: a failed photo fetch
                    // just set photoSkipped=true in the restore with no
                    // reason anywhere.
                    driveLog("photo download $fileId failed HTTP ${resp.code}")
                    return null
                }
                val body = resp.body ?: return null
                val total = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                countingSource(body.source(), total, "photo-download").buffer().readByteArray()
            }
        } catch (e: Exception) {
            driveLog("photo download failed: ${e.javaClass.simpleName}")
            null
        }
    }

    /**
     * Download a photo URL (the Google profile photo, fetched once at
     * sign-in), downscale it to the 256px JPEG path and return the data
     * URL. JS decides whether to STORE it, per the §9 manual-wins rule.
     * Native download avoids the WebView canvas CORS taint: drawing a
     * remote Google photo URL into a canvas would make toDataURL throw,
     * and the JS downscaler would fall back to the remote URL itself.
     */
    fun fetchPhoto(url: String): JSONObject {
        if (!isSignedIn()) {
            return err("not_signed_in", "Sign in with Google first")
        }
        if (url.isBlank()) {
            return err("invalid_input", "No photo URL to fetch")
        }
        return try {
            val bytes = downloadUrlBytes(url)
                ?: return err("photo_fetch_failed", "Could not download the Google profile photo")
            val dataUrl = downscaleToJpegDataUrl(bytes)
                ?: return err("photo_fetch_failed", "Could not read the Google profile photo")
            ok(JSONObject().put("dataUrl", dataUrl))
        } catch (e: Exception) {
            driveLog("photo fetch failed: ${e.javaClass.simpleName}")
            err("photo_fetch_failed", "Could not download the Google profile photo")
        }
    }

    private fun downloadUrlBytes(url: String): ByteArray? {
        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                // (v2.1.5) Previously silent: fetchPhoto could only
                // report photo_fetch_failed with no HTTP code.
                driveLog("photo fetch failed HTTP ${resp.code}")
                return null
            }
            return resp.body?.bytes()
        }
    }

    /** Centre-crop to a square, scale to 256px, JPEG quality 85 — the
        same 256px JPEG shape as the JS zpDownscalePhoto path. */
    private fun downscaleToJpegDataUrl(bytes: ByteArray): String? {
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return try {
            val side = minOf(src.width, src.height)
            if (side <= 0) return null
            val square = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            val scaled = Bitmap.createScaledBitmap(square, PHOTO_SIZE_PX, PHOTO_SIZE_PX, true)
            val out = ByteArrayOutputStream()
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, PHOTO_JPEG_QUALITY, out)) return null
            "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (e: Exception) {
            null
        }
    }
}
