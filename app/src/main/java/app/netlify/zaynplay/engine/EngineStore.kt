package app.netlify.zaynplay.engine

import android.content.Context
import app.netlify.zaynplay.ThemePrefs
import app.netlify.zaynplay.ui.home.HomeSettings
import app.netlify.zaynplay.ui.home.PosterLoader
import com.lagradost.cloudstream3.plugins.RepositoryManager
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * Phase B engine store: the bridge facade for engine state.
 *
 * (v1.0.18 P16-01) BACKEND REPLACED. The old backend was ONE plain-text
 * SharedPreferences XML file (`rebuild_preference`) behind a vendored
 * wrapper misleadingly named `DataStore`. The P16 backends are now:
 * - Settings -> Jetpack DataStore Preferences (ZaynPrefsStore), one
 *   `zayn/settings/<key>` string per setting, same `{"v": ...}` wrapper
 *   format as before, so the migration is a plain copy.
 * - Library / progress / downloads / provider metadata / last-link /
 *   custom sites -> Room (ZaynRoomStore, `zayn.db`).
 * - Account tokens -> EncryptedSharedPreferences (ZaynSecureStore).
 * The public API below is UNCHANGED (bridge contract), so the HTML
 * and the rest of the engine do not move. The old file is LEFT IN
 * PLACE after migration as the one-version backup (coordinator
 * decision 3); ZaynMigration verifies counts + content hashes before
 * it marks the move done, and never marks a failed migration done
 * (P16-08 — the old Phase A migration set its flag unconditionally).
 *
 * Two kinds of state:
 * - Settings: one key per setting ("zayn/settings/<key>"), each value a
 *   small JSON wrapper {"v": <value>}.
 * - Provider state: one Room row per "<repoId>|<providerName>" key,
 *   carrying on / autoOff / health / healthDetail.
 *   Providers of a newly installed repo default OFF — the absence of a
 *   key means OFF.
 */
class EngineStore(context: Context) : HomeSettings {

    // (stability audit) Application context only: EngineApp (a static
    // object) retains this store, and MainActivity constructs it with
    // `this` — the Activity was pinned across every recreate (theme /
    // layout) until the next init replaced the store. Every use below
    // is prefs/DataStore/Room/theme-mirror, all application-scoped.
    private val context: Context = context.applicationContext

    companion object {
        /** Phase A prefs file — read once for migration, never written. */
        const val PREFS_NAME = "zayn-engine"

        private const val SETTINGS_PREFIX = "zayn/settings/"
        private const val KEY_PROV_ON = "zayn/provOn"
        private const val KEY_PROV_AUTO_OFF = "zayn/provAutoOff"
        private const val KEY_PROV_HEALTH = "zayn/provHealth"
        private const val KEY_PROV_HEALTH_DETAIL = "zayn/provHealthDetail"
        private const val KEY_MIGRATED = "zayn/migrated"
        /** Last-known MainAPI names per plugin ("<repoId>|<internalName>" ->
            ["Netflix", ...]), remembered while loaded. Deliberately NOT
            a setting: it is engine bookkeeping, not user configuration,
            so it stays out of SETTING_DEFAULTS / the settings UI. */
        private const val KEY_PROVIDER_API_NAMES = "zayn/providerApiNames"
        /** (repo-declared inner suppression) Repo manifest metadata
         * per plugin: "<repoId>|<internalName>" ->
         * {"allowed":[...],"hidden":[...]}. Learned on every
         * successful manifest read (providerEntries); absent =
         * unrestricted. [KEY_SUPPRESSED_API_NAMES] is the learned
         * concrete set "<repoId>|<apiName>" -> internalName, so
         * paths that only know (repoId, name) — Home tabs, search,
         * Admin apply, sync merge — can suppress without the
         * manifest. Neither is a setting; the declared map rides
         * the account snapshot so a fresh device suppresses before
         * its first manifest fetch. */
        private const val KEY_DECLARED_API_NAMES = "zayn/declaredApiNames"
        private const val KEY_SUPPRESSED_API_NAMES = "zayn/suppressedApiNames"
        /** (v2.6.4 removed-provider reconcile) Tombstones for providers
            a successful repo manifest no longer lists: "<repoId>|<name>"
            and "<repoId>|@<internalName>" -> removal time. A cloud/profile
            snapshot taken before the removal must not resurrect the row
            (owner: UHDmovies/CineFreak kept coming back in Providers).
            Cleared when the manifest lists the provider again. */
        private const val KEY_REMOVED_PROVIDERS = "zayn/removedProviders"
        /** Repo deletion tombstones / explicit-add stamps:
         * canonicalUrl -> epoch ms. Prefs-backed like
         * [KEY_REMOVED_PROVIDERS] (wipeAccountData already
         * treated repoTombstones as a prefs wrapper). */
        private const val KEY_REPO_TOMBSTONES = "zayn/repoTombstones"
        private const val KEY_REPO_ADDED_AT = "zayn/repoAddedAt"
        /** JSON maps that live in prefs, NOT Room. readJsonMap /
         * writeJsonMap used to fall through to Room for these
         * keys, where unknown keys read empty and writes were
         * dropped — so export carried no provider tombstones
         * and import merged them into a store nothing enforced
         * from, while tombstoneProviderKeys/isProviderTombstoned
         * used prefs. One store now: prefs (see
         * providerTombstones()). */
        private val PREFS_JSON_MAP_KEYS = setOf(
            KEY_REMOVED_PROVIDERS, KEY_REPO_TOMBSTONES, KEY_REPO_ADDED_AT,
        )
        /** (v2.7.1 ban popup) Last-known banned state of the signed-in
            cloud account: {"name","email","at"}. Deliberately NOT a
            setting: it must not ride backup/cloud sync, settings
            reset or the profile bundle — it is this device's memory
            that the account is banned, so the ban popup shows
            instantly on reopen, even offline, until a /me/status
            poll proves the account unbanned. */
        private const val KEY_ACCOUNT_BANNED = "zayn/accountBanned"
        /** (v2.7.3 account isolation) Which cloud account the local
         * data belongs to {id,email}. Sign-out keeps local data for a
         * same-account return, but a DIFFERENT account signing in must
         * never inherit or upload it. Not a setting: never synced. */
        private const val KEY_DATA_OWNER = "zayn/dataOwner"
        /** (plugin-auto round) Automatic plugin-update bookkeeping
         * {lastAttemptAt,lastSuccessAt,nextRetryAt,failedHashes}.
         * Deliberately NOT a setting: device-local scheduling
         * state, never synced/backed up/reset with user settings. */
        private const val KEY_PLUGIN_AUTO = "zayn/pluginAutoUpdate"
        /** (v2.9.0 F2) Per-setting change stamps {key: epochMs},
         * device-local bookkeeping exported as snapshot
         * "settingsAt" so a stale pull cannot revert a newer
         * local setting (the generic settings merge had no
         * timestamp guard at all). Not a setting itself. */
        private const val KEY_SETTINGS_AT = "zayn/settingsAt"
        /** (v2.9.0 F13) Deleted custom-site tombstones
         * {"<repoId>|<provider>|<name>|<url>": deletedAtMs}. */
        private const val KEY_CUSTOM_SITE_TOMBSTONES = "zayn/customSiteTombstones"

        // (v2.1.29 E-57) Shared across EngineStore instances (worker vs
        // engine read-modify-write was unprotected with a per-instance lock).
        internal val sharedMapLock = Any()

        /** Keys whose writes are bookkeeping, not a user choice:
         * stamping them would let sync bookkeeping outrank a
         * real setting change from another device. */
        private val SETTINGS_STAMP_EXCLUDED = setOf(
            "cloudEmail", "cloudName", "cloudMobile", "cloudSex",
            "cloudBirthDate", "cloudLastBackup", "cloudSyncDirtyAt",
            "lastBackup", "lastBackupFolder", "benene",
            "providerOrderAt", "hiddenReposAt", "providersLockedAt",
            "providerConfigAt", "repoIdRemap", "healedTitles",
        )

        /** Settings whose change must NOT mark the account snapshot
         * dirty: cloud identity/bookkeeping (never synced as user
         * state), derived change stamps (the value key they stamp
         * already dirties), and device/session state that rides a
         * snapshot when one happens but must not trigger pushes by
         * itself (savedProvider changes on every tab tap). */
        private val NON_DIRTY_SETTING_KEYS = setOf(
            "cloudEmail", "cloudName", "cloudMobile", "cloudSex",
            "cloudBirthDate", "cloudLastBackup", "cloudSyncDirtyAt",
            "lastBackup", "lastBackupFolder", "savedProvider",
            "healedTitles", "repoIdRemap", "benene",
            "providerOrderAt", "hiddenReposAt",
            "providersLockedAt", "providerConfigAt",
        )

        /** (v2.11.4 F7) Sync-dirty suppression is scoped to the
         * import coroutine, never global: the old process-wide
         * counter also suppressed a genuine user change made
         * while an import ran (its dirty-marking was lost), and
         * a leaked count suppressed forever. The depth lives in
         * a ThreadLocal carried across suspensions by a
         * ThreadContextElement, so only the importing
         * coroutine's own writes are suppressed; explicit
         * markCloudSyncDirty calls still mark. */
        private val syncDirtySuppressionDepth = ThreadLocal<Int>()

        private class SyncDirtySuppressedElement(
            private val depth: Int,
        ) : ThreadContextElement<Int>,
            AbstractCoroutineContextElement(Key) {
            companion object Key :
                CoroutineContext.Key<SyncDirtySuppressedElement>

            override fun updateThreadContext(context: CoroutineContext): Int {
                val old = syncDirtySuppressionDepth.get() ?: 0
                syncDirtySuppressionDepth.set(depth)
                return old
            }

            override fun restoreThreadContext(
                context: CoroutineContext,
                oldState: Int,
            ) {
                if (oldState <= 0) syncDirtySuppressionDepth.remove()
                else syncDirtySuppressionDepth.set(oldState)
            }
        }

        /** The 11 app languages (engine-design.md §4.5, strict rule). */
        val APP_LANGS_11 = listOf(
            "English", "Bengali", "Hindi", "Marathi", "Telugu", "Tamil",
            "Gujarati", "Urdu", "Kannada", "Odia", "Malayalam",
        )

        /** Native names of the 11 languages (audio/subtitle pickers). */
        private val LANG_NATIVES_11 = setOf(
            "English", "বাংলা", "हिन्दी", "मराठी", "తెలుగు", "தமிழ்",
            "ગુજરાતી", "اردو", "ಕನ್ನಡ", "ଓଡ଼ିଆ", "മലയാളം",
        )

        private val MEDIA_TYPES = setOf(
            "Movie", "AnimeMovie", "TvSeries", "Cartoon", "Anime", "OVA",
            "Torrent", "Documentary", "AsianDrama", "Live", "NSFW", "Others",
            "Music", "AudioBook", "CustomMedia", "Audio", "Podcast", "Video",
        )

        /**
         * Full settings schema with defaults, taken from the UI's defaults()
         * (zaynplay-app.html) so no settings row is renamed. Engine-only
         * keys the UI never shows are at the end.
         *
         * (v1.0.18 P17-01/23) REMOVED keys (dead — persisted but never
         * read, or a feature that does not exist): castStyle, castColor,
         * castSize (no Cast code at all), swDec (no player flag), bufSize,
         * bufLen (no player mapping), tvSeekShown, tvSeekHidden (no TV
         * seek path), autoNextEp (no download trigger), dubsub (search
         * items carry no dub/sub data), rowTop10 (no Top 10 row exists
         * in Home), hideQual (search items carry no quality — quality
         * exists only on resolved links), enableAdult (NSFW is the media
         * list only), prefProvider, apkInstaller, plugRepos (no reader,
         * no row). A V1.0.17 backup carrying them restores fine — the
         * importer skips unknown keys and counts them (P16-03).
         * (v1.0.23) engine REMOVED too: the player-choice setting is gone
         * entirely (user decision 2026-11-28 — ExoPlayer is the only
         * player). A phone with the removed player stored as its engine
         * falls back silently: the key is no longer in the schema, so
         * settingsSet rejects it as unknown_setting, settingsSnapshot
         * never reports it, and no code reads it — no migration needed.
         * ADDED keys: profileName, profileBg (profile, P17-25),
         * primaryColor (was localStorage-only, P16-09), lastBackup +
         * benene (were in-memory only, F-7/F-8).
         */
        val SETTING_DEFAULTS: Map<String, Any?> = mapOf(
            "player" to "internal",
            "extApp" to "VLC",
            "titleChars" to "50",
            "showInfo" to true,
            "resume" to true,
            "mode" to "auto",
            "res" to "1080p", // (v2.3.9 owner) video quality default
            // (v1.0.24 G ITEM 2 refinement) Saved aspect ratio:
            // the ratio Samim sets once stays set across restarts.
            "aspectRatio" to "fill",
            "audio1" to "हिन्दी",
            "audio2" to "বাংলা",
            // (v1.0.19 REQ1) Third audio language. (v1.0.27) Default
            // is "English", not "none": Hindi first, Bangla second,
            // English third. A user-picked "none" still means no
            // third preference (see the audio3 validator below).
            "audio3" to "English",
            "timeout" to "30s",
            "reuse" to true,
            "reuseDur" to "24h",
            "srcPrio" to "quality",
            "subLang" to "বাংলা",
            "subFilter" to "All",
            "subColor" to "সাদা",
            "subStyle" to "outline",
            "subPosV" to "bottom",
            "subPosH" to "center",
            "subSize" to "medium",
            "gSwipeSeek" to true,
            "gSwipeBV" to true,
            "gDtSeek" to true,
            "gDtPause" to false,
            "gHold2x" to true,
            "seekAmt" to 10,
            "bufDisk" to "100 MB",
            "buffer" to "normal",
            "theme" to "system", // (v2.4.1 owner) System default: follow the phone; hub top-right toggle cycles System/Dark/Light
            // (v1.0.18 P17-13) Default is "auto": MainActivity's
            // formFactor() detects phone/tablet/TV until the user picks
            // one. A "phone" default would force phone layout on tablets.
            "layout" to "auto",
            "bottomTitles" to true,
            "posterUI" to listOf("রেটিং", "সাল"),
            "rowTrend" to true,
            "rowCW" to true,
            // (v1.0.21 ITEM 5) confirmExit REMOVED: double-back-to-exit
            // replaces the confirm dialog. A stale stored value is ignored
            // (applyEngineSettings only overlays keys present in inst.set)
            // and can never be written again (no UI writes it).
            "appLang" to "English",
            "media" to listOf("Movie", "AnimeMovie", "TvSeries", "Cartoon", "Anime", "OVA", "Torrent", "Documentary", "AsianDrama", "Live", "Others", "Music", "AudioBook", "CustomMedia", "Audio", "Podcast", "Video"),
            "updNotify" to true,
            "plugAutoUpd" to true,
            "backupFreq" to "weekly",
            "backupFolder" to "/Zayn Play/Backup",
            // (v1.0.16 P10-09) dlPath default removed with the picker: no
            // native code ever read it; downloads always use the app's
            // Download / Zayn Play folder.
            "dlQuality" to "Auto",
            "wifiOnly" to false,
            // (v2.9.0 owner order) Fresh/no-choice default is
            // Automatic (Smart DNS, per-host fastest healthy
            // resolver). An explicitly stored choice — explicit
            // Cloudflare included — is untouched; only installs
            // with no stored "dns" key and settings reset get
            // Automatic. Backup export still omits an unchosen
            // dns (settingsSnapshot), so restore never turns a
            // default into a stored choice.
            "dns" to "automatic",
            // (v1.0.18 P17-25) Profile, persisted (was in-memory).
            "profileName" to "Zayn",
            "profileBg" to "linear-gradient(135deg,#ff5147,#b3000c)",
            // (v2.1.1) Profile photo, persisted as a downscaled JPEG
            // data URL (max ~256px, written by the profile editor).
            // Without a key the profile upload was in-memory only and the
            // photo was lost on finish — the V2.1.1 profile fix.
            "profilePhoto" to "",
            // (v1.0.18 P16-09) Primary colour, persisted (was
            // localStorage-only, lost on restore/clear-data).
            "primaryColor" to "#e8261c",
            // (v1.0.18 F-7/F-8) Were in-memory only (reset every restart).
            "lastBackup" to "",
            "lastBackupFolder" to "",
            "benene" to 0,
            // (v2.1.4) profilePhotoSource records where the stored
            // profile photo came from ("" unset | "manual" |
            // "google") so a manual photo is never overwritten by a
            // later photo fetch from a restored backup (§9).
            "profilePhotoSource" to "",
            // (v2.1.7) Zayn Play cloud account (OTP sign-in, TRACE-2.1.7):
            // cloudEmail = the account email ("" = signed out); cloudName /
            // cloudMobile / cloudSex / cloudBirthDate = the five account
            // details, shown read-only on the Settings Profile page;
            // cloudLastBackup = ISO time of the last successful cloud
            // upload. The session token is NEVER a setting — it lives in
            // ZaynSecureStore under provider "cloud" (ZaynCloud).
            "cloudEmail" to "",
            "cloudName" to "",
            "cloudMobile" to "",
            "cloudSex" to "",
            "cloudBirthDate" to "",
            "cloudLastBackup" to "",
            "cloudSyncDirtyAt" to "",
            // Engine-only keys (kept native-side; the UI does not show them).
            "providerOrder" to emptyList<String>(),
            // (v2.1.38 profile provider delete) Repo ids deleted
            // (hidden) in the ACTIVE profile only. Profile-scoped:
            // swapped with the profile bundle, so deleting a repo
            // in one profile never removes it from another.
            "hiddenRepos" to emptyList<String>(),
            // (v2.1.30 provider reorder) Epoch-ms of the last explicit
            // reorder (Select Provider drag / Providers ↑↓). Rides in
            // the account snapshot next to providerOrder so a stale
            // pull never scrambles a newer local arrangement — latest
            // explicit reorder wins, like provOnAt for ON/OFF.
            "providerOrderAt" to 0L,
            "providerPin" to JSONObject(),
            "jsdelivrProxy" to false,
            // (repo-fix-2 §9) Old→new repo-id map from the identity
            // migration, {"oldRepoId": "newRepoId"}. The JS side reads
            // it via settingsGet at boot and rewrites its saved
            // 'zayn-provider' key (and FEED_MEM keys) from the old id
            // to the canonical id, so Home does not fall back to the
            // first sorted provider after a migration re-keys a repo
            // (E3). Written only by migrateRepoIdentity; never shown.
            "repoIdRemap" to JSONObject(),
            // (Phase 6) The five compose* flags are GONE: every Compose
            // screen is always on, so no flag can gate it any more. A
            // stored `false` from an older install is inert — the key is
            // no longer in the schema, so settingsSet rejects it as
            // unknown_setting, settingsSnapshot never reports it, and no
            // code reads it (same pattern as the removed PIN lock, v2.1.1).
            // A backup carrying them restores fine: the importer skips
            // unknown keys and counts them (P16-03).
            // (Phase 6) Native saved-provider store (was WebView
            // localStorage `zayn-provider`): the selected provider key
            // "<repoId>|<name>". Written on every provider tab switch;
            // read at boot. Blank = no saved provider (Home falls back
            // to the first provider). Reset by settings reset.
            "savedProvider" to "",
            // (Phase 6) Native healed-titles store (was WebView
            // localStorage `zayn-healed-titles`): { "prov|url": { t, s,
            // ty, at } }, max 500 entries, oldest evicted by `at`.
            // Written by the Browse healed-titles bridge; read by it.
            "healedTitles" to JSONObject(),
            // (v2.1.29) Default playback speed / persisted subtitle
            // delay / recent searches / subtitle bg+bold (defaults
            // match SubtitleStyleState.DEFAULT: transparent bg, not bold).
            "playSpeed" to "1",
            "subDelayMs" to 0,
            "searchHistory" to emptyList<String>(),
            "subBg" to false,
            "subBold" to false,
            // (v2.5.1 owner) CloudStream engine settings, combined
            // into the existing Zayn Settings (same UI/theme):
            // PiP on/off (CloudStream pipEnabled; default on =
            // current behaviour), autoplay next episode
            // (CloudStream autoPlayEnabled; default off = current
            // manual next-episode card), parallel downloads
            // (CloudStream parallelDownloads; default "2" = the
            // previous fixed MAX_CONCURRENT). The jsDelivr proxy
            // key above already existed engine-side (CloudStream
            // jsdelivrProxy) — v2.5.1 gives it its Settings row.
            "pipEnabled" to true,
            "autoPlayNext" to false,
            // (v2.5.4, step 2) CloudStream skip-op from database
            // (enable_skip_op_from_database; default on, as upstream).
            "skipIntro" to true,
            // (v2.5.5, step 3) CloudStream software decoding mode
            // (Settings -> Playback); "auto" = hardware first with
            // software fallback, the previous behaviour by default.
            "softwareDecoding" to "auto",
            "parallelDownloads" to "2",
            // (v2.7.5 Providers lock, v2.8.0 sync desired-state)
            // Providers locked for THIS account: Settings hides
            // Providers entirely and only the providers recorded
            // in the synced provider configuration show on Home.
            // Default false (visible/unlocked) for everyone. The
            // account sync snapshot is the only writer (bridge
            // settingsSet refuses these keys and a file restore
            // never applies them); the *At stamps say when the
            // synced configuration last changed so a stale pull
            // can never unlock or re-lock the account.
            "providersLocked" to false,
            "providersLockedAt" to 0L,
            // Provider keys / repo ids the synced configuration
            // allows while locked, plus their change stamp.
            "providerConfigKeys" to emptyList<String>(),
            "providerConfigRepos" to emptyList<String>(),
            "providerConfigAt" to 0L,
            // (v2.8.0) When hiddenRepos last changed in the
            // active profile, so profile bundles merge by time.
            "hiddenReposAt" to 0L,
        )

        /** Phase C stores (Room tables + encrypted accounts). */
        const val KEY_LIBRARY = "zayn/library"
        const val KEY_PROGRESS = "zayn/progress"
        const val KEY_DOWNLOADS = "zayn/downloads"
        const val KEY_ACCOUNTS = "zayn/accounts"
        const val KEY_LAST_LINK = "zayn/lastLink"

        /**
         * (v1.0.18 P16-11) Per-key validation. `setSetting` used to
         * validate only appLang — every other key accepted ANY
         * JSON (`theme: 123`, `buffer: "banana"`). Every key now has a
         * validator against its option list (or its type/range for
         * sliders and free strings). Values arrive as org.json types
         * from the bridge (String / Boolean / Integer / JSONArray /
         * JSONObject / JSONObject.NULL) or from backupImport (same).
         * Engine-only shapes are accepted as documented:
         * providerOrder [] (JSONArray of strings), providerPin {}
         * (JSONObject).
         */
        private fun isPick(value: Any?, vararg allowed: String): Boolean =
            value is String && value in allowed

        private fun isBool(value: Any?): Boolean = value is Boolean

        private fun isStringList(value: Any?, allowed: Set<String>): Boolean {
            if (value !is JSONArray) return false
            for (i in 0 until value.length()) {
                if (value.str(i, "") !in allowed) return false
            }
            return true
        }

        private val SETTING_VALIDATORS: Map<String, (Any?) -> Boolean> = mapOf(
            "player" to { v -> isPick(v, "internal", "external") },
            "extApp" to { v -> isPick(v, "VLC", "MX Player", "JustPlayer") },
            "titleChars" to { v -> isPick(v, "30", "50", "80", "120", "0") },
            "showInfo" to { v -> isBool(v) },
            "resume" to { v -> isBool(v) },
            "mode" to { v -> isPick(v, "auto", "manual") },
            "res" to { v -> isPick(v, "Auto", "4K", "2K", "1080p", "720p", "480p", "360p") },
            "aspectRatio" to { v -> isPick(v, "fit", "fill", "zoom", "stretch", "169", "43") },
            "audio1" to { v -> v is String && v in LANG_NATIVES_11 },
            "audio2" to { v -> v is String && (v in LANG_NATIVES_11 || v == "none") },
            "audio3" to { v -> v is String && (v in LANG_NATIVES_11 || v == "none") },
            "timeout" to { v -> isPick(v, "Instant", "5s", "10s", "15s", "30s", "Unlimited") },
            "reuse" to { v -> isBool(v) },
            "reuseDur" to { v -> isPick(v, "1h", "6h", "24h", "7d") },
            // 'size' removed in V1.0.18: no size data exists on links.
            "srcPrio" to { v -> isPick(v, "quality", "speed") },
            "subLang" to { v -> v is String && (v in LANG_NATIVES_11 || v == "Off") },
            "subFilter" to { v -> v is String && (v == "All" || v in LANG_NATIVES_11) },
            "subColor" to { v -> isPick(v, "সাদা", "হলুদ", "সবুজ", "আকাশি", "গোলাপি") },
            "subStyle" to { v -> isPick(v, "outline", "shadow", "raised", "depressed", "none") },
            "subPosV" to { v -> isPick(v, "top", "middle", "bottom") },
            "subPosH" to { v -> isPick(v, "left", "center", "right") },
            "subSize" to { v -> isPick(v, "small", "medium", "large", "xlarge") },
            "gSwipeSeek" to { v -> isBool(v) },
            "gSwipeBV" to { v -> isBool(v) },
            "gDtSeek" to { v -> isBool(v) },
            "gDtPause" to { v -> isBool(v) },
            "gHold2x" to { v -> isBool(v) },
            "seekAmt" to { v -> v is Number && v.toInt() in 5..60 },
            "bufDisk" to { v -> isPick(v, "100 MB", "250 MB", "500 MB", "1 GB") },
            "buffer" to { v -> isPick(v, "verylow", "low", "normal", "high", "veryhigh") },
            "theme" to { v -> isPick(v, "system", "dark", "light") },
            // (v1.0.21) "tablet" joins the layout pick: without it
            // setSetting rejects the value as invalid_value and the
            // Settings row can never persist — a dead row. The native
            // formFactor() already accepts "tablet" (MainActivity) and
            // the form-tablet CSS already exists; this one line was
            // the missing link.
            "layout" to { v -> isPick(v, "phone", "tablet", "tv", "auto") },
            "bottomTitles" to { v -> isBool(v) },
            // Quality / Dub-Sub removed in V1.0.18: no card carries a
            // quality or dub/sub badge to filter on.
            "posterUI" to { v -> isStringList(v, setOf("রেটিং", "সাল")) },
            "rowTrend" to { v -> isBool(v) },
            "rowCW" to { v -> isBool(v) },
            "appLang" to { v -> v is String && v in APP_LANGS_11 },
            "media" to { v -> isStringList(v, MEDIA_TYPES) },
            "updNotify" to { v -> isBool(v) },
            "plugAutoUpd" to { v -> isBool(v) },
            "backupFreq" to { v -> isPick(v, "never", "daily", "weekly", "monthly") },
            "backupFolder" to { v ->
                isPick(v, "/Zayn Play/Backup", "/Download/Zayn Play Backup", "/Documents/Zayn Play")
            },
            "dlQuality" to { v -> isPick(v, "Auto", "4K", "2K", "1080p", "720p", "480p", "360p") },
            "wifiOnly" to { v -> isBool(v) },
            "dns" to { v ->
                isPick(v, "automatic", "system", "cloudflare", "google", "quad9", "adguard", "dnswatch", "dnssb", "canadianshield")
            },
            "profileName" to { v -> v is String && v.length <= 40 },
            "profileBg" to { v -> v is String && v.length <= 200 },
            "profilePhoto" to { v -> v is String && v.length <= 200_000 },
            "primaryColor" to { v -> v is String && Regex("^#[0-9a-fA-F]{6}$").matches(v) },
            "lastBackup" to { v -> v is String },
            "lastBackupFolder" to { v -> v is String },
            "benene" to { v -> v is Number && v.toInt() >= 0 },
            // (v2.1.4) profilePhotoSource is the closed set
            // "" | "manual" | "google" (§9 manual-wins rule).
            "profilePhotoSource" to { v -> isPick(v, "", "manual", "google") },
            // (v2.1.7) Cloud account keys: name ≤ 100 chars (the Worker
            // allows 100); email ≤ 320; mobile ≤ 32 (7–15 digits plus
            // formatting); sex is the closed set "" | "male" | "female";
            // birth date is a YYYY-MM-DD string (≤ 10 chars).
            "cloudEmail" to { v -> v is String && v.length <= 320 },
            "cloudName" to { v -> v is String && v.length <= 100 },
            "cloudMobile" to { v -> v is String && v.length <= 32 },
            "cloudSex" to { v -> isPick(v, "", "male", "female") },
            "cloudBirthDate" to { v -> v is String && v.length <= 10 },
            "cloudLastBackup" to { v -> v is String },
            "cloudSyncDirtyAt" to { v -> v is String && v.length <= 20 },
            "providerOrder" to { v ->
                v is JSONArray && (0 until v.length()).all { v.opt(it) is String }
            },
            "hiddenRepos" to { v ->
                v is JSONArray && (0 until v.length()).all { v.opt(it) is String }
            },
            "providerOrderAt" to { v -> v is Number && v.toLong() >= 0L },
            "providerPin" to { v -> v is JSONObject },
            // (repo-fix-2 §9) repoIdRemap is an object of old→new id strings.
            "repoIdRemap" to { v -> v is JSONObject },
            "jsdelivrProxy" to { v -> isBool(v) },
            // (Phase 6) Native stores (see the defaults above).
            "savedProvider" to { v -> v is String },
            "healedTitles" to { v -> v is JSONObject },
            "playSpeed" to { v -> isPick(v, "0.5", "0.75", "1", "1.25", "1.5", "2") },
            "subDelayMs" to { v -> v is Number && v.toInt() in -60000..60000 },
            "searchHistory" to { v ->
                v is JSONArray && v.length() <= 50 &&
                    (0 until v.length()).all { v.opt(it) is String && v.str(it).length <= 200 }
            },
            "subBg" to { v -> isBool(v) },
            "subBold" to { v -> isBool(v) },
            "pipEnabled" to { v -> isBool(v) },
            "autoPlayNext" to { v -> isBool(v) },
            "skipIntro" to { v -> isBool(v) },
            "softwareDecoding" to { v -> isPick(v, "auto", "hwsw", "swhw", "hw", "swaudio", "hwaudio") },
            "parallelDownloads" to { v -> isPick(v, "1", "2", "3", "4") },
            "providersLocked" to { v -> isBool(v) },
            "providersLockedAt" to { v -> v is Number && v.toLong() >= 0L },
            "providerConfigKeys" to { v ->
                v is JSONArray && v.length() <= 500 &&
                    (0 until v.length()).all { v.opt(it) is String }
            },
            "providerConfigRepos" to { v ->
                v is JSONArray && v.length() <= 200 &&
                    (0 until v.length()).all { v.opt(it) is String }
            },
            "providerConfigAt" to { v -> v is Number && v.toLong() >= 0L },
            "hiddenReposAt" to { v -> v is Number && v.toLong() >= 0L },
        )
    }

