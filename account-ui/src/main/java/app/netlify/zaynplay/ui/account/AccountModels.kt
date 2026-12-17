package app.netlify.zaynplay.ui.account

import org.json.JSONArray
import org.json.JSONObject
import app.netlify.zaynplay.ui.home.str

/**
 * (Phase 3 native Account & Settings) Models + navigation types.
 *
 * Mirrors the Phase-2 Browse shape (BrowseModels.kt): one ViewModel, a
 * hand-rolled back stack (max 50, one step per Back press, clean pop —
 * the deliberate Q11-style deviation from the old forward-push
 * quirk), no navigation-compose, no Room, no new store.
 *
 * Coordinator decisions (binding, recorded here and in the Phase-3
 * report §4):
 *  D1 (Phase 6) superseded — Providers is native; Settings shows a
 *      row that opens the native Providers screens
 *      (AccountNav.Go("providers-webview")).
 *  D3 WebView-local state (audit R-5: zp_app_update, throttles,
 *      lastSyncError, ZP_BACK, v31 stack) has NO duplicate native
 *      store. The single source of truth is the existing native
 *      store/bridge; JS-only transient state is initialised from
 *      bridge reads at screen entry. State with no bridge read has no
 *      native twin: the updater record is held in-memory from the
 *      last appUpdateCheck in this session only, and lastSyncError is
 *      in-memory only (empty after a restart — audit R-2).
 *  D4 Updater legacy-fallback defect (ZaynUpdater.kt:405-420, M-0 /
 *      U-M0-D4: arm64 offered to every device) is NOT fixed here;
 *      behaviour is preserved exactly.
 *  D5 File restore keeps its as-is behaviour (no manual-photo guard
 *      added — audit U-17 asymmetry preserved and recorded).
 *
 * Every seam cites a real existing bridge arm (audit §14). No seam
 * here invents an API: Login/OTP/Profile/Settings/Backup/Restore/
 * Downloads/Updater all go through HomeEngine.call(method, params,
 * requestId) — cloudHttp, cloudStatus, cloudSignOut, settingsGet,
 * settingsSet, backupExport, backupSave, backupImport, backupRestore,
 * appUpdateCheck, appUpdateDownload, appUpdateInstall, downloads,
 * storageInfo, downloadStart, downloadControl, downloadOpen,
 * orphanSweep, orphanDelete, cacheClear, cacheSize, logcat,
 * engineStatus. The token never crosses into Compose:
 * ZaynCloud.captureToken() stores it in the encrypted store and
 * strips it from the verify reply (audit §3.5). The OTP code lives
 * only in the OTP text-field state — never in a settings key, never
 * in a log line, never in a stored value (audit §14.2).
 */

/** Navigation out of Compose Account into the other native screens / system. */
sealed class AccountNav {
    /** Go routes only: "home" | "settings" | "downloads" | "providers-webview" | "player". */
    data class Go(val route: String) : AccountNav()
    /** Open a downloaded file in the native player via downloadOpen + the native player starter. */
    data class PlayDownload(val downloadId: String) : AccountNav()
    /** Settings General battery row -> MainActivity opens the system battery settings. */
    object OpenBatterySettings : AccountNav()
    /** Settings layout/theme pick -> MainActivity restarts the activity (reloadApp). */
    object ReloadApp : AccountNav()
    /** Restore screen: ask MainActivity to open the system file picker. */
    object PickRestoreFile : AccountNav()
    /** Profile photo: ask MainActivity to open the system image picker. */
    object PickProfilePhoto : AccountNav()
    /** (Phase 5A) Boot-login Back at the Login root (UI Back button):
     * MainActivity double-backs to exit — never Home, never a
     * deleted screen. */
    object ExitApp : AccountNav()
}

/** An Account destination. Encodable to JSON for process-death restore. */
sealed class AccountDestination {
    object Login : AccountDestination()
    data class Otp(val email: String, val purpose: String, val isSignup: Boolean = false) : AccountDestination()
    object Profile : AccountDestination()
    object SettingsHub : AccountDestination()
    data class SettingsPage(val page: String) : AccountDestination()
    object Backup : AccountDestination()
    object Restore : AccountDestination()
    object Downloads : AccountDestination()
    object Updater : AccountDestination()
    // (v2.1.36 sub-profiles) Who's watching (boot/switch picker),
    // Settings > Profiles management, add/edit one profile
    // (id "" = new), and the PIN pad (action: "switch" | "edit" |
    // "delete" — what a correct PIN then does).
    object WhoIsWatching : AccountDestination()
    object Profiles : AccountDestination()
    object ManageProfiles : AccountDestination()
    data class ProfileEdit(val id: String) : AccountDestination()
    data class ProfilePin(val id: String, val action: String) : AccountDestination()

