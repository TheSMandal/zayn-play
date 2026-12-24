package app.netlify.zaynplay.ui.account

import app.netlify.zaynplay.ui.home.ZaynI18n

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.netlify.zaynplay.ui.home.HomeEngine
import app.netlify.zaynplay.ui.home.HomeSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import app.netlify.zaynplay.ui.home.str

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
 * through downloadOpen + the native player starter via AccountNav.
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
    val resendCooldownSec: Int = 0,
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
    // (v2.1.33) Real download progress for the Update screen bar.
    val downloadPct: Int = -1,
    val downloadedBytes: Long = 0,
    val downloadTotalBytes: Long = -1,
    val installing: Boolean = false,
    val downloaded: Boolean = false,
    val error: String? = null,
    val statusText: String? = null,
    // (v2.9.0) Earliest honest retry moment from the updater
    // (rate-limit Retry-After / backoff); 0 = retry any time.
    val retryAtMs: Long = 0L,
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
    // (v2.1.24) Selected language is Bengali — the auth screens read
    // this instead of the store, so no blocking store read happens
    // during composition. Set from loadSettingsAwait (IO) and from
    // setSetting when appLang changes.
    val isBengali: Boolean = false,
    val update: UpdateUiState = UpdateUiState(),
    val downloads: DownloadsUiState = DownloadsUiState(),
    val backup: BackupUiState = BackupUiState(),
    // (v2.1.36 sub-profiles)
    val profiles: ProfilesUiState = ProfilesUiState(),
    val signingOut: Boolean = false,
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
        // (audit W8-W6) Aligned to the JS pre-check (1,048,576 B): the
        // VM used to refuse at 1,000,000 B, so a 1,000,001–1,048,576 B
        // snapshot was POSTed by JS and refused by the VM.
        // (v2.1.36) Profiles make the snapshot bigger; the Worker cap
        // is 1900 KB (D1 row limit ~2 MB) — match it here.
        private const val MAX_SNAPSHOT_BYTES = 1900 * 1024
        // Bounded pull-merge retries after a 412/409 push
        // conflict (another device pushed in between). Manual
        // Sync gets a much larger budget: v2.9.8 exhausted its
        // 3 retries on Samim's phone while another session kept
        // writing during the pull->export->POST window, and
        // surfaced "tap Sync again" instead of resolving.
        private const val MAX_SYNC_CONFLICT_RETRIES = 6
        private const val MAX_MANUAL_SYNC_CONFLICT_RETRIES = 15
    }

    private val _uiState = MutableStateFlow(AccountUiState())
    val uiState: StateFlow<AccountUiState> = _uiState.asStateFlow()

    private val callCounter = AtomicLong(0)
    private var settingsJob: Job? = null
    private var profileJob: Job? = null
    private var otpSendJob: Job? = null
    private var otpVerifyJob: Job? = null
    private var otpCooldownJob: Job? = null
    private val signingOutGuard = AtomicBoolean(false)
    private var syncJob: Job? = null
    private var syncRetryJob: Job? = null
    private var downloadsLoadJob: Job? = null
    private var downloadsPollJob: Job? = null
    @Volatile private var downloadsPollGen: Long = 0L
    private var updateJob: Job? = null
    // (v2.1.24 B10) Single-flight for profile saves: two overlapping saves
    // interleave write → read-back → rollback and can undo each other.
    private var profileSaveJob: Job? = null
    @Volatile
    private var meFetchedForVisit = false
    // (v2.1.24 B10) Atomic in-flight flag: the check-then-set below can race
    // when fetchMe() is called from IO coroutines.
    private val meFetching = AtomicBoolean(false)

    /** (Phase 5A) True while the native Login is the boot / signed-out
     * entry point. The Login/OTP Back button must then ask MainActivity
     * to double-back to exit (AccountNav.ExitApp) instead of goHome().
     * Cleared by goHome() on successful sign-in. */
    var bootLoginMode: Boolean = false

    /** (v2.1.36) True while Who's watching / the default PIN pad is
     * the boot gate: Back must double-back to exit, never slip into
     * Home past the profile choice/lock. Cleared by goHome(). */
    var profileGateMode: Boolean = false

    /** Replace the top destination (PIN pad -> its action screen, so
     * Back does not land on the pad again). */
    fun replaceTop(dest: AccountDestination) {
        _uiState.update { state ->
            val stack = if (state.backStack.isEmpty()) {
                listOf(dest)
            } else {
                state.backStack.dropLast(1) + dest
            }
            state.copy(backStack = stack)
        }
        onDestinationEntered(dest)
    }

    /** (v2.1.29 account provider state) Fired after a cloud/file
     * restore lands provider state in the store. MainActivity wires
     * it to a Home provider reload: the post-login restore runs in
     * the background AFTER Home already painted, and nothing used to
     * tell Home — restored ON providers sat in the store while Home
     * stayed on "No provider selected" until Try Again / restart. */
    var onProvidersRestored: (() -> Unit)? = null
    /** (v2.8.0 sync desired-state) Fired after a quiet sync
     * pull imported a changed account snapshot. MainActivity
     * repaints live surfaces silently — no toast or notice. */
    var onSyncStateChanged: (() -> Unit)? = null
    /** Profile switch/delete: Home must drop the old profile's tabs/feed at once. */
    var onProfileSwitched: (() -> Unit)? = null

    private var cloudPushJob: Job? = null
    /** True once the debounced job has left its delay and is
     * inside (or queued for) the actual push. A schedule call
     * then must NOT cancel it — cancelling a queued/running
     * push and restarting the debounce is writer churn; the
     * dirty flag alone is enough, the running push (or its
     * dirty-recheck loop) exports the newer state. */
    private val cloudPushExecuting =
        java.util.concurrent.atomic.AtomicBoolean(false)
    private var startPullDone = false

    /** (v2.1.29 account provider state) Debounced quiet snapshot
     * push after a provider toggle, so the account remembers ON/OFF
     * even if the app is killed before sign-out (previously the
     * snapshot was pushed only on sign-out / manual sync, so toggles
     * never reached the account). No-op signed out; respects the
     * restore-failed upload block inside cloudBackupNow. */
    @Volatile
    private var cloudPushFirstAt = 0L
    @Volatile
    private var cloudPushLastFailedAt = 0L

    fun scheduleCloudBackup(immediate: Boolean = false, markDirty: Boolean = true) {
        // Dirty flag persisted SYNCHRONOUSLY, before the debounce
        // job exists: process death inside the debounce (or
        // before the IO job even ran — the old async write) no
        // longer loses the change. Settings writes already mark
        // dirty in the store; this covers provider/profile state.
        // The MainActivity dirty watcher passes markDirty=false:
        // it is only turning an existing flag into a push, and
        // re-stamping would keep the flag forever newer than
        // every export that carried it.
        if (markDirty) {
            try {
                store.markCloudSyncDirty()
            } catch (e: Exception) {
            }
        }
        val previous = cloudPushJob
        if (previous?.isActive == true && cloudPushExecuting.get()) {
            // Push already queued/running: the dirty flag above
            // is enough. The push loop re-checks it after the
            // current attempt and pushes again if it is newer
            // than the export it just sent.
            return
        }
        val now = System.currentTimeMillis()
        if (cloudPushFirstAt == 0L) cloudPushFirstAt = now
        val firstAt = cloudPushFirstAt
        previous?.cancel()
        cloudPushJob = viewModelScope.launch(Dispatchers.IO) {
            // Coalesced debounce with a max wait: continuous
            // changes push at least every 30 s instead of
            // deferring forever, and a failed push backs off
            // 60 s instead of retrying on every watcher tick.
            val debounce = if (immediate) 500L else 8_000L
            val maxWaitLeft = (firstAt + 30_000L - now).coerceAtLeast(500L)
            val backoffLeft = if (cloudPushLastFailedAt > 0L) {
                (cloudPushLastFailedAt + 60_000L - now).coerceAtLeast(0L)
            } else {
                0L
            }
            delay(maxOf(minOf(debounce, maxWaitLeft), backoffLeft))
            // Never push while a login restore is still landing:
            // the local state is still the pre-restore (possibly
            // wiped) one, and POSTing it overwrites the account
            // snapshot the restore is reading. Wait for the
            // restore to settle, then push the merged state.
            var waitedMs = 0L
            while (restoreInFlight && waitedMs < 120_000L) {
                delay(2_000L)
                waitedMs += 2_000L
            }
            refreshSignedInAwait()
            if (_uiState.value.signedIn) {
                // (v2.9.0 F1) Pull-merge before push happens
                // inside cloudBackupNow. The old shape called
                // pullSync() here, but pullSync early-returned
                // whenever the dirty flag stood — which this very
                // schedule had just written — so the pull never
                // ran and the push overwrote newer account state.
                // An unchanged snapshot is suppressed inside
                // cloudBackupNow (no POST).
                cloudPushFirstAt = 0L
                cloudPushExecuting.set(true)
                try {
                    var loopCount = 0
                    var pushedOk = false
                    while (loopCount < 5) {
                        loopCount++
                        val pushStartedAt = System.currentTimeMillis()
                        val pushed = cloudBackupNow(force = true, quiet = true)
                        pushedOk = pushed
                        // Failed push: dirty flag stands for the
                        // next trigger — never spin retrying here.
                        if (!pushed) break
                        // A change that landed after the export
                        // (schedule only wrote the dirty flag
                        // while this push ran) must not wait for
                        // an unrelated trigger: push it now.
                        loadSettingsAwait()
                        val dirtyAt = settingString("cloudSyncDirtyAt", "")
                            .toLongOrNull() ?: 0L
                        if (dirtyAt <= pushStartedAt) break
                        delay(500L)
                    }
                    cloudPushLastFailedAt =
                        if (pushedOk) 0L else System.currentTimeMillis()
                } finally {
                    cloudPushExecuting.set(false)
                }
            } else {
                cloudPushFirstAt = 0L
            }
        }
    }

    /** Plugin auto-update after login/app-open: force-fresh
     * manifest check (restored plugins may be old), respecting
     * the plugAutoUpd setting inside the engine. Persisted +
     * coalesced engine-side, so busy/offline keeps the force. */
    fun schedulePluginUpdateCheck(force: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                callData(
                    "pluginUpdateSchedule",
                    JSONObject().put("manual", false).put("force", force),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
    }

    /** (v2.10.1 ack-after-push) Immediate snapshot push for
     * the admin-control ack: writes the dirty flag first (so
     * the unchanged fast path can never skip the export that
     * carries the applied command), supersedes a pending
     * debounced push, and returns the confirmed push result.
     * The engine acks only when this returns true. */
    suspend fun pushCloudBackupNowImmediate(): Boolean {
        refreshSignedInAwait()
        if (!_uiState.value.signedIn) return false
        writeSetting(
            "cloudSyncDirtyAt",
            System.currentTimeMillis().toString(),
        )
        if (!cloudPushExecuting.get()) cloudPushJob?.cancel()
        return cloudBackupNow(force = true, quiet = true)
    }

    /** (v2.9.7 delete-stays-deleted) Offline queue retry: a
     * persisted dirty flag (e.g. a repo deleted while offline,
     * then the app killed inside the debounce) must push on the
     * next app open / resume, not wait for an unrelated change.
     * The push itself is pull-first with the ETag guard, so a
     * still-offline device simply keeps the flag for the next
     * open/resume/quiet-pull. No-op when a push is already
     * queued or nothing is dirty. */
    fun retryDirtySync() {
        if (cloudPushJob?.isActive == true) return
        viewModelScope.launch(Dispatchers.IO) {
            loadSettingsAwait()
            val dirtyAt = settingString("cloudSyncDirtyAt", "")
                .toLongOrNull() ?: 0L
            if (dirtyAt <= 0L) return@launch
            refreshSignedInAwait()
            if (_uiState.value.signedIn &&
                cloudPushJob?.isActive != true
            ) {
                scheduleCloudBackup(immediate = true)
            }
        }
    }

    /** (v2.1.29 account provider state) Cold start already signed
     * in, but no ON provider locally (restore missed, data cleared,
     * first start after reinstall-login): pull the account snapshot
     * once in the background so saved providers come back on their
     * own. Scoped to the empty-local case — a device with providers
     * ON is never blanked or reverted by a start pull; the full
     * pull still happens at login. Pull failure leaves local state
     * untouched and schedules the existing retry. */
    fun pullCloudStateOnStart() {
        if (startPullDone) return
        startPullDone = true
        syncJob?.cancel()
        syncJob = viewModelScope.launch(Dispatchers.IO) {
            refreshSignedInAwait()
            if (!_uiState.value.signedIn) {
                // App-open plugin auto-update runs signed out too;
                // login completion re-schedules it force-fresh.
                schedulePluginUpdateCheck(force = false)
                return@launch
            }
            // (v2.7.3) Cold start signed in: if local data belongs
            // to a different account, wipe before any pull/upload.
            try {
                callData("accountIsolate", JSONObject().put("id", "")
                    .put("email", _uiState.value.signedInEmail)
                    .put("adoptIfUnknown", true))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // (v2.9.0 F7) Fail closed: without a proven
                // isolation, no pull/upload may touch this data.
                restoreFailedInSession = true
                _uiState.update {
                    it.copy(backup = it.backup.copy(
                        lastSyncError = ZaynI18n.t("Sync blocked for account safety", "অ্যাকাউন্টের নিরাপত্তার জন্য সিঙ্ক বন্ধ"),
                    ))
                }
                return@launch
            }
            // (v2.9.7) A dirty flag left by an offline change
            // (repo delete included) retries its push on open.
            retryDirtySync()
            // (v2.1.39 sync audit) Raw local truth in one read:
            // installed repos + ON rows. Zero repos on a signed-in
            // device is a wiped/partially-restored device, never an
            // intentional empty profile (a new profile still has
            // the shared repos installed, just OFF/hidden) — pull
            // regardless of profile count or orphaned ON rows, or
            // a restore that landed profiles but no repos could
            // never heal on later cold starts.
            var reposInstalled = -1
            var providersOn = -1
            try {
                val data = callData("engineStatus", JSONObject())
                reposInstalled = data.optInt("reposInstalled", -1)
                providersOn = data.optInt("providersOn", -1)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
            if (reposInstalled == 0) {
                restoreOrUpload()
                if (restoreFailedInSession) retrySync()
                schedulePluginUpdateCheck(force = true)
                return@launch
            }
            if (providersOn != 0) {
                // (v2.8.0) Signed-in cold open always quiet-pulls
                // the account snapshot once, so synced provider
                // configuration lands on open even when local
                // providers exist. Merge semantics + ETag make
                // this safe and cheap when unchanged.
                pullSync()
                schedulePluginUpdateCheck(force = false)
                return@launch
            }
            // (profile isolation fix) With sub-profiles, zero ON
            // providers can be intentional (a new profile starts
            // empty) — never pull the account snapshot over it.
            val profileCount = try {
                callData("profilesState", JSONObject())
                    .optJSONObject("state")?.optJSONArray("profiles")?.length() ?: 1
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                1
            }
            if (profileCount > 1) {
                pullSync()
                schedulePluginUpdateCheck(force = false)
                return@launch
            }
            restoreOrUpload()
            if (restoreFailedInSession) retrySync()
            schedulePluginUpdateCheck(force = true)
        }
    }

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
            throw EngineError(resp.str("code", "engine_error"), resp.str("message", "Engine error"))
        }
        val data = resp.optJSONObject("data") ?: JSONObject()
        if (data.has("ok") && !data.optBoolean("ok", true)) {
            throw EngineError(data.str("code", "engine_error"), data.str("message", "Engine error"))
        }
        return data
    }

    /** Raw engine call: returns the `data` object even for cloudHttp,
     * whose data carries {status, json, text} for ANY HTTP answer. */
    private suspend fun callRaw(method: String, params: JSONObject): JSONObject {
        val resp = engine.call(method, params, nextRequestId(method))
        if (!resp.optBoolean("ok", false)) {
            throw EngineError(resp.str("code", "engine_error"), resp.str("message", "Engine error"))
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
        // (v2.1.29 item 14) Same-destination guard: double-taps must
        // not stack duplicate destinations.
        if (_uiState.value.backStack.lastOrNull() == dest) return
        _uiState.update { state ->
            val stack = (state.backStack + dest).takeLast(MAX_BACK_STACK)
            state.copy(backStack = stack)
        }
        onDestinationEntered(dest)
    }

    /** (v2.1.29 item 14) Dock Settings tap on a sub-page pops back
     * to the hub (root-switch to the hub when it is not on the stack). */
    fun popToHub() {
        val stack = _uiState.value.backStack
        val idx = stack.lastIndexOf(AccountDestination.SettingsHub)
        if (idx >= 0) {
            if (idx == stack.lastIndex) return
            _uiState.update { it.copy(backStack = it.backStack.take(idx + 1)) }
            onDestinationEntered(AccountDestination.SettingsHub)
        } else {
            navigateAsRoot(AccountDestination.SettingsHub)
        }
    }

    /**
     * (v2.1.26 Fix 8) Cross-module entry: opening an Account
     * destination from Home / Browse / Providers (or a dock button)
     * RESETS the stack to just that destination, so a stale
     * SettingsPage / Downloads left from an earlier visit cannot
     * hijack Back. Within-Account pushes (SettingsHub -> SettingsPage
     * / Profile / Login -> Otp) still use navigateTo(). The boot-login
     * path (showNativeLogin) does not use this entry point.
     */
    fun navigateAsRoot(dest: AccountDestination) {
        _uiState.update { it.copy(backStack = listOf(dest)) }
        onDestinationEntered(dest)
    }

    fun popBack(): Boolean {
        // (whole-app audit W9-L-B) Login/Signup are a `mode` inside the
        // single Login destination, not destinations of their own — so
        // the stack pop below can never step back from the form. Back
        // on the Login/Signup form returns to Welcome instead of
        // falling through to MainActivity's double-back-to-exit. OTP
        // is a separate destination, so it still pops normally.
        val state = _uiState.value
        if (state.login.mode != "welcome" && state.backStack.lastOrNull() is AccountDestination.Login) {
            _uiState.update { it.copy(login = it.login.copy(mode = "welcome", error = null)) }
            return true
        }
        val stack = state.backStack
        // (v2.1.74) Downloads opened as a root (dock/settings
        // shortcut) backs to the Settings hub, not Home. With the
        // hub already under it, the normal pop below does this.
        if (stack.size == 1 && stack.lastOrNull() is AccountDestination.Downloads &&
            !bootLoginMode && !profileGateMode
        ) {
            navigateAsRoot(AccountDestination.SettingsHub)
            return true
        }
        if (stack.size <= 1) return false
        _uiState.update { it.copy(backStack = it.backStack.dropLast(1)) }
        return true
    }

    fun goHome() {
        // (Phase 5A) Sign-in completed (or leaving the account flow):
        // the boot login ends here.
        bootLoginMode = false
        profileGateMode = false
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
                // (v2.1.25 Fix 5-ext) The "Check for updates" row IS
                // the check: start it on open so the user never taps
                // twice for one check. updateJob is shared by
                // check/download/install, so never auto-check while a
                // download or install is in flight — cancelling it
                // would strand the update in `downloading`/`installing`.
                // No stored record on entry (D3): the record is
                // in-memory from this session's checks only.
                val u = _uiState.value.update
                if (!u.checking && !u.downloading && !u.installing) checkUpdate(manual = false)
            }
            is AccountDestination.Backup, is AccountDestination.Restore -> loadSettings()
            is AccountDestination.WhoIsWatching,
            is AccountDestination.Profiles,
            is AccountDestination.ManageProfiles,
            is AccountDestination.ProfileEdit,
            is AccountDestination.ProfilePin -> loadProfiles()
            else -> Unit
        }
    }

    // ---- settings snapshot ----

    fun settingString(key: String, def: String = ""): String =
        _uiState.value.settings?.str(key, def) ?: def

    fun settingBool(key: String, def: Boolean = false): Boolean =
        _uiState.value.settings?.optBoolean(key, def) ?: def

    /** Awaitable settings reload: the same settingsGet + state update
     * as loadSettings(), but suspending, so callers that must read a
     * FRESH value — the manual-photo guard in restoreOrUpload
     * (W8-W4) — can await it instead of racing the fire-and-forget
     * loadSettings() job. */
    private suspend fun loadSettingsAwait() {
        try {
            val data = callData("settingsGet", JSONObject())
            val snap = data.optJSONObject("settings") ?: JSONObject()
            _uiState.update { it.copy(settings = snap, settingsLoaded = true, isBengali = isBengali()) }
            applyProfileFromSettings(snap)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.update { it.copy(settingsLoaded = true) }
        }
    }

    /** (v2.1.24) Same rule as BrowseViewModel.isBengali (Fix 19):
     * appLang is stored under its English name ("Bengali"), but a
     * "বাংলা" value can also arrive — accept both. */
    fun isBengali(): Boolean =
        try {
            val lang = store.getSettingString("appLang", "English")
            ZaynI18n.setLanguage(lang)
            lang in setOf("Bengali", "বাংলা")
        } catch (e: Exception) {
            false
        }

    fun loadSettings() {
        settingsJob?.cancel()
        settingsJob = viewModelScope.launch(Dispatchers.IO) { loadSettingsAwait() }
    }

    /** settingsSet (ZaynEngine.kt:2459-2504 -> EngineStore.setSetting).
     * dns/jsdelivrProxy rebuild the HTTP client and
     * backupFreq/backupFolder re-schedule natively — Compose only
     * writes the key (audit §14.4). */
    fun setSetting(key: String, value: Any?) {
        // (v2.1.28 Fix 3) Optimistic paint in the same tick: the
        // switch/row used to wait for the IO round-trip + disk write
        // before flipping, so toggles felt stuck and could flip back
        // under a fast second tap. Honest revert (reload) on failure.
        val previous = _uiState.value.settings
        _uiState.update { state ->
            val snap = JSONObject(state.settings?.toString() ?: "{}")
            if (value == null) snap.remove(key) else snap.put(key, value)
            val bn = if (key == "appLang") { ZaynI18n.setLanguage(value.toString()); value == "Bengali" || value == "বাংলা" } else state.isBengali
            state.copy(settings = snap, isBengali = bn)
        }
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
                // A real change syncs to the account (the store
                // already marked dirty synchronously in the same
                // edit; this schedules the coalesced push).
                // Re-writing the same value schedules nothing.
                val unchanged = previous != null && previous.has(key) &&
                    canonicalJson(previous.opt(key)) == canonicalJson(value)
                if (!unchanged && !key.startsWith("cloud")) {
                    scheduleCloudBackup()
                }
                // (v2.1.30 B&W) Theme + layout picks recreate the
                // activity so every module re-reads the mode at once.
                if ((key == "layout" || key == "theme") && value is String) onNavigate(AccountNav.ReloadApp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(settings = previous) }
                // (v2.1.77) Honest reason when the engine gives one
                // (e.g. WebView Proxy unsupported on this device):
                // the toggle reverts above and the real message shows.
                toast((e as? EngineError)?.message?.let { ZaynI18n.t(it) } ?: ZaynI18n.t("Could not save setting", "সেটিংস সংরক্ষণ করা যায়নি"))
            }
        }
    }

    fun setLoginField(patch: LoginUiState) {
        _uiState.update { it.copy(login = patch) }
    }

    // ---- auth: status / OTP / sign-in / sign-out ----

    /** Awaitable signed-in read: the same cloudStatus + state update
     * as refreshSignedIn(), but suspending, so the post-login sync job
     * (W8-W3) can await the flag before fetchMe() instead of racing
     * it — fetchMe() no-ops while signedIn is still false. */
    private suspend fun refreshSignedInAwait() {
        try {
            val data = callData("cloudStatus", JSONObject())
            _uiState.update {
                it.copy(
                    signedIn = data.optBoolean("signedIn", false),
                    signedInEmail = data.str("email", ""),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Signed-out is the safe default.
        }
    }

    fun refreshSignedIn() {
        viewModelScope.launch(Dispatchers.IO) { refreshSignedInAwait() }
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
        _uiState.update { it.copy(login = it.login.copy(busy = true)) }
        if (isSignup) {
            body.put("name", login.name)
                // (v2.1.48) Server validateSignupProfile requires
                // "mobile_number"; sending "mobile" made EVERY signup
                // OTP request fail 400 invalid_mobile_number — no OTP
                // was ever sent (login has no profile fields, so it
                // worked).
                .put("mobile_number", login.mobile)
                .put("sex", login.sex)
                .put("birth_date", AccountStrings.dobToIso(login.dob))
            if (login.name.isBlank()) {
                _uiState.update { it.copy(login = it.login.copy(busy = false, error = AccountStrings.authReqError(0, "invalid_name", "", isBengali()))) }
                return
            }
            if (!AccountStrings.validMobile(login.mobile)) {
                _uiState.update { it.copy(login = it.login.copy(busy = false, error = AccountStrings.authReqError(0, "invalid_mobile_number", "", isBengali()))) }
                return
            }
            if (AccountStrings.dobToIso(login.dob).isBlank()) {
                _uiState.update { it.copy(login = it.login.copy(busy = false, error = AccountStrings.authReqError(0, "invalid_birth_date", "", isBengali()))) }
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
        otpSendJob?.cancel()
        otpSendJob = viewModelScope.launch(Dispatchers.IO) {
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
                    _uiState.update { it.copy(login = it.login.copy(busy = false), otp = it.otp.copy(sending = false, sent = true, failed = false, error = null)) }
                    startResendCooldown()
                } else {
                    val msg = AccountStrings.authReqError(
                        status,
                        json?.str("error", "") ?: "",
                        json?.str("message", "") ?: "",
                        isBengali(),
                        json?.optLong("retry_after", 0L) ?: 0L,
                    )
                    // Verify is disabled on failed (audit §3.1) — the user must request again.
                    _uiState.update { it.copy(login = it.login.copy(busy = false), otp = it.otp.copy(sending = false, sent = false, failed = true, error = msg)) }
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(login = it.login.copy(busy = false), otp = it.otp.copy(sending = false)) }
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(login = it.login.copy(busy = false), otp = it.otp.copy(sending = false, sent = false, failed = true, error = ZaynI18n.t("Could not reach the Zayn Play server — check your connection and try again.", "Zayn Play সার্ভারে পৌঁছানো যায়নি — ইন্টারনেট দেখে আবার চেষ্টা করুন।")))
                }
            }
        }
    }

    /** (v2.1.29 item 7) 30s resend cooldown with a live countdown. */
    private fun startResendCooldown() {
        otpCooldownJob?.cancel()
        _uiState.update { it.copy(otp = it.otp.copy(resendCooldownSec = 30)) }
        otpCooldownJob = viewModelScope.launch {
            while (_uiState.value.otp.resendCooldownSec > 0) {
                delay(1_000L)
                _uiState.update {
                    it.copy(otp = it.otp.copy(resendCooldownSec = (it.otp.resendCooldownSec - 1).coerceAtLeast(0)))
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
        // (v2.1.29 item 7) Never cancel an in-flight verify, and
        // respect the 30s cooldown.
        if (otp.sending || otp.verifying || otp.resendCooldownSec > 0) return
        // Resend re-sends the same purpose + fields (HTML:8996-9003).
        _uiState.update { it.copy(otp = it.otp.copy(sending = true, failed = false, error = null)) }
        otpSendJob?.cancel()
        otpSendJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val body = JSONObject().put("email", otp.email).put("purpose", otp.purpose)
                if (otp.isSignup) {
                    body.put("name", otp.signupName).put("mobile_number", otp.signupMobile)
                        .put("sex", otp.signupSex).put("birth_date", otp.signupDobIso)
                }
                val params = JSONObject()
                    .put("path", "/auth/otp/request").put("method", "POST")
                    .put("body", body.toString()).put("auth", false)
                val data = callRaw("cloudHttp", params)
                val status = data.optInt("status", 0)
                if (status in 200..299) {
                    _uiState.update { it.copy(otp = it.otp.copy(sending = false, sent = true, failed = false, error = null)) }
                    startResendCooldown()
                } else {
                    val json = data.optJSONObject("json")
                    _uiState.update {
                        it.copy(otp = it.otp.copy(sending = false, failed = true, error = AccountStrings.authReqError(status, json?.str("error", "") ?: "", json?.str("message", "") ?: "", isBengali(), json?.optLong("retry_after", 0L) ?: 0L)))
                    }
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(otp = it.otp.copy(sending = false)) }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(otp = it.otp.copy(sending = false, failed = true, error = ZaynI18n.t("Could not reach the Zayn Play server — check your connection and try again.", "Zayn Play সার্ভারে পৌঁছানো যায়নি — ইন্টারনেট দেখে আবার চেষ্টা করুন।"))) }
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
        otpVerifyJob?.cancel()
        otpVerifyJob = viewModelScope.launch(Dispatchers.IO) {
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
                    // (v2.7.3 account isolation) Wipe a previous
                    // account's local data BEFORE identity/restore/
                    // upload, so it can never sync into this account.
                    var isolateOk = true
                    try {
                        callData("accountIsolate", JSONObject()
                            .put("id", user?.str("id", "") ?: "")
                            .put("email", user?.str("email", otp.email) ?: otp.email))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // (v2.9.0 F7) Fail closed: the previous
                        // account's data may still be local, so
                        // the restore/upload below must not run
                        // (it would merge or upload that data
                        // into this account). Sign-in itself
                        // stands; sync retries next launch.
                        isolateOk = false
                        restoreFailedInSession = true
                        _uiState.update {
                            it.copy(backup = it.backup.copy(
                                lastSyncError = ZaynI18n.t("Sync blocked for account safety", "অ্যাকাউন্টের নিরাপত্তার জন্য সিঙ্ক বন্ধ"),
                            ))
                        }
                    }
                    resetSyncIdentity(user?.str("email", otp.email) ?: otp.email)
                    applyUser(user, otp)
                    _uiState.update { it.copy(otp = it.otp.copy(verifying = false, code = "")) }
                    refreshSignedIn()
                    toast(ZaynI18n.t("Signed in"))
                    // After sign-in the user goes straight home.
                    goHome()
                    Log.d("ZaynPlay", "[postlogin] verifyOtp ok -> goHome ms=${SystemClock.elapsedRealtime() - flipT0}")
                    // Background cloud sync (was awaited above, before
                    // fetchMe): same restoreOrUpload(), same failure
                    // surfacing, off the login-blocking path.
                    // (whole-app audit W8-W5) A failed restore schedules
                    // the +20 s / +50 s retry (retrySync) instead of
                    // blocking all uploads until relaunch. (W8-W3)
                    // refreshSignedIn() is AWAITED before fetchMe() now:
                    // fetchMe() no-ops while signedIn is still false,
                    // and the sync's duration no longer has to be what
                    // lets that flag land. A fresh sign-in supersedes a
                    // stale background sync still running. Launched on
                    // viewModelScope (a sibling of the verify job, not its
                    // child) so it survives the verify job finishing.
                    syncJob?.cancel()
                    syncRetryJob?.cancel()
                    // (v2.1.39 sync audit) A debounced push queued
                    // before login must not fire over the account
                    // snapshot while the restore below is landing.
                    cloudPushJob?.cancel()
                    syncJob = viewModelScope.launch(Dispatchers.IO) {
                        val syncT0 = SystemClock.elapsedRealtime()
                        try {
                            if (isolateOk) restoreOrUpload()
                            if (restoreFailedInSession) retrySync()
                            // Login completion schedules the plugin
                            // auto-update (force-fresh manifests:
                            // restored plugins may be old). It was
                            // never scheduled here, so a fresh
                            // login kept stale plugins until some
                            // unrelated trigger.
                            schedulePluginUpdateCheck(force = true)
                            refreshSignedInAwait()
                            fetchMe()
                        } finally {
                            Log.d("ZaynPlay", "[postlogin] background sync done ms=${SystemClock.elapsedRealtime() - syncT0} failed=$restoreFailedInSession")
                        }
                    }
                } else {
                    val msg = AccountStrings.authReqError(
                        status,
                        json?.str("error", "") ?: "",
                        json?.str("message", "") ?: "",
                        isBengali(),
                    )
                    _uiState.update { it.copy(otp = it.otp.copy(verifying = false, error = msg)) }
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(otp = it.otp.copy(verifying = false)) }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(otp = it.otp.copy(verifying = false, error = ZaynI18n.t("Could not reach the Zayn Play server — check your connection and try again.", "Zayn Play সার্ভারে পৌঁছানো যায়নি — ইন্টারনেট দেখে আবার চেষ্টা করুন।"))) }
            }
        }
    }

    /** zpCloudApplyUser (HTML:6077-6108): persists only keys actually
     * present in the user object; the cloud name fills local
     * profileName only if it is still the default 'Zayn' or empty;
     * no cloud photo is ever applied. */
    private suspend fun applyUser(user: JSONObject?, otp: OtpUiState) {
        if (user == null) return
        val email = user.str("email", "")
        val name = user.str("name", "")
        if (email.isNotBlank()) writeSetting("cloudEmail", email)
        if (name.isNotBlank()) writeSetting("cloudName", name)
        if (user.has("mobile_number")) writeSetting("cloudMobile", user.str("mobile_number", ""))
        if (user.has("sex")) writeSetting("cloudSex", user.str("sex", ""))
        if (user.has("birth_date")) writeSetting("cloudBirthDate", user.str("birth_date", ""))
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
        clearVerifiedPins()
        // (v2.1.29 item 6) Single-flight: double-tap must not run two
        // sign-out sequences.
        if (!signingOutGuard.compareAndSet(false, true)) return
        _uiState.update { it.copy(signingOut = true) }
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
            // (v2.7.3) Remember whose local data this is, so a
            // different account signing in next wipes it first.
            try {
                callData("accountMarkOwner", JSONObject().put("id", "")
                    .put("email", _uiState.value.signedInEmail.ifBlank { _uiState.value.profile.email }))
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
            lastSyncHash = ""
            lastSyncContentHash = ""
            lastSyncEtag = ""
            _uiState.update { it.copy(signedIn = false, signedInEmail = "", profile = ProfileData(), signingOut = false) }
            signingOutGuard.set(false)
            loadSettings()
            toast(ZaynI18n.t("Signed out", "সাইন আউট হয়েছে"))
            // (v2.1.29 item 6) Boot-login seam: MainActivity resets the
            // stack + boot-login mode — Back must not re-enter the app.
            onNavigate(AccountNav.Go("boot-login"))
        }
    }

    /** (v2.7.1 ban popup) MainActivity's ban watcher signed the
     * account out itself (unbanned but session revoked, or token
     * expired): mirror that in UI state so no screen still shows
     * the old signed-in account. Navigation to Login is
     * MainActivity's (showNativeLogin) — no toast, no re-entry. */
    fun onExternalSignOut() {
        clearVerifiedPins()
        _uiState.update { it.copy(signedIn = false, signedInEmail = "", profile = ProfileData()) }
        loadSettings()
    }

    /** 401 expiry (zpCloudSessionExpired, HTML:6153-6159): clear the
     * keys, toast, show the welcome page. */
    private suspend fun sessionExpired() {
        clearVerifiedPins()
        try {
            callData("accountMarkOwner", JSONObject().put("id", "")
                .put("email", _uiState.value.signedInEmail.ifBlank { _uiState.value.profile.email }))
        } catch (e: Exception) {
        }
        try {
            callData("cloudSignOut", JSONObject())
        } catch (e: Exception) {
        }
        for (key in listOf("cloudName", "cloudEmail", "cloudMobile", "cloudSex", "cloudBirthDate", "cloudLastBackup")) {
            writeSetting(key, "")
        }
        lastSyncHash = ""
        lastSyncContentHash = ""
        lastSyncEtag = ""
        _uiState.update { it.copy(signedIn = false, signedInEmail = "") }
        loadSettings()
        toast(ZaynI18n.t("Session expired — please sign in again", "সেশন শেষ — আবার সাইন ইন করুন"))
        onNavigate(AccountNav.Go("boot-login"))
    }

    // ---- (v2.1.36) sub-profiles ----

    /** True while the system photo picker result belongs to a
     * sub-profile edit (MainActivity routes it to
     * [stageProfilePhoto] instead of the account profile save). */
    var awaitingSubProfilePhoto: Boolean = false

    /** PINs verified this session (PIN pad -> edit/delete), so the
     * edit screen's Save/Delete does not ask again. Memory only. */
    private val verifiedProfilePins = mutableMapOf<String, String>()

    fun rememberVerifiedPin(id: String, pin: String) {
        verifiedProfilePins[id] = pin
    }

    /** (v2.11.4 A2) Plain verified PINs never outlive the
     * action/session that needed them. */
    fun clearVerifiedPins() {
        verifiedProfilePins.clear()
    }

    private fun parseProfilesState(state: JSONObject) {
        val arr = state.optJSONArray("profiles") ?: JSONArray()
        val list = mutableListOf<SubProfile>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            list += SubProfile(
                id = p.str("id", ""),
                name = p.str("name", ""),
                avatar = p.str("avatar", ""),
                photo = p.str("photo", ""),
                hasPin = p.optBoolean("hasPin", false),
                isDefault = p.optBoolean("isDefault", false),
                isActive = p.optBoolean("isActive", false),
            )
        }
        // (2026-12-16 owner order) Default profile first, then the
        // rest in their existing order (stable sort) — applies to
        // Who's watching (app-open + Settings) and Manage Profiles,
        // which all read this one list. Display order only; the
        // stored profile order is untouched.
        val ordered = list.sortedByDescending { it.isDefault }
        _uiState.update {
            it.copy(
                profiles = it.profiles.copy(
                    profiles = ordered,
                    activeId = state.str("activeId", ""),
                    defaultId = state.str("defaultId", ""),
                    askOnOpen = state.optBoolean("askOnOpen", false),
                    loading = false,
                    busy = false,
                ),
            )
        }
    }

    fun loadProfiles() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("profilesState", JSONObject())
                data.optJSONObject("state")?.let { parseProfilesState(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(profiles = it.profiles.copy(loading = false)) }
            }
        }
    }

    /** Run one profile bridge arm; on success refresh state, sync to
     * the account (debounced) and run [onOk]. Errors toast honestly. */
    private fun profileCall(
        method: String,
        params: JSONObject,
        onOk: (JSONObject) -> Unit = {},
    ) {
        if (_uiState.value.profiles.busy) return
        _uiState.update { it.copy(profiles = it.profiles.copy(busy = true)) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData(method, params)
                data.optJSONObject("state")?.let { parseProfilesState(it) }
                _uiState.update { it.copy(profiles = it.profiles.copy(busy = false)) }
                loadSettings()
                scheduleCloudBackup()
                onOk(data)
            } catch (e: CancellationException) {
                throw e
            } catch (e: EngineError) {
                _uiState.update { it.copy(profiles = it.profiles.copy(busy = false)) }
                // Engine messages are English; Bengali UI gets the
                // same meaning in Bengali (strict single-language).
                val bn = _uiState.value.isBengali
                toast(
                    when (e.code) {
                        "wrong_pin" -> ZaynI18n.t("Wrong PIN", "ভুল PIN")
                        "pin_locked" -> {
                            val waitSec = Regex("(\\d+)").find(e.message ?: "")
                                ?.groupValues?.get(1) ?: "30"
                            ZaynI18n.t(
                                "Too many wrong PINs — try again in \$arg0 seconds",
                                "অনেকবার ভুল PIN — \$arg0 সেকেন্ড পরে আবার চেষ্টা করুন",
                                "arg0" to waitSec,
                            )
                        }
                        "pin_required" -> ZaynI18n.t("Enter this profile's PIN", "এই প্রোফাইলের PIN দিন")
                        "invalid_pin" -> ZaynI18n.t("PIN must be 4 to 8 digits", "PIN 4–8 সংখ্যার হতে হবে")
                        "invalid_name" -> ZaynI18n.t("Name cannot be blank", "নাম খালি রাখা যাবে না")
                        "last_profile" -> ZaynI18n.t("The last profile cannot be deleted", "শেষ প্রোফাইল মোছা যাবে না")
                        "switch_first" -> ZaynI18n.t("Switch to another profile first — the others are PIN-locked", "আগে অন্য প্রোফাইলে বদলান — বাকিগুলো PIN লক করা")
                        else -> e.message?.let { ZaynI18n.t(it) } ?: ZaynI18n.t("Could not save", "সেভ করা যায়নি")
                    },
                )
                loadProfiles()
            } catch (e: Exception) {
                _uiState.update { it.copy(profiles = it.profiles.copy(busy = false)) }
                toast(ZaynI18n.t("Could not save — please try again"))
            }
        }
    }

    fun createSubProfile(
        name: String,
        avatar: String,
        photo: String,
        pin: String,
        onOk: (String) -> Unit,
    ) {
        profileCall(
            "profileCreate",
            JSONObject().put("name", name).put("avatar", avatar)
                .put("photo", photo).put("pin", pin),
        ) { data -> onOk(data.str("id", "")) }
    }

    fun updateSubProfile(
        id: String,
        name: String,
        avatar: String,
        photo: String?,
        pin: String,
        onOk: () -> Unit,
    ) {
        val params = JSONObject().put("id", id).put("name", name)
            .put("avatar", avatar)
            .put("pin", pin.ifBlank { verifiedProfilePins[id] ?: "" })
        if (photo != null) params.put("photo", photo)
        profileCall("profileUpdate", params) {
            verifiedProfilePins.remove(id)
            onOk()
        }
    }

    fun setSubProfilePin(id: String, currentPin: String, newPin: String, onOk: () -> Unit) {
        profileCall(
            "profileSetPin",
            JSONObject().put("id", id).put("currentPin", currentPin)
                .put("newPin", newPin),
        ) {
            verifiedProfilePins.remove(id)
            onOk()
        }
    }

    /** Switch active profile; Home/providers reload for the new one. */
    fun switchSubProfile(id: String, pin: String, onOk: () -> Unit) {
        profileCall(
            "profileSwitch",
            JSONObject().put("id", id).put("pin", pin),
        ) {
            clearVerifiedPins()
            onProfileSwitched?.invoke()
            onOk()
        }
    }

    fun deleteSubProfile(id: String, pin: String, onOk: () -> Unit) {
        profileCall(
            "profileDelete",
            JSONObject().put("id", id)
                .put("pin", pin.ifBlank { verifiedProfilePins[id] ?: "" }),
        ) {
            verifiedProfilePins.remove(id)
            onProfileSwitched?.invoke()
            onOk()
        }
    }

    fun setDefaultSubProfile(id: String, pin: String = "", onOk: () -> Unit = {}) {
        profileCall(
            "profileSetDefault",
            JSONObject().put("id", id)
                .put("pin", pin.ifBlank { verifiedProfilePins[id] ?: "" }),
        ) {
            verifiedProfilePins.remove(id)
            onOk()
        }
    }

    fun setAskOnOpen(ask: Boolean) {
        profileCall("profileSetAskOnOpen", JSONObject().put("ask", ask))
    }

    fun requestSubProfilePhoto() {
        awaitingSubProfilePhoto = true
        onNavigate(AccountNav.PickProfilePhoto)
    }

    fun stageProfilePhoto(dataUrl: String) {
        awaitingSubProfilePhoto = false
        _uiState.update { it.copy(profiles = it.profiles.copy(stagedPhoto = dataUrl)) }
    }

    fun clearStagedProfilePhoto() {
        awaitingSubProfilePhoto = false
        _uiState.update { it.copy(profiles = it.profiles.copy(stagedPhoto = null)) }
    }

    /** Forgot-PIN recovery: email OTP to the account address, then
     * clear the PIN. The account holder proves ownership by mail —
     * the PIN is a household lock, not a second account password. */
    fun requestPinResetOtp(onResult: (Boolean, String) -> Unit) {
        val email = _uiState.value.signedInEmail
            .ifBlank { _uiState.value.profile.email }
        if (email.isBlank()) {
            onResult(false, ZaynI18n.t("Sign in first", "আগে সাইন ইন করুন"))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val params = JSONObject()
                    .put("path", "/auth/otp/request").put("method", "POST")
                    .put(
                        "body",
                        JSONObject().put("email", email).put("purpose", "login").toString(),
                    )
                    .put("auth", false)
                val data = callRaw("cloudHttp", params)
                val status = data.optInt("status", 0)
                if (status in 200..299) {
                    onResult(true, email)
                } else {
                    onResult(false, ZaynI18n.t("Could not send the code — try again", "কোড পাঠানো যায়নি — আবার চেষ্টা করুন"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(false, ZaynI18n.t("Could not reach the server — check your connection", "সার্ভারে পৌঁছানো যায়নি — ইন্টারনেট দেখুন"))
            }
        }
    }

    fun verifyPinResetOtp(profileId: String, code: String, onResult: (Boolean, String) -> Unit) {
        val email = _uiState.value.signedInEmail
            .ifBlank { _uiState.value.profile.email }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val params = JSONObject()
                    .put("path", "/auth/otp/verify").put("method", "POST")
                    .put(
                        "body",
                        JSONObject().put("email", email).put("code", code)
                            .put("purpose", "login").toString(),
                    )
                    .put("auth", false)
                val data = callRaw("cloudHttp", params)
                if (data.optInt("status", 0) != 200) {
                    onResult(false, ZaynI18n.t("Wrong or expired code", "ভুল বা মেয়াদ শেষ কোড"))
                    return@launch
                }
                callData("profileClearPinAfterOtp", JSONObject().put("id", profileId))
                loadProfiles()
                scheduleCloudBackup()
                onResult(true, "")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(false, ZaynI18n.t("Could not verify — try again", "যাচাই করা যায়নি — আবার চেষ্টা করুন"))
            }
        }
    }

    // ---- profile ----

    private fun applyProfileFromSettings(snap: JSONObject) {
        _uiState.update {
            it.copy(
                profile = it.profile.copy(
                    name = snap.str("cloudName", it.profile.name),
                    email = snap.str("cloudEmail", it.profile.email),
                    mobile = snap.str("cloudMobile", it.profile.mobile),
                    dobIso = snap.str("cloudBirthDate", it.profile.dobIso),
                    sex = snap.str("cloudSex", it.profile.sex),
                    profileName = snap.str("profileName", it.profile.profileName),
                    photo = snap.str("profilePhoto", it.profile.photo),
                    photoSource = snap.str("profilePhotoSource", it.profile.photoSource),
                    lastBackup = snap.str("cloudLastBackup", it.profile.lastBackup),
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
        if (meFetchedForVisit) return
        if (!_uiState.value.signedIn) return
        // (v2.1.24 B10) compareAndSet: a second concurrent call must not
        // start a duplicate /me request.
        if (!meFetching.compareAndSet(false, true)) return
        meFetchedForVisit = true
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
                meFetching.set(false)
            }
        }
    }

    /** commitProfileSave (HTML:14068-14130): writes name + photo +
     * source='manual', then a settingsGet read-back before applying;
     * rollback on mismatch — the only write-verify on this path. */
    fun saveProfile(name: String, photo: String?, removePhoto: Boolean) {
        if (name.isBlank()) {
            toast(ZaynI18n.t("Name cannot be blank", "নাম খালি রাখা যাবে না"))
            return
        }
        // (v2.1.24 B10) Cancel-and-replace: the latest save wins; an older
        // in-flight save must not read back afterwards and roll back the
        // newer one's values.
        profileSaveJob?.cancel()
        profileSaveJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val photoValue = when {
                    removePhoto -> ""
                    photo != null -> photo
                    else -> settingString("profilePhoto", "")
                }
                if (photoValue.length > MAX_PHOTO_CHARS) {
                    toast(ZaynI18n.t("Photo is too large"))
                    return@launch
                }
                val prevName = settingString("profileName", "")
                val prevPhoto = settingString("profilePhoto", "")
                writeSetting("profileName", name)
                writeSetting("profilePhoto", photoValue)
                writeSetting("profilePhotoSource", "manual")
                val data = callData("settingsGet", JSONObject())
                val snap = data.optJSONObject("settings") ?: JSONObject()
                val backName = snap.str("profileName", "")
                val backPhoto = snap.str("profilePhoto", "")
                if (backName != name || backPhoto != photoValue) {
                    // Rollback on mismatch.
                    writeSetting("profileName", prevName)
                    writeSetting("profilePhoto", prevPhoto)
                    toast(ZaynI18n.t("Could not save profile — please try again"))
                    loadSettings()
                    return@launch
                }
                _uiState.update { it.copy(settings = snap) }
                applyProfileFromSettings(snap)
                toast(ZaynI18n.t("Profile saved"))
                // (v2.1.31) Push the photo/name to the account now
                // (debounced) so a reinstall+login restores them
                // without waiting for sign-out/manual sync.
                scheduleCloudBackup()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(ZaynI18n.t("Could not save profile — please try again"))
            }
        }
    }

    /** doAct profilePhotoRemove (HTML:14304-14313): photo='' AND source='manual'. */
    fun removeProfilePhoto() {
        saveProfile(settingString("profileName", "Zayn").ifBlank { "Zayn" }, null, removePhoto = true)
    }

    /** Sync now (doAct cloudSyncNow, HTML:14332-14343): force-upload
     * of the full snapshot even when unchanged. Upload-only, never
     * downloads. */
    fun syncNow() {
        if (_uiState.value.backup.syncing) return
        viewModelScope.launch(Dispatchers.IO) {
            if (!_uiState.value.signedIn) {
                toast(ZaynI18n.t("Sign in to sync"))
                return@launch
            }
            _uiState.update { it.copy(backup = it.backup.copy(syncing = true, lastSyncError = null)) }
            val ok = cloudBackupNow(
                force = true, quiet = false,
                conflictRetryLimit = MAX_MANUAL_SYNC_CONFLICT_RETRIES,
            )
            _uiState.update { it.copy(backup = it.backup.copy(syncing = false)) }
            if (ok) {
                toast(ZaynI18n.t("Synced ✓ — your settings are saved in the cloud"))
            } else {
                val err = _uiState.value.backup.lastSyncError ?: ZaynI18n.t("Sync failed", "সিঙ্ক ব্যর্থ")
                toast(ZaynI18n.t("Sync failed: \$err", null, "err" to err))
            }
        }
    }

    /** zpCloudBackupNow (HTML:6244-6296): refuses to POST while
     * _restoreFailed — here: while a restore error is recorded in
     * this session. 1 MB client pre-check. */
    private var restoreFailedInSession = false

    /** Single-flight for every push (manual Sync, sign-out final
     * push, debounced toggle push, restore 404 upload): callers
     * queue on this mutex instead of interleaving pull/push and
     * racing the shared ETag/hash/dirty flag into spurious 412s
     * or an older push clearing a newer change's dirty flag. The
     * body lives in [cloudBackupNowLocked] so the conflict retry
     * can recurse WITHOUT re-acquiring this (non-reentrant) mutex
     * and deadlocking. Nothing called under the lock calls back
     * into cloudBackupNow synchronously: pullSync(fromPush = true)
     * never schedules a push, and scheduleCloudBackup only
     * launches an async job that queues here. */
    private val cloudBackupMutex = Mutex()

    /** (v2.1.39 sync audit) True while restoreOrUpload() is
     * landing the account snapshot. Uploads refuse meanwhile
     * (except restoreOrUpload's own 404 upload): a push from the
     * pre-restore local state — wiped after clear-data — would
     * overwrite the very snapshot being restored. */
    @Volatile
    private var restoreInFlight = false

    /** Canonical JSON (sorted keys, integral numbers normalised)
     * for equality/hash: key order must never make identical
     * state look changed. */
    private fun canonicalJson(value: Any?): String {
        val sb = StringBuilder()
        appendCanonical(sb, value)
        return sb.toString()
    }

    private fun appendCanonical(sb: StringBuilder, value: Any?) {
        when (value) {
            null, JSONObject.NULL -> sb.append("null")
            is JSONObject -> {
                sb.append('{')
                val keys = mutableListOf<String>()
                val it = value.keys()
                while (it.hasNext()) keys.add(it.next())
                keys.sort()
                var first = true
                for (k in keys) {
                    if (!first) sb.append(',')
                    first = false
                    sb.append(JSONObject.quote(k)).append(':')
                    appendCanonical(sb, value.opt(k))
                }
                sb.append('}')
            }
            is JSONArray -> {
                sb.append('[')
                for (i in 0 until value.length()) {
                    if (i > 0) sb.append(',')
                    appendCanonical(sb, value.opt(i))
                }
                sb.append(']')
            }
            is List<*> -> {
                sb.append('[')
                for ((i, v) in value.withIndex()) {
                    if (i > 0) sb.append(',')
                    appendCanonical(sb, v)
                }
                sb.append(']')
            }
            is Number -> {
                val d = value.toDouble()
                if (d == Math.floor(d) && !d.isInfinite()) {
                    sb.append(value.toLong().toString())
                } else {
                    sb.append(d.toString())
                }
            }
            is Boolean -> sb.append(value.toString())
            else -> sb.append(JSONObject.quote(value.toString()))
        }
    }

    /** Hash of a snapshot's synced CONTENT: savedAt (fresh on
     * every export) and downloads (device-local, stripped on
     * restore) are excluded, so an unchanged account state
     * hashes identically on push, pull and restore. The old raw
     * hash never matched (savedAt), so every debounced push
     * POSTed and every pull re-imported. */
    private fun snapshotHash(snapshot: JSONObject): String {
        val copy = JSONObject(snapshot.toString())
        copy.remove("savedAt")
        copy.remove("downloads")
        val canonical = canonicalJson(copy)
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun snapshotHashOfJson(jsonText: String): String = try {
        val json = JSONObject(jsonText)
        snapshotHash(json.optJSONObject("snapshot") ?: json)
    } catch (e: Exception) {
        ""
    }

    /** Clear the dirty flag only when it still carries the stamp
     * captured before the push: a change made during the push
     * re-stamped it and must stay dirty for the next push. */
    private suspend fun clearDirtyIfUnchanged(captured: String) {
        if (captured.isBlank()) return
        loadSettingsAwait()
        if (settingString("cloudSyncDirtyAt", "") == captured) {
            writeSetting("cloudSyncDirtyAt", "")
        }
    }

    private suspend fun cloudBackupNow(
        force: Boolean,
        quiet: Boolean,
        allowDuringRestore: Boolean = false,
        pullFirst: Boolean = true,
        conflictRetryLimit: Int = MAX_SYNC_CONFLICT_RETRIES,
    ): Boolean = cloudBackupMutex.withLock {
        cloudBackupNowLocked(
            force = force, quiet = quiet,
            allowDuringRestore = allowDuringRestore,
            pullFirst = pullFirst, conflictAttempt = 0,
            conflictRetryLimit = conflictRetryLimit,
        )
    }

    /** Push body; caller must hold [cloudBackupMutex]. The
     * conflict retry recurses into THIS function, never into
     * [cloudBackupNow], so it cannot deadlock on the mutex. */
    private suspend fun cloudBackupNowLocked(
        force: Boolean,
        quiet: Boolean,
        allowDuringRestore: Boolean = false,
        pullFirst: Boolean = true,
        conflictAttempt: Int = 0,
        conflictRetryLimit: Int = MAX_SYNC_CONFLICT_RETRIES,
    ): Boolean {
        if (restoreFailedInSession) return false
        if (restoreInFlight && !allowDuringRestore) return false
        // (v2.9.0 F1) Pull-merge BEFORE every push (manual sync,
        // sign-out, debounced toggle push alike): the push then
        // carries the If-Match ETag of the snapshot just pulled,
        // so a device that pushed in between answers 412 instead
        // of being silently overwritten. The restore 404 upload
        // is the one exception — there is nothing to pull.
        if (pullFirst && !allowDuringRestore) {
            val pulled = pullSync(fromPush = true)
            // (login-restore fix) A FAILED pull must not become
            // a blind push: pullSync used to swallow the
            // failure, and with no ETag known yet (cold start /
            // fresh sign-in) the POST carried no precondition,
            // so a wiped or stale local state silently
            // overwrote the account snapshot the pull could not
            // read — the next login then restored that empty
            // snapshot and content never came back. Abort
            // instead; the dirty flag stands and the next
            // schedule / cold start retries. With an ETag (or a
            // proven-absent snapshot) the precondition still
            // protects the push, so it may proceed.
            if (!pulled && lastSyncEtag.isBlank() && !syncKnownAbsent) {
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = ZaynI18n.t("Sync failed", "সিঙ্ক ব্যর্থ"))) }
                return false
            }
            // Fast no-op: pull proved unchanged and nothing is
            // dirty/healed, so exporting+POSTing would only mint
            // a new savedAt/ETag and manufacture conflicts for
            // other devices. Manual Sync succeeds instantly.
            if (pulled && lastPullUnchanged && conflictAttempt == 0) {
                loadSettingsAwait()
                val dirtyNow = settingString("cloudSyncDirtyAt", "")
                    .toLongOrNull() ?: 0L
                if (dirtyNow == 0L) {
                    val now = java.text.SimpleDateFormat(
                        "yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US,
                    ).apply {
                        timeZone = java.util.TimeZone.getTimeZone("UTC")
                    }.format(java.util.Date())
                    _uiState.update {
                        it.copy(backup = it.backup.copy(
                            syncedAt = now, lastSyncError = null,
                        ))
                    }
                    return true
                }
            }
        }
        return try {
            val exportStartedAt = System.currentTimeMillis()
            loadSettingsAwait()
            val dirtyCaptured = settingString("cloudSyncDirtyAt", "")
            val export = callData("backupExport", JSONObject())
            val json = export.str("json", "")
            if (json.isBlank()) {
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = ZaynI18n.t("Sync blocked for account safety", "অ্যাকাউন্টের নিরাপত্তার জন্য সিঙ্ক বন্ধ"))) }
                return false
            }
            val jsonBytes = json.toByteArray(Charsets.UTF_8).size
            if (jsonBytes > MAX_SNAPSHOT_BYTES) {
                // (v2.9.0 F17) Honest size: name the real size
                // and the limit instead of a bare "too large"
                // the user cannot act on. Dirty flag stands, so
                // the change is not silently forgotten.
                _uiState.update {
                    it.copy(backup = it.backup.copy(
                        lastSyncError = ZaynI18n.t(
                            "Backup too large (\$arg0 KB, limit \$arg1 KB)",
                            "ব্যাকআপ খুব বড় (\$arg0 KB, সীমা \$arg1 KB)",
                            "arg0" to (jsonBytes / 1024),
                            "arg1" to (MAX_SNAPSHOT_BYTES / 1024),
                        ),
                    ))
                }
                return false
            }
            // No-op suppression: the exported content already
            // equals the last server-confirmed snapshot (push,
            // pull or restore). No POST, no savedAt churn; the
            // dirty flag clears because the account already
            // holds this exact state. This is what stops the
            // restore push-back and unchanged debounced pushes.
            val hash = snapshotHashOfJson(json)
            if (hash.isNotBlank() && hash == lastSyncContentHash) {
                clearDirtyIfUnchanged(dirtyCaptured)
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = null)) }
                return true
            }
            val params = JSONObject()
                .put("path", "/sync").put("method", "POST")
                .put("body", json).put("auth", true)
            if (lastSyncEtag.isNotBlank()) {
                params.put("ifMatch", lastSyncEtag)
            } else if (syncKnownAbsent) {
                params.put("ifNoneMatchStar", true)
            }
            val data = callRaw("cloudHttp", params)
            val status = data.optInt("status", 0)
            if (status == 200) {
                // (v2.8.0) Remember the stored snapshot's ETag so
                // the next quiet pull is a bodiless 304 instead
                // of re-importing our own upload.
                val newEtag = data.optJSONObject("json")?.str("etag", "")
                    ?.takeIf { it.isNotBlank() } ?: data.str("etag", "")
                if (newEtag.isNotBlank()) lastSyncEtag = normalizeSyncEtag(newEtag)
                syncKnownAbsent = false
                // The server stores the snapshot verbatim, so its
                // hash is known: the next quiet pull recognises
                // our own upload and does not re-import it.
                lastSyncHash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(json.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                if (lastSyncEtag.isBlank()) {
                    lastSyncEtag = "\"" + lastSyncHash + "\""
                }
                lastSyncContentHash = hash
                val now = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                    .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                    .format(java.util.Date())
                writeSetting("cloudLastBackup", now)
                // Only clear the dirty flag this export actually
                // carried. A change made while the export/POST
                // was in flight wrote a newer dirty stamp;
                // clearing it would silently drop that change
                // until an unrelated trigger.
                loadSettingsAwait()
                val dirtyAt = settingString("cloudSyncDirtyAt", "")
                    .toLongOrNull() ?: 0L
                if (dirtyAt <= exportStartedAt) {
                    writeSetting("cloudSyncDirtyAt", "")
                } else {
                    scheduleCloudBackup(immediate = true)
                }
                _uiState.update { it.copy(backup = it.backup.copy(syncedAt = now, lastSyncError = null)) }
                true
            } else if (status == 401) {
                sessionExpired()
                false
            } else if ((status == 412 || status == 409) &&
                conflictAttempt < conflictRetryLimit
            ) {
                // (v2.9.0 F1) Another device pushed between our
                // pull and push: pull-merge its latest state
                // (tombstones and per-row latest-wins merge in
                // the engine import, untouched here), then push
                // the merged result with the fresh ETag. Bounded
                // to MAX_SYNC_CONFLICT_RETRIES pull-merge
                // retries FAST: the pull-merge + export itself
                // takes time, so the first retries add only a
                // tiny jitter to desynchronise two devices on
                // similar cadences; later retries cap at ~1 s.
                // Manual Sync must finish quickly, never sit in
                // long backoff sleeps — and never loops forever.
                // Fast path: 412 ETag equals snapshot already
                // merged locally -> re-push immediately, no
                // pull/import.
                val conflictEtag = data.optJSONObject("json")
                    ?.str("etag", "")?.takeIf { it.isNotBlank() }
                    ?: data.str("etag", "")
                if (conflictEtag.isNotBlank() &&
                    lastSyncHash.isNotBlank() &&
                    normalizeSyncEtag(conflictEtag) ==
                        "\"" + lastSyncHash + "\""
                ) {
                    lastSyncEtag = normalizeSyncEtag(conflictEtag)
                    return cloudBackupNowLocked(
                        force = force, quiet = quiet,
                        pullFirst = false,
                        conflictAttempt = conflictAttempt + 1,
                        conflictRetryLimit = conflictRetryLimit,
                    )
                }
                val backoffMs = when {
                    conflictAttempt < 5 -> 0L
                    conflictAttempt < 8 -> 200L
                    conflictAttempt < 11 -> 500L
                    else -> 1_000L
                }
                delay(backoffMs + (25L..150L).random())
                lastSyncEtag = ""
                lastSyncHash = ""
                lastSyncContentHash = ""
                syncKnownAbsent = false
                // (login-restore fix) Same blind-push guard on
                // every conflict retry: if the re-pull fails, do
                // not push without a precondition.
                if (!pullSync(fromPush = true) &&
                    lastSyncEtag.isBlank() && !syncKnownAbsent
                ) {
                    _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = ZaynI18n.t("Sync failed", "সিঙ্ক ব্যর্থ"))) }
                    false
                } else {
                    cloudBackupNowLocked(
                        force = force, quiet = quiet,
                        pullFirst = false,
                        conflictAttempt = conflictAttempt + 1,
                        conflictRetryLimit = conflictRetryLimit,
                    )
                }
            } else if (status == 412 || status == 409) {
                // Conflict retries exhausted: friendly, actionable
                // text — never the Worker's raw message. The dirty
                // flag stands, so the change retries on the next
                // schedule / cold start / manual Sync.
                if (!quiet) {
                    // Manual Sync must never end at "tap again":
                    // queue an automatic follow-up push; the
                    // dirty flag it writes also survives process
                    // death and retries on next open/resume.
                    scheduleCloudBackup()
                    _uiState.update {
                        it.copy(backup = it.backup.copy(
                            lastSyncError = ZaynI18n.t("Another device is still updating — sync will finish automatically", "অন্য ডিভাইস এখনো আপডেট হচ্ছে — সিঙ্ক নিজে থেকে শেষ হবে"),
                        ))
                    }
                } else {
                    _uiState.update {
                        it.copy(backup = it.backup.copy(
                            lastSyncError = ZaynI18n.t("Another device updated your account — please tap Sync again", "অন্য ডিভাইস আপনার অ্যাকাউন্ট আপডেট করেছে — আবার সিঙ্কে ট্যাপ করুন"),
                        ))
                    }
                }
                false
            } else {
                // (v2.11.4) Never surface the Worker's raw English
                // message in a non-English UI.
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = ZaynI18n.t("Sync failed", "সিঙ্ক ব্যর্থ"))) }
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = ZaynI18n.t("Could not reach the Zayn Play server", "Zayn Play সার্ভারে পৌঁছানো যায়নি"))) }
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
                            lastFile = data.str("fileName", ""),
                            lastPath = data.str("path", ""),
                            lastBytes = data.optLong("bytes", -1),
                        ),
                    )
                }
                toast(ZaynI18n.t("Backup saved"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(backup = it.backup.copy(busy = false, error = ZaynI18n.t("Could not write the backup file", "ব্যাকআপ ফাইল লেখা যায়নি"))) }
                toast(ZaynI18n.t("Could not write the backup file"))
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
                // (whole-app audit W8-W7) Ghost sign-in: a backup taken
                // while signed in carries cloudEmail etc. but never a
                // token, so importing it on a token-less phone makes
                // the JS side treat cloudEmail alone as signed-in
                // proof (Home instead of Login, VM disagreeing).
                // Strip the cloud* identity keys from the snapshot
                // before import when this device holds no cloud token.
                // (The cloud-restore path needs no strip: its GET /sync
                // already proved a token exists.)
                val stripped = stripCloudIdentityIfTokenless(jsonText)
                val data = callData("backupRestore", JSONObject().put("json", stripped))
                val lib = data.optInt("libraryMerged", data.optInt("library", 0))
                val prog = data.optInt("progressMerged", data.optInt("progress", 0))
                val dls = data.optInt("downloadsMerged", data.optInt("downloads", 0))
                val skipped = data.optInt("skippedUnknown", data.optInt("skipped", 0))
                val summary = "Restored: library $lib, progress $prog, downloads $dls" +
                    if (skipped > 0) ", skipped $skipped unknown" else ""
                _uiState.update { it.copy(backup = it.backup.copy(busy = false, restoreResult = summary)) }
                toast(summary)
                loadSettings()
                // (v2.1.29) Same Home refresh as the cloud restore.
                onProvidersRestored?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: EngineError) {
                val msg = if (e.code == "account_mismatch") {
                    e.message ?: "This backup belongs to a different account"
                } else "Invalid backup file"
                _uiState.update { it.copy(backup = it.backup.copy(busy = false, error = msg)) }
                toast(msg)
            } catch (e: Exception) {
                _uiState.update { it.copy(backup = it.backup.copy(busy = false, error = ZaynI18n.t("Invalid backup file", "ভুল ব্যাকআপ ফাইল"))) }
                toast(ZaynI18n.t("Invalid backup file"))
            }
        }
    }

    /** (W8-W7) The six cloud* identity keys backupImport applies like
     * any other setting — while the token is deliberately never in the
     * file. Returns the JSON with those keys removed from its
     * `settings` object when the device holds no cloud token, so a
     * restored signed-in backup cannot resurrect a signed-in display
     * without a session. Returns the input unchanged when a token
     * exists, when the JSON is unparseable (backupImport then reports
     * invalid_backup as before), or when cloudStatus cannot be read
     * and the in-memory flag still says signed in (fail closed). */
    private suspend fun stripCloudIdentityIfTokenless(jsonText: String): String {
        val signedIn = try {
            refreshSignedInAwait()
            _uiState.value.signedIn
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.value.signedIn
        }
        if (signedIn) return jsonText
        return try {
            val json = JSONObject(jsonText)
            val settings = json.optJSONObject("settings") ?: return jsonText
            var changed = false
            for (key in listOf("cloudName", "cloudEmail", "cloudMobile", "cloudSex", "cloudBirthDate", "cloudLastBackup")) {
                if (settings.has(key)) {
                    settings.remove(key)
                    changed = true
                }
            }
            if (!changed) jsonText else json.toString()
        } catch (e: Exception) {
            jsonText
        }
    }

    /** Sign-in auto-restore (zpCloudRestoreOrUpload, HTML:6169-6187 +
     * zpCloudRestore, HTML:6188-6243): GET /sync; 404 -> upload the
     * local snapshot; cloud restore strips `downloads` and strips the
     * photo when the local source is 'manual' (HTML:6208-6216). */
    private suspend fun restoreOrUpload(): Boolean =
        cloudBackupMutex.withLock { restoreOrUploadLocked() }

    private suspend fun restoreOrUploadLocked(): Boolean {
        restoreInFlight = true
        try {
            val params = JSONObject()
                .put("path", "/sync").put("method", "GET").put("body", "").put("auth", true)
            val data = callRaw("cloudHttp", params)
            val status = data.optInt("status", 0)
            if (data.optBoolean("truncated", false)) {
                // (v2.9.0 F17) A truncated snapshot body is a
                // failed restore, never a partial import.
                restoreFailedInSession = true
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = ZaynI18n.t("Restore failed", "রিস্টোর ব্যর্থ"))) }
                return false
            }
            if (status == 404) {
                lastPullUnchanged = false
                syncKnownAbsent = true
                lastSyncEtag = ""
                lastSyncHash = ""
                lastSyncContentHash = ""
                // No cloud snapshot exists, so there is nothing the
                // upload could overwrite: the restore question is
                // resolved. Clear the failed flag FIRST —
                // cloudBackupNow refuses while it stands, which would
                // deadlock the retry (a failed restore followed by a
                // 404 would never upload). If the upload itself fails,
                // the error lands in lastSyncError and Sync-now stays
                // available to retry it.
                restoreFailedInSession = false
                return cloudBackupNowLocked(force = true, quiet = true, allowDuringRestore = true)
            }
            if (status != 200) {
                if (status == 401) sessionExpired()
                restoreFailedInSession = true
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = ZaynI18n.t("Restore failed", "রিস্টোর ব্যর্থ"))) }
                return false
            }
            // (stability audit) A 200 with no parseable JSON (truncated
            // / corrupt body — ZaynCloud caps the read at 2 MB) is a
            // FAILED restore, exactly like a non-200: before, this
            // returned false without setting restoreFailedInSession,
            // so the retry never re-armed and a later quiet backup
            // could POST the local (possibly empty) snapshot over the
            // account's cloud copy.
            val json = data.optJSONObject("json") ?: run {
                restoreFailedInSession = true
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = ZaynI18n.t("Restore failed", "রিস্টোর ব্যর্থ"))) }
                return false
            }
            val snapshot = json.optJSONObject("snapshot") ?: json
            // (v2.9.0 F1) Remember this snapshot's identity so
            // the push-back below carries its If-Match ETag.
            syncKnownAbsent = false
            lastSyncHash = java.security.MessageDigest.getInstance("SHA-256")
                .digest(data.str("text", "").toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            // Derive ETag from hash: header may be stripped.
            lastSyncEtag = "\"" + lastSyncHash + "\"" 
            val stripped = JSONObject(snapshot.toString())
            stripped.remove("downloads")
            // (whole-app audit W8-W4) The manual-photo guard reads
            // profilePhotoSource — await a FRESH settings snapshot
            // first: applyUser writes the signup photo + source='manual'
            // and calls loadSettings() without awaiting it, so the
            // in-memory snapshot here can still be the pre-signup one
            // ("") and the cloud photo would overwrite the just-picked
            // signup photo.
            loadSettingsAwait()
            val settings = stripped.optJSONObject("settings")
            // (v2.1.31) Guard only a REAL local manual photo: a
            // photo-less restore used to leave source='manual' with
            // photo='' behind, and this guard then stripped the
            // account photo from every later restore too — the
            // initial could never heal.
            if (settings != null && settingString("profilePhotoSource", "") == "manual" &&
                settingString("profilePhoto", "").isNotBlank()
            ) {
                settings.remove("profilePhoto")
                settings.remove("profilePhotoSource")
                stripped.put("settings", settings)
            }
            if (stripped.length() == 0) {
                // Empty snapshot: nothing to restore, the restore is
                // resolved — do not leave the session blocked (W8-W5).
                clearRestoreFailed()
                return true
            }
            val imported = callData("backupImport", JSONObject().put("json", stripped.toString()).put("source", "cloud"))
            // (v2.1.39 sync audit) A repo that could not be stored
            // makes this a FAILED restore: uploads stay blocked
            // (the push-back below must never overwrite the
            // account snapshot with a repo-less local state) and
            // the retry re-runs the whole restore.
            if (imported.optInt("reposFailed", 0) > 0) {
                restoreFailedInSession = true
                _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = ZaynI18n.t("Restore failed", "রিস্টোর ব্যর্থ"))) }
                return false
            }
            clearRestoreFailed()
            // The server snapshot is now known exactly: an
            // unchanged push-back is suppressed in cloudBackupNow
            // instead of POSTing the state just restored.
            lastSyncContentHash = snapshotHash(snapshot)
            data.str("etag", "").let {
                if (it.isNotBlank()) lastSyncEtag = normalizeSyncEtag(it)
            }
            loadSettings()
            // Restored providers must appear on Home by
            // themselves — Home painted before this background
            // restore landed.
            onProvidersRestored?.invoke()
            // Push the merged state back (debounced) ONLY when
            // the merge actually healed/changed something: a
            // restore that healed rows/names on this device must
            // reach the account, or the next reinstall restores
            // the same stale snapshot again. An unchanged merge
            // hash-matches the server snapshot: no dirty flag,
            // no debounce, no POST.
            val mergedHash = try {
                val export = callData("backupExport", JSONObject())
                snapshotHashOfJson(export.str("json", ""))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ""
            }
            if (mergedHash.isBlank() || mergedHash != lastSyncContentHash) {
                scheduleCloudBackup()
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            restoreFailedInSession = true
            _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = ZaynI18n.t("Could not reach the Zayn Play server", "Zayn Play সার্ভারে পৌঁছানো যায়নি"))) }
            return false
        } finally {
            restoreInFlight = false
        }
    }

    // ---- (v2.8.0) quiet sync pull ----

    private val pullInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var lastSyncEtag: String = ""
    @Volatile private var lastSyncHash: String = ""
    /** Content hash (savedAt/downloads excluded) of the last
     * server-confirmed snapshot. Separate from [lastSyncHash],
     * which is the RAW snapshot hash the Worker ETag derives
     * from — mixing the two would mint wrong ETags. */
    @Volatile private var lastSyncContentHash: String = ""
    /** (v2.9.0 F1) True when the server proved no snapshot
     * exists (404): the first push asserts If-None-Match: *. */
    @Volatile private var syncKnownAbsent: Boolean = false
    /** Last pull proved server snapshot unchanged (304/hash). */
    @Volatile private var lastPullUnchanged: Boolean = false
    /** Account the ETag/hash above belong to; a switch resets. */
    @Volatile private var syncIdentityEmail: String = ""

    /** Canonical strong-ETag form: the Worker sends
     * `"<sha256>"`; a weak prefix or missing quotes from any
     * intermediary must not turn every If-Match into a
     * deterministic 412. */
    private fun normalizeSyncEtag(raw: String): String {
        val core = raw.trim().removePrefix("W/").trim().trim('"')
        return if (core.isBlank()) "" else "\"$core\""
    }

    private fun resetSyncIdentity(email: String) {
        if (!email.equals(syncIdentityEmail, ignoreCase = true)) {
            syncIdentityEmail = email
            lastSyncEtag = ""
            lastSyncHash = ""
            lastSyncContentHash = ""
            syncKnownAbsent = false
        }
    }

    /** Quiet account-sync pull: GET /sync (conditional on the
     * last ETag, so an unchanged snapshot is a bodiless 304),
     * merge-import a changed snapshot exactly like the sign-in
     * restore, repaint silently via [onSyncStateChanged].
     * Single-flight; never toasts; a 401 is left to the ban
     * watcher / sign-in restore (no session-expired side
     * effects here); offline simply keeps local state and the
     * next watcher tick retries. Driven by MainActivity's 15 s
     * watcher on its "active" outcome, on cold open, and
     * before every debounced upload. */
    /** Returns true only when the account state was PROVEN
     * (304 / 404 / unchanged / imported): cloudBackupNow's
     * blind-push guard keys on this. */
    suspend fun pullSync(fromPush: Boolean = false): Boolean {
        // (v2.9.9) Pull and push are ONE sync operation: a
        // quiet pull importing (and scheduling a push) while a
        // manual Sync is between its own pull and POST changed
        // local state under the export and fed the conflict
        // loop. fromPush callers already hold the mutex.
        return if (fromPush) {
            pullSyncLocked(fromPush = true)
        } else {
            cloudBackupMutex.withLock { pullSyncLocked(fromPush = false) }
        }
    }

    private suspend fun pullSyncLocked(fromPush: Boolean = false): Boolean {
        if (restoreInFlight) return false
        // Single-flight, but a push-path caller must not read
        // contention as failure and abort (or worse, push
        // blind): wait for the in-flight pull, then run our
        // own (its ETag makes ours a cheap 304).
        var waitedMs = 0L
        while (!pullInFlight.compareAndSet(false, true)) {
            if (waitedMs >= 30_000L) return false
            delay(500L)
            waitedMs += 500L
        }
        try {
            refreshSignedInAwait()
            if (!_uiState.value.signedIn) return false
            resetSyncIdentity(_uiState.value.signedInEmail)
            // (v2.9.0 F1/F2) A waiting local change no longer
            // blocks the pull: per-setting stamps, provider
            // decision times and row updatedAt guards keep the
            // newer local state through the merge, and the push
            // that follows carries the pulled ETag. The old
            // dirty-flag early return made pull-before-push a
            // no-op and let stale devices overwrite the account.
            loadSettingsAwait()
            val dirtyAt = settingString("cloudSyncDirtyAt", "").toLongOrNull() ?: 0L
            val params = JSONObject()
                .put("path", "/sync").put("method", "GET")
                .put("body", "").put("auth", true)
            if (lastSyncEtag.isNotBlank()) params.put("etag", lastSyncEtag)
            val data = callRaw("cloudHttp", params)
            val status = data.optInt("status", 0)
            if (status == 304) {
                lastPullUnchanged = true
                // (v2.9.7) Unchanged snapshot + waiting local
                // change: the push must still happen (an offline
                // repo delete sat dirty forever behind 304s).
                if (dirtyAt > 0L && !fromPush) scheduleCloudBackup()
                clearStaleSyncError()
                return true
            }
            if (status == 404) {
                syncKnownAbsent = true
                lastSyncEtag = ""
                lastSyncHash = ""
                lastSyncContentHash = ""
                if (dirtyAt > 0L && !fromPush) scheduleCloudBackup()
                clearStaleSyncError()
                return true
            }
            if (status != 200) return false
            if (data.optBoolean("truncated", false)) return false
            val text = data.str("text", "")
            val hash = java.security.MessageDigest.getInstance("SHA-256")
                .digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val etag = data.str("etag", "")
            val json = data.optJSONObject("json") ?: return false
            val snapshot = json.optJSONObject("snapshot") ?: json
            // Content hash (savedAt/downloads excluded): our own
            // upload and an unchanged snapshot are recognised and
            // never re-imported, even when savedAt churned. The
            // raw hash above stays the ETag identity.
            val contentHash = snapshotHash(snapshot)
            if (contentHash == lastSyncContentHash || hash == lastSyncHash) {
                lastSyncHash = hash
                lastSyncContentHash = contentHash
                // Derive ETag from the RAW hash: header may be
                // stripped; the content hash is never an ETag.
                lastSyncEtag = normalizeSyncEtag(etag)
                    .ifBlank { "\"" + hash + "\"" }
                lastPullUnchanged = true
                if (dirtyAt > 0L && !fromPush) scheduleCloudBackup()
                clearStaleSyncError()
                return true
            }
            val stripped = JSONObject(snapshot.toString())
            stripped.remove("downloads")
            loadSettingsAwait()
            val settings = stripped.optJSONObject("settings")
            if (settings != null && settingString("profilePhotoSource", "") == "manual" &&
                settingString("profilePhoto", "").isNotBlank()
            ) {
                settings.remove("profilePhoto")
                settings.remove("profilePhotoSource")
                stripped.put("settings", settings)
            }
            if (stripped.length() == 0) {
                // Proven-empty account snapshot: remember its
                // identity so a following push is preconditioned.
                lastSyncHash = hash
                lastSyncContentHash = contentHash
                lastSyncEtag = normalizeSyncEtag(etag)
                    .ifBlank { "\"" + hash + "\"" }
                lastPullUnchanged = false
                syncKnownAbsent = false
                clearStaleSyncError()
                return true
            }
            val imported = callData(
                "backupImport",
                JSONObject().put("json", stripped.toString()).put("source", "cloud"),
            )
            if (imported.optInt("reposFailed", 0) > 0) return false
            lastSyncHash = hash
            lastSyncContentHash = contentHash
            lastSyncEtag = normalizeSyncEtag(etag)
                .ifBlank { "\"" + hash + "\"" }
            lastPullUnchanged = false
            syncKnownAbsent = false
            clearRestoreFailed()
            loadSettings()
            onProvidersRestored?.invoke()
            onSyncStateChanged?.invoke()
            // The import healed provider rows locally (local state
            // now differs from the snapshot just pulled): that
            // healed state must reach the account, or every later
            // pull/restore re-heals the same stale snapshot.
            val healedProviders = imported.optInt("healedProviders", 0)
            if (healedProviders > 0 && fromPush) {
                // The push that called this pull exports and pushes
                // the healed state itself right after — scheduling
                // here would cancel that in-flight push job and
                // could loop pull -> heal -> push -> pull. Only
                // mark dirty, so if that push fails the healed
                // state still retries instead of being forgotten;
                // a successful push clears the flag as usual.
                writeSetting(
                    "cloudSyncDirtyAt",
                    System.currentTimeMillis().toString(),
                )
            }
            // A local change was waiting behind this pull, or the
            // import healed providers: push the merged/healed
            // state (debounced, pull-first inside). No loop: the
            // healed push pulls first and sees this snapshot's
            // ETag/hash (304 / unchanged, no re-import, no new
            // healing), then pushes; the next pull is a 304.
            if ((dirtyAt > 0L || healedProviders > 0) && !fromPush) {
                scheduleCloudBackup()
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Quiet by design: local state stands, next tick retries.
            return false
        } finally {
            pullInFlight.set(false)
        }
    }

    /** A proven sync success (push 200, or a pull that proved the
     * account state: 304 / 404 / unchanged / empty / imported)
     * clears any stale error an earlier failure left behind, so
     * Settings never keeps showing "Last sync error" after sync
     * has recovered. Text only — the restore-failed upload block
     * keeps its own clearing rule in [clearRestoreFailed]. */
    private fun clearStaleSyncError() {
        if (_uiState.value.backup.lastSyncError != null) {
            _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = null)) }
        }
    }

    /** (W8-W5) A successful restore/upload clears the failed flag AND
     * the recorded error, so Sync-now and the sign-out upload work
     * again in the same session instead of only after a relaunch. */
    private fun clearRestoreFailed() {
        restoreFailedInSession = false
        _uiState.update { it.copy(backup = it.backup.copy(lastSyncError = null)) }
    }

    /** Retry sync (zpCloudRetrySync, HTML:6333-6365): +20 s / +50 s delays.
     * (whole-app audit W8-W5) This had zero callers — a failed
     * post-sign-in restore blocked every upload for the session. It is
     * now scheduled from the post-login sync job when restoreOrUpload()
     * fails. Single-flight: a new schedule cancels a pending one. */
    fun retrySync() {
        syncRetryJob?.cancel()
        syncRetryJob = viewModelScope.launch(Dispatchers.IO) {
            delay(20_000L)
            if (restoreOrUpload()) toast(ZaynI18n.t("Cloud sync recovered ✓"))
            delay(50_000L)
            if (restoreFailedInSession) {
                if (restoreOrUpload()) toast(ZaynI18n.t("Cloud sync recovered ✓"))
            }
        }
    }

    // ---- downloads ----

    fun loadDownloads() {
        downloadsLoadJob?.cancel()
        downloadsLoadJob = viewModelScope.launch(Dispatchers.IO) {
            // (v2.1.28 Fix 3) Known downloads paint instantly; the
            // list itself paints as soon as it lands — storage info
            // and the orphan file-walk (up to 10k entries) used to
            // gate first paint sequentially behind it.
            _uiState.update {
                it.copy(
                    downloads = it.downloads.copy(
                        loading = it.downloads.items.isEmpty(),
                        error = null,
                    ),
                )
            }
            try {
                val data = callData("downloads", JSONObject())
                val items = parseDownloads(data.optJSONArray("items") ?: JSONArray())
                val active = items.count { it.status == "downloading" || it.status == "queued" }
                _uiState.update {
                    it.copy(downloads = it.downloads.copy(items = items, loading = false, activeCount = active))
                }
                // (v2.1.38 perf) Storage figures and the orphan
                // sweep are independent disk walks (each also
                // re-reads the downloads rows); they ran one after
                // the other behind the painted list. Run both at
                // once — each keeps its own honest failure fallback.
                val (storage, orphans) = coroutineScope {
                    val storageDeferred = async {
                        try {
                            callData("storageInfo", JSONObject())
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            JSONObject()
                        }
                    }
                    val orphansDeferred = async {
                        try {
                            val sweep = callData("orphanSweep", JSONObject())
                            val arr = sweep.optJSONArray("orphanFiles") ?: JSONArray()
                            (0 until arr.length()).map { arr.str(it, "") }.filter { it.isNotBlank() }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            emptyList()
                        }
                    }
                    storageDeferred.await() to orphansDeferred.await()
                }
                _uiState.update {
                    it.copy(
                        downloads = it.downloads.copy(
                            totalBytes = storage.optLong("totalBytes", -1),
                            freeBytes = storage.optLong("freeBytes", -1),
                            usedBytes = storage.optLong("usedBytes", -1),
                            path = storage.str("path", ""),
                            orphans = orphans,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(downloads = it.downloads.copy(loading = false, error = ZaynI18n.t("Could not load downloads", "ডাউনলোড লোড করা যায়নি"))) }
            }
        }
    }

    /** Live progress (audit U-19: no engine event channel was verified
     * — so no event subscription is invented; the Downloads screen
     * re-reads the `downloads` arm on a 2 s poll while visible, with a
     * single-flight job that is cancelled on leave). */
    fun startDownloadsPolling() {
        // (v2.1.29 item 9) Polling has its OWN job — it must never
        // cancel the storage/orphan load.
        downloadsPollJob?.cancel()
        val pollGen = ++downloadsPollGen
        downloadsPollJob = viewModelScope.launch(Dispatchers.IO) {
            var failures = 0
            while (true) {
                try {
                    val data = callData("downloads", JSONObject())
                    val items = parseDownloads(data.optJSONArray("items") ?: JSONArray())
                    val active = items.count { it.status == "downloading" || it.status == "queued" }
                    // (v2.9.0 F18) A superseded poll (leave/re-enter,
                    // control action) must not repaint over the
                    // newer load's rows.
                    if (pollGen != downloadsPollGen) return@launch
                    _uiState.update { it.copy(downloads = it.downloads.copy(items = items, activeCount = active)) }
                    failures = 0
                    if (active == 0) return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // (v2.9.0 F18) One failed read used to kill
                    // polling forever — progress froze until the
                    // screen was re-entered. Retry a few times
                    // with backoff, then stop honestly.
                    failures++
                    if (failures >= 5) return@launch
                    delay(1_000L * failures)
                    continue
                }
                // (v2.1.43) 500 ms while downloading so the % / MB /
                // bar move live instead of jumping every 2 s. The
                // read is a local store read; polling stops by
                // itself when nothing is active.
                delay(500L)
            }
        }
    }

    fun stopDownloadsPolling() {
        downloadsPollGen++
        downloadsPollJob?.cancel()
    }

    private fun restartPollingIfOnDownloads() {
        if (_uiState.value.backStack.lastOrNull() is AccountDestination.Downloads) {
            startDownloadsPolling()
        }
    }

    private fun parseDownloads(arr: JSONArray): List<DownloadRow> {
        val out = mutableListOf<DownloadRow>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                DownloadRow(
                    id = o.str("id", ""),
                    title = o.str("title", ""),
                    type = o.str("type", "movie"),
                    providerName = o.str("providerName", ""),
                    status = o.str("status", ""),
                    progressPct = o.optInt("progressPct", o.optInt("pct", 0)),
                    downloadedBytes = o.optLong("downloadedBytes", 0L),
                    totalBytes = o.optLong("totalBytes", -1L),
                    sizeMB = o.optDouble("sizeMB", 0.0),
                    path = o.str("path", ""),
                    error = o.str("error", ""),
                    fileMissing = o.optBoolean("fileMissing", false),
                    mediaId = o.str("mediaId", ""),
                    url = o.str("url", ""),
                    poster = o.str("poster", ""),
                    groupTitle = o.str("groupTitle", ""),
                    season = if (o.has("season") && !o.isNull("season")) o.optInt("season") else null,
                    episode = if (o.has("episode") && !o.isNull("episode")) o.optInt("episode") else null,
                    episodeName = o.str("episodeName", ""),
                    source = o.str("source", ""),
                    quality = o.optInt("quality", 0),
                    queueSeq = o.optLong("queueSeq", 0L),
                    totalEstimated = o.optBoolean("totalEstimated", false),
                    providerIconUrl = o.str("providerIconUrl", ""),
                    providerPluginName = o.str("providerPluginName", ""),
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
                restartPollingIfOnDownloads()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(ZaynI18n.t("Could not update download"))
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
                toast(ZaynI18n.t("Download started", "ডাউনলোড শুরু হয়েছে"))
                loadDownloads()
                restartPollingIfOnDownloads()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(ZaynI18n.t("Could not start download"))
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
                toast(ZaynI18n.t("Orphan files deleted"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(ZaynI18n.t("Could not delete orphan files"))
            }
        }
    }

    /** (v2.1.29 item 9) Delete every completed download (two-tap
     * confirm lives in the UI; this loops the existing delete arm). */
    fun deleteCompletedDownloads() {
        val done = _uiState.value.downloads.items.filter { it.status == "done" }
        if (done.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var deleted = 0
            for (row in done) {
                try {
                    callData("downloadControl", JSONObject().put("id", row.id).put("action", "delete"))
                    deleted++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                }
            }
            loadDownloads()
            restartPollingIfOnDownloads()
            toast(
                ZaynI18n.t("Deleted \$deleted download(s)", "\$deletedটি ডাউনলোড মুছে ফেলা হয়েছে", "deleted" to (deleted)),
            )
        }
    }

    /** (v2.1.29 item 11) Clear watch history via the engine arm. */
    fun clearWatchHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("progressClearAll", JSONObject())
                val cleared = data.optInt("cleared", 0)
                toast(
                    ZaynI18n.t("Watch history cleared (\$cleared)", "দেখার ইতিহাস মুছে ফেলা হয়েছে (\$clearedটি)", "cleared" to (cleared)),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(ZaynI18n.t("Could not clear watch history", "ইতিহাস মোছা যায়নি"))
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
            _uiState.update { it.copy(update = it.update.copy(checking = true, error = null, statusText = null, retryAtMs = 0L)) }
            try {
                val data = callData("appUpdateCheck", JSONObject().put("manual", manual))
                val error = data.str("error", "")
                if (error.isNotBlank()) {
                    val retryAt = data.optLong("retryAt", 0L)
                    _uiState.update { it.copy(update = it.update.copy(checking = false, retryAtMs = retryAt, error = AccountStrings.updateCheckError(error, _uiState.value.isBengali, retryAt))) }
                    return@launch
                }
                val available = data.optBoolean("updateAvailable", false)
                val record = UpdateRecord(
                    version = data.str("version", data.str("latestVersion", "")),
                    versionCode = data.optLong("versionCode", data.optLong("latestVersionCode", 0)),
                    latestVersion = data.str("latestVersion", ""),
                    latestVersionCode = data.optLong("latestVersionCode", 0),
                    url = data.str("url", ""),
                    size = data.optLong("size", -1),
                    sha256 = data.str("sha256", ""),
                    apkSha256 = data.str("apkSha256", ""),
                    isZip = data.optBoolean("isZip", false),
                    assetName = data.str("assetName", ""),
                    changelog = data.str("changelog", ""),
                    updateAvailable = available,
                )
                // Banner gate (isStoredAppUpdateNewer, HTML:11324-11329):
                // stored.versionCode > installedVersionCode — never mere
                // record existence.
                // (whole-app audit W9-U-C) When the installed versionCode
                // is UNKNOWN (0 — engineStatus failed or has not landed),
                // NEVER claim "up to date": fail OPEN like the JS banner
                // (HTML:10305-10308 shows the banner when installed is
                // unknown). A record is shown as an update; with no
                // record at all the check errors instead of lying.
                val installed = _uiState.value.update.installedVersionCode
                if (installed == 0L && !available) {
                    _uiState.update {
                        it.copy(
                            update = it.update.copy(
                                checking = false,
                                error = AccountStrings.updateCheckError("unknown_installed_version", _uiState.value.isBengali),
                            ),
                        )
                    }
                    return@launch
                }
                val newer = if (installed == 0L) available else record.versionCode > installed
                _uiState.update {
                    it.copy(
                        update = it.update.copy(
                            // (v2.1.28 Fix 3) A downloaded APK for an
                            // OLDER record must not offer "Install now"
                            // against a newer release (it verified as
                            // stale_apk and silently re-downloaded).
                            downloaded = it.update.downloaded &&
                                it.update.record?.versionCode == record.versionCode,
                            checking = false,
                            record = if (available && newer) record else record.copy(updateAvailable = false),
                            statusText = if (available && newer) {
                                ZaynI18n.t("New version available — v\$arg0", "নতুন ভার্সন এসেছে — v\$arg0", "arg0" to (record.version))
                            } else {
                                ZaynI18n.t("Your app is up to date ✓ (latest v\$arg0)", "আপনার অ্যাপ হালনাগাদ আছে ✓ (সর্বশেষ v\$arg0)", "arg0" to (record.latestVersion))
                            },
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(update = it.update.copy(checking = false, error = AccountStrings.updateCheckError("network_error", _uiState.value.isBengali))) }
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
            toast(ZaynI18n.t("Check for updates first — Settings → Update", "আগে আপডেট দেখুন — Settings → আপডেট"))
            return
        }
        if (_uiState.value.update.downloading) return
        updateJob?.cancel()
        updateJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(update = it.update.copy(downloading = true, error = null, downloadPct = 0, downloadedBytes = 0, downloadTotalBytes = record.size)) }
            // (v2.1.33) Owner order: Install downloads in-app with real
            // progress, then the Android install screen opens by itself
            // (autoInstall=true) — no second Install tap.
            val progressJob = launch {
                while (true) {
                    delay(500)
                    try {
                        val p = callData("appUpdateProgress", JSONObject())
                        _uiState.update { it.copy(update = it.update.copy(
                            downloadPct = p.optInt("pct", -1),
                            downloadedBytes = p.optLong("downloadedBytes", 0),
                            downloadTotalBytes = p.optLong("totalBytes", -1),
                        )) }
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { }
                }
            }
            try {
                val params = JSONObject()
                    .put("url", record.url).put("autoInstall", true)
                    .put("size", record.size).put("sha256", record.sha256)
                    .put("apkSha256", record.apkSha256).put("versionCode", record.versionCode)
                val data = callData("appUpdateDownload", params)
                if (data.optBoolean("started", false)) {
                    _uiState.update { it.copy(update = it.update.copy(downloading = false, downloaded = true, downloadPct = 100, statusText = ZaynI18n.t("Installing…", "ইনস্টল হচ্ছে…"))) }
                } else if (data.optBoolean("downloaded", false)) {
                    // Verified APK on disk but installer launch failed:
                    // keep the honest Install now path.
                    _uiState.update { it.copy(update = it.update.copy(downloading = false, downloaded = true, error = ZaynI18n.t("Downloaded — install did not start, tap Install now", "ডাউনলোড হয়েছে — ইনস্টল শুরু হয়নি, এখন ইনস্টল করুন চাপুন"))) }
                } else {
                    val err = data.str("error", "download_failed")
                    val msg = when {
                        err == "missing_apk_hash" || err == "missing_zip_hash" -> ZaynI18n.t("Update verification info is missing — not installing for safety, please try again later", "আপডেট যাচাইয়ের তথ্য নেই — নিরাপত্তার জন্য ইনস্টল করা হচ্ছে না, পরে আবার চেষ্টা করুন")
                        err == "download_empty" -> ZaynI18n.t("Download incomplete — please try again", "ডাউনলোড অসম্পূর্ণ হয়েছে — আবার চেষ্টা করুন")
                        err == "install_permission" -> ZaynI18n.t("Allow install permission — Settings opened; allow it and try again", "ইনস্টল করার অনুমতি দিন — সেটিংস খুলেছে, অনুমতি দিয়ে আবার চেষ্টা করুন")
                        err.startsWith("verification_failed:") -> ZaynI18n.t("Update verification failed (\$err) — file deleted, please try again", "আপডেট যাচাই হয়নি (\$err) — ফাইলটি মুছে ফেলা হয়েছে, আবার চেষ্টা করুন", "err" to (err))
                        else -> ZaynI18n.t("Download failed — please try again", "ডাউনলোড হয়নি — আবার চেষ্টা করুন")
                    }
                    _uiState.update { it.copy(update = it.update.copy(downloading = false, error = msg)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(update = it.update.copy(downloading = false, error = ZaynI18n.t("Download failed — please try again", "ডাউনলোড হয়নি — আবার চেষ্টা করুন"))) }
            } finally {
                progressJob.cancel()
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
                    _uiState.update { it.copy(update = it.update.copy(installing = false, statusText = ZaynI18n.t("Installing…", "ইনস্টল হচ্ছে…"))) }
                } else {
                    val err = data.str("error", "")
                    when {
                        err == "no_apk" || err == "stale_apk" -> {
                            _uiState.update { it.copy(update = it.update.copy(installing = false)) }
                            downloadUpdate()
                        }
                        err.startsWith("verification_failed:") -> {
                            _uiState.update { it.copy(update = it.update.copy(installing = false, error = ZaynI18n.t("Downloaded file failed verification (\$err) — downloading again", "ডাউনলোড করা ফাইলটি যাচাই হয়নি (\$err) — আবার ডাউনলোড হচ্ছে", "err" to (err)))) }
                            downloadUpdate()
                        }
                        err == "install_permission" -> {
                            _uiState.update { it.copy(update = it.update.copy(installing = false, error = ZaynI18n.t("Allow install permission — Settings opened; allow it and try again", "ইনস্টল করার অনুমতি দিন — সেটিংস খুলেছে, অনুমতি দিয়ে আবার চেষ্টা করুন"))) }
                        }
                        else -> {
                            _uiState.update { it.copy(update = it.update.copy(installing = false, error = ZaynI18n.t("Install did not start — please try again", "ইনস্টল শুরু হয়নি — আবার চেষ্টা করুন"))) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(update = it.update.copy(installing = false, error = ZaynI18n.t("Install did not start — please try again", "ইনস্টল শুরু হয়নি — আবার চেষ্টা করুন"))) }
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
                toast(ZaynI18n.t("Cache cleared"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(ZaynI18n.t("Could not clear cache"))
            }
        }
    }

    /** (v2.1.28 Fix 3) Settings reset: the engine `settingsReset`
     * arm existed with no control anywhere — a bad setting (layout,
     * DNS, buffer) had no in-app recovery. Two-tap confirm lives in
     * the General page row; this runs the real reset + reload. */
    fun resetSettings() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("settingsReset", JSONObject())
                loadSettingsAwait()
                // Reset defaults sync to the account like any
                // other Settings change (dirty was marked in the
                // store; this schedules the coalesced push). The
                // reset used to never sync, so the next pull
                // resurrected the pre-reset values.
                scheduleCloudBackup()
                toast(ZaynI18n.t("Settings reset to defaults"))
                // (v2.1.29) Engine re-applied DNS/backup side effects;
                // layout returns to "auto", so recreate like a layout
                // pick does (reload flag from settingsReset).
                if (data.optBoolean("reload", false)) onNavigate(AccountNav.ReloadApp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(ZaynI18n.t("Could not reset settings"))
            }
        }
    }

    fun loadLogcat(lines: Int = 200) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = callData("logcat", JSONObject().put("lines", lines))
                // (v2.1.28 Fix 3) The crash handler writes
                // latest-crash.txt and the engine has a crashReport
                // arm, but NO screen ever read it — a force-stop left
                // no in-app evidence. Show it at the top of the Log
                // page (callRaw: the no-report reply carries
                // ok:false, which callData would throw on).
                val crash = try {
                    val reply = callRaw("crashReport", JSONObject())
                    if (reply.optBoolean("ok", false)) reply.str("text", "") else ""
                } catch (e: Exception) {
                    ""
                }
                val log = data.str("log", "")
                _uiState.update {
                    it.copy(
                        logcatText = if (crash.isNotBlank()) {
                            "=== Last crash report ===\n$crash\n\n=== App log ===\n$log"
                        } else {
                            log
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
    }
}