    private val prefs = ZaynPrefsStore.get(context)
    private val room = ZaynRoomStore(context)
    private val secure = ZaynSecureStore(context)

    init {
        migrateFromPhaseA()
        ZaynMigration.runIfNeeded(context, prefs, room, secure)
        removeWarpLeftovers()
        migrateProviderConfig()
    }

    /** (v2.1.86, narrowed v2.1.99) WARP stays removed; Profiles are
     * RESTORED (owner order — they were never meant to be removed),
     * so the profiles document and the per-profile hiddenRepos list
     * are live data again and must never be deleted here. Users who
     * ran v2.1.86-98 already lost the local profiles document: their
     * one live data set becomes the first/default profile when
     * ZaynProfiles first reads it (doc() creates it from live data),
     * and a cloud snapshot still carrying profiles merges back via
     * backupImport. Only WARP bookkeeping goes: its toggle value
     * and registration prefs. Idempotent. */
    private fun removeWarpLeftovers() {
        try {
            if (prefs.contains(SETTINGS_PREFIX + "warpMode")) {
                prefs.removeWrapper(SETTINGS_PREFIX + "warpMode")
            }
            // (ultimate opt) Only touch the file when it has keys:
            // unconditional clear() ran on every init/recreate.
            val warpPrefs = context.getSharedPreferences("zayn_warp", Context.MODE_PRIVATE)
            if (warpPrefs.all.isNotEmpty()) warpPrefs.edit().clear().apply()
        } catch (e: Exception) {
            EngineLogger.log("store", "warp-leftover cleanup failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * One-time copy of Phase A settings ("zayn-engine" prefs, keys
     * "set:<key>" in the {"v": ...} wrapper format) into the new
     * DataStore. Runs once; afterwards the old file is never read again.
     *
     * (v1.0.18 P16-08) FIXED: the old code set the migrated flag
     * UNCONDITIONALLY after the try/catch — a copy that threw halfway
     * was marked done and never retried, silently losing settings.
     * Now the flag is set ONLY when every source key was copied (or
     * the source was empty); on failure the flag stays unset, the
     * failure is logged, and the next launch retries. The copy is
     * idempotent: a key already in the new store is never overwritten.
     */
    private fun migrateFromPhaseA() {
        if (prefs.getWrapper(KEY_MIGRATED) != null) return
        try {
            val old = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val sourceKeys = old.all.keys.filter { it.startsWith("set:") }
            var copied = 0
            for (key in sourceKeys) {
                val value = old.all[key] as? String ?: continue
                val newKey = SETTINGS_PREFIX + key.removePrefix("set:")
                val shortKey = key.removePrefix("set:")
                if (shortKey !in SETTING_DEFAULTS) continue
                if (!prefs.contains(newKey)) prefs.setWrapper(newKey, value)
                copied++
            }
            val expected = sourceKeys.count { it.removePrefix("set:") in SETTING_DEFAULTS }
            if (copied == expected) {
                prefs.setWrapper(KEY_MIGRATED, JSONObject().put("v", true).toString())
            } else {
                EngineLogger.log("store", "migration Phase A incomplete: copied $copied of $expected — will retry")
            }
        } catch (e: Exception) {
            EngineLogger.log("store", "migration Phase A failed: ${e.message} — will retry")
        }
    }

    // ---- settings ----

    /** All settings: stored values overlaid on the schema defaults.
     * (v2.1.29 E-56) [includeHeavy]=false skips profilePhoto
     * (backup export strips it anyway); settingsGet keeps it because
     * the profile UI reads it from the snapshot.
     * (v2.1.38 perf) healedTitles is NEVER in the snapshot: no
     * consumer reads it from here (the healed bridge reads its own
     * wrapper directly; backup/profile bundles exclude it), yet
     * every settingsGet re-parsed up to 2000 entries and every
     * Settings toggle re-serialised + re-parsed them in the
     * optimistic-copy on the main thread. */
    fun settingsSnapshot(includeHeavy: Boolean = true): JSONObject {
        val out = JSONObject()
        for ((key, def) in SETTING_DEFAULTS) {
            if (key == "healedTitles") continue
            if (!includeHeavy && key == "profilePhoto") continue
            // (v2.6.1) Backup snapshot (includeHeavy=false) must
            // not persist the DEFAULT dns as if it were a saved
            // choice: merging defaults wrote dns=<default> into
            // every backup, and restoring it stored that value
            // explicitly — a backup taken while the default was
            // system DNS silently defeated the Cloudflare
            // default after restore. When no dns key is stored
            // (never chosen), omit it from the backup; restore
            // then leaves the install's own state/default alone.
            // An explicitly stored choice (system included) is
            // always carried. The UI snapshot (includeHeavy=true)
            // still reports the effective value for the row.
            if (!includeHeavy && key == "dns" &&
                prefs.getWrapper(SETTINGS_PREFIX + key) == null
            ) continue
            out.put(key, storedOrDefault(key, def))
        }
        return out
    }

    private fun storedOrDefault(key: String, def: Any?): Any? {
        val raw: String? = prefs.getWrapper(SETTINGS_PREFIX + key)
            ?: return def
        return try {
            JSONObject(raw).opt("v")
        } catch (e: Exception) {
            def
        }
    }

    override fun getSettingString(key: String, def: String): String {
        val v = storedOrDefault(key, def)
        return if (v is String) v else def
    }

    override fun getSettingBoolean(key: String, def: Boolean): Boolean {
        val v = storedOrDefault(key, def)
        return if (v is Boolean) v else def
    }

    fun getSettingLong(key: String, def: Long): Long {
        val v = storedOrDefault(key, def)
        return if (v is Number) v.toLong() else def
    }

    override fun getSettingStringList(key: String, def: List<String>): List<String> {
        val v = storedOrDefault(key, def)
        return when (v) {
            is JSONArray -> (0 until v.length()).map { v.str(it) }
            is List<*> -> v.filterIsInstance<String>()
            else -> def
        }
    }

    // ---- (v2.1.74) disk home-feed cache ----
    // One file per (active profile, provider key) under
    // filesDir/feed-cache, named by SHA-256 of the pair so provider
    // names/URLs never become file names. Deliberately NOT a
    // setting: feeds must not ride backup/cloud sync, settings
    // reset, or the profile bundle swap — the profile id in the
    // key is the isolation. Bounded: at most 24 files / ~4 MB,
    // oldest pruned on write; a single feed over 2 MB is not
    // cached (the in-memory cache still serves the session).

    private fun activeProfileKey(): String = try {
        val raw = prefs.getWrapper("zayn/profiles")
        val id = raw?.let { JSONObject(it).optJSONObject("v")?.str("activeId", "") } ?: ""
        // (v2.9.0 F19) Account identity rides the feed-cache key:
        // profile ids alone could collide across accounts after
        // a wipe/restore cycle and serve the other account's feed.
        val owner = dataOwner()?.str("email", "") ?: ""
        val ownerHash = if (owner.isBlank()) "anon" else
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(owner.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }.take(12)
        ownerHash + ":" + id.ifBlank { "default" }
    } catch (e: Exception) {
        "default"
    }

    // Disk feed writes are SERIALISED: Home + Browse partial /
    // complete / retry writes for the same provider used to race
    // on one shared ".tmp" name and whichever rename landed last
    // won, so an older partial could overwrite a newer complete
    // feed (or tear the file). One lock + a unique tmp name +
    // the monotonic guard in writeFeedCacheLocked close that.
    private val feedCacheLock = Any()

    override fun feedCacheProfileKey(): String = activeProfileKey()

    private fun feedCacheFile(
        providerKey: String,
        profileKey: String = activeProfileKey(),
    ): java.io.File {
        val dir = java.io.File(context.filesDir, "feed-cache")
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$profileKey|$providerKey".toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) } + ".json"
        return java.io.File(dir, name)
    }

    override fun readFeedCache(providerKey: String): String? = try {
        val file = feedCacheFile(providerKey)
        if (!file.isFile || file.length() <= 0L || file.length() > 2_000_000L) {
            null
        } else {
            // Access-order LRU: a read is a use.
            try { file.setLastModified(System.currentTimeMillis()) }
            catch (e: Exception) { }
            file.readText(Charsets.UTF_8)
        }
    } catch (e: Exception) {
        null
    }

    override fun writeFeedCache(providerKey: String, json: String) {
        writeFeedCache(providerKey, json, activeProfileKey())
    }

    override fun writeFeedCache(
        providerKey: String,
        json: String,
        profileKey: String,
    ) {
        // The profile identity is the one captured by the caller
        // when the feed was fetched, never re-resolved here: a
        // switch between fetch and this async write must not
        // file the old profile's feed under the new profile.
        synchronized(feedCacheLock) {
            writeFeedCacheLocked(providerKey, json, profileKey)
        }
    }

    private fun writeFeedCacheLocked(
        providerKey: String,
        json: String,
        profileKey: String,
    ) {
        try {
            if (json.isBlank() || json.length > 2_000_000) return
            val file = feedCacheFile(providerKey, profileKey)
            val dir = file.parentFile ?: return
            if (!dir.exists()) dir.mkdirs()
            // Monotonic guard: never let an older write replace
            // a newer feed. Partial feeds carry a stale `at`
            // (fetch time minus the fresh window), so a partial
            // landing after the complete feed of the same load
            // is older by construction and is dropped; a
            // same-generation complete write with fewer items
            // than the retry merge already on disk is dropped
            // too. Legacy files without complete/gen/items keep
            // the plain `at` comparison.
            val incoming = try { JSONObject(json) } catch (e: Exception) { null }
            if (incoming != null && file.isFile && file.length() in 1..2_000_000L) {
                val existing = try {
                    JSONObject(file.readText(Charsets.UTF_8))
                } catch (e: Exception) {
                    null
                }
                if (existing != null) {
                    val inAt = incoming.optLong("at", 0L)
                    val exAt = existing.optLong("at", 0L)
                    val inComplete = incoming.optBoolean("complete", true)
                    val exComplete = existing.optBoolean("complete", true)
                    val inGen = incoming.optLong("gen", 0L)
                    val exGen = existing.optLong("gen", 0L)
                    val inItems = incoming.optInt("items", -1)
                    val exItems = existing.optInt("items", -1)
                    if (exAt > inAt) return
                    if (!inComplete && exComplete && exAt >= inAt) return
                    if (inComplete && exComplete && inGen != 0L &&
                        inGen == exGen && exItems > inItems && inItems >= 0
                    ) return
                }
            }
            // Atomic publish: a killed write never leaves a torn
            // feed for the next cold start to paint. Unique tmp
            // name per write (the lock already serialises, this
            // also survives a killed process leaving a tmp).
            val tmp = java.io.File(
                dir,
                file.name + "." + System.nanoTime() + ".tmp",
            )
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                tmp.delete()
                return
            }
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?.sortedBy { it.lastModified() } ?: return
            var total = files.sumOf { it.length() }
            var count = files.size
            // (v2.8.9) 24 files / 4 MB evicted preloaded
            // neighbours before the tap; bounded raise to
            // 64 / 16 MB with access-order (read touches).
            for (old in files) {
                if (count <= 64 && total <= 16_000_000L) break
                if (old == file) continue
                total -= old.length()
                count--
                old.delete()
            }
        } catch (e: Exception) {
            // Cache is best-effort; the feed itself already painted.
        }
    }

    /**
     * Validate + persist one setting.
     * @return null on success, else an error code from the bridge set:
     *   "unknown_setting" | "invalid_value" | "write_failed" (the
     *   DataStore write did not land — W8-W1, do not report success).
     */
    /** Canonical JSON text (sorted object keys, integral numbers
     * normalised) for equality checks: JSONObject key order and
     * Int/Long spelling must never make identical state look
     * changed. */
    fun canonicalJson(value: Any?): String {
        val sb = StringBuilder()
        appendCanonical(sb, value)
        return sb.toString()
    }

    private fun appendCanonical(sb: StringBuilder, value: Any?, depth: Int = 0) {
        // (v2.11.4 F22) Depth cap: a deeply nested provider/backup
        // structure must not overflow the stack here. Beyond the
        // cap the subtree canonicalises as null (equality only).
        if (depth > 64) {
            sb.append("null")
            return
        }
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
                    appendCanonical(sb, value.opt(k), depth + 1)
                }
                sb.append('}')
            }
            is JSONArray -> {
                sb.append('[')
                for (i in 0 until value.length()) {
                    if (i > 0) sb.append(',')
                    appendCanonical(sb, value.opt(i), depth + 1)
                }
                sb.append(']')
            }
            is List<*> -> {
                sb.append('[')
                for ((i, v) in value.withIndex()) {
                    if (i > 0) sb.append(',')
                    appendCanonical(sb, v, depth + 1)
                }
                sb.append(']')
            }
            is Map<*, *> -> {
                sb.append('{')
                val keys = value.keys.map { it.toString() }.sorted()
                var first = true
                for (k in keys) {
                    if (!first) sb.append(',')
                    first = false
                    sb.append(JSONObject.quote(k)).append(':')
                    appendCanonical(sb, value[k], depth + 1)
                }
                sb.append('}')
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

    /** True when [value] already equals the stored (or default)
     * value for [key]: the write would change nothing. */
    fun isSettingValueCurrent(key: String, value: Any?): Boolean =
        canonicalJson(storedOrDefault(key, SETTING_DEFAULTS[key])) ==
            canonicalJson(value)

    fun cloudSyncDirtyAt(): Long =
        getSettingString("cloudSyncDirtyAt", "").toLongOrNull() ?: 0L

    /** Persist the dirty flag NOW, synchronously, in the same call
     * as the change that needs syncing. Throttled: a burst of
     * changes inside 2 s writes the stamp once — the flag's
     * presence is what survives process death, and the coalesced
     * push re-reads state when it runs. Explicit calls mark even
     * during import suppression (a real user change). */
    override fun markCloudSyncDirty(): Boolean {
        val now = System.currentTimeMillis()
        val cur = cloudSyncDirtyAt()
        if (cur > 0L && now - cur < 2_000L) return true
        return prefs.setWrapper(
            SETTINGS_PREFIX + "cloudSyncDirtyAt",
            JSONObject().put("v", now.toString()).toString(),
        )
    }

    /** Run [block] with sync-dirty marking suppressed for THIS
     * thread/coroutine only (snapshot import applying
     * already-synced state). */
    fun <T> suppressSyncDirty(block: () -> T): T {
        val old = syncDirtySuppressionDepth.get() ?: 0
        syncDirtySuppressionDepth.set(old + 1)
        try {
            return block()
        } finally {
            if (old <= 0) syncDirtySuppressionDepth.remove()
            else syncDirtySuppressionDepth.set(old)
        }
    }

    suspend fun <T> suppressSyncDirtySuspend(block: suspend () -> T): T {
        val parentDepth =
            currentCoroutineContext()[SyncDirtySuppressedElement.Key]?.let {
                syncDirtySuppressionDepth.get() ?: 0
            } ?: 0
        return withContext(SyncDirtySuppressedElement(parentDepth + 1)) {
            block()
        }
    }

    private fun syncDirtySuppressedNow(): Boolean =
        (syncDirtySuppressionDepth.get() ?: 0) > 0

    /**
     * (v1.0.18 P16-04) Validate without writing, so backup import can
     * fail BEFORE applying anything. One validation path: setSetting
     * calls this too.
     */
    fun validateSetting(key: String, value: Any?): String? {
        if (key !in SETTING_DEFAULTS) return "unknown_setting"
        val validator = SETTING_VALIDATORS[key]
        if (validator != null && !validator(value)) return "invalid_value"
        return null
    }

    /** (v2.9.0 F2) While >0, setSetting does not restamp the
     * per-setting change time: backup import applies the
     * snapshot's own stamps explicitly after each write.
     * (v2.11.4 F7) ThreadLocal, not a shared counter: the old
     * non-atomic @Volatile count could leak/go negative and
     * suppressed restamping for unrelated concurrent writes. */
    private val suppressSettingsStampDepth = ThreadLocal<Int>()

    fun <T> withoutSettingsStamp(block: () -> T): T {
        val old = suppressSettingsStampDepth.get() ?: 0
        suppressSettingsStampDepth.set(old + 1)
        try {
            return block()
        } finally {
            if (old <= 0) suppressSettingsStampDepth.remove()
            else suppressSettingsStampDepth.set(old)
        }
    }

    fun settingsAtMap(): JSONObject = try {
        prefs.getWrapper(KEY_SETTINGS_AT)?.let { JSONObject(it) } ?: JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    fun settingChangedAt(key: String): Long =
        settingsAtMap().optLong(key, 0L)

    fun stampSettingChangedAt(key: String, atMs: Long) {
        if (atMs <= 0L) return
        synchronized(sharedMapLock) {
            val map = settingsAtMap()
            if (atMs > map.optLong(key, 0L)) {
                map.put(key, atMs)
                prefs.setWrapper(KEY_SETTINGS_AT, map.toString())
            }
        }
    }

    private fun stampSettingNow(key: String) {
        // Bookkeeping/identity keys never gate the merge.
        if (key in SETTINGS_STAMP_EXCLUDED) return
        stampSettingChangedAt(key, System.currentTimeMillis())
    }

    fun setSetting(key: String, value: Any?): String? {
        validateSetting(key, value)?.let { return it }
        // No-op suppression: writing the value already stored
        // rewrote the whole DataStore file and (via callers)
        // scheduled a sync push of an unchanged snapshot. Sync
        // pulls re-applying the same snapshot now write nothing.
        if (isSettingValueCurrent(key, value)) return null
        // (v2.8.0) hiddenRepos merges across profile bundles by
        // change time; stamp it here, the single writer, whenever
        // the list really changes. The stamp key itself and the
        // backup-import path (which writes the stamp from the
        // snapshot right after) must not restamp to import time
        // in a way that outranks the snapshot: import sets
        // hiddenReposAt explicitly after hiddenRepos, and that
        // later write wins.
        val entries = LinkedHashMap<String, String>()
        entries[SETTINGS_PREFIX + key] =
            JSONObject().put("v", value).toString()
        if (key == "hiddenRepos" && !syncDirtySuppressedNow()) {
            entries[SETTINGS_PREFIX + "hiddenReposAt"] =
                JSONObject().put("v", System.currentTimeMillis()).toString()
        }
        // Every real Settings change marks the account snapshot
        // dirty SYNCHRONOUSLY, in the same DataStore edit as the
        // value itself — no async gap for process death to lose
        // it, and no caller can forget (reset / search history /
        // Providers settings all land here). Imported synced
        // state is suppressed by the caller; identity/bookkeeping
        // keys never dirty (NON_DIRTY_SETTING_KEYS).
        if (key !in NON_DIRTY_SETTING_KEYS && !syncDirtySuppressedNow()) {
            entries[SETTINGS_PREFIX + "cloudSyncDirtyAt"] =
                JSONObject().put(
                    "v", System.currentTimeMillis().toString(),
                ).toString()
        }
        // (whole-app audit W8-W1) A failed DataStore write must NOT
        // report success: the batch rolls the cache back, and the
        // failure is surfaced instead of silently reverting on
        // the next launch.
        if (prefs.setWrappersBatch(entries) == 0) return "write_failed"
        // (v2.9.0 F2) Per-setting change stamp for merge gating
        // (import suppresses it and writes the snapshot's stamps).
        if ((suppressSettingsStampDepth.get() ?: 0) == 0) stampSettingNow(key)
        // The theme has ONE derived cache for the pre-onCreate splash
        // read (ThemePrefs, file `zaynplay`): mirror the source value
        // into it here, the single writer. The DataStore value is the
        // source of truth; the splash cache only accelerates first paint.
        if (key == "theme" && value is String) {
            try {
                ThemePrefs.store(context, value)
            } catch (e: Exception) {
            }
        }
        EngineLogger.log("store", "settingsSet $key")
        return null
    }

    /** Reset user-facing settings to defaults (settings reset).
     * (v2.1.29 E-05) Identity/profile/engine-bookkeeping keys are
     * EXCLUDED — reset must never wipe cloud identity, profile,
     * provider order/pin, saved provider, healed titles or backup
     * bookkeeping. Only values that actually differ are written,
     * and a real reset marks the snapshot dirty in the same edit
     * so the defaults sync to the account (the reset used to
     * never sync, and the next pull resurrected the old values).
     * Returns how many settings actually changed. */
    fun resetSettingsToDefaults(): Int {
        val excluded = setOf(
            "profileName", "profilePhoto", "profilePhotoSource", "profileBg",
            "cloudEmail", "cloudName", "cloudMobile", "cloudSex",
            "cloudBirthDate", "cloudLastBackup", "cloudSyncDirtyAt",
            "providerOrder", "providerOrderAt", "providerPin", "savedProvider", "healedTitles", "theme", "hiddenRepos",
            "repoIdRemap", "lastBackup", "lastBackupFolder", "benene", "providersLocked",
            "providersLockedAt", "providerConfigKeys", "providerConfigRepos",
            "providerConfigAt", "hiddenReposAt",
        )
        val entries = LinkedHashMap<String, String>()
        var changed = 0
        for ((key, def) in SETTING_DEFAULTS) {
            if (key in excluded) continue
            if (isSettingValueCurrent(key, def)) continue
            entries[SETTINGS_PREFIX + key] =
                JSONObject().put("v", def).toString()
            changed++
        }
        if (changed == 0) return 0
        if (!syncDirtySuppressedNow()) {
            entries[SETTINGS_PREFIX + "cloudSyncDirtyAt"] =
                JSONObject().put(
                    "v", System.currentTimeMillis().toString(),
                ).toString()
        }
        if (prefs.setWrappersBatch(entries) == 0) return 0
        // (v2.9.0 F2) A reset is a real local choice: stamp the
        // changed keys so a stale pull cannot resurrect
        // pre-reset values.
        val now = System.currentTimeMillis()
        synchronized(sharedMapLock) {
            val map = settingsAtMap()
            for (key in entries.keys) {
                val k = key.removePrefix(SETTINGS_PREFIX)
                if (k !in SETTINGS_STAMP_EXCLUDED) map.put(k, now)
            }
            prefs.setWrapper(KEY_SETTINGS_AT, map.toString())
        }
        try {
            ThemePrefs.store(context, getSettingString("theme", "system"))
        } catch (e: Exception) {
        }
        return changed
    }

    // ---- provider state (Room rows keyed "<repoId>|<providerName>") ----
    // (v0.2.1-a) Health probes run in async chunks and do
    // read-modify-write on shared provider state; every read+write pair
    // below runs under one lock so two probes cannot clobber each other.
    private val mapLock: Any get() = sharedMapLock

    private fun providerRow(repoId: String, providerName: String): ProviderRow? {
        room.providerRow("$repoId|$providerName")?.let { return it }
        // (v2.1.23 Fix 20) Stale differently-cased key: fall back to a
        // normalised-name match among this repo's rows, so a stored ON
        // under "hdhub4u" is still found when reading "HDhub4u" — the
        // ON state and the Home tab can no longer hide behind a casing
        // difference. Exact match stays first, so this costs one extra
        // in-memory scan only on a miss.
        val want = normaliseProviderName(providerName)
        // (v2.1.29 E-39) Refuse ambiguous normalised matches instead of
        // first-wins ("HD-Hub" vs "HDHub" are distinct providers).
        val matches = room.providerRows().filter {
            it.key.startsWith("$repoId|") &&
                normaliseProviderName(it.key.substringAfter("|", it.key)) == want
        }
        return if (matches.size == 1) matches[0] else null
    }

    /** (v2.1.23 Fix 20) Same rule as ZaynEngine.normaliseName:
     * lowercase + strip spaces / + / - / . — kept as a one-line copy
     * because the store layer cannot call the engine's private fun. */
    private fun normaliseProviderName(s: String): String =
        s.lowercase().replace(Regex("[\\s+\\-.]"), "")

    /** (v1.0.28 D-F9) Single-row snapshot for providerRowJson: one Room
     * query per provider row instead of four (on / autoOff / health /
     * healthDetail each queried separately). */
    fun providerRowSnapshot(repoId: String, providerName: String): ProviderRow? =
        providerRow(repoId, providerName)

    private fun upsertProviderField(
        repoId: String,
        providerName: String,
        stampUpdatedAt: Boolean = true,
        mutate: (ProviderRow) -> ProviderRow,
    ) {
        synchronized(mapLock) {
            val key = "$repoId|$providerName"
            // (v2.1.23 Fix 20) Resolve the existing row tolerantly:
            // a write for "HDhub4u" updates the stale "hdhub4u" row
            // instead of creating a second row under the new key.
            val cur = providerRow(repoId, providerName)
                ?: ProviderRow(key, false, false, null, "", System.currentTimeMillis())
            // (v2.1.29 regression sweep) updatedAt is the ON/OFF
            // decision timestamp (E-11 newerApiOn). Health writes
            // must NOT bump it: a health stamp on a stale on=true
            // API row could delete a pending plugin OFF row and
            // resurrect an explicit OFF to ON.
            val row = mutate(cur)
            // Unchanged health/autoOff/restore write: no Room
            // rewrite and no decision-stamp bump. An explicit
            // toggle (stampUpdatedAt) still re-stamps.
            if (!stampUpdatedAt && row == cur && cur.key == key) {
                return@synchronized
            }
            // (v2.1.44 repo ON auto-OFF fix) A tolerant match must
            // RE-KEY the row to the exact name being written, never
            // keep the old key. Plugin name and MainAPI name often
            // differ only by spacing/case/punctuation ("4KHDHub" vs
            // "4K HDHUB"): ON-expansion wrote the API name onto the
            // plugin-name row (same key), then deleted the
            // plugin-name row — deleting the only ON row, so the
            // switch flipped itself OFF and no Home tab appeared,
            // while the same repo worked in CloudStream. Re-keying
            // makes the API row real and the plugin-row delete a
            // no-op for it.
            if (cur.key != key) {
                ZaynDatabase.get(context).providerDao().delete(cur.key)
            }
            room.upsertProvider(
                (if (stampUpdatedAt) {
                    row.copy(updatedAt = System.currentTimeMillis())
                } else {
                    row
                }).copy(key = key),
            )
        }
    }

    fun isProviderOn(repoId: String, providerName: String): Boolean =
        // (repo-declared suppression) A suppressed inner is never
        // ON anywhere, whatever a stale row says.
        !isSuppressedApi(repoId, providerName) &&
            (providerRow(repoId, providerName)?.on ?: false)

    /** (v1.0.26 item 6) Does a provider row EXIST (ON or OFF)? The
     *  default-repo seed must tell "never installed" (no row -> install
     *  ON) apart from "deliberately turned OFF" (row present, off ->
     *  leave alone). Absence of a row is not the same as OFF. */
    fun hasProviderRow(repoId: String, providerName: String): Boolean =
        providerRow(repoId, providerName) != null

    fun setProviderOn(repoId: String, providerName: String, on: Boolean) {
        // (repo-declared suppression) No write may resurrect a
        // suppressed inner (stale Admin command, old snapshot,
        // expansion race). The plugin's allowed inners carry the
        // ON/OFF instead.
        if (isSuppressedApi(repoId, providerName)) return
        upsertProviderField(repoId, providerName) { it.copy(on = on) }
    }

    /** (v2.1.30 restore consistency) Write ON/OFF keeping an EXISTING
     * decision time instead of stamping now: expanding a restored
     * plugin-name ON row into its per-API rows is not a new user
     * toggle, and stamping import time would let a stale restore
     * outrank a newer explicit OFF made on another device. */
    fun setProviderOnAt(repoId: String, providerName: String, on: Boolean, at: Long) {
        if (isSuppressedApi(repoId, providerName)) return
        if (at <= 0L) {
            setProviderOn(repoId, providerName, on)
            return
        }
        upsertProviderField(repoId, providerName, stampUpdatedAt = false) {
            it.copy(on = on, updatedAt = at)
        }
    }

    /** (v0.2.11) C-10: ON providers as (repoId, name) pairs. Keys are
        "<repoId>|<name>"; a name alone cannot tell two repos apart. */
    /** (v2.1.44 profile isolation) Repos hidden in the ACTIVE
     * profile (added in another profile, or deleted here). Their
     * providers must never count as ON for this profile — search
     * fan-out, tabs and counts all read through here, and none
     * of them filtered hiddenRepos, so another profile's repo
     * was searched from this profile. */
    fun hiddenRepoIds(): Set<String> =
        getSettingStringList("hiddenRepos", emptyList()).toSet()

    fun providerOnPairs(): List<Pair<String, String>> {
        val hidden = hiddenRepoIds()
        return room.providerRows()
            .filter { it.on && it.key.contains("|") }
            .map { it.key.substringBefore("|") to it.key.substringAfter("|") }
            .filter { it.first !in hidden }
            // (repo-declared suppression) Suppressed inners never
            // tab / search / count.
            .filter { !isSuppressedApi(it.first, it.second) }
            // (v2.7.5 Providers lock) Locked: only configured
            // providers are visible/searchable anywhere.
            .filter { adminProviderVisible(it.first, it.second) }
    }

    /** Names of all providers currently ON, across all repos. */
    fun providerOnNames(): Set<String> {
        val hidden = hiddenRepoIds()
        return room.providerRows()
            .filter { it.on }
            .filter {
                !it.key.contains("|") ||
                    it.key.substringBefore("|") !in hidden
            }
            .filter {
                adminProviderVisible(
                    it.key.substringBefore("|", ""),
                    it.key.substringAfter("|", it.key),
                )
            }
            .map { it.key.substringAfter("|", it.key) }
            .toSet()
    }

    fun providerOnCount(): Int {
        val hidden = hiddenRepoIds()
        return room.providerRows().count {
            // (v2.9.0 F5) One count definition everywhere: a real
            // "<repoId>|<name>" ON row, visible in this profile,
            // not health-auto-off. Bare-name legacy rows and
            // autoOff rows inflated this count vs Home/repo cards.
            it.on && !it.autoOff && it.key.contains("|") &&
                it.key.substringBefore("|") !in hidden &&
                adminProviderVisible(
                    it.key.substringBefore("|", ""),
                    it.key.substringAfter("|", it.key),
                )
        }
    }


    /** (v2.1.29 account provider state) Decision timestamps for the
     * backup/cloud snapshot: key -> updatedAt (the moment of the
     * user's explicit ON/OFF toggle). Exported next to provOn so a
     * pull can apply latest-explicit-toggle-wins instead of the old
     * keep-local rule, which could never restore an ON onto a device
     * holding a stale OFF row (owner: ON stays ON, OFF stays OFF,
     * across logout/login). */
    fun providerDecisionMap(): JSONObject {
        val out = JSONObject()
        for (row in room.providerRows()) {
            // (repo-declared suppression) Suppressed keys never
            // seed All-ON/OFF or ride the snapshot provOnAt.
            val rid = row.key.substringBefore("|", "")
            val name = row.key.substringAfter("|", "")
            if (rid.isNotBlank() && name.isNotBlank() &&
                isSuppressedApi(rid, name)
            ) continue
            out.put(row.key, row.updatedAt)
        }
        return out
    }

    /** (v2.1.29 account provider state) Merge imported ON/OFF
     * decisions by timestamp: an incoming decision applies only when
     * it is NEWER than the local row's decision time, so a stale pull
     * can neither resurrect an explicit OFF nor turn off an explicit
     * ON (E-11 lesson). A key with no local row is created with the
     * incoming value (fresh device: the account state applies fully).
     * Snapshots without timestamps (pre-v2.1.29) keep the old
     * keep-local rule for existing rows. Applied rows keep the
     * INCOMING decision time, never import time. Returns applied
     * count. */
    fun mergeProviderDecisions(on: JSONObject?, at: JSONObject?): Int =
        mergeProviderDecisionsApplied(on, at).size

    /** (v2.1.30 restore consistency) Same merge, returning the keys
     * whose decision was applied, so the caller can make the restore
     * REAL: install/load applied-ON plugins that are not on this
     * device yet and unload applied-OFF plugins still loaded. */
    fun mergeProviderDecisionsApplied(on: JSONObject?, at: JSONObject?): List<String> {
        if (on == null) return emptyList()
        val applied = mutableListOf<String>()
        synchronized(mapLock) {
            val keys = on.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.contains("|")) continue
                val incomingOn = on.optBoolean(k, false)
                val incomingAt = at?.optLong(k, 0L) ?: 0L
                // (repo-declared suppression) A suppressed inner
                // never re-enters from a snapshot. Its ON decision
                // transfers to the plugin's allowed inners (the
                // plugin was ON), at the incoming decision time.
                val kRid = k.substringBefore("|", "")
                val kName = k.substringAfter("|", "")
                if (isSuppressedApi(kRid, kName)) {
                    if (incomingOn) {
                        val internal = suppressedInternalFor(kRid, kName)
                        val allowed = internal?.let {
                            allowedApiNames(kRid, it)
                        } ?: emptyList()
                        for (allowedName in allowed) {
                            val aKey = "$kRid|$allowedName"
                            val localAllowed = room.providerRow(aKey)
                            if (localAllowed == null) {
                                room.upsertProvider(
                                    ProviderRow(
                                        aKey, true, false, null, "",
                                        incomingAt,
                                    ),
                                )
                                applied += aKey
                            } else if (incomingAt > localAllowed.updatedAt &&
                                !localAllowed.on
                            ) {
                                room.upsertProvider(
                                    localAllowed.copy(
                                        on = true, updatedAt = incomingAt,
                                    ),
                                )
                                applied += aKey
                            }
                        }
                    }
                    continue
                }
                // (v2.6.4) A snapshot from before a manifest removal
                // must not resurrect a removed provider. A decision
                // NEWER than the removal (provider re-added + toggled
                // on another device) still applies.
                if (isProviderTombstoned(k, incomingAt)) {
                    // Gate is not enough when the LOCAL row is the
                    // stale ON (removal landed via tombstone merge
                    // only): force it OFF at the tombstone time,
                    // unless a local decision newer than the
                    // tombstone proves a re-add + toggle here.
                    val localRow = room.providerRow(k)
                    val tombAt = providerTombstoneAt(k)
                    if (localRow != null && localRow.on &&
                        tombAt >= localRow.updatedAt
                    ) {
                        room.upsertProvider(
                            localRow.copy(on = false, updatedAt = tombAt),
                        )
                        applied += k
                    }
                    continue
                }
                val local = room.providerRow(k)
                when {
                    local == null -> {
                        room.upsertProvider(
                            ProviderRow(k, incomingOn, false, null, "", incomingAt),
                        )
                        applied += k
                    }
                    incomingAt > local.updatedAt -> {
                        room.upsertProvider(
                            local.copy(on = incomingOn, updatedAt = incomingAt),
                        )
                        // Timestamp-only refresh is not a state
                        // change: no plugin load/unload work.
                        if (local.on != incomingOn) applied += k
                    }
                    // Older or untimestamped incoming decision: the
                    // local explicit toggle stands.
                }
            }
        }
        return applied
    }

