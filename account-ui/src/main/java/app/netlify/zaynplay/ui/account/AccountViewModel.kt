package app.netlify.zaynplay.ui.account

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.netlify.zaynplay.ui.home.HomeEngine
import app.netlify.zaynplay.ui.home.HomeSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * (Phase 3 native Account & Settings) One ViewModel with per-screen
 * state slices, mirroring BrowseViewModel's shape: constructor
 * (engine, settings, formFactor, onNavigate), updateEngine(e),
 * callData(method, params) on Dispatchers.IO with nextRequestId,
 * uiState StateFlow, hand-rolled back stack, toasts via state.
 *
 * Engine arms used (audit §14, every seam a real existing arm):
 * cloudStatus, cloudHttp, cloudSignOut, settingsGet, settingsSet,
 * backupExport, backupSave, backupImport, backupRestore,
 * appUpdateCheck, appUpdateDownload, appUpdateInstall, downloads,
 * storageInfo, downloadStart, downloadControl, downloadOpen,
 * orphanSweep, orphanDelete, cacheClear, cacheSize, logcat,
 * engineStatus. The `play` arm is never called; Downloads Open goes
 * through downloadOpen + the openComposePlayer seam via AccountNav.
 * Provider OAuth arms (accountLoginUrl / accountLoginComplete) are
 * NEVER used — dead for the cloud account (audit §2.3).
 *
 * SECURITY (audit R-1): this ViewModel never logs a cloudHttp body,
 * a settings snapshot, a backup JSON, an OTP code or a token. The
 * bridge already logs only the method name (MainActivity.kt:736-744)
 * and ZaynCloud.http logs only method+path (ZaynCloud.kt:108). The
 * only logging here is timing-only perf lines (durations + a boolean,
 * no payloads) for the post-login flip (repo-fix-2 shape 10 / D1).
 *
 * NO duplicate state (coordinator decision D3): the ViewModel reads
 * only through the bridge arms above. The updater record and
 * lastSyncError are in-memory only for this session (audit R-2/R-5);
 * the 15 s cloud auto-backup debounce is NOT re-implemented as a
 * durable queue (audit R-4) — Sync now is an explicit force-upload.
 * File restore keeps its as-is behaviour (D5: no manual-photo guard).
 */

data class OtpUiState(
    val email: String = "",
    val purpose: String = "login",
    val isSignup: Boolean = false,
    val code: String = "",
    val sending: Boolean = false,
    val sent: Boolean = false,
    val failed: Boolean = false,
    val verifying: Boolean = false,
    val error: String? = null,
    // Signup fields carried for the resend (HTML:8996-9003 re-sends the same purpose + fields).
    val signupName: String = "",
    val signupMobile: String = "",
    val signupDobIso: String = "",
    val signupSex: String = "male",
    val signupPhoto: String = "",
)

data class LoginUiState(
    val mode: String = "welcome", // welcome | login | signup
    val email: String = "",
    val name: String = "",
    val mobile: String = "",
    val dob: String = "", // DD/MM/YYYY as typed
    val sex: String = "male",
    // (Phase 5A) Staged signup photo (downscaled data URL, "" = none):
    // picked in SignupForm, carried into the OTP state by requestOtp,
    // persisted locally-only by applyUser at verify.
    val photo: String = "",
    val busy: Boolean = false,
    val error: String? = null,
)

data class UpdateUiState(
    val record: UpdateRecord? = null,
    val installedVersionCode: Long = 0,
    val checking: Boolean = false,
    val downloading: Boolean = false,
    val installing: Boolean = false,
    val downloaded: Boolean = false,
    val error: String? = null,
    val statusText: String? = null,
)

data class DownloadsUiState(
    val items: List<DownloadRow> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val totalBytes: Long = -1,
    val freeBytes: Long = -1,
    val usedBytes: Long = -1,
    val path: String = "",
    val orphans: List<String> = emptyList(),
    val activeCount: Int = 0,
)

data class BackupUiState(
    val busy: Boolean = false,
    val lastFile: String? = null,
    val lastPath: String? = null,
    val lastBytes: Long = -1,
    val error: String? = null,
    val restoreResult: String? = null,
    val lastSyncError: String? = null, // in-memory only (audit R-2)
    val syncing: Boolean = false,
    val syncedAt: String? = null,
)

data class AccountUiState(
    val backStack: List<AccountDestination> = emptyList(),
    val settings: JSONObject? = null,
    val settingsLoaded: Boolean = false,
    val signedIn: Boolean = false,
    val signedInEmail: String = "",
    val profile: ProfileData = ProfileData(),
    val profileLoading: Boolean = false,
    val login: LoginUiState = LoginUiState(),
    val otp: OtpUiState = OtpUiState(),
    val update: UpdateUiState = UpdateUiState(),
    val downloads: DownloadsUiState = DownloadsUiState(),
    val backup: BackupUiState = BackupUiState(),
    val cacheInfo: JSONObject? = null,
    val logcatText: String = "",
    val toast: String? = null,
)

