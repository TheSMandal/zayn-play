@file:OptIn(InternalAPI::class)
package app.netlify.zaynplay

import app.netlify.zaynplay.ui.home.ZaynI18n
import com.lagradost.cloudstream3.InternalAPI

import android.view.animation.DecelerateInterpolator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.ActionMode
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.netlify.zaynplay.engine.EngineApp
import app.netlify.zaynplay.ui.home.CncTitleResolver
import app.netlify.zaynplay.ui.home.PosterLoader
import app.netlify.zaynplay.engine.EngineLogger
import app.netlify.zaynplay.engine.EngineStore
import app.netlify.zaynplay.engine.ZaynCrashHandler
import app.netlify.zaynplay.engine.ZaynLogRedactor
import app.netlify.zaynplay.engine.ZaynBackupScheduler
import app.netlify.zaynplay.engine.ZaynCloud
import app.netlify.zaynplay.engine.ZaynDownloads
import app.netlify.zaynplay.engine.ZaynEngine
import app.netlify.zaynplay.engine.ZaynPrefsStore
import app.netlify.zaynplay.engine.ZaynPlayer
import app.netlify.zaynplay.engine.ZaynUpdater
import app.netlify.zaynplay.ui.home.CwEntry
import app.netlify.zaynplay.ui.home.HomeItem
import app.netlify.zaynplay.ui.home.HomeNav
import app.netlify.zaynplay.ui.home.HomeUiHost
import app.netlify.zaynplay.ui.home.HomeViewModel
import app.netlify.zaynplay.ui.home.TitleEnricher
import app.netlify.zaynplay.ui.browse.BrowseDestination
import app.netlify.zaynplay.ui.browse.BrowseNav
import app.netlify.zaynplay.ui.browse.EpisodeRow
import app.netlify.zaynplay.ui.browse.BrowseUiHost
import app.netlify.zaynplay.ui.browse.BrowseViewModel
import app.netlify.zaynplay.ui.browse.HealedTitlesBridge
import app.netlify.zaynplay.ui.account.AccountDestination
import app.netlify.zaynplay.ui.account.AccountNav
import app.netlify.zaynplay.ui.account.AccountUiHost
import app.netlify.zaynplay.ui.account.AccountViewModel
import app.netlify.zaynplay.ui.account.BannedUiHost
import app.netlify.zaynplay.ui.account.BannedUiState
import app.netlify.zaynplay.ui.providers.ProvidersDestination
import app.netlify.zaynplay.ui.providers.ProvidersNav
import app.netlify.zaynplay.ui.providers.ProvidersUiHost
import app.netlify.zaynplay.ui.providers.ProvidersViewModel
import app.netlify.zaynplay.ui.player.PlayerEngine
import app.netlify.zaynplay.ui.player.PlayerEpisode
import app.netlify.zaynplay.ui.player.ZaynPlayerLink
import app.netlify.zaynplay.ui.player.PlayerUiHost
import app.netlify.zaynplay.ui.player.PlayerViewModel
import app.netlify.zaynplay.ui.player.ZaynPictureInPictureManager
import com.lagradost.api.setContext
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.PopupGuard
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.network.initClient
import com.lagradost.cloudstream3.plugins.PluginManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.json.JSONObject
import app.netlify.zaynplay.ui.home.str

/**
 * Zayn Play — 100% native UI (Phase 6).
 *
 * Every user-facing screen is native Kotlin + Compose (home-ui,
 * browse-ui, account-ui, providers-ui, player-ui); there is no WebView
 * and no HTML app UI. The CloudStream engine core (vendored, decoupled
 * — see app/netlify/zaynplay/engine/ZaynEngine.kt) is unchanged, and
 * all engine calls go through ZaynEngine.call directly from Kotlin.
 * The native player starter in this file (startNativePlay) is the port
 * of the old page-JS startStream / playFromServer flow.
 */
class MainActivity : AppCompatActivity() {

    // (Phase 6) All five Compose hosts are always mounted — there are no
    // flags and no WebView detours. One screen is visible at a time
    // (showOnly); the player sits on top while a video is playing and
    // returns to the screen it came from (playerReturnView).
    private lateinit var composeHomeView: ComposeView
    private var homeViewModel: HomeViewModel? = null
    private lateinit var composeBrowseView: ComposeView
    private var browseViewModel: BrowseViewModel? = null
    private lateinit var composeAccountView: ComposeView
    private var accountViewModel: AccountViewModel? = null
    private var lastAccountBackPress = 0L
    // (Phase 5A native boot login) True while the native Compose Login is
    // the boot entry point for a signed-out user (fresh install, sign-out,
    // session expiry). While true, Back on the Login root double-backs to
    // exit — it must never take a signed-out user Home. Persisted across
    // recreation like the other Compose state; cleared on sign-in
    // (showHome) and by AccountViewModel.goHome().
    private var bootLoginActive = false
    private lateinit var composeProvidersView: ComposeView
    private var providersViewModel: ProvidersViewModel? = null
    private lateinit var composePlayerView: ComposeView
    private var playerViewModel: PlayerViewModel? = null
    private var playerPipManager: ZaynPictureInPictureManager? = null
    /** Native double-back timestamp for Compose Home (same toast as every other root). */
    private var lastComposeBackPress = 0L

    // (v2.1.74 Back) Module-change stamp for the 1200 ms double-back
    // cooldown, pending posted-navigation count (Back settles it
    // before acting on a stale module), and the cross-module
    // return target: Providers entered from Settings backs to
    // Settings, not Home.
    private var lastModuleChangeAtMs = 0L
    private var pendingNavCount = 0
    private var backSettleAttempts = 0
    private var backSettlePending = false
    private var providersReturnToSettings = false
    private var downloadPlayJob: Job? = null
    private var downloadPlayToken = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    // (v2.11.6 back fix) Any tap disarms double-back exit: an arm
    // must not survive opening/closing a dialog or menu by tap.
    override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean {
        if (ev?.actionMasked == android.view.MotionEvent.ACTION_DOWN) noteNavigation()
        return super.dispatchTouchEvent(ev)
    }

    /** Any navigation/module change disarms double-back exit. */
    private fun noteNavigation() {
        lastComposeBackPress = 0L
        lastAccountBackPress = 0L
    }

    /** Navigation seam hop: immediate on main with nothing
     * pending, else posted and counted so Back can settle it. */
    private fun postNavigation(block: () -> Unit) {
        noteNavigation()
        if (Looper.myLooper() == Looper.getMainLooper() && pendingNavCount == 0) {
            block()
        } else {
            pendingNavCount++
            mainHandler.post {
                pendingNavCount--
                block()
            }
        }
    }

    /** True inside the 1200 ms post-module-change cooldown. */
    private fun inBackCooldown(): Boolean =
        SystemClock.uptimeMillis() - lastModuleChangeAtMs < 1200L