    /** (v2.1.36 sub-profiles) Apply one profile's provider ON/OFF
     * bundle as the live state: rows in the bundle take its value +
     * decision time; rows absent from the bundle go OFF but keep
     * their decision time (that time belongs to the other profile's
     * bundle and is restored when switching back). Health/autoOff
     * are device bookkeeping and are never touched. Returns keys
     * whose ON/OFF actually changed. */
    fun applyProfileProviderState(on: JSONObject, at: JSONObject): List<String> {
        val changed = mutableListOf<String>()
        synchronized(mapLock) {
            for (row in room.providerRows()) {
                var wantOn = on.optBoolean(row.key, false)
                // (v2.2.0) Absent from this profile's bundle = never
                // decided here: zero the time so another profile's
                // decision cannot force APIs OFF via the mirror.
                var wantAt = if (at.has(row.key)) at.optLong(row.key, 0L) else 0L
                // A tombstoned provider stays OFF even when this
                // profile's bundle still carries it ON from before
                // the removal — the new-row gate below never saw
                // existing rows, so a profile switch resurrected
                // removed providers. A bundle decision NEWER than
                // the tombstone (re-added + toggled) still wins.
                // The OFF decision time is the tombstone time, so
                // the captured bundle/export cannot re-export the
                // stale ON decision.
                // (repo-declared suppression) A suppressed inner
                // stays OFF across profile switches too.
                val rowRid = row.key.substringBefore("|", "")
                val rowName = row.key.substringAfter("|", "")
                if (rowName.isNotBlank() &&
                    isSuppressedApi(rowRid, rowName)
                ) {
                    wantOn = false
                }
                val tombAt = providerTombstoneAt(row.key)
                if (tombAt > 0L && wantAt <= tombAt) {
                    wantOn = false
                    if (wantAt > 0L || on.has(row.key)) {
                        wantAt = maxOf(wantAt, tombAt)
                    }
                }
                if (row.on != wantOn || row.updatedAt != wantAt) {
                    room.upsertProvider(row.copy(on = wantOn, updatedAt = wantAt))
                    if (row.on != wantOn) changed += row.key
                }
            }
            val keys = on.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.contains("|")) continue
                // (v2.6.4) Removed-from-manifest providers stay gone
                // across profile switches too.
                if (isProviderTombstoned(k, at.optLong(k, 0L))) continue
                if (isSuppressedApi(
                        k.substringBefore("|", ""),
                        k.substringAfter("|", ""),
                    )
                ) continue
                if (room.providerRow(k) == null) {
                    room.upsertProvider(
                        ProviderRow(
                            k, on.optBoolean(k, false), false, null, "",
                            at.optLong(k, 0L),
                        ),
                    )
                    if (on.optBoolean(k, false)) changed += k
                }
            }
        }
        return changed
    }

    fun providerOnCount(repoId: String): Int =
        room.providerRows().count {
            it.on && !it.autoOff && it.key.startsWith("$repoId|") &&
                adminProviderVisible(repoId, it.key.substringAfter("|"))
        }

    /** (v2.1.38 profile provider delete) Turn every ON provider of
     * one repo OFF in the live (active profile) rows, stamping the
     * decision time so the OFF syncs as this profile's decision.
     * Rows are kept (not deleted): the other profiles' bundles hold
     * their own ON state and restore it on switch. Returns changed
     * keys so the caller can unload the plugins. */
    fun turnOffRepoProviders(
        repoId: String,
        // (v2.1.44) Profile-bundle repair is not a user toggle:
        // it must not stamp a fresh decision time that could
        // outrank the owning profile's real ON decision.
        stampDecision: Boolean = true,
    ): List<String> {
        val changed = mutableListOf<String>()
        val now = System.currentTimeMillis()
        synchronized(mapLock) {
            for (row in room.providerRows()) {
                if (!row.on || !row.key.startsWith("$repoId|")) continue
                room.upsertProvider(
                    if (stampDecision) row.copy(on = false, updatedAt = now)
                    else row.copy(on = false),
                )
                changed += row.key
            }
        }
        return changed
    }

    /** (v2.1.38 perf) ON counts for EVERY repo in one Room scan.
     *  repos() called providerOnCount(repoId) per repo, and each
     *  call re-queried the whole providers table. */
    fun providerOnCountsByRepo(): Map<String, Int> {
        val out = HashMap<String, Int>()
        val hidden = hiddenRepoIds()
        for (row in room.providerRows()) {
            // (v2.9.0 F5) Same definition as providerOnCount():
            // hidden-repo, locked-out and autoOff rows never
            // counted here, so repo cards disagreed with Home.
            if (!row.on || row.autoOff) continue
            val repoId = row.key.substringBefore("|", "")
            if (repoId.isBlank() || !row.key.contains("|")) continue
            if (repoId in hidden) continue
            if (!adminProviderVisible(repoId, row.key.substringAfter("|"))) continue
            out[repoId] = (out[repoId] ?: 0) + 1
        }
        return out
    }

    fun isProviderAutoOff(repoId: String, providerName: String): Boolean =
        providerRow(repoId, providerName)?.autoOff ?: false

    fun setProviderAutoOff(repoId: String, providerName: String, autoOff: Boolean) {
        // (v2.1.30 restore consistency) autoOff is health
        // bookkeeping, not a user decision: never stamp the
        // decision time (same E-11 rule as health writes), or a
        // health autoOff on a stale ON row exports a fresh
        // provOnAt that outranks an explicit OFF from the account.
        upsertProviderField(repoId, providerName, stampUpdatedAt = false) {
            it.copy(autoOff = autoOff)
        }
    }

    /** (repo-fix-2 OFF-2 closure) Delete one provider row
        ("<repoId>|<name>"). The ON-expansion sites use this instead of
        writing the plugin-name row false: a present row with on=false
        is then unambiguously an explicit OFF written while the plugin
        was unloaded (see ZaynEngine.providerEntries), so the re-read
        mirror can force the plugin's per-API rows OFF when it loads
        again without ever touching a plugin whose ON state was just
        expanded. The single-row DELETE already exists in the DAO
        (ProviderDao.delete); this only exposes it through the store. */
    fun deleteProviderRow(repoId: String, providerName: String) {
        synchronized(mapLock) {
            // (v2.1.44 repo ON auto-OFF fix) EXACT key only. The
            // tolerant resolve deleted a differently-spelled row
            // that was not this name's row at all: after ON
            // expansion re-keyed the plugin row to its MainAPI
            // name ("4KHDHub" -> "4K HDHUB", same normalised
            // form), deleting the plugin-name row tolerantly
            // found and deleted the API's ON row. A stale
            // differently-cased plugin row is re-keyed by the
            // next write for that provider (upsertProviderField),
            // so exact delete loses nothing.
            ZaynDatabase.get(context).providerDao().delete("$repoId|$providerName")
        }
    }

    // ---- provider tombstones: ONE prefs store ----
    // Enforcement (isProviderTombstoned), export (ZaynBackup) and
    // import (readJsonMap/writeJsonMap + mergeProviderTombstones)
    // all read/write this map. Before, export/import went through
    // readJsonMap/writeJsonMap, which fell through to Room for
    // "zayn/removedProviders" — unknown key there: reads empty,
    // writes dropped — so tombstones never travelled and an
    // imported tombstone never enforced. Legacy Room rows (if an
    // older build ever landed any) are max-merged into prefs on
    // first read and persisted, so nothing is lost in the unify.

    /** Epoch-ms value of one tombstone-map entry, tolerating the
     * shapes older writers used: a bare number, {"v": ms}, or
     * {"deletedAt"/"removedAt"/"at": ms}. 0 = no usable stamp. */
    private fun tombstoneStampOf(value: Any?): Long = when (value) {
        is Number -> value.toLong()
        is JSONObject -> listOf("deletedAt", "removedAt", "at", "v")
            .firstNotNullOfOrNull { k ->
                (value.opt(k) as? Number)?.toLong()?.takeIf { it > 0L }
            } ?: 0L
        is String -> value.toLongOrNull() ?: 0L
        else -> 0L
    }

    // isProviderTombstoned runs per provider row in merges /
    // profile applies: cache the parsed map by its raw prefs
    // string (any write changes the raw and invalidates), and
    // do the legacy Room merge once per key per process.
    private val prefsMapCache = HashMap<String, Pair<String?, JSONObject>>()
    private val prefsMapLegacyMerged = mutableSetOf<String>()

    /** Prefs JSON map for [key] (one of PREFS_JSON_MAP_KEYS),
     * max-merged with any legacy Room copy of the same key.
     * The merged result is persisted back to prefs when the
     * legacy copy contributed anything. Caller holds mapLock
     * or accepts the synchronized block inside. */
    private fun prefsJsonMap(key: String): JSONObject = synchronized(mapLock) {
        val raw = prefs.getWrapper(key)
        val cached = prefsMapCache[key]
        if (cached != null && cached.first == raw &&
            key in prefsMapLegacyMerged
        ) {
            return@synchronized JSONObject(cached.second.toString())
        }
        val out = try {
            JSONObject(raw ?: "{}")
        } catch (e: Exception) {
            JSONObject()
        }
        // Normalise stored values to bare epoch-ms numbers.
        val storedKeys = out.keys().asSequence().toList()
        var changed = false
        for (k in storedKeys) {
            val at = tombstoneStampOf(out.opt(k))
            if (at <= 0L) {
                out.remove(k)
                changed = true
            } else if (out.opt(k) !is Number) {
                out.put(k, at)
                changed = true
            }
        }
        // Legacy Room merge: max stamp wins per key.
        if (key !in prefsMapLegacyMerged) {
            try {
                val legacy = room.readJsonMap(key)
                val legacyKeys = legacy.keys()
                while (legacyKeys.hasNext()) {
                    val k = legacyKeys.next()
                    val at = tombstoneStampOf(legacy.opt(k))
                    if (at > out.optLong(k, 0L)) {
                        out.put(k, at)
                        changed = true
                    }
                }
            } catch (e: Exception) {
            }
            prefsMapLegacyMerged += key
        }
        if (changed) prefs.setWrapper(key, out.toString())
        prefsMapCache[key] = prefs.getWrapper(key) to JSONObject(out.toString())
        out
    }

    private fun writePrefsJsonMap(key: String, map: JSONObject) {
        synchronized(mapLock) {
            val out = JSONObject()
            val keys = map.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val at = tombstoneStampOf(map.opt(k))
                if (k.isNotBlank() && at > 0L) out.put(k, at)
            }
            prefs.setWrapper(key, out.toString())
        }
    }

    /** The unified removed-provider tombstones:
     * "<repoId>|<name>" / "<repoId>|@<internalName>" -> removedAt.
     * This is the map export carries as "provTombstones". */
    fun providerTombstones(): JSONObject = prefsJsonMap(KEY_REMOVED_PROVIDERS)

    /** Removal time for [key], or 0 when not tombstoned. */
    fun providerTombstoneAt(key: String): Long =
        providerTombstones().optLong(key, 0L)

    /** Max-wins merge of imported tombstones into the unified
     * prefs store (the import half of the unify; readJsonMap /
     * writeJsonMap on "zayn/removedProviders" land here too).
     * Returns how many entries were added/raised. */
    fun mergeProviderTombstones(incoming: JSONObject?): Int {
        if (incoming == null || incoming.length() == 0) return 0
        synchronized(mapLock) {
            val local = providerTombstones()
            var changed = 0
            val keys = incoming.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.contains("|")) continue
                val at = tombstoneStampOf(incoming.opt(k))
                if (at > local.optLong(k, 0L)) {
                    local.put(k, at)
                    changed++
                }
            }
            if (changed > 0) {
                prefs.setWrapper(KEY_REMOVED_PROVIDERS, local.toString())
            }
            return changed
        }
    }

    /** (v2.6.4 removed-provider reconcile) Record tombstones for
        provider keys a successful manifest no longer lists, so an
        older cloud/profile snapshot cannot resurrect them. */
    fun tombstoneProviderKeys(keys: Collection<String>) {
        if (keys.isEmpty()) return
        synchronized(mapLock) {
            val obj = providerTombstones()
            val now = System.currentTimeMillis()
            for (k in keys) {
                if (k.isNotBlank() && now > obj.optLong(k, 0L)) obj.put(k, now)
            }
            prefs.setWrapper(KEY_REMOVED_PROVIDERS, obj.toString())
        }
    }

    /** (v2.6.4) Manifest lists these keys again: drop tombstones. */
    fun clearProviderTombstones(keys: Collection<String>) {
        if (keys.isEmpty()) return
        synchronized(mapLock) {
            val obj = providerTombstones()
            var changed = false
            for (k in keys) if (obj.has(k)) { obj.remove(k); changed = true }
            if (changed) prefs.setWrapper(KEY_REMOVED_PROVIDERS, obj.toString())
        }
    }

    /** True when [key] was removed from its repo manifest at/after
        [incomingAt] (0 = untimestamped snapshot: tombstone wins). */
    fun isProviderTombstoned(key: String, incomingAt: Long): Boolean {
        val removedAt = providerTombstoneAt(key)
        return removedAt > 0L && incomingAt <= removedAt
    }


    /** (v2.10.1 export tombstone scrub) Repo-deletion
     * tombstones keyed by canonical repo id: a deleted repo's
     * provider rows must not ride the snapshot / a profile
     * bundle either — the export filtered the repo row itself
     * but its ON keys still exported, and the admin view (and
     * the importing device) resurrected its providers. */
    fun repoTombstoneRids(): Map<String, Long> {
        val raw = readJsonMap(KEY_REPO_TOMBSTONES)
        if (raw.length() == 0) return emptyMap()
        val out = mutableMapOf<String, Long>()
        for (k in raw.keys().asSequence().toList()) {
            val at = raw.optLong(k, 0L)
            if (at <= 0L) continue
            val canonical = RepositoryManager.canonicalRepoUrl(k)
            val hex = MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val rid = "repo-" + hex.take(16)
            if (at > (out[rid] ?: 0L)) out[rid] = at
        }
        return out
    }

    /** Tombstone time applying to one provider key: its own
     * removed-provider tombstone, or its repo's deletion
     * tombstone, whichever is newer. */
    private fun tombstoneAtForKey(
        key: String,
        providerTombstones: JSONObject,
        repoRids: Map<String, Long>,
    ): Long {
        val own = providerTombstones.optLong(key, 0L)
        val rid = key.substringBefore("|", "")
        val repo = if (rid.isBlank()) 0L else repoRids[rid] ?: 0L
        return maxOf(own, repo)
    }

    // ---- tombstone scrub helpers (export / bundle hygiene) ----
    // A key is scrubbed when a tombstone exists at/after its
    // decision time in [atMap] (missing decision = 0 = scrub).
    // A decision NEWER than the tombstone is a re-add + toggle
    // and is always kept.

    /** Remove tombstoned entries from [provOn] and/or [provOnAt]
     * in place. Returns entries removed. */
    fun scrubTombstonedProviderMaps(
        provOn: JSONObject?,
        provOnAt: JSONObject?,
    ): Int {
        if (provOn == null && provOnAt == null) return 0
        val tombstones = providerTombstones()
        val repoRids = repoTombstoneRids()
        var removed = 0
        for (map in listOfNotNull(provOn, provOnAt)) {
            val keys = map.keys().asSequence().toList()
            for (k in keys) {
                // (repo-declared suppression) Suppressed inners
                // never ride a snapshot/bundle, whatever their
                // decision time.
                if (isSuppressedProviderKey(k)) {
                    map.remove(k)
                    removed++
                    continue
                }
                val tombAt = tombstoneAtForKey(k, tombstones, repoRids)
                if (tombAt <= 0L) continue
                val decisionAt = provOnAt?.optLong(k, 0L) ?: 0L
                if (decisionAt <= tombAt) {
                    map.remove(k)
                    removed++
                }
            }
        }
        return removed
    }

    /** [order] without tombstoned provider keys (decision times
     * from [atMap] when given). Non-provider entries are kept. */
    fun scrubTombstonedProviderOrder(
        order: JSONArray?,
        atMap: JSONObject? = null,
    ): JSONArray {
        val out = JSONArray()
        if (order == null) return out
        val tombstones = providerTombstones()
        val repoRids = repoTombstoneRids()
        for (i in 0 until order.length()) {
            val k = order.str(i)
            if (k.isBlank()) continue
            if (isSuppressedProviderKey(k)) continue
            val tombAt = tombstoneAtForKey(k, tombstones, repoRids)
            val decisionAt = atMap?.optLong(k, 0L) ?: 0L
            if (tombAt > 0L && decisionAt <= tombAt) continue
            out.put(k)
        }
        return out
    }

    /** [saved] provider key, or "" when it is tombstoned. */
    fun scrubTombstonedSavedProvider(
        saved: String,
        atMap: JSONObject? = null,
    ): String {
        if (saved.isBlank()) return saved
        if (isSuppressedProviderKey(saved)) return ""
        val tombAt = tombstoneAtForKey(
            saved, providerTombstones(), repoTombstoneRids(),
        )
        val decisionAt = atMap?.optLong(saved, 0L) ?: 0L
        return if (tombAt > 0L && decisionAt <= tombAt) "" else saved
    }

    /** Scrub tombstoned provider keys out of a settings object
     * in place: providerOrder, savedProvider, providerPin keys
     * and the admin-config mirror (providerConfigKeys).
     * Returns entries removed/cleared. */
    fun scrubTombstonedProviderSettings(
        settings: JSONObject?,
        atMap: JSONObject? = null,
    ): Int {
        if (settings == null) return 0
        var removed = 0
        val order = settings.optJSONArray("providerOrder")
        if (order != null) {
            val kept = scrubTombstonedProviderOrder(order, atMap)
            removed += order.length() - kept.length()
            settings.put("providerOrder", kept)
        }
        val saved = settings.str("savedProvider", "")
        if (saved.isNotBlank() &&
            scrubTombstonedSavedProvider(saved, atMap).isBlank()
        ) {
            settings.put("savedProvider", "")
            removed++
        }
        val configKeys = settings.optJSONArray("providerConfigKeys")
        if (configKeys != null) {
            val kept = scrubTombstonedProviderOrder(configKeys, atMap)
            removed += configKeys.length() - kept.length()
            settings.put("providerConfigKeys", kept)
        }
        val pin = settings.optJSONObject("providerPin")
        if (pin != null) {
            val tombstones = providerTombstones()
            val repoRids = repoTombstoneRids()
            for (k in pin.keys().asSequence().toList()) {
                if (isSuppressedProviderKey(k)) {
                    pin.remove(k)
                    removed++
                    continue
                }
                val tombAt = tombstoneAtForKey(k, tombstones, repoRids)
                val decisionAt = atMap?.optLong(k, 0L) ?: 0L
                if (tombAt > 0L && decisionAt <= tombAt) {
                    pin.remove(k)
                    removed++
                }
            }
        }
        return removed
    }

    // ---- purge helpers (live state + admin config) ----
    // Profile-bundle halves live in ZaynProfiles
    // (purgeProviderKeysFromBundles / purgeRepoFromBundles);
    // a full purge calls both. These helpers never tombstone
    // unless asked: a plain repo delete must not block a later
    // re-add, while a manifest removal must (tombstone = true).

    /** Remove [keys] from the admin provider configuration of
     * EVERY account entry (the lock map is per-account; a
     * removed provider must not stay visible under any of
     * them), bumping configAt so the change syncs, and mirror
     * the signed-in account into settings. Returns accounts
     * changed. */
    fun purgeProviderKeysFromAdminConfig(keys: Collection<String>): Int {
        val doomed = keys.filter { it.isNotBlank() }.toSet()
        if (doomed.isEmpty()) return 0
        var accountsChanged = 0
        synchronized(sharedMapLock) {
            val map = adminLockMap()
            val emails = map.keys().asSequence().toList()
            for (email in emails) {
                val entry = map.optJSONObject(email) ?: continue
                val arr = entry.optJSONArray("keys") ?: continue
                val kept = (0 until arr.length()).map { arr.str(it) }
                    .filter { it.isNotBlank() && it !in doomed }
                if (kept.size != arr.length()) {
                    entry.put("keys", JSONArray(kept))
                    entry.put("configAt", System.currentTimeMillis())
                    accountsChanged++
                }
            }
            if (accountsChanged > 0) {
                prefs.setWrapper("zayn/adminLock", map.toString())
                lockSnapAt = 0L
            }
        }
        if (accountsChanged > 0) mirrorProviderConfigSettings(currentCloudEmail())
        // Settings mirror may carry the keys even with no lock
        // entry (fresh device snapshot): scrub it directly too.
        val mirror = getSettingStringList("providerConfigKeys", emptyList())
        val keptMirror = mirror.filter { it !in doomed }
        if (keptMirror != mirror) {
            setSetting("providerConfigKeys", JSONArray(keptMirror))
        }
        return accountsChanged
    }

    /** Remove one repo (its repo record + every provider key)
     * from the admin configuration of EVERY account entry.
     * forgetAdminRepo(email, repoId) remains the single-account
     * form. Returns accounts changed. */
    fun purgeRepoFromAdminConfig(repoId: String): Int {
        if (repoId.isBlank()) return 0
        var accountsChanged = 0
        synchronized(sharedMapLock) {
            val map = adminLockMap()
            val emails = map.keys().asSequence().toList()
            for (email in emails) {
                val entry = map.optJSONObject(email) ?: continue
                var changed = false
                val repos = entry.optJSONArray("repos")
                if (repos != null) {
                    val kept = (0 until repos.length()).map { repos.str(it) }
                        .filter { it.isNotBlank() && it != repoId }
                    if (kept.size != repos.length()) {
                        entry.put("repos", JSONArray(kept))
                        changed = true
                    }
                }
                val keys = entry.optJSONArray("keys")
                if (keys != null) {
                    val kept = (0 until keys.length()).map { keys.str(it) }
                        .filter { it.isNotBlank() && !it.startsWith("$repoId|") }
                    if (kept.size != keys.length()) {
                        entry.put("keys", JSONArray(kept))
                        changed = true
                    }
                }
                if (changed) {
                    entry.put("configAt", System.currentTimeMillis())
                    accountsChanged++
                }
            }
            if (accountsChanged > 0) {
                prefs.setWrapper("zayn/adminLock", map.toString())
                lockSnapAt = 0L
            }
        }
        if (accountsChanged > 0) mirrorProviderConfigSettings(currentCloudEmail())
        val mirrorKeys = getSettingStringList("providerConfigKeys", emptyList())
        val keptKeys = mirrorKeys.filter { !it.startsWith("$repoId|") }
        if (keptKeys != mirrorKeys) {
            setSetting("providerConfigKeys", JSONArray(keptKeys))
        }
        val mirrorRepos = getSettingStringList("providerConfigRepos", emptyList())
        val keptRepos = mirrorRepos.filter { it != repoId }
        if (keptRepos != mirrorRepos) {
            setSetting("providerConfigRepos", JSONArray(keptRepos))
        }
        return accountsChanged
    }

    /** Purge provider [keys] ("<repoId>|<name>", "@<internal>"
     * forms accepted) from live state: Room rows deleted,
     * providerOrder/savedProvider/providerPin scrubbed, admin
     * config purged for every account, remembered API names
     * forgotten for "@" keys. With [tombstone] the keys are
     * also tombstoned so snapshots cannot resurrect them.
     * Returns keys that had a live row or were ON. Profile
     * bundles are ZaynProfiles' half — call
     * purgeProviderKeysFromBundles with the same keys. */
    fun purgeProviderKeys(
        keys: Collection<String>,
        tombstone: Boolean = false,
    ): List<String> {
        val doomed = keys.filter { it.contains("|") }.toSet()
        if (doomed.isEmpty()) return emptyList()
        if (tombstone) tombstoneProviderKeys(doomed)
        val hadRow = mutableListOf<String>()
        synchronized(mapLock) {
            for (k in doomed) {
                if (room.providerRow(k) != null) hadRow += k
                ZaynDatabase.get(context).providerDao().delete(k)
            }
        }
        val order = getSettingStringList("providerOrder", emptyList())
        val keptOrder = order.filter { it !in doomed }
        if (keptOrder != order) setSetting("providerOrder", JSONArray(keptOrder))
        if (getSettingString("savedProvider", "") in doomed) {
            setSetting("savedProvider", "")
        }
        for (k in doomed) {
            val name = k.substringAfter("|")
            if (name.startsWith("@")) {
                forgetProviderApiNames(k.substringBefore("|"), name.removePrefix("@"))
            }
        }
        purgeProviderKeysFromAdminConfig(doomed)
        return hadRow
    }

    /** Purge every provider of [repoId] from live state + admin
     * config (rows, order, saved, API names, config keys/repos).
     * Global-delete helper only — a per-profile repo delete is
     * hiddenRepos, never this. hiddenRepos itself is left
     * alone so profile isolation survives a later re-add.
     * Returns live provider keys removed. Bundles:
     * ZaynProfiles.purgeRepoFromBundles. */
    fun purgeRepoProviderState(repoId: String): List<String> {
        if (repoId.isBlank()) return emptyList()
        val removed = synchronized(mapLock) {
            val keys = room.providerRows()
                .map { it.key }
                .filter { it.startsWith("$repoId|") }
            room.deleteProvidersForRepo(repoId)
            keys
        }
        val order = getSettingStringList("providerOrder", emptyList())
        val keptOrder = order.filter { !it.startsWith("$repoId|") }
        if (keptOrder != order) setSetting("providerOrder", JSONArray(keptOrder))
        if (getSettingString("savedProvider", "").startsWith("$repoId|")) {
            setSetting("savedProvider", "")
        }
        // Remembered API names for the repo (clearRepoState's
        // other half, without deleting rows twice).
        synchronized(mapLock) {
            val obj = JSONObject(apiNamesObject().toString())
            val doomed = obj.keys().asSequence()
                .filter { it.startsWith("$repoId|") }.toList()
            if (doomed.isNotEmpty()) {
                doomed.forEach { obj.remove(it) }
                prefs.setWrapper(KEY_PROVIDER_API_NAMES, obj.toString())
                apiNamesCacheRaw = null
                apiNamesCacheObj = null
            }
        }
        purgeRepoFromAdminConfig(repoId)
        clearDeclaredApiNamesForRepo(repoId)
        return removed
    }

    /** (v2.6.4) Forget remembered MainAPI names of a removed plugin. */
    fun forgetProviderApiNames(repoId: String, internalName: String) {
        // (repo-declared suppression) A removed plugin's
        // declaration goes with its remembered names.
        forgetDeclaredApiNames(repoId, internalName)
        synchronized(mapLock) {
            val obj = JSONObject(apiNamesObject().toString())
            if (obj.has("$repoId|$internalName")) {
                obj.remove("$repoId|$internalName")
                prefs.setWrapper(KEY_PROVIDER_API_NAMES, obj.toString())
                apiNamesCacheRaw = null
                apiNamesCacheObj = null
            }
        }
    }

    /** (plugin-auto round) Persisted auto-update state object. */
    fun pluginAutoState(): JSONObject = try {
        JSONObject(prefs.getWrapper(KEY_PLUGIN_AUTO) ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    fun savePluginAutoState(state: JSONObject) {
        synchronized(mapLock) {
            prefs.setWrapper(KEY_PLUGIN_AUTO, state.toString())
        }
    }

    /** (repo-fix-2 OFF-2 closure) Last-known MainAPI names for one
        plugin, remembered while it was loaded. The manifest /
        last-good wrappers carry no per-API names (SitePlugin has no
        such field — verified against the live plugins.json), so an OFF
        on a collapsed (unloaded) row can only resolve its per-API
        rows from this map. Empty when the plugin never loaded under
        this build — the providerEntries mirror is the backstop then. */
    // (v2.1.29 E-53) Parsed apiNames cache, invalidated by raw change.
    @Volatile private var apiNamesCacheRaw: String? = null
    @Volatile private var apiNamesCacheObj: JSONObject? = null

    private fun apiNamesObject(): JSONObject {
        val raw = prefs.getWrapper(KEY_PROVIDER_API_NAMES) ?: return JSONObject()
        if (raw == apiNamesCacheRaw) apiNamesCacheObj?.let { return it }
        val obj = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
        apiNamesCacheRaw = raw
        apiNamesCacheObj = obj
        return obj
    }

    fun providerApiNames(repoId: String, internalName: String): List<String> {
        val arr = apiNamesObject().optJSONArray("$repoId|$internalName") ?: return emptyList()
        val names = (0 until arr.length()).map { arr.str(it) }.filter { it.isNotBlank() }
        // (repo-declared suppression) Remembered names from before
        // the declaration (or merged from an old snapshot) must
        // never resurface a suppressed inner.
        return filterDeclaredApiNames(repoId, internalName, names)
    }

    // ---- (repo-declared inner suppression) ----
    // A repo manifest entry may declare apiNames (whitelist: the
    // only MainAPI names that may show) and/or hiddenApiNames
    // (denylist: names that must never show, e.g. a broken
    // inner). Live example: 9kMovies apiNames=["9kMovies Info"]
    // suppresses its "9kMovies Org" inner; the plugin itself,
    // its ON/OFF and its order slot stay. Absent/empty = the
    // plugin is unrestricted, exactly as before this mechanism.

    private fun declaredObject(): JSONObject = try {
        prefs.getWrapper(KEY_DECLARED_API_NAMES)?.let { JSONObject(it) }
            ?: JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    private fun suppressedObject(): JSONObject = try {
        prefs.getWrapper(KEY_SUPPRESSED_API_NAMES)?.let { JSONObject(it) }
            ?: JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    // Read caches keyed by the raw prefs string: isSuppressedApi
    // runs per provider row on Home/search/count paths and must
    // not re-parse JSON per row. Any write changes the raw
    // string, so the cache can never go stale.
    @Volatile private var declaredCacheRaw: String? = null
    @Volatile private var declaredCache: Map<String, Pair<List<String>, List<String>>> =
        emptyMap()
    @Volatile private var suppressedCacheRaw: String? = null
    @Volatile private var suppressedCache: Map<String, String> = emptyMap()

    private fun declaredCached(): Map<String, Pair<List<String>, List<String>>> {
        val raw = prefs.getWrapper(KEY_DECLARED_API_NAMES)
        if (raw == declaredCacheRaw) return declaredCache
        val obj = try {
            raw?.let { JSONObject(it) } ?: JSONObject()
        } catch (e: Exception) {
            JSONObject()
        }
        val map = mutableMapOf<String, Pair<List<String>, List<String>>>()
        for (k in obj.keys().asSequence()) {
            val entry = obj.optJSONObject(k) ?: continue
            map[k] = nameListOf(entry.optJSONArray("allowed")) to
                nameListOf(entry.optJSONArray("hidden"))
        }
        declaredCacheRaw = raw
        declaredCache = map
        return map
    }

    private fun suppressedCached(): Map<String, String> {
        val raw = prefs.getWrapper(KEY_SUPPRESSED_API_NAMES)
        if (raw == suppressedCacheRaw) return suppressedCache
        val obj = try {
            raw?.let { JSONObject(it) } ?: JSONObject()
        } catch (e: Exception) {
            JSONObject()
        }
        val map = mutableMapOf<String, String>()
        for (k in obj.keys().asSequence()) {
            obj.optString(k).takeIf { it.isNotBlank() }?.let { map[k] = it }
        }
        suppressedCacheRaw = raw
        suppressedCache = map
        return map
    }

    private fun nameListOf(arr: JSONArray?): List<String> =
        if (arr == null) emptyList()
        else (0 until arr.length()).map { arr.str(it).trim() }
            .filter { it.isNotBlank() }.distinct()

    /** Repo-declared whitelist for one plugin (empty = none). */
    fun allowedApiNames(repoId: String, internalName: String): List<String> =
        declaredCached()["$repoId|$internalName"]?.first ?: emptyList()

    /** Repo-declared denylist for one plugin (empty = none). */
    fun hiddenApiNames(repoId: String, internalName: String): List<String> =
        declaredCached()["$repoId|$internalName"]?.second ?: emptyList()

    fun hasDeclaredApiNames(repoId: String, internalName: String): Boolean =
        allowedApiNames(repoId, internalName).isNotEmpty() ||
            hiddenApiNames(repoId, internalName).isNotEmpty()

    /** Whole declared map for snapshot export. */
    fun declaredApiNamesMap(): JSONObject = declaredObject()

    /**
     * Record one plugin's repo declaration. Both lists empty =
     * the repo no longer restricts this plugin: the declaration
     * and its learned suppressed set are cleared, so a repo that
     * removes the metadata gets its inners back on the next
     * manifest read. Returns true when anything changed.
     */
    fun setDeclaredApiNames(
        repoId: String,
        internalName: String,
        allowed: List<String>,
        hidden: List<String>,
    ): Boolean {
        if (repoId.isBlank() || internalName.isBlank()) return false
        val cleanAllowed = allowed.map { it.trim() }
            .filter { it.isNotBlank() }.distinct()
        val cleanHidden = hidden.map { it.trim() }
            .filter { it.isNotBlank() }.distinct()
        synchronized(mapLock) {
            val obj = declaredObject()
            val key = "$repoId|$internalName"
            val cur = obj.optJSONObject(key)
            val curAllowed = nameListOf(cur?.optJSONArray("allowed"))
            val curHidden = nameListOf(cur?.optJSONArray("hidden"))
            if (curAllowed == cleanAllowed && curHidden == cleanHidden) {
                return false
            }
            if (cleanAllowed.isEmpty() && cleanHidden.isEmpty()) {
                obj.remove(key)
            } else {
                obj.put(
                    key,
                    JSONObject()
                        .put("allowed", JSONArray(cleanAllowed))
                        .put("hidden", JSONArray(cleanHidden)),
                )
            }
            prefs.setWrapper(KEY_DECLARED_API_NAMES, obj.toString())
            // (TEST-A oscillation fix) Any declaration change
            // clears the learned suppressed set; the next filter
            // relearns it under the new declaration. Learning
            // itself is add-only (below), so subset reads can
            // never shrink/flip the set or rewrite prefs.
            clearSuppressedApiNamesLocked(repoId, internalName)
            return true
        }
    }

    /** Merge declared metadata from a snapshot (fresh device:
     * suppress before the first manifest fetch). Local entries
     * win — a manifest read is fresher than any snapshot, and a
     * stale snapshot must not re-impose a restriction the repo
     * has since lifted on this device. */
    fun mergeDeclaredApiNames(incoming: JSONObject?): Int {
        if (incoming == null || incoming.length() == 0) return 0
        var merged = 0
        synchronized(mapLock) {
            val obj = declaredObject()
            for (k in incoming.keys().asSequence().toList()) {
                if (!k.contains("|") || obj.has(k)) continue
                val entry = incoming.optJSONObject(k) ?: continue
                val allowed = nameListOf(entry.optJSONArray("allowed"))
                val hidden = nameListOf(entry.optJSONArray("hidden"))
                if (allowed.isEmpty() && hidden.isEmpty()) continue
                obj.put(
                    k,
                    JSONObject()
                        .put("allowed", JSONArray(allowed))
                        .put("hidden", JSONArray(hidden)),
                )
                merged++
            }
            if (merged > 0) {
                prefs.setWrapper(KEY_DECLARED_API_NAMES, obj.toString())
            }
        }
        return merged
    }

    /**
     * Learn suppressed names of one plugin. (TEST-A oscillation
     * fix) ADD-ONLY / monotonic: callers pass whatever subset
     * they hold (remembered kept-only names, snapshot maps), so
     * a subset must never shrink the learned set — the old
     * replace semantics deleted learned entries on every
     * kept-only read and re-added them on the next full read,
     * rewriting prefs each catalog pass. Shrinking happens
     * only on declaration/lifecycle change via
     * [clearSuppressedApiNamesLocked]. No write when unchanged;
     * another plugin's ownership of the same name is kept.
     */
    fun recordSuppressedApiNames(
        repoId: String,
        internalName: String,
        suppressed: List<String>,
    ) {
        if (suppressed.isEmpty()) return
        synchronized(mapLock) {
            recordSuppressedApiNamesLocked(repoId, internalName, suppressed)
        }
    }

    private fun recordSuppressedApiNamesLocked(
        repoId: String,
        internalName: String,
        suppressed: List<String>,
    ) {
        val obj = suppressedObject()
        var changed = false
        for (name in suppressed) {
            val clean = name.trim()
            if (clean.isBlank()) continue
            val k = "$repoId|$clean"
            if (!obj.has(k)) {
                obj.put(k, internalName)
                changed = true
            }
        }
        if (changed) {
            prefs.setWrapper(KEY_SUPPRESSED_API_NAMES, obj.toString())
        }
    }

    /** Explicit shrink: declaration/lifecycle change only. */
    private fun clearSuppressedApiNamesLocked(
        repoId: String,
        internalName: String,
    ) {
        val obj = suppressedObject()
        var changed = false
        for (k in obj.keys().asSequence().toList()) {
            if (k.startsWith("$repoId|") &&
                obj.optString(k) == internalName
            ) {
                obj.remove(k)
                changed = true
            }
        }
        if (changed) {
            prefs.setWrapper(KEY_SUPPRESSED_API_NAMES, obj.toString())
        }
    }

    /** Internal name of the plugin that owns a suppressed API. */
    fun suppressedInternalFor(repoId: String, name: String): String? =
        suppressedCached()["$repoId|$name"]

    /**
     * Is this (repoId, apiName) suppressed by repo metadata?
     * True when it was learned concrete (loaded/remembered names
     * minus the declaration) or when a denylist names it
     * directly. A whitelist alone cannot condemn a name whose
     * owning plugin is unknown — that name is learned the first
     * time the plugin's names are seen.
     */
    fun isSuppressedApi(repoId: String, name: String): Boolean {
        if (repoId.isBlank() || name.isBlank()) return false
        if (suppressedCached().containsKey("$repoId|$name")) return true
        for ((k, lists) in declaredCached()) {
            if (!k.startsWith("$repoId|")) continue
            if (name in lists.second) return true
        }
        return false
    }

    /** Any-repo variant for legacy global-pool callers. */
    fun isSuppressedApiName(name: String): Boolean {
        if (name.isBlank()) return false
        for (k in suppressedCached().keys) {
            if (k.substringAfter("|", "") == name) return true
        }
        for ((_, lists) in declaredCached()) {
            if (name in lists.second) return true
        }
        return false
    }

    /** "<repoId>|<name>" key form of [isSuppressedApi]. */
    fun isSuppressedProviderKey(key: String): Boolean {
        val rid = key.substringBefore("|", "")
        val name = key.substringAfter("|", "")
        return rid.isNotBlank() && name.isNotBlank() &&
            isSuppressedApi(rid, name)
    }

    /**
     * Apply one plugin's declaration to its known API names.
     * Fail-open guards, so a repo typo can never make a working
     * provider vanish: a whitelist matching NONE of the known
     * names is ignored, and suppression that would leave zero
     * APIs is ignored. The suppressed remainder is learned into
     * [KEY_SUPPRESSED_API_NAMES] for (repoId, name)-only paths.
     */
    fun filterDeclaredApiNames(
        repoId: String,
        internalName: String,
        names: List<String>,
    ): List<String> {
        val clean = names.map { it.trim() }
            .filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return clean
        val allowed = allowedApiNames(repoId, internalName)
        val hidden = hiddenApiNames(repoId, internalName)
        if (allowed.isEmpty() && hidden.isEmpty()) return clean
        var kept = clean
        if (allowed.isNotEmpty() && clean.any { it in allowed }) {
            kept = kept.filter { it in allowed }
        }
        if (hidden.isNotEmpty()) {
            kept = kept.filter { it !in hidden }
        }
        if (kept.isEmpty()) return clean
        recordSuppressedApiNames(repoId, internalName, clean - kept.toSet())
        return kept
    }

    /** Drop one plugin's declaration + learned suppressed set. */
    fun forgetDeclaredApiNames(repoId: String, internalName: String) {
        synchronized(mapLock) {
            val obj = declaredObject()
            if (obj.has("$repoId|$internalName")) {
                obj.remove("$repoId|$internalName")
                prefs.setWrapper(KEY_DECLARED_API_NAMES, obj.toString())
            }
            clearSuppressedApiNamesLocked(repoId, internalName)
        }
    }

    /** Drop every declaration of one repo (repo removed). */
    fun clearDeclaredApiNamesForRepo(repoId: String) {
        synchronized(mapLock) {
            val declared = declaredObject()
            var changed = false
            for (k in declared.keys().asSequence().toList()) {
                if (k.startsWith("$repoId|")) {
                    declared.remove(k)
                    changed = true
                }
            }
            if (changed) {
                prefs.setWrapper(KEY_DECLARED_API_NAMES, declared.toString())
            }
            val suppressed = suppressedObject()
            changed = false
            for (k in suppressed.keys().asSequence().toList()) {
                if (k.startsWith("$repoId|")) {
                    suppressed.remove(k)
                    changed = true
                }
            }
            if (changed) {
                prefs.setWrapper(KEY_SUPPRESSED_API_NAMES, suppressed.toString())
            }
        }
    }

    /** Re-key declarations + suppressed set on identity fold. */
    fun rekeyDeclaredApiNames(oldRepoId: String, newRepoId: String) {
        if (oldRepoId == newRepoId) return
        synchronized(mapLock) {
            val declared = declaredObject()
            var changed = false
            for (k in declared.keys().asSequence().toList()) {
                if (!k.startsWith("$oldRepoId|")) continue
                val nk = "$newRepoId|" + k.substringAfter("|")
                if (!declared.has(nk)) declared.put(nk, declared.opt(k))
                declared.remove(k)
                changed = true
            }
            if (changed) {
                prefs.setWrapper(KEY_DECLARED_API_NAMES, declared.toString())
            }
            val suppressed = suppressedObject()
            changed = false
            for (k in suppressed.keys().asSequence().toList()) {
                if (!k.startsWith("$oldRepoId|")) continue
                val nk = "$newRepoId|" + k.substringAfter("|")
                if (!suppressed.has(nk)) suppressed.put(nk, suppressed.opt(k))
                suppressed.remove(k)
                changed = true
            }
            if (changed) {
                prefs.setWrapper(KEY_SUPPRESSED_API_NAMES, suppressed.toString())
            }
        }
    }

    /** (v2.1.29 E-06) Whole remembered-names map for backup export.
     * (repo-declared suppression) Filtered per plugin, so the
     * snapshot / Admin collapse never carries a suppressed inner
     * (provider count stays one row per plugin). */
    fun providerApiNamesMap(): JSONObject {
        val out = JSONObject(apiNamesObject().toString())
        for (k in out.keys().asSequence().toList()) {
            val rid = k.substringBefore("|", "")
            val internal = k.substringAfter("|", "")
            if (rid.isBlank() || internal.isBlank()) continue
            val kept = filterDeclaredApiNames(
                rid, internal, nameListOf(out.optJSONArray(k)),
            )
            if (kept.isEmpty()) out.remove(k)
            else out.put(k, JSONArray(kept))
        }
        return out
    }

    /** (v2.1.29 E-06) Merge imported remembered names (union per key). */
    fun mergeProviderApiNames(incoming: JSONObject?): Int {
        if (incoming == null) return 0
        var merged = 0
        synchronized(mapLock) {
            val obj = JSONObject(apiNamesObject().toString())
            val keys = incoming.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                // (v2.6.4) Removed plugin's remembered names stay gone.
                val tombKey = k.substringBefore("|") + "|@" + k.substringAfter("|", "")
                if (isProviderTombstoned(tombKey, 0L)) continue
                val inc = incoming.optJSONArray(k) ?: continue
                val names = LinkedHashSet<String>()
                obj.optJSONArray(k)?.let { cur ->
                    for (i in 0 until cur.length()) cur.str(i).takeIf { it.isNotBlank() }?.let { names += it }
                }
                for (i in 0 until inc.length()) inc.str(i).takeIf { it.isNotBlank() }?.let { names += it }
                // (repo-declared suppression) An old snapshot's
                // remembered names must not resurrect a suppressed
                // inner on this device.
                val kept = filterDeclaredApiNames(
                    k.substringBefore("|", ""),
                    k.substringAfter("|", ""),
                    names.toList(),
                )
                if (kept.isNotEmpty()) {
                    obj.put(k, JSONArray(kept))
                    merged++
                } else if (obj.has(k)) {
                    obj.remove(k)
                    merged++
                }
            }
            if (merged > 0) {
                prefs.setWrapper(KEY_PROVIDER_API_NAMES, obj.toString())
                apiNamesCacheRaw = null
                apiNamesCacheObj = null
            }
        }
        return merged
    }

    /** (v2.1.29 E-53) All provider rows in one query, keyed by row key. */
    fun providerRowsByKey(): Map<String, ProviderRow> =
        room.providerRows().associateBy { it.key }

    /** Remember a plugin's MainAPI names (call while it is loaded).
        No-op when the stored names already match, so the frequent
        providerEntries re-reads do not rewrite prefs every time. */
    fun rememberProviderApiNames(repoId: String, internalName: String, apiNames: List<String>) {
        if (apiNames.isEmpty()) return
        // (repo-declared suppression) Only declared-allowed names
        // are ever remembered; the suppressed remainder is learned
        // by filterDeclaredApiNames for (repoId, name)-only paths.
        val keptNames = filterDeclaredApiNames(repoId, internalName, apiNames)
        if (keptNames.isEmpty()) return
        val key = "$repoId|$internalName"
        synchronized(mapLock) {
            val raw = prefs.getWrapper(KEY_PROVIDER_API_NAMES)
            val obj = try {
                if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
            } catch (e: Exception) {
                JSONObject()
            }
            val current = obj.optJSONArray(key)?.let { arr ->
                (0 until arr.length()).map { arr.str(it) }
            } ?: emptyList()
            if (current.toSet() == keptNames.toSet()) return
            obj.put(key, JSONArray(keptNames))
            prefs.setWrapper(KEY_PROVIDER_API_NAMES, obj.toString())
        }
    }

    /** Last health probe result for a provider ("ok" / "fail"), or null. */
    fun providerHealth(repoId: String, providerName: String): String? =
        providerRow(repoId, providerName)?.health

    fun setProviderHealth(repoId: String, providerName: String, health: String) {
        upsertProviderField(repoId, providerName, stampUpdatedAt = false) { it.copy(health = health) }
    }

    /**
     * (v1.0.17 P15-01) Per-provider Part H health record: the 8 fields
     * (load / dataValidation / linkResolution / streamValidation /
     * playerPrep / playback / lastError / lastSuccessAtMs) + lastStage +
     * summary + updatedAtMs, as one JSON object per provider. Updated
     * field-by-field (merge); the one-word summary in the provider row
     * stays the compatibility summary. Persisted in Room, so the
     * record survives an app restart.
     */
    fun providerHealthDetail(repoId: String, providerName: String): JSONObject? {
        val raw = providerRow(repoId, providerName)?.healthDetail ?: return null
        if (raw.isBlank()) return null
        return try {
            JSONObject(raw)
        } catch (e: Exception) {
            null
        }
    }

    fun providerHealthDetails(): JSONObject {
        val out = JSONObject()
        for (row in room.providerRows()) {
            if (row.healthDetail.isBlank()) continue
            try {
                out.put(row.key, JSONObject(row.healthDetail))
            } catch (e: Exception) {
            }
        }
        return out
    }

    fun updateProviderHealthDetail(repoId: String, providerName: String, update: JSONObject) {
        synchronized(mapLock) {
            val cur = try {
                providerRow(repoId, providerName)?.healthDetail?.takeIf { it.isNotBlank() }?.let { JSONObject(it) }
                    ?: JSONObject()
            } catch (e: Exception) {
                JSONObject()
            }
            val keys = update.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                cur.put(k, update.opt(k))
            }
            cur.put("repoId", repoId)
            cur.put("providerName", providerName)
            cur.put("updatedAtMs", System.currentTimeMillis())
            upsertProviderField(repoId, providerName, stampUpdatedAt = false) { it.copy(healthDetail = cur.toString()) }
        }
    }

    /** Drop all provider state for one repo (called on repoRemove). */
    fun clearRepoState(repoId: String) {
        clearDeclaredApiNamesForRepo(repoId)
        room.deleteProvidersForRepo(repoId)
        // (cache audit) The remembered API-names map kept this repo's
        // entries forever (and they ride every backup/cloud snapshot
        // via providerApiNamesMap). They are re-remembered on the
        // next load if the repo is ever re-added, so drop them with
        // the rest of the repo state.
        synchronized(mapLock) {
            val raw = prefs.getWrapper(KEY_PROVIDER_API_NAMES) ?: return
            val obj = try {
                JSONObject(raw)
            } catch (e: Exception) {
                return
            }
            val prefix = "$repoId|"
            val doomed = obj.keys().asSequence().filter { it.startsWith(prefix) }.toList()
            if (doomed.isEmpty()) return
            doomed.forEach { obj.remove(it) }
            prefs.setWrapper(KEY_PROVIDER_API_NAMES, obj.toString())
            apiNamesCacheRaw = null
            apiNamesCacheObj = null
        }
    }

    /** (repo fix §4) Re-key every provider row of one repo id onto
     * another (identity migration): rows for a dropped duplicate
     * spelling move to the canonical id. Merge when the target row
     * already exists — ON / autoOff survive if either spelling had
     * them; health keeps the target's value, falling back to the
     * dropped row's. The embedded repoId inside healthDetail JSON is
     * rewritten too. Idempotent: re-running finds no rows under the
     * old id and does nothing. Only folds rows whose canonical URLs
     * are identical — a repo that is genuinely present is never
     * touched (its id differs, so its rows do not match the prefix). */
    fun rekeyProviderRows(oldRepoId: String, newRepoId: String) {
        if (oldRepoId == newRepoId) return
        synchronized(mapLock) {
            val rows = room.providerRows().filter { it.key.startsWith("$oldRepoId|") }
            for (old in rows) {
                val name = old.key.substringAfter("|")
                val newKey = "$newRepoId|$name"
                val cur = room.providerRow(newKey)
                val merged = if (cur == null) {
                    old.copy(key = newKey, healthDetail = rekeyHealthDetailRepo(old.healthDetail, newRepoId))
                } else {
                    // (v2.9.0 F14) Latest explicit decision wins:
                    // OR-ing ON resurrected a provider the user
                    // had explicitly turned OFF under the
                    // canonical id after an older ON under the
                    // dropped spelling.
                    val winner = if (old.updatedAt > cur.updatedAt) old else cur
                    cur.copy(
                        on = winner.on,
                        autoOff = winner.autoOff,
                        health = cur.health ?: old.health,
                        healthDetail = rekeyHealthDetailRepo(
                            if (cur.healthDetail.isNotBlank()) cur.healthDetail else old.healthDetail,
                            newRepoId,
                        ),
                        updatedAt = maxOf(cur.updatedAt, old.updatedAt),
                    )
                }
                room.upsertProvider(merged)
            }
            room.deleteProvidersForRepo(oldRepoId)
        }
    }

    private fun rekeyHealthDetailRepo(raw: String, newRepoId: String): String {
        if (raw.isBlank()) return raw
        return try {
            val j = JSONObject(raw)
            if (j.has("repoId")) j.put("repoId", newRepoId)
            j.toString()
        } catch (_: Exception) {
            raw
        }
    }

    /** (whole-app audit W8-W10) Re-key custom-site rows of one repo id
     * onto another (identity migration): cloned sites are keyed
     * "<repoId>|<siteName>", so a fold that only re-keys provider rows
     * orphans them — the site vanishes from its provider. Same shape
     * as rekeyProviderRows: move the row when the canonical id has no
     * site of that name; when it already does, keep the canonical row
     * and drop the duplicate-spelling one. Idempotent: a re-run finds
     * no rows under the old id. Called from migrateRepoIdentity's fold
     * loop (ZaynEngine.kt) next to rekeyProviderRows — see the
     * coordinator's patch note, this file only owns the helper. */
    fun rekeyCustomSites(oldRepoId: String, newRepoId: String) {
        if (oldRepoId == newRepoId) return
        synchronized(mapLock) {
            val rows = room.customSitesMap()
            var changed = false
            val out = JSONObject()
            // Pass 1: keep every row that is not under the dropped id.
            var keys = rows.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.startsWith("$oldRepoId|")) out.put(k, rows.opt(k))
            }
            // Pass 2: move dropped-id rows onto the canonical id,
            // unless the canonical id already has that site.
            keys = rows.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.startsWith("$oldRepoId|")) continue
                changed = true
                val newKey = "$newRepoId|" + k.substringAfter("|")
                if (!out.has(newKey)) out.put(newKey, rows.opt(k))
            }
            if (changed) room.setCustomSites(out)
        }
    }

    /** (whole-app audit W8-W11) Re-key the providerApiNames map
     * ("<repoId>|<internalName>" -> [names]) from a dropped duplicate
     * id to the canonical id. Without it the OFF-2 per-API mirror
     * loses its names map for the folded repo and falls back to the
     * providerEntries re-read. When both spellings have names for the
     * same plugin, the lists merge (deduped, canonical first).
     * Idempotent: a re-run finds no keys under the old id. Called
     * from migrateRepoIdentity's fold loop (ZaynEngine.kt) next to
     * rekeyProviderRows — see the coordinator's patch note. */
    fun rekeyProviderApiNames(oldRepoId: String, newRepoId: String) {
        if (oldRepoId == newRepoId) return
        rekeyDeclaredApiNames(oldRepoId, newRepoId)
        synchronized(mapLock) {
            val raw = prefs.getWrapper(KEY_PROVIDER_API_NAMES) ?: return
            val obj = try {
                JSONObject(raw)
            } catch (e: Exception) {
                return
            }
            var changed = false
            val out = JSONObject()
            // Pass 1: keep every entry that is not under the dropped id.
            var keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.startsWith("$oldRepoId|")) out.put(k, obj.opt(k))
            }
            // Pass 2: merge dropped-id entries into their canonical keys.
            keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.startsWith("$oldRepoId|")) continue
                changed = true
                val newKey = "$newRepoId|" + k.substringAfter("|")
                val merged = JSONArray()
                val seen = mutableSetOf<String>()
                for (arr in listOf(out.optJSONArray(newKey), obj.optJSONArray(k))) {
                    if (arr == null) continue
                    for (i in 0 until arr.length()) {
                        val n = arr.str(i)
                        if (n.isNotBlank() && seen.add(n)) merged.put(n)
                    }
                }
                out.put(newKey, merged)
            }
            if (changed) prefs.setWrapper(KEY_PROVIDER_API_NAMES, out.toString())
        }
    }

    // ---- Phase C: JSON-object maps (library / progress / downloads /
    // accounts / last-link). Room tables now; accounts in the encrypted
    // store. The API is unchanged so the bridge does not move. ----

    fun readJsonMap(key: String): JSONObject {
        return when (key) {
            KEY_ACCOUNTS -> secure.accountsMap()
            // Prefs-backed tombstone/stamp maps (unified store;
            // legacy Room copy max-merged in prefsJsonMap).
            in PREFS_JSON_MAP_KEYS -> prefsJsonMap(key)
            KEY_PROV_ON, KEY_PROV_AUTO_OFF, KEY_PROV_HEALTH, KEY_PROV_HEALTH_DETAIL -> {
                val out = JSONObject()
                for (row in room.providerRows()) {
                    when (key) {
                        KEY_PROV_ON -> out.put(row.key, row.on)
                        KEY_PROV_AUTO_OFF -> out.put(row.key, row.autoOff)
                        KEY_PROV_HEALTH -> if (row.health != null) out.put(row.key, row.health)
                        KEY_PROV_HEALTH_DETAIL -> {
                            if (row.healthDetail.isNotBlank()) {
                                try {
                                    out.put(row.key, JSONObject(row.healthDetail))
                                } catch (e: Exception) {
                                }
                            }
                        }
                    }
                }
                out
            }
            else -> room.readJsonMap(key)
        }
    }

    fun writeJsonMap(key: String, map: JSONObject) {
        when (key) {
            // Whole-map replace of a prefs tombstone/stamp map:
            // import merges max-wins into the read map first,
            // and clearRepoTombstone relies on a removed key
            // staying removed, so this must not max-merge.
            in PREFS_JSON_MAP_KEYS -> writePrefsJsonMap(key, map)
            KEY_ACCOUNTS -> {
                // Per-entry upsert (no deletion — a restore never writes
                // accounts; this path exists for API compat only).
                val keys = map.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    map.optJSONObject(id)?.let { secure.putAccount(id, it) }
                }
            }
            KEY_PROV_ON, KEY_PROV_AUTO_OFF, KEY_PROV_HEALTH, KEY_PROV_HEALTH_DETAIL -> {
                // Whole-map replace, as the old writeJsonMap did: fields
                // absent from the map reset to their empty value.
                synchronized(mapLock) {
                    for (row in room.providerRows()) {
                        val next = when (key) {
                            KEY_PROV_ON -> row.copy(on = map.optBoolean(row.key, false))
                            KEY_PROV_AUTO_OFF -> row.copy(autoOff = map.optBoolean(row.key, false))
                            KEY_PROV_HEALTH -> row.copy(
                                health = if (map.has(row.key)) map.strOrNull(row.key) else null,
                            )
                            else -> row.copy(
                                healthDetail = map.optJSONObject(row.key)?.toString() ?: "",
                            )
                        }
                        // (v2.1.29 account provider state) Import
                        // writes must NOT bump updatedAt: it is the
                        // explicit ON/OFF decision timestamp (E-11),
                        // and stamping every row at import time made
                        // stale rows look like fresh decisions.
                        // Decision merges stamp via
                        // mergeProviderDecisions with the real time.
                        if (next != row) room.upsertProvider(next)
                    }
                    // Keys in the map with no row yet get created.
                    val keys = map.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (room.providerRow(k) == null) {
                            val row = when (key) {
                                KEY_PROV_ON -> ProviderRow(k, map.optBoolean(k, false), false, null, "", 0L)
                                KEY_PROV_AUTO_OFF -> ProviderRow(k, false, map.optBoolean(k, false), null, "", 0L)
                                KEY_PROV_HEALTH -> ProviderRow(k, false, false, map.strOrNull(k), "", 0L)
                                else -> ProviderRow(k, false, false, null, map.optJSONObject(k)?.toString() ?: "", 0L)
                            }
                            room.upsertProvider(row)
                        }
                    }
                }
            }
            else -> room.writeJsonMap(key, map)
        }
    }

    fun mapEntry(key: String, entryId: String): JSONObject? {
        return when (key) {
            KEY_ACCOUNTS -> secure.accountEntry(entryId)
            in PREFS_JSON_MAP_KEYS -> {
                val at = prefsJsonMap(key).optLong(entryId, 0L)
                if (at > 0L) JSONObject().put(entryId, at) else null
            }
            KEY_PROV_ON, KEY_PROV_AUTO_OFF, KEY_PROV_HEALTH, KEY_PROV_HEALTH_DETAIL -> {
                val row = room.providerRow(entryId) ?: return null
                when (key) {
                    KEY_PROV_ON -> JSONObject().put(entryId, row.on)
                    KEY_PROV_AUTO_OFF -> JSONObject().put(entryId, row.autoOff)
                    KEY_PROV_HEALTH -> row.health?.let { JSONObject().put(entryId, it) }
                    else -> if (row.healthDetail.isBlank()) null else try {
                        JSONObject(row.healthDetail)
                    } catch (e: Exception) {
                        null
                    }
                }
            }
            else -> room.mapEntry(key, entryId)
        }
    }

    fun putMapEntry(key: String, entryId: String, entry: JSONObject) {
        when (key) {
            KEY_ACCOUNTS -> secure.putAccount(entryId, entry)
            in PREFS_JSON_MAP_KEYS -> synchronized(mapLock) {
                val at = tombstoneStampOf(entry.opt(entryId))
                    .takeIf { it > 0L } ?: tombstoneStampOf(entry)
                if (at > 0L) {
                    val map = prefsJsonMap(key)
                    if (at > map.optLong(entryId, 0L)) {
                        map.put(entryId, at)
                        prefs.setWrapper(key, map.toString())
                    }
                }
            }
            KEY_PROV_ON, KEY_PROV_AUTO_OFF, KEY_PROV_HEALTH, KEY_PROV_HEALTH_DETAIL -> {
                synchronized(mapLock) {
                    val row = room.providerRow(entryId)
                        ?: ProviderRow(entryId, false, false, null, "", System.currentTimeMillis())
                    val next = when (key) {
                        KEY_PROV_ON -> row.copy(on = entry.optBoolean(entryId, entry.optBoolean("v", false)))
                        KEY_PROV_AUTO_OFF -> row.copy(autoOff = entry.optBoolean(entryId, false))
                        KEY_PROV_HEALTH -> row.copy(health = entry.strOrNull(entryId))
                        else -> row.copy(healthDetail = entry.toString())
                    }
                    if (next != row) {
                        room.upsertProvider(next.copy(updatedAt = System.currentTimeMillis()))
                    }
                }
            }
            else -> room.putMapEntry(key, entryId, entry)
        }
    }

    fun removeMapEntry(key: String, entryId: String) {
        when (key) {
            KEY_ACCOUNTS -> secure.removeAccount(entryId)
            in PREFS_JSON_MAP_KEYS -> synchronized(mapLock) {
                val map = prefsJsonMap(key)
                if (map.has(entryId)) {
                    map.remove(entryId)
                    prefs.setWrapper(key, map.toString())
                }
            }
            KEY_PROV_ON, KEY_PROV_AUTO_OFF, KEY_PROV_HEALTH, KEY_PROV_HEALTH_DETAIL -> {
                // Removing one provider field clears that field only.
                synchronized(mapLock) {
                    val row = room.providerRow(entryId) ?: return
                    val next = when (key) {
                        KEY_PROV_ON -> row.copy(on = false)
                        KEY_PROV_AUTO_OFF -> row.copy(autoOff = false)
                        KEY_PROV_HEALTH -> row.copy(health = null)
                        else -> row.copy(healthDetail = "")
                    }
                    if (next != row) {
                        room.upsertProvider(next.copy(updatedAt = System.currentTimeMillis()))
                    }
                }
            }
            else -> room.removeMapEntry(key, entryId)
        }
    }

    // ---- accounts (encrypted store, P16-02) ----

    fun accountEntry(provider: String): JSONObject? = secure.accountEntry(provider)

    fun putAccount(provider: String, entry: JSONObject) = secure.putAccount(provider, entry)

    fun removeAccount(provider: String) = secure.removeAccount(provider)

    fun accountsMap(): JSONObject = secure.accountsMap()

    // ---- (v2.7.1 ban popup) persisted banned state ----

    /** The persisted banned record {name, email, at}, or null when
     * the account is not known-banned on this device. */
    fun accountBannedRecord(): JSONObject? {
        return try {
            val raw = prefs.getWrapper(KEY_ACCOUNT_BANNED) ?: return null
            val obj = JSONObject(raw)
            if (obj.optBoolean("banned", false)) obj else null
        } catch (e: Exception) {
            null
        }
    }

    fun setAccountBanned(name: String, email: String) {
        try {
            prefs.setWrapper(
                KEY_ACCOUNT_BANNED,
                JSONObject()
                    .put("banned", true)
                    .put("name", name)
                    .put("email", email)
                    .put("at", System.currentTimeMillis())
                    .toString(),
            )
        } catch (e: Exception) {
        }
    }

    fun clearAccountBanned() {
        try {
            prefs.removeWrapper(KEY_ACCOUNT_BANNED)
        } catch (e: Exception) {
        }
    }

    // (v2.1.1) PIN lock REMOVED: the lock setting and its four
    // bridge methods are gone. A stale stored lock value is never
    // read — settingsSnapshot only emits SETTING_DEFAULTS keys and
    // setSetting rejects unknown keys, so the old flag simply stays
    // dead. A stored lock hash in the encrypted store is inert and
    // never consulted.

    // ---- custom sites (Room, P17-23) ----

    // ---- (v2.7.3) account isolation ----
    fun dataOwner(): JSONObject? = try {
        prefs.getWrapper(KEY_DATA_OWNER)?.let { JSONObject(it) }
    } catch (e: Exception) { null }

    fun setDataOwner(id: String, email: String, replace: Boolean = false) {
        if (id.isBlank() && email.isBlank()) return
        // (v2.9.0 F7) Merge, never blank out a known half: cold
        // start / sign-out callers pass id="" and used to erase
        // the stored user id, weakening every later owner check
        // to email-only.
        // (login-restore fix) [replace] is for the transitions
        // where the previous marker must NOT contribute a half:
        // after an isolation wipe the local data is the NEW
        // account's, so merging kept the previous account's id
        // next to the new email. That mixed marker then made
        // backupExport refuse every upload and backupImport
        // refuse the account snapshot as account_mismatch —
        // content never restored or stayed after login, and no
        // later push could heal it. Replace writes exactly the
        // given halves (a blank half stays blank).
        // A comparable field that differs also means a different
        // account: replace wholesale, never merge the old
        // account's id onto the new account's email (or reverse).
        // Blank fields only fill from the current marker when
        // nothing comparable disagrees — sign-out marks by email
        // alone and must not erase the known id.
        val cur = if (replace) null else dataOwner()
        val curId = cur?.str("id", "") ?: ""
        val curEmail = cur?.str("email", "") ?: ""
        val newEmail = email.lowercase()
        val different = (id.isNotBlank() && curId.isNotBlank() && id != curId) ||
            (newEmail.isNotBlank() && curEmail.isNotBlank() &&
                newEmail != curEmail)
        val mergedId = if (different) id else id.ifBlank { curId }
        val mergedEmail = if (different) newEmail else newEmail.ifBlank { curEmail }
        if (!replace && mergedId == curId && mergedEmail == curEmail &&
            cur != null
        ) return
        prefs.setWrapper(
            KEY_DATA_OWNER,
            JSONObject().put("id", mergedId).put("email", mergedEmail).toString(),
        )
    }

    // ---- repo add times (tombstone vs re-add ordering) ----

    /** canonical repo URL -> when the repo was (re-)added on this
     * account. Exported per repo as `addedAt` so a tombstone can
     * be ordered against the re-add, not just the snapshot save
     * time (legacy snapshots carry addedAt=0 / savedAt=0). */
    fun repoAddedAtMap(): JSONObject = readJsonMap("zayn/repoAddedAt")

    fun recordRepoAddedAt(canonicalUrl: String, at: Long, overwrite: Boolean = false) {
        if (canonicalUrl.isBlank() || at <= 0L) return
        synchronized(sharedMapLock) {
            val map = repoAddedAtMap()
            val cur = map.optLong(canonicalUrl, 0L)
            if (cur > 0L && !overwrite) return
            if (cur == at) return
            map.put(canonicalUrl, at)
            writeJsonMap("zayn/repoAddedAt", map)
        }
    }

    fun clearRepoAddedAt(canonicalUrl: String) {
        synchronized(sharedMapLock) {
            val map = repoAddedAtMap()
            if (!map.has(canonicalUrl)) return
            map.remove(canonicalUrl)
            writeJsonMap("zayn/repoAddedAt", map)
        }
    }

    // ---- pending plugin update check (force preserved) ----

    /** A plugin update check that could not run to completion
     * (busy / offline dead repos / process death): {manual,
     * force, at}. Persisted so the force flag survives idle,
     * offline and restarts until a check actually completes. */
    fun pluginUpdatePending(): JSONObject? = try {
        prefs.getWrapper("zayn/pluginUpdatePending")?.let { JSONObject(it) }
    } catch (e: Exception) {
        null
    }

    fun setPluginUpdatePending(manual: Boolean, force: Boolean) {
        synchronized(sharedMapLock) {
            val cur = pluginUpdatePending()
            val mergedManual = manual || (cur?.optBoolean("manual", false) ?: false)
            val mergedForce = force || manual ||
                (cur?.optBoolean("force", false) ?: false)
            if (cur != null &&
                cur.optBoolean("manual", false) == mergedManual &&
                cur.optBoolean("force", false) == mergedForce
            ) return
            prefs.setWrapper(
                "zayn/pluginUpdatePending",
                JSONObject()
                    .put("manual", mergedManual)
                    .put("force", mergedForce)
                    .put("at", cur?.optLong("at", 0L)?.takeIf { it > 0L }
                        ?: System.currentTimeMillis())
                    .toString(),
            )
        }
    }

    fun clearPluginUpdatePending() {
        prefs.removeWrapper("zayn/pluginUpdatePending")
    }

    /** Any account-scoped local data worth isolating? */
    fun hasLocalAccountData(): Boolean =
        getSettingString("profilePhoto", "").isNotBlank() ||
        readJsonMap(KEY_LIBRARY).length() > 0 ||
        readJsonMap(KEY_PROGRESS).length() > 0 ||
        readJsonMap(KEY_DOWNLOADS).length() > 0 ||
        providerOnCount() > 0 ||
        customSitesMap().length() > 0 ||
        getSettingString("cloudEmail", "").isNotBlank()

    /** Wipe every account-scoped local store. Device choices
     * (theme/language/DNS) stay; downloaded FILES stay on disk,
     * only their in-app rows go. Cloud copy is untouched. */
    fun wipeAccountData() {
        val keep = setOf("theme", "appLang", "dns")
        val entries = LinkedHashMap<String, String>()
        for ((key, def) in SETTING_DEFAULTS) {
            if (key in keep) continue
            entries[SETTINGS_PREFIX + key] = JSONObject().put("v", def).toString()
        }
        prefs.setWrappersBatch(entries)
        writeJsonMap(KEY_LIBRARY, JSONObject())
        writeJsonMap(KEY_PROGRESS, JSONObject())
        writeJsonMap(KEY_DOWNLOADS, JSONObject())
        writeJsonMap(KEY_LAST_LINK, JSONObject())
        synchronized(mapLock) {
            for (row in room.providerRows()) {
                ZaynDatabase.get(context).providerDao().delete(row.key)
            }
        }
        setCustomSites(JSONObject())
        for (k in listOf(
            KEY_PROVIDER_API_NAMES, KEY_REMOVED_PROVIDERS,
            KEY_REPO_TOMBSTONES, KEY_REPO_ADDED_AT, "zayn/profiles",
            // (v2.9.0 F7/F19) Settings stamps, custom-site
            // tombstones and the shared HTTP cache are account
            // state too: the next account must not inherit the
            // previous account's cached responses or stamps.
            KEY_SETTINGS_AT, KEY_CUSTOM_SITE_TOMBSTONES,
        )) {
            prefs.removeWrapper(k)
        }
        try { java.io.File(context.filesDir, "feed-cache").deleteRecursively() } catch (e: Exception) {}
        try {
            com.lagradost.cloudstream3.network.clearSharedHttpCache()
        } catch (e: Exception) {
        }
        // (v2.11.4 N5) Poster cookies + memory bitmaps are
        // account-scoped too — never cross to the next account.
        try { PosterLoader.clearAccountState() } catch (e: Exception) {}
        EngineLogger.log("store", "account data wiped for account switch")
    }

    fun customSitesMap(): JSONObject = room.customSitesMap()

    fun setCustomSites(map: JSONObject) = room.setCustomSites(map)

    // ---- (v2.8.0) synced provider configuration ----

    /** Per-account provider configuration, one JSON map
     * { "<email>": {"locked":bool, "lockedAt":ms,
     * "keys":["<repoId>|<name>"], "repos":["<repoId>"],
     * "configAt":ms} } under "zayn/adminLock". NOT a
     * setting and NOT cleared by wipeAccountData: it must
     * survive sign-out/account switch so the lock state of
     * account A is still enforced when A returns, before the
     * next sync pull lands. The providersLocked /
     * providerConfig* SETTINGS mirror it for the Settings UI
     * and ride the account sync snapshot; this map is the
     * enforcement truth on this device. "keys"/"repos" record
     * the providers/repos the synced configuration allows —
     * while locked, only those providers are visible on
     * Home/search. Written only from the account sync pull
     * (applySyncedProviderConfig) and the multi-API expansion
     * recorder below; never from user input. */
    private fun adminLockMap(): JSONObject = try {
        prefs.getWrapper("zayn/adminLock")?.let { JSONObject(it) } ?: JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    private fun currentCloudEmail(): String =
        try {
            accountEntry("cloud")?.str("email", "")?.lowercase() ?: ""
        } catch (e: Exception) {
            ""
        }

    private fun adminLockEntry(email: String): JSONObject? =
        if (email.isBlank()) null else adminLockMap().optJSONObject(email.lowercase())

    // 2 s snapshot: providerOnPairs()/providersLocal check every
    // ON row, and the email read decrypts the secure store —
    // never per row. Mutations below invalidate it at once.
    @Volatile private var lockSnapAt = 0L
    @Volatile private var lockSnapEntry: JSONObject? = null
    @Volatile private var lockSnapSetting = false

    private fun lockSnapshot(): JSONObject? {
        val now = System.currentTimeMillis()
        if (now - lockSnapAt < 2_000L) return lockSnapEntry
        lockSnapEntry = adminLockEntry(currentCloudEmail())
        lockSnapSetting = getSettingBoolean("providersLocked", false)
        lockSnapAt = now
        return lockSnapEntry
    }

    /** Effective lock for the signed-in account. The per-account
     * map wins when it has an entry; the synced setting is the
     * fallback (fresh device before the first sync pull, or
     * signed out). Default false — visible/unlocked. */
    fun providersLocked(): Boolean {
        val entry = lockSnapshot()
        if (entry != null && entry.has("locked")) return entry.optBoolean("locked", false)
        return lockSnapSetting
    }

    private fun mutateAdminLock(email: String, mutate: (JSONObject) -> Unit) {
        if (email.isBlank()) return
        synchronized(sharedMapLock) {
            val map = adminLockMap()
            val entry = map.optJSONObject(email.lowercase()) ?: JSONObject()
            val before = canonicalJson(entry)
            mutate(entry)
            // No-op suppression: an unchanged entry must not
            // rewrite the map (every sync pull re-applied it).
            if (canonicalJson(entry) == before &&
                map.has(email.lowercase())
            ) return
            map.put(email.lowercase(), entry)
            prefs.setWrapper("zayn/adminLock", map.toString())
            lockSnapAt = 0L
        }
    }

    private fun stringListOf(arr: JSONArray?): List<String> =
        if (arr == null) emptyList()
        else (0 until arr.length()).map { arr.str(it) }

    /** Apply the provider configuration carried by an account
     * sync snapshot (cloud source only — the caller enforces
     * that). Each half applies only when its stamp is present
     * (> 0) and newer than the local stamp (or equal-stamp
     * with different content, applied once): a legacy
     * snapshot with no stamps changes nothing, a stale pull
     * cannot unlock, and re-applying the same snapshot is a
     * no-op. The settings mirror is written alongside so the
     * Settings UI and the next upload carry the same state. */
    fun applySyncedProviderConfig(
        locked: Boolean?,
        lockedAt: Long,
        keys: List<String>?,
        repos: List<String>?,
        configAt: Long,
    ) {
        val email = currentCloudEmail()
        if (email.isBlank()) return
        val entry = adminLockEntry(email)
        val localLockedAt = entry?.optLong("lockedAt", 0L) ?: 0L
        val localConfigAt = entry?.optLong("configAt", 0L) ?: 0L
        // Strictly newer stamp wins. An EQUAL stamp applies only
        // when the content actually differs (first application of
        // a same-stamp snapshot); re-applying the identical
        // snapshot is a true no-op — the old >= rewrote the lock
        // map and all five mirror settings on every pull.
        val lockDiffers = locked != null &&
            (!entryHasLocked(entry) ||
                entry?.optBoolean("locked", false) != locked)
        val takeLock = locked != null && lockedAt > 0L &&
            (lockedAt > localLockedAt ||
                (lockedAt == localLockedAt && lockDiffers))
        val newKeys = keys?.takeLast(500)
        val newRepos = repos?.takeLast(200)
        val configDiffers = newKeys != null && newRepos != null &&
            (stringListOf(entry?.optJSONArray("keys")) != newKeys ||
                stringListOf(entry?.optJSONArray("repos")) != newRepos)
        val takeConfig = newKeys != null && newRepos != null &&
            configAt > 0L &&
            (configAt > localConfigAt ||
                (configAt == localConfigAt && configDiffers))
        if (!takeLock && !takeConfig) return
        mutateAdminLock(email) { e ->
            if (takeLock) {
                e.put("locked", locked)
                e.put("lockedAt", lockedAt)
            }
            if (takeConfig) {
                e.put("keys", JSONArray(newKeys!!))
                e.put("repos", JSONArray(newRepos!!))
                e.put("configAt", configAt)
            }
        }
        // Mirror writes are no-op-suppressed in setSetting.
        if (takeLock) {
            setSetting("providersLocked", locked)
            setSetting("providersLockedAt", lockedAt)
        }
        if (takeConfig) {
            setSetting("providerConfigKeys", JSONArray(newKeys!!))
            setSetting("providerConfigRepos", JSONArray(newRepos!!))
            setSetting("providerConfigAt", configAt)
        }
    }

    private fun entryHasLocked(entry: JSONObject?): Boolean =
        entry?.has("locked") == true

    /** Mirror the per-account configuration into the settings
     * when they disagree (account switch wiped the settings,
     * or an older install wrote only the map). Cheap no-op
     * when already in step; called by the sync watcher and
     * after a cloud import. */
    fun reconcileProviderConfigSetting() {
        val email = currentCloudEmail()
        val entry = adminLockEntry(email) ?: return
        if (entry.has("locked") &&
            (getSettingBoolean("providersLocked", false) != entry.optBoolean("locked", false) ||
                getSettingLong("providersLockedAt", 0L) < entry.optLong("lockedAt", 0L))
        ) {
            setSetting("providersLocked", entry.optBoolean("locked", false))
            setSetting("providersLockedAt", entry.optLong("lockedAt", 0L))
        }
        val keys = entry.optJSONArray("keys")
        val repos = entry.optJSONArray("repos")
        if (keys != null && repos != null &&
            getSettingLong("providerConfigAt", 0L) < entry.optLong("configAt", 0L)
        ) {
            setSetting("providerConfigKeys", keys)
            setSetting("providerConfigRepos", repos)
            setSetting("providerConfigAt", entry.optLong("configAt", 0L))
        }
    }

    private fun recordProviderConfigProvider(email: String, repoId: String, name: String) {
        recordAdminProvider(email, repoId, name, true)
    }

    /** Was this provider/repo recorded in the synced
     * configuration (regardless of the current lock state)?
     * Used to record multi-API expansions of a configured
     * plugin under their API names. */
    fun isAdminProviderRecorded(repoId: String, name: String): Boolean {
        val entry = lockSnapshot() ?: return false
        val repos = entry.optJSONArray("repos")
        if (repos != null) {
            for (i in 0 until repos.length()) if (repos.str(i) == repoId) return true
        }
        val keys = entry.optJSONArray("keys")
        if (keys != null) {
            for (i in 0 until keys.length()) if (keys.str(i) == "$repoId|$name") return true
        }
        return false
    }

    fun recordAdminProviderCurrent(repoId: String, name: String) {
        recordProviderConfigProvider(currentCloudEmail(), repoId, name)
    }

    /** While locked, only configured providers are visible.
     * Unlocked (the default for everyone): everything visible. */
    fun adminProviderVisible(repoId: String, name: String): Boolean {
        // (repo-declared suppression) Never visible, locked or not.
        if (isSuppressedApi(repoId, name)) return false
        if (!providersLocked()) return true
        val entry = lockSnapshot() ?: return false
        val repos = entry.optJSONArray("repos")
        if (repos != null) {
            for (i in 0 until repos.length()) if (repos.str(i) == repoId) return true
        }
        val keys = entry.optJSONArray("keys")
        if (keys != null) {
            for (i in 0 until keys.length()) if (keys.str(i) == "$repoId|$name") return true
        }
        return false
    }

    /** (v2.8.1) One-time migration: a provider-configuration map
     * written by an interim build moves into the per-account
     * admin-lock map (same shape) when that map is absent. The
     * per-account applied-version map (zayn/controlApplied) is
     * deliberately KEPT — it is what stops one account's
     * commands being re-applied or another account's being
     * skipped. Idempotent; runs from init. */
    fun migrateProviderConfig() {
        try {
            if (prefs.getWrapper("zayn/adminLock") == null) {
                prefs.getWrapper("zayn/providerConfig")?.let { legacy ->
                    prefs.setWrapper("zayn/adminLock", legacy)
                }
            }
            // (ultimate opt) Guarded: unconditional remove was a
            // runBlocking DataStore edit on the main thread per init.
            if (prefs.contains("zayn/providerConfig")) {
                prefs.removeWrapper("zayn/providerConfig")
            }
        } catch (e: Exception) {
            EngineLogger.log("store", "provider config migration failed: ${e.javaClass.simpleName}")
        }
    }

    // ---- (v2.7.4 admin remote control) applied-command versions ----

    /** Per-account admin-control bookkeeping, one JSON map
     * { "<email>": appliedVersion, "<email>#ack": ackedVersion }
     * under "zayn/controlApplied". Deliberately NOT a setting: it
     * must never ride backup/cloud sync, settings reset or the
     * profile bundle, and wipeAccountData must NOT clear it — the
     * whole point is that account A's applied version survives a
     * sign-out / account switch, so A's commands are never
     * re-applied (overwriting A's later manual changes) and B's
     * commands are fetched with B's own version, never skipped
     * by A's. Versions only move forward. */
    private fun controlAppliedMap(): JSONObject = try {
        prefs.getWrapper("zayn/controlApplied")?.let { JSONObject(it) } ?: JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    fun controlAppliedVersion(email: String): Long {
        if (email.isBlank()) return 0L
        return controlAppliedMap().optLong(email.lowercase(), 0L).coerceAtLeast(0L)
    }

    fun controlAckedVersion(email: String): Long {
        if (email.isBlank()) return 0L
        return controlAppliedMap().optLong(email.lowercase() + "#ack", 0L).coerceAtLeast(0L)
    }

    /** Persist [version] as applied (or acked) for [email].
     * @return true when the write landed (or was already >=). */
    fun setControlVersion(email: String, version: Long, acked: Boolean): Boolean {
        if (email.isBlank() || version <= 0L) return false
        val key = email.lowercase() + (if (acked) "#ack" else "")
        synchronized(sharedMapLock) {
            val map = controlAppliedMap()
            if (map.optLong(key, 0L) >= version) return true
            map.put(key, version)
            return prefs.setWrapper("zayn/controlApplied", map.toString())
        }
    }

    fun providersLockedFor(email: String): Boolean? {
        val entry = adminLockEntry(email) ?: return null
        return if (entry.has("locked")) entry.optBoolean("locked", false) else null
    }

    /** Write the lock for [email] (admin command path): the
     * per-account map is the enforcement truth; the settings
     * mirror (with its change stamp) is what the Settings UI
     * reads and the account sync snapshot carries, so a fresh
     * device learns the lock from its first sync pull. */
    fun setProvidersLockedFor(email: String, locked: Boolean, atMs: Long) {
        val stamp = if (atMs > 0L) atMs else System.currentTimeMillis()
        val existing = adminLockEntry(email)
        if (existing != null && existing.has("locked") &&
            existing.optBoolean("locked", false) == locked &&
            stamp <= existing.optLong("lockedAt", 0L)
        ) return
        mutateAdminLock(email) { e ->
            e.put("locked", locked)
            e.put("lockedAt", stamp)
        }
        if (email.equals(currentCloudEmail(), ignoreCase = true)) {
            setSetting("providersLocked", locked)
            setSetting("providersLockedAt", stamp)
        }
    }

    /** Record an admin provider decision in the lock map and
     * mirror the allowed set into the synced settings (stamped),
     * so the configuration survives reinstall / a second device
     * through the account snapshot alone. */
    fun recordAdminProvider(email: String, repoId: String, name: String, on: Boolean) {
        if (repoId.isBlank() || name.isBlank() || email.isBlank()) return
        // (repo-declared suppression) Admin config never records
        // a suppressed inner as configured.
        if (isSuppressedApi(repoId, name)) return
        val current = stringListOf(adminLockEntry(email)?.optJSONArray("keys"))
        // Already in the desired state: return before the
        // move-to-end below can reorder (and bump configAt) on
        // every multi-API re-record.
        if (on == ("$repoId|$name" in current)) return
        val kept = current.filter { it.isNotBlank() && it != "$repoId|$name" }
        val next = (if (on) kept + "$repoId|$name" else kept).takeLast(500)
        // Already recorded / already absent: no configAt bump, no
        // mirror rewrite, no dirty snapshot (multi-API expansion
        // re-records the same provider on every load).
        if (next == current) return
        mutateAdminLock(email) { entry ->
            entry.put("keys", JSONArray(next))
            entry.put("configAt", System.currentTimeMillis())
        }
        mirrorProviderConfigSettings(email)
    }

    fun recordAdminRepo(email: String, repoId: String) {
        if (repoId.isBlank() || email.isBlank()) return
        val current = stringListOf(adminLockEntry(email)?.optJSONArray("repos"))
        if (repoId in current) return
        val kept = current.filter { it.isNotBlank() && it != repoId }
        val next = (kept + repoId).takeLast(200)
        mutateAdminLock(email) { entry ->
            entry.put("repos", JSONArray(next))
            entry.put("configAt", System.currentTimeMillis())
        }
        mirrorProviderConfigSettings(email)
    }

    // ---- (v2.9.0 F13) custom-site tombstones ----

    fun customSiteTombstones(): JSONObject = try {
        prefs.getWrapper(KEY_CUSTOM_SITE_TOMBSTONES)?.let { JSONObject(it) }
            ?: JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    fun writeCustomSiteTombstones(map: JSONObject) {
        // Bounded: newest 500 deletions.
        val keys = map.keys().asSequence().toList()
        if (keys.size > 500) {
            keys.sortedBy { map.optLong(it, 0L) }
                .take(keys.size - 500)
                .forEach { map.remove(it) }
        }
        prefs.setWrapper(KEY_CUSTOM_SITE_TOMBSTONES, map.toString())
    }

    // ---- (v2.9.0 F11/F14) admin config repo scope ----

    /** Forget one repo from the admin configuration: its repo
     * record AND its provider keys. A deleted / all-OFF repo
     * left in "repos" kept every provider of that repo visible
     * under the lock forever. */
    fun forgetAdminRepo(email: String, repoId: String) {
        if (repoId.isBlank()) return
        mutateAdminLock(email) { entry ->
            val repos = entry.optJSONArray("repos") ?: JSONArray()
            entry.put(
                "repos",
                JSONArray(
                    (0 until repos.length()).map { repos.str(it) }
                        .filter { it.isNotBlank() && it != repoId },
                ),
            )
            val keys = entry.optJSONArray("keys") ?: JSONArray()
            entry.put(
                "keys",
                JSONArray(
                    (0 until keys.length()).map { keys.str(it) }
                        .filter { it.isNotBlank() && !it.startsWith("$repoId|") },
                ),
            )
            entry.put("configAt", System.currentTimeMillis())
        }
        mirrorProviderConfigSettings(email)
    }

    /** Clear the whole admin provider configuration (unscoped
     * all-OFF): no repo record may keep providers visible. */
    fun clearAdminProviderConfig(email: String) {
        mutateAdminLock(email) { entry ->
            entry.put("keys", JSONArray())
            entry.put("repos", JSONArray())
            entry.put("configAt", System.currentTimeMillis())
        }
        mirrorProviderConfigSettings(email)
    }

    /** (F14) Re-key admin configuration + provider tombstones
     * when a repo identity folds to its canonical id, in every
     * account entry (the lock map is per-account). */
    fun rekeyAdminAndTombstones(oldRepoId: String, newRepoId: String) {
        if (oldRepoId == newRepoId) return
        synchronized(sharedMapLock) {
            val map = adminLockMap()
            var changed = false
            val emails = map.keys()
            while (emails.hasNext()) {
                val entry = map.optJSONObject(emails.next()) ?: continue
                val repos = entry.optJSONArray("repos")
                if (repos != null) {
                    val next = (0 until repos.length()).map {
                        if (repos.str(it) == oldRepoId) newRepoId else repos.str(it)
                    }.distinct()
                    if (next != (0 until repos.length()).map { repos.str(it) }) {
                        entry.put("repos", JSONArray(next))
                        changed = true
                    }
                }
                val keys = entry.optJSONArray("keys")
                if (keys != null) {
                    val next = (0 until keys.length()).map {
                        val k = keys.str(it)
                        if (k.startsWith("$oldRepoId|")) {
                            "$newRepoId|" + k.substringAfter("|")
                        } else k
                    }.distinct()
                    if (next != (0 until keys.length()).map { keys.str(it) }) {
                        entry.put("keys", JSONArray(next))
                        changed = true
                    }
                }
            }
            if (changed) {
                prefs.setWrapper("zayn/adminLock", map.toString())
                lockSnapAt = 0L
            }
            // Provider-removal tombstones key on repoId too.
            // Unified read (legacy Room merged) so a fold cannot
            // drop tombstones that only existed in the old store.
            val tomb = providerTombstones()
            if (tomb.length() > 0) {
                val out = JSONObject()
                val ks = tomb.keys()
                while (ks.hasNext()) {
                    val k = ks.next()
                    val nk = if (k.startsWith("$oldRepoId|")) {
                        "$newRepoId|" + k.substringAfter("|")
                    } else k
                    val at = tomb.optLong(k, 0L)
                    if (at > out.optLong(nk, 0L)) out.put(nk, at)
                }
                prefs.setWrapper(KEY_REMOVED_PROVIDERS, out.toString())
            }
            // Custom-site tombstones likewise.
            val cs = customSiteTombstones()
            if (cs.length() > 0) {
                val out = JSONObject()
                val ks = cs.keys()
                while (ks.hasNext()) {
                    val k = ks.next()
                    val nk = if (k.startsWith("$oldRepoId|")) {
                        "$newRepoId|" + k.substringAfter("|")
                    } else k
                    val at = cs.optLong(k, 0L)
                    if (at > out.optLong(nk, 0L)) out.put(nk, at)
                }
                writeCustomSiteTombstones(out)
            }
        }
    }

    private fun mirrorProviderConfigSettings(email: String) {
        if (!email.equals(currentCloudEmail(), ignoreCase = true)) return
        val entry = adminLockEntry(email) ?: return
        val keys = entry.optJSONArray("keys") ?: JSONArray()
        val repos = entry.optJSONArray("repos") ?: JSONArray()
        // setSetting suppresses unchanged values; never invent a
        // fresh configAt here (that bumped the stamp on every
        // mirror and made unchanged config look newly changed).
        setSetting("providerConfigKeys", keys)
        setSetting("providerConfigRepos", repos)
        val configAt = entry.optLong("configAt", 0L)
        if (configAt > 0L) setSetting("providerConfigAt", configAt)
    }
}