class AccountViewModel(
    private var engine: HomeEngine,
    private val store: HomeSettings,
    var formFactor: String,
    var onNavigate: (AccountNav) -> Unit,
) : ViewModel() {

    companion object {
        private const val MAX_BACK_STACK = 50
        private const val MAX_PHOTO_CHARS = 200_000
        private const val MAX_SNAPSHOT_BYTES = 1_000_000
    }

    private val _uiState = MutableStateFlow(AccountUiState())
    val uiState: StateFlow<AccountUiState> = _uiState.asStateFlow()

    private val callCounter = AtomicLong(0)
    private var settingsJob: Job? = null
    private var profileJob: Job? = null
    private var otpJob: Job? = null
    private var syncJob: Job? = null
    private var downloadsJob: Job? = null
    private var updateJob: Job? = null
    private var meFetchedForVisit = false
    private var meFetching = false

    /** (Phase 5A) True while the native Login is the boot / signed-out
     * entry point. The Login/OTP Back button must then ask MainActivity
     * to double-back to exit (AccountNav.ExitApp) instead of goHome().
     * Cleared by goHome() on successful sign-in. */
    var bootLoginMode: Boolean = false

    /** (Phase 5A) True between the signup photo pick request and the
     * picker result, so MainActivity routes the downscaled image into
     * the signup staging slot instead of saveProfile(). */
    var awaitingSignupPhoto: Boolean = false

    fun updateEngine(e: HomeEngine) {
        engine = e
    }

    init {
        loadSettings()
        refreshSignedIn()
    }

    // ---- engine plumbing (copied from BrowseViewModel) ----

    private fun nextRequestId(method: String): String =
        "$method:${System.currentTimeMillis()}:${callCounter.incrementAndGet()}"

    private suspend fun callData(method: String, params: JSONObject): JSONObject {
        val resp = engine.call(method, params, nextRequestId(method))
        if (!resp.optBoolean("ok", false)) {
            throw EngineError(resp.optString("code", "engine_error"), resp.optString("message", "Engine error"))
        }
        val data = resp.optJSONObject("data") ?: JSONObject()
        if (data.has("ok") && !data.optBoolean("ok", true)) {
            throw EngineError(data.optString("code", "engine_error"), data.optString("message", "Engine error"))
        }
        return data
    }

    /** Raw engine call: returns the `data` object even for cloudHttp,
     * whose data carries {status, json, text} for ANY HTTP answer. */
    private suspend fun callRaw(method: String, params: JSONObject): JSONObject {
        val resp = engine.call(method, params, nextRequestId(method))
        if (!resp.optBoolean("ok", false)) {
            throw EngineError(resp.optString("code", "engine_error"), resp.optString("message", "Engine error"))
        }
        return resp.optJSONObject("data") ?: JSONObject()
    }

    class EngineError(val code: String, message: String) : Exception(message)

    fun toast(msg: String) {
        _uiState.update { it.copy(toast = msg) }
    }

    fun consumeToast() {
        _uiState.update { it.copy(toast = null) }
    }

    // ---- navigation (hand-rolled stack, clean pop) ----

    fun navigateTo(dest: AccountDestination) {
        _uiState.update { state ->
            val stack = (state.backStack + dest).takeLast(MAX_BACK_STACK)
            state.copy(backStack = stack)
        }
        onDestinationEntered(dest)
    }

    fun popBack(): Boolean {
        val stack = _uiState.value.backStack
        if (stack.size <= 1) return false
        _uiState.update { it.copy(backStack = it.backStack.dropLast(1)) }
        return true
    }

    fun goHome() {
        // (Phase 5A) Sign-in completed (or leaving the account flow):
        // the boot login ends here.
        bootLoginMode = false
        _uiState.update { it.copy(backStack = emptyList()) }
        onNavigate(AccountNav.Go("home"))
    }

    /** (Phase 5A) Signup photo pick: MainActivity opens the system
     * image picker; the downscaled result lands in setSignupPhoto. */
    fun requestSignupPhoto() {
        awaitingSignupPhoto = true
        onNavigate(AccountNav.PickProfilePhoto)
    }

    /** (Phase 5A) Stage the picked signup photo (downscaled, 200k-capped
     * by MainActivity.downscaleProfilePhoto). Persisted locally-only by
     * applyUser at verify — never sent to the server. */
    fun setSignupPhoto(dataUrl: String) {
        awaitingSignupPhoto = false
        _uiState.update { it.copy(login = it.login.copy(photo = dataUrl)) }
    }

    fun clearSignupPhoto() {
        _uiState.update { it.copy(login = it.login.copy(photo = "")) }
    }

    fun restoreStack(stack: List<AccountDestination>) {
        if (stack.isEmpty()) return
        _uiState.update { it.copy(backStack = stack.takeLast(MAX_BACK_STACK)) }
        stack.lastOrNull()?.let { onDestinationEntered(it) }
    }

    private fun onDestinationEntered(dest: AccountDestination) {
        when (dest) {
            is AccountDestination.Profile -> {
                meFetchedForVisit = false
                loadProfile()
            }
            is AccountDestination.SettingsHub, is AccountDestination.SettingsPage -> loadSettings()
            is AccountDestination.Downloads -> loadDownloads()
            is AccountDestination.Updater -> {
                loadInstalledVersion()
                // No stored record on entry (D3): the record is
                // in-memory from this session's checks only.
            }
            is AccountDestination.Backup, is AccountDestination.Restore -> loadSettings()
            else -> Unit
        }
    }

    // ---- settings snapshot ----

    fun settingString(key: String, def: String = ""): String =
        _uiState.value.settings?.optString(key, def) ?: def

    fun settingBool(key: String, def: Boolean = false): Boolean =
        _uiState.value.settings?.optBoolean(key, def) ?: def

    fun loadSettings() {
        settingsJob?.cancel()
        settingsJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("settingsGet", JSONObject())
                val snap = data.optJSONObject("settings") ?: JSONObject()
                _uiState.update { it.copy(settings = snap, settingsLoaded = true) }
                applyProfileFromSettings(snap)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(settingsLoaded = true) }
            }
        }
    }

    /** settingsSet (ZaynEngine.kt:2459-2504 -> EngineStore.setSetting).
     * dns/jsdelivrProxy rebuild the HTTP client and
     * backupFreq/backupFolder re-schedule natively — Compose only
     * writes the key (audit §14.4). */
    fun setSetting(key: String, value: Any?) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val params = JSONObject().put("key", key)
                when (value) {
                    null -> params.put("value", JSONObject.NULL)
                    is Boolean -> params.put("value", value)
                    is Int -> params.put("value", value)
                    is Long -> params.put("value", value)
                    is String -> params.put("value", value)
                    is JSONArray -> params.put("value", value)
                    is List<*> -> params.put("value", JSONArray(value))
                    else -> params.put("value", value.toString())
                }
                callData("settingsSet", params)
                _uiState.update { state ->
                    val snap = JSONObject(state.settings?.toString() ?: "{}")
                    if (value == null) snap.remove(key) else snap.put(key, value)
                    state.copy(settings = snap)
                }
                if (key == "theme" && value is String) onNavigate(AccountNav.SetThemePref(value))
                if (key == "layout" && value is String) onNavigate(AccountNav.ReloadApp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Could not save setting")
            }
        }
    }

    fun setLoginField(patch: LoginUiState) {
        _uiState.update { it.copy(login = patch) }
    }

    // ---- auth: status / OTP / sign-in / sign-out ----

    fun refreshSignedIn() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("cloudStatus", JSONObject())
                _uiState.update {
                    it.copy(
                        signedIn = data.optBoolean("signedIn", false),
                        signedInEmail = data.optString("email", ""),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Signed-out is the safe default; the WebView boot path
                // owns the overlay when the flag is off.
            }
        }
    }

    /** Request OTP (zpAuthRequestOtp, HTML:6749-6775): the OTP panel is
     * shown immediately while the request is in flight (instant OTP
     * page v2.1.9); in-flight guard `otpSending` — a second tap while
     * a request is in flight is ignored. No client resend cooldown
     * exists today (audit §3.2) — none is added. */
    fun requestOtp(email: String, purpose: String, isSignup: Boolean) {
        val state = _uiState.value
        if (state.otp.sending) return
        val login = state.login
        val body = JSONObject()
            .put("email", email)
            .put("purpose", purpose)
        if (isSignup) {
            body.put("name", login.name)
                .put("mobile", login.mobile)
                .put("sex", login.sex)
                .put("birth_date", AccountStrings.dobToIso(login.dob))
            if (login.name.isBlank()) {
                _uiState.update { it.copy(login = it.login.copy(error = "Please enter your name.")) }
                return
            }
            if (!AccountStrings.validMobile(login.mobile)) {
                _uiState.update { it.copy(login = it.login.copy(error = "Please enter a valid mobile number.")) }
                return
            }
            if (AccountStrings.dobToIso(login.dob).isBlank()) {
                _uiState.update { it.copy(login = it.login.copy(error = "Please enter a valid date of birth (DD / MM / YYYY).")) }
                return
            }
        }
        _uiState.update {
            it.copy(
                otp = OtpUiState(
                    email = email, purpose = purpose, isSignup = isSignup,
                    sending = true, sent = false, failed = false, error = null,
                    signupName = login.name, signupMobile = login.mobile,
                    signupDobIso = AccountStrings.dobToIso(login.dob),
                    signupSex = login.sex, signupPhoto = login.photo,
                ),
            )
        }
        navigateTo(AccountDestination.Otp(email, purpose, isSignup))
        otpJob?.cancel()
        otpJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val params = JSONObject()
                    .put("path", "/auth/otp/request")
                    .put("method", "POST")
                    .put("body", body.toString())
                    .put("auth", false)
                val data = callRaw("cloudHttp", params)
                val status = data.optInt("status", 0)
                val json = data.optJSONObject("json")
                if (status in 200..299) {
                    _uiState.update { it.copy(otp = it.otp.copy(sending = false, sent = true, failed = false, error = null)) }
                } else {
                    val msg = AccountStrings.authReqError(
                        status,
                        json?.optString("error", "") ?: "",
                        json?.optString("message", "") ?: "",
                    )
                    // Verify is disabled on failed (audit §3.1) — the user must request again.
                    _uiState.update { it.copy(otp = it.otp.copy(sending = false, sent = false, failed = true, error = msg)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(otp = it.otp.copy(sending = false, sent = false, failed = true, error = "Could not reach the Zayn Play server — check your connection and try again."))
                }
            }
        }
    }

    fun setOtpCode(code: String) {
        // The code lives only in this text-field state (audit §3.5) —
        // never in a settings key, never logged, never stored.
        _uiState.update { it.copy(otp = it.otp.copy(code = code.filter { c -> c.isDigit() }.take(6))) }
    }

    fun resendOtp() {
        val otp = _uiState.value.otp
        if (otp.sending) return
        // Resend re-sends the same purpose + fields (HTML:8996-9003).
        _uiState.update { it.copy(otp = it.otp.copy(sending = true, failed = false, error = null)) }
        otpJob?.cancel()
        otpJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val body = JSONObject().put("email", otp.email).put("purpose", otp.purpose)
                if (otp.isSignup) {
                    body.put("name", otp.signupName).put("mobile", otp.signupMobile)
                        .put("sex", otp.signupSex).put("birth_date", otp.signupDobIso)
                }
                val params = JSONObject()
                    .put("path", "/auth/otp/request").put("method", "POST")
                    .put("body", body.toString()).put("auth", false)
                val data = callRaw("cloudHttp", params)
                val status = data.optInt("status", 0)
                if (status in 200..299) {
                    _uiState.update { it.copy(otp = it.otp.copy(sending = false, sent = true, failed = false, error = null)) }
                } else {
                    val json = data.optJSONObject("json")
                    _uiState.update {
                        it.copy(otp = it.otp.copy(sending = false, failed = true, error = AccountStrings.authReqError(status, json?.optString("error", "") ?: "", json?.optString("message", "") ?: "")))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(otp = it.otp.copy(sending = false, failed = true, error = "Could not reach the Zayn Play server — check your connection and try again.")) }
            }
        }
    }

    /** Verify OTP (zpAuthSubmitVerify, HTML:6816-6835) then the
     * zpCloudSignInSuccess sequence (HTML:6844-6907) re-implemented
     * against the same arms: the token stays inside
     * ZaynCloud.captureToken() (ZaynCloud.kt:119-136) — Compose never
     * sees it. The verify payload is NOT trusted for Mobile/Sex/DOB
     * (audit §4.3) — those come only from /me or the signup form. */
    fun verifyOtp() {
        val otp = _uiState.value.otp
        if (otp.failed || otp.verifying || otp.code.length != 6) return
        _uiState.update { it.copy(otp = it.otp.copy(verifying = true, error = null)) }
        otpJob?.cancel()
        otpJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val body = JSONObject()
                    .put("email", otp.email).put("code", otp.code).put("purpose", otp.purpose)
                val params = JSONObject()
                    .put("path", "/auth/otp/verify").put("method", "POST")
                    .put("body", body.toString()).put("auth", false)
                val data = callRaw("cloudHttp", params)
                val status = data.optInt("status", 0)
                val json = data.optJSONObject("json")
                if (status == 200 && json != null) {
                    // (repo-fix-2, shape 10 / D1) Flip first, sync in the
                    // background: restoreOrUpload() used to be awaited
                    // here, so a slow/stalled GET /sync (or its 404
                    // upload) left the login screen up and Home "took
                    // long to come". The sync still runs with the same
                    // failure handling — a failed background sync still
                    // sets restoreFailedInSession + lastSyncError (shown
                    // in Settings) and retrySync() still retries it —
                    // it just no longer blocks the flip.
                    val flipT0 = SystemClock.elapsedRealtime()
                    val user = json.optJSONObject("user")
                    applyUser(user, otp)
                    _uiState.update { it.copy(otp = it.otp.copy(verifying = false, code = "")) }
                    refreshSignedIn()
                    toast("Signed in")
                    // After sign-in the user goes straight home.
                    goHome()
                    Log.d("ZaynPlay", "[postlogin] verifyOtp ok -> goHome ms=${SystemClock.elapsedRealtime() - flipT0}")
                    // Background cloud sync (was awaited above, before
                    // fetchMe): same restoreOrUpload(), same failure
                    // surfacing, off the login-blocking path. fetchMe()
                    // stays after it, as before — it reads signedIn,
                    // which refreshSignedIn() sets asynchronously, so
                    // the sync's duration is what used to let that
                    // flag land before fetchMe ran. A fresh sign-in
                    // supersedes a stale background sync still running.
                    // Launched on viewModelScope (a sibling of otpJob,
                    // not its child) so it survives otpJob finishing.
                    syncJob?.cancel()
                    syncJob = viewModelScope.launch(Dispatchers.IO) {
                        val syncT0 = SystemClock.elapsedRealtime()
                        try {
                            restoreOrUpload()
                            fetchMe()
                        } finally {
                            Log.d("ZaynPlay", "[postlogin] background sync done ms=${SystemClock.elapsedRealtime() - syncT0} failed=$restoreFailedInSession")
                        }
                    }
                } else {
                    val msg = AccountStrings.authReqError(
                        status,
                        json?.optString("error", "") ?: "",
                        json?.optString("message", "") ?: "",
                    )
                    _uiState.update { it.copy(otp = it.otp.copy(verifying = false, error = msg)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(otp = it.otp.copy(verifying = false, error = "Could not reach the Zayn Play server — check your connection and try again.")) }
            }
        }
    }

    /** zpCloudApplyUser (HTML:6077-6108): persists only keys actually
     * present in the user object; the cloud name fills local
     * profileName only if it is still the default 'Zayn' or empty;
     * no cloud photo is ever applied. */
    private suspend fun applyUser(user: JSONObject?, otp: OtpUiState) {
        if (user == null) return
        val email = user.optString("email", "")
        val name = user.optString("name", "")
        if (email.isNotBlank()) writeSetting("cloudEmail", email)
        if (name.isNotBlank()) writeSetting("cloudName", name)
        if (user.has("mobile_number")) writeSetting("cloudMobile", user.optString("mobile_number", ""))
        if (user.has("sex")) writeSetting("cloudSex", user.optString("sex", ""))
        if (user.has("birth_date")) writeSetting("cloudBirthDate", user.optString("birth_date", ""))
        if (name.isNotBlank()) {
            val stored = settingString("profileName", "")
            if (stored.isBlank() || stored == "Zayn") writeSetting("profileName", name)
        }
        if (otp.isSignup && otp.signupPhoto.isNotBlank() && otp.signupPhoto.length <= MAX_PHOTO_CHARS) {
            writeSetting("profilePhoto", otp.signupPhoto)
            // (Phase 5A) A picked signup photo is a manual choice, same
            // rule as the profile editor save (HTML finishSetup).
            writeSetting("profilePhotoSource", "manual")
        }
        loadSettings()
    }

    private suspend fun writeSetting(key: String, value: String) {
        try {
            callData("settingsSet", JSONObject().put("key", key).put("value", value))
        } catch (e: Exception) {
            // A single key failing must not fail the whole sign-in.
        }
    }

    /** Sign-out (zpCloudSignOut, HTML:6444-6470): uploads first (a
     * final cloud backup), then POSTs /auth/signout, then native
     * cloudSignOut, clears the six cloud* settings keys. Local data
     * always stays — sign-out never wipes library/progress/downloads/
     * settings. */
    fun signOut() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                cloudBackupNow(force = true, quiet = true)
            } catch (e: Exception) {
            }
            try {
                val params = JSONObject()
                    .put("path", "/auth/signout").put("method", "POST")
                    .put("body", "").put("auth", true)
                callRaw("cloudHttp", params)
            } catch (e: Exception) {
            }
            try {
                callData("cloudSignOut", JSONObject())
            } catch (e: Exception) {
            }
            for (key in listOf("cloudName", "cloudEmail", "cloudMobile", "cloudSex", "cloudBirthDate", "cloudLastBackup")) {
                try {
                    callData("settingsSet", JSONObject().put("key", key).put("value", ""))
                } catch (e: Exception) {
                }
            }
            _uiState.update { it.copy(signedIn = false, signedInEmail = "", profile = ProfileData()) }
            loadSettings()
            toast("Signed out")
            navigateTo(AccountDestination.Login)
        }
    }

    /** 401 expiry (zpCloudSessionExpired, HTML:6153-6159): clear the
     * keys, toast, show the welcome page. */
    private suspend fun sessionExpired() {
        try {
            callData("cloudSignOut", JSONObject())
        } catch (e: Exception) {
        }
        for (key in listOf("cloudName", "cloudEmail", "cloudMobile", "cloudSex", "cloudBirthDate", "cloudLastBackup")) {
            writeSetting(key, "")
        }
        _uiState.update { it.copy(signedIn = false, signedInEmail = "") }
        loadSettings()
        toast("Session expired — please sign in again")
        navigateTo(AccountDestination.Login)
    }

    // ---- profile ----

    private fun applyProfileFromSettings(snap: JSONObject) {
        _uiState.update {
            it.copy(
                profile = it.profile.copy(
                    name = snap.optString("cloudName", it.profile.name),
                    email = snap.optString("cloudEmail", it.profile.email),
                    mobile = snap.optString("cloudMobile", it.profile.mobile),
                    dobIso = snap.optString("cloudBirthDate", it.profile.dobIso),
                    sex = snap.optString("cloudSex", it.profile.sex),
                    profileName = snap.optString("profileName", it.profile.profileName),
                    photo = snap.optString("profilePhoto", it.profile.photo),
                    photoSource = snap.optString("profilePhotoSource", it.profile.photoSource),
                    lastBackup = snap.optString("cloudLastBackup", it.profile.lastBackup),
                ),
            )
        }
    }

    fun loadProfile() {
        profileJob?.cancel()
        profileJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(profileLoading = true) }
            try {
                val data = callData("settingsGet", JSONObject())
                val snap = data.optJSONObject("settings") ?: JSONObject()
                _uiState.update { it.copy(settings = snap, settingsLoaded = true) }
                applyProfileFromSettings(snap)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
            fetchMe()
            _uiState.update { it.copy(profileLoading = false) }
        }
    }

    /** zpCloudFetchMe (HTML:6117-6137): GET /me, auth, single-flight,
     * once per Profile visit (ZP_CLOUD._meProfileFetched, HTML:13690-
     * 13707). 401 -> session expired; other failures never sign out. */
    fun fetchMe() {
        if (meFetchedForVisit || meFetching) return
        if (!_uiState.value.signedIn) return
        meFetchedForVisit = true
        meFetching = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val params = JSONObject()
                    .put("path", "/me").put("method", "GET").put("body", "").put("auth", true)
                val data = callRaw("cloudHttp", params)
                val status = data.optInt("status", 0)
                val json = data.optJSONObject("json")
                if (status == 200 && json != null) {
                    val user = json.optJSONObject("user") ?: json
                    if (user.has("email") || user.has("name")) {
                        applyUser(user, _uiState.value.otp)
                        loadSettings()
                    }
                } else if (status == 401) {
                    sessionExpired()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            } finally {
                meFetching = false
            }
        }
    }

    /** commitProfileSave (HTML:14068-14130): writes name + photo +
     * source='manual', then a settingsGet read-back before applying;
     * rollback on mismatch — the only write-verify on this path. */
    fun saveProfile(name: String, photo: String?, removePhoto: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val photoValue = when {
                    removePhoto -> ""
                    photo != null -> photo
                    else -> settingString("profilePhoto", "")
                }
                if (photoValue.length > MAX_PHOTO_CHARS) {
                    toast("Photo is too large")
                    return@launch
                }
                val prevName = settingString("profileName", "")
                val prevPhoto = settingString("profilePhoto", "")
                writeSetting("profileName", name)
                writeSetting("profilePhoto", photoValue)
                writeSetting("profilePhotoSource", "manual")
                val data = callData("settingsGet", JSONObject())
                val snap = data.optJSONObject("settings") ?: JSONObject()
                val backName = snap.optString("profileName", "")
                val backPhoto = snap.optString("profilePhoto", "")
                if (backName != name || backPhoto != photoValue) {
                    // Rollback on mismatch.
                    writeSetting("profileName", prevName)
                    writeSetting("profilePhoto", prevPhoto)
                    toast("Could not save profile — please try again")
                    loadSettings()
                    return@launch
                }
                _uiState.update { it.copy(settings = snap) }
                applyProfileFromSettings(snap)
                toast("Profile saved")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Could not save profile — please try again")
            }
        }
    }

    /** doAct profilePhotoRemove (HTML:14304-14313): photo='' AND source='manual'. */
    fun removeProfilePhoto() {
        saveProfile(settingString("profileName", "Zayn"), null, removePhoto = true)
    }

    /** Sync now (doAct cloudSyncNow, HTML:14332-14343): force-upload
     * of the full snapshot even when unchanged. Upload-only, never
     * downloads. */
    fun syncNow() {
        viewModelScope.launch(Dispatchers.IO) {
            if (!_uiState.value.signedIn) {
                toast("Sign in to sync")
                return@launch
            }
            _uiState.update { it.copy(backup = it.backup.copy(syncing = true, lastSyncError = null)) }
            val ok = cloudBackupNow(force = true, quiet = false)
            _uiState.update { it.copy(backup = it.backup.copy(syncing = false)) }
            if (ok) {
                toast("Synced ✓ — your settings are saved in the cloud")
            } else {
                val err = _uiState.value.backup.lastSyncError ?: "Sync failed"
                toast("Sync failed: $err")
            }
        }
    }

    /** zpCloudBackupNow (HTML:6244-6296): single-flight is enforced by
     * the caller (syncNow / signOut run one at a time in practice);
     * refuses to POST while _restoreFailed — here: while a restore
     * error is recorded in this session. 1 MB client pre-check. */
    private var restoreFailedInSession = false

    private suspend fun cloudBackupNow(force: Boolean, quiet: Boolean): Boolean {
        if (restoreFailedInSession) return false
        return try {
            val export = callData("backupExport", JSONObject())
            val json = export.optString("json", "")
            if (json.toByteArray(Charsets.UTF_8).size > MAX_SNAPSHOT_BYTES) {
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = "Backup too large")) }
                return false
            }
            val params = JSONObject()
                .put("path", "/sync").put("method", "POST")
                .put("body", json).put("auth", true)
            val data = callRaw("cloudHttp", params)
            val status = data.optInt("status", 0)
            if (status == 200) {
                val now = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                    .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                    .format(java.util.Date())
                writeSetting("cloudLastBackup", now)
                _uiState.update { it.copy(backup = it.backup.copy(syncedAt = now, lastSyncError = null)) }
                true
            } else if (status == 401) {
                sessionExpired()
                false
            } else {
                val msg = data.optJSONObject("json")?.optString("message", "") ?: ""
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = msg.ifBlank { "Sync failed" })) }
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = "Could not reach the Zayn Play server")) }
            false
        }
    }

    // ---- backup / restore ----

    /** Manual backup (doAct backupNow, HTML:14192-14203 -> backupSave
     * arm -> ZaynBackup.writeToFolder). Toast only on confirmed write. */
    fun manualBackup() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(backup = it.backup.copy(busy = true, error = null)) }
            try {
                val data = callData("backupSave", JSONObject())
                _uiState.update {
                    it.copy(
                        backup = it.backup.copy(
                            busy = false,
                            lastFile = data.optString("fileName", ""),
                            lastPath = data.optString("path", ""),
                            lastBytes = data.optLong("bytes", -1),
                        ),
                    )
                }
                toast("Backup saved")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(backup = it.backup.copy(busy = false, error = "Could not write the backup file")) }
                toast("Could not write the backup file")
            }
        }
    }

    /** File restore (doAct restore, HTML:14204-14226 -> backupRestore
     * arm -> backupImport, ZaynEngine.kt:4739-4835). Merge counts come
     * back in the reply. D5: file restore has NO manual-photo guard —
     * preserved exactly as-is. */
    fun restoreFromJson(jsonText: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(backup = it.backup.copy(busy = true, error = null, restoreResult = null)) }
            try {
                val data = callData("backupRestore", JSONObject().put("json", jsonText))
                val lib = data.optInt("libraryMerged", data.optInt("library", 0))
                val prog = data.optInt("progressMerged", data.optInt("progress", 0))
                val dls = data.optInt("downloadsMerged", data.optInt("downloads", 0))
                val skipped = data.optInt("skippedUnknown", data.optInt("skipped", 0))
                val summary = "Restored: library $lib, progress $prog, downloads $dls" +
                    if (skipped > 0) ", skipped $skipped unknown" else ""
                _uiState.update { it.copy(backup = it.backup.copy(busy = false, restoreResult = summary)) }
                toast(summary)
                loadSettings()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(backup = it.backup.copy(busy = false, error = "Invalid backup file")) }
                toast("Invalid backup file")
            }
        }
    }

    /** Sign-in auto-restore (zpCloudRestoreOrUpload, HTML:6169-6187 +
     * zpCloudRestore, HTML:6188-6243): GET /sync; 404 -> upload the
     * local snapshot; cloud restore strips `downloads` and strips the
     * photo when the local source is 'manual' (HTML:6208-6216). */
    private suspend fun restoreOrUpload() {
        try {
            val params = JSONObject()
                .put("path", "/sync").put("method", "GET").put("body", "").put("auth", true)
            val data = callRaw("cloudHttp", params)
            val status = data.optInt("status", 0)
            if (status == 404) {
                cloudBackupNow(force = true, quiet = true)
                return
            }
            if (status != 200) {
                if (status == 401) sessionExpired()
                restoreFailedInSession = true
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = "Restore failed")) }
                return
            }
            val json = data.optJSONObject("json") ?: return
            val snapshot = json.optJSONObject("snapshot") ?: json
            val stripped = JSONObject(snapshot.toString())
            stripped.remove("downloads")
            val settings = stripped.optJSONObject("settings")
            if (settings != null && settingString("profilePhotoSource", "") == "manual") {
                settings.remove("profilePhoto")
                settings.remove("profilePhotoSource")
                stripped.put("settings", settings)
            }
            if (stripped.length() == 0) return
            callData("backupImport", JSONObject().put("json", stripped.toString()))
            restoreFailedInSession = false
            loadSettings()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            restoreFailedInSession = true
            _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = "Could not reach the Zayn Play server")) }
        }
    }

    /** Retry sync (zpCloudRetrySync, HTML:6333-6365): +20 s / +50 s delays. */
    fun retrySync() {
        viewModelScope.launch(Dispatchers.IO) {
            delay(20_000L)
            restoreOrUpload()
            delay(50_000L)
            if (restoreFailedInSession) restoreOrUpload()
        }
    }

    // ---- downloads ----

    fun loadDownloads() {
        downloadsJob?.cancel()
        downloadsJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(downloads = it.downloads.copy(loading = true, error = null)) }
            try {
                val data = callData("downloads", JSONObject())
                val items = parseDownloads(data.optJSONArray("items") ?: JSONArray())
                val storage = try {
                    callData("storageInfo", JSONObject())
                } catch (e: Exception) {
                    JSONObject()
                }
                val orphans = try {
                    val sweep = callData("orphanSweep", JSONObject())
                    val arr = sweep.optJSONArray("orphanFiles") ?: JSONArray()
                    (0 until arr.length()).map { arr.optString(it, "") }.filter { it.isNotBlank() }
                } catch (e: Exception) {
                    emptyList()
                }
                val active = items.count { it.status == "downloading" || it.status == "queued" }
                _uiState.update {
                    it.copy(
                        downloads = DownloadsUiState(
                            items = items, loading = false,
                            totalBytes = storage.optLong("totalBytes", -1),
                            freeBytes = storage.optLong("freeBytes", -1),
                            usedBytes = storage.optLong("usedBytes", -1),
                            path = storage.optString("path", ""),
                            orphans = orphans, activeCount = active,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(downloads = it.downloads.copy(loading = false, error = "Could not load downloads")) }
            }
        }
    }

    /** Live progress (audit U-19: no engine event channel was verified
     * — so no event subscription is invented; the Downloads screen
     * re-reads the `downloads` arm on a 2 s poll while visible, with a
     * single-flight job that is cancelled on leave). */
    fun startDownloadsPolling() {
        downloadsJob?.cancel()
        downloadsJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                try {
                    val data = callData("downloads", JSONObject())
                    val items = parseDownloads(data.optJSONArray("items") ?: JSONArray())
                    val active = items.count { it.status == "downloading" || it.status == "queued" }
                    _uiState.update { it.copy(downloads = it.downloads.copy(items = items, activeCount = active)) }
                    if (active == 0) return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@launch
                }
                delay(2_000L)
            }
        }
    }

    fun stopDownloadsPolling() {
        downloadsJob?.cancel()
    }

    private fun parseDownloads(arr: JSONArray): List<DownloadRow> {
        val out = mutableListOf<DownloadRow>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                DownloadRow(
                    id = o.optString("id", ""),
                    title = o.optString("title", ""),
                    type = o.optString("type", "movie"),
                    providerName = o.optString("providerName", ""),
                    status = o.optString("status", ""),
                    progressPct = o.optInt("progressPct", o.optInt("pct", 0)),
                    downloadedBytes = o.optLong("downloadedBytes", 0L),
                    totalBytes = o.optLong("totalBytes", -1L),
                    sizeMB = o.optDouble("sizeMB", 0.0),
                    path = o.optString("path", ""),
                    error = o.optString("error", ""),
                    fileMissing = o.optBoolean("fileMissing", false),
                    mediaId = o.optString("mediaId", ""),
                    url = o.optString("url", ""),
                    poster = o.optString("poster", ""),
                ),
            )
        }
        return out
    }

    /** downloadControl (ZaynDownloads.control, ZaynDownloads.kt:854-923).
     * Cancel and Delete confirm first in the UI (HTML:12031-12059). */
    fun downloadControl(id: String, action: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                callData("downloadControl", JSONObject().put("id", id).put("action", action))
                loadDownloads()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Could not update download")
            }
        }
    }

    /** Re-download from stored mediaId ([data-dlredl], HTML:12060-12069). */
    fun redownload(row: DownloadRow) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val params = JSONObject()
                    .put("title", row.title)
                    .put("url", row.mediaId.ifBlank { row.url })
                    .put("type", row.type)
                    .put("providerName", row.providerName)
                    .put("poster", row.poster)
                callData("downloadStart", params)
                toast("Download started")
                loadDownloads()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Could not start download")
            }
        }
    }

    /** Open (downloadOpen arm, ZaynEngine.kt:4644-4680) -> the existing
     * player via MainActivity, which runs engineCall('downloadOpen')
     * once in JS (the JS handler then go('player')). The Downloads
     * screen never implements playback itself, and the arm is called
     * exactly once — not once from here and once from JS. */
    fun openDownload(id: String) {
        onNavigate(AccountNav.PlayDownload(id))
    }

    fun deleteOrphans() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val names = JSONArray()
                _uiState.value.downloads.orphans.forEach { names.put(it) }
                callData("orphanDelete", JSONObject().put("names", names))
                loadDownloads()
                toast("Orphan files deleted")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Could not delete orphan files")
            }
        }
    }

    // ---- updater ----

    private fun loadInstalledVersion() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("engineStatus", JSONObject())
                _uiState.update { it.copy(update = it.update.copy(installedVersionCode = data.optLong("installedVersionCode", 0))) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
    }

    /** Manual check (doAct checkUpdate, HTML:14165-14189): error-first,
     * never "up to date" on a failed check. The JS throttles (boot
     * 5-min guard, fg 6 h, page 5-min — audit §9.5) live in JS local
     * state with no bridge read (D3), so the native check is
     * single-flight per tap/entry and does not re-implement them. */
    fun checkUpdate(manual: Boolean = true) {
        if (_uiState.value.update.checking) return
        updateJob?.cancel()
        updateJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(update = it.update.copy(checking = true, error = null, statusText = null)) }
            try {
                val data = callData("appUpdateCheck", JSONObject().put("manual", manual))
                val error = data.optString("error", "")
                if (error.isNotBlank()) {
                    _uiState.update { it.copy(update = it.update.copy(checking = false, error = AccountStrings.updateCheckError(error))) }
                    return@launch
                }
                val available = data.optBoolean("updateAvailable", false)
                val record = UpdateRecord(
                    version = data.optString("version", data.optString("latestVersion", "")),
                    versionCode = data.optLong("versionCode", data.optLong("latestVersionCode", 0)),
                    latestVersion = data.optString("latestVersion", ""),
                    latestVersionCode = data.optLong("latestVersionCode", 0),
                    url = data.optString("url", ""),
                    size = data.optLong("size", -1),
                    sha256 = data.optString("sha256", ""),
                    apkSha256 = data.optString("apkSha256", ""),
                    isZip = data.optBoolean("isZip", false),
                    assetName = data.optString("assetName", ""),
                    changelog = data.optString("changelog", ""),
                    updateAvailable = available,
                )
                // Banner gate (isStoredAppUpdateNewer, HTML:11324-11329):
                // stored.versionCode > installedVersionCode — never mere
                // record existence.
                val installed = _uiState.value.update.installedVersionCode
                val newer = record.versionCode > installed && installed > 0
                _uiState.update {
                    it.copy(
                        update = it.update.copy(
                            checking = false,
                            record = if (available && newer) record else record.copy(updateAvailable = false),
                            statusText = if (available && newer) "নতুন ভার্সন এসেছে — v${record.version}"
                            else "আপনার অ্যাপ হালনাগাদ আছে ✓ (সর্বশেষ v${record.latestVersion})",
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(update = it.update.copy(checking = false, error = AccountStrings.updateCheckError("network_error"))) }
            }
        }
    }

    /** Download (startAppUpdateDownload, HTML:11398-11412): 6-hour
     * wait in JS; here the bridge call is the same arm with
     * autoInstall=false so the in-app Install pop-up asks first.
     * Verification (5-check verifyApk, ZaynUpdater.kt:245-272) stays
     * entirely native — Compose only passes the stored record's
     * fields through. */
    fun downloadUpdate() {
        val record = _uiState.value.update.record ?: run {
            toast("আগে আপডেট দেখুন — Settings → আপডেট")
            return
        }
        if (_uiState.value.update.downloading) return
        updateJob?.cancel()
        updateJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(update = it.update.copy(downloading = true, error = null)) }
            try {
                val params = JSONObject()
                    .put("url", record.url).put("autoInstall", false)
                    .put("size", record.size).put("sha256", record.sha256)
                    .put("apkSha256", record.apkSha256).put("versionCode", record.versionCode)
                val data = callData("appUpdateDownload", params)
                if (data.optBoolean("started", false)) {
                    _uiState.update { it.copy(update = it.update.copy(downloading = false, downloaded = true, statusText = "Zayn Play v${record.version} ডাউনলোড হয়েছে — এখন ইনস্টল করবেন?")) }
                } else {
                    val err = data.optString("error", "download_failed")
                    val msg = when {
                        err == "download_empty" -> "ডাউনলোড অসম্পূর্ণ হয়েছে — আবার চেষ্টা করুন"
                        err == "install_permission" -> "ইনস্টল করার অনুমতি দিন — সেটিংস খুলেছে, অনুমতি দিয়ে আবার চেষ্টা করুন"
                        err.startsWith("verification_failed:") -> "আপডেট যাচাই হয়নি ($err) — ফাইলটি মুছে ফেলা হয়েছে, আবার চেষ্টা করুন"
                        else -> "ডাউনলোড হয়নি — আবার চেষ্টা করুন"
                    }
                    _uiState.update { it.copy(update = it.update.copy(downloading = false, error = msg)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(update = it.update.copy(downloading = false, error = "ডাউনলোড হয়নি — আবার চেষ্টা করুন")) }
            }
        }
    }

    /** Install / Reinstall (startAppUpdateReinstall, HTML:11413-11426).
     * no_apk / stale_apk -> re-download; verification failure ->
     * toast + re-download; install_permission -> settings opened. */
    fun installUpdate() {
        val record = _uiState.value.update.record
        if (_uiState.value.update.installing) return
        updateJob?.cancel()
        updateJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(update = it.update.copy(installing = true, error = null)) }
            try {
                val params = JSONObject()
                    .put("apkSha256", record?.apkSha256 ?: "")
                    .put("versionCode", record?.versionCode ?: -1)
                val data = callData("appUpdateInstall", params)
                if (data.optBoolean("started", false)) {
                    _uiState.update { it.copy(update = it.update.copy(installing = false, statusText = "ইনস্টল হচ্ছে…")) }
                } else {
                    val err = data.optString("error", "")
                    when {
                        err == "no_apk" || err == "stale_apk" -> {
                            _uiState.update { it.copy(update = it.update.copy(installing = false)) }
                            downloadUpdate()
                        }
                        err.startsWith("verification_failed:") -> {
                            _uiState.update { it.copy(update = it.update.copy(installing = false, error = "ডাউনলোড করা ফাইলটি যাচাই হয়নি ($err) — আবার ডাউনলোড হচ্ছে")) }
                            downloadUpdate()
                        }
                        err == "install_permission" -> {
                            _uiState.update { it.copy(update = it.update.copy(installing = false, error = "ইনস্টল করার অনুমতি দিন — সেটিংস খুলেছে, অনুমতি দিয়ে আবার চেষ্টা করুন")) }
                        }
                        else -> {
                            _uiState.update { it.copy(update = it.update.copy(installing = false, error = "ইনস্টল শুরু হয়নি — আবার চেষ্টা করুন")) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(update = it.update.copy(installing = false, error = "ইনস্টল শুরু হয়নি — আবার চেষ্টা করুন")) }
            }
        }
    }

    // ---- settings helpers: cache / logcat ----

    fun loadCacheInfo() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("cacheSize", JSONObject())
                _uiState.update { it.copy(cacheInfo = data) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
    }

    fun clearCache() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                callData("cacheClear", JSONObject())
                loadCacheInfo()
                toast("Cache cleared")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Could not clear cache")
            }
        }
    }

    fun loadLogcat(lines: Int = 200) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("logcat", JSONObject().put("lines", lines))
                _uiState.update { it.copy(logcatText = data.optString("log", "")) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
    }
}