    fun encode(): JSONObject = when (this) {
        is Login -> JSONObject().put("t", "login")
        is Otp -> JSONObject().put("t", "otp").put("email", email)
            .put("purpose", purpose).put("isSignup", isSignup)
        is Profile -> JSONObject().put("t", "profile")
        is SettingsHub -> JSONObject().put("t", "settings")
        is SettingsPage -> JSONObject().put("t", "settingsPage").put("page", page)
        is Backup -> JSONObject().put("t", "backup")
        is Restore -> JSONObject().put("t", "restore")
        is Downloads -> JSONObject().put("t", "downloads")
        is Updater -> JSONObject().put("t", "updater")
        is WhoIsWatching -> JSONObject().put("t", "who")
        is Profiles -> JSONObject().put("t", "profiles")
        is ManageProfiles -> JSONObject().put("t", "manageProfiles")
        is ProfileEdit -> JSONObject().put("t", "profileEdit").put("id", id)
        is ProfilePin -> JSONObject().put("t", "profilePin").put("id", id)
            .put("action", action)
    }

    /** Route this destination restores from (MainActivity navigation). */
    fun webRoute(): String = when (this) {
        is Login -> "login"
        is Otp -> "login"
        is Profile -> "settings"
        is SettingsHub -> "settings"
        is SettingsPage -> "settings"
        is Backup -> "settings"
        is Restore -> "settings"
        is Downloads -> "downloads"
        is Updater -> "settings"
        is WhoIsWatching -> "settings"
        is Profiles -> "settings"
        is ManageProfiles -> "settings"
        is ProfileEdit -> "settings"
        is ProfilePin -> "settings"
    }

    companion object {
        fun decode(o: JSONObject): AccountDestination? = when (o.str("t", "")) {
            "login" -> Login
            "otp" -> Otp(o.str("email", ""), o.str("purpose", "login"), o.optBoolean("isSignup", false))
            "profile" -> Profile
            "settings" -> SettingsHub
            "settingsPage" -> SettingsPage(o.str("page", "g-play"))
            "backup" -> Backup
            "restore" -> Restore
            "downloads" -> Downloads
            "updater" -> Updater
            "who" -> WhoIsWatching
            "profiles" -> Profiles
            "manageProfiles" -> ManageProfiles
            "profileEdit" -> ProfileEdit(o.str("id", ""))
            "profilePin" -> ProfilePin(o.str("id", ""), o.str("action", "switch"))
            else -> null
        }

        fun encodeStack(stack: kotlin.collections.List<AccountDestination>): String {
            val arr = JSONArray()
            stack.forEach { arr.put(it.encode()) }
            return arr.toString()
        }

        fun decodeStack(s: String): kotlin.collections.List<AccountDestination> {
            return try {
                val arr = JSONArray(s)
                val out = mutableListOf<AccountDestination>()
                for (i in 0 until arr.length()) {
                    decode(arr.optJSONObject(i) ?: continue)?.let { out.add(it) }
                }
                out
            } catch (e: Exception) {
                emptyList()
            }
        }
    }
}

/** One downloaded row, parsed from the `downloads` arm (ZaynDownloads.kt:138-188). */
data class DownloadRow(
    val id: String,
    val title: String,
    val type: String,
    val providerName: String,
    val status: String,
    val progressPct: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val sizeMB: Double,
    val path: String,
    val error: String,
    val fileMissing: Boolean,
    val mediaId: String,
    val url: String,
    val poster: String,
    // (v2.1.38) Season/episode grouping + chosen server/quality.
    val groupTitle: String = "",
    val season: Int? = null,
    val episode: Int? = null,
    val episodeName: String = "",
    val source: String = "",
    val quality: Int = 0,
    val queueSeq: Long = 0L,
    // (v2.1.43) HLS total MB is a measured estimate until done.
    val totalEstimated: Boolean = false,
    /** (v2.1.75) Real provider icon identity (engine-stamped). */
    val providerIconUrl: String = "",
    val providerPluginName: String = "",
)

/** Profile fields, in the standing display order (audit §4.2):
 * Name, Email id, Mobile number, Date of birth, Sex LAST. */
data class ProfileData(
    val name: String = "",
    val email: String = "",
    val mobile: String = "",
    val dobIso: String = "",
    val sex: String = "",
    val profileName: String = "",
    val photo: String = "",
    val photoSource: String = "",
    val lastBackup: String = "",
)

/** (v2.1.36 sub-profiles) One sub-profile as the UI sees it (the
 * engine's public state — never PIN hashes or bundles). */
data class SubProfile(
    val id: String,
    val name: String,
    val avatar: String,
    val photo: String,
    val hasPin: Boolean,
    val isDefault: Boolean,
    val isActive: Boolean,
)

data class ProfilesUiState(
    val profiles: List<SubProfile> = emptyList(),
    val activeId: String = "",
    val defaultId: String = "",
    val askOnOpen: Boolean = false,
    val loading: Boolean = false,
    /** Photo staged from the system picker for the edit screen. */
    val stagedPhoto: String? = null,
    val busy: Boolean = false,
)

/** Update record held in-memory from the last appUpdateCheck in this
 * session (D3: zp_app_update has no bridge read, so there is no
 * durable native twin — a fresh session starts with no record until a
 * check runs). */
data class UpdateRecord(
    val version: String,
    val versionCode: Long,
    val latestVersion: String,
    val latestVersionCode: Long,
    val url: String,
    val size: Long,
    val sha256: String,
    val apkSha256: String,
    val isZip: Boolean,
    val assetName: String,
    val changelog: String,
    val updateAvailable: Boolean,
)