    // Engine bridge (phase B): the store behind settingsGet/settingsSet,
    // the real dispatcher (ZaynEngine), and an IO coroutine scope for
    // engine work.
    private lateinit var engineStore: EngineStore
    private lateinit var zaynEngine: ZaynEngine
    // (v2.1.28 Fix 3) A background engine job must never take the
    // whole process down: SupervisorJob alone does NOT swallow a
    // launch exception — it goes to the uncaught handler and the app
    // exits by itself. This handler logs instead. (The crash file
    // still records real fatal crashes on other threads.)
    private val engineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, t ->
            EngineLogger.log("engine", "background job threw ${t.javaClass.simpleName}: ${ZaynLogRedactor.redactText(t.message)}")
            android.util.Log.e("ZaynPlay", "background engine job threw", t)
        },
    )

    // (v2.1.38 perf) Ordered off-main savedProvider writes (see the
    // onProviderSelected wiring in onCreate).
    // (v2.1.74) In-memory-first saved provider: the tap updates
    // this synchronously, disk follows ordered behind it, and
    // reads prefer memory — a stale disk value can never override
    // the provider the user just picked.
    @Volatile private var savedProviderMemory: String? = null
    private val savedProviderWriteMutex = Mutex()
    private val savedProviderWriteSeq = AtomicLong(0)
    private var savedProviderWrittenSeq = 0L

    // (v2.1.27 Fix 5) Launch auto-update popup state: shown at most
    // once per process launch. (v2.1.28) It is NOT once-per-version-
    // ever any more: the old "popup_version" pref meant one dismiss
    // (or one destroy-dismiss) silenced the popup for that version
    // forever — the owner's "the update popup isn't coming properly".
    // A newer release now pops once on every launch until installed
    // (the updNotify toggle still silences it). If the check lands
    // while Home is not visible (boot login, restored stack, user
    // already navigated away) the result is kept pending and shown
    // when Home next becomes visible (showHome), instead of being
    // dropped for the whole launch.
    // (v2.7.2) Update popup watcher: checks on every app open /
    // resume and every 5 minutes while the app stays open, on any
    // page. "Later" snoozes that version for 1 hour, then it pops
    // again if still not updated; a cold open always pops again.
    private var updatePopupJob: Job? = null
    private val updatePopupCheckInFlight = AtomicBoolean(false)
    @Volatile private var updatePopupSnoozedUntilMs = 0L
    private var pendingUpdatePopupVersion: String? = null
    private var pendingUpdatePopupChangelog: String = ""
    // (v2.1.33) Full update record for the popup's Install button:
    // download runs right in the popup, then the installer opens.
    private var pendingUpdatePopupRecord: JSONObject? = null
    private var updatePopupDialog: AlertDialog? = null
    private var updatePopupProgressBar: ProgressBar? = null
    private var updatePopupProgressText: TextView? = null
    private var updatePopupErrorText: TextView? = null
    private var updatePopupDownloading = false

    // (v2.7.1 ban popup) Banned-account overlay + watcher. The
    // overlay host sits above every screen (even the splash);
    // while it shows, Back is swallowed, touches are consumed by
    // the Compose root, playback is paused and the update popup
    // is dismissed/held. The watcher polls GET /me/status
    // immediately on resume, then every 15 s while resumed
    // (single-flight), and stops on pause — so a ban lands within
    // 15 s while the app is open, immediately on open/resume and
    // on "Check again". A persisted banned record (EngineStore)
    // shows the popup instantly on reopen, even offline; only a
    // poll answer (unbanned / token expired) can take it down.
    private lateinit var composeBannedView: ComposeView
    private val bannedUiState = MutableStateFlow(BannedUiState())
    @Volatile private var bannedShowing = false
    private var banPollJob: Job? = null
    private val banPollInFlight = AtomicBoolean(false)

    // (v1.0.22 C ITEM 8) System-volume observer: watches Settings.System
    // for STREAM_MUSIC changes (hardware buttons / system UI) so the
    // player UI follows the system volume both ways.
    private var systemVolumeObserver: ContentObserver? = null
    private var lastSystemVolumeFrac = -1f

    // Phase C player (P0 overlay, engine-design.md §5.5/§7.2): a
    // chrome-less TextureView ExoPlayer renders into, sized to the full
    // window while a play is active (enterNativePlayer) and GONE
    // otherwise. The Compose player controls draw above it.
    //
    // TextureView (not SurfaceView) is deliberate: a SurfaceView lives on
    // its own layer and cannot composite under Compose controls the way
    // a TextureView can as a normal View in this FrameLayout.
    private lateinit var playerSurface: TextureView
    private lateinit var zaynPlayer: ZaynPlayer
    // (v1.0.10 L1) Frame-arrival probe state: see startFrameProbe().
    private var frameProbeRunning = false
    // (stability audit) The probe runnable itself, so onDestroy /
    // exitNativePlayer can removeCallbacks it. It was anonymous and
    // only self-stopped when the surface went GONE — destroying the
    // activity mid-play (theme recreate, finish from the player)
    // left it re-posting on the main looper forever, pinning this
    // activity and polling a dead TextureView.
    private var frameProbe: Runnable? = null
    private var lastFrameTs = 0L
    private var frameCount = 0
    private var probedTexId = 0
    // (v1.0.12 §9) Consecutive playing polls with zero frames (250 ms
    // each; 20 = 5 s) + whether the UNHEALTHY line already fired.
    private var probePolls = 0
    private var probeHealthLogged = false
    // (v1.0.14 G4) Stall detector: lastFrameTs baseline + consecutive
    // playing polls with NO new frame. frameCount is cumulative, so it
    // can never catch a mid-play freeze — this can.
    private var lastHealthFrameTs = 0L
    private var healthStallPolls = 0
    // (v1.0.14 G2) Whether playback was playing when the activity paused,
    // so onResume can surface the paused state (tap-to-resume; never
    // auto-resume — product decision pending).
    private var wasPlayingAtPause = false
    private lateinit var zaynDownloads: ZaynDownloads
    // (Phase 6 native player starter) The play in progress, if any:
    // identity for progress saving + the last play params for server
    // re-play. playerReturnView is the Compose screen the player was
    // entered from; exit restores it (Home when null).
    private var currentPlay: CurrentPlay? = null
    private var lastPlayParams: JSONObject? = null
    private var starterJob: Job? = null
    private var starterToken = 0
    // (v2.1.24 B11) In-flight play identity — url + provider + episode,
    // not the display title: two different items can share a title.
    private var starterInFlightKey: String? = null
    private var sourcesJob: Job? = null
    private var lastProgressSaveMs = 0L
    private var playerReturnView: View? = null
    // (v2.9.5) Exact Browse parent stack captured at player entry.
    // Returning only to the Browse module trusted its mutable stack;
    // a stale/posted Search root could replace Details underneath
    // the player, so Back intermittently landed on Search.
    private var playerReturnBrowseStack: List<BrowseDestination>? = null

    /** Identity of the current play (JS TITLES entry, native form).
     *  (v2.1.29) Also carries the played item + the full episode
     *  list/index when the play came from Details, so the player's
     *  Episodes panel / Next-episode can switch episodes through
     *  the same starter. item is null for a download play (no
     *  episode switching there). */
    private data class CurrentPlay(
        val title: String,
        val url: String,
        val providerName: String,
        val poster: String,
        val epKey: String,
        val isSeries: Boolean,
        val releaseInfo: String?,
        val item: HomeItem? = null,
        val episodes: List<EpisodeRow> = emptyList(),
        val episodeIndex: Int = -1,
    )

    // True while the player is fullscreen: the immersive hide must be
    // re-applied after every rotation / focus change / resume, because the
    // window re-layout on configuration change drops the hidden bars.
    private var isPlayerFullscreen = false
    // (v2.3.9 owner) True while the current video is portrait
    // (taller than wide) and the player is rotated to portrait
    // mode for it — ONLY such videos; landscape/square videos
    // keep sensor landscape exactly as before. Driven by the
    // engine's playerVideoSize event; phone form only (a TV or
    // tablet never rotates for a portrait video).
    private var playerPortraitVideo = false
    // (v2.4.0 owner; v2.4.1 System theme restored) No night-flip
    // recreate: the theme is System (follow the phone, the
    // default) or an explicit Dark/Light choice, applied via
    // AppCompatDelegate; uiMode is in configChanges, so a phone
    // Dark/White flip re-themes Compose in place and must never
    // recreate. The old
    // createdNight/pendingNightRecreate check compared the forced
    // app mode against the RAW phone uiMode in onConfigurationChanged,
    // so in White mode on a Dark-mode phone every player rotation
    // armed a recreate that fired on player exit — and a recreate
    // re-inflates the splash overlay, which is the splash flash the
    // owner saw for a few seconds after Back from the player.
    private lateinit var restoreFileLauncher: ActivityResultLauncher<String>
    private lateinit var profilePhotoLauncher: ActivityResultLauncher<String>

    // (v2.1.33) The ONE splash overlay: shown from the first frame,
    // providers load behind it, fades out after ~3 s (capped wait
    // for the plugin load so a slow network never hangs the splash).
    private var splashOverlay: View? = null
    private var splashStartMs = 0L
    private val splashHandler = Handler(Looper.getMainLooper())
    private val splashAnimators = mutableListOf<ObjectAnimator>()

    /** (v2.1.29 language-leak fix) True only when app language is
     *  Bengali — toasts must never show Bengali in English mode. */
    private fun isBengaliUi(): Boolean = try {
        val lang = ZaynPrefsStore.get(this).getWrapper("zayn/settings/appLang")
            ?.let { JSONObject(it).str("v", "English") } ?: "English"
        ZaynI18n.setLanguage(lang)
        lang in listOf("Bengali", "বাংলা")
    } catch (e: Exception) { false }

    override fun onCreate(savedInstanceState: Bundle?) {
        // (v1.0.20 P21-B4) Cold-start anchor: first-feed paint (JS
        // perfFirstPaint bridge call) measures against this.
        EngineLogger.coldStartT0Ms = SystemClock.elapsedRealtime()
        // (v1.0.28 item 8) Fatal-only crash handler.
        ZaynCrashHandler.install(this)
        // (v2.1.33) Stored theme choice (Dark/Light/System); unset
        // defaults to System = follow the phone. Applied before
        // super.onCreate so the splash + first frame already match
        // the resolved mode.
        ThemePrefs.applyStoredNightMode(this)
        isBengaliUi() // (v2.9.6) seed ZaynI18n from stored appLang before first frame
        super.onCreate(savedInstanceState)
        // (Phase 3 native Account & Settings) Restore file picker + profile
        // photo picker for the Compose Account screens (same
        // register-before-STARTED rule).
        restoreFileLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@registerForActivityResult
            // (v2.1.29 Bug 2) Read off the main thread with a size
            // cap, like the photo picker below: the old main-thread
            // readText() blocked the UI on a large/wrong file (ANR)
            // and could OOM on a huge one. 16 MB is far above a
            // real backup (profile photo alone caps at 200k chars).
            engineScope.launch {
                val text = try {
                    readRestoreFileCapped(uri)
                } catch (e: RestoreFileTooLarge) {
                    withContext(Dispatchers.Main) {
                        accountViewModel?.toast(ZaynI18n.t("Backup file is too large"))
                    }
                    return@launch
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        accountViewModel?.toast(ZaynI18n.t("Could not read the backup file"))
                    }
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    accountViewModel?.restoreFromJson(text)
                }
            }
        }
        profilePhotoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            // (Phase 5A) A cancelled picker must not leave the signup
            // photo request armed — the next Profile pick would be
            // misrouted into the signup staging slot.
            if (uri == null) {
                accountViewModel?.awaitingSignupPhoto = false
                accountViewModel?.awaitingSubProfilePhoto = false
                return@registerForActivityResult
            }
            // (v2.1.24 P2-20) Decode off the Main thread: a multi-MB photo
            // used to be read + fully decoded on the picker callback
            // (Main), janking the Settings screen. Only the decode runs on
            // IO; every UI step below still runs on Main, unchanged.
            engineScope.launch {
                val dataUrl = downscaleProfilePhoto(uri)
                withContext(Dispatchers.Main) {
                    if (dataUrl == null) {
                        accountViewModel?.awaitingSignupPhoto = false
                        accountViewModel?.awaitingSubProfilePhoto = false
                        accountViewModel?.toast(ZaynI18n.t("Could not read that photo"))
                        return@withContext
                    }
                    // (v2.1.36) Sub-profile edit photo: stage it for
                    // the edit screen; Save persists it on the profile.
                    if (accountViewModel?.awaitingSubProfilePhoto == true) {
                        accountViewModel?.stageProfilePhoto(dataUrl)
                        return@withContext
                    }
                    // (Phase 5A) Signup photo: stage it in the login state — do
                    // NOT persist yet (it is persisted locally-only at OTP
                    // verify, never sent to the server).
                    if (accountViewModel?.awaitingSignupPhoto == true) {
                        accountViewModel?.setSignupPhoto(dataUrl)
                        return@withContext
                    }
                    val name = accountViewModel?.settingString("profileName", "Zayn") ?: "Zayn"
                    accountViewModel?.saveProfile(name, dataUrl, removePhoto = false)
                }
            }
        }
        // Edge-to-edge for the whole app: the UI lays out behind BOTH
        // system bars on every screen — content starts at the very top
        // edge and runs to the very bottom edge, under the floating pill
        // nav and under the system gesture/button area. Both bars are
        // transparent; painting the nav bar the app background colour
        // (the old behaviour) left an opaque white/black strip below the
        // pill. Contrast enforcement is off so Android does not add its
        // own scrim behind the transparent bars; icon contrast is set
        // per mode in applySystemBarAppearance(). (The player still
        // hides the bars entirely via setImmersiveMode.)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // (v2.1.87 owner order) Whole-app highest refresh rate (120 Hz
        // where the panel supports it) for smooth scrolling.
        requestHighestRefreshRate()
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        // Fullscreen video must reach every edge, including the punch-hole
        // camera cutout (v0.1.6): Android's default cutout mode insets the
        // window on the cutout edge in landscape — a black strip on the
        // left where the camera sits — even though the UI itself lays out
        // full-bleed. SHORT_EDGES lets
        // the window draw into the cutout on the short edges, so the video
        // covers the whole screen; the camera dot itself simply covers a
        // few pixels of video, as in every fullscreen video app.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attrs
        }
        applySystemBarAppearance()
        // (v2.1.14) Phone stays fixed portrait; tablet follows the sensor
        // through all four orientations; TV stays fixed landscape.
        // The form factor also drives the Compose layouts (tablet / TV).
        val form = formFactor()
        requestedOrientation = formOrientation(form)
        setContentView(R.layout.activity_main)
        // (v2.1.34) Status bar must be visible on normal screens.
        // SplashTheme used to set windowFullscreen, and MainActivity
        // keeps that theme for its whole life, so the status bar
        // stayed hidden everywhere (owner report v2.1.33). Clear the
        // flag defensively; the splash overlay hides the bar only
        // while it shows and restores it when it fades.
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        setupSplashOverlay(restored = savedInstanceState != null)

        // (v2.1.31) Re-assert the transparent nav bar after the content
        // view is set: nothing may repaint it opaque, or the strip below
        // the floating pill nav comes back.
        window.navigationBarColor = Color.TRANSPARENT
        applySystemBarAppearance()

        // Engine init: the DataStore-backed EngineApp shim, the NiceHttp
        // client (Conscrypt + 50 MB cache + DNS from settings), the
        // api-level context for WebViewResolver, then the initial plugin
        // load (online + local .cs3) — engineReady means that load was
        // attempted, even if it failed.
        // (v2.11.4 F17) Timing log ONLY: EngineStore is still
        // constructed synchronously on Main exactly as before
        // (no move off Main, allowMainThreadQueries untouched)
        // — this line exists so a first-boot/upgrade migration
        // block, if real, shows its magnitude in the perf log
        // before anyone proposes changing boot order.
        val engineStoreT0 = SystemClock.elapsedRealtime()
        engineStore = EngineStore(this)
        EngineLogger.logPerf(
            "boot",
            "engineStore-construct ms=" +
                (SystemClock.elapsedRealtime() - engineStoreT0),
        )
        EngineApp.init(this, engineStore)
        // (v2.5.2) Posters honour the same CloudStream DNS mode.
        CncTitleResolver.init(this)
        // (v2.9.5) ONE shared cloud client: a fresh
        // ZaynCloud per batch chunk paid DNS+TCP+TLS every
        // chunk with no pool reuse.
        val sharedCloud = ZaynCloud(engineStore)
        CncTitleResolver.batchFetcher = { itemsJson ->
            sharedCloud.cncTitles(itemsJson)
        }
        PosterLoader.setDnsMode(EngineApp.dnsMode)
        // (v0.2.6) Host-compat: plugins read the live activity via
        // CommonActivity.INSTANCE.getActivity() (e.g. Cloudflare
        // dialogs, donation prompts). Point it at this activity.
        CommonActivity.setActivityInstance(this)
        // (v1.0.22 D ITEM 9, widened generic) Donate/Telegram/
        // Announcer fragment backstop for EVERY provider:
        // plugin donation managers (CNC / Phisher / Raghav,
        // dex-verified 2026-11-28) show their modal as a
        // DialogFragment via the stored Activity's
        // FragmentManager, and a manager in any other provider
        // can do the same (captcha-allowlist / hard-cast-retry
        // plugins legitimately hold the Activity). Layers:
        //  1. onFragmentAttached: fragment class name OR tag
        //     contains donat/telegram/announc/allforu
        //     (PopupGuard) — dismissed before its dialog is
        //     ever created, so it never becomes visible.
        //  2. onFragmentStarted/Resumed: innocuously-named
        //     DialogFragment whose dialog text / arguments are
        //     a Donate/Telegram popup shape
        //     (PopupGuard.isSuppressedDialogText) — dismissed
        //     at start; captcha/Cloudflare/verify text is
        //     exempt outright, so legitimate solver and
        //     provider dialogs are never touched.
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                private fun suppress(fm: FragmentManager, f: Fragment, why: String) {
                    EngineLogger.log(
                        "donation",
                        "suppressing popup fragment ${f.javaClass.name} ($why)",
                    )
                    try {
                        if (f is DialogFragment) {
                            f.dismissAllowingStateLoss()
                        } else {
                            fm.beginTransaction().remove(f).commitAllowingStateLoss()
                        }
                    } catch (_: Exception) {
                    }
                }

                override fun onFragmentAttached(fm: FragmentManager, f: Fragment, context: Context) {
                    if (PopupGuard.isSuppressedFragmentName(f.javaClass.name, f.tag)) {
                        suppress(fm, f, "name/tag signal")
                    }
                }

                override fun onFragmentStarted(fm: FragmentManager, f: Fragment) {
                    checkDialogContent(fm, f)
                }

                override fun onFragmentResumed(fm: FragmentManager, f: Fragment) {
                    checkDialogContent(fm, f)
                }

                private fun checkDialogContent(fm: FragmentManager, f: Fragment) {
                    val dialogFragment = f as? DialogFragment ?: return
                    val text = StringBuilder()
                    try {
                        f.arguments?.keySet()?.forEach { key ->
                            val value = f.arguments?.get(key)
                            if (value is CharSequence) text.append(value).append(' ')
                        }
                        val decor = dialogFragment.dialog?.window?.decorView
                        if (decor != null) collectViewText(decor, text)
                    } catch (_: Exception) {
                    }
                    if (PopupGuard.isSuppressedDialogText(text.toString())) {
                        suppress(fm, f, "dialog content signal")
                    }
                }

                private fun collectViewText(view: View, out: StringBuilder) {
                    if (out.length > 4000) return
                    if (view is TextView) {
                        view.text?.let { out.append(it).append(' ') }
                        view.hint?.let { out.append(it).append(' ') }
                    }
                    view.contentDescription?.let { out.append(it).append(' ') }
                    if (view is ViewGroup) {
                        for (i in 0 until view.childCount) {
                            collectViewText(view.getChildAt(i), out)
                        }
                    }
                }
            },
            false,
        )
        app.initClient(this)
        com.lagradost.cloudstream3.insecureApp.initClient(this, ignoreSSL = true)
        setContext(applicationContext)
        // Phase C: the headless player + downloads, owned here. Their
        // events flow back into the page via pushEngineEvent.
        playerSurface = findViewById(R.id.player_surface)
        // (v1.0.9) NO app-owned SurfaceTextureListener: Media3's
        // componentListener (registered via setVideoTextureView in
        // ZaynPlayer.ensurePlayer) is the observer now. The V1.0.8
        // listener is deleted because setVideoTextureView replaces
        // whatever listener is set, and the raw-Surface attach it drove
        // could only ever report size (-1,-1) to the sink.
        // (v1.0.5 A3) Re-assert the video hole on every playerState event
        // while the player is open, so one visible=false report — or a
        // missed report — cannot leave the surface GONE for the session.
        // (v1.0.10 L3) playerFirstFrame tells the activity to re-report
        // the stage rect NOW, so the page-hole state is captured AT the
        // first frame.
        // (repo-fix-2 stale frame) It is ALSO a native player event now:
        // forwarded to the Compose player so it can lift its loading
        // overlay on the real first frame instead of the play reply.
        // The surface gate above already fixes the visible stale frame.
        val playerEventCallback: (String, JSONObject) -> Unit = { type, data ->
            // (Phase 5B native Player) Route engine player events to the
            // native Compose player when it is mounted. Posted to the UI
            // thread: Compose state must only mutate on the main thread,
            // and the player callback may arrive on a player thread.
            // (v2.1.54) Single delivery: pushEngineEvent below
            // already routes to the player ViewModel; the extra
            // direct forward delivered every event twice.
            if (type == "playerVideoSize") {
                // (v2.3.9 owner) Portrait video -> portrait mode,
                // only such videos. Handled here, not forwarded:
                // orientation is the activity's job, and the
                // Compose player needs no new event. The callback
                // may arrive on a player thread.
                val vw = data.optInt("videoW", 0)
                val vh = data.optInt("videoH", 0)
                runOnUiThread { applyPlayerOrientationForVideo(vw, vh) }
            } else if (type == "playerFirstFrame") {
                // (v1.0.20 P21-B3) First-frame timing: the engine logs
                // request -> first frame for the current play session.
                if (::zaynEngine.isInitialized) zaynEngine.noteFirstFrame()
                pushEngineEvent("playerFirstFrame", data)
            } else {
                if (type == "playerState") {
                    reassertNativeStage()
                    // (Phase 6) Progress saving lived in the page JS
                    // (onEnginePlayerState: every 5 s while playing).
                    // Native replacement, same rule: playing + pos > 0.
                    if (data.optBoolean("playing", false) && data.optInt("posSec", 0) > 0) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastProgressSaveMs > 5000) {
                            lastProgressSaveMs = now
                            saveCurrentProgress()
                        }
                    }
                }
                pushEngineEvent(type, data)
            }
        }
        zaynPlayer = ZaynPlayer(this, playerEventCallback) { isPlaying ->
            // (v1.0.29) Keep the screen on while a video is playing;
            // release on pause/end/exit so the phone's own screen-timeout
            // setting applies again. Window flag only — no WakeLock.
            if (isPlaying) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        zaynPlayer.setTextureView(playerSurface)
        zaynDownloads = ZaynDownloads(this, engineStore) { type, data -> pushEngineEvent(type, data) }
        zaynEngine = ZaynEngine(this, engineStore, zaynPlayer, zaynDownloads, engineScope, { type, data -> pushEngineEvent(type, data) })
        // (v2.9.0) Repo metadata landed (add fill / heal): push the
        // account snapshot with the real name/photo/original link,
        // not the placeholder the add-time debounce exported.
        zaynEngine.onRepoMetadataFilled = {
            accountViewModel?.scheduleCloudBackup()
        }
        // Provider state healed locally (manifest reconcile
        // purged a removed provider, repo delete scrubbed
        // order/saved/bundles/admin): push the healed state so
        // the account snapshot cannot resurrect it on the next
        // pull/restore. Import healing reports healedProviders
        // to the sync caller instead and does not fire this.
        zaynEngine.onProviderStateHealed = {
            accountViewModel?.scheduleCloudBackup()
        }
        // (v2.9.0) Boot heal for placeholder repo records (name/
        // photo never filled): one bounded background attempt per
        // such repo; failure leaves the record untouched.
        engineScope.launch {
            try { zaynEngine.healPlaceholderRepos() } catch (e: Exception) { }
        }
        // (v1.0.18 P17-20) (Re-)schedule the auto-backup once per
        // launch from the stored backupFreq/backupFolder.
        ZaynBackupScheduler.schedule(this, engineStore)
        engineScope.launch {
            // (repo-fix-2, shape 10 / D2) Boot plugin-load timing: this
            // phase (migration + .cs3 load + initAll) gates the first
            // feed via pluginsChanged{ready:true}, so a slow/hung
            // plugin load shows as a late Home. One perf line names
            // the phase; D1 (login flip) and D3 (feed fetch) have
            // their own lines ([postlogin] / homeFeed … ms=).
            val bootPluginsT0 = SystemClock.elapsedRealtime()
            // (repo fix §4) One-off repo-identity migration: fold stored
            // duplicate repos (same canonical URL) into one, re-keying
            // Room rows + providerOrder and moving plugin folders to the
            // canonical id. MUST run before the plugin load below — a
            // folder move after plugins load would strand in-memory
            // paths. Guarded to run once ever; a no-op when done.
            // (v2.1.28 Fix 3) Guarded: an unguarded throw here escaped
            // the launch and killed the process at startup, and
            // markReady/pluginsChanged never fired (Home stuck).
            try {
                zaynEngine.migrateRepoIdentity()
            } catch (t: Throwable) {
                EngineLogger.log("engine", "migrateRepoIdentity threw ${t.javaClass.simpleName}: ${ZaynLogRedactor.redactText(t.message)}")
            }
            // (v1.0.14 P5-9) Track whether the initial plugin load threw:
            // before this, markReady() + pluginsChanged{ready:true} fired
            // unconditionally after swallowed exceptions, so the page
            // believed plugins were ready when they were not.
            var pluginLoadError: String? = null
            // (v2.1.29 E-27) Per-plugin guard: one bad .cs3 must not
            // abort every later online plugin AND all local plugins
            // (the old single try did exactly that, and markReady
            // never fired). Online plugins load in parallel (the
            // same amap shape loadAllOnlinePlugins uses), each in
            // its own guard via the stored-plugin loader the engine
            // already uses for feed rescue; local plugins keep
            // their own separate guard (their loader already guards
            // per file internally). Errors are redacted before they
            // can reach the UI/log surfaces.
            try {
                // (v2.6.5 perf) Boot load order: the SELECTED provider's
                // plugin first, then ON providers, then the rest — the
                // 4-permit semaphore below means list order decides who
                // loads first, and the first feed only needs the
                // selected provider. Same set, same guards, same
                // markReady timing; only the order changes. Matching is
                // by internalName + remembered API names (PluginData
                // carries no repoId); any failure falls back to the
                // stored order.
                val online = try {
                    val stored = PluginManager.getPluginsOnline().toList()
                    val onNames = engineStore.providerOnNames()
                    val selectedName = (savedProviderMemory
                        ?: engineStore.getSettingString("savedProvider", ""))
                        .substringAfter("|", "")
                    val apiNamesByInternal = mutableMapOf<String, MutableSet<String>>()
                    val remembered = engineStore.providerApiNamesMap()
                    val keys = remembered.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val internal = k.substringAfter("|", "")
                        val arr = remembered.optJSONArray(k) ?: continue
                        val set = apiNamesByInternal.getOrPut(internal) { mutableSetOf() }
                        for (i in 0 until arr.length()) {
                            arr.optString(i).takeIf { it.isNotBlank() }?.let { set.add(it) }
                        }
                    }
                    fun rank(data: com.lagradost.cloudstream3.plugins.PluginData): Int {
                        val names = apiNamesByInternal[data.internalName].orEmpty()
                        return when {
                            selectedName.isNotBlank() &&
                                (selectedName == data.internalName || selectedName in names) -> 0
                            data.internalName in onNames || names.any { it in onNames } -> 1
                            else -> 2
                        }
                    }
                    stored.sortedBy { rank(it) } // stable: stored order kept within a rank
                } catch (t: Throwable) {
                    PluginManager.getPluginsOnline().toList()
                }
                val bootSem = kotlinx.coroutines.sync.Semaphore(4) // (v2.1.92) unbounded amap saturated cold start
                val failed = online.amap { data -> bootSem.withPermit {
                    try {
                        if (PluginManager.loadStoredPluginIfNeeded(this@MainActivity, data, fireEvent = false)) {
                            0
                        } else {
                            1
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        EngineLogger.log(
                            "engine",
                            "boot plugin load failed ${t.javaClass.simpleName}: " +
                                ZaynLogRedactor.redactText(t.message),
                        )
                        1
                    }
                } }.sum()
                if (failed > 0) {
                    pluginLoadError = "$failed plugin(s) failed to load"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                pluginLoadError = "${t.javaClass.simpleName}: " +
                    ZaynLogRedactor.redactText(t.message)
                EngineLogger.log("engine", "initial online plugin load threw ${ZaynLogRedactor.redactText(t.message)}")
            }
            try {
                PluginManager.___DO_NOT_CALL_FROM_A_PLUGIN_loadAllLocalPlugins(this@MainActivity, false)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (pluginLoadError == null) {
                    pluginLoadError = "${t.javaClass.simpleName}: " +
                        ZaynLogRedactor.redactText(t.message)
                }
                EngineLogger.log("engine", "initial local plugin load threw ${ZaynLogRedactor.redactText(t.message)}")
            }
            // (v0.2.1-g) APIHolder.initAll() was never called: apply
            // MainAPI.init() / clone-site overrides to every loaded API.
            // (loadPlugin also calls it per plugin; this covers the bulk
            // load path end-to-end.)
            try {
                com.lagradost.cloudstream3.APIHolder.initAll()
            } catch (t: Throwable) {
                if (pluginLoadError == null) {
                    pluginLoadError = "${t.javaClass.simpleName}: " +
                        ZaynLogRedactor.redactText(t.message)
                }
                EngineLogger.log("engine", "APIHolder.initAll threw ${ZaynLogRedactor.redactText(t.message)}")
            }
            // (v2.6.2 StreamPlay) Fire the upstream
            // afterPluginsLoadedEvent shim ONCE after the boot
            // online+local load, before markReady: plugins that
            // defer MainAPI registration to this callback
            // (StreamPlay) loaded with zero APIs when nothing
            // ever fired it, and every feed failed
            // provider_not_found. Observer-isolated; initAll
            // re-runs inside for callback-registered APIs.
            PluginManager.fireAfterPluginsLoadedEvent("boot")
            // (v2.1.29 E-27) Always markReady: whatever loaded is
            // usable, and a partial failure must not leave the
            // engine "not ready" forever. The error detail rides
            // along, redacted.
            zaynEngine.markReady()
            val readyEvent = JSONObject().put("ready", true)
            if (pluginLoadError != null) readyEvent.put("error", pluginLoadError)
            pushEngineEvent("pluginsChanged", readyEvent)
            // (plugin-auto round) App-open auto plugin check,
            // delayed/idle inside the scheduler.
            zaynEngine.scheduleAutoPluginUpdate("open", force = true)
            zaynEngine.scheduleAutoRepoRefresh("open")
            EngineLogger.logPerf("boot", "[boot] plugins ready ms=${SystemClock.elapsedRealtime() - bootPluginsT0} error=${pluginLoadError != null}")
            // (v1.0.20 P20-B7) C-11 is stale: the boot plugin check was
            // restored in v1.0.4 (F5) and lives in the page's JS now
            // (scheduleBootPluginCheck — throttled to once a day, 15 s
            // after the first home feed settles, cached manifests via
            // the native 15-min TTL). It no longer races the first feed
            // from native, so no native boot check runs here. (v1.0.24
            // L ITEM 4) The APP-update boot check runs in the page's JS
            // on EVERY cold start now (pluginsChanged ->
            // runAppUpdateCheck('boot'), no 24 h wall) — the old
            // "only on the JS schedule / Settings / manual tap" line
            // above no longer applies to app updates.
        }


        // (Phase 6) All five Compose screens are always mounted — no flags,
        // no WebView underneath. Home is the default screen; Browse /
        // Account / Providers mount GONE until shown; the Player mounts
        // GONE until a play enters it (enterNativePlayer).
        val hvm = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return HomeViewModel(
                        zaynEngine, engineStore, form, ::onComposeNavigate,
                        // (v2.1.23 Fix 11) Healed-titles bridge: the same
                        // EngineStore-backed store BrowseViewModel uses.
                        healedRead = { healedTitlesBridge.readAll() },
                        healedWrite = { providerName, url, title, syn, type, poster, backdrop ->
                            healedTitlesBridge.write(providerName, url, title, syn, type, poster, backdrop)
                        },
                    ) as T
                }
            },
        )[HomeViewModel::class.java]
        homeViewModel = hvm
        hvm.onProviderSelected = { key ->
            // (Phase 6) Native saved-provider store (was WebView localStorage
            // `zayn-provider`). A stored key survives backup/restore; a
            // missing key falls back to the first provider in Home.
            // (v2.1.38 perf) Write OFF the calling thread: a tab tap
            // arrives on Main and setSetting ends in a runBlocking
            // DataStore edit that rewrites the whole settings file
            // (profile photo + healed titles included) — that blocked
            // the tap's frame on every provider switch. The sequence
            // guard keeps rapid switches ordered: only the latest
            // key is ever written last, a stale write is dropped.
            savedProviderMemory = key
            // Sync Browse NOW, on selection: Browse's selected
            // provider was only re-read on showHome/restore, so
            // Home top search (psearch) after a tab switch
            // searched the PREVIOUS provider. applySavedProvider
            // cancels the old provider's psearch/prefetch/warm.
            browseViewModel?.applySavedProvider(key, allowOverride = true)
            val seq = savedProviderWriteSeq.incrementAndGet()
            engineScope.launch {
                savedProviderWriteMutex.withLock {
                    if (seq > savedProviderWrittenSeq) {
                        engineStore.setSetting("savedProvider", key)
                        savedProviderWrittenSeq = seq
                    }
                }
            }
        }
        // (v2.1.30 provider reorder) A drag reorder in the Select
        // Provider sheet schedules the same debounced account
        // snapshot push as a provider toggle, so his arrangement
        // survives reinstall + login.
        hvm.onProviderReordered = { accountViewModel?.scheduleCloudBackup() }
        composeHomeView = findViewById(R.id.compose_home)
        hvm.onNavigate = ::onComposeNavigate
        hvm.updateEngine(zaynEngine)
        hvm.formFactor = form
        readSavedProvider()
        // Restore is the ONLY allowOverride=true path.
        savedInstanceState?.getString("composeSelectedKey")
            ?.let { hvm.applySavedProvider(it, allowOverride = true) }
        HomeUiHost.attach(composeHomeView, hvm)

        // (v2.1.29 Bug 5) Process-death restore: only the module
        // that was VISIBLE is restored. Before, all three stacks
        // were saved and restored in order, so the last restored
        // stack won — Home with a stale Providers stack reopened
        // on Providers, and a restored Providers stack applied
        // after the boot-login decision hid the login gate.
        // Bundles saved by older versions carry no visible-module
        // key: fall back to the old last-wins outcome for those
        // (the boot-login decision below still wins over it).
        val restoredVisibleModule = savedInstanceState?.getString("composeVisibleModule")
        val restoreModule = if (restoredVisibleModule != null) {
            restoredVisibleModule
        } else when {
            !savedInstanceState?.getString("composeProvidersStack").isNullOrBlank() -> "providers"
            !savedInstanceState?.getString("composeAccountStack").isNullOrBlank() -> "account"
            !savedInstanceState?.getString("composeBrowseStack").isNullOrBlank() -> "browse"
            else -> "home"
        }

        val bvm = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return BrowseViewModel(zaynEngine, engineStore, form, ::onComposeBrowseNavigate) as T
                }
            },
        )[BrowseViewModel::class.java]
        browseViewModel = bvm
        // (v2.11.4 H3) No background Details prefetch.
        bvm.onNavigate = ::onComposeBrowseNavigate
        // Search-history Settings writes sync like any other
        // Settings change (coalesced account push).
        bvm.onSettingsChanged = { accountViewModel?.scheduleCloudBackup() }
        bvm.updateEngine(zaynEngine)
        bvm.formFactor = form
        bvm.healedBridge = healedTitlesBridge
        composeBrowseView = findViewById(R.id.compose_browse)
        readSavedProvider()
        val restoredBrowseStack = savedInstanceState?.getString("composeBrowseStack")
            ?.let { BrowseDestination.decodeStack(it) }.orEmpty()
        if (restoredBrowseStack.isNotEmpty() && restoreModule == "browse") {
            composeHomeView.visibility = View.GONE
            composeBrowseView.visibility = View.VISIBLE
            bvm.restoreStack(restoredBrowseStack)
        }
        BrowseUiHost.attach(composeBrowseView, bvm)

        val avm = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return AccountViewModel(zaynEngine, engineStore, form, ::onComposeAccountNavigate) as T
                }
            },
        )[AccountViewModel::class.java]
        accountViewModel = avm
        avm.onNavigate = ::onComposeAccountNavigate
        avm.updateEngine(zaynEngine)
        avm.formFactor = form
        // (v2.1.29 account provider state) A landed cloud/file
        // restore reloads Home providers immediately (the restore
        // runs after Home painted; without this, restored ON
        // providers never appeared until Try Again / restart), and
        // a signed-in cold start with no local ON provider pulls
        // the account state once.
        avm.onProvidersRestored = {
            // (v2.1.30 restore consistency) Providers page too: a
            // restore landing while it is open must repaint ON/OFF
            // from the merged rows, not the pre-restore catalog.
            runOnUiThread {
                // (v2.9.6) Restore/sync can replace account data,
                // but it is NOT a profile switch and must never
                // move the user: onProfileSwitched() resets the
                // Browse stack to Search, so a changed snapshot
                // arriving on the once-a-minute quiet pull yanked
                // Details/List/Library scrolling straight to
                // Search. Refresh data in place on every surface;
                // navigation stacks stay exactly as they are.
                homeViewModel?.onReturnedToHome()
                browseViewModel?.onAccountStateRestored()
                providersViewModel?.refreshFromStore()
                savedProviderMemory = null
                readSavedProvider(allowOverride = false)
            }
        }
        // (v2.8.1 sync desired-state) A quiet sync pull imported a
        // changed account snapshot: repaint live surfaces silently.
        avm.onSyncStateChanged = {
            runOnUiThread { refreshAdminAppliedUi(emptySet()) }
        }
        avm.onProfileSwitched = {
            runOnUiThread {
                homeViewModel?.onProfileSwitched()
                // (v2.1.44 profile isolation) Browse too: its
                // title pool / search / filter caches carried the
                // previous profile's providers into search.
                browseViewModel?.onProfileSwitched()
                providersViewModel?.onProfileSwitched()
                // New profile's saved provider, remembered/restored.
                savedProviderMemory = null
                readSavedProvider(allowOverride = false)
            }
        }
        avm.pullCloudStateOnStart()
        composeAccountView = findViewById(R.id.compose_account)
        val restoredAccountStack = savedInstanceState?.getString("composeAccountStack")
            ?.let { AccountDestination.decodeStack(it) }.orEmpty()
        val restoredBootLogin = savedInstanceState?.getBoolean("bootLoginActive", false) == true
        if (restoredAccountStack.isNotEmpty() && restoreModule == "account") {
            composeHomeView.visibility = View.GONE
            composeBrowseView.visibility = View.GONE
            composeAccountView.visibility = View.VISIBLE
            avm.restoreStack(restoredAccountStack)
            // (v2.1.36) Restored Who's watching / PIN gate keeps its
            // Back behaviour (double-back exit, never Home).
            if (savedInstanceState?.getBoolean("profileGateMode", false) == true) {
                avm.profileGateMode = true
            }
        }
        // (Phase 5A) Rotation / process death mid-OTP: the boot-login
        // state survives recreation like the other Compose state, so the
        // user is not dropped to Home. (v2.1.29 Bug 5) The restored
        // account stack only stands when Account was the visible
        // module (the mid-OTP case); otherwise boot login resets to
        // Login — a stale stack from another module must not sit
        // under, or instead of, the login gate.
        if (restoredBootLogin) {
            bootLoginActive = true
            avm.bootLoginMode = true
            if (!(restoreModule == "account" && restoredAccountStack.isNotEmpty())) {
                composeHomeView.visibility = View.GONE
                composeBrowseView.visibility = View.GONE
                if (::composeProvidersView.isInitialized) composeProvidersView.visibility = View.GONE
                composeAccountView.visibility = View.VISIBLE
                avm.navigateAsRoot(AccountDestination.Login)
            }
        }
        AccountUiHost.attach(composeAccountView, avm)

        val pvm = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return ProvidersViewModel(zaynEngine, engineStore, form, ::onComposeProvidersNavigate) as T
                }
            },
        )[ProvidersViewModel::class.java]
        providersViewModel = pvm
        pvm.onNavigate = ::onComposeProvidersNavigate
        pvm.updateEngine(zaynEngine)
        pvm.formFactor = form
        // (v2.1.29 account provider state) Every successful toggle
        // schedules the debounced account snapshot push.
        pvm.onProviderToggled = { accountViewModel?.scheduleCloudBackup() }
        // Providers-screen Settings writes (plugAutoUpd, order)
        // sync too — they used to wait for an unrelated trigger.
        pvm.onSettingsChanged = { accountViewModel?.scheduleCloudBackup() }
        pvm.onProviderLoadFinished = {
            runOnUiThread { homeViewModel?.onReturnedToHome() }
        }
        composeProvidersView = findViewById(R.id.compose_providers)
        val restoredProvidersStack = savedInstanceState?.getString("composeProvidersStack")
            ?.let { ProvidersDestination.decodeStack(it) }.orEmpty()
        if (restoredProvidersStack.isNotEmpty() && restoreModule == "providers") {
            composeHomeView.visibility = View.GONE
            composeBrowseView.visibility = View.GONE
            composeAccountView.visibility = View.GONE
            composeProvidersView.visibility = View.VISIBLE
            pvm.restoreStack(restoredProvidersStack)
        }
        ProvidersUiHost.attach(composeProvidersView, pvm)

        val playerEngine = object : PlayerEngine {
            override suspend fun call(method: String, params: JSONObject): JSONObject {
                return zaynEngine.call(method, params, null)
            }
        }
        val plvm = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return PlayerViewModel(playerEngine) as T
                }
            },
        )[PlayerViewModel::class.java]
        playerViewModel = plvm
        plvm.updateEngine(playerEngine)
        composePlayerView = findViewById(R.id.compose_player)
        composePlayerView.visibility = View.GONE
        // Toolbar / opening-overlay Back re-dispatches through the
        // normal Back path: the player branch pops panels first, then
        // exits the player (exitNativePlayer).
        PlayerUiHost.attach(composePlayerView, plvm) {
            onBackPressedDispatcher.onBackPressed()
        }
        plvm.onServerSelected = { link -> replayFromServer(link) }
        plvm.onSourcesRequested = { fetchSourcesForCurrentPlay() }
        // (v2.1.29) Episodes panel / Next-episode switch and the
        // in-player open-in-external button route back here: this
        // activity owns the episode rows, the play starter and
        // lastPlayParams.
        plvm.onEpisodeSelected = { episode -> onPlayerEpisodeSelected(episode) }
        plvm.onOpenExternalPlayer = { openCurrentPlayExternal() }
        plvm.onRetryPlayback = { retryCurrentPlay() }
        playerPipManager = ZaynPictureInPictureManager(
            activity = this,
            scope = plvm.viewModelScope,
            onTogglePlayback = { plvm.togglePlayback() },
            onPausePlayback = { plvm.pausePlayback() },
        )
        playerPipManager?.register()

        // (v2.7.1 ban popup) Overlay host + instant persisted state:
        // a known-banned account sees the popup from the first
        // frame (above the splash), before any poll answers. The
        // watcher itself starts in onResume.
        composeBannedView = findViewById(R.id.compose_banned)
        BannedUiHost.attach(
            composeBannedView,
            bannedUiState,
            onCheckAgain = { pollBanStatusNow() },
            onRequestUnban = { requestUnbanByEmail() },
        )
        applyPersistedBannedState()

        // Home is the default screen. A restored stack above already made
        // its view visible; otherwise show Home — unless the boot login
        // is showing (decideBootLogin / restoredBootLogin).
        if (!bootLoginActive && composeAccountView.visibility != View.VISIBLE &&
            composeBrowseView.visibility != View.VISIBLE &&
            composeProvidersView.visibility != View.VISIBLE
        ) {
            composeHomeView.visibility = View.VISIBLE
        }

        // (Phase 5A) Boot login decision, once the engine exists: the
        // encrypted-store token is the synchronous signed-in truth, so
        // no bridge round-trip is needed. Signed-in -> nothing (Compose
        // Home is the boot screen); signed-out -> native Compose Login.
        // (v2.1.29 Bug 5) It runs AFTER every module restore above
        // and wins over them: a signed-out user with a restored
        // Browse/Providers/Account stack lands on Login, never past
        // the gate.
        decideBootLogin(coldStart = savedInstanceState == null)

        // (v2.1.29) Notification permission: once, only when Home
        // is actually showing (signed-in entry — never before
        // login). showHome() covers the post-login entry.
        // (v2.1.33) Deferred until the splash fades (hideSplashOverlay)
        // so no system dialog pops over the splash.

        // (v2.1.27 Fix 5) Launch auto-update popup: runs the boot
        // update check and pops the changelog dialog when a newer
        // release exists. HomeViewModel runs its own boot check for
        // the banner; this one fetches the full record (changelog)
        // the banner check does not keep.
        // (v2.1.33) Update popup check also deferred to splash end.

        // (v2.1.33) Splash hide check: providers have been loading
        // behind the splash since onCreate began. (v2.4.0) Cold
        // start only — a recreate/restore shows no splash at all.
        if (savedInstanceState == null) {
            splashHandler.postDelayed(splashHideCheck, 50)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // (v2.7.1 ban popup) Back is swallowed while the
                // banned overlay shows — it is non-dismissible.
                if (bannedShowing) return
                // (v2.1.33) Back does nothing while the splash shows.
                if (splashOverlay?.visibility == View.VISIBLE) return
                // (v2.1.74) Pending-navigation settle: a posted
                // module switch must land before Back decides, or
                // Back acts on the stale module underneath it.
                if (pendingNavCount > 0 && backSettleAttempts < 20) {
                    // (v2.11.5 back fix) One replay only: extra
                    // presses during a transition are dropped, not
                    // queued to pop pages the user opens next.
                    if (!backSettlePending) {
                        backSettlePending = true
                        backSettleAttempts++
                        mainHandler.postDelayed({
                            backSettlePending = false
                            onBackPressedDispatcher.onBackPressed()
                        }, 50L)
                    }
                    return
                }
                backSettleAttempts = 0
                // (v2.1.74) Back during a play starter (external leg
                // / download open, player not yet visible) cancels
                // the starter and stays on this screen.
                val playerVisible = ::composePlayerView.isInitialized &&
                    composePlayerView.visibility == View.VISIBLE
                if (!playerVisible &&
                    (starterJob?.isActive == true || downloadPlayJob?.isActive == true)
                ) {
                    starterJob?.cancel()
                    downloadPlayJob?.cancel()
                    downloadPlayToken++
                    starterToken++
                    starterInFlightKey = null
                    currentPlay = null
                    lastPlayParams = null
                    noteNavigation()
                    return
                }
                // (Phase 6) Every screen is native: Back pops the topmost
                // panel/modal, then the module back stack. (v2.1.23) At
                // a module root Back goes HOME first (same path as the
                // dock Home button); only on Home itself does Back
                // double-back to exit. Boot login is the exception
                // (Phase-5A): a signed-out user at boot login must
                // double-back to exit, never Home. No JS back path exists.
                if (::composePlayerView.isInitialized && composePlayerView.visibility == View.VISIBLE) {
                    val plvm = playerViewModel
                    if (plvm != null && plvm.popBack()) { noteNavigation(); return }
                    noteNavigation()
                    exitNativePlayer()
                    return
                }
                if (::composeProvidersView.isInitialized && composeProvidersView.visibility == View.VISIBLE) {
                    val pvm = providersViewModel
                    if (pvm != null && pvm.popBack()) { noteNavigation(); return }
                    if (inBackCooldown()) { noteNavigation(); return }
                    noteNavigation()
                    // (v2.1.74) Entered from Settings: back there.
                    if (providersReturnToSettings) {
                        providersReturnToSettings = false
                        showAccountView(AccountDestination.SettingsHub)
                    } else {
                        showHome()
                    }
                    return
                }
                if (::composeAccountView.isInitialized && composeAccountView.visibility == View.VISIBLE) {
                    val avm = accountViewModel
                    if (avm != null && avm.popBack()) { noteNavigation(); return }
                    // (v2.1.23) Account root: Back goes Home first —
                    // EXCEPT in boot-login mode (Phase-5A): a signed-out
                    // user at boot login double-backs to exit, never
                    // Home (same toast + second-press-exits as before).
                    if (avm != null && !avm.bootLoginMode && !avm.profileGateMode) {
                        if (inBackCooldown()) { noteNavigation(); return }
                        noteNavigation()
                        showHome()
                        return
                    }
                    if (inBackCooldown()) { noteNavigation(); return }
                    val now = SystemClock.uptimeMillis()
                    if (now - lastAccountBackPress < 2000) {
                        finish()
                    } else {
                        lastAccountBackPress = now
                        Toast.makeText(this@MainActivity, ZaynI18n.t("Press Back again to exit", "বের হতে আবার Back চাপুন"), Toast.LENGTH_SHORT).show()
                    }
                    return
                }
                if (::composeBrowseView.isInitialized && composeBrowseView.visibility == View.VISIBLE) {
                    val bvm = browseViewModel
                    if (bvm != null && bvm.popBack()) { noteNavigation(); return }
                    if (inBackCooldown()) { noteNavigation(); return }
                    noteNavigation()
                    // (v2.1.23) Browse root: Back goes Home first.
                    showHome()
                    return
                }
                if (::composeHomeView.isInitialized && composeHomeView.visibility == View.VISIBLE) {
                    // (v2.1.29 Bug 9) The provider-picker sheet is
                    // plain Home state: Back closes it first, like
                    // every other sheet — it must not arm/execute
                    // the double-back exit underneath it.
                    if (homeViewModel?.uiState?.value?.showPicker == true) {
                        homeViewModel?.setPickerVisible(false)
                        noteNavigation()
                        return
                    }
                    if (inBackCooldown()) { noteNavigation(); return }
                    val now = SystemClock.uptimeMillis()
                    if (now - lastComposeBackPress < 2000) {
                        finish()
                    } else {
                        lastComposeBackPress = now
                        Toast.makeText(this@MainActivity, ZaynI18n.t("Press Back again to exit", "বের হতে আবার Back চাপুন"), Toast.LENGTH_SHORT).show()
                    }
                    return
                }
                // No Compose view is visible (should not happen): treat
                // as the Home root — double-back to exit.
                if (inBackCooldown()) { noteNavigation(); return }
                val now = SystemClock.uptimeMillis()
                if (now - lastComposeBackPress < 2000) {
                    finish()
                } else {
                    lastComposeBackPress = now
                    Toast.makeText(this@MainActivity, ZaynI18n.t("Press Back again to exit", "বের হতে আবার Back চাপুন"), Toast.LENGTH_SHORT).show()
                }
            }
        })
    }
    // ---- (v2.1.33) The ONE splash overlay ----

    private val splashHideCheck = object : Runnable {
        override fun run() {
            val overlay = splashOverlay ?: return
            if (overlay.visibility != View.VISIBLE) return
            val elapsed = SystemClock.elapsedRealtime() - splashStartMs
            val providersReady = ::zaynEngine.isInitialized && zaynEngine.engineReady
            // (v2.1.80 owner: opening took too long) The old fixed
            // ~3 s minimum (6 s cap) WAS the opening delay: Home
            // already paints instantly from the disk feed/provider
            // cache behind the splash. Show the splash only for a
            // brief brand beat, then open as soon as providers are
            // ready — and never hold past 1.8 s (Home keeps loading
            // in place, honestly, on a slow first launch).
            if (elapsed >= 600 && (providersReady || elapsed >= 1800)) {
                hideSplashOverlay()
            } else {
                splashHandler.postDelayed(this, 50)
            }
        }
    }

    private fun setupSplashOverlay(restored: Boolean) {
        // (v2.4.0 owner) The splash is a cold-start screen only.
        // On a recreate/restore (theme or layout pick, process-death
        // restore) the previous screen returns instantly — never
        // the splash again, and the status bar is never hidden.
        if (restored) {
            val overlay = findViewById<View>(R.id.splash_overlay)
            splashOverlay = overlay
            overlay.visibility = View.GONE
            return
        }
        // Clean splash: hide ONLY the status bar while it shows
        // (restored in hideSplashOverlay). The navigation bar is
        // untouched, so the bottom stays full-screen with no strip.
        WindowInsetsControllerCompat(window, window.decorView)
            .hide(WindowInsetsCompat.Type.statusBars())
        // The 3 s counts from when the splash is actually on screen
        // (first frame), not from onCreate start.
        splashStartMs = SystemClock.elapsedRealtime()
        val overlay = findViewById<View>(R.id.splash_overlay)
        splashOverlay = overlay
        overlay.post { splashStartMs = SystemClock.elapsedRealtime() }
        // Splash design No.4 "Halo Ring": expanding ring
        // (scale 1 -> 1.22, alpha .4 -> 0, 2.6s ease-out, loop)
        // + 5 wave dots (1.6s, .15s stagger, rise + brighten).
        val halo = overlay.findViewById<View>(R.id.splash_halo_pulse)
        for (anim in listOf(
            ObjectAnimator.ofFloat(halo, View.SCALE_X, 1f, 1.22f),
            ObjectAnimator.ofFloat(halo, View.SCALE_Y, 1f, 1.22f),
            ObjectAnimator.ofFloat(halo, View.ALPHA, 0.4f, 0f),
        )) {
            anim.duration = 2600
            anim.interpolator = DecelerateInterpolator()
            anim.repeatCount = ValueAnimator.INFINITE
            anim.start()
            splashAnimators.add(anim)
        }
        val risePx = -4f * resources.displayMetrics.density
        val dotIds = listOf(
            R.id.splash_dot1, R.id.splash_dot2, R.id.splash_dot3,
            R.id.splash_dot4, R.id.splash_dot5,
        )
        for ((index, id) in dotIds.withIndex()) {
            val dot = overlay.findViewById<View>(id)
            for (anim in listOf(
                ObjectAnimator.ofFloat(dot, View.SCALE_X, 0.85f, 1.15f, 0.85f),
                ObjectAnimator.ofFloat(dot, View.SCALE_Y, 0.85f, 1.15f, 0.85f),
                ObjectAnimator.ofFloat(dot, View.ALPHA, 0.22f, 1f, 0.22f),
                ObjectAnimator.ofFloat(dot, View.TRANSLATION_Y, 0f, risePx, 0f),
            )) {
                anim.duration = 1600
                anim.interpolator = AccelerateDecelerateInterpolator()
                anim.repeatCount = ValueAnimator.INFINITE
                anim.startDelay = index * 150L
                anim.start()
                splashAnimators.add(anim)
            }
        }
    }

    private fun hideSplashOverlay() {
        val overlay = splashOverlay ?: return
        splashAnimators.forEach { it.cancel() }
        splashAnimators.clear()
        overlay.animate()
            .alpha(0f)
            .setDuration(150)
            .withEndAction {
                overlay.visibility = View.GONE
                overlay.alpha = 1f
                // Splash done: status bar back, icon colour per mode.
                if (!isPlayerFullscreen) {
                    WindowInsetsControllerCompat(window, window.decorView)
                        .show(WindowInsetsCompat.Type.statusBars())
                    applySystemBarAppearance()
                }
                maybeShowUpdatePopup()
            }
            .start()
    }

    /** Persist the Compose stacks across recreation / process death.
     *  (v2.1.29 Bug 5) Only the VISIBLE module's stack is saved,
     *  with the module named: saving all three let a stale stack
     *  from a module the user had left win the restore (and, for
     *  Providers, hide the boot login). While the player is up,
     *  the visible module is the screen it will return to.
     *  bootLoginActive always rides along so a mid-OTP kill
     *  restores the boot login, not Home. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        homeViewModel?.uiState?.value?.selectedKey?.let { outState.putString("composeSelectedKey", it) }
        val visibleModule = visibleModuleName()
        outState.putString("composeVisibleModule", visibleModule)
        outState.putBoolean("bootLoginActive", bootLoginActive)
        // (v2.1.36) Profile boot gate survives recreation too.
        outState.putBoolean(
            "profileGateMode",
            accountViewModel?.profileGateMode == true,
        )
        when (visibleModule) {
            "browse" -> browseViewModel?.uiState?.value?.backStack?.let { stack ->
                if (stack.isNotEmpty()) {
                    outState.putString("composeBrowseStack", BrowseDestination.encodeStack(stack))
                }
            }
            "account" -> accountViewModel?.uiState?.value?.backStack?.let { stack ->
                if (stack.isNotEmpty()) {
                    outState.putString("composeAccountStack", AccountDestination.encodeStack(stack))
                }
            }
            "providers" -> providersViewModel?.uiState?.value?.backStack?.let { stack ->
                if (stack.isNotEmpty()) {
                    outState.putString("composeProvidersStack", ProvidersDestination.encodeStack(stack))
                }
            }
        }
    }

    /** Which module is on screen ("home" when none/other). While
     *  the player is visible this is its return screen. */
    private fun visibleModuleName(): String {
        val view = if (::composePlayerView.isInitialized &&
            composePlayerView.visibility == View.VISIBLE
        ) {
            playerReturnView
        } else {
            currentVisibleComposeView()
        }
        return when {
            ::composeBrowseView.isInitialized && view == composeBrowseView -> "browse"
            ::composeAccountView.isInitialized && view == composeAccountView -> "account"
            ::composeProvidersView.isInitialized && view == composeProvidersView -> "providers"
            else -> "home"
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // (v1.0.12 §4) Config-change detection, logged: the rotation churn
        // (1082x2396 → 2398x5308 → 2392x1080) is expected layout churn, and
        // the surface state machine ignores the transient sizes.
        EngineLogger.log(
            "player",
            "config changed orientation=${newConfig.orientation} fullscreen=$isPlayerFullscreen",
        )
        // (v2.4.0 owner; v2.4.1 System theme restored) No recreate
        // on a uiMode difference: in explicit Dark/Light newConfig
        // carries the PHONE's mode, not the app's, and in System
        // mode Compose re-themes from the new configuration in
        // place — comparing modes armed a spurious recreate on
        // every player rotation in White mode on a Dark-mode
        // phone, and the exit recreate flashed the splash. The
        // bars stay transparent; icon contrast follows the
        // effective mode in applySystemBarAppearance below.
        if (isPlayerFullscreen) {
            reassertNativeStage()
        } else {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            applySystemBarAppearance()
        }
        // The rotation re-lays the window and drops the immersive hide:
        // re-hide the bars while the player is fullscreen (posted so it
        // runs after the new layout is applied).
        if (isPlayerFullscreen) {
            setImmersiveMode(true)
            window.decorView.post { if (isPlayerFullscreen) setImmersiveMode(true) }
            // The stage moved: the native video surface is fullscreen, so
            // re-apply its full-window rect after layout.
            window.decorView.post { if (isPlayerFullscreen) reassertNativeStage() }
            // (v1.0.14 G3) Rotation can lose the SurfaceTexture while the
            // surface looks fine — verify it 200 ms after layout and recover
            // if it is gone (postSurfaceCheck does both, either engine).
            postSurfaceCheck()
        }
    }

    // (v1.0.25 E) Selection backstop: finish any floating text-selection
    // ActionMode (Copy / Select all / Web search / Share) the moment it
    // starts, so it can never appear over display text. OPEN POINT: this
    // also finishes the ActionMode a text input raises for its own
    // long-press paste menu — see the file header comment; if on-phone
    // G17 proves that menu dead, delete ONLY this override.
    override fun onActionModeStarted(mode: ActionMode?) {
        mode?.finish()
    }

    override fun onPause() {
        super.onPause()
        // (v2.7.1 ban popup) Stop the ban watcher while paused;
        // onResume restarts it with an immediate poll.
        stopBanPolling()
        stopUpdatePopupWatcher()
        if (!isInPictureInPictureMode) stopSystemVolumeObserver()
        // (v1.0.14 G2) Remember whether playback was playing BEFORE
        // pausing, so onResume can surface the paused state.
        wasPlayingAtPause = ::zaynPlayer.isInitialized && zaynPlayer.isPlaying()
        // Phase C: pause playback too (audio must not keep playing when
        // the user leaves the app).
        if (::zaynPlayer.isInitialized && !isInPictureInPictureMode) zaynPlayer.pauseForBackground()
        // (v1.0.12 §8) Activity state for the diagnostics lines.
        if (::zaynPlayer.isInitialized) zaynPlayer.activityState = "paused"
        // (v2.1.38 perf) Land any batched healed titles before the
        // process can be killed in the background (off-main; the
        // 1.5 s debounce normally beat this already).
        healedFlushHandler.removeCallbacks(healedFlushRunnable)
        engineScope.launch { flushHealedTitles() }
    }

    override fun onResume() {
        super.onResume()
        // (plugin-auto round; v2.11.7 owner order) Silent
        // automatic repo/plugin update on EVERY open/resume:
        // force bypasses the 6 h periodic throttle (60 s
        // attempt floor + dead-repo backoff still apply
        // inside the engine). No toast, no UI change.
        if (::zaynEngine.isInitialized) {
            zaynEngine.scheduleAutoPluginUpdate("resume", force = true)
            zaynEngine.scheduleAutoRepoRefresh("resume")
        }
        // (v2.9.7) Offline queue: a persisted dirty flag (repo
        // deleted offline, app killed in the debounce) retries
        // its account push on resume.
        accountViewModel?.retryDirtySync()
        // (v2.7.1 ban popup) Ban watcher: immediate poll now, then
        // every 15 s while resumed (signed-in accounts only).
        startBanPolling()
        startUpdatePopupWatcher()
        startSystemVolumeObserver()
        // (v0.2.6) Re-point CommonActivity at this activity on every
        // resume, so plugins always see the live one.
        CommonActivity.setActivityInstance(this)
        // Returning to the activity (e.g. after the transient bars were
        // swiped in, or after another app) must not leave the status bar
        // visible over fullscreen video.
        if (isPlayerFullscreen) setImmersiveMode(true)
        // (v2.1.34) Safety: outside the player and after the splash,
        // the status bar is always visible with mode-correct icons.
        if (!isPlayerFullscreen && splashOverlay?.visibility != View.VISIBLE) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            WindowInsetsControllerCompat(window, window.decorView)
                .show(WindowInsetsCompat.Type.statusBars())
            applySystemBarAppearance()
        }
        if (::zaynPlayer.isInitialized) zaynPlayer.activityState = "resumed"
        // (v1.0.12 §9) Activity-resume recovery: returning from another app
        // must not leave the hole closed — re-assert it and re-report the
        // stage rect while fullscreen.
        if (isPlayerFullscreen) {
            reassertNativeStage()
            // (v1.0.14 G2) Verify the surface itself, not just the hole: a
            // texture lost while backgrounded is never detected otherwise.
            // (v1.0.14 G3 shape, reused here.)
            postSurfaceCheck()
            if (wasPlayingAtPause) {
                // Tap-to-resume (never auto-resume): push the paused state
                // so the player UI shows the paused toggle instead of a
                // silently frozen frame. The user taps play to resume.
                val snapshot = if (::zaynPlayer.isInitialized) zaynPlayer.stateSnapshot() else null
                if (snapshot != null) {
                    EngineLogger.log("player", "activity resume — was playing at pause, surfacing paused state (tap to resume)")
                    playerViewModel?.onEngineEvent("playerState", snapshot)
                }
            }
        }
        wasPlayingAtPause = false
    }

    override fun onDestroy() {
        stopFrameProbe()
        // (stability audit) Do not hand plugins a destroyed activity
        // until the next resume re-points CommonActivity.
        if (CommonActivity.activity === this) {
            CommonActivity.setActivityInstance(null)
        }
        splashHandler.removeCallbacks(splashHideCheck)
        splashAnimators.forEach { it.cancel() }
        splashAnimators.clear()
        // (Phase 5B native Player) Unregister the PiP RemoteAction receiver.
        playerPipManager?.unregister()
        stopSystemVolumeObserver()
        // (v2.1.27 Fix 5) Dismiss the auto-update popup so its window
        // cannot leak across destroy.
        updatePopupDialog?.dismiss()
        updatePopupDialog = null
        // Stop the IO scope (in-flight engine calls cancel with it).
        engineScope.cancel()
        // Phase C: release the player + stop downloads.
        if (::zaynPlayer.isInitialized) zaynPlayer.release()
        if (::zaynDownloads.isInitialized) zaynDownloads.shutdown()
        super.onDestroy()
    }

    /**
     * Engine bridge dispatcher (phase B): all methods live in ZaynEngine
     * (E1–E11 + E26–E28 real; the rest engine_not_ready until Phase C).
     * Runs on the IO coroutine scope — never on the main thread.
     */
    private fun engineError(code: String, message: String): JSONObject =
        JSONObject().put("ok", false).put("code", code).put("message", message)

    /**
     * (Phase 6) Engine event fan-out — native only. The page's
     * `window.__zaynEvent` channel is gone with the WebView; the only
     * native subscriber is the Compose player (playerState /
     * playerTracksChanged / subtitleCues / playerFirstFrame /
     * playerEnded). Every other event (pluginsChanged, downloads, ...)
     * is consumed by the ViewModels calling the engine directly, so
     * there is no queue and no readiness probe any more.
     */

    // (v1.0.22 C ITEM 8) System volume, both ways: the player writes
    // STREAM_MUSIC (see ZaynPlayer applySystemVolume) and
    // this observer reports outside changes (hardware buttons / system
    // UI) back into the player, so the player UI follows the system
    // volume. The echo of the player's own write cannot loop: the
    // observer only fires when the fraction actually changed.
    private fun systemVolumeFraction(am: AudioManager): Float {
        return try {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        } catch (e: Exception) {
            -1f
        }
    }

    private fun startSystemVolumeObserver() {
        if (systemVolumeObserver != null) return
        val am = try {
            getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        } catch (e: Exception) {
            null
        } ?: return
        lastSystemVolumeFrac = systemVolumeFraction(am)
        systemVolumeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                val frac = systemVolumeFraction(am)
                if (frac < 0f || frac == lastSystemVolumeFrac) return
                lastSystemVolumeFrac = frac
                if (::zaynPlayer.isInitialized) zaynPlayer.onSystemVolumeChanged(frac)
            }
        }
        try {
            contentResolver.registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                systemVolumeObserver!!,
            )
        } catch (e: Exception) {
            systemVolumeObserver = null
            EngineLogger.log("player", "system volume observer register failed ${ZaynLogRedactor.redactText(e.message)}")
        }
    }

    private fun stopSystemVolumeObserver() {
        systemVolumeObserver?.let {
            try {
                contentResolver.unregisterContentObserver(it)
            } catch (e: Exception) {
            }
        }
        systemVolumeObserver = null
    }

    private fun pushEngineEvent(name: String, data: JSONObject) {
        if (!data.has("v")) data.put("v", 1)
        runOnUiThread {
            // (v2.1.33) Real update-download progress into the popup.
            if (name == "updateDownloadProgress" && updatePopupDownloading) {
                val pct = data.optInt("pct", -1)
                val done = data.optLong("downloadedBytes", 0)
                val total = data.optLong("totalBytes", -1)
                updatePopupProgressBar?.let { bar ->
                    if (pct >= 0) { bar.isIndeterminate = false; bar.progress = pct }
                }
                updatePopupProgressText?.text = when {
                    pct >= 0 && total > 0 -> "$pct% • ${formatMb(done)} / ${formatMb(total)}"
                    done > 0 -> formatMb(done)
                    else -> updatePopupProgressText?.text
                }
            }
            // (v2.6.4 fast-play) Background servers appended
            // during playback update the Sources list live —
            // same panel, same look, only more rows arrive.
            // (plugin-auto round) Silent plugin update landed:
            // refresh Home tabs + Providers rows from local
            // state; never force a feed reload or show a toast.
            if (name == "pluginsUpdated") {
                homeViewModel?.onPluginsUpdatedSilently()
                providersViewModel?.onPluginsUpdatedSilently()
            }
            if (name == "sourcesUpdated") {
                val lp = lastPlayParams
                if (lp != null &&
                    data.optString("url") == lp.optString("url") &&
                    data.optString("providerName") == lp.optString("providerName") &&
                    data.optString("ep") == lp.optString("ep")
                ) {
                    playerViewModel?.setSources(parseLinks(data.optJSONArray("links")))
                }
            }
            playerViewModel?.onEngineEvent(name, data)
        }
    }

    private fun formatMb(bytes: Long): String =
        String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)

    /** (repo-fix-2 stale frame) The surface may only show once the
     *  current play has rendered a frame: the TextureView keeps the
     *  previous title's last frame after stop(), and an ungated VISIBLE
     *  at stage-open re-exposed it before the new stream's first frame.
     *  ZaynPlayer owns the flag (armed at stop/play, cleared on first
     *  frame); INVISIBLE keeps the layout size, so the prepare gate +
     *  stage rect still work while hidden.
     *  (test build 3 — black screen/audio-only) Except when no
     *  SurfaceTexture exists at all: only VISIBLE can create one, so a
     *  no-texture stage-open must be VISIBLE (a fresh texture is black,
     *  not a stale frame) — otherwise no first frame can ever fire. */
    private fun surfaceTargetVisibility(): Int {
        if (!::playerSurface.isInitialized || playerSurface.surfaceTexture == null) return View.VISIBLE
        if (::zaynPlayer.isInitialized && zaynPlayer.awaitingFirstFrame) return View.INVISIBLE
        return View.VISIBLE
    }

    /**
     * (v2.3.9 owner) Portrait video plays in portrait mode —
     * ONLY such videos. The engine reports the real display
     * size on every video-size change; a taller-than-wide video
     * rotates the phone player to sensor portrait (both portrait
     * directions, mirroring sensor landscape), and a landscape
     * or square video rotates it back. No-op when the requested
     * orientation already matches (adaptive rendition switches
     * re-report the same aspect), outside the player, and on
     * tablet/TV (their form orientation is untouched). Main
     * thread only. The rotation itself is handled by
     * onConfigurationChanged (stage re-assert + immersive
     * re-hide); configChanges keeps the activity alive.
     */
    private fun applyPlayerOrientationForVideo(videoW: Int, videoH: Int) {
        if (!isPlayerFullscreen) return
        if (videoW <= 0 || videoH <= 0) return
        if (formFactor() != "phone") return
        val portrait = videoH > videoW
        if (portrait == playerPortraitVideo) return
        playerPortraitVideo = portrait
        requestedOrientation = if (portrait) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        EngineLogger.log(
            "player",
            "orientation ${if (portrait) "portrait" else "landscape"} for video ${videoW}x$videoH",
        )
    }

    /**
     * (Phase 6) Native player stage — no page, no stage-hole contract.
     * The video surface is fullscreen while a play is active:
     * enterNativePlayer() sizes the TextureView to the full window,
     * rotates to sensor landscape and shows the Compose controls;
     * exitNativePlayer() stops playback, saves progress and restores
     * the previous screen. The b5b34bb6 SurfaceTexture rule is kept:
     * surfaceTargetVisibility() still gates VISIBLE/INVISIBLE on the
     * first frame. enter/exit are main-thread-only.
     */
    private fun enterNativePlayer(play: CurrentPlay) {
        // (v2.1.92) Enrichment parks for the whole play, not 45 s.
        TitleEnricher.setPlaybackActive(true)
        // (v2.1.29) An episode switch re-enters while the player is
        // already visible: keep the original return screen instead
        // of overwriting it with null (exit would go Home, not back
        // to Details).
        currentVisibleComposeView()?.let { returnView ->
            playerReturnView = returnView
            playerReturnBrowseStack =
                if (::composeBrowseView.isInitialized && returnView == composeBrowseView) {
                    browseViewModel?.uiState?.value?.backStack?.toList()
                } else {
                    null
                }
        }
        // (v2.3.9 owner) A fresh play starts in sensor landscape
        // as always; if the video turns out portrait, the
        // playerVideoSize event rotates to portrait mode. An
        // episode switch re-enters while already fullscreen:
        // keep the current orientation (a portrait series must
        // not flip landscape->portrait on every episode; the
        // next size event corrects it if the new episode is
        // landscape).
        val wasFullscreen = isPlayerFullscreen
        isPlayerFullscreen = true
        if (!wasFullscreen) {
            playerPortraitVideo = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        setImmersiveMode(true)
        val decor = window.decorView
        val w = decor.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = decor.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        applyStageRectPx(0, 0, w, h)
        playerSurface.visibility = surfaceTargetVisibility()
        showOnly(composePlayerView)
        // (v2.1.29) Real episode metadata + the episode feed: the
        // season/episode/title were hardcoded nulls, and the
        // Episodes panel / Next-episode were never fed. Mapping
        // lives here because :player-ui cannot see EpisodeRow.
        // released stays null — the details reply's date is not
        // parsed into EpisodeRow, and no date is invented.
        val currentRow = play.episodes.getOrNull(play.episodeIndex)
        playerViewModel?.setMetadata(
            title = play.title,
            streamTitle = play.title,
            providerName = play.providerName,
            releaseInfo = play.releaseInfo,
            seasonNumber = currentRow?.season,
            episodeNumber = currentRow?.episode,
            episodeTitle = currentRow?.name?.takeIf { it.isNotBlank() },
            artworkUrl = play.poster.takeIf { it.isNotBlank() },
            isSeries = play.isSeries,
            playUrl = play.url,
        )
        playerViewModel?.setEpisodes(
            play.episodes.mapIndexed { index, row ->
                PlayerEpisode(
                    id = index.toString(),
                    season = row.season,
                    episode = row.episode,
                    title = row.name.ifBlank {
                        "Episode ${row.episode ?: (index + 1)}"
                    },
                    thumbnail = row.posterUrl.ifBlank { null },
                    overview = row.description.ifBlank { null },
                    released = null,
                    dub = row.dub,
                )
            },
            play.episodeIndex,
        )
        // (v2.1.29) A new play/episode must not inherit the
        // previous one's server list (fetch-on-open checks
        // hasSources, so a stale list would never refresh).
        playerViewModel?.setSources(emptyList())
        playerViewModel?.setSourcesAvailable(true)
        playerViewModel?.onStageVisible()
        startFrameProbe()
        postSurfaceCheck()
    }

    private fun exitNativePlayer(
        stopPlayback: Boolean = true,
        saveProgress: Boolean = true,
    ) {
        // (Phase 6) Port of JS exitPlayerCleanup (zaynplay-app.html:8891):
        // save progress, stop the player (unless PiP keeps it playing),
        // restore the system brightness + the form orientation, hide the
        // surface + controls, and return to the screen the player came
        // from (Home when there is none).
        if (playerViewModel?.isInPip != true) {
            TitleEnricher.setPlaybackActive(false)
            playerViewModel?.onStageHidden()
        }
        val wasFullscreen = isPlayerFullscreen
        // (v2.1.29) saveProgress=false on a failed/external episode
        // switch: currentPlay already names the NEW episode while
        // the position is still the old one's — saving would write
        // the old position under the new episode's key.
        if (wasFullscreen && saveProgress) saveCurrentProgress()
        val inPip = playerViewModel?.isInPip == true
        // (v2.1.24 B1) A play still resolving must not start after the user
        // left: cancel the starter job and bump the token so a late resolve
        // is recognised as stale. The stop below only stops media that is
        // already playing — it cannot stop a resolve that has not finished.
        starterJob?.cancel()
        ++starterToken
        sourcesJob?.cancel()
        if (stopPlayback && !inPip && ::zaynEngine.isInitialized) {
            engineScope.launch {
                runCatching {
                    zaynEngine.call("playerControl", JSONObject().put("action", "stop"), null)
                }
            }
        }
        val attrs = window.attributes
        attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = attrs
        // (v2.6.5 playback) Exit ends any volume boost too
        // (PiP keeps playing, so it keeps its level).
        if (!inPip) playerViewModel?.resetVolumeBoost()
        isPlayerFullscreen = false
        // (v2.3.9) Portrait-mode play ends with the player; the
        // form orientation below restores the normal screen.
        playerPortraitVideo = false
        // (v2.4.0 owner) No deferred re-theme on exit and no
        // recreate: Back from the player returns straight to the
        // page. (v2.4.1) In System mode the phone may have flipped
        // Dark/White while the player hid the bars, so re-apply
        // the bar-icon contrast for the effective mode on exit.
        requestedOrientation = formOrientation(formFactor())
        setImmersiveMode(false)
        applySystemBarAppearance()
        if (!inPip) stopFrameProbe()
        playerSurface.visibility = View.GONE
        playerViewModel?.setSourcesAvailable(false)
        playerViewModel?.setSources(emptyList())
        val target = playerReturnView
        val returnBrowseStack = playerReturnBrowseStack
        playerReturnView = null
        playerReturnBrowseStack = null
        if (::composeBrowseView.isInitialized && target == composeBrowseView &&
            !returnBrowseStack.isNullOrEmpty()
        ) {
            browseViewModel?.restorePlayerReturnStack(returnBrowseStack)
        }
        currentPlay = null
        lastPlayParams = null
        if (target != null) {
            showOnly(target)
            when {
                target == composeHomeView -> homeViewModel?.onReturnedToHome()
                // (v2.1.29 Bug 22) Returning from the player is not
                // an "entry", so nothing re-read progress: Library /
                // Details / CW showed pre-play resume labels, and
                // Downloads showed pre-play state. Refresh the
                // module actually returned to.
                ::composeBrowseView.isInitialized && target == composeBrowseView -> {
                    browseViewModel?.refreshProgress()
                    val top = browseViewModel?.uiState?.value?.backStack?.lastOrNull()
                    if (top is BrowseDestination.Library || top is BrowseDestination.List) {
                        browseViewModel?.loadLibrary()
                    }
                }
                ::composeAccountView.isInitialized && target == composeAccountView -> {
                    val top = accountViewModel?.uiState?.value?.backStack?.lastOrNull()
                    if (top is AccountDestination.Downloads) {
                        accountViewModel?.loadDownloads()
                    }
                }
            }
        } else {
            showHome()
        }
    }

    /** Show one Compose screen, hide the other four. Main thread only. */
    private fun showOnly(view: View) {
        // (v2.1.41 smooth) Tab/module switch fades in fast (150ms,
        // layer alpha only); the player stays instant. Visibility
        // logic below is unchanged.
        val prevVisible = currentVisibleComposeView()
        if (prevVisible != null && prevVisible != view) {
            noteNavigation()
            lastModuleChangeAtMs = SystemClock.uptimeMillis()
        }
        if (::composeHomeView.isInitialized) composeHomeView.visibility = if (composeHomeView == view) View.VISIBLE else View.GONE
        if (::composeBrowseView.isInitialized) composeBrowseView.visibility = if (composeBrowseView == view) View.VISIBLE else View.GONE
        if (::composeAccountView.isInitialized) composeAccountView.visibility = if (composeAccountView == view) View.VISIBLE else View.GONE
        if (::composeProvidersView.isInitialized) composeProvidersView.visibility = if (composeProvidersView == view) View.VISIBLE else View.GONE
        if (::composePlayerView.isInitialized) composePlayerView.visibility = if (composePlayerView == view) View.VISIBLE else View.GONE
        if (prevVisible != null && prevVisible != view &&
            !(::composePlayerView.isInitialized && view == composePlayerView)
        ) {
            view.animate().cancel()
            view.alpha = 0f
            view.animate().alpha(1f).setDuration(180)
                .setInterpolator(android.view.animation.PathInterpolator(0.32f, 0.72f, 0f, 1f))
                .withEndAction { view.alpha = 1f }.start()
        } else {
            view.animate().cancel()
            view.alpha = 1f
        }
    }

    private fun currentVisibleComposeView(): View? {
        if (::composeHomeView.isInitialized && composeHomeView.visibility == View.VISIBLE) return composeHomeView
        if (::composeBrowseView.isInitialized && composeBrowseView.visibility == View.VISIBLE) return composeBrowseView
        if (::composeAccountView.isInitialized && composeAccountView.visibility == View.VISIBLE) return composeAccountView
        if (::composeProvidersView.isInitialized && composeProvidersView.visibility == View.VISIBLE) return composeProvidersView
        if (::composePlayerView.isInitialized && composePlayerView.visibility == View.VISIBLE) return composePlayerView
        return null
    }

    /** Home from anywhere (dock Home, sign-in completed, player exit). Main thread only. */
    private fun showHome() {
        bootLoginActive = false
        accountViewModel?.bootLoginMode = false
        accountViewModel?.profileGateMode = false
        if (!::composeHomeView.isInitialized) return
        showOnly(composeHomeView)
        // (v2.1.74) Never override the user's explicit choice with
        // a possibly stale stored key on a plain Home entry.
        readSavedProvider(allowOverride = false)
        homeViewModel?.onReturnedToHome()
        // (v2.1.28) A launch update popup that landed while Home was
        // hidden shows now, on this Home entry (once per launch).
        tryShowPendingUpdatePopup()
    }

    /**
     * (Phase 6) Native player starter — port of the page-JS startStream /
     * playFromServer / enterPlayerNow flow (old zaynplay-app.html:
     * openPlayer :5079, playFromServer :9660, startStream :9752,
     * enterPlayerNow :9644). Same engine calls, same params, same order:
     * external player first (PB.player), Manual mode resolves `links`
     * and shows the server sheet, Auto resolves `play` (the engine ranks
     * the fastest server itself). The player screen opens first with the
     * loading overlay up; a failed start exits it and toasts the engine
     * error. Duplicate-play guard + supersede token mirror the JS.
     */
    private fun startNativePlay(
        item: HomeItem,
        resumeSec: Int,
        episodeData: String?,
        episodeKey: String,
        episodes: List<EpisodeRow> = emptyList(),
        episodeIndex: Int = -1,
        // (v2.1.44) Details long-press "Play in external
        // player": this play only, setting untouched.
        forceExternal: Boolean = false,
    ) {
        TitleEnricher.setPlaybackActive(true) // (v2.1.93) gate from play start, not player entry
        // (v2.1.24 B11) Identity is url + provider + episode, not the title.
        // (v2.1.29) The episode index rides along: S1E1 -> S2E1 (or a
        // sub/dub switch) shares the "E1" key, and the duplicate
        // guard must not swallow that switch while a resolve runs.
        val playKey = "${item.url}|${item.providerName}|$episodeKey|$episodeIndex|$forceExternal"
        if (starterInFlightKey == playKey && starterJob?.isActive == true) return
        noteNavigation()
        // (v2.1.29) True when this play replaces one already on
        // screen (episode switch): failure/external exits then must
        // not save progress (see exitNativePlayer saveProgress).
        val wasPlayerVisible = ::composePlayerView.isInitialized &&
            composePlayerView.visibility == View.VISIBLE
        // (v2.1.24 B1) Supersede the previous starter: cancel its resolve so
        // it cannot start media after this play took over.
        starterJob?.cancel()
        sourcesJob?.cancel()
        val token = ++starterToken
        starterInFlightKey = playKey
        val isSeries = item.type.equals("series", ignoreCase = true)
        // (v2.1.43 season fix) Player year = the played episode's
        // real air year, else its season's earliest dated episode,
        // else the series year — playing season 4 no longer shows
        // season 1's year.
        val playRow = episodes.getOrNull(episodeIndex)
        val playYear = playRow?.airYear()?.toString()
            ?: playRow?.season?.let { s ->
                episodes.filter { it.season == s }
                    .mapNotNull { it.airYear() }.minOrNull()?.toString()
            }
            ?: item.year
        val releaseInfo = if (playYear.isNotBlank()) "${if (isSeries) "Series" else "Movie"} • $playYear" else null
        val play = CurrentPlay(
            title = item.title,
            url = item.url,
            providerName = item.providerName,
            poster = item.poster,
            epKey = episodeKey,
            isSeries = isSeries,
            releaseInfo = releaseInfo,
            item = item,
            episodes = episodes,
            episodeIndex = episodeIndex,
        )
        currentPlay = play
        lastPlayParams = buildPlayParams(item, episodeData, episodeKey, resumeSec, playRow)
        starterJob = engineScope.launch {
            try {
                val params = lastPlayParams ?: return@launch
                var externalLaunched = false
                // External player first (JS startStream), or forced
                // for this play by the Details long-press menu.
                if (forceExternal ||
                    engineStore.getSettingString("player", "internal") == "external"
                ) {
                    // (v2.2.4 owner) Explicit external choice gave NO
                    // feedback while links resolved (menu closed,
                    // nothing on screen for a long resolve) and on
                    // failure silently fell into the internal
                    // player — "click korleo external e jacche na".
                    // Say it is opening at once; explicit choice
                    // never silently opens internal on failure.
                    if (forceExternal) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                this@MainActivity,
                                ZaynI18n.t("Opening in \$arg0…", "\$arg0 দিয়ে খুলছে…", "arg0" to (engineStore.getSettingString("extApp", "VLC"))),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    val d0 = runCatching { zaynEngine.call("externalPlay", params, null) }.getOrNull()
                    if (token != starterToken) return@launch
                    // (v2.1.29) externalPlay replies ok({launched}) —
                    // the flag lives under data. Reading it at the
                    // top level always missed, so an external launch
                    // ALSO fell through into the internal player.
                    if (d0?.optJSONObject("data")?.optBoolean("launched", false) == true) {
                        externalLaunched = true
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                this@MainActivity,
                                ZaynI18n.t("Opening in \$arg0", "\$arg0 দিয়ে খুলছে", "arg0" to (engineStore.getSettingString("extApp", "VLC"))),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    if (!externalLaunched && token == starterToken) {
                        val reason = playErrorText(d0)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@MainActivity, reason, Toast.LENGTH_LONG).show()
                        }
                        if (forceExternal) {
                            // Explicit long-press choice: honest stop,
                            // never a silent internal-player open.
                            currentPlay = null
                            lastPlayParams = null
                            TitleEnricher.setPlaybackActive(false)
                            return@launch
                        }
                    }
                    // Setting-based external: fall through to the
                    // internal player on failure (JS), reason shown.
                }
                if (externalLaunched) {
                    currentPlay = null
                    lastPlayParams = null
                    TitleEnricher.setPlaybackActive(false)
                    // (v2.1.29) Episode switch with the external
                    // setting on: the internal player is still up
                    // showing the old episode — leave it (without
                    // saving the old position under the new key).
                    if (wasPlayerVisible) {
                        withContext(Dispatchers.Main) {
                            exitNativePlayer(stopPlayback = true, saveProgress = false)
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) { enterNativePlayer(play) }
                    if (engineStore.getSettingString("mode", "auto") == "manual") {
                        withContext(Dispatchers.Main) { playerViewModel?.setSourcesLoading(true, null) }
                        val d = runCatching { zaynEngine.call("links", params, null) }.getOrNull()
                        if (token == starterToken) {
                            withContext(Dispatchers.Main) {
                                if (d == null || !d.optBoolean("ok", false)) {
                                    exitNativePlayer(
                                        stopPlayback = true,
                                        saveProgress = !wasPlayerVisible,
                                    )
                                    Toast.makeText(this@MainActivity, playErrorText(d), Toast.LENGTH_SHORT).show()
                                } else {
                                    playerViewModel?.setSources(
                                        parseLinks(d.optJSONObject("data")?.optJSONArray("links")),
                                    )
                                    playerViewModel?.showSourcesPanel()
                                }
                            }
                        }
                    } else {
                        val d = runCatching { zaynEngine.call("play", params, null) }.getOrNull()
                        if (token == starterToken && (d == null || !d.optBoolean("ok", false))) {
                            withContext(Dispatchers.Main) {
                                exitNativePlayer(
                                    stopPlayback = true,
                                    saveProgress = !wasPlayerVisible,
                                )
                                Toast.makeText(this@MainActivity, playErrorText(d), Toast.LENGTH_SHORT).show()
                            }
                        }
                        // (v2.1.24 B1) Success but stale: the user left or a
                        // newer play superseded this one while it resolved,
                        // and the engine already started its media — stop it
                        // so no phantom playback runs with no player on screen.
                        if (token != starterToken && d?.optBoolean("ok", false) == true) {
                            runCatching {
                                zaynEngine.call("playerControl", JSONObject().put("action", "stop"), null)
                            }
                        }
                        // Success: the video starts; playerState events drive
                        // the controls, the quality/source labels and
                        // progress saving.
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == starterToken) {
                    withContext(Dispatchers.Main) {
                        exitNativePlayer(
                            stopPlayback = true,
                            saveProgress = !wasPlayerVisible,
                        )
                        Toast.makeText(this@MainActivity, ZaynI18n.t("Could not start playback"), Toast.LENGTH_SHORT).show()
                    }
                }
            } finally {
                if (token == starterToken) starterInFlightKey = null
            }
        }
    }

    private fun startNativeCwPlay(entry: CwEntry) {
        val item = HomeItem(
            id = "cw-${entry.base}",
            title = entry.title,
            type = "",
            poster = entry.poster,
            year = "",
            rating = null,
            url = entry.url,
            apiName = entry.providerName,
            providerName = entry.providerName,
            mainUrl = "",
        )
        startNativePlay(item, entry.posSec, null, entry.ep)
    }

    /**
     * (Phase 6) Port of JS playParamsFor (old zaynplay-app.html:9098):
     * the engine `play` / `links` params for one title. repoId comes from
     * the loaded provider list when the name resolves (blank keeps the
     * engine's global fallback, as for old callers); timeoutSec follows
     * the stored Stream-timeout setting (Instant = 1 s, Unlimited =
     * 300 s, else the stored seconds); startAtSec is authoritative
     * (explicit 0 when the title identity is known, like JS).
     */
    private fun buildPlayParams(
        item: HomeItem, episodeData: String?, episodeKey: String, resumeSec: Int,
        row: EpisodeRow? = null,
    ): JSONObject {
        val p = JSONObject()
            .put("title", item.title)
            .put("providerName", item.providerName)
            .put("url", item.url)
            .put("type", item.type.ifBlank { "movie" })
            .put("poster", item.poster)
        val repoId = homeViewModel?.uiState?.value?.providers
            ?.firstOrNull { it.name == item.providerName }?.repoId
            ?: browseViewModel?.uiState?.value?.providers
                ?.firstOrNull { it.name == item.providerName }?.repoId
        if (!repoId.isNullOrBlank()) p.put("repoId", repoId)
        if (episodeData != null) p.put("episodeData", episodeData)
        // (v2.1.43 season fix) The exact season/episode ride along so
        // the engine's fresh-load fallback can pick THIS episode —
        // it used to take the first episode of season 1.
        row?.season?.let { p.put("season", it) }
        row?.episode?.let { p.put("episode", it) }
        val timeout = engineStore.getSettingString("timeout", "30s")
        p.put(
            "timeoutSec",
            when (timeout) {
                "Instant" -> 1
                "Unlimited" -> 300
                else -> timeout.removeSuffix("s").toIntOrNull() ?: 30
            },
        )
        p.put("ep", episodeKey)
        if (resumeSec > 0 || (item.url.isNotBlank() && item.mainUrl.isNotBlank())) {
            p.put("startAtSec", resumeSec)
        }
        return p
    }

    private fun parseLinks(arr: JSONArray?): List<ZaynPlayerLink> {
        if (arr == null) return emptyList()
        val out = ArrayList<ZaynPlayerLink>()
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            out.add(
                ZaynPlayerLink(
                    index = row.optInt("index", i),
                    source = row.str("source", ""),
                    name = row.str("name", ""),
                    url = row.str("url", ""),
                    qualityLabel = row.str("qualityLabel", ""),
                    type = row.str("type", ""),
                    quality = row.optInt("quality", 0),
                ),
            )
        }
        return out
    }

    private fun playErrorText(reply: JSONObject?): String {
        return reply?.str("message", "")?.takeIf { it.isNotBlank() }
            ?: ZaynI18n.t("Could not start playback")
    }

    /** Server re-play from the native Sources panel (JS playFromServer(idx, force=true)). */
    private fun replayFromServer(link: ZaynPlayerLink) {
        val base = lastPlayParams ?: return
        // (v2.1.24 B1) Supersede the previous starter so its resolve cannot
        // start media after this server switch took over.
        starterJob?.cancel()
        val token = ++starterToken
        starterJob = engineScope.launch {
            val params = JSONObject(base.toString())
            // Resume where the current play is (JS re-derived it from the
            // saved progress); the engine clamps past-the-end itself.
            val pos = if (::zaynPlayer.isInitialized) zaynPlayer.stateSnapshot().optInt("posSec", 0) else 0
            if (pos > 0) params.put("startAtSec", pos)
            params.put("linkIndex", link.index)
            // (v2.2.7) Explicit pick by identity, not index
            // alone: the engine validates url/source/quality
            // against the stashed list the user actually saw.
            if (link.url.isNotBlank()) params.put("linkUrl", link.url)
            if (link.source.isNotBlank()) params.put("linkSource", link.source)
            params.put("linkQuality", link.quality)
            val d = runCatching { zaynEngine.call("play", params, null) }.getOrNull()
            if (token != starterToken) {
                // (v2.1.24 B1) Stale success: the engine started this server's
                // media after the user left or superseded it — stop it.
                if (d?.optBoolean("ok", false) == true) {
                    runCatching {
                        zaynEngine.call("playerControl", JSONObject().put("action", "stop"), null)
                    }
                }
                return@launch
            }
            if (d == null || !d.optBoolean("ok", false)) {
                withContext(Dispatchers.Main) {
                    // (v2.1.54) A failed switch must not leave the
                    // quality panel stuck in its switching state.
                    playerViewModel?.clearServerSwitching()
                    Toast.makeText(this@MainActivity, playErrorText(d), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /**
     * (v2.1.29 seek-error) Error-overlay Retry: re-play the current
     * title at the current position with FRESH links (auto mode —
     * fastest server; any manual linkIndex is dropped, that server
     * just failed). A download has no stream params: the engine's
     * same-source retry control re-prepares it in place.
     */
    private fun retryCurrentPlay() {
        val base = lastPlayParams
        if (base == null) {
            engineScope.launch {
                val d = runCatching {
                    zaynEngine.call(
                        "playerControl",
                        JSONObject().put("action", "retry"),
                        null,
                    )
                }.getOrNull()
                if (d == null || !d.optBoolean("ok", false)) {
                    withContext(Dispatchers.Main) {
                        playerViewModel?.showPlaybackError(d?.str("detail", ""))
                    }
                }
            }
            return
        }
        starterJob?.cancel()
        val token = ++starterToken
        starterJob = engineScope.launch {
            val params = JSONObject(base.toString())
            val pos = if (::zaynPlayer.isInitialized) {
                zaynPlayer.stateSnapshot().optInt("posSec", 0)
            } else {
                0
            }
            if (pos > 0) params.put("startAtSec", pos)
            params.remove("linkIndex")
            val d = runCatching { zaynEngine.call("play", params, null) }.getOrNull()
            if (token != starterToken) {
                if (d?.optBoolean("ok", false) == true) {
                    runCatching {
                        zaynEngine.call(
                            "playerControl",
                            JSONObject().put("action", "stop"),
                            null,
                        )
                    }
                }
                return@launch
            }
            if (d == null || !d.optBoolean("ok", false)) {
                withContext(Dispatchers.Main) {
                    playerViewModel?.showPlaybackError(null)
                    Toast.makeText(
                        this@MainActivity,
                        playErrorText(d),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    /** Lazy server list for the Sources panel (JS openSrvSheet: fetch `links` on first open). */
    private fun fetchSourcesForCurrentPlay() {
        val vm = playerViewModel ?: return
        if (vm.hasSources) return
        val params = lastPlayParams ?: return
        vm.setSourcesLoading(true, null)
        // (v2.1.24 B6) One in-flight fetch per play: a second open cancels
        // the first, and a reply for an old play is dropped (lastPlayParams
        // is a new object per play, so reference identity is the check).
        sourcesJob?.cancel()
        sourcesJob = engineScope.launch {
            val d = runCatching { zaynEngine.call("links", params, null) }.getOrNull()
            if (params !== lastPlayParams) return@launch
            withContext(Dispatchers.Main) {
                if (params !== lastPlayParams) return@withContext
                if (d != null && d.optBoolean("ok", false)) {
                    // (v2.1.29) links reply is ok({links}) — the
                    // array lives under data; reading the top level
                    // always gave an empty server list.
                    vm.setSources(parseLinks(d.optJSONObject("data")?.optJSONArray("links")))
                } else {
                    vm.setSourcesLoading(false, playErrorText(d))
                }
            }
        }
    }

    /**
     * (v2.1.29) Episodes-panel tap / Next-episode: save the current
     * episode's progress first (same as the exit path), then run
     * the ordinary starter for the chosen row — same item, the
     * row's opaque episodeData, the season-aware "S<s>E<n>"
     * progress key, resume from progressGet with the usual
     * resume sanity (<=10 s or finished starts over). The starter
     * token supersede machinery makes the switch just a new play.
     */
    private fun onPlayerEpisodeSelected(episode: PlayerEpisode) {
        val play = currentPlay ?: return
        val item = play.item ?: return
        val index = episode.id.toIntOrNull() ?: return
        val row = play.episodes.getOrNull(index) ?: return
        if (index == play.episodeIndex) return
        saveCurrentProgress()
        val epKey = row.progressKey()
        engineScope.launch {
            val data = runCatching {
                zaynEngine.call(
                    "progressGet",
                    JSONObject()
                        .put("title", item.title)
                        .put("url", item.url)
                        .put("providerName", item.providerName)
                        .put("ep", epKey),
                    null,
                )
            }.getOrNull()?.optJSONObject("data")
            val pos = data?.optInt("posSec", 0) ?: 0
            val dur = data?.optInt("durSec", 0) ?: 0
            val resume = if (pos <= 10 || (dur > 0 && pos >= dur - 30)) 0 else pos
            withContext(Dispatchers.Main) {
                // Stale when the user exited or already switched:
                // currentPlay is a new object per play.
                if (currentPlay !== play) return@withContext
                startNativePlay(
                    item,
                    resume,
                    row.data.ifBlank { null },
                    epKey,
                    play.episodes,
                    index,
                )
            }
        }
    }

    /**
     * (v2.1.29) In-player open-in-external: externalPlay with the
     * real last play params (providerName, url/episodeData, title —
     * the stored extApp picks the app engine-side). Failure toasts
     * the engine's message; never silent. A download play has no
     * stream params, so it says so instead of failing quietly.
     */
    private fun openCurrentPlayExternal() {
        val params = lastPlayParams
        if (params == null) {
            Toast.makeText(
                this,
                ZaynI18n.t("No stream info to open externally"),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        engineScope.launch {
            val reply = runCatching {
                zaynEngine.call("externalPlay", JSONObject(params.toString()), null)
            }.getOrNull()
            val launched = reply?.optJSONObject("data")
                ?.optBoolean("launched", false) == true
            if (launched) {
                // The external app owns playback now: pause the
                // internal player so both do not play at once.
                runCatching {
                    zaynEngine.call(
                        "playerControl",
                        JSONObject().put("action", "pause"),
                        null,
                    )
                }
            }
            withContext(Dispatchers.Main) {
                if (launched) {
                    Toast.makeText(
                        this@MainActivity,
                        ZaynI18n.t("Opening in \$arg0", "\$arg0 দিয়ে খুলছে", "arg0" to (engineStore.getSettingString("extApp", "VLC"))),
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        reply?.str("message", "")?.takeIf { it.isNotBlank() }
                            ?: ZaynI18n.t("Could not open external player"),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    /**
     * (Phase 6) Progress saving — port of JS saveProgress (old
     * zaynplay-app.html:7350), called throttled from playerState events
     * and once on player exit. Same durable write (progressSet, keyed by
     * content: url + provider + episode), same finished/keep rule. A
     * zero position writes nothing, so a failed start can never wipe a
     * saved resume position.
     */
    private fun saveCurrentProgress() {
        val play = currentPlay ?: return
        val snapshot = if (::zaynPlayer.isInitialized) zaynPlayer.stateSnapshot() else return
        // (v2.6.5 playback) Live streams save no resume
        // progress: the position is a moving window, and
        // resuming it next time lands behind the live edge.
        if (snapshot.optBoolean("live", false)) return
        val pos = snapshot.optInt("posSec", 0)
        val dur = snapshot.optInt("durSec", 0)
        if (pos <= 0) return
        val finished = dur > 0 && pos >= dur - 30
        val keep = dur <= 0 || pos < dur - 30
        val posSec = when {
            finished -> dur
            keep -> pos
            else -> return
        }
        engineScope.launch {
            runCatching {
                zaynEngine.call(
                    "progressSet",
                    JSONObject()
                        .put("title", play.title)
                        .put("posSec", posSec)
                        .put("durSec", dur)
                        .put("url", play.url)
                        .put("providerName", play.providerName)
                        .put("poster", play.poster)
                        .put("ep", play.epKey)
                        .put("syn", ""),
                    null,
                )
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // (Phase 5B native Player) Nuvio's system PiP: enter on Home /
        // recents only while the native player is up (API 26-30; API 31+
        // auto-enters via setAutoEnterEnabled in the manager).
        val plvm = playerViewModel
        // (v2.5.1 owner) CloudStream PiP setting: off means leaving
        // the app never enters picture-in-picture.
        val pipOn = try {
            engineStore.getSettingBoolean("pipEnabled", true)
        } catch (e: Exception) {
            true
        }
        if (pipOn && ::composePlayerView.isInitialized &&
            composePlayerView.visibility == View.VISIBLE && plvm != null
        ) {
            playerPipManager?.onUserLeaveHint(plvm.isPlaying, plvm.videoWidth, plvm.videoHeight)
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode)
        val inPip = playerPipManager?.onPictureInPictureModeChanged(isInPictureInPictureMode) ?: false
        playerViewModel?.onPictureInPictureModeChanged(inPip)
    }

    private fun applyStageRectPx(x: Int, y: Int, w: Int, h: Int) {
        val params = playerSurface.layoutParams as FrameLayout.LayoutParams
        params.width = w
        params.height = h
        params.leftMargin = x
        params.topMargin = y
        playerSurface.layoutParams = params
    }

    /** (v1.0.5 A1) One-line TextureView state for the stage log. */
    private fun surfaceState(): String {
        val vis = when (playerSurface.visibility) {
            View.VISIBLE -> "VISIBLE"
            View.GONE -> "GONE"
            else -> "INVISIBLE"
        }
        val lp = playerSurface.layoutParams
        return "$vis ${playerSurface.width}x${playerSurface.height} layout=${lp?.width}x${lp?.height}"
    }

    /** (v1.0.8) Delayed surface-state check after the stage opens (layout
     *  + first draw, ~200 ms): logs whether the framework created a
     *  SurfaceTexture. This is the line that decides the next step if the
     *  screen is still black — surfaceTexture=false means the framework
     *  never created one; true + still black means renderer/content. */
    private fun postSurfaceCheck() {
        playerSurface.postDelayed({
            val vis = when (playerSurface.visibility) {
                View.VISIBLE -> "VISIBLE"
                View.GONE -> "GONE"
                else -> "INVISIBLE"
            }
            EngineLogger.log(
                "playerStage",
                "surface check surfaceTexture=${playerSurface.surfaceTexture != null} " +
                    "texId=${System.identityHashCode(playerSurface.surfaceTexture)} " +
                    "surfaceSize=${if (::zaynPlayer.isInitialized) zaynPlayer.surfaceSizeText() else "n/a"} " +
                    "textureView=${playerSurface.width}x${playerSurface.height} visibility=$vis " +
                    // (v1.0.10, faint-picture evidence 2026-11-27 ~23:09) Log the
                    // TextureView's alpha too: a faint picture could be the view
                    // drawing with low alpha, or a semi-opaque cover above it.
                    // Code check: the layout sets NO alpha (default 1.0), no
                    // setAlpha call exists anywhere, and the only persistent
                    // stage dim is .vshade (top .36 / bottom .46 gradient,
                    // middle transparent) — it dims, it cannot black out.
                    "alpha=${playerSurface.alpha}",
            )
            // (v1.0.12 §9, v1.0.14 G5) Surface recovery trigger: still
            // no texture 200 ms after stage-open while fullscreen — one
            // bounded detach+re-attach (max 1 per play, enforced in the
            // player). A slow texture is normal (session 1 took ~1 s), so
            // this only re-registers the listener; it never blocks.
            // (v1.0.23) ExoPlayer-only: the old second-player branch is gone.
            if (playerSurface.surfaceTexture == null && isPlayerFullscreen &&
                ::zaynEngine.isInitialized
            ) {
                if (::zaynPlayer.isInitialized) {
                    EngineLogger.log("playerStage", "surface check texture null while fullscreen — recovering surface (bounded 1/play)")
                    zaynPlayer.recoverSurface()
                }
            }
        }, 200)
    }

    /**
     * (v1.0.10 L1) Frame-arrival probe — POLLING, not a listener, on
     * purpose. The brief's literal OnFrameAvailableListener would REPLACE
     * TextureView's own internal mUpdateListener (AOSP TextureView.java:
     * mSurface.setOnFrameAvailableListener(mUpdateListener); that listener
     * is what calls updateLayer()+invalidate() on every frame), so the view
     * would stop drawing and the probe itself would CAUSE a black screen.
     * Polling SurfaceTexture.getTimestamp() instead: the timestamp changes
     * only when a new frame is queued to the texture, which is exactly the
     * proof L1 needs, with zero behaviour change. First 5 frames, then
     * every 100th (same throttle as briefed). Runs while the surface is
     * VISIBLE or INVISIBLE (repo-fix-2: the first-frame gate hides it
     * until the new stream renders, and frames still queue to the
     * texture while hidden); stops itself when it goes GONE.
     */
    private fun startFrameProbe() {
        if (frameProbeRunning) return
        frameProbeRunning = true
        probePolls = 0
        probeHealthLogged = false
        // (v2.4.7 buffering audit) Per-play frame counters: the
        // count used to reset only on texture identity change,
        // so "frames stopped at #102" in the owner log was
        // cumulative from the previous title and hid that this
        // title rendered zero frames. lastFrameTs is kept, so a
        // stale frame is never counted as this play's first.
        frameCount = 0
        healthStallPolls = 0
        lastHealthFrameTs = lastFrameTs
        val probe = object : Runnable {
            override fun run() {
                if (!frameProbeRunning) return
                if (isDestroyed || !::playerSurface.isInitialized ||
                    playerSurface.visibility == View.GONE
                ) {
                    frameProbeRunning = false
                    frameProbe = null
                    return
                }
                val st = playerSurface.surfaceTexture
                if (st != null) {
                    val texId = System.identityHashCode(st)
                    if (texId != probedTexId) {
                        probedTexId = texId
                        frameCount = 0
                        lastFrameTs = 0L
                        probePolls = 0
                        probeHealthLogged = false
                        lastHealthFrameTs = 0L
                        healthStallPolls = 0
                        EngineLogger.log(
                            "player",
                            "player texture frame probe attached tex=$texId",
                        )
                    }
                    val ts = st.timestamp
                    if (ts != 0L && ts != lastFrameTs) {
                        lastFrameTs = ts
                        frameCount++
                        if (frameCount == 1) {
                            // (v1.0.12 §8) L9 First Frame Submitted
                            // (observed by proxy: the timestamp advancing
                            // proves a frame was queued to the texture) and
                            // L10 First Frame Displayed (UNVERIFIED-by-code
                            // — only an on-device sighting proves display).
                            val sess = if (::zaynEngine.isInitialized) zaynEngine.currentSession() else 0
                            val eng = "exo"
                            val vs = if (::zaynPlayer.isInitialized) zaynPlayer.videoSizeText() else "0x0"
                            val act = if (::zaynPlayer.isInitialized) zaynPlayer.activityState else "unknown"
                            val nowMs = System.currentTimeMillis()
                            EngineLogger.log("player", "diag L9 First Frame Submitted session=$sess engine=$eng ts=$nowMs texId=$texId surfaceSize=${playerSurface.width}x${playerSurface.height} videoSize=$vs state=playing activity=$act observed-by-proxy — timestamp advance proves queueing, not display")
                            EngineLogger.log("player", "diag L10 First Frame Displayed session=$sess engine=$eng ts=$nowMs texId=$texId surfaceSize=${playerSurface.width}x${playerSurface.height} videoSize=$vs state=playing activity=$act UNVERIFIED-by-code — display proven only by on-device sighting")
                        }
                        if (frameCount <= 5 || frameCount % 100 == 0) {
                            EngineLogger.log(
                                "player",
                                "texture frame available #$frameCount tex=$texId " +
                                    "${playerSurface.width}x${playerSurface.height}",
                            )
                        }
                        if (frameCount == 6) {
                            // (v1.0.12 §8) Log the L1 probe cap explicitly.
                            EngineLogger.log("player", "texture frame probe cap — first 5 logged, then every 100th")
                        }
                    }
                }
                // (v1.0.12 §9, v1.0.14 G4) Audio-without-video is
                // UNHEALTHY, never healthy: 5 s (20 consecutive playing
                // polls) with NO NEW FRAME while an engine reports playing.
                // The old check (frameCount == 0) only fired when zero
                // frames EVER arrived — a mid-play freeze at frame N never
                // tripped it, because frameCount is cumulative. The stall
                // rule subsumes it: no frame ever = stalled since play.
                val playingNow = ::zaynPlayer.isInitialized && zaynPlayer.isPlaying()
                if (playingNow) {
                    probePolls++
                    if (lastFrameTs == lastHealthFrameTs) healthStallPolls++ else {
                        healthStallPolls = 0
                        lastHealthFrameTs = lastFrameTs
                    }
                } else {
                    probePolls = 0
                    healthStallPolls = 0
                    lastHealthFrameTs = lastFrameTs
                }
                if (healthStallPolls > 20 && !probeHealthLogged) {
                    probeHealthLogged = true
                    EngineLogger.log("player", "health UNHEALTHY — audio playing but no video frame in 5s (frames stopped at #$frameCount)")
                }
                // (v1.0.28 E-F7) Back off while paused: 1000 ms. The
                // 250 ms cadence stays while playing — the 5 s stall
                // rule (20 consecutive playing polls) depends on it.
                playerSurface.postDelayed(this, if (playingNow) 250 else 1000)
            }
        }
        frameProbe = probe
        playerSurface.post(probe)
    }

    /** (stability audit) Stop the frame probe now (player exit /
     * activity destroy) instead of waiting for its next poll. */
    private fun stopFrameProbe() {
        frameProbeRunning = false
        val probe = frameProbe
        frameProbe = null
        if (probe != null && ::playerSurface.isInitialized) {
            playerSurface.removeCallbacks(probe)
        }
    }

    /**
     * (Phase 6) Re-assert the fullscreen video surface from the native
     * stage state (was: reassertVideoHole from the last page-reported
     * rect). Called on every playerState event while the player is open
     * and on config change while fullscreen, so a missed report can
     * never hide the video for the session. Only repairs when the
     * visibility or the rect actually disagrees.
     */
    private fun reassertNativeStage() {
        runOnUiThread {
            if (!isPlayerFullscreen) return@runOnUiThread
            if (!::playerSurface.isInitialized) return@runOnUiThread
            val targetVis = surfaceTargetVisibility()
            val decor = window.decorView
            val w = decor.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val h = decor.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            val lp = playerSurface.layoutParams as? FrameLayout.LayoutParams
            val needsRepair = playerSurface.visibility != targetVis ||
                lp?.width != w || lp?.height != h
            if (!needsRepair) return@runOnUiThread
            applyStageRectPx(0, 0, w, h)
            playerSurface.visibility = targetVis
            EngineLogger.log(
                "playerStage",
                "re-assert native stage surface=${surfaceState()}",
            )
            postSurfaceCheck()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Focus changes (notification shade, dialog, transient bars) clear
        // the hide; re-apply it while the player is fullscreen.
        if (hasFocus && isPlayerFullscreen) setImmersiveMode(true)
    }

    /**
     * True immersive fullscreen for the player: hide the status +
     * navigation bars and go edge-to-edge so the video covers the whole
     * screen. Restored when leaving the player; the normal UI (status bar,
     * gesture bar, dock) is untouched outside fullscreen.
     */
    /**
     * System-bar icon colour for normal (non-player) screens: dark icons
     * in Light mode, white icons in Dark mode — for BOTH the status bar
     * and the (transparent) navigation bar, so the gesture pill / nav
     * buttons stay readable over the full-bleed content. The app theme
     * (System / Dark / Light) is applied as the night mode, so uiMode
     * carries the effective mode.
     */
    /**
     * (v2.1.87 owner order) Request the display's highest refresh
     * rate for the whole app (120 Hz scrolling where the panel
     * supports it). Only modes the display itself reports are
     * requested — never an unsupported rate — and only at the
     * CURRENT resolution, so the picture size never changes just
     * to gain hertz. preferredDisplayModeId (API 23+) names the
     * exact mode; preferredRefreshRate is set alongside for OEM
     * schedulers that read it. On a 60 Hz panel this is a no-op
     * re-request of the current mode. The system may still cap
     * the rate (battery saver, thermal, per-app OEM settings) —
     * that is the device's call and is logged, not faked.
     */
    private fun requestHighestRefreshRate() {
        try {
            @Suppress("DEPRECATION")
            val disp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                getDisplay()
            } else {
                @Suppress("DEPRECATION") windowManager.defaultDisplay
            } ?: return
            val current = disp.mode ?: return
            val best = disp.supportedModes
                .filter {
                    it.physicalWidth == current.physicalWidth &&
                        it.physicalHeight == current.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
                ?: return
            val attrs = window.attributes
            attrs.preferredDisplayModeId = best.modeId
            attrs.preferredRefreshRate = best.refreshRate
            window.attributes = attrs
            EngineLogger.log(
                "display",
                "refresh rate requested mode=${best.modeId} " +
                    "${best.physicalWidth}x${best.physicalHeight}@${best.refreshRate}Hz " +
                    "current=${current.refreshRate}Hz",
            )
        } catch (e: Exception) {
            EngineLogger.log("display", "refresh rate request failed ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun applySystemBarAppearance() {
        val night = resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
    }

    private fun setImmersiveMode(on: Boolean) {
        // Edge-to-edge is permanent now (set once in onCreate): the page
        // always lays out behind the status bar, so this only hides /
        // shows the bars — it must NOT re-enable fitsSystemWindows here.
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (on) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }


    /**
     * Orientation for a form factor (v2.1.14): phone stays fixed portrait,
     * TV stays fixed landscape, tablet follows the sensor through ALL FOUR
     * orientations (portrait, portrait upside-down, landscape left/right).
     * The sensor is read directly, not the system auto-rotate setting —
     * the same approach as the player's sensor landscape (v2.1.13 F).
     * Single helper for launch, player exit and layout-pick reload so the
     * three sites can never disagree (a player exit must not snap a
     * portrait tablet back to landscape).
     */
    private fun formOrientation(form: String): Int = when (form) {
        "phone" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        "tablet" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        else -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }

    /**
     * (Phase 6) Navigation seams — native-to-native only. Every Compose
     * module navigates into another Compose screen; there are no WebView
     * detours any more (no page-JS seams).
     * Play goes through the native player starter (startNativePlay),
     * never through a page JS seam. All four seams hop to the main
     * thread: ViewModels may call onNavigate from Dispatchers.IO.
     */
    private fun onComposeAccountNavigate(nav: AccountNav) {
        // ExitApp IS the double-back: postNavigation's arm reset
        // would disarm it on every press, so it hops plainly.
        if (nav is AccountNav.ExitApp) {
            runOnUiThread {
                val now = SystemClock.uptimeMillis()
                if (now - lastAccountBackPress < 2000) {
                    finish()
                } else {
                    lastAccountBackPress = now
                    Toast.makeText(this, ZaynI18n.t("Press Back again to exit", "বের হতে আবার Back চাপুন"), Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        postNavigation {
            when (nav) {
                is AccountNav.Go -> when (nav.route) {
                    "home" -> showHome()
                    "search" -> showBrowseView(BrowseDestination.Search)
                    "library" -> showBrowseView(BrowseDestination.Library)
                    "settings" -> showAccountView(AccountDestination.SettingsHub)
                    "downloads" -> showAccountView(AccountDestination.Downloads)
                    "providers-webview" -> {
                        providersReturnToSettings = true
                        showProvidersView(ProvidersDestination.List)
                    }
                    // (v2.1.29 Bug 6) Sign-out / session expiry:
                    // boot-login mode, account stack reset to Login,
                    // player hidden — Back can no longer re-enter
                    // the signed-in screens or go Home.
                    // (v2.7.1) While the ban overlay shows, a
                    // reactive 401 (sync/profile) must not move the
                    // screen under it — the ban watcher owns the
                    // exit (unban -> Login) itself.
                    "boot-login" -> if (!bannedShowing) showNativeLogin()
                    else -> Unit
                }
                is AccountNav.PlayDownload -> {
                    val dlToken = ++downloadPlayToken
                    downloadPlayJob = engineScope.launch {
                        val reply = runCatching {
                            zaynEngine.call("downloadOpen", JSONObject().put("id", nav.downloadId), null)
                        }.getOrNull()
                        withContext(Dispatchers.Main) {
                            if (dlToken != downloadPlayToken) return@withContext
                            // (v2.1.29) downloadOpen replies
                            // ok({playing,title}) — under data.
                            // Reading the top level always missed,
                            // so a download tap toasted "not found"
                            // while playback started behind Downloads.
                            val data = reply?.optJSONObject("data")
                            if (data?.optBoolean("playing", false) == true) {
                                val play = CurrentPlay(
                                    title = data.str("title", ""),
                                    url = "",
                                    providerName = "Downloads",
                                    poster = "",
                                    epKey = "",
                                    isSeries = false,
                                    releaseInfo = null,
                                )
                                currentPlay = play
                                enterNativePlayer(play)
                            } else {
                                Toast.makeText(
                                    this@MainActivity,
                                    reply?.str("message", "")?.takeIf { it.isNotBlank() } ?: ZaynI18n.t("Download not found"),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                }
                is AccountNav.OpenBatterySettings -> {
                    try {
                        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (e: Exception) {
                        EngineLogger.log("settings", "openBatterySettings failed: ${ZaynLogRedactor.redactText(e.message)}")
                    }
                }
                is AccountNav.ReloadApp -> {
                    // (Phase 6) Layout pick: recreate the activity so the
                    // new form factor + orientation apply (was: reload the page).
                    requestedOrientation = formOrientation(formFactor())
                    recreate()
                }
                is AccountNav.PickRestoreFile -> {
                    if (::restoreFileLauncher.isInitialized) restoreFileLauncher.launch("application/json")
                }
                is AccountNav.PickProfilePhoto -> {
                    if (::profilePhotoLauncher.isInitialized) profilePhotoLauncher.launch("image/*")
                }
                is AccountNav.ExitApp -> {
                    // (Phase 5A) Boot-login Back at the Login root (UI Back
                    // button): double-back-to-exit, same toast as the system
                    // Back path in the dispatcher above. Never Home.
                    val now = SystemClock.uptimeMillis()
                    if (now - lastAccountBackPress < 2000) {
                        finish()
                    } else {
                        lastAccountBackPress = now
                        Toast.makeText(this@MainActivity, ZaynI18n.t("Press Back again to exit", "বের হতে আবার Back চাপুন"), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    /** (Phase 5A) Show the native Compose Login as the boot /
     * signed-out entry point. Sets bootLoginActive so Back (system + the
     * Login screen's Back button) double-backs to exit instead of taking
     * a signed-out user Home.
     * (v2.1.29 Bugs 5/6/17) The account stack RESETS to Login (a
     * Login pushed over Profile/Settings let Back re-enter the
     * signed-in screens after sign-out), and the player is hidden
     * and stopped (login and player could both be visible, with
     * Back handled by the player). A live OTP destination is the
     * one stack kept: it is the login flow itself, mid-flight. */
    private fun showNativeLogin() {
        if (!::composeAccountView.isInitialized) return
        // Leave the player first, before the boot-login flags go
        // up: exitNativePlayer can land on showHome(), which clears
        // them. Progress saves on the way out, as on a normal exit.
        if (::composePlayerView.isInitialized &&
            composePlayerView.visibility == View.VISIBLE
        ) {
            exitNativePlayer()
        }
        bootLoginActive = true
        accountViewModel?.bootLoginMode = true
        showOnly(composeAccountView)
        val top = accountViewModel?.uiState?.value?.backStack?.lastOrNull()
        if (top !is AccountDestination.Otp) {
            accountViewModel?.navigateAsRoot(AccountDestination.Login)
        }
    }

    /** (Phase 5A) Native boot login decision (see the call site in
     * onCreate, after every module restore): signed-in -> nothing;
     * signed-out -> showNativeLogin(), which wins over any restored
     * stack. Skipped only when a boot-login state was just restored
     * (mid-OTP).
     * (audit P2 #43 / W1-3) A non-blank token is not proof the
     * session is alive: after the local decision, validate the token
     * against the server in the background (one GET /me). Only a
     * CONFIRMED 401 signs out proactively — validateCloudSession
     * keeps the session on any transport failure.
     * (v2.1.29 Bug 17) That async 401 must not yank the user to
     * Login mid-use: the re-run only shows Login when Home is the
     * visible view and the player is not. Anywhere else it waits —
     * the next boot decision or a sign-out/expiry seam handles it. */
    private fun decideBootLogin(
        fromAsyncValidation: Boolean = false,
        coldStart: Boolean = false,
    ) {
        if (!::zaynEngine.isInitialized || !::composeAccountView.isInitialized) return
        if (accountViewModel == null) return
        if (bootLoginActive) return
        if (fromAsyncValidation) {
            val homeVisible = ::composeHomeView.isInitialized &&
                composeHomeView.visibility == View.VISIBLE
            val playerVisible = ::composePlayerView.isInitialized &&
                composePlayerView.visibility == View.VISIBLE
            if (!homeVisible || playerVisible) return
        }
        val signedIn = try { zaynEngine.cloudSignedIn() } catch (e: Exception) { false }
        if (!signedIn) {
            showNativeLogin()
            return
        }
        if (fromAsyncValidation) return
        // (v2.1.36 sub-profiles) Boot profile gate, COLD START only
        // (a rotation/recreate must never re-ask or switch back to
        // the default): ask-on-open shows Who's watching, a
        // PIN-locked default shows its PIN pad, otherwise the
        // default profile auto-opens (switching to it here when
        // another profile was last active). Runs on IO behind the
        // splash; single-profile users see no change.
        if (coldStart) engineScope.launch {
            val entry = try {
                zaynEngine.profileBootEntry()
            } catch (e: Exception) {
                null
            } ?: return@launch
            when (entry.str("entry", "home")) {
                "who", "pin" -> withContext(Dispatchers.Main) {
                    if (bootLoginActive) return@withContext
                    accountViewModel?.profileGateMode = true
                    showOnly(composeAccountView)
                    accountViewModel?.navigateAsRoot(
                        if (entry.str("entry", "") == "pin") {
                            AccountDestination.ProfilePin(entry.str("id", ""), "switch")
                        } else {
                            AccountDestination.WhoIsWatching
                        },
                    )
                }
                else -> {
                    if (entry.optBoolean("switched", false) ||
                        entry.optJSONArray("changedProviders")?.length()?.let { it > 0 } == true
                    ) {
                        withContext(Dispatchers.Main) {
                            homeViewModel?.onProfileSwitched()
                            browseViewModel?.onProfileSwitched()
                            providersViewModel?.onProfileSwitched()
                            savedProviderMemory = null
                            readSavedProvider(allowOverride = false)
                        }
                    }
                }
            }
        }
        engineScope.launch {
            val valid = try { zaynEngine.validateCloudSession() } catch (e: Exception) { true }
            if (!valid) runOnUiThread { decideBootLogin(fromAsyncValidation = true) }
        }
    }

    // ---- (v2.7.1) Ban popup watcher ----

    /** Instant overlay from the persisted banned record (offline
     * reopen included). Only for the same signed-in account: a
     * record for a different email is stale and dropped, and a
     * signed-out device never shows it. */
    private fun applyPersistedBannedState() {
        if (!::zaynEngine.isInitialized) return
        val record = zaynEngine.cloudBannedRecord() ?: return
        if (!zaynEngine.cloudSignedIn()) {
            zaynEngine.cloudClearBanned()
            return
        }
        val recordEmail = record.str("email", "")
        val email = zaynEngine.cloudEmail()
        if (recordEmail.isNotBlank() && email.isNotBlank() &&
            !recordEmail.equals(email, ignoreCase = true)
        ) {
            zaynEngine.cloudClearBanned()
            return
        }
        showBannedOverlay(record.str("name", ""), email.ifBlank { recordEmail })
    }

    /** onResume: immediate poll, then every 15 s while resumed. */
    private fun startBanPolling() {
        if (banPollJob?.isActive == true) return
        banPollJob = engineScope.launch {
            var tick = 0
            while (true) {
                pollBanStatusOnce()
                tick++
                // (v2.8.1 sync desired-state) Quiet account-sync
                // pull once a minute while open: a provider
                // configuration applied+synced from another
                // device (or while this one was offline) lands
                // silently. Hash/ETag make an unchanged snapshot
                // cheap; a pending local upload blocks the pull
                // inside pullSync so local changes never revert.
                if (tick % 4 == 0) {
                    engineScope.launch { accountViewModel?.pullSync() }
                }
                // Any Settings write (player, search history,
                // reset, ...) marks the snapshot dirty in the
                // store synchronously; this watcher turns a dirty
                // flag into the coalesced push even when the
                // writing screen has no sync callback of its own.
                // scheduleCloudBackup debounces + backs off, so a
                // dirty flag while offline does not spin.
                if (::engineStore.isInitialized &&
                    ::zaynEngine.isInitialized &&
                    engineStore.cloudSyncDirtyAt() > 0L &&
                    zaynEngine.cloudSignedIn()
                ) {
                    // markDirty=false: the watcher only turns the
                    // existing flag into a push; re-stamping it
                    // would keep it newer than every export.
                    accountViewModel?.scheduleCloudBackup(markDirty = false)
                }
                delay(15_000L)
            }
        }
    }

    private fun stopBanPolling() {
        banPollJob?.cancel()
        banPollJob = null
    }

    /** "Check again" button: one immediate poll (single-flight —
     * a poll already running is the answer being waited for). */
    private fun pollBanStatusNow() {
        engineScope.launch { pollBanStatusOnce() }
    }

    private suspend fun pollBanStatusOnce() {
        if (!::zaynEngine.isInitialized) return
        if (!banPollInFlight.compareAndSet(false, true)) return
        try {
            if (!zaynEngine.cloudSignedIn()) {
                // Signed out: no account to be banned. Drop any
                // stale record/overlay (e.g. after a manual
                // sign-out raced the watcher).
                if (bannedShowing || zaynEngine.cloudBannedRecord() != null) {
                    zaynEngine.cloudClearBanned()
                    withContext(Dispatchers.Main) { hideBannedOverlay() }
                }
                return
            }
            if (bannedShowing) {
                withContext(Dispatchers.Main) {
                    bannedUiState.value = bannedUiState.value.copy(checking = true)
                }
            }
            val status = zaynEngine.cloudAccountStatus()
            val outcome = status.str("outcome", "unreachable")
            val name = status.str("name", "")
            val email = status.str("email", "").ifBlank { zaynEngine.cloudEmail() }
            when (outcome) {
                "banned" -> {
                    // Keep the token: it is the only credential
                    // /me/status answers for, so unban stays
                    // learnable. Persist for instant reopen.
                    zaynEngine.cloudSetBanned(name, email)
                    withContext(Dispatchers.Main) { showBannedOverlay(name, email) }
                }
                "active" -> {
                    // Not banned, session alive: normal use.
                    zaynEngine.cloudClearBanned()
                    withContext(Dispatchers.Main) { hideBannedOverlay() }
                    // (v2.7.4 admin Providers control) Same 15 s
                    // cadence as the ban watcher, but launched
                    // separately (single-flight inside the
                    // engine) so a slow repo-add command can
                    // never delay the next ban poll. Applied
                    // silently: repaint only, no toast/notice.
                    engineScope.launch {
                        // (v2.10.1 ack-after-push) The engine
                        // pushes the snapshot immediately and
                        // acks only on a confirmed push — no
                        // debounced schedule after the ack.
                        val appliedKeys = zaynEngine.pollAdminControl {
                            accountViewModel
                                ?.pushCloudBackupNowImmediate() ?: false
                        }
                        if (appliedKeys.isNotEmpty()) {
                            withContext(Dispatchers.Main) {
                                refreshAdminAppliedUi(appliedKeys)
                            }
                        }
                    }
                }
                "revoked", "unauthorized" -> {
                    // Not banned but the session is dead for real
                    // (expired/forged/real sign-out elsewhere).
                    // Ban/unban never lands here (v2.7.2: unban
                    // restores the ban-revoked session server-side,
                    // outcome "active", overlay lifts on the same
                    // page). Clear
                    // token + record and go to Login — OTP there
                    // refuses a still-banned account honestly, so
                    // this can never become an unban bypass, and a
                    // banned user whose token expires is never
                    // stranded behind the popup forever.
                    val wasBanned = bannedShowing || zaynEngine.cloudBannedRecord() != null
                    zaynEngine.cloudClearBanned()
                    zaynEngine.cloudSignOutNow()
                    withContext(Dispatchers.Main) {
                        hideBannedOverlay()
                        if (wasBanned) {
                            for (key in listOf("cloudName", "cloudEmail", "cloudMobile", "cloudSex", "cloudBirthDate", "cloudLastBackup")) {
                                try { engineStore.setSetting(key, "") } catch (e: Exception) { }
                            }
                            accountViewModel?.onExternalSignOut()
                            showNativeLogin()
                        }
                    }
                }
                // "unreachable" / "signed_out": no confirmed answer
                // (offline, server down) — keep the current state.
                // A new ban cannot be learned offline; the next
                // poll after connectivity returns catches it.
                else -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineLogger.log("cloud", "ban poll failed: ${e.javaClass.simpleName}")
        } finally {
            banPollInFlight.set(false)
            if (bannedShowing) {
                // onPause cancels the watcher mid-poll: clearing the
                // spinner must not throw out of the finally.
                try {
                    withContext(Dispatchers.Main) {
                        bannedUiState.value = bannedUiState.value.copy(checking = false)
                    }
                } catch (e: CancellationException) {
                    bannedUiState.value = bannedUiState.value.copy(checking = false)
                }
            }
        }
    }

    /** (v2.7.6 instant apply) An admin Providers command (or a
     * quiet sync pull) just landed in the store while the app is
     * open: repaint every live surface NOW (Settings snapshot
     * incl. the Providers menu hide/show, Home provider tabs,
     * Browse provider list, Providers catalog) instead of
     * waiting for a restart/navigation. Silent: no toast,
     * notice or popup tells the user a change landed. */
    private fun refreshAdminAppliedUi(appliedKeys: Set<String>) {
        providersViewModel?.consumeToast()
        accountViewModel?.loadSettings()
        homeViewModel?.onReturnedToHome()
        browseViewModel?.refreshFromStore()
        providersViewModel?.refreshFromStore()
        if (::engineStore.isInitialized && engineStore.providersLocked() &&
            ::composeProvidersView.isInitialized &&
            composeProvidersView.visibility == View.VISIBLE
        ) {
            // Locked while standing inside Providers: leave at
            // once to the Settings hub (menu already hidden).
            showAccountView(AccountDestination.SettingsHub)
        }
    }

    private fun showBannedOverlay(name: String, email: String) {
        bannedShowing = true
        bannedUiState.value = BannedUiState(
            visible = true,
            name = name.ifBlank { bannedUiState.value.name },
            email = email.ifBlank { bannedUiState.value.email },
            checking = bannedUiState.value.checking,
        )
        if (::composeBannedView.isInitialized) {
            composeBannedView.visibility = View.VISIBLE
            composeBannedView.bringToFront()
        }
        // Playback must not continue under the popup, and the
        // update dialog must not sit over/under it.
        try { playerViewModel?.pausePlayback() } catch (e: Exception) { }
        if (::zaynPlayer.isInitialized) {
            try { zaynPlayer.pauseForBackground() } catch (e: Exception) { }
        }
        updatePopupDialog?.dismiss()
        updatePopupDialog = null
    }

    private fun hideBannedOverlay() {
        bannedShowing = false
        bannedUiState.value = BannedUiState()
        if (::composeBannedView.isInitialized) {
            composeBannedView.visibility = View.GONE
        }
    }

    /** "Request unban" button: mail app with a prefilled request
     * to the official address, carrying the account name + email
     * so the admin can find the account. */
    private fun requestUnbanByEmail() {
        val state = bannedUiState.value
        val name = state.name.ifBlank { engineStore.getSettingString("cloudName", "") }
        val email = state.email.ifBlank {
            if (::zaynEngine.isInitialized) zaynEngine.cloudEmail() else ""
        }
        val subject = "Request to unban my Zayn Play account"
        val body = buildString {
            append("Hello Zayn Play admin,\n\n")
            append("My Zayn Play account has been banned. I believe this may be a mistake, ")
            append("so please review my account and unban it if possible.\n\n")
            if (name.isNotBlank()) append("Name: ").append(name).append('\n')
            if (email.isNotBlank()) append("Email: ").append(email).append('\n')
            append("\nThank you.")
        }
        val uri = android.net.Uri.parse(
            "mailto:ZaynPlayOfficial@gmail.com" +
                "?subject=" + android.net.Uri.encode(subject) +
                "&body=" + android.net.Uri.encode(body),
        )
        try {
            startActivity(Intent(Intent.ACTION_SENDTO, uri))
        } catch (e: Exception) {
            Toast.makeText(
                this,
                ZaynI18n.t("No mail app found — please email ZaynPlayOfficial@gmail.com", "মেইল অ্যাপ পাওয়া যায়নি — ZaynPlayOfficial@gmail.com-এ মেইল পাঠান"),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    /**
     * (v2.1.27 Fix 5) Launch auto-update popup — the auto popup the
     * owner asked for ("a BEAUTIFUL small AUTO popup ... showing the
     * changelog"). The boot check itself already runs in HomeViewModel
     * (manual:false) and drives the Home banner; that check keeps no
     * changelog, so this launch check fetches the full record here and
     * shows the popup from it. One extra GitHub releases read per cold
     * start (unauthenticated limit is 60/hr); the system notification
     * in ZaynUpdater stays deduped once-per-version by its own pref.
     * The popup is a classic AppCompat AlertDialog (NOT Compose — the
     * Compose compiler is deliberately off :app) with a custom view in
     * the Smoky red-orange gradient. It shows ONLY the real release
     * notes (ZaynUpdater.cleanChangelog); a failed check shows
     * nothing — never placeholder text. (v2.1.28) Once per launch
     * while a newer release exists (no once-per-version-ever pref —
     * that silenced the popup after a single dismiss, the owner's
     * complaint), a blank changelog still pops (title + version +
     * buttons, no "What's new" section), and a result that lands
     * while Home is hidden stays pending for the next Home entry
     * instead of being dropped. The whole check — toggle read and
     * network — runs on engineScope (IO); nothing here waits on the
     * UI path, so tab opening is never slowed by it.
     */
    /** (v2.7.2) Splash-end entry: one immediate check + show. */
    private fun maybeShowUpdatePopup() {
        engineScope.launch { checkUpdatePopupOnce() }
    }

    /** Watcher while resumed: immediate check, then every
     * 5 minutes — a release published while the app is open pops
     * up on whatever page is showing, without reopening the app. */
    private fun startUpdatePopupWatcher() {
        if (updatePopupJob?.isActive == true) return
        updatePopupJob = engineScope.launch {
            while (true) {
                checkUpdatePopupOnce()
                delay(5 * 60_000L)
            }
        }
    }

    private fun stopUpdatePopupWatcher() {
        updatePopupJob?.cancel()
        updatePopupJob = null
    }

    private suspend fun checkUpdatePopupOnce() {
        if (!::zaynEngine.isInitialized) return
        if (!updatePopupCheckInFlight.compareAndSet(false, true)) return
        try {
            if (!updateNotificationsEnabled()) return
            val data = runCatching {
                val reply = zaynEngine.call("appUpdateCheck", JSONObject().put("manual", false), null)
                if (!reply.optBoolean("ok", false)) null else reply.optJSONObject("data")
            }.getOrNull() ?: return
            // (v2.9.0) A failed check (rate limit / network /
            // backoff) is NOT "no update": it must never clear a
            // pending popup or its snooze. Only a successful
            // no-update answer clears, and only while update
            // notifications are still on.
            if (data.str("error", "").isNotBlank()) return
            if (!data.optBoolean("updateAvailable", false)) {
                if (!updateNotificationsEnabled()) return
                withContext(Dispatchers.Main) {
                    if (!updateNotificationsEnabled()) return@withContext
                    pendingUpdatePopupVersion = null
                    pendingUpdatePopupChangelog = ""
                    pendingUpdatePopupRecord = null
                }
                return
            }
            val version = data.str("version", data.str("latestVersion", "")).trim()
            if (version.isBlank()) return
            val changelog = ZaynUpdater.cleanChangelog(data.str("changelog", ""))
            if (!updateNotificationsEnabled()) return
            withContext(Dispatchers.Main) {
                if (!updateNotificationsEnabled()) return@withContext
                if (pendingUpdatePopupVersion != version) {
                    // A newer version than the snoozed one pops now.
                    updatePopupSnoozedUntilMs = 0L
                }
                pendingUpdatePopupVersion = version
                pendingUpdatePopupChangelog = changelog
                pendingUpdatePopupRecord = data
                tryShowPendingUpdatePopup()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        } finally {
            updatePopupCheckInFlight.set(false)
        }
    }

    /** Show the pending update popup on any page (v2.7.2), unless
     * banned overlay / splash owns the screen or "Later" snoozed
     * this version within the last hour. Pending is kept, so the
     * hourly repeat needs no new check result. */
    private fun tryShowPendingUpdatePopup() {
        if (!updateNotificationsEnabled()) return
        if (bannedShowing) return
        if (splashOverlay?.visibility == View.VISIBLE) return
        if (System.currentTimeMillis() < updatePopupSnoozedUntilMs) return
        val version = pendingUpdatePopupVersion ?: return
        showUpdatePopup(version, pendingUpdatePopupChangelog, pendingUpdatePopupRecord)
    }

    /** (v2.1.27 Fix 5; restyled v2.1.36) The auto popup itself.
     * Shown only on the Home screen (never over boot login,
     * Settings, or the player); (v2.1.28) returns false when it
     * could not show, so the caller keeps it pending for the next
     * Home entry this launch instead of dropping it.
     * (v2.1.36 owner: "the update popup doesn't match my UI, it
     * isn't stylish") The plain system AlertDialog look (default
     * background, left-aligned text, system text buttons, no logo)
     * is replaced by the app's own black-and-white design: a
     * centred rounded card (Dark #161618 / Light white, 1dp app
     * border), the ZAYN logo centred on top, centred
     * title + version pill, What's new inside an inner surface
     * card, a rounded accent progress bar, and full-width
     * Install / Later buttons in the exact app button style
     * (AccountPrimaryButton / AccountSecondaryButton: 16dp radius,
     * accent fill + onAccent text / outlined). Logic unchanged:
     * (v2.1.33) Install downloads right here with real progress,
     * then the Android install screen opens automatically. */
    private fun showUpdatePopup(version: String, changelog: String, record: JSONObject?): Boolean {
        if (bannedShowing) return false // (v2.7.1) ban overlay owns the screen
        if (isFinishing || isDestroyed) return false
        if (updatePopupDialog?.isShowing == true) return false
        if (splashOverlay?.visibility == View.VISIBLE) return false
        // Popup language: Bengali when the app
        // language is Bengali, English otherwise — never invent a
        // translation for the other 9 languages.
        val isBn = try {
            ZaynPrefsStore.get(this).getWrapper("zayn/settings/appLang")
                ?.let { JSONObject(it).str("v", "English") } == "Bengali"
        } catch (e: Exception) { false }
        val density = resources.displayMetrics.density
        fun dip(v: Int) = (v * density).toInt()
        // (v2.1.36) App palette, same values as the Compose
        // AccountDarkPalette / AccountLightPalette.
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        // (gradient look) Subtle B&W gradients: Dark charcoal card /
        // white accent, Light inverse (white card / black accent).
        val cardColors = if (night) {
            intArrayOf(Color.parseColor("#3A3A3A"), Color.parseColor("#262626"))
        } else {
            intArrayOf(Color.WHITE, Color.parseColor("#EDEDED"))
        }
        val innerColors = if (night) {
            intArrayOf(Color.parseColor("#454545"), Color.parseColor("#333333"))
        } else {
            intArrayOf(Color.parseColor("#F2F2F2"), Color.parseColor("#E2E2E2"))
        }
        val accentColors = if (night) {
            intArrayOf(Color.WHITE, Color.parseColor("#D9D9D9"))
        } else {
            intArrayOf(Color.parseColor("#333333"), Color.parseColor("#1A1A1A"))
        }
        val laterColors = if (night) {
            intArrayOf(Color.argb(28, 255, 255, 255), Color.argb(13, 255, 255, 255))
        } else {
            intArrayOf(Color.WHITE, Color.parseColor("#EDEDED"))
        }
        val textPrimary = if (night) Color.WHITE else Color.parseColor("#1A1A1A")
        val textSecondary = if (night) Color.parseColor("#D9D9D9") else Color.parseColor("#555555")
        val accent = if (night) Color.WHITE else Color.parseColor("#262626")
        val onAccent = if (night) Color.BLACK else Color.WHITE
        val borderColor = if (night) Color.argb(36, 255, 255, 255) else Color.parseColor("#CFCFCF")
        fun roundedGradient(colors: IntArray, radiusDp: Int, stroke: Int = 0): GradientDrawable =
            GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
                cornerRadius = dip(radiusDp).toFloat()
                if (stroke != 0) setStroke(dip(1), stroke)
            }
        fun centredParams(topDp: Int) = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dip(topDp) }
        fun fullParams(topDp: Int, heightDp: Int = -2) = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            if (heightDp < 0) LinearLayout.LayoutParams.WRAP_CONTENT else dip(heightDp),
        ).apply { topMargin = dip(topDp) }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dip(24), dip(28), dip(24), dip(24))
            background = roundedGradient(cardColors, 28, borderColor)
        }
        // (v2.1.62 owner pick; v2.6.9 bigger) Design-28 logo mark,
        // centred, bigger (120dp, larger Z, dark tile kept).
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_logo_splash)
            contentDescription = "Zayn Play"
        }
        content.addView(logo, LinearLayout.LayoutParams(dip(120), dip(120)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        val titleView = TextView(this).apply {
            text = ZaynI18n.t("New update available", "নতুন আপডেট এসেছে")
            setTextColor(textPrimary)
            textSize = 21f
            gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        content.addView(titleView, fullParams(18))
        // Real installed version (PackageManager) + new version —
        // never a hardcoded literal.
        val installedVersion = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull()
        val subtitleView = TextView(this).apply {
            text = if (!installedVersion.isNullOrBlank())
                ZaynI18n.t("Zayn Play v\$version is ready — you have v\$installedVersion", "Zayn Play v\$version তৈরি — এখন আছে v\$installedVersion", "version" to version, "installedVersion" to installedVersion)
            else
                ZaynI18n.t("Zayn Play v\$version is ready", "Zayn Play v\$version তৈরি", "version" to version)
            setTextColor(textSecondary)
            textSize = 14f
            gravity = Gravity.CENTER
        }
        content.addView(subtitleView, fullParams(6))
        // Version pill (+ real download size when the record has it).
        val sizeBytes = record?.optLong("size", -1) ?: -1
        val pill = TextView(this).apply {
            text = if (sizeBytes > 0) "v$version  •  ${formatMb(sizeBytes)}" else "v$version"
            setTextColor(onAccent)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, accentColors,
            ).apply { cornerRadius = 999f }
            setPadding(dip(16), dip(7), dip(16), dip(7))
        }
        content.addView(pill, centredParams(14))
        // (v2.1.28) A release with blank notes still pops — logo,
        // title, pill and buttons only; What's new is added only
        // when there are real notes. (v2.1.36) Notes sit in an
        // inner surface card, like Settings cards.
        if (changelog.isNotBlank()) {
            val notesCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dip(16), dip(14), dip(16), dip(14))
                background = roundedGradient(innerColors, 16, borderColor)
            }
            val whatsNewView = TextView(this).apply {
                text = ZaynI18n.t("What's new", "নতুন যা আছে")
                setTextColor(textPrimary)
                textSize = 13f
                letterSpacing = 0.08f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            notesCard.addView(whatsNewView)
            val changelogView = TextView(this).apply {
                text = changelog
                setTextColor(textSecondary)
                textSize = 14f
                setLineSpacing(0f, 1.3f)
            }
            val scroll = ScrollView(this).apply {
                addView(changelogView)
                isVerticalScrollBarEnabled = false
            }
            notesCard.addView(scroll, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dip(8) })
            content.addView(notesCard, fullParams(18))
            // Cap the notes area at 32% of the screen height (short
            // notes stay compact — the cap only trims long ones).
            val maxNotesHeight = (resources.displayMetrics.heightPixels * 0.32).toInt()
            scroll.post {
                if (scroll.height > maxNotesHeight) {
                    scroll.layoutParams = scroll.layoutParams.apply { height = maxNotesHeight }
                }
            }
        }
        // (v2.1.36) Rounded accent progress bar on an inner track.
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            val track = roundedGradient(laterColors, 4, borderColor)
            val fill = ClipDrawable(
                roundedGradient(accentColors, 4), Gravity.START, ClipDrawable.HORIZONTAL,
            )
            progressDrawable = LayerDrawable(arrayOf(track, fill)).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
        }
        content.addView(progressBar, fullParams(20, 8))
        val progressText = TextView(this).apply {
            text = ZaynI18n.t("Starting download…", "ডাউনলোড শুরু হচ্ছে…")
            setTextColor(textSecondary)
            textSize = 13f
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        content.addView(progressText, fullParams(10))
        val errorText = TextView(this).apply {
            setTextColor(textPrimary)
            textSize = 13f
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        content.addView(errorText, fullParams(14))
        updatePopupProgressBar = progressBar
        updatePopupProgressText = progressText
        updatePopupErrorText = errorText
        // (v2.1.33 owner order, v2.1.36 app button style) Install
        // = primary (accent fill, onAccent bold, 16dp radius, 52dp
        // tall); Later = secondary outlined below it.
        val installButton = TextView(this).apply {
            text = ZaynI18n.t("Update now", "এখনই আপডেট করুন")
            setTextColor(onAccent)
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedGradient(accentColors, 16)
            isClickable = true
            isFocusable = true
        }
        content.addView(installButton, fullParams(22, 52))
        val laterButton = TextView(this).apply {
            text = ZaynI18n.t("Later", "পরে")
            setTextColor(textPrimary)
            textSize = 15f
            gravity = Gravity.CENTER
            background = roundedGradient(laterColors, 16, borderColor)
            isClickable = true
            isFocusable = true
        }
        content.addView(laterButton, fullParams(10, 48))
        fun setButtonsEnabled(enabled: Boolean) {
            installButton.isEnabled = enabled
            laterButton.isEnabled = enabled
            installButton.alpha = if (enabled) 1f else 0.45f
            laterButton.alpha = if (enabled) 1f else 0.45f
        }
        val dialog = AlertDialog.Builder(this)
            .setView(content)
            .create()
        // (v2.1.28) No dismiss pref: dismissing silences the popup
        // for 1 hour (updatePopupSnoozedUntilMs); the
        // next launch pops again while the update is uninstalled.
        dialog.setOnDismissListener {
            // (v2.7.2) Later / dismiss: repeat after 1 hour if the
            // update is still not installed (watcher re-pops it);
            // every cold app open pops again regardless.
            updatePopupSnoozedUntilMs = System.currentTimeMillis() + 60 * 60_000L
            updatePopupDialog = null
            updatePopupProgressBar = null
            updatePopupProgressText = null
            updatePopupErrorText = null
        }
        updatePopupDialog = dialog
        laterButton.setOnClickListener { dialog.dismiss() }
        dialog.show()
        // (v2.1.36) Transparent window so only the centred card
        // shows; width = 88% of screen, capped at 400dp.
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.65f)
            val width = minOf(
                (resources.displayMetrics.widthPixels * 0.88).toInt(), dip(400),
            )
            setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        // Gentle entrance, matching the app's popups.
        content.alpha = 0f
        content.scaleX = 0.96f
        content.scaleY = 0.96f
        content.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
        // Install keeps the dialog open during download.
        installButton.setOnClickListener {
            if (updatePopupDownloading) return@setOnClickListener
            val rec = record
            if (rec == null || rec.str("url", "").isBlank()) {
                dialog.dismiss()
                showAccountView(AccountDestination.Updater)
                return@setOnClickListener
            }
            updatePopupDownloading = true
            errorText.visibility = View.GONE
            progressBar.visibility = View.VISIBLE
            progressBar.isIndeterminate = true
            progressText.visibility = View.VISIBLE
            progressText.text = ZaynI18n.t("Starting download…", "ডাউনলোড শুরু হচ্ছে…")
            setButtonsEnabled(false)
            dialog.setCancelable(false)
            engineScope.launch {
                val reply = runCatching {
                    zaynEngine.call(
                        "appUpdateDownload",
                        JSONObject()
                            .put("url", rec.str("url", ""))
                            .put("autoInstall", true)
                            .put("size", rec.optLong("size", -1))
                            .put("sha256", rec.str("sha256", ""))
                            .put("apkSha256", rec.str("apkSha256", ""))
                            .put("versionCode", rec.optLong("versionCode", -1)),
                        null,
                    )
                }.getOrNull()
                val data = reply?.optJSONObject("data")
                runOnUiThread {
                    updatePopupDownloading = false
                    if (data?.optBoolean("started", false) == true) {
                        // Installer screen already opened automatically.
                        dialog.dismiss()
                    } else {
                        val err = data?.str("error", "download_failed") ?: "download_failed"
                        progressBar.visibility = View.GONE
                        progressText.visibility = View.GONE
                        errorText.visibility = View.VISIBLE
                        errorText.text = when {
                            err == "install_permission" ->
                                ZaynI18n.t("Allow install permission — Settings opened; allow it, then tap Install again.", "ইনস্টল করার অনুমতি দিন — সেটিংস খুলেছে, অনুমতি দিয়ে আবার ইনস্টল করুন চাপুন।")
                            data?.optBoolean("downloaded", false) == true ->
                                ZaynI18n.t("Downloaded — install did not start, tap Install again.", "ডাউনলোড হয়েছে — ইনস্টল শুরু হয়নি, আবার ইনস্টল করুন চাপুন।")
                            err.startsWith("verification_failed:") ->
                                ZaynI18n.t("Update verification failed — please try again.", "আপডেট যাচাই হয়নি — আবার চেষ্টা করুন।")
                            else ->
                                ZaynI18n.t("Download failed — please try again.", "ডাউনলোড হয়নি — আবার চেষ্টা করুন।")
                        }
                        dialog.setCancelable(true)
                        setButtonsEnabled(true)
                        installButton.text = ZaynI18n.t("Retry", "আবার চেষ্টা করুন")
                    }
                }
            }
        }
        return true
    }

    /** (v2.1.27 Fix 6) Read the `updNotify` setting the way the
     *  popup's language read below does: the DataStore settings
     *  wrapper "zayn/settings/updNotify", JSON `{"v": <bool>}`.
     *  Missing or unreadable = ON (the EngineStore default): a
     *  broken read must never silence update alerts. */
    private fun updateNotificationsEnabled(): Boolean {
        return try {
            ZaynPrefsStore.get(this).getWrapper("zayn/settings/updNotify")
                ?.let { JSONObject(it).optBoolean("v", true) } ?: true
        } catch (e: Exception) {
            true
        }
    }

    /** (v2.1.27 Fix 5) Theme-aware text colour for the popup's custom
     * view (DayNight theme): resolves the attribute's colour, or the
     * fallback when it cannot be resolved. */
    private fun resolveThemeColor(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        if (!theme.resolveAttribute(attr, tv, true)) return fallback
        return try {
            if (tv.resourceId != 0) resources.getColorStateList(tv.resourceId, theme).defaultColor else tv.data
        } catch (e: Exception) {
            fallback
        }
    }

    /** Shows an Account destination natively (hides every other screen).
     * (v2.1.26 Fix 8) Cross-module entry: navigateAsRoot() resets the
     * Account stack to just this destination — a stale SettingsPage /
     * Downloads from an earlier visit must not sit under it and hijack
     * Back. */
    private fun showAccountView(dest: AccountDestination) {
        if (!::composeAccountView.isInitialized) return
        showOnly(composeAccountView)
        accountViewModel?.navigateAsRoot(dest)
    }

    /** (Phase 4 native Providers) Navigation seam: Compose Providers taps
     * navigate only to Home / Settings — both native now. Providers never
     * launches the player and never opens a WebView screen directly. */
    private fun onComposeProvidersNavigate(nav: ProvidersNav) {
        postNavigation {
            when (nav) {
                is ProvidersNav.Go -> when (nav.route) {
                    "home" -> { providersReturnToSettings = false; showHome() }
                    "settings" -> {
                        providersReturnToSettings = false
                        showAccountView(AccountDestination.SettingsHub)
                    }
                    else -> Unit
                }
            }
        }
    }

    /** Shows a Providers destination natively (hides every other screen).
     * (v2.1.26 Fix 8) Cross-module entry: navigateAsRoot() resets the
     * Providers stack to just this destination — a stale RepoDetail /
     * AddSite from an earlier visit must not sit under it and hijack
     * Back. */
    private fun showProvidersView(dest: ProvidersDestination) {
        if (!::composeProvidersView.isInitialized) return
        // (v2.7.5 admin lock) Every Providers entry point lands
        // here: while locked for this account, Providers cannot
        // be entered at all — back to the Settings hub, where
        // the Providers option is hidden.
        if (::engineStore.isInitialized && engineStore.providersLocked()) {
            showAccountView(AccountDestination.SettingsHub)
            return
        }
        showOnly(composeProvidersView)
        providersViewModel?.navigateAsRoot(dest)
    }

    /** (v2.1.29 Bug 2) Restore-file size cap breach. */
    private class RestoreFileTooLarge : Exception()

    /** (v2.1.29 Bug 2) Read a picked backup file on IO with a
     *  16 MB cap: streams in chunks and stops at the cap instead
     *  of materialising an unbounded file. Throws
     *  RestoreFileTooLarge past the cap. */
    private fun readRestoreFileCapped(uri: android.net.Uri): String {
        val capBytes = 16 * 1024 * 1024
        val input = contentResolver.openInputStream(uri)
            ?: throw java.io.IOException("no input stream")
        input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (out.size() + read > capBytes) throw RestoreFileTooLarge()
                out.write(buffer, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    /** (Phase 3) Downscale a picked profile photo to the same shape as
     * before: max ~256 px JPEG data URL, tried at qualities 0.85 / 0.7 /
     * 0.6, must fit in 200,000 chars. Null when undecodable (stages
     * nothing).
     *
     * (v2.1.32 photo fix) Owner report: picking ANY gallery photo
     * toasted "Could not read that photo". The old shape opened the
     * picker URI stream TWICE (bounds, then sampled decode) and relied
     * on BitmapFactory alone. That fails whole classes of normal
     * photos: HEIC/HEIF (the default camera format on many Vivo
     * phones — BitmapFactory cannot decode it on those devices, so
     * bounds came back -1 and we returned null) and providers whose
     * stream cannot be opened twice. Now: read the bytes ONCE
     * (capped), decode with ImageDecoder on API 28+ (HEIC/HEIF, WebP,
     * GIF first frame, EXIF orientation applied), BitmapFactory +
     * EXIF rotation as the API 26-27 / fallback path. */
    private fun downscaleProfilePhoto(uri: android.net.Uri): String? {
        return try {
            val bytes = readUriBytesCapped(uri, 64 * 1024 * 1024)
                ?: run {
                    EngineLogger.log("profile", "photo read failed: no stream or over cap")
                    return null
                }
            val bmp = decodeProfilePhotoBitmap(bytes)
                ?: run {
                    EngineLogger.log("profile", "photo decode failed: ${bytes.size} bytes, head=${bytes.take(12).joinToString("") { "%02x".format(it) }}")
                    return null
                }
            // Flatten onto white: JPEG has no alpha, and a transparent
            // PNG/WebP would otherwise compress with black fringes.
            val scale = 256f / maxOf(bmp.width, bmp.height).toFloat()
            val w = maxOf(1, (bmp.width * scale).toInt())
            val h = maxOf(1, (bmp.height * scale).toInt())
            val scaled = android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true)
            val small = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(small).apply {
                drawColor(android.graphics.Color.WHITE)
                drawBitmap(scaled, 0f, 0f, null)
            }
            for (q in listOf(85, 70, 60, 45)) {
                val out = java.io.ByteArrayOutputStream()
                small.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, out)
                val dataUrl = "data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                if (dataUrl.length <= 200_000) return dataUrl
            }
            EngineLogger.log("profile", "photo encode over size cap at every quality")
            null
        } catch (t: Throwable) {
            EngineLogger.log("profile", "photo pick threw ${t.javaClass.simpleName}: ${ZaynLogRedactor.redactText(t.message)}")
            null
        }
    }

    /** Read a picker URI fully, once, stopping at [capBytes].
     * Null on no stream / over cap / IO failure. */
    private fun readUriBytesCapped(uri: android.net.Uri, capBytes: Int): ByteArray? = try {
        contentResolver.openInputStream(uri)?.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (out.size() + read > capBytes) return null
                out.write(buffer, 0, read)
            }
            out.toByteArray().takeIf { it.isNotEmpty() }
        }
    } catch (t: Throwable) {
        null
    }

    /** Decode picked photo bytes to a bitmap with longest side
     * <= ~512 px, EXIF orientation applied. ImageDecoder first
     * (API 28+: HEIC/HEIF/WebP/GIF + orientation), BitmapFactory
     * sampled decode + manual EXIF rotation as fallback. */
    private fun decodeProfilePhotoBitmap(bytes: ByteArray): android.graphics.Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                return android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    if (longest > 512) {
                        val s = 512f / longest.toFloat()
                        decoder.setTargetSize(
                            maxOf(1, (info.size.width * s).toInt()),
                            maxOf(1, (info.size.height * s).toInt()),
                        )
                    }
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (t: Throwable) {
                EngineLogger.log("profile", "ImageDecoder failed, trying BitmapFactory: ${t.javaClass.simpleName}")
            }
        }
        return try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 512) sample *= 2
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                ?: return null
            rotateByExif(bytes, bmp)
        } catch (t: Throwable) {
            null
        }
    }

    /** Apply EXIF orientation (JPEG) to a BitmapFactory-decoded
     * bitmap. Returns the bitmap unchanged when no rotation. */
    private fun rotateByExif(bytes: ByteArray, bmp: android.graphics.Bitmap): android.graphics.Bitmap {
        val orientation = try {
            android.media.ExifInterface(java.io.ByteArrayInputStream(bytes))
                .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
        } catch (t: Throwable) {
            android.media.ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bmp
        }
        return try {
            android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        } catch (t: Throwable) {
            bmp
        }
    }

    /**
     * (Phase 2 native Browse) Navigation seam: Compose Browse taps
     * navigate into native screens only. Play goes through the native
     * player starter (startNativePlay) — never a second play path.
     */
    private fun onComposeBrowseNavigate(nav: BrowseNav) {
        // Hop to the main thread at the seam: BrowseViewModel.playTrailer()
        // / playFromBeginning() launch on Dispatchers.IO and call onNavigate
        // from there, and showOnly() sets view visibility (main-thread-only).
        postNavigation {
            when (nav) {
                is BrowseNav.Play -> startNativePlay(
                    nav.item,
                    nav.resumeSec,
                    nav.episodeData,
                    nav.episodeKey,
                    nav.episodes,
                    nav.episodeIndex,
                    nav.forceExternal,
                )
                is BrowseNav.PlayCw -> startNativeCwPlay(nav.entry)
                is BrowseNav.Go -> when (nav.route) {
                    "home" -> showHome()
                    "settings" -> showAccountView(AccountDestination.SettingsHub)
                    "downloads" -> showAccountView(AccountDestination.Downloads)
                    else -> Unit
                }
            }
        }
    }

    /** Shows a Browse destination natively (hides every other screen).
     * (v2.1.26 Fix 8) Cross-module entry: navigateAsRoot() resets the
     * Browse stack to just this destination. navigateTo() appended, so
     * a stale Search left from an earlier dock visit sat under Details
     * and Back popped to Search instead of Home. */
    private fun showBrowseView(dest: BrowseDestination) {
        if (!::composeBrowseView.isInitialized) return
        showOnly(composeBrowseView)
        // Home's selected provider is the truth on every Browse
        // entry (fallback selections never fire
        // onProviderSelected): sync before navigating so
        // ProviderSearch never opens on the previous provider.
        // EXCEPT a List destination, which carries the EXACT
        // tapped rail's provider key: sync to that, never to
        // whatever Home selection a race left behind (that
        // substitution opened See All under the wrong provider).
        val listKey = (dest as? BrowseDestination.List)
            ?.providerKey?.takeIf { it.isNotBlank() }
        val homeKey = listKey
            ?: homeViewModel?.uiState?.value?.selectedKey
        if (!homeKey.isNullOrBlank()) {
            browseViewModel?.applySavedProvider(homeKey, allowOverride = true)
        } else {
            readSavedProvider(allowOverride = false)
        }
        browseViewModel?.navigateAsRoot(dest)
    }

    /**
     * (Phase 1 native Home) Navigation seam: Compose Home taps navigate
     * into native screens only. Browse destinations open natively
     * (Browse Details is the only details opener — double-fetch rule);
     * Settings / Downloads open natively; Play goes through the native
     * player starter.
     */
    private fun onComposeNavigate(nav: HomeNav) {
        postNavigation {
            when (nav) {
                is HomeNav.Details -> showBrowseView(BrowseDestination.Details(nav.item))
                is HomeNav.Play -> startNativePlay(nav.item, nav.resumeSec, null, "", forceExternal = nav.forceExternal)
                is HomeNav.PlayCw -> startNativeCwPlay(nav.entry)
                is HomeNav.SeeAll -> {
                    // Exact tapped-rail identity passes through
                    // unchanged: provider key, raw section index,
                    // name, occurrence, page, hasNext, tapped
                    // items. No selected-provider substitution,
                    // no index -1 flattening.
                    val r = nav.request
                    showBrowseView(
                        BrowseDestination.List(
                            kind = r.kind,
                            providerKey = r.providerKey,
                            sectionIndex = r.sectionIndex,
                            sectionName = r.sectionName,
                            occurrence = r.occurrence,
                            page = r.page,
                            hasNext = r.hasNext,
                            items = r.items,
                            title = r.title,
                        ),
                    )
                }
                // (v2.1.35) Home Filter results: List screen scoped
                // to the selected provider; the encoded filter rides
                // in sectionName (process-death safe).
                is HomeNav.Filter -> showBrowseView(
                    BrowseDestination.List(
                        kind = "filter",
                        providerKey = nav.providerKey,
                        sectionName = nav.filter.encode(),
                    ),
                )
                is HomeNav.Go -> when (nav.route) {
                    "home" -> showHome()
                    "search" -> showBrowseView(BrowseDestination.Search)
                    "psearch" -> showBrowseView(BrowseDestination.ProviderSearch)
                    "library" -> showBrowseView(BrowseDestination.Library)
                    "settings" -> showAccountView(AccountDestination.SettingsHub)
                    "downloads" -> showAccountView(AccountDestination.Downloads)
                    // (v2.1.29 Bug 34) Mislabelled entry points now
                    // land where their labels say: Providers list,
                    // Updater, Profile — not the Settings hub.
                    "providers" -> {
                        providersReturnToSettings = false
                        showProvidersView(ProvidersDestination.List)
                    }
                    "updater" -> showAccountView(AccountDestination.Updater)
                    "profile" -> showAccountView(AccountDestination.Profile)
                    else -> Unit
                }
            }
        }
    }

    /**
     * (Phase 6) Saved provider, native store (was WebView localStorage
     * `zayn-provider` in WebView localStorage). The value lives in
     * the EngineStore `savedProvider` setting now, so it survives
     * backup/restore and needs no WebView. `allowOverride` is true only
     * on the restore path — a user's explicit Compose choice wins
     * otherwise. The repoIdRemap migration still applies, so a provider
     * re-keyed by migrateRepoIdentity keeps resolving.
     */
    private fun readSavedProvider(allowOverride: Boolean = false) {
        val key = savedProviderMemory
            ?: try { engineStore.getSettingString("savedProvider", "") } catch (e: Exception) { "" }
        if (key.isBlank()) return
        val remapped = try {
            // (v2.1.38 perf) Targeted wrapper read, not
            // settingsSnapshot(): this runs twice on the main thread
            // in onCreate and the snapshot re-parsed EVERY setting
            // (profile photo + up to 2000 healed titles) just to
            // reach repoIdRemap. Same read shape as readHealedTitles.
            val remap = ZaynPrefsStore.get(this)
                .getWrapper("zayn/settings/repoIdRemap")
                ?.let { JSONObject(it).optJSONObject("v") }
            val repoId = key.substringBefore("|")
            if (remap != null && remap.has(repoId)) {
                remap.str(repoId) + "|" + key.substringAfter("|", "")
            } else {
                key
            }
        } catch (e: Exception) {
            key
        }
        savedProviderMemory = remapped
        homeViewModel?.applySavedProvider(remapped, allowOverride)
        browseViewModel?.applySavedProvider(remapped, allowOverride)
    }

    /**
     * (Phase 6) Healed-titles bridge (was WebView localStorage
     * `zayn-healed-titles` in WebView localStorage). The
     * store is the EngineStore `healedTitles` setting now — same shape
     * (key `prov|url`, max 2000, oldest evicted by `at`), same merge rule
     * (never a blank heal over a real value). No schema change beyond
     * the new setting key.
     */
    // (v2.1.29 E-15) Serialises the healed-titles read-modify-write:
    // concurrent heals from a Browse/Home fan-out used to snapshot
    // the whole map, mutate, and overwrite each other's entries.
    private val healedTitlesLock = Any()

    /** Targeted healedTitles read: the one settings wrapper,
     *  instead of settingsSnapshot() re-parsing every setting
     *  (profile photo included) on each heal. */
    private fun readHealedTitles(): JSONObject? = try {
        ZaynPrefsStore.get(this).getWrapper("zayn/settings/healedTitles")
            ?.let { JSONObject(it).optJSONObject("v") }
    } catch (e: Exception) {
        null
    }

    // (v2.1.38 perf) Heals are BATCHED before they reach disk.
    // Whole-feed enrichment heals 100+ cards per provider, and the
    // old write re-parsed + re-serialised the whole healedTitles
    // map (up to 2000 entries) and rewrote the entire DataStore
    // settings file (profile photo included) for EVERY single heal,
    // serialised on healedTitlesLock against the 4 enrichment
    // workers. Writes now land in this pending map (same
    // blank-never-overwrites merge) and flush as ONE
    // read-merge-write after 1.5 s idle, at 64 pending, or on
    // onPause. A process death inside the window loses only those
    // heals — they re-enrich next visit; nothing user-entered is
    // ever held here.
    private val healedPending = LinkedHashMap<String, JSONObject>()
    private val healedFlushLock = Any()
    private val healedFlushHandler = Handler(Looper.getMainLooper())
    private val healedFlushRunnable = Runnable {
        engineScope.launch { flushHealedTitles() }
    }

    /** One batched healedTitles read-merge-write. Serialised on
     *  healedFlushLock so two flushes can never read the same
     *  stored map and overwrite each other's batch. */
    private fun flushHealedTitles() {
        if (!::engineStore.isInitialized) return
        synchronized(healedFlushLock) {
            val batch: Map<String, JSONObject> = synchronized(healedTitlesLock) {
                if (healedPending.isEmpty()) return
                val copy = LinkedHashMap(healedPending)
                healedPending.clear()
                copy
            }
            try {
                val m = readHealedTitles()
                    ?.let { JSONObject(it.toString()) } ?: JSONObject()
                for ((k, entry) in batch) {
                    val prev = m.optJSONObject(k) ?: JSONObject()
                    val t = entry.str("t", "").ifBlank { prev.str("t", "") }
                    val s = entry.str("s", "").ifBlank { prev.str("s", "") }
                    val ty = entry.str("ty", "").ifBlank { prev.str("ty", "") }
                    val poster = entry.str("p", "").ifBlank { prev.str("p", "") }
                    val backdrop = entry.str("b", "").ifBlank { prev.str("b", "") }
                    if (t.isBlank() && s.isBlank() && ty.isBlank() && poster.isBlank() && backdrop.isBlank()) continue
                    m.put(k, JSONObject().put("t", t).put("s", s).put("ty", ty).put("p", poster).put("b", backdrop).put("at", entry.optLong("at", System.currentTimeMillis())))
                }
                val keys = m.keys().asSequence().toList()
                // (v2.1.30) 2000, matching the ViewModels: whole-feed
                // enrichment heals 100+ cards per provider and 500
                // evicted heals back to "Untitled" on the next visit.
                if (keys.size > 10000) {
                    val sorted = keys.sortedBy { m.optJSONObject(it)?.optLong("at", 0L) ?: 0L }
                    for (i in 0 until keys.size - 10000) m.remove(sorted[i])
                }
                engineStore.setSetting("healedTitles", m)
            } catch (e: Exception) {
                EngineLogger.log("store", "healedTitles write failed: ${ZaynLogRedactor.redactText(e.message)}")
            }
        }
    }

    private val healedTitlesBridge = object : HealedTitlesBridge {
        override suspend fun readAll(): JSONObject? {
            // Stored map + any not-yet-flushed heals, merged with
            // the same blank-never-overwrites rule as the flush.
            // Null stored + nothing pending stays null, exactly as
            // before (Home treats null as a failed read and retries
            // on the next applyHealed).
            val stored = readHealedTitles()
            val pending: Map<String, JSONObject> = synchronized(healedTitlesLock) {
                LinkedHashMap(healedPending)
            }
            if (stored == null && pending.isEmpty()) return null
            val m = stored?.let { JSONObject(it.toString()) } ?: JSONObject()
            for ((k, entry) in pending) {
                val prev = m.optJSONObject(k) ?: JSONObject()
                m.put(
                    k,
                    JSONObject()
                        .put("t", entry.str("t", "").ifBlank { prev.str("t", "") })
                        .put("s", entry.str("s", "").ifBlank { prev.str("s", "") })
                        .put("ty", entry.str("ty", "").ifBlank { prev.str("ty", "") })
                        .put("p", entry.str("p", "").ifBlank { prev.str("p", "") })
                        .put("b", entry.str("b", "").ifBlank { prev.str("b", "") })
                        .put("at", entry.optLong("at", 0L)),
                )
            }
            return m
        }

        override fun write(provider: String, url: String, title: String, syn: String, type: String, poster: String, backdrop: String) {
            if (title.isBlank() && syn.isBlank() && type.isBlank() && poster.isBlank() && backdrop.isBlank()) return
            val flushNow = synchronized(healedTitlesLock) {
                val k = "$provider|$url"
                val prev = healedPending[k]
                healedPending[k] = JSONObject()
                    .put("t", title.ifBlank { prev?.str("t", "") ?: "" })
                    .put("s", syn.ifBlank { prev?.str("s", "") ?: "" })
                    .put("ty", type.ifBlank { prev?.str("ty", "") ?: "" })
                    .put("p", poster.ifBlank { prev?.str("p", "") ?: "" })
                    .put("b", backdrop.ifBlank { prev?.str("b", "") ?: "" })
                    .put("at", System.currentTimeMillis())
                healedPending.size >= 64
            }
            healedFlushHandler.removeCallbacks(healedFlushRunnable)
            if (flushNow) {
                engineScope.launch { flushHealedTitles() }
            } else {
                healedFlushHandler.postDelayed(healedFlushRunnable, 1500)
            }
        }
    }

    /**
     * Form factor for orientation + the page layout: "tv" for Android TV
     * (UiModeManager type television), "tablet" for smallest width >= 600dp,
     * "phone" otherwise.
     */
    private fun formFactor(): String {
        // (v1.0.18 P17-13) The layout setting overrides detection:
        // "phone"/"tablet"/"tv" is the user's word; "auto" (default)
        // keeps the old detection. Read straight from the DataStore
        // (this runs before EngineStore exists in onCreate).
        val layout = try {
            val raw = ZaynPrefsStore.get(this).getWrapper("zayn/settings/layout")
            if (raw != null) JSONObject(raw).str("v", "auto") else "auto"
        } catch (e: Exception) {
            "auto"
        }
        if (layout == "phone" || layout == "tablet" || layout == "tv") return layout
        val uiMode = (getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType
        if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) return "tv"
        return if (resources.configuration.smallestScreenWidthDp >= 600) "tablet" else "phone"
    }

}
